package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import com.mojang.math.Axis
import me.vangoo.mysteries.client.ClientOptions
import me.vangoo.mysteries.effect.ModParticles
import me.vangoo.mysteries.net.payload.WorldEffectPayload
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Trick
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Trick.Kind
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey
import net.minecraft.client.DeltaTracker
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.model.HumanoidModel
import net.minecraft.client.model.geom.ModelPart
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.entity.state.EntityRenderState
import net.minecraft.client.renderer.entity.state.HumanoidRenderState
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.particles.BlockParticleOption
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.util.LightCoordsUtil
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * The Trickmaster's small figures (Door, Seq. 8), each one packet and a function of its age: flash paper, a
 * blinded eye, a spark between fingers, a chain of ice, a discharge crawling along iron, wind, grease, unseen fingers, a
 * sight that folds like a page and clothes with nobody in them. The cloth and the fog are big enough for files of their
 * own ([Cloth], [TrickFog]).
 *
 * What happens in one player's own eyes and ears (the flash, the fold, the deafness) is drawn on the HUD layer or done to
 * the sound engine here, and the server sends it to that player alone.
 */
object Tricks : HudElement {

    private class Figure(val shown: Trick, val life: Int) {
        var age = 0
        val seed = Random.nextLong()
        /** The body as it stood when this came; it may be gone by the next tick. */
        var look: EntityRenderState? = null
        val slick: Slick? get() = cells as? Slick
        var cells: Any? = null
    }

    private class Discharge(val shown: WorldEffectPayload.Current) {
        var age = 0
        val depth = IntArray(shown.points.size).also { depth ->
            shown.parents.forEachIndexed { i, parent -> depth[i] = if (parent < 0) 0 else depth[parent] + 1 }
        }
        val life = (depth.maxOrNull() ?: 0) * CREEP_TICKS + ARC_TICKS
    }

    private val figures = mutableListOf<Figure>()
    private val discharges = mutableListOf<Discharge>()

    /** How far a body has gone down, by entity: read by the render state and by one's own camera. */
    private val falls = HashMap<Int, Fall>()

    private class Fall(val ticks: Int) {
        var age = 0
        /** Where one was looking when one's feet went; one looks there again after. */
        var pitch: Float? = null
        fun at(t: Float) = Sprawl(t, (t - (ticks - RISE_LEAD)) / RISE_TICKS)
        val over: Boolean get() = age > ticks - RISE_LEAD + RISE_TICKS
    }

    /**
     * How a body is thrown at [t] ticks after its feet went, [rise] 0..1 of its getting up. The feet shoot forward first and
     * the back follows them down; the hips strike, then the back, the heels last. One gets up by sitting up first.
     */
    private class Sprawl(t: Float, rise: Float) {
        private val drop = (t / DROP_TICKS).coerceIn(0f, 1f)
        private val stand = ease((rise - 0.4f) / 0.6f)
        /** What of the fall goes on once the hips are down: the back gives once, the heels come after. */
        private val give = if (t > DROP_TICKS) sin(((t - DROP_TICKS) / 5f).coerceIn(0f, 1f) * PI.toFloat()) * 0.06f else 0f
        /** How far back the body leans: 0 upright, 1 flat. */
        val lean = drop.pow(2.2f) - give - ease(rise / 0.6f)
        /** The same for a body that can bend forward to get its weight over its feet. */
        val bend = lean - 0.25f * sin(stand * PI.toFloat())
        /** How high the hips are: 1 standing, 0 on the ground. */
        val hips = 1 - drop * drop + stand
        /** Where the legs point, in radians: 0 down, a quarter turn straight ahead. The feet keep to the ground, but for the kick. */
        val legs = acos(hips.coerceIn(0f, 1f)) + 0.65f * sin(((t / DROP_TICKS - 0.25f) / 1.35f).coerceIn(0f, 1f) * PI.toFloat())
        /** How much of the pose is the fall's and not the body's own. */
        val grip = ease(t / 3f) * (1 - ease((rise - 0.7f) / 0.3f))
        /** The arms fly up and wide, and drop on the ground beside the body. */
        val fling = sin((t / (DROP_TICKS + 3)).coerceIn(0f, 1f) * PI.toFloat())
        val prop = ease(rise / 0.4f)
    }

    private var deaf = 0
    private var deafFor = 0

    val bending: Boolean get() = figures.any { it.shown.kind == Kind.BANG || it.shown.kind == Kind.HAND || it.shown.kind == Kind.REACH || it.shown.kind == Kind.GUST }

    fun accept(payload: Trick) {
        val client = Minecraft.getInstance()
        val level = client.level ?: return
        when (payload.kind) {
            Kind.DEAF -> {
                deaf = payload.ticks
                deafFor = payload.ticks
                client.soundManager.play(SimpleSoundInstance.forUI(SoundEvents.AMETHYST_BLOCK_RESONATE, 2f, 0.5f))
                return
            }
            Kind.FALL -> {
                falls[payload.entity] = Fall(payload.ticks)
                return
            }
            Kind.GUST -> blow(level, payload)
            Kind.BANG -> burst(level, payload.at)
            Kind.REACH -> brush(level, payload)
            Kind.HUSK, Kind.DAZZLE, Kind.PAPER, Kind.SNAP, Kind.FROST, Kind.SLICK, Kind.HAND, Kind.FOLD -> Unit
            Kind.CURTAIN, Kind.RIP, Kind.FOG, Kind.SCATTER, Kind.SEALED, Kind.EYE, Kind.GLASS -> return
        }
        val figure = Figure(payload, life(payload))
        if (payload.kind == Kind.HUSK) {
            figure.look = level.getEntity(payload.entity)?.let { client.entityRenderDispatcher.extractEntity(it, 1f) }
        }
        if (payload.kind == Kind.SLICK) figure.cells = Slick(level, payload.at)
        if (payload.kind == Kind.FROST && payload.ticks > 1) figure.cells = Rime(level, payload.to, Direction.entries[(payload.ticks - 2).coerceIn(0, 5)])
        figures += figure
    }

