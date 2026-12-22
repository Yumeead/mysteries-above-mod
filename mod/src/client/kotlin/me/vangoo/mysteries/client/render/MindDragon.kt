package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import me.vangoo.domain.PathwayBranding
import me.vangoo.mysteries.effect.ModParticles
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Mind
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.BlockParticleOption
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.util.LightCoordsUtil
import net.minecraft.util.Mth
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.Vec3
import org.joml.Quaternionf
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The Mental Dragon of Awe (Visionary plan, §6.6): a grey-white dragon the size of a house, standing on the ground
 * beyond the caster, its neck arched over them and its eyes on whoever it strikes, wherever they go. It is in the mind of the
 * one who sees it, so each sees it facing *them*, the caster between the two; the caster sees a pale shape of it at
 * their own back, looking at whoever is nearest.
 *
 * | ticks | what it does |
 * |---|---|
 * | 0–4 | mist creeps out along the ground; two eyes open in it, low, over the caster's shoulder |
 * | 4–18 | the dragon comes out of the mist scale by scale, from the eyes back, getting up off the ground as it does; the wings open |
 * | 12–22 | it rears, forefeet off the ground, wings raised, and fills its chest |
 * | 25 | the forefeet come down and it roars into the viewer's face: the camera jolts ([shake]), the ground flies, bent air runs out of the jaws |
 * | then | the jaws close, the head sinks to stare: it breathes, the wings and tail stir, the eyes follow |
 * | last 24 | it goes as it came, from the tips of tail and wings inward, the eyes last |
 *
 * Its body is [DragonBody]'s: one skin, no boxes. What makes it come and go by scales is vanilla's dissolve material, a
 * cutout whose threshold is a texture: the body is opaque and lit like any creature all the while.
 */
object MindDragon {

    private class Loom(val caster: Int, var ticks: Int, val pale: Boolean) {
        var age = 0

        /** Its viewer had braced for it: it goes without a roar. */
        var braced = false
        var stand: Stand? = null
        val body = DragonBody()

        /** Seen by one it roars at: the caster's pale shape and a braced mind's are not. */
        val struck get() = !pale && !braced
    }

    /** Where it stands: chosen once, as it comes. It is on the ground, and the caster walking off does not drag it along. */
    private class Stand(val at: Vec3, val forward: Vec3, val ground: FloatArray, val prey: Int?) {
        val side = Vec3(forward.z, 0.0, -forward.x)

        fun world(p: Vec3): Vec3 = at.add(side.scale(p.x * SIZE)).add(0.0, p.y * SIZE, 0.0).add(forward.scale(p.z * SIZE))

        fun local(p: Vec3): Vec3 = p.subtract(at).scale(1 / SIZE).let { Vec3(it.dot(side), it.y, it.dot(forward)) }
    }

    private val looms = mutableListOf<Loom>()

    /** Whether its roar bends the air now: the frame has to be copied for it. */
    val bending: Boolean get() = looms.any { it.struck && it.age.toFloat() in ROAR - 1..ROAR + WAVE_TICKS + WAVE_GAP }

    fun accept(payload: Mind) {
        val standing = looms.firstOrNull { it.caster == payload.to }
        if (payload.ticks <= Mind.BRACED_TICKS) {
            standing?.let { it.braced = true; it.ticks = it.age + payload.ticks }
            return
        }
        looms.removeAll { it === standing }
        looms += Loom(payload.to, payload.ticks, payload.detail == Mind.PALE)
    }

    fun tick() {
        for (loom in looms) stir(loom)
        looms.removeAll { ++it.age >= it.ticks }
    }

    fun clear() = looms.clear()

