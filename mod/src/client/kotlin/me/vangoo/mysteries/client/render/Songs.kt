package me.vangoo.mysteries.client.render

import net.minecraft.world.phys.AABB
import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import me.vangoo.mysteries.client.render.Waters.Companion.ease
import me.vangoo.mysteries.client.render.arts.chance
import me.vangoo.mysteries.net.payload.TyrantShape
import me.vangoo.mysteries.net.payload.TyrantShape.Voice
import me.vangoo.mysteries.net.payload.VisionaryShape.Mind.Lens
import me.vangoo.mysteries.pathways.tyrant.Song
import me.vangoo.mysteries.pathways.visionary.Psyche
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.model.Model
import net.minecraft.client.model.geom.ModelLayers
import net.minecraft.client.model.player.PlayerModel
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.entity.state.AvatarRenderState
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.util.Mth
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The voice of an Ocean Songster. A voice is not seen; what is seen is water, for the sea hears it first: with every wave of the
 * song a swell runs out over the ground and the dew on it leaps, and at the mouth the air bends. Each song goes through the water in
 * its own way: a charm in slow broad rings, a discord in torn ones that run into each other, a thunder holds every drop in the
 * air for as long as the breath is drawn, and the call of the sea wakes shadows in the depth.
 *
 * For a listener ([Psyche.Sway]) it is also their own head that turns, and in a discord everybody is one and the same shadow.
 */
object Songs {

    private class Dew(val at: Vec3, val far: Double, val size: Double, val seed: Int)

    /** One wave on its way, and the dew that waits for it. */
    private class Wave(val body: Int, val voice: Voice.Kind, val at: Vec3, val second: Vec3?, val seed: Int, val dew: List<Dew>, val floor: Tides.Ground) {
        var age = 0
        val speed = if (voice == Voice.Kind.THUNDER) 1.9 else Voice.SPEED
    }

    private class Singer(val voice: Voice.Kind) {
        var age = 0
        var there = 0f
        var beat = 100
        var held: List<Dew> = emptyList()
    }

    private class Shade(val told: TyrantShape.Rise, val floor: Tides.Ground) { var age = 0 }

    private val waves = ArrayList<Wave>()
    private val singers = HashMap<Int, Singer>()
    private val shades = ArrayList<Shade>()
    private var dark = 0f

    val bending: Boolean get() = waves.isNotEmpty()

    fun accept(payload: Voice) {
        val level = Minecraft.getInstance().level ?: return
        val body = level.getEntity(payload.body) ?: return
        val singer = singers[payload.body]
        if (payload.wave == Voice.BROKEN) {
            // The held breath is lost, and the water with it.
            singer?.held?.forEach { Tides.fling(it.at.add(0.0, lift(it, singer.age.toDouble()), 0.0), Vec3.ZERO, it.at.y, it.size) }
            singer?.held = emptyList()
            return
        }
        singer?.beat = 0
        if (payload.voice == Voice.Kind.THUNDER) {
            val r = level.random
            singer?.held?.forEach { dew ->
                val out = dew.at.subtract(body.position()).multiply(1.0, 0.0, 1.0).normalize()
                Tides.fling(dew.at.add(0.0, lift(dew, singer.age.toDouble()), 0.0), out.scale(0.45 + 0.35 * r.nextDouble()).add(0.0, 0.05 + 0.16 * r.nextDouble(), 0.0), dew.at.y - 0.5, dew.size)
            }
            singer?.held = emptyList()
        }
        // A discord has no one middle: a second ring comes from beside, and they run into one another.
        val second = if (payload.voice != Voice.Kind.DISCORD) null else (level.random.nextDouble() * 2 * PI).let { body.position().add(cos(it) * 3.2, 0.0, sin(it) * 3.2) }
        waves += Wave(payload.body, payload.voice, body.position(), second, level.random.nextInt(1000), if (payload.voice == Voice.Kind.THUNDER) emptyList() else dew(level, body, Voice.RADIUS, 150), Tides.Ground(level, body.y))
    }

    fun accept(payload: TyrantShape.Rise) { shades += Shade(payload, Tides.Ground(Minecraft.getInstance().level ?: return, payload.at.y)) }