    fun accept(payload: WorldEffectPayload.Current) {
        discharges += Discharge(payload)
    }

    private fun life(shown: Trick): Int = when (shown.kind) {
        Kind.PAPER -> Trick.FLARE_TICKS + 7
        Kind.DAZZLE -> shown.ticks
        Kind.BANG -> 12
        Kind.SNAP -> Trick.SPARK_TICKS + 3
        Kind.FROST -> (shown.at.distanceTo(shown.to) / Trick.FROST_SPEED).toInt() + if (shown.ticks > 1) RIME_TICKS else CHAIN_TICKS
        Kind.GUST -> 14
        Kind.SLICK -> shown.ticks + SLICK_DRY
        Kind.HAND, Kind.FOLD, Kind.REACH -> shown.ticks
        Kind.HUSK -> HUSK_TICKS
        else -> 1
    }

    fun tick() {
        val client = Minecraft.getInstance()
        figures.removeAll { ++it.age >= it.life }
        discharges.removeAll { ++it.age >= it.life }
        val player = client.player
        falls.entries.removeAll { (id, fall) ->
            fall.age++
            if (player != null && id == player.id) {
                // One's own sight goes up to the sky with one's head, and comes back to where it was.
                val level = fall.pitch ?: player.xRot.also { fall.pitch = it }
                player.xRot = level + (SKYWARDS - level) * fall.at(fall.age.toFloat()).lean.coerceIn(0f, 1f) * if (ClientOptions.reducedMotion) 0.3f else 1f
            }
            if (fall.age == DROP_TICKS.toInt()) client.level?.getEntity(id)?.let(::land)
            fall.over
        }
        if (deaf > 0) {
            deaf--
            muffle(client, if (deaf == 0) 1f else QUIET + (1 - QUIET) * ease(1 - deaf / (deafFor * 0.45f)))
        }
    }

    fun clear() {
        figures.clear()
        discharges.clear()
        falls.clear()
        if (deaf > 0) muffle(Minecraft.getInstance(), 1f)
        deaf = 0
    }

    /** Everything one hears of the world, turned down to [share] of itself; the player's own settings stay where they are. */
    private fun muffle(client: Minecraft, share: Float) = MUFFLED.forEach { client.soundManager.updateCategoryVolume(it, share) }

    // ── A body on its back ───────────────────────────────────────────────────────

    private val SPRAWL: RenderStateDataKey<Sprawl> = RenderStateDataKey.create { "mysteries_above:tumble" }

    @JvmStatic
    fun extract(entity: LivingEntity, state: LivingEntityRenderState, partial: Float) {
        val fall = falls[entity.id]
        state.setData(SPRAWL, fall?.at(fall.age + partial))
        // A body [flail] cannot reach only goes on running with nothing under its legs.
        if (fall == null || state is HumanoidRenderState) return
        val kick = ease((fall.age + partial) / 3) * (1 - (fall.age + partial) / (DROP_TICKS + 5)).coerceIn(0f, 1f)
        state.walkAnimationSpeed = maxOf(state.walkAnimationSpeed, kick * 1.3f)
        state.walkAnimationPos += (fall.age + partial) * 0.9f * kick
    }

    /** The whole body turns about its hips, and they come straight down. One that cannot bend goes down as a board does. */
    @JvmStatic
    fun tumble(state: LivingEntityRenderState, poses: PoseStack) {
        val sprawl = state.getData(SPRAWL) ?: return
        val bends = state is HumanoidRenderState
        val lean = (if (bends) sprawl.bend else sprawl.lean) * FLAT
        val hips = state.boundingBoxHeight * HIPS
        val back = state.boundingBoxWidth * 0.22f
        val height = if (bends) back + (hips - back) * sprawl.hips else hips * cos(lean) + back * sprawl.lean
        poses.translate(0f, height, 0f)
        poses.mulPose(Axis.XP.rotation(lean))
        poses.translate(0f, -hips, 0f)
    }

    /** What a body with arms and legs does with them on its way down and up again. */
    @JvmStatic
    fun flail(model: HumanoidModel<*>, state: HumanoidRenderState) {
        val sprawl = state.getData(SPRAWL) ?: return
        val grip = sprawl.grip
        fun ModelPart.to(x: Float, z: Float) {
            xRot += (x - xRot) * grip
            yRot *= 1 - grip
            zRot += (z - zRot) * grip
        }
        val legs = sprawl.bend * FLAT - sprawl.legs
        val apart = 0.12f + 0.12f * sprawl.fling
        model.rightLeg.to(legs - 0.2f * sprawl.fling, apart)
        model.leftLeg.to(legs + 0.2f * sprawl.fling, -apart)
        // On the ground the arms lie wide; to get up they go behind the back and push.
        val arms = -1.5f * sprawl.fling + 0.7f * sprawl.prop
        val wide = 0.8f + 0.7f * sprawl.fling - 0.5f * sprawl.prop
        model.rightArm.to(arms, wide)
        model.leftArm.to(arms, -wide)
        // The chin goes to the chest: nobody lets their head strike first.
        model.head.to(0.15f + 0.5f * sprawl.fling, 0f)
    }

    private fun land(body: Entity) {
        body.level().playLocalSound(body, SoundEvents.PLAYER_SMALL_FALL, SoundSource.PLAYERS, 1f, 0.8f)
    }

    @JvmStatic
    fun lying(height: Float): Float {
        val player = Minecraft.getInstance().player ?: return height
        val sprawl = falls[player.id]?.let { it.at(it.age.toFloat()) } ?: return height
        val hips = player.bbHeight * HIPS
        return (hips * sprawl.hips + (height - hips) * cos(sprawl.bend * FLAT)).coerceIn(height * 0.22f, height)
    }