    fun submit(context: LevelRenderContext) {
        if (looms.isEmpty()) return
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val partial = mc.deltaTracker.getGameTimeDeltaPartialTick(false)
        val camera = context.levelState().cameraRenderState.pos
        val poses = context.poseStack()
        val collector = context.submitNodeCollector()

        for (loom in looms) {
            val stand = loom.stand ?: settle(level, loom, camera)?.also { loom.stand = it } ?: continue
            val age = loom.age + partial
            val going = leaving(loom, age)
            val formed = min(ease((age - 2) / FORM_TICKS), 1 - going)
            val prey = stand.prey?.let { level.getEntity(it) }?.getEyePosition(partial)
            val body = loom.body
            body.build(stance(loom, age, stand, stand.local(prey ?: camera)))

            poses.pushPose()
            poses.translate(stand.at.x - camera.x, stand.at.y - camera.y, stand.at.z - camera.z)
            poses.mulPose(Quaternionf().rotationY(atan2(stand.forward.x, stand.forward.z).toFloat()))
            poses.scale(SIZE.toFloat(), SIZE.toFloat(), SIZE.toFloat())

            // Lit by where it stands, but never lost in the dark: it is seen by the mind.
            val here = LightCoordsUtil.getLightCoords(level, BlockPos.containing(stand.at.add(0.0, 2.0, 0.0)))
            val light = LightCoordsUtil.pack(max(LightCoordsUtil.block(here), OWN_LIGHT), LightCoordsUtil.sky(here))
            val hide = if (loom.pale) RenderTypes.entityTranslucent(HIDE) else RenderTypes.entityCutoutDissolve(HIDE, MASK)
            val alpha = if (loom.pale) PALE_ALPHA else 1f
            if (formed > 0f) collector.submitCustomGeometry(poses, hide) { pose, buffer -> body.write(pose, buffer, HIDE_TINT, light, formed, alpha) }

            val roar = roar(loom, age)
            val glow = alpha * (SIGNS_LOW + (1 - SIGNS_LOW) * max(roar, 0.5f + 0.5f * sin(age * SIGNS_RATE)))
            val eyes = alpha * ease(age / 3f) * (1 - ease((going - 0.8f) / 0.2f))
            // A shader pack lights everything emissive into a white blot; there the signs take the pack's light.
            val signs = if (ShaderPacks.inUse) RenderTypes.entityTranslucent(SIGNS) else RenderTypes.entityTranslucentEmissive(SIGNS)
            collector.submitCustomGeometry(poses, signs) { pose, buffer ->
                if (formed > 0f) body.write(pose, buffer, 0xFFFFFF, LightCoordsUtil.FULL_BRIGHT, formed, glow)
                body.writeEyes(pose, buffer, LightCoordsUtil.FULL_BRIGHT, eyes)
            }
            poses.popPose()

            // The eyes burn in the mist before there is a head round them; after, only a glimmer is left.
            val halo = eyes * (HALO_LOW + (1 - HALO_LOW) * max(1 - formed, roar * 0.6f))
            val at = body.eyes.map(stand::world)
            collector.submitCustomGeometry(poses, signs) { pose, buffer -> for (eye in at) halo(pose, buffer, camera, eye, halo) }
        }
        roarWaves(context, camera, partial)
    }

    private fun halo(pose: PoseStack.Pose, buffer: com.mojang.blaze3d.vertex.VertexConsumer, camera: Vec3, eye: Vec3, alpha: Float) {
        val to = camera.subtract(eye).normalize()
        val right = Vec3(0.0, 1.0, 0.0).cross(to).normalize()
        val up = to.cross(right)
        val at = eye.add(to.scale(0.25)).subtract(camera)
        for ((u, v) in HALO_CORNERS) {
            val p = at.add(right.scale((u * 2 - 1) * HALO_SIZE)).add(up.scale((1 - v * 2) * HALO_SIZE))
            buffer.addVertex(pose, p.x.toFloat(), p.y.toFloat(), p.z.toFloat())
                .setColor((alpha.coerceIn(0f, 1f) * 255).toInt() shl 24 or 0xFFFFFF)
                .setUv((416 + 64 * u.toFloat()) / 512f, (256 + 64 * v.toFloat()) / 512f)
                .setOverlay(net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY)
                .setLight(LightCoordsUtil.FULL_BRIGHT).setNormal(pose, 0f, 1f, 0f)
        }
    }