    private fun dew(level: ClientLevel, body: Entity, reach: Double, many: Int): List<Dew> {
        val r = level.random
        val floor = Tides.Ground(level, body.y)
        return (0 until many).mapNotNull {
            val a = r.nextDouble() * 2 * PI
            val far = 0.8 + (reach - 0.8) * r.nextDouble().let { q -> 0.4 * q + 0.6 * sqrt(q) }
            val (x, z) = body.x + cos(a) * far to body.z + sin(a) * far
            val y = floor.at(x, z)
            if (y <= body.y - 0.99) null else Dew(Vec3(x, y, z), far, (if (r.nextInt(3) == 0) 2 else 1) / 16.0, r.nextInt(1000))
        }
    }

    fun clear() {
        waves.clear(); singers.clear(); shades.clear(); dark = 0f
    }

    fun tick() {
        val client = Minecraft.getInstance()
        val level = client.level ?: return clear()
        for (player in level.players()) {
            val voice = Song.of(player)
            val mine = singers[player.id]
            if (voice != null && (mine == null || mine.voice != voice)) singers[player.id] = Singer(voice).also { if (voice == Voice.Kind.THUNDER) it.held = dew(level, player, 6.5, 150) }
        }
        singers.entries.removeIf { (id, singer) ->
            val body = level.getEntity(id)
            singer.age++
            singer.beat++
            singer.there = (singer.there + if (body != null && Song.of(body) == singer.voice) 0.14f else -0.12f).coerceIn(0f, 1f)
            singer.there <= 0f
        }
        for (wave in waves) {
            wave.age++
            if (wave.voice != Voice.Kind.THUNDER) breaks(level, wave)
        }
        waves.removeIf { it.age * it.speed > Voice.RADIUS + 9 }
        for (shade in shades) {
            shade.age++
            val r = level.random
            if (shade.age % 2 == 0) shade.told.let { level.addParticle(ParticleTypes.BUBBLE, it.at.x + (r.nextDouble() - 0.5) * it.size, it.at.y - 0.35, it.at.z + (r.nextDouble() - 0.5) * it.size, 0.0, 0.05, 0.0) }
        }
        shades.removeIf { it.age > TyrantShape.Rise.TICKS + 12 }
        val sway = client.player?.getAttached(Psyche.SWAY)
        dark = (dark + if (sway?.kind == Psyche.Sway.Kind.SHADOWS) 0.1f else -0.07f).coerceIn(0f, 1f)
        if (sway?.kind == Psyche.Sway.Kind.FOLLOW) MindLens.look(Lens.UNWIND, sway.entity, 10)
    }

    /** Whoever stands near the singer has the wave break on them. */
    private fun breaks(level: ClientLevel, wave: Wave) {
        val (was, now) = (wave.age - 1) * wave.speed to wave.age * wave.speed
        if (was > Voice.NEAR) return
        val r = level.random
        for (body in level.getEntitiesOfClass(LivingEntity::class.java, AABB.ofSize(wave.at, Voice.NEAR * 2, 4.0, Voice.NEAR * 2)) { it.id != wave.body && it.isAlive && !it.isSpectator }) {
            val out = body.position().subtract(wave.at).multiply(1.0, 0.0, 1.0)
            val far = out.length()
            if (far <= was || far > now || far > Voice.NEAR) continue
            val way = out.scale(1 / far.coerceAtLeast(0.1))
            val side = Vec3(-way.z, 0.0, way.x)
            val hard = 1 - far / (Voice.NEAR + 3)
            repeat((26 * hard).toInt() + 6) {
                val off = (r.nextDouble() - 0.5) * 2 * (body.bbWidth / 2 + 0.25)
                Tides.fling(body.position().subtract(way.scale(body.bbWidth / 2.0 + 0.15)).add(side.scale(off)).add(0.0, 0.05 + 0.35 * r.nextDouble(), 0.0), side.scale(off * 0.16).add(way.scale(-0.03 + 0.1 * r.nextDouble())).add(0.0, (0.1 + 0.26 * r.nextDouble()) * hard + 0.05, 0.0), body.y - 0.5, (1 + r.nextInt(2)) / 16.0)
            }
        }
    }

    /** How high a drop is held by a drawn breath, [age] ticks in: it goes up, and then it hangs and only trembles. */
    private fun lift(dew: Dew, age: Double) = (0.35 + 1.25 * chance(dew.seed, 1, 1)) * ease((age - 3 - 4 * chance(dew.seed, 2, 2)) / 9) + 0.012 * sin(age * 2.3 + dew.seed)