    // ── In the world ─────────────────────────────────────────────────────────────

    fun submit(context: LevelRenderContext) {
        if (figures.isEmpty() && discharges.isEmpty()) return
        val client = Minecraft.getInstance()
        val level = client.level ?: return
        val partial = client.deltaTracker.getGameTimeDeltaPartialTick(false)
        val camera = context.levelState().cameraRenderState.pos
        val strokes = Strokes()
        val solids = Solids(level)
        val bends = ArrayList<Bend>()
        for (figure in figures) {
            val t = figure.age + partial
            val shown = figure.shown
            when (shown.kind) {
                Kind.PAPER -> paper(level, strokes, solids, shown, t, partial, figure.seed)
                Kind.SNAP -> snap(level, strokes, shown, t, partial, figure.seed)
                Kind.FROST -> {
                    frost(level, solids, shown, t, partial, figure.seed)
                    (figure.cells as? Rime)?.draw(solids, t - shown.at.distanceTo(shown.to).toFloat() / Trick.FROST_SPEED.toFloat(), camera)
                }
                Kind.SLICK -> figure.slick?.draw(solids, t, shown.ticks, camera)
                Kind.BANG -> {
                    val k = t / 9f
                    if (k < 1) {
                        bends += Bend(shown.at, 3.4, Refraction.Kind.WAVE, 1 - k, 0.15f + 0.85f * easeOut(k))
                        bends += Bend(shown.at, 1.1 * (1 - k * 0.5), Refraction.Kind.LENS, (1 - k) * (1 - k), 1f)
                    }
                }
                Kind.GUST -> gust(strokes, bends, shown, t, camera, figure.seed)
                Kind.HAND -> hand(level, strokes, solids, bends, shown, t, partial, camera)
                Kind.REACH -> reach(level, strokes, solids, bends, shown, t, partial)
                Kind.HUSK -> figure.look?.let { husk(context, level, it, shown.at, camera, t) }
                else -> Unit
            }
        }
        for (discharge in discharges) current(level, strokes, discharge, partial, camera)
        strokes.submit(context)
        solids.submit(context, camera)
        if (bends.isEmpty()) return
        if (!ShaderPacks.inUse && Refraction.ready) {
            context.submitNodeCollector().submitCustomGeometry(context.poseStack(), Refraction.TYPE) { pose, buffer ->
                for (b in bends) Refraction.disc(pose, buffer, camera, b.at, b.radius, b.kind, b.strength, b.rim, b.front, b.tall)
            }
        }
    }

    private const val REACH_PIECES = 9

    private class Bend(val at: Vec3, val radius: Double, val kind: Refraction.Kind, val strength: Float, val front: Float, val tall: Double = 1.0, val rim: Int = 0xFFFFFF)

    /** The fingertips. One's own arm is drawn over the world, so what is in it must stand clear of it: a little up and ahead. */
    private fun fingers(body: Entity, partial: Float): Vec3 {
        val grip = Whips.grip(body, partial)
        if (!Whips.firstPerson(body)) return grip
        val look = body.getViewVector(partial)
        val right = look.cross(Vec3(0.0, 1.0, 0.0)).let { if (it.lengthSqr() < 1e-6) Vec3(1.0, 0.0, 0.0) else it.normalize() }
        return grip.add(right.cross(look).scale(0.17)).add(right.scale(-0.06)).add(look.scale(0.05))
    }

    /** A sheet between the fingers catches at a corner, burns up in three ticks and is light; ash is all that is left. */
    private fun paper(level: ClientLevel, strokes: Strokes, solids: Solids, shown: Trick, t: Float, partial: Float, seed: Long) {
        val body = level.getEntity(shown.entity) ?: return
        val hand = fingers(body, partial)
        val up = Vec3(0.0, 1.0, 0.0)
        val side = body.getViewVector(partial).cross(up).let { if (it.lengthSqr() < 1e-6) Vec3(1.0, 0.0, 0.0) else it.normalize() }
        val small = if (Whips.firstPerson(body)) 0.34 else 1.0
        val burnt = (t / Trick.FLARE_TICKS).coerceIn(0f, 1f)
        val foot = hand.add(0.0, 0.02, 0.0)
        if (burnt < 1f) {
            val wide = side.scale(0.10 * small)
            val top = up.scale(0.26 * small * (1 - burnt * 0.8))
            solids.quad(listOf(foot.subtract(wide), foot.add(wide), foot.add(wide).add(top), foot.subtract(wide).add(top)), 0xFFF0ECE0.toInt())
            strokes.hot(foot.subtract(wide).add(top), foot.add(wide).add(top), argbOf(0xFF9A3C, 1f), PIXEL * 0.7 * small)
        }
        // Rays of the flare: they leap out and thin away.
        val f = (t - Trick.FLARE_TICKS + 1) / 6f
        if (f !in 0f..1f) return
        val random = Random(seed)
        val fade = (1 - f) * (1 - f)
        repeat(18) {
            val a = random.nextDouble() * 2 * PI
            val b = (random.nextDouble() - 0.35) * 1.8
            val way = side.scale(cos(a)).add(up.scale(b)).add(body.getViewVector(partial).scale(sin(a))).normalize()
            val from = 0.05 + 0.5 * easeOut(f) * small
            val long = (0.25 + 0.7 * random.nextDouble()) * small * (1 - f * 0.6)
            strokes.hot(foot.add(way.scale(from)), foot.add(way.scale(from + long)), argbOf(0xFFF3D8, fade), PIXEL * (1.3 - f) * small)
        }
        strokes.hot(foot.add(0.0, -0.12 * small, 0.0), foot.add(0.0, 0.14 * small, 0.0), argbOf(0xFFFFFF, fade), 0.34 * small * (1 - f * 0.5))
    }

