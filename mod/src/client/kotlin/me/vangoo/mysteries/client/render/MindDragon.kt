package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import me.vangoo.domain.PathwayBranding
import me.vangoo.mysteries.effect.ModParticles
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Mind
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.model.geom.ModelPart
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.util.LightCoordsUtil.FULL_BRIGHT
import net.minecraft.util.Mth
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.Vec3
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * The Mental Dragon of Awe (Visionary plan, §6.6): a grey-white dragon many times a man's height, hanging in the air
 * behind the caster on beating wings, its neck arched over them and its head down at whoever it strikes, signs glowing
 * on its scales. Drawn for those it strikes; the caster sees a pale shape of it.
 *
 * | ticks | what it does |
 * |---|---|
 * | 0–10 | thoughts swim in from all round and it grows out of its own chest: the ribs, then neck, tail and legs, the wings unfurling, the head last |
 * | 8–10 | it draws its head back |
 * | 10 | the roar: the head thrown forward, the jaws wide, one great downbeat of the wings; the struck one's camera jolts ([shake]) and bent air runs out of the jaws |
 * | then | it hangs there breathing: wingbeats, the body rising on each, the neck swaying, the tail rippling |
 * | last 20 | it comes apart into thoughts from the ends inward — tail, wing tips, legs — the head last |
 *
 * The model is a Blockbench file like the creatures' (`bbmodel/visionary_mental_dragon.bbmodel`, built STRAIGHT by
 * `tools/visionary/mind_dragon.py`); every bend of it is set here, each frame, on bones nested along the spine, so a turn
 * of one segment carries the rest. Growing and coming apart are each bone's own scale: a parent at nought hides all it
 * carries. Scales and signs are two passes of the same model: the signs pulse on their own.
 */
object MindDragon {

    private class Loom(val caster: Int, val ticks: Int, val pale: Boolean) {
        var age = 0

        /** Seen by one it roars at: the caster's pale shape and a braced mind's flicker are not. */
        val struck get() = !pale && ticks > ROAR_TICK + 10

        /** Where each bone was in the world last frame: what the thoughts swim to and fly off from. */
        var places: List<Vec3> = emptyList()
    }

    /** The bones, found once: chains along the spine, wings, legs; and the order each grows in and comes apart in. */
    private class Rig(root: ModelPart) {
        val lookup = root.createPartLookup()
        fun part(name: String): ModelPart = lookup.apply(name) ?: error("Дракону бракує кістки $name")

        val root = root
        val dragon = part("dragon")
        val front = (0 until FRONT).map { part("f$it") }
        val tail = (0 until TAIL).map { part("t$it") }
        val head = part("head")
        val jaw = part("jaw")
        val wings = listOf(part("wing_l") to part("wing_l_hand"), part("wing_r") to part("wing_r_hand"))
        val arms = listOf("arm_l", "arm_r").map { listOf(part(it), part("${it}_lower"), part("${it}_foot")) }
        val legs = listOf("leg_l", "leg_r").map { listOf(part(it), part("${it}_lower"), part("${it}_foot")) }

        /** Every bone that grows, with when (0 → 1 of the growing) it starts; the chest first, the head last. */
        val growth: List<Pair<ModelPart, Float>> = buildList {
            add(dragon to 0f)
            front.forEachIndexed { i, part -> add(part to (if (i < 3) 0.05f * i else 0.15f + 0.055f * (i - 3))) }
            tail.forEachIndexed { i, part -> add(part to 0.1f + 0.045f * i) }
            arms.forEach { chain -> chain.forEachIndexed { i, part -> add(part to 0.3f + 0.08f * i) } }
            legs.forEach { chain -> chain.forEachIndexed { i, part -> add(part to 0.25f + 0.08f * i) } }
            wings.forEach { (arm, hand) -> add(arm to 0.25f); add(hand to 0.45f) }
            add(head to 0.72f)
        }