    // ── The listener ─────────────────────────────────────────────────────────

    /** The local player's head goes round to the voice; it is a strong hand and not a jerk, and the mouse works against it. */
    private fun turn(partial: Float) {
        val player = Minecraft.getInstance().player ?: return
        val sway = player.getAttached(Psyche.SWAY)
        val now = player.tickCount + partial
        val step = (now - turned).coerceIn(0f, 2f)
        turned = now
        val rate = when (sway?.kind) { Psyche.Sway.Kind.TURN -> 9f; Psyche.Sway.Kind.FOLLOW -> 5f; else -> return } * step
        val to = player.level().getEntity(sway.entity)?.getEyePosition(partial)?.subtract(player.getEyePosition(partial)) ?: return
        val yaw = Mth.wrapDegrees(Math.toDegrees(Mth.atan2(-to.x, to.z)).toFloat() - player.yRot)
        val pitch = -Math.toDegrees(Mth.atan2(to.y, sqrt(to.x * to.x + to.z * to.z))).toFloat() - player.xRot
        // Vanilla turns by the mouse, by 0.15 of a degree.
        player.turn((yaw * 0.25f).coerceIn(-rate, rate) / 0.15, (pitch * 0.25f).coerceIn(-rate, rate) / 0.15)
    }

    private var turned = 0f

    private val figure by lazy { PlayerModel(Minecraft.getInstance().entityModels.bakeLayer(ModelLayers.PLAYER), false) }
    private val stance = AvatarRenderState()

    /**
     * For ears in a discord everybody is the same shadow: whoever [state] is, one dark figure of a man walks there. `true`: there is
     * nothing else to draw of them.
     */
    @JvmStatic
    fun shadow(state: LivingEntityRenderState, pose: PoseStack, collector: SubmitNodeCollector): Boolean {
        if (dark <= 0f || state.isInvisible || ShaderPacks.shadowPass || (state as? AvatarRenderState)?.id == Minecraft.getInstance().player?.id) return false
        stance.bodyRot = state.bodyRot
        stance.yRot = state.yRot
        stance.xRot = state.xRot
        stance.walkAnimationPos = state.walkAnimationPos
        stance.walkAnimationSpeed = state.walkAnimationSpeed
        stance.ageInTicks = state.ageInTicks
        for (part in listOf(figure.jacket, figure.leftSleeve, figure.rightSleeve, figure.leftPants, figure.rightPants, figure.hat)) part.skipDraw = true
        pose.pushPose()
        pose.mulPose(Axis.YP.rotationDegrees(180 - state.bodyRot))
        // Its edges are never quite in one place.
        val sway = 1.03f + 0.02f * sin(state.ageInTicks * 0.31f)
        pose.scale(-sway, -sway, sway)
        pose.translate(0f, -1.501f, 0f)
        collector.submitModel(figure, stance, pose, RenderTypes.entityTranslucent(Plaster.PLAIN), 0, OverlayTexture.NO_OVERLAY, argbOf(0x0A0C12, dark), null, 0, null)
        pose.popPose()
        return dark >= 1f
    }

    // ── The singer ───────────────────────────────────────────────────────────

    /** [there]: how much they are at it; [beat]: ticks since the last wave of the voice left them. */
    private class Shown(val voice: Voice.Kind, val age: Float, val there: Float, val beat: Float)

    private val SHOWN: RenderStateDataKey<Shown> = RenderStateDataKey.create { "mysteries_above:sings" }

    @JvmStatic
    fun extract(entity: LivingEntity, state: LivingEntityRenderState, partial: Float) = state.setData(SHOWN, singers[entity.id]?.let { Shown(it.voice, it.age + partial, it.there, it.beat + partial) })