    /** A spark where the fingers part, and an ember that hops from there to its mark. */
    private fun snap(level: ClientLevel, strokes: Strokes, shown: Trick, t: Float, partial: Float, seed: Long) {
        val body = level.getEntity(shown.entity) ?: return
        val hand = fingers(body, partial)
        val small = if (Whips.firstPerson(body)) 0.5 else 1.0
        val random = Random(seed + t.toLong())
        val fade = (1 - t / (Trick.SPARK_TICKS + 3)).coerceIn(0f, 1f)
        repeat(6) {
            val way = Vec3(random.nextDouble() - 0.5, random.nextDouble() - 0.3, random.nextDouble() - 0.5).normalize()
            val long = (0.06 + 0.16 * random.nextDouble()) * small
            strokes.hot(hand.add(way.scale(0.03)), hand.add(way.scale(0.03 + long)), argbOf(if (it % 2 == 0) 0xFFE7A0 else 0xFF9A3C, fade), PIXEL * 0.6 * small)
        }
        val k = (t / Trick.SPARK_TICKS).toDouble()
        if (k > 1) return
        val hop = { x: Double -> hand.lerp(shown.to, x).add(0.0, sin(x * PI) * 0.25, 0.0) }
        strokes.hot(hop((k - 0.22).coerceAtLeast(0.0)), hop(k), argbOf(0xFFB457, 0.9f), PIXEL * 0.8)
    }

    /** Crystals sprout one out of another from the palm to the mark at an arrow's speed, stand, and fall apart from the palm on. */
    private fun frost(level: ClientLevel, solids: Solids, shown: Trick, t: Float, partial: Float, seed: Long) {
        val body = level.getEntity(shown.entity)
        val hand = body?.let { fingers(it, partial) } ?: shown.at
        val span = shown.to.subtract(hand)
        val length = span.length()
        if (length < 0.2) return
        val dir = span.scale(1 / length)
        val side = dir.cross(Vec3(0.0, 1.0, 0.0)).let { if (it.lengthSqr() < 1e-6) Vec3(1.0, 0.0, 0.0) else it.normalize() }
        val up = side.cross(dir)
        val random = Random(seed)
        val own = body != null && Whips.firstPerson(body)
        val count = (length / CRYSTAL_STEP).toInt()
        for (i in 0..count) {
            val along = i * CRYSTAL_STEP
            val angle = random.nextDouble() * 2 * PI
            val lean = 0.35 + random.nextDouble() * 0.5
            val size = (0.24 + random.nextDouble() * 0.22) * if (own) (0.35 + along / 3.0).coerceAtMost(1.0) else 1.0
            val born = along / Trick.FROST_SPEED
            val grown = ease(((t - born) / 2.5).toFloat())
            val gone = ease(((t - born - CHAIN_STANDS) / 6).toFloat())
            if (grown <= 0f || gone >= 1f) continue
            val out = side.scale(cos(angle)).add(up.scale(sin(angle)))
            val axis = dir.add(out.scale(lean)).normalize()
            val root = hand.add(dir.scale(along)).add(out.scale(0.03)).add(0.0, -0.35 * gone * gone, 0.0)
            solids.crystal(root, axis, size * grown * (1 - gone * 0.6), size * 0.2, if (i % 3 == 0) 0xE4F6FF else 0xB3E0F8, 0.92f * (1 - gone))
        }
    }

    /** Forks of a discharge along surfaces, spreading outwards from the touch; each leaps anew every tick. */
    private fun current(level: ClientLevel, strokes: Strokes, discharge: Discharge, partial: Float, camera: Vec3) {
        val t = discharge.age + partial
        val hand = level.getEntity(discharge.shown.entity)?.let { fingers(it, partial) }
        discharge.shown.points.forEachIndexed { i, point ->
            val since = t - discharge.depth[i] * CREEP_TICKS
            if (since < 0 || since > ARC_TICKS) return@forEachIndexed
            val parent = discharge.shown.parents[i]
            val from = if (parent < 0) hand ?: return@forEachIndexed else discharge.shown.points[parent]
            // A discharge does not glow evenly: it strikes, dies down and strikes again, weaker.
            val strength = (1 - since / ARC_TICKS) * (if ((discharge.age + i) % 3 == 0) 0.45f else 1f)
            Lashes.bolt(strokes, from, point, discharge.age * 31L + i, strength, SPARK, if (parent < 0) 0.10 else 0.22, camera, forks = i % 3 == 0, solid = true)
        }
    }

    /** Wind one can see only by what it carries, and by a few streaks where it is fastest. */
    private fun gust(strokes: Strokes, bends: MutableList<Bend>, shown: Trick, t: Float, camera: Vec3, seed: Long) {
        val dir = shown.to.normalize()
        val side = dir.cross(Vec3(0.0, 1.0, 0.0)).let { if (it.lengthSqr() < 1e-6) Vec3(1.0, 0.0, 0.0) else it.normalize() }
        val up = side.cross(dir)
        val random = Random(seed)
        val start = shown.at.add(0.0, -0.4, 0.0)
        repeat(11) {
            val angle = random.nextDouble() * 2 * PI
            val spread = 0.12 + 0.42 * random.nextDouble()
            val late = random.nextDouble() * 4
            val long = 1.1 + random.nextDouble() * 1.4
            val head = (t - late) * 1.05
            if (head <= 0) return@repeat
            val at = { x: Double ->
                val a = angle + x * 0.16
                start.add(dir.scale(x)).add(side.scale(cos(a) * spread * x * 0.8 + cos(a) * 0.15)).add(up.scale(sin(a) * spread * x * 0.8 + sin(a) * 0.15))
            }
            var x = maxOf(0.8, head - long)
            val end = minOf(head, 8.0)
            val fade = (1 - head / 12).toFloat().coerceIn(0f, 1f)
            while (x < end) {
                val next = minOf(x + 0.35, end)
                val body = (1 - (head - x) / long).toFloat().coerceIn(0f, 1f)
                val a = at(x)
                strokes.cold(a, at(next), argbOf(0xF2F7F8, 0.62f * fade * body * ((a.distanceTo(camera) - 0.8) / 1.5).toFloat().coerceIn(0f, 1f)), LightCoordsUtil.FULL_BRIGHT, PIXEL * 0.8)
                x = next
            }
        }
        for (k in 0..2) {
            val x = 1.5 + t * 0.85 - k * 1.1
            if (x in 1.0..8.0) bends += Bend(start.add(dir.scale(x)), 0.5 + x * 0.24, Refraction.Kind.HAZE, 0.75f * (1 - t / 14f), 1f)
        }
    }