    // ── where it stands and how ─────────────────────────────────────────────

    /** Beyond the caster from the one who sees it, on whatever ground is there, each foot on its own. */
    private fun settle(level: ClientLevel, loom: Loom, camera: Vec3): Stand? {
        val caster = level.getEntity(loom.caster) as? LivingEntity ?: return null
        val feet = caster.position()
        val own = caster === Minecraft.getInstance().player
        val toViewer = Vec3(camera.x - feet.x, 0.0, camera.z - feet.z)
        val forward = if (own || toViewer.lengthSqr() < 1.0) {
            Math.toRadians(caster.yBodyRot.toDouble()).let { Vec3(-sin(it), 0.0, cos(it)) }
        } else toViewer.normalize()
        val side = Vec3(forward.z, 0.0, -forward.x)
        val middle = feet.subtract(forward.scale(BEHIND * SIZE))
        val floor = groundAt(level, middle.x, feet.y, middle.z) ?: groundAt(level, feet.x, feet.y, feet.z) ?: feet.y
        val at = Vec3(middle.x, floor, middle.z)
        val ground = FloatArray(4) { i ->
            val (x, z) = DragonBody.FEET[i]
            val foot = at.add(side.scale(x * SIZE)).add(forward.scale(z * SIZE))
            // A leg reaches a step or two up or down; past that it stands level.
            val y = groundAt(level, foot.x, floor + 0.5, foot.z) ?: floor
            ((y - floor) / SIZE).coerceIn(-1.2, 1.2).toFloat()
        }
        val prey = if (!own) null else level.getEntitiesOfClass(LivingEntity::class.java, caster.boundingBox.inflate(PREY_REACH)) { it !== caster }
            .minByOrNull { it.distanceToSqr(caster) }?.id
        return Stand(at, forward, ground, prey)
    }

    /** The top of the first thing one could stand on, from a little over [y] down. */
    private fun groundAt(level: ClientLevel, x: Double, y: Double, z: Double): Double? {
        val from = floor(y).toInt() + 1
        for (by in from downTo from - GROUND_REACH) {
            val pos = BlockPos.containing(x, by.toDouble(), z)
            val shape = level.getBlockState(pos).getCollisionShape(level, pos)
            if (!shape.isEmpty && level.getBlockState(pos.above()).getCollisionShape(level, pos.above()).isEmpty) {
                return by + shape.max(net.minecraft.core.Direction.Axis.Y)
            }
        }
        return null
    }

    /** 0 → 1 as it goes. */
    private fun leaving(loom: Loom, age: Float): Float {
        val over = if (loom.braced) Mind.BRACED_TICKS.toFloat() else LEAVE_TICKS
        return ease((age - (loom.ticks - over)) / over)
    }

    /** 0 → 1 → 0: the roar, from the tick its forefeet land. */
    private fun roar(loom: Loom, age: Float): Float =
        if (loom.braced) 0f else ease((age - (ROAR - 1)) / 3f) * (1 - ease((age - (ROAR + ROAR_HOLD)) / 10f))