    internal fun bend(model: Model<*>, state: Any?) {
        val how = (state as? LivingEntityRenderState)?.getData(SHOWN) ?: return
        val root = model.root()
        if (!root.hasChild("right_arm") || !root.hasChild("left_arm") || !root.hasChild("head") || !root.hasChild("body")) return
        val out = (ease(how.beat / 3.0) * (1 - ease((how.beat - 4) / 12.0))).toFloat()
        val sway = sin(how.age * 0.16f)
        fun arms(x: Float, z: Float, much: Float) = listOf("right_arm" to 1f, "left_arm" to -1f).forEach { (name, side) -> root.getChild(name).let {
            it.xRot = Mth.lerp(much, it.xRot, x + 0.08f * sway * side)
            it.zRot = Mth.lerp(much, it.zRot, side * z)
        } }
        val head = root.getChild("head")
        val body = root.getChild("body")
        when (how.voice) {
            // Open hands, and the whole body rocks a little with it.
            Voice.Kind.CHARM -> { arms(-0.75f - 0.25f * out, 0.55f + 0.2f * out, how.there); head.zRot += 0.13f * sway * how.there; head.xRot -= 0.16f * how.there }
            Voice.Kind.DISCORD -> { arms(-1.9f + 0.5f * out, 0.75f, how.there); head.xRot -= (0.35f - 0.5f * out) * how.there; head.zRot += 0.09f * sin(how.age * 1.7f) * how.there }
            // One hand calls it out of the deep.
            Voice.Kind.SEA -> { arms(-0.2f, 0.25f, how.there); root.getChild("right_arm").let { it.xRot = Mth.lerp(how.there, it.xRot, -1.75f - 0.55f * out) }; head.xRot += 0.1f * how.there }
            Voice.Kind.THUNDER -> {
                val drawn = (ease(how.age / 14.0) * (1 - ease(if (how.beat < 60) how.beat / 2.0 else 0.0))).toFloat() * how.there
                arms(0.65f, 0.5f, drawn)
                body.zScale *= 1 + 0.32f * drawn; body.xScale *= 1 + 0.12f * drawn
                head.xRot += -0.6f * drawn + 0.35f * out
                if (out > 0f) arms(0.35f, 0.95f, out)
            }
        }
        body.zScale *= 1 + 0.09f * (1 - out) * how.there
    }

    // ── Drawing ──────────────────────────────────────────────────────────────

    fun submit(context: LevelRenderContext) {
        val client = Minecraft.getInstance()
        val level = client.level ?: return
        val partial = client.deltaTracker.getGameTimeDeltaPartialTick(false)
        turn(partial)
        if (waves.isEmpty() && singers.isEmpty() && shades.isEmpty()) return
        val camera = context.levelState().cameraRenderState.pos
        for (wave in waves) {
            val age = wave.age + partial.toDouble()
            val front = age * wave.speed
            val worn = 1 - ease((front - Voice.RADIUS + 5) / 6)
            // Near the singer it is a surf.
            val surf = worn * (1 + 1.5 * ease(front / 1.5) * (1 - ease((front - Voice.NEAR * 0.4) / (Voice.NEAR * 0.7))))
            Waters(wave.at, camera).apply {
                when (wave.voice) {
                    Voice.Kind.CHARM -> { ripple(wave.at, front, 0.17 * surf, 1.5, age, wave.seed, 0.0, wave.floor::at); ripple(wave.at, front - 2.6, 0.09 * worn, 1.2, age, wave.seed + 3, 0.0, wave.floor::at) }
                    Voice.Kind.DISCORD -> { ripple(wave.at, front, 0.3 * surf, 0.85, age, wave.seed, 1.0, wave.floor::at); wave.second?.let { ripple(it, front * 0.8, 0.26 * worn, 0.7, age, wave.seed + 5, 1.0, wave.floor::at) } }
                    Voice.Kind.THUNDER -> ripple(wave.at, front, 0.75 * worn, 1.5, age, wave.seed, 0.45, wave.floor::at)
                    Voice.Kind.SEA -> ripple(wave.at, front, 0.17 * surf, 1.1, age, wave.seed, 0.0, wave.floor::at)
                }
                for (dew in wave.dew) leap(wave, dew, age)
            }.submit(context.poseStack(), context.submitNodeCollector(), camera, Waters.lit(level, wave.at.add(0.0, 0.5, 0.0), wave.at.add(0.0, 1.5, 0.0)), worn.toFloat(), film = true)
        }
        for (singer in singers.values) if (singer.held.isNotEmpty()) Waters(singer.held[0].at, camera).apply {
            val age = singer.age + partial.toDouble()
            for (dew in singer.held) drop(dew.at.add(0.0, 0.04 + lift(dew, age), 0.0), dew.size * ease(age / 5), DEWS[dew.seed % DEWS.size])
        }.submit(context.poseStack(), context.submitNodeCollector(), camera, Waters.lit(level, singer.held[0].at.add(0.0, 0.5, 0.0)))
        for (shade in shades) rise(context, level, shade, shade.age + partial.toDouble())
        mouths(context, level, camera, partial)
    }