    /** What a wind picks up on its way: paper out of the sleeve, dust off the ground. */
    private fun blow(level: ClientLevel, shown: Trick) {
        val dir = shown.to.normalize()
        val random = level.random
        repeat(16) {
            val at = shown.at.add(dir.scale(0.8 + random.nextDouble() * 2.5)).add((random.nextDouble() - 0.5) * 0.9, -0.5 + (random.nextDouble() - 0.5) * 0.9, (random.nextDouble() - 0.5) * 0.9)
            val speed = 0.35 + random.nextDouble() * 0.4
            level.addParticle(if (it % 4 == 0) ModParticles.scrap() else ParticleTypes.DUST_PLUME, at.x, at.y, at.z,
                dir.x * speed + (random.nextDouble() - 0.5) * 0.1, dir.y * speed + random.nextDouble() * 0.08, dir.z * speed + (random.nextDouble() - 0.5) * 0.1)
        }
    }

    /** The air a blast that was not there throws out: dust along the ground on every side, and no fire in it. */
    private fun burst(level: ClientLevel, at: Vec3) {
        val random = level.random
        repeat(46) {
            val a = it / 46.0 * 2 * PI + random.nextDouble() * 0.2
            val speed = 0.22 + random.nextDouble() * 0.38
            level.addParticle(if (it % 5 == 0) ParticleTypes.POOF else ParticleTypes.DUST_PLUME, at.x + cos(a) * 0.5, at.y + (random.nextDouble() - 0.4) * 0.5, at.z + sin(a) * 0.5,
                cos(a) * speed, 0.02 + random.nextDouble() * 0.12, sin(a) * speed)
        }
    }

    /**
     * Five dents in the air close on the thing, and leave five prints on it as they pull. The dents have no rim: a rim on
     * each made soap bubbles of them. A faint streak down each finger is what shows them against an even sky or grass.
     */
    private fun hand(level: ClientLevel, strokes: Strokes, solids: Solids, bends: MutableList<Bend>, shown: Trick, t: Float, partial: Float, camera: Vec3) {
        val thing = level.getEntity(shown.entity)
        val at = thing?.getPosition(partial)?.add(0.0, thing.bbHeight * 0.5, 0.0) ?: shown.at
        val size = (thing?.let { maxOf(it.bbWidth, it.bbHeight) * 0.5 } ?: 0.22).coerceIn(0.22, 1.1)
        val pull = shown.to.normalize()
        val across = pull.cross(Vec3(0.0, 1.0, 0.0)).let { if (it.lengthSqr() < 1e-6) Vec3(1.0, 0.0, 0.0) else it.normalize() }
        val up = across.cross(pull)
        val closed = ease(t / 4f)
        // Whoever it brings a big thing to, or to a big thing, would have the fingers across their whole sight: they let go as it comes near.
        val fade = (1 - ease((t - shown.ticks + 5) / 5f)) * ease(((at.distanceTo(camera) / size - 2.4) / 3).toFloat())
        // The palm is on the side the pull comes from; four fingers go over the top and the thumb under.
        val palm = at.add(pull.scale(size * 1.15))
        bends += Bend(palm, size * 0.75, Refraction.Kind.LENS, 0.8f * closed * fade, 1f, rim = 0)
        for (finger in 0..4) {
            val thumb = finger == 4
            val aside = if (thumb) -0.35 else (finger - 1.5) * 0.36
            var last = palm.add(across.scale(aside * size * 1.2))
            for (joint in 1..3) {
                // From spread wide to curled round the thing.
                val bend = joint / 3.0 * (0.55 + 0.45 * closed) * PI * 0.72
                val reach = size * (1.75 - 0.55 * closed)
                val point = at.add(across.scale(aside * size * 2 * (1.35 - 0.35 * closed)))
                    .add(pull.scale(cos(bend) * reach)).add(up.scale(sin(bend) * reach * if (thumb) -1 else 1))
                bends += Bend(point, size * (0.36 - joint * 0.05), Refraction.Kind.LENS, 0.95f * closed * fade, 1f, rim = 0)
                strokes.cold(last, point, argbOf(0xE9E4F6, 0.34f * closed * fade), solids.light(point), size * (0.30 - joint * 0.05))
                last = point
                if (joint == 3 && closed > 0.95f) solids.dot(at.add(point.subtract(at).normalize().scale(size * 1.04)), PIXEL * 1.2, argbOf(0xDCD2F0, 0.75f * fade))
            }
        }
    }