    private fun stance(loom: Loom, a: Float, stand: Stand, prey: Vec3): DragonBody.Stance {
        val landing = ((a - (ROAR - 3)) / 3f).coerceIn(0f, 1f).let { it * it }
        val reared = ease((a - 11) / 9f) * (1 - landing)
        val filled = ease((a - (ROAR - 8)) / 6f)
        val thrust = ease((a - (ROAR - 2)) / 4f)
        val roar = roar(loom, a)
        val stare = ease((a - (ROAR + ROAR_HOLD - 2)) / 12f)
        val breath = sin(a * 0.12f)

        // Where the head is carried: low in the mist, up over everything, drawn back, thrown at the viewer, sunk to stare.
        var head = LOW.lerp(HIGH, ease((a - 5) / 12f).toDouble()).lerp(BACK, filled.toDouble()).lerp(OUT, thrust.toDouble()).lerp(WATCH, stare.toDouble())
        val shiver = 0.05 * roar
        head = head.add(0.12 * sin(a * 0.06f) + shiver * sin(a * 3.1f), 0.10 * sin(a * 0.11f) + shiver * sin(a * 4.3f + 1), 0.0)
        // It leans towards whoever it watches, and never so far that its jaws close on the camera.
        val turn = atan2(prey.x, prey.z - SHOULDERS).coerceIn(-1.4, 1.4) * 0.55
        val reach = head.z - SHOULDERS
        val room = max(0.8, prey.subtract(0.0, prey.y, SHOULDERS).length() - MUZZLE)
        head = Vec3(head.x + sin(turn) * min(reach, room), head.y, SHOULDERS + cos(turn) * min(reach, room))

        // Eye to eye: from between its eyes to the viewer's, the chin thrown up as it draws breath.
        val look = prey.subtract(head.add(0.0, DragonBody.EYE_Y * DragonBody.SKULL, 0.0))
        val yaw = atan2(look.x, look.z).coerceIn(-2.0, 2.0)
        val pitch = atan2(look.y, look.horizontalDistance()).coerceIn(-1.2, 0.7) + 0.45 * filled * (1 - thrust) - 0.10 - 0.12 * stare
        val gaze = Vec3(sin(yaw) * cos(pitch), sin(pitch), cos(yaw) * cos(pitch))

        return DragonBody.Stance(
            height = ease((a - 4) / 12f) - 0.10f * landing * (1 - ease((a - ROAR) / 8f)) - 0.12f * stare,
            rear = 0.40f * reared - 0.05f * thrust,
            pawing = ease((a - 12) / 7f) * (1 - landing),
            spread = ease((a - 7) / 12f) - 0.16f * stare + 0.02f * breath,
            hand = ease((a - 9) / 14f) - 0.20f * stare + 0.03f * sin(a * 0.12f - 0.8f),
            raise = 0.42f * reared - 0.16f * thrust * (1 - stare) + 0.10f * stare + 0.05f * breath,
            head = head,
            gaze = gaze,
            jaw = 0.05f - 0.10f * stare + 0.015f * breath + 0.12f * filled * (1 - thrust) + 0.82f * roar,
            breath = breath + 1.6f * filled * (1 - thrust),
            time = a,
            ground = stand.ground,
        )
    }

    // ── what it stirs ──────────────────────────────────────────────────────

    /**
     * The roar seen by whoever it strikes: two rings of bent air running out of the jaws, the second a beat behind.
     * No shader of our own runs under a pack, so there it is the shake alone.
     */
    private fun roarWaves(context: LevelRenderContext, camera: Vec3, partial: Float) {
        if (ShaderPacks.inUse || !Refraction.ready) return
        val discs = looms.filter { it.struck }.flatMap { loom ->
            val stand = loom.stand ?: return@flatMap emptyList()
            val since = loom.age + partial - ROAR
            listOf(since, since - WAVE_GAP).map { (it / WAVE_TICKS) to stand.world(loom.body.mouth) }.filter { (t, _) -> t in 0f..1f }
        }
        if (discs.isEmpty()) return
        context.submitNodeCollector().submitCustomGeometry(context.poseStack(), Refraction.TYPE) { pose, buffer ->
            for ((t, at) in discs) Refraction.disc(pose, buffer, camera, at, WAVE_RADIUS, Refraction.Kind.WAVE, 1 - t, WAVE_TINT, front = t)
        }
    }

