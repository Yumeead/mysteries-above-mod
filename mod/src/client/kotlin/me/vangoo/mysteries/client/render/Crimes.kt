package me.vangoo.mysteries.client.render

import com.mojang.math.Axis
import me.vangoo.mysteries.client.ClientOptions
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.client.net.sendToServer
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.CrimePayload
import me.vangoo.mysteries.net.payload.SceneClockPayload
import me.vangoo.mysteries.net.payload.ScenePayload
import me.vangoo.mysteries.pathways.whitetower.Scenes
import me.vangoo.mysteries.pathways.whitetower.abilities.CrimeReconstruction
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.fabricmc.fabric.api.event.client.player.ClientHotbarScrollEvents
import net.minecraft.client.DeltaTracker
import net.minecraft.client.Minecraft
import net.minecraft.world.item.ItemDisplayContext
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.client.renderer.item.ItemStackRenderState
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.DustParticleOptions
import net.minecraft.resources.Identifier
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import net.minecraft.util.LightCoordsUtil
import net.minecraft.util.Mth
import net.minecraft.util.RandomSource
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.EmptyBlockGetter
import net.minecraft.world.level.block.Block
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * What happened here, walked through by plaster casts (White Tower plan §7.4; server: `whitetower/abilities/CrimeReconstruction`).
 *
 * | ticks | what is seen |
 * |---|---|
 * | 0 → 30 | dust runs in trickles over the floor to every place somebody stood at |
 * | 14 → 40 | the casts rise out of it from the feet up |
 * | then | the scene goes by itself at half its pace, or as the Detective's wheel turns it |
 * | the end | the casts crumble; white patches lie where they stood |
 *
 * All that happens in it, a chip knocked off, a block in its place, a sign over a palm, is a function of the scene's own
 * clock, so all of it goes backwards as well.
 */
object Crimes {

    private class Shown(val told: CrimePayload.Open, val cast: SceneCast, val trickles: List<List<Vec3>>) {
        val scene: ScenePayload get() = told.scene
        var age = 0
        var gone = -1
        var now = told.now
        var was = told.now
        var goal = told.now
        var idle = 100
        var sent = told.now
        var rested = 0
        var notched = 0
        var notches = 0
        val held = FloatArray(scene.actors.size)
        val heldWas = FloatArray(scene.actors.size)
        /** What is known of each, and since when. */
        val answers = HashMap<Int, Pair<CrimePayload.Told, Int>>()
        fun episode(at: Float): CrimePayload.Episode? = told.episodes.lastOrNull { it.start <= at + 8 }
    }

    /** Plaster on the ground: a step, or what is left of a cast. */
    private class Print(val at: Vec3, val turn: Float, val step: Int, val from: Int, val life: Int) { var age = -from }

    private val shown = LinkedHashMap<Int, Shown>()
    private val prints = ArrayList<Print>()

    private val led: Shown? get() = shown.values.firstOrNull { it.told.leads && it.gone < 0 }

    /** The scene's clock is under one's own hand: the rest of the world is hushed. */
    val isLed: Boolean get() = led != null

    /** Where the clock one turns stands, or -1. For the client tests. */
    val clock: Float get() = led?.now ?: -1f
    val length: Int get() = led?.scene?.length ?: 0
    /** Where actor [n] stands in the scene one leads. For the client tests, whose gaze has to find it. */
    fun whereabouts(n: Int): Vec3? = led?.let { it.cast.pose(n, it.now)?.at }
    fun moments(): List<ScenePayload.Moment> = led?.scene?.moments.orEmpty()
    fun steps(): Int = prints.count { it.step >= 0 }

    /** For client tests: stand at [tick], and stay there. */
    fun stand(tick: Float) { led?.let { it.now = tick; it.was = tick; it.goal = tick; it.idle = -10000 } }