    /**
     * A Traveller's hand on its way out to what it will take: a knot of bent air with four fingers trailing off it, along the
     * straight line from their own hand. Only air again, so a faint streak says where it goes.
     */
    private fun reach(level: ClientLevel, strokes: Strokes, solids: Solids, bends: MutableList<Bend>, shown: Trick, t: Float, partial: Float) {
        val owner = level.getEntity(shown.entity) ?: return
        val from = fingers(owner, partial)
        val way = shown.at.subtract(from)
        val long = way.length()
        if (long < 2) return
        val dir = way.scale(1 / long)
        val across = dir.cross(Vec3(0.0, 1.0, 0.0)).let { if (it.lengthSqr() < 1e-6) Vec3(1.0, 0.0, 0.0) else it.normalize() }
        val head = long * easeOut(t / 4f)
        val tail = long * ease((t - 2f) / (shown.ticks - 2f))
        val fade = 1 - ease((t - 4f) / (shown.ticks - 4f))
        val palm = from.add(dir.scale(head))
        bends += Bend(palm, 0.42, Refraction.Kind.LENS, 0.85f * fade, 1f, rim = 0)
        for (finger in 0..3) {
            val aside = across.scale((finger - 1.5) * 0.13)
            var last = from.add(dir.scale(tail)).add(aside.scale(0.3))
            for (i in 1..REACH_PIECES) {
                val k = i / REACH_PIECES.toDouble()
                // Not a beam: each finger wavers on its own.
                val sway = across.scale(sin(k * 5 + finger * 1.7 + t * 0.4) * 0.07).add(0.0, sin(k * 4 + finger * 2.3) * 0.09, 0.0)
                val point = from.add(dir.scale(tail + (head - tail) * k)).add(aside.scale(0.3 + 0.7 * k)).add(sway.scale(1 - k * 0.6))
                strokes.cold(last, point, argbOf(0xE9E4F6, (0.05f + 0.3f * k.toFloat()) * fade), solids.light(point), 0.02 + 0.035 * k)
                last = point
            }
        }
    }

    /** The hand brushes the ground it passes over: whatever lies there is stirred along the way it went. */
    private fun brush(level: ClientLevel, shown: Trick) {
        val from = level.getEntity(shown.entity)?.position()?.add(0.0, 1.2, 0.0) ?: return
        val way = shown.at.subtract(from)
        val push = way.normalize().scale(0.12)
        for (step in 2..way.length().toInt()) {
            val over = from.add(way.normalize().scale(step.toDouble()))
            val under = (0..2).map { BlockPos.containing(over).below(it) }.firstOrNull { !level.getBlockState(it).getCollisionShape(level, it).isEmpty } ?: continue
            repeat(2) {
                level.addParticle(
                    BlockParticleOption(ParticleTypes.BLOCK, level.getBlockState(under)),
                    over.x + (Random.nextDouble() - 0.5) * 0.7, under.y + 1.05, over.z + (Random.nextDouble() - 0.5) * 0.7, push.x, 0.06, push.z,
                )
            }
        }
    }

    /** The clothes stand a moment longer than whoever was in them, then sink where they stood and are gone. */
    private fun husk(context: LevelRenderContext, level: ClientLevel, look: EntityRenderState, at: Vec3, camera: Vec3, t: Float) {
        val sink = ease(t / HUSK_FALL)
        val fade = 1 - ease((t - HUSK_FALL) / (HUSK_TICKS - HUSK_FALL))
        look.nameTag = null
        look.shadowRadius = 0f
        look.shadowPieces.clear()
        look.lightCoords = LightCoordsUtil.getLightCoords(level, BlockPos.containing(at.add(0.0, 0.5, 0.0)))
        (look as? LivingEntityRenderState)?.let {
            it.isInvisible = true
            it.isInvisibleToPlayer = false
            // The head hangs first.
            it.xRot = 60f * ease(t / 5f)
        }
        val poses = context.poseStack()
        poses.pushPose()
        poses.translate(at.x - camera.x, at.y - camera.y - 0.16 * (1 - fade), at.z - camera.z)
        poses.mulPose(Axis.ZP.rotationDegrees(7f * sin(sink * PI.toFloat())))
        poses.scale(1 + 0.35f * sink, 1 - 0.95f * sink, 1 + 0.35f * sink)
        val dark = (255 - 190 * sink).toInt()
        Echoes.tinted(fade, dark shl 16 or (dark shl 8) or minOf(255, dark + 8)) {
            Minecraft.getInstance().entityRenderDispatcher.submit(look, context.levelState().cameraRenderState, 0.0, 0.0, 0.0, poses, context.submitNodeCollector())
        }
        poses.popPose()
    }

    // ── In one's own eyes ────────────────────────────────────────────────────────

    override fun extractRenderState(graphics: GuiGraphicsExtractor, delta: DeltaTracker) {
        val partial = delta.getGameTimeDeltaPartialTick(false)
        for (figure in figures) {
            val t = figure.age + partial
            when (figure.shown.kind) {
                Kind.DAZZLE -> dazzle(graphics, t, figure.life)
                Kind.FOLD -> fold(graphics, t / figure.life)
                else -> Unit
            }
        }
    }

    /** White and nothing else, and then a sight that comes back slowly. */
    private fun dazzle(graphics: GuiGraphicsExtractor, t: Float, life: Int) {
        val alpha = (1 - ease((t - Trick.WHITE_TICKS) / (life - Trick.WHITE_TICKS))) * if (ClientOptions.reducedMotion) 0.7f else 1f
        if (alpha > 0.01f) graphics.fill(0, 0, graphics.guiWidth(), graphics.guiHeight(), argbOf(0xFFFBF0, alpha))
    }