        /**
         * When (0 → 1 of the coming apart) each bone goes: the furthest from the heart first. A bone takes all it carries
         * with it, so the neck and head cannot outlast the chest: they go last, together with the body.
         */
        val ends: Map<ModelPart, Float> = growth.associate { (part, start) ->
            part to when (part) {
                dragon -> 1f
                in front, head, jaw -> LAST
                else -> (1f - start).coerceAtMost(LAST)
            }
        }

        /** Where the thoughts gather and scatter from: down the spine, along the wings, at the head. */
        val anchors: List<List<ModelPart>> = buildList {
            front.indices.forEach { i -> add(listOf(dragon) + front.take(i + 1)) }
            tail.indices.forEach { i -> add(listOf(dragon) + tail.take(i + 1)) }
            wings.forEach { (arm, hand) -> add(listOf(dragon, front[0], front[1], arm)); add(listOf(dragon, front[0], front[1], arm, hand)) }
            add(listOf(dragon) + front + head)
        }
    }

    private val looms = mutableListOf<Loom>()
    private var rig: Rig? = null

    fun accept(payload: Mind) {
        looms.removeAll { it.caster == payload.to }
        looms += Loom(payload.to, payload.ticks, payload.detail == Mind.PALE)
    }

    fun tick() {
        for (loom in looms) motes(loom)
        looms.removeAll { ++it.age >= it.ticks }
    }

    fun clear() = looms.clear()

    fun submit(context: LevelRenderContext) {
        if (looms.isEmpty()) return
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val rig = rig ?: Rig(BbModel.load(mc.resourceManager, modId("bbmodel/visionary_mental_dragon.bbmodel")).root).also { rig = it }
        val partial = mc.deltaTracker.getGameTimeDeltaPartialTick(false)
        val camera = context.levelState().cameraRenderState.pos
        val poses = context.poseStack()
        val collector = context.submitNodeCollector()

        for (loom in looms) {
            val body = level.getEntity(loom.caster) as? LivingEntity ?: continue
            val age = loom.age + partial
            val fadeIn = (age / FADE_IN_TICKS).coerceIn(0f, 1f)
            val fadeOut = ((loom.ticks - age) / FADE_OUT_TICKS).coerceIn(0f, 1f)
            val alpha = (if (loom.pale) PALE_ALPHA else ALPHA) * fadeIn * fadeOut
            if (alpha <= 0.01f) continue

            val lift = pose(rig, loom, age)
            val yaw = Mth.rotLerp(partial, body.yBodyRotO, body.yBodyRot)
            val r = Math.toRadians(yaw.toDouble())
            val feet = body.getPosition(partial)
            val at = Vec3(feet.x + sin(r) * BEHIND, feet.y + HOVER + lift, feet.z - cos(r) * BEHIND)

            poses.pushPose()
            poses.translate(at.x - camera.x, at.y - camera.y, at.z - camera.z)
            place(poses, yaw)
            // A shader pack lights everything emissive into a white blot; there the scales take the pack's light.
            val scales = if (ShaderPacks.inUse) RenderTypes.entityTranslucent(SCALES) else RenderTypes.entityTranslucentEmissive(SCALES)
            collector.submitModelPart(rig.root, poses, scales, FULL_BRIGHT, OverlayTexture.NO_OVERLAY, null, argb(alpha, SCALE_TINT), null)
            val glow = alpha * (SIGNS_LOW + (1 - SIGNS_LOW) * (0.5f + 0.5f * sin(age * SIGNS_RATE)))
            collector.submitModelPart(rig.root, poses, RenderTypes.entityTranslucentEmissive(SIGNS), FULL_BRIGHT, OverlayTexture.NO_OVERLAY, null, argb(glow, SIGN_TINT), null)
            poses.popPose()

            loom.places = rig.anchors.map { chain -> worldOf(chain, rig.root, at, yaw) }
        }
        roarWaves(context, camera, partial)
    }