    fun install() {
        ClientHotbarScrollEvents.ALLOW.register { _, _, _, _, y ->
            val s = led ?: return@register true
            if (s.age < CrimePayload.RISE || y == 0.0) return@register false
            val way = if (y > 0) 1 else -1
            s.notches = if (s.age - s.notched <= QUICK && s.notches * way > 0) s.notches + way else way
            s.notched = s.age
            // Spun, it goes from one thing that happened to the next; turned slowly, by moments.
            val next = if (abs(s.notches) >= SPIN) s.scene.moments.map { it.tick - AHEAD }.filter { (it - s.goal) * way > 6 }.minByOrNull { it * way } else null
            if (next != null) s.notches = 0
            s.goal = (next?.toFloat() ?: (s.goal + y.toFloat() * NOTCH)).coerceIn(0f, s.scene.length.toFloat())
            s.idle = 0
            Minecraft.getInstance().player?.let { sound(ModSounds.PIECE_CLICK, it.eyePosition, if (next != null) 0.5f else 0.22f, if (way > 0) 1.5f else 1.3f) }
            false
        }
        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, modId("scene_ruler"), ::ruler)
    }

    fun accept(payload: CrimePayload) {
        val s = shown[payload.by]
        when (payload) {
            is CrimePayload.Open -> {
                val level = Minecraft.getInstance().level ?: return
                val cast = SceneCast(payload.scene, level, payload.episodes.map { it.start..it.start + it.length })
                shown[payload.by] = Shown(payload, cast, trickles(level, payload, cast))
            }
            is CrimePayload.Clock -> if (s != null && !s.told.leads) s.goal = payload.now
            is CrimePayload.Told -> if (s != null) told(s, payload)
            is CrimePayload.Steps -> payload.steps.forEachIndexed { i, (at, turn) -> prints += Print(at, turn, i, 6 + i * 2, CrimePayload.STEPS) }
            is CrimePayload.Shut -> if (s != null && s.gone < 0) {
                s.gone = 0
                val here = s.cast.actors.indices.mapNotNull { s.cast.pose(it, s.now)?.at }
                here.forEachIndexed { i, at -> prints += Print(at, i * 73f, -1 - i, 8, LEFT) }
                here.firstOrNull()?.let { sound(ModSounds.PLASTER_CRACK, it, 0.5f, 0.7f); sound(ModSounds.DUST_RUN, it, 0.9f, 0.9f) }
            }
        }
    }

    private fun told(s: Shown, payload: CrimePayload.Told) {
        s.answers[payload.actor] = payload to s.age
        val at = s.cast.pose(payload.actor, s.now)?.at ?: return
        if (payload.cracked) sound(ModSounds.PLASTER_CRACK, at.add(0.0, 1.6, 0.0), 0.9f, 1.2f)
        if (payload.known) sound(ModSounds.PIECE_CLICK, at.add(0.0, 1.0, 0.0), 0.9f, 0.9f)
        else sound(ModSounds.PLASTER_CRACK, at.add(0.0, 1.6, 0.0), 0.3f, 0.6f)
    }

    fun clear() {
        shown.clear()
        prints.clear()
    }

    // ── Time ────────────────────────────────────────────────────────────────

    fun tick() {
        prints.removeAll { ++it.age > it.life }
        shown.values.removeIf { s ->
            s.age++
            if (s.gone >= 0) return@removeIf ++s.gone > CRUMBLE
            s.was = s.now
            if (s.age < CrimePayload.RISE) {
                if (s.age % 7 == 1) sound(ModSounds.DUST_RUN, s.trickles.getOrNull(s.age / 7)?.last() ?: s.scene.at, 0.7f, 0.8f + s.age * 0.008f)
                if (s.age == CrimePayload.RISE - 5) sound(ModSounds.PIECE_CLICK, s.scene.at.add(0.0, 1.0, 0.0), 0.8f, 0.8f)
                return@removeIf false
            }
            if (s.told.leads) play(s)
            // A clock with a weight in it: it gathers way and runs down.
            s.now += ((s.goal - s.now) * 0.28f).coerceIn(-FASTEST, FASTEST)
            happen(s)
            gaze(s)
            dust(s)
            if (s.told.leads && s.age % 2 == 0 && s.now != s.sent) {
                s.sent = s.now
                ModChannels.SCENE_CLOCK.sendToServer(SceneClockPayload(s.now))
            }
            false
        }
    }

    /** Left alone it goes on by itself, waits at the end and runs back. */
    private fun play(s: Shown) {
        if (++s.idle <= 30) return
        if (s.goal < s.scene.length) { s.goal = minOf(s.goal + 0.5f, s.scene.length.toFloat()); s.rested = 0 }
        else if (++s.rested > 40) s.goal = 0f
    }

    /** What the clock has just gone past is heard, whichever way it goes. */
    private fun happen(s: Shown) {
        if (s.gone >= 0 || abs(s.now - s.was) > 12) return
        for (m in s.scene.moments) {
            if (m.tick <= minOf(s.was, s.now) || m.tick > maxOf(s.was, s.now)) continue
            when (m.kind) {
                Scenes.Kind.HURT.ordinal -> sound(ModSounds.PLASTER_CRACK, m.at.add(0.0, 1.0, 0.0), 0.35f, 1.4f)
                Scenes.Kind.DEATH.ordinal -> sound(ModSounds.PLASTER_CRACK, m.at.add(0.0, 1.0, 0.0), 0.8f, 0.8f)
                Scenes.Kind.BROKE.ordinal, Scenes.Kind.PLACED.ordinal -> sound(ModSounds.PLASTER_CRACK, m.at, 0.4f, 1.1f)
                Scenes.Kind.TOOK.ordinal, Scenes.Kind.POWER.ordinal -> sound(ModSounds.PIECE_CLICK, m.at.add(0.0, 1.0, 0.0), 0.7f, 1f)
            }
        }
    }

    /** The same look the server measures: brass climbs whoever is being recognised. */
    private fun gaze(s: Shown) {
        val player = Minecraft.getInstance().player ?: return
        val eye = player.eyePosition
        val look = player.lookAngle
        val on = if (!s.told.leads) null else s.scene.actors.indices.mapNotNull { n ->
            val to = s.scene.at.add(s.scene.actors[n].at(s.now) ?: return@mapNotNull null).add(0.0, s.scene.actors[n].type.height * 0.6, 0.0).subtract(eye)
            val off = to.cross(look).length()
            if (to.dot(look) < 0.3 || off > 0.45 + 0.02 * to.length()) null else n to off
        }.minByOrNull { it.second }?.first
        for (n in s.held.indices) {
            s.heldWas[n] = s.held[n]
            val climbs = n == on && n !in s.answers
            s.held[n] = (s.held[n] + if (climbs) 1f / CrimeReconstruction.GAZE else -0.1f).coerceIn(0f, 1f)
        }
    }

    /** Where somebody was whom nobody saw, the dust goes round nothing. */
    private fun dust(s: Shown) {
        val level = Minecraft.getInstance().level ?: return
        for ((n, actor) in s.cast.actors.withIndex()) {
            val pose = s.cast.pose(n, s.now) ?: continue
            if (actor == null || !actor.marked(pose.frame, Scenes.UNSEEN)) continue
            repeat(3) {
                val turn = s.age * 0.22 + it * Mth.TWO_PI / 3
                val up = ((s.age * 0.045 + it * 0.37) % 1.0) * actor.body.bbHeight
                val wide = 0.42 + 0.08 * sin(up * 4)
                level.addParticle(DUST, pose.at.x + cos(turn) * wide, pose.at.y + up, pose.at.z + sin(turn) * wide, 0.0, 0.0, 0.0)
            }
        }
    }

    // ── The look of it ──────────────────────────────────────────────────────

    fun submit(context: LevelRenderContext) {
        if (shown.isEmpty() && prints.isEmpty()) return
        val partial = Minecraft.getInstance().deltaTracker.getGameTimeDeltaPartialTick(false)
        for (print in prints) print(context, print, partial)
        for (s in shown.values) {
            val age = s.age + partial
            val now = Mth.lerp(partial, s.was, s.now)
            val open = smooth((age - 14) / 26f) * if (s.gone < 0) 1f else 1 - smooth((s.gone + partial) / CRUMBLE)
            if (age < 40) trickle(context, s, age)
            s.cast.submit(context, now, open, yields = true) { n ->
                val answer = s.answers[n]
                SceneCast.Guise(
                    known = if (answer?.first?.known == true) smooth((age - answer.second) / 14f) else 0f,
                    face = answer?.first?.face?.orElse(null),
                    held = Mth.lerp(partial, s.heldWas[n], s.held[n]),
                    blurred = n in s.told.veiled,
                )
            }
            for ((n, m) in s.scene.moments.withIndex()) moment(context, s, n, m, now, open)
            for ((n, answer) in s.answers) {
                if (answer.first.known && !answer.first.cracked) continue
                val at = s.cast.pose(n, now)?.at ?: continue
                chips(context, at.add(0.0, s.scene.actors[n].type.height * 0.9, 0.0), age - answer.second, 14, n * 31L)
            }
        }
    }

    private fun moment(context: LevelRenderContext, s: Shown, n: Int, m: ScenePayload.Moment, now: Float, open: Float) {
        val since = now - m.tick
        val here = s.episode(m.tick.toFloat())?.let { now >= it.start - 4 && now <= it.start + it.length + 4 } ?: false
        if (!here) return
        when (m.kind) {
            Scenes.Kind.HURT.ordinal, Scenes.Kind.DEATH.ordinal, Scenes.Kind.LEFT.ordinal -> {
                val who = if (m.kind == Scenes.Kind.LEFT.ordinal) m.actor else m.victim
                val tall = s.scene.actors.getOrNull(who)?.type?.height ?: 1.8f
                chips(context, m.at.add(0.0, tall * 0.65, 0.0), since, if (m.kind == Scenes.Kind.HURT.ordinal) 9 else 20, n * 17L)
            }
            Scenes.Kind.BROKE.ordinal, Scenes.Kind.PLACED.ordinal -> {
                val broke = m.kind == Scenes.Kind.BROKE.ordinal
                // A block that was broken stands in plaster till then; one that was set grows where it went.
                block(context, m, open * if (broke) 1 - smooth(since / 8f) else smooth((since + 6) / 8f) * (1 - smooth((since - 60) / 12f)))
                if (broke) chips(context, m.at, since, 16, n * 17L)
            }
            Scenes.Kind.POWER.ordinal -> sign(context, s, m, since, now, open)
            Scenes.Kind.TOOK.ordinal -> if (m.actor !in s.told.veiled) loot(context, s, n, m, since, now, open)
        }
    }

    /** What was taken comes up out of the chest, large and in its own colours, hangs there to be seen, and goes into the hand. */
    private fun loot(context: LevelRenderContext, s: Shown, n: Int, m: ScenePayload.Moment, since: Float, now: Float, open: Float) {
        if (since < -16f || since > SceneCast.IN_HAND) return
        // Several taken at once hang side by side, in rows, and lie so to the eye.
        val all = s.scene.moments.withIndex().filter { (_, o) -> o.kind == m.kind && o.at == m.at && abs(m.tick - o.tick) < 24 }
        val beside = all.indexOfFirst { it.index == n }
        val gap = 0.62
        val across = (beside % ROW - (minOf(all.size, ROW) - 1) / 2.0) * gap
        val right = Vec3(0.0, 1.0, 0.0).cross(context.levelState().cameraRenderState.pos.subtract(m.at)).normalize()
        val rise = smooth((since + 16) / 9f)
        val go = smooth((since - 5) / (SceneCast.IN_HAND - 5))
        val hand = (s.cast.pose(m.actor, now)?.at ?: m.at).add(0.0, 1.05, 0.0)
        // Over the head of whoever bends to the chest.
        val at = m.at.add(right.scale(across * rise)).add(0.0, 0.3 + (1.45 + beside / ROW * gap) * rise + 0.04 * sin(now * 0.2 + beside), 0.0).lerp(hand, go.toDouble())
        val state = ItemStackRenderState()
        val mc = Minecraft.getInstance()
        mc.itemModelResolver.updateForTopItem(state, m.item, ItemDisplayContext.FIXED, mc.level, null, 0)
        val size = open * rise * (if (all.size > 1) 0.6f else 0.85f) * (1 - 0.5f * go)
        if (size <= 0.02f) return
        at(context, at) { poses, _ ->
            val to = context.levelState().cameraRenderState.pos.subtract(at)
            poses.mulPose(Axis.YP.rotation(atan2(to.x, to.z).toFloat() + 0.35f * sin(now * 0.09f)))
            poses.scale(size, size, size)
            state.submit(poses, context.submitNodeCollector(), LightCoordsUtil.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, 0)
        }
    }

    private fun block(context: LevelRenderContext, m: ScenePayload.Moment, there: Float) {
        if (there <= 0.01f) return
        val mesh = Mesh()
        for (box in Block.stateById(m.block).getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).toAabbs()) mesh.box(box.minX.toFloat() - 0.505f, box.minY.toFloat() - 0.505f, box.minZ.toFloat() - 0.505f, box.maxX.toFloat() - 0.495f, box.maxY.toFloat() - 0.495f, box.maxZ.toFloat() - 0.495f, 64f)
        at(context, m.at) { poses, light -> mesh.submit(poses, context.submitNodeCollector(), CHIPPED, light, alpha = there) }
    }

    /** The sign of a power stands over whoever used it, pale: it is a cast of a power. */
    private fun sign(context: LevelRenderContext, s: Shown, m: ScenePayload.Moment, since: Float, now: Float, open: Float) {
        val size = 0.5f * open * Dismantle.back((since + 6) / 8f) * (1 - smooth((since - 44) / 10f))
        if (size <= 0.02f || m.power.isEmpty()) return
        val body = s.cast.pose(m.actor, now)?.at ?: m.at
        val tall = s.scene.actors.getOrNull(m.actor)?.type?.height ?: 1.8f
        at(context, body.add(0.0, tall + 0.4, 0.0)) { poses, light ->
            val to = context.levelState().cameraRenderState.pos.subtract(body)
            poses.mulPose(Axis.YP.rotation(atan2(to.x, to.z).toFloat() + 0.25f * sin(since * 0.08f)))
            poses.scale(size, size, size)
            Dismantle.whole(poses, context.submitNodeCollector(), Dismantle.sign(m.power), light, 0.45f * (1 - smooth(since / 14f)))
        }
    }

    /** Bits of plaster [since] ticks after they were knocked off at [from]: up, out and down, or back. */
    internal fun chips(context: LevelRenderContext, from: Vec3, since: Float, count: Int, seed: Long) {
        if (since <= 0f || since >= FLIGHT) return
        val random = RandomSource.create(seed)
        val mesh = Mesh()
        repeat(count) {
            val turn = random.nextFloat() * Mth.TWO_PI
            val out = (0.03f + random.nextFloat() * 0.06f) * since
            val up = (0.05f + random.nextFloat() * 0.12f) * since - 0.011f * since * since
            val size = (0.04f + random.nextFloat() * 0.07f) * (1 - smooth((since - FLIGHT + 7) / 7f))
            mesh.speck(cos(turn) * out, up, sin(turn) * out, size, 0xFFFFFF, 64f)
        }
        at(context, from) { poses, light -> mesh.submit(poses, context.submitNodeCollector(), RenderTypes.entityCutout(Plaster.PLAIN), light) }
    }

    /** The ways the dust comes by: down along the ground from all sides to everybody who stands there at first. */
    private fun trickles(level: ClientLevel, told: CrimePayload.Open, cast: SceneCast): List<List<Vec3>> {
        val random = RandomSource.create(told.by.toLong())
        val player = Minecraft.getInstance().player ?: return emptyList()
        return cast.actors.indices.mapNotNull { cast.pose(it, told.now)?.at }.take(8).flatMap { to ->
            val first = random.nextFloat() * Mth.TWO_PI
            (0 until 6).map { k ->
                val turn = first + k * Mth.TWO_PI / 6 + (random.nextFloat() - 0.5f) * 0.5f
                val bend = (random.nextFloat() - 0.5f) * 1.2f
                val far = 2.6 + random.nextFloat() * 2.6
                (0..PATH).map { i ->
                    val left = 1 - i / PATH.toDouble()
                    val at = to.add(cos(turn + bend * left) * far * left, 0.0, sin(turn + bend * left) * far * left)
                    val hit = level.clip(ClipContext(at.add(0.0, 1.2, 0.0), at.add(0.0, -2.0, 0.0), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player))
                    Vec3(at.x, hit.location.y, at.z)
                }
            }
        }
    }

    private fun trickle(context: LevelRenderContext, s: Shown, age: Float) {
        for ((n, way) in s.trickles.withIndex()) {
            val mesh = Mesh()
            val base = way.last()
            repeat(GRAINS) { i ->
                val go = (age - n % 6 * 1.5f - i * 0.9f) / 20f
                if (go <= 0f || go >= 1f) return@repeat
                val along = smooth(go) * PATH
                val k = along.toInt().coerceAtMost(PATH - 1)
                val at = way[k].lerp(way[k + 1], (along - k).toDouble()).subtract(base)
                val size = 0.05f + ((i * 7 + n) % 5) * 0.012f
                val aside = ((i * 13 + n * 5) % 7 - 3) * 0.022f
                mesh.speck(at.x.toFloat() + aside, at.y.toFloat() + size / 2 + 0.05f * sin(go * 9 + i).coerceAtLeast(0f), at.z.toFloat() - aside, size, 0xFFFFFF, 64f)
            }
            if (!mesh.isEmpty) at(context, base) { poses, light -> mesh.submit(poses, context.submitNodeCollector(), RenderTypes.entityCutout(Plaster.PLAIN), light) }
        }
    }

    /** A step comes up out of the ground heel first; a patch is only dust. */
    private fun print(context: LevelRenderContext, print: Print, partial: Float) {
        val age = print.age + partial
        if (age <= 0f || print.at.distanceTo(context.levelState().cameraRenderState.pos) > FAR) return
        val there = smooth(age / 8f) * (1 - smooth((age - print.life + 60) / 60f))
        if (there <= 0.01f) return
        at(context, print.at) { poses, light ->
            poses.mulPose(Axis.YP.rotationDegrees(180f - print.turn))
            val collector = context.submitNodeCollector()
            if (print.step < 0) return@at patch(print.step).submit(poses, collector, CHIPPED, light, alpha = there)
            poses.translate(if (print.step % 2 == 0) 0.12f else -0.12f, 0f, 0f)
            RIM.submit(poses, collector, CHIPPED, light, tint = ASH, alpha = there)
            STEP.submit(poses, collector, CHIPPED, light, alpha = there)
        }
    }

    private val patches = HashMap<Int, Mesh>()

    private fun patch(n: Int): Mesh = patches.getOrPut(n) {
        val random = RandomSource.create(n * 77L)
        Mesh().apply {
            repeat(34) {
                val turn = random.nextFloat() * Mth.TWO_PI
                val out = random.nextFloat().let { it * it } * 0.62f
                // On the pixels of the floor it lies on.
                val (x, z) = Mth.floor(cos(turn) * out * 16) / 16f to Mth.floor(sin(turn) * out * 16) / 16f
                val size = (1 + random.nextInt(3)) / 16f
                box(x, 0.002f, z, x + size, 0.006f + random.nextFloat() * 0.014f, z + size, 64f)
            }
        }
    }

    private inline fun at(context: LevelRenderContext, at: Vec3, draw: (com.mojang.blaze3d.vertex.PoseStack, Int) -> Unit) {
        val level = Minecraft.getInstance().level ?: return
        val eye = context.levelState().cameraRenderState.pos
        val poses = context.poseStack()
        poses.pushPose()
        poses.translate(at.x - eye.x, at.y - eye.y, at.z - eye.z)
        draw(poses, LightCoordsUtil.getLightCoords(level, BlockPos.containing(at.add(0.0, 0.3, 0.0))))
        poses.popPose()
    }

    private fun sound(event: SoundEvent, at: Vec3, volume: Float, pitch: Float) {
        Minecraft.getInstance().level?.playLocalSound(at.x, at.y, at.z, event, SoundSource.PLAYERS, volume, pitch, false)
    }

    // ── The ruler ───────────────────────────────────────────────────────────

    /** Only while the wheel turns: a ruler of brass with a notch for everything that happened, and the hour it was. */
    private fun ruler(graphics: GuiGraphicsExtractor, delta: DeltaTracker) {
        val s = led ?: return
        val mc = Minecraft.getInstance()
        if (mc.gui.hud.isHidden()) return
        val partial = delta.getGameTimeDeltaPartialTick(false)
        val shown = 1 - smooth((s.idle + partial - 34) / 12f)
        if (s.idle > 60 || s.idle < 0 || shown <= 0.02f) return
        val now = Mth.lerp(partial, s.was, s.now)
        val scale = ClientOptions.hudScale
        val pose = graphics.pose()
        pose.pushMatrix()
        pose.translate(graphics.guiWidth() / 2f, graphics.guiHeight() - 66f + if (ClientOptions.reducedMotion) 0f else 6 * (1 - shown))
        pose.scale(scale, scale)
        val tint = (shown * 255).toInt() shl 24 or 0xFFFFFF
        fun x(tick: Float) = (-WIDE / 2 + tick / s.scene.length.coerceAtLeast(1) * WIDE).toInt()
        fun bar(tex: Identifier, x0: Int, y0: Int, x1: Int, y1: Int, color: Int, side: Int) =
            graphics.blit(RenderPipelines.GUI_TEXTURED, tex, x0, y0, (x0 and 31).toFloat(), 0f, x1 - x0, y1 - y0, x1 - x0, y1 - y0, side, side, color)
        for (e in s.told.episodes) {
            val (from, to) = x(e.start.toFloat()) to maxOf(x((e.start + e.length).toFloat()), x(e.start.toFloat()) + 2)
            bar(Plaster.PLAIN, from - 1, -1, to + 1, 5, shown(tint, 0x2E2620), 64)
            bar(Plaster.BRASS, from, 0, to, 4, tint, 16)
        }
        for (m in s.scene.moments) {
            val tall = when (m.kind) {
                Scenes.Kind.DEATH.ordinal -> 7
                Scenes.Kind.TOOK.ordinal, Scenes.Kind.POWER.ordinal -> 5
                Scenes.Kind.HURT.ordinal -> 3
                else -> 1
            }
            val at = x(m.tick.toFloat())
            graphics.fill(at, -tall, at + 1, 4, shown(tint, 0x2E2620))
        }
        val at = x(now)
        bar(Plaster.PLAIN, at - 2, -10, at + 2, 7, shown(tint, 0x2E2620), 64)
        bar(Plaster.PLAIN, at - 1, -9, at + 1, 6, tint, 64)
        s.episode(now)?.let { e ->
            val hour = Math.floorMod(e.day + (now - e.start).toInt() - 6000, 24000)
            val face = Identifier.withDefaultNamespace("textures/item/clock_%02d.png".format(hour * 64 / 24000))
            graphics.blit(RenderPipelines.GUI_TEXTURED, face, at - 8, -28, 0f, 0f, 16, 16, 16, 16, 16, 16, tint)
        }
        pose.popMatrix()
    }

    private fun shown(tint: Int, color: Int): Int = tint and 0xFF000000.toInt() or color

    private val CHIPPED = RenderTypes.entityCutoutDissolve(Plaster.PLAIN, Casts.SHARDS)
    private val STEP = Mesh().box(-0.055f, 0.004f, -0.15f, 0.055f, 0.014f, 0.03f, 64f).box(-0.045f, 0.004f, 0.06f, 0.045f, 0.014f, 0.14f, 64f)
    /** A dark edge, or a step on snow would not be there at all. */
    private val RIM = Mesh().box(-0.075f, 0.001f, -0.17f, 0.075f, 0.007f, 0.05f, 64f).box(-0.065f, 0.001f, 0.04f, 0.065f, 0.007f, 0.16f, 64f)
    private val DUST = DustParticleOptions(0xEDE4D0, 0.8f)
    /** So many taken things hang in one row over the chest. */
    private const val ROW = 5
    private const val ASH = 0x6B6055
    private const val NOTCH = 8f
    /** Notches so many ticks apart are one spin, and so many of them leave the ruler for the moments. */
    private const val QUICK = 3
    private const val SPIN = 3
    private const val AHEAD = 14
    private const val FASTEST = 40f
    private const val CRUMBLE = 18
    private const val LEFT = 1200
    private const val FLIGHT = 22f
    private const val PATH = 8
    private const val GRAINS = 16
    private const val FAR = 48.0
    private const val WIDE = 170f
}