    /** A drop of dew comes out on the ground before the wave is there, leaps as it goes by, and is gone. */
    private fun Waters.leap(wave: Wave, dew: Dew, age: Double) {
        val t = age - dew.far / wave.speed
        if (t < -8) return
        val span = if (wave.voice == Voice.Kind.CHARM) 13.0 else 8.0
        val high = when (wave.voice) { Voice.Kind.CHARM -> 0.4; Voice.Kind.DISCORD -> 0.75; else -> 0.3 } * (0.5 + 0.8 * chance(dew.seed, 3, 3))
        val q = (t / span).coerceIn(0.0, 1.0)
        val up = 4 * high * q * (1 - q)
        val size = dew.size * ease((t + 8) / 5) * (1 - ease((t - span) / 4))
        if (size < 0.01) return
        // A discord throws it about, a charm lets it down where it was.
        val jolt = if (wave.voice == Voice.Kind.DISCORD) 0.35 * q else 0.0
        val a = dew.seed * 1.7
        drop(dew.at.add(cos(a) * jolt, 0.04 + up + 0.02 * abs(sin(age * 1.9 + dew.seed)) * (1 - ease(t)), sin(a) * jolt), size, DEWS[dew.seed % DEWS.size])
    }

    /** At the mouth the air bends, in rings that open as they go from it. */
    private fun mouths(context: LevelRenderContext, level: ClientLevel, camera: Vec3, partial: Float) {
        if (waves.isEmpty() || ShaderPacks.inUse || !Refraction.ready) return
        val live = waves.mapNotNull { wave -> level.getEntity(wave.body)?.let { wave to it } }
        context.submitNodeCollector().submitCustomGeometry(context.poseStack(), Refraction.TYPE) { pose, buffer ->
            for ((wave, body) in live) {
                val loud = wave.voice == Voice.Kind.THUNDER
                val t = (wave.age + partial.toDouble()) / if (loud) 9 else 13
                if (t >= 1) continue
                val own = Whips.firstPerson(body)
                val look = body.getViewVector(partial)
                val at = body.getEyePosition(partial).add(look.scale((if (own) 2.2 else 0.35) + 1.6 * t)).add(0.0, -0.12, 0.0)
                val strength = (if (loud) 1.0 else if (wave.voice == Voice.Kind.DISCORD) 0.75 else 0.5) * (1 - ease((t - 0.5) * 2)) * if (own) 0.55 else 1.0
                Refraction.disc(pose, buffer, camera, at, if (loud) 4.5 else 1.9, Refraction.Kind.WAVE, strength.toFloat(), 0xCFEFF0, t.toFloat())
            }
        }
    }

    /** Something dark comes up under the face of the water, and the water swells over it. */
    private fun rise(context: LevelRenderContext, level: ClientLevel, shade: Shade, age: Double) {
        val told = shade.told
        val t = age / TyrantShape.Rise.TICKS
        val there = ease(t * 1.4) * (1 - ease((t - 1) * 3))
        val wide = told.size * (0.45 + 0.75 * ease(t))
        Thunders.stain(context, level, told.at.add(0.12 * sin(age * 0.3), 0.0, 0.12 * cos(age * 0.25)), wide * 1.25, 0x04101A, shade.floor, lift = 0.02) { q, i, k -> (0.8 * there * (1 - ease((q - 0.35 - 0.12 * chance(i, k, 3)) / 0.55))).toFloat() }
        val camera = context.levelState().cameraRenderState.pos
        if (t > 0.45) Waters(told.at, camera).apply {
            ripple(told.at, wide * (0.6 + 1.7 * (t - 0.45)), 0.12 * there, 0.5, age, 7, 0.15, shade.floor::at)
        }.submit(context.poseStack(), context.submitNodeCollector(), camera, Waters.lit(level, told.at.add(0.0, 0.5, 0.0)), there.toFloat(), film = true)
    }

    private val DEWS = intArrayOf(0xCFEFF0, 0xA8DADF, 0xFFFFFF, 0x86BCC8)
}