    /** The sight folds down its middle like a page, and unfolds with another place on it. */
    private fun fold(graphics: GuiGraphicsExtractor, k: Float) {
        val w = graphics.guiWidth()
        val h = graphics.guiHeight()
        val shut = if (k < 0.5f) ease(k * 2) else 1 - ease(k * 2 - 1)
        if (ClientOptions.reducedMotion) {
            graphics.fill(0, 0, w, h, argbOf(0x08060C, 0.8f * shut))
            return
        }
        val reach = (w / 2f * shut).toInt()
        // Each half darkens towards the crease as it turns away from the light.
        for (i in 0 until FOLD_BANDS) {
            val near = i / FOLD_BANDS.toFloat()
            val x0 = reach * i / FOLD_BANDS
            val x1 = reach * (i + 1) / FOLD_BANDS
            val tone = Strands.mix(0x08060C, 0x3A3346, near * near)
            graphics.fill(x0, 0, x1, h, argbOf(tone, 1f))
            graphics.fill(w - x1, 0, w - x0, h, argbOf(tone, 1f))
        }
        if (reach > 2) {
            graphics.fill(reach - 2, 0, reach, h, argbOf(0xD9D2E4, 0.7f))
            graphics.fill(w - reach, 0, w - reach + 2, h, argbOf(0xD9D2E4, 0.7f))
        }
    }

    // ── Small solids ─────────────────────────────────────────────────────────────

    /** Flat-coloured faces lit by the place they are in, collected for one frame. Both sides are written: the type culls. */
    private class Solids(private val level: ClientLevel) {

        private class Face(val corners: List<Vec3>, val argb: Int, val light: Int)

        private val faces = ArrayList<Face>()

        fun light(at: Vec3): Int = LightCoordsUtil.getLightCoords(level, BlockPos.containing(at))

        fun quad(corners: List<Vec3>, argb: Int, light: Int = light(corners[0])) {
            if (argb ushr 24 > 2) faces += Face(corners, argb, light)
        }

        fun dot(at: Vec3, size: Double, argb: Int) {
            val s = size / 2
            quad(listOf(at.add(-s, -s, 0.0), at.add(s, -s, 0.0), at.add(s, s, 0.0), at.add(-s, s, 0.0)), argb)
            quad(listOf(at.add(0.0, -s, -s), at.add(0.0, -s, s), at.add(0.0, s, s), at.add(0.0, s, -s)), argb)
        }

        /** A four-sided shard [long] from its [root] along [axis], widest a third of the way up. */
        fun crystal(root: Vec3, axis: Vec3, long: Double, wide: Double, rgb: Int, alpha: Float) {
            val side = axis.cross(if (abs(axis.y) > 0.9) Vec3(1.0, 0.0, 0.0) else Vec3(0.0, 1.0, 0.0)).normalize()
            val up = side.cross(axis)
            val tip = root.add(axis.scale(long))
            val waist = root.add(axis.scale(long * 0.35))
            val ring = listOf(side, up, side.reverse(), up.reverse()).map { waist.add(it.scale(wide)) }
            val light = light(waist)
            for (i in 0..3) {
                val a = ring[i]
                val b = ring[(i + 1) % 4]
                // Four facets of one stone: each takes the light its own way.
                val argb = argbOf(Strands.mix(0x4E86B0, rgb, SHADES[i]), alpha)
                quad(listOf(a, b, tip, tip), argb, light)
                quad(listOf(b, a, root, root), argb, light)
            }
        }

        fun submit(context: LevelRenderContext, camera: Vec3) {
            if (faces.isEmpty()) return
            context.submitNodeCollector().submitCustomGeometry(context.poseStack(), RenderTypes.textBackground()) { pose, buffer ->
                for (face in faces) {
                    for (c in face.corners) vertex(pose, buffer, c.subtract(camera), face)
                    for (c in face.corners.asReversed()) vertex(pose, buffer, c.subtract(camera), face)
                }
            }
        }

        private fun vertex(pose: PoseStack.Pose, buffer: VertexConsumer, at: Vec3, face: Face) {
            buffer.addVertex(pose, at.x.toFloat(), at.y.toFloat(), at.z.toFloat()).setColor(face.argb).setLight(face.light)
        }

        private companion object {
            val SHADES = floatArrayOf(1f, 0.8f, 0.35f, 0.6f)
        }
    }

    /** Rime on a block's face round where the ice struck: it creeps out over the pixels and melts back. */
    private class Rime(level: ClientLevel, at: Vec3, face: Direction) {

        private class Cell(val at: Vec3, val when_: Float, val bright: Int)

        private val across = if (face.axis == Direction.Axis.Y) Vec3(1.0, 0.0, 0.0) else Vec3(0.0, 1.0, 0.0)
        private val along = across.cross(face.unitVec3)
        private val cells = ArrayList<Cell>()

        init {
            val out = face.unitVec3
            val half = (RIME_RADIUS / GRAIN).toInt()
            val snap = { v: Double -> (floor(v / GRAIN) + 0.5) * GRAIN }
            val base = Vec3(if (face.stepX != 0) at.x else snap(at.x), if (face.stepY != 0) at.y else snap(at.y), if (face.stepZ != 0) at.z else snap(at.z))
            for (i in -half..half) for (j in -half..half) {
                val r = sqrt((i * i + j * j).toDouble()) * GRAIN / RIME_RADIUS
                if (r > 1) continue
                val p = base.add(across.scale(i * GRAIN)).add(along.scale(j * GRAIN))
                // Branches: rime runs out in feathers, not in a disc.
                val angle = kotlin.math.atan2(j.toDouble(), i.toDouble())
                val feather = abs(sin(angle * 3 + 0.6)) * 0.45 + noise(i, j) * 0.4
                if (r > 0.25 && feather < r * 0.75) continue
                val behind = BlockPos.containing(p.subtract(out.scale(0.1)))
                val front = BlockPos.containing(p.add(out.scale(0.1)))
                if (!level.getBlockState(behind).isSolid || level.getBlockState(front).isSolid) continue
                cells += Cell(p.add(out.scale(0.012)), r.toFloat(), (noise(j, i) * 3).toInt())
            }
        }