    /**
     * The camera of whoever the dragon strikes (not its caster, not one braced for it): a tremor rising as it gets up,
     * a jolt as the forefeet land and it roars, dying away. Two sines a little out of step, so it does not read as a sway.
     */
    fun shake(poses: PoseStack) {
        val loom = looms.firstOrNull { it.struck } ?: return
        val age = loom.age + Minecraft.getInstance().deltaTracker.getGameTimeDeltaPartialTick(false)
        val force = if (age < ROAR) TREMOR * age / ROAR else exp(-(age - ROAR) / JOLT_TICKS)
        val degrees = SHAKE_DEGREES * force
        if (degrees < 0.02f) return
        poses.mulPose(Axis.ZP.rotationDegrees(degrees * sin(age * 2.9f)))
        poses.mulPose(Axis.XP.rotationDegrees(degrees * 0.6f * sin(age * 4.1f + 1.3f)))
    }

    /** Mist, thoughts, ground and breath, and what is heard: all of it on this client alone. */
    private fun stir(loom: Loom) {
        val level = Minecraft.getInstance().level ?: return
        val stand = loom.stand ?: return
        val random = level.random
        val share = if (loom.pale) 0.3 else 1.0
        fun times(n: Int) = (n * share).toInt()
        val mote = ModParticles.thought(PathwayBranding.liquidOf("Visionary"))
        val age = loom.age
        val roaring = Mind.ROAR_TICK

        if (age < FORM_TICKS + 2) {
            // Mist running out along the ground from under where it will stand, thickest at first.
            repeat(times(if (age < 6) 14 else 5)) {
                val a = random.nextDouble() * 2 * Math.PI
                val r = 1.5 + random.nextDouble() * 4.0
                val p = stand.world(Vec3(sin(a) * r * 0.8, 0.1 + random.nextDouble() * 0.5, cos(a) * r * 1.3 + 1.0))
                level.addParticle(ParticleTypes.CLOUD, p.x, p.y, p.z, (p.x - stand.at.x) * 0.02, 0.015, (p.z - stand.at.z) * 0.02)
            }
            loom.body.places.takeIf { it.isNotEmpty() }?.let { places ->
                repeat(times(8)) {
                    val to = stand.world(places[random.nextInt(places.size)])
                    val from = to.add(random.nextGaussian() * 3.0, random.nextGaussian() * 2.0, random.nextGaussian() * 3.0)
                    val v = to.subtract(from).scale(1.0 / MOTE_FLIGHT)
                    level.addParticle(mote, from.x, from.y, from.z, v.x, v.y, v.z)
                }
            }
        }
        if (age == WINGS_TICK) sound(level, stand, SoundEvents.ENDER_DRAGON_FLAP, 0.55f)
        if (!loom.braced && age == roaring) {
            sound(level, stand, ModSounds.DRAGON_STEP, 1f)
            for ((x, z) in DragonBody.FEET.take(2)) {
                val foot = stand.world(Vec3(x, 0.15, z))
                val under = level.getBlockState(BlockPos.containing(foot.x, foot.y - 0.5, foot.z))
                repeat(times(45)) {
                    val a = random.nextDouble() * 2 * Math.PI
                    val push = 0.15 + random.nextDouble() * 0.35
                    if (!under.isAir) level.addParticle(BlockParticleOption(ParticleTypes.BLOCK, under), foot.x + cos(a) * 0.9, foot.y + 0.1, foot.z + sin(a) * 0.9, cos(a) * push * 6, 0.25 + random.nextDouble() * 0.4, sin(a) * push * 6)
                    if (it % 3 == 0) level.addParticle(ParticleTypes.CLOUD, foot.x + cos(a), foot.y + 0.1, foot.z + sin(a), cos(a) * push, 0.03, sin(a) * push)
                }
            }
        }
        if (!loom.braced && !loom.pale && age in roaring..roaring + ROAR_HOLD.toInt() && age % 2 == 0) {
            // Its breath, past the viewer rather than into the lens.
            val jaws = stand.world(loom.body.mouth)
            val ahead = Minecraft.getInstance().gameRenderer.mainCamera().position().subtract(jaws).normalize()
            repeat(2) {
                val v = ahead.scale(0.30).add(random.nextGaussian() * 0.16, random.nextGaussian() * 0.10, random.nextGaussian() * 0.16)
                level.addParticle(ParticleTypes.CLOUD, jaws.x, jaws.y, jaws.z, v.x, v.y, v.z)
            }
        }
        if (age > roaring + 24 && age % BREATH_TICKS < 3 && age < loom.ticks - LEAVE_TICKS) {
            val nose = stand.world(loom.body.eyes.let { it[0].add(it[1]).scale(0.5) }.lerp(loom.body.mouth, 0.8))
            level.addParticle(ParticleTypes.WHITE_SMOKE, nose.x, nose.y, nose.z, random.nextGaussian() * 0.03, -0.02, random.nextGaussian() * 0.03)
        }
        if (age >= loom.ticks - LEAVE_TICKS) {
            val places = loom.body.places
            if (places.isNotEmpty()) repeat(times(10)) {
                val p = stand.world(places[random.nextInt(places.size)])
                level.addParticle(mote, p.x + random.nextGaussian() * 0.6, p.y + random.nextGaussian() * 0.6, p.z + random.nextGaussian() * 0.6, random.nextGaussian() * 0.05, 0.05 + random.nextDouble() * 0.05, random.nextGaussian() * 0.05)
            }
        }
    }