    /**
     * The roar seen by whoever it strikes: two rings of bent air running out of the jaws, the second a beat behind.
     * No shader of our own runs under a pack, so there it is the shake alone.
     */
    private fun roarWaves(context: LevelRenderContext, camera: Vec3, partial: Float) {
        if (ShaderPacks.inUse || !Refraction.ready) return
        val discs = looms.filter { it.struck && it.places.isNotEmpty() }.flatMap { loom ->
            val since = loom.age + partial - ROAR_TICK
            listOf(since, since - WAVE_GAP).map { (it / WAVE_TICKS) to loom.places.last() }.filter { (t, _) -> t in 0f..1f }
        }
        if (discs.isEmpty()) return
        context.submitNodeCollector().submitCustomGeometry(context.poseStack(), Refraction.TYPE) { pose, buffer ->
            for ((t, at) in discs) Refraction.disc(pose, buffer, camera, at, WAVE_RADIUS, Refraction.Kind.WAVE, 1 - t, SIGN_TINT, front = t)
        }
    }

    /**
     * The camera of whoever the dragon strikes (not its caster, not one braced for it, whose dragon only flickers): a
     * tremor rising as it forms, a jolt on the roar dying away. Two sines a little out of step, so it does not read as a sway.
     */
    fun shake(poses: PoseStack) {
        val loom = looms.firstOrNull { it.struck } ?: return
        val age = loom.age + Minecraft.getInstance().deltaTracker.getGameTimeDeltaPartialTick(false)
        val force = if (age < ROAR_TICK) TREMOR * age / ROAR_TICK else exp(-(age - ROAR_TICK) / JOLT_TICKS)
        val degrees = SHAKE_DEGREES * force
        if (degrees < 0.02f) return
        poses.mulPose(Axis.ZP.rotationDegrees(degrees * sin(age * 2.9f)))
        poses.mulPose(Axis.XP.rotationDegrees(degrees * 0.6f * sin(age * 4.1f + 1.3f)))
    }

    /** The model's frame at its place: turned as the caster faces, the size of a house, as an entity's model is laid. */
    private fun place(poses: PoseStack, yaw: Float) {
        poses.mulPose(Axis.YP.rotationDegrees(180f - yaw))
        poses.scale(-SCALE, -SCALE, SCALE)
        poses.translate(0.0, MODEL_DROP, 0.0)
    }

    /** Where the end of [chain] is in the world, bent as it is this frame. */
    private fun worldOf(chain: List<ModelPart>, root: ModelPart, at: Vec3, yaw: Float): Vec3 {
        val stack = PoseStack()
        stack.translate(at.x, at.y, at.z)
        place(stack, yaw)
        root.translateAndRotate(stack)
        chain.forEach { it.translateAndRotate(stack) }
        val point = stack.last().pose().transformPosition(Vector3f())
        return Vec3(point.x.toDouble(), point.y.toDouble(), point.z.toDouble())
    }