        fun draw(solids: Solids, t: Float, camera: Vec3) {
            if (t < 0) return
            val out = ease(t / 9f) * 1.05f
            val melt = ((t - RIME_STANDS) / (RIME_TICKS - RIME_STANDS)).coerceIn(0f, 1f)
            val a = across.scale(GRAIN / 2)
            val b = along.scale(GRAIN / 2)
            for (cell in cells) {
                if (cell.when_ > out || 1 - cell.when_ < melt) continue
                solids.quad(
                    listOf(cell.at.subtract(a).subtract(b), cell.at.add(a).subtract(b), cell.at.add(a).add(b), cell.at.subtract(a).add(b)),
                    argbOf(RIME[cell.bright], (0.88f - 0.35f * cell.when_) * (1 - 0.4f * melt)),
                )
            }
        }
    }

    /** Grease on the ground: a dark wet film in pixels, with a gleam that slides over it as one moves. */
    private class Slick(level: ClientLevel, val at: Vec3) {

        private class Cell(val at: Vec3, val r: Float, val noise: Float)

        private val cells = ArrayList<Cell>()

        init {
            val half = (Trick.SLICK_RADIUS / GRAIN).toInt()
            val x0 = floor(at.x / GRAIN) * GRAIN
            val z0 = floor(at.z / GRAIN) * GRAIN
            val heights = HashMap<BlockPos, Double?>()
            for (i in -half..half) for (j in -half..half) {
                val x = x0 + (i + 0.5) * GRAIN
                val z = z0 + (j + 0.5) * GRAIN
                val angle = kotlin.math.atan2(j.toDouble(), i.toDouble())
                // A spill has no straight edge.
                val r = sqrt((x - at.x) * (x - at.x) + (z - at.z) * (z - at.z)) / (Trick.SLICK_RADIUS * (0.86 + 0.10 * sin(angle * 3 + 1) + 0.05 * sin(angle * 7)))
                if (r > 1) continue
                val y = heights.getOrPut(BlockPos.containing(x, at.y, z)) { ground(level, it(x, at.y, z)) } ?: continue
                cells += Cell(Vec3(x, y + 0.013, z), r.toFloat(), noise(i, j).toFloat())
            }
        }

        private fun it(x: Double, y: Double, z: Double) = BlockPos.containing(x, y + 0.01, z)

        private fun ground(level: ClientLevel, pos: BlockPos): Double? {
            for (dy in 0 downTo -2) {
                val p = pos.above(dy)
                val shape = level.getBlockState(p).getCollisionShape(level, p)
                if (!shape.isEmpty) return p.y + shape.max(Direction.Axis.Y)
            }
            return null
        }

        fun draw(solids: Solids, t: Float, ticks: Int, camera: Vec3) {
            val spread = ease(t / Trick.SLICK_SPREAD) * 1.02f
            val dry = ((t - ticks) / SLICK_DRY).coerceIn(0f, 1f)
            val h = GRAIN / 2
            for (cell in cells) {
                if (cell.r > spread || 1 - cell.r < dry) continue
                val p = cell.at
                val to = camera.subtract(p)
                val flat = to.horizontalDistance()
                // The gleam lies where the sky would be mirrored: it runs towards whoever looks, and breaks up into pixels.
                val band = sin((p.x + p.z) * 1.9 + (to.x - to.z) * 0.35 + t * 0.05) + 0.55 * sin((p.x - p.z) * 3.1 - (to.x + to.z) * 0.22)
                val graze = (flat / (flat + to.y.coerceAtLeast(0.2) * 1.4))
                val gleam = band * 0.5 + cell.noise * 0.5 + graze * 0.55
                val rim = cell.r > spread - 0.07f
                val argb = when {
                    gleam > 1.12 -> argbOf(0xF6FBFF, 0.78f)
                    gleam > 0.86 -> argbOf(0xC6D8E4, 0.42f)
                    rim -> argbOf(0xDCE8EE, 0.32f)
                    else -> argbOf(0x26323C, 0.34f)
                }
                solids.quad(listOf(Vec3(p.x - h, p.y, p.z - h), Vec3(p.x + h, p.y, p.z - h), Vec3(p.x + h, p.y, p.z + h), Vec3(p.x - h, p.y, p.z + h)), argb)
            }
        }
    }

    private fun noise(i: Int, j: Int): Double = (sin(i * 127.1 + j * 311.7) * 43758.5453).let { it - floor(it) }

    private fun ease(t: Float): Float = t.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
    private fun easeOut(t: Float): Float = t.coerceIn(0f, 1f).let { 1 - (1 - it) * (1 - it) }

    /** A pixel of rime and of grease, in blocks. */
    private const val GRAIN = 0.125
    private const val RIME_RADIUS = 1.25
    private const val RIME_STANDS = 50f
    private const val RIME_TICKS = 110
    private val RIME = intArrayOf(0xFFFFFF, 0xDDF1FB, 0xB9DDF2, 0xB9DDF2)
    private const val CRYSTAL_STEP = 0.2
    private const val CHAIN_STANDS = 9.0
    private const val CHAIN_TICKS = 18
    private const val SLICK_DRY = 14
    private const val CREEP_TICKS = 1
    private const val ARC_TICKS = 9
    private const val SPARK = 0x3F8CFF
    private const val HUSK_FALL = 11f
    private const val HUSK_TICKS = 24
    private const val DROP_TICKS = 8f
    /** Getting up takes this long, and begins this long before the body is let go. */
    private const val RISE_TICKS = 13f
    private const val RISE_LEAD = 6
    /** A body flat on its back, in radians, and how high its hips are, of its height. */
    private const val FLAT = 1.536f
    private const val HIPS = 0.39f
    private const val SKYWARDS = -68f
    private const val FOLD_BANDS = 14
    private const val QUIET = 0.12f
    /** The music is not in the world, and neither are the buttons. */
    private val MUFFLED = SoundSource.entries - setOf(SoundSource.MASTER, SoundSource.MUSIC, SoundSource.UI, SoundSource.VOICE)
}