    private fun sound(level: ClientLevel, stand: Stand, event: net.minecraft.sounds.SoundEvent, pitch: Float) =
        level.playLocalSound(stand.at.x, stand.at.y + 3, stand.at.z, event, SoundSource.PLAYERS, 2f, pitch, false)

    private fun ease(t: Float): Float = Mth.clamp(t, 0f, 1f).let { it * it * (3 - 2 * it) }

    private val HIDE = modId("textures/entity/visionary_mental_dragon.png")
    private val SIGNS = modId("textures/entity/visionary_mental_dragon_signs.png")
    private val MASK = modId("textures/entity/visionary_mental_dragon_mask.png")

    /** Blocks to one of [DragonBody]'s. */
    private const val SIZE = 1.2

    /** In the body's own measure: how far behind the caster its middle is, and where its neck starts. */
    private const val BEHIND = 6.6
    private const val SHOULDERS = 3.2

    /** The skull's length and a little air before the viewer's face. */
    private const val MUZZLE = 5.4
    private const val PREY_REACH = 16.0
    private const val GROUND_REACH = 24

    private val LOW = Vec3(0.0, 3.1, 5.9)
    private val HIGH = Vec3(0.0, 11.6, 5.2)
    private val BACK = Vec3(0.0, 11.0, 3.9)
    private val OUT = Vec3(0.0, 5.7, 8.6)
    private val WATCH = Vec3(0.0, 4.7, 7.7)

    private const val ROAR = Mind.ROAR_TICK.toFloat()
    private const val ROAR_HOLD = 16f
    private const val FORM_TICKS = 17f
    private const val LEAVE_TICKS = 24f
    private const val WINGS_TICK = 9
    private const val BREATH_TICKS = 26
    private const val MOTE_FLIGHT = 8.0

    private const val OWN_LIGHT = 10
    private const val TREMOR = 0.3f
    private const val SHAKE_DEGREES = 3.5f
    private const val JOLT_TICKS = 9f
    private const val WAVE_TICKS = 12f
    private const val WAVE_GAP = 4f
    private const val WAVE_RADIUS = 9.0
    private const val WAVE_TINT = 0xC8DCFF
    private const val PALE_ALPHA = 0.32f
    private const val HIDE_TINT = 0xFFFFFF
    private const val SIGNS_LOW = 0.35f
    private const val SIGNS_RATE = 0.25f
    private const val HALO_LOW = 0.10f
    private const val HALO_SIZE = 0.85
    private val HALO_CORNERS = listOf(0.0 to 0.0, 0.0 to 1.0, 1.0 to 1.0, 1.0 to 0.0)
}