    /**
     * Bends the straight model into the dragon at [age]; returns how far the whole of it rises this frame (blocks), with
     * its wings. Signs here are the model's: y runs down, so a positive pitch bends a chain running forward downwards.
     */
    private fun pose(rig: Rig, loom: Loom, age: Float): Double {
        rig.root.getAllParts().forEach { it.resetPose() }
        val beat = age * 2 * PI.toFloat() / WINGBEAT_TICKS
        val flap = sin(beat)

        // The roar: the head draws back over the last ticks before it, is thrown forward on it, and settles.
        val draw = ease(((age - (ROAR_TICK - 3)) / 3f).coerceIn(0f, 1f)) * (1 - ((age - ROAR_TICK) / 2f).coerceIn(0f, 1f))
        val strike = if (age < ROAR_TICK) 0f else ((age - ROAR_TICK) / 2.5f).coerceAtMost(1f) * exp(-(age - ROAR_TICK) / 12f)
        val roaring = loom.ticks > ROAR_TICK + 10

        // The body: rearing up at a slant, breathing.
        rig.dragon.xRot = BODY_PITCH + 0.04f * sin(beat + 1f)
        // Turned a little off square, the neck turning back so the head still looks at whoever it strikes: a shape
        // straight on would be a column with wings.
        rig.dragon.yRot = BODY_TURN
        val neck = floatArrayOf(-0.05f, -0.05f, -0.05f, -0.18f, -0.12f, 0.0f, 0.18f, 0.26f, 0.28f, 0.24f)
        rig.front.forEachIndexed { i, part ->
            part.xRot = neck[i]
            if (i >= 3) {
                // A slow sway travelling up the neck; drawn back for the roar, thrown down on it.
                val k = (i - 2) / 7f
                part.yRot = 0.05f * sin(age * 0.11f - i * 0.5f) * k - BODY_TURN / 7f
                if (roaring) part.xRot += (-0.12f * draw + 0.1f * strike) * k
            }
        }
        rig.head.xRot = HEAD_PITCH + 0.05f * sin(age * 0.11f) + if (roaring) -0.45f * draw + 0.35f * strike else 0f
        rig.jaw.xRot = 0.06f + 0.04f * (0.5f + 0.5f * sin(age * 0.2f)) + if (roaring) 0.15f * draw + 0.7f * strike else 0f

        // The tail hangs from the slanted body and curls back up at its end, a ripple running down it.
        rig.tail.forEachIndexed { i, part ->
            part.xRot = if (i < 5) -0.14f else 0.13f
            part.yRot = 0.09f * sin(age * 0.13f - i * 0.55f) * (0.4f + i / TAIL.toFloat())
            part.xRot += 0.04f * sin(beat - i * 0.4f)
        }

        // Wings: spread out to the sides and up, the membrane hanging down behind the arm; each beat a sweep, the hand
        // trailing the arm. The roar adds one great beat. Set as the world sees them, not as the slanted chest does:
        // a raise about the spine of a body standing almost upright would swing the wings back, not up.
        val great = if (roaring) strike * 1.4f else 0f
        val chest = rig.dragon.xRot + rig.front[0].xRot + rig.front[1].xRot
        rig.wings.forEachIndexed { i, (arm, hand) ->
            val side = if (i == 0) 1f else -1f
            upright(arm, chest, WING_HANG, side * (WING_SWEEP + 0.1f * cos(beat)), side * (WING_RAISE + WING_SWING * flap - great * 0.5f))
            hand.zRot = side * (0.15f + 0.35f * sin(beat - 0.9f) - great * 0.4f)
            hand.yRot = side * 0.1f
        }

        // The legs hang under it, swinging a little with each beat: forelegs drawn up to the chest, hind legs dangling.
        val dangle = 0.08f * sin(beat + 0.6f)
        rig.arms.forEach { (upper, lower, foot) -> upper.xRot = -chest - 0.5f + dangle; lower.xRot = 1.1f; foot.xRot = 0.6f }
        rig.legs.forEach { (upper, lower, foot) -> upper.xRot = -rig.dragon.xRot - 0.25f + dangle; lower.xRot = 0.55f - dangle; foot.xRot = 0.5f }

        grow(rig, loom, age)
        // Each downbeat lifts it, as a bird hangs on its wings.
        return LIFT * -cos(beat) - (if (roaring) 0.25 * strike else 0.0)
    }

    /** Growing out of the chest, and coming apart from the ends: each bone's own scale. */
    private fun grow(rig: Rig, loom: Loom, age: Float) {
        val growing = (age / GROW_TICKS).coerceIn(0f, 1f)
        val leaving = ((age - (loom.ticks - FADE_OUT_TICKS)) / FADE_OUT_TICKS).coerceIn(0f, 1f)
        for ((part, start) in rig.growth) {
            var s = overshoot(((growing - start) / GROW_SPAN).coerceIn(0f, 1f))
            if (leaving > 0f) s *= 1 - ((leaving - rig.ends.getValue(part) * 0.7f) / 0.3f).coerceIn(0f, 1f)
            part.xScale = s
            part.yScale = s
            part.zScale = s
        }
    }

    /** Thoughts swimming in to where it is forming, and flying off where it comes apart. */
    private fun motes(loom: Loom) {
        val level = Minecraft.getInstance().level ?: return
        if (loom.places.isEmpty()) return
        val random = level.random
        val mote = ModParticles.thought(PathwayBranding.liquidOf("Visionary"))
        val forming = loom.age < GROW_TICKS
        val leaving = loom.age >= loom.ticks - FADE_OUT_TICKS
        if (!forming && !leaving) return
        repeat(if (loom.pale) 2 else 7) {
            val place = loom.places[random.nextInt(loom.places.size)]
            if (forming) {
                val from = place.add(random.nextGaussian() * 2.5, random.nextGaussian() * 2.5, random.nextGaussian() * 2.5)
                val v = place.subtract(from).scale(1.0 / MOTE_FLIGHT)
                level.addParticle(mote, from.x, from.y, from.z, v.x, v.y, v.z)
            } else {
                level.addParticle(mote, place.x, place.y, place.z, random.nextGaussian() * 0.08, 0.04 + random.nextDouble() * 0.05, random.nextGaussian() * 0.08)
            }
        }
    }

    /**
     * Turns [part], which hangs in a frame pitched by [pitch], as if its parent stood level: [x] then [y] then [z], the
     * order a model part applies them in.
     */
    private fun upright(part: ModelPart, pitch: Float, x: Float, y: Float, z: Float) {
        val local = Quaternionf().rotationX(-pitch).mul(Quaternionf().rotationZYX(z, y, x))
        val angles = local.getEulerAnglesZYX(Vector3f())
        part.xRot = angles.x
        part.yRot = angles.y
        part.zRot = angles.z
    }

    private fun ease(t: Float): Float = t * t * (3 - 2 * t)

    /** Out and a little past, then back: a part that grows into place rather than fading in. */
    private fun overshoot(t: Float): Float {
        if (t <= 0f) return 0f
        val c = 1.6f
        val u = t - 1
        return 1 + (c + 1) * u * u * u + c * u * u
    }

    private fun argb(alpha: Float, rgb: Int): Int = (alpha.coerceIn(0f, 1f) * 255).toInt() shl 24 or rgb

    private val SCALES = modId("textures/entity/visionary_mental_dragon.png")
    private val SIGNS = modId("textures/entity/visionary_mental_dragon_signs.png")

    /** The generator's chains: ten rings forward (three of chest, seven of neck), fourteen of tail. */
    private const val FRONT = 10
    private const val TAIL = 14

    private const val SCALE = 1.45f
    private const val MODEL_DROP = -1.501
    private const val BEHIND = 3.0
    private const val HOVER = 3.6
    private const val LIFT = 0.18

    /** The chest, the neck and the head come apart last, with the body. */
    private const val LAST = 0.85f

    private const val GROW_TICKS = 10f
    private const val GROW_SPAN = 0.3f
    private const val ROAR_TICK = 10f
    private const val FADE_IN_TICKS = 4f
    private const val FADE_OUT_TICKS = 20f
    private const val MOTE_FLIGHT = 6.0
    private const val WINGBEAT_TICKS = 26f

    private const val BODY_PITCH = -0.85f
    private const val BODY_TURN = 0.35f
    private const val HEAD_PITCH = 0.4f
    private const val WING_RAISE = 0.6f

    /** How far the membrane hangs down behind the arm: the chord turned from level towards the ground. */
    private const val WING_HANG = -0.9f
    private const val WING_SWING = 0.45f
    private const val WING_SWEEP = 0.2f

    /**
     * Whole while it hangs there: four hundred cubes see-through show every inner face and every joint, a heap of boxes
     * rather than a body. It is see-through only as it forms and comes apart.
     */
    private const val ALPHA = 1f

    private const val TREMOR = 0.3f
    private const val SHAKE_DEGREES = 3.5f
    private const val JOLT_TICKS = 9f
    private const val WAVE_TICKS = 12f
    private const val WAVE_GAP = 4f
    private const val WAVE_RADIUS = 9.0
    private const val PALE_ALPHA = 0.28f
    private const val SCALE_TINT = 0xF0F2F6
    private const val SIGN_TINT = 0xC8DCFF
    private const val SIGNS_LOW = 0.35f
    private const val SIGNS_RATE = 0.25f
}
