package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.vertex.PoseStack
import me.vangoo.mysteries.client.render.BodyPaint.Look
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Mind
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey
import net.minecraft.client.Minecraft
import net.minecraft.client.model.EntityModel
import net.minecraft.client.model.HumanoidModel
import net.minecraft.client.model.geom.ModelPart
import net.minecraft.client.model.npc.VillagerModel
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.entity.LivingEntityRenderer
import net.minecraft.client.renderer.entity.RenderLayerParent
import net.minecraft.client.renderer.entity.layers.RenderLayer
import net.minecraft.client.renderer.entity.state.HumanoidRenderState
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.resources.Identifier
import net.minecraft.util.ARGB
import net.minecraft.util.LightCoordsUtil.FULL_BRIGHT
import net.minecraft.util.Mth
import net.minecraft.world.entity.LivingEntity
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * What a Visionary reads off a body, shown by the body itself and by nothing else: no sign beside it, no bubble over it.
 * Only the reader's client is told, so only the reader sees it.
 *
 * - **Body Language** says how the body is: it trembles and fades, limps, hunches over an empty belly, shrinks with wide
 *   eyes, a ripple slips over a face that hides something, and an aura burns
 *   close round the body ([Mind.Kind.TELLS], [Mind.Kind.HALO]).
 * - **Mind Reading** says what the mind wants: eyes red under drawn brows, eyes that shine and follow whoever it thinks
 *   of, hands glowing with the colour of a power ([Mind.Kind.INTENT]). What it is about to do its double does first ([Echoes]).
 *
 * **The skin stays clean:** only eyes and brows are painted ([BodyPaint]); colour is light in the air round the body ([Layer.halo]).
 *
 * Every one of these swells and fades ([Channel]). The look of this frame rides on the render state ([LOOK]), so the
 * armour, the paint and the doubles of a body stand exactly as the body does. Humanoids and villagers are posed and
 * painted; any other body only trembles and turns its head.
 */
object MindBody {

    enum class Channel { TREMBLE, LIMP, HUNGER, FEAR, HIDDEN, HALO, ATTACK, GAZE, CAST }

    /** A double's one act, played before the body does it. */
    enum class Act { STRIKE, SHOOT, EAT }

    /** How strongly each channel shows this frame; [act] is a double's alone, [progress] of the way through. */
    class Shown(private val values: FloatArray, val age: Float, val halo: Int, val strength: Int, val cast: Int, val act: Act? = null, val progress: Float = 0f) {
        operator fun get(channel: Channel): Float = values[channel.ordinal]

        companion object {
            fun acting(act: Act, progress: Float) = Shown(FloatArray(Channel.entries.size), 0f, 0, 0, 0, act, progress)
        }
    }

    @JvmField
    val LOOK: RenderStateDataKey<Shown> = RenderStateDataKey.create { "mysteries_above:mind_body" }

    private class Read {
        val now = FloatArray(Channel.entries.size)
        val before = FloatArray(Channel.entries.size)
        val until = IntArray(Channel.entries.size)
        var halo = 0
        var strength = 1
        var cast = 0
        var about = -1
        var age = 0
    }

    private val reads = HashMap<Int, Read>()

    fun accept(payload: Mind) {
        val read = reads.getOrPut(payload.to) { Read() }
        fun show(channel: Channel, on: Boolean) {
            read.until[channel.ordinal] = if (on) read.age + payload.ticks else read.age
        }
        when (payload.kind) {
            Mind.Kind.TELLS -> for (tell in Mind.Tell.entries) show(Channel.valueOf(tell.name), payload.detail and (1 shl tell.ordinal) != 0)
            Mind.Kind.HALO -> {
                read.halo = payload.detail
                read.strength = payload.subject
                show(Channel.HALO, true)
            }
            Mind.Kind.INTENT -> {
                for (intent in Mind.Intent.entries) show(Channel.valueOf(intent.name), payload.detail and (1 shl intent.ordinal) != 0)
                read.cast = payload.detail ushr Mind.INTENT_BITS
                if (payload.subject >= 0) read.about = payload.subject
            }
            else -> {}
        }
    }

    fun tick() {
        reads.values.removeIf { read ->
            read.age++
            for (i in read.now.indices) {
                read.before[i] = read.now[i]
                read.now[i] += ((if (read.age < read.until[i]) 1f else 0f) - read.now[i]).coerceIn(-FADE, FADE)
            }
            read.age > read.until.max() && read.now.all { it <= 0f }
        }
    }

    fun clear() {
        reads.clear()
        BodyPaint.clear()
    }

    /** The end of vanilla's extraction: puts the look on the state, and turns the head to whoever is on the mind. */
    @JvmStatic
    fun extract(entity: LivingEntity, state: LivingEntityRenderState, partial: Float) {
        val read = reads[entity.id]
        if (read == null) {
            state.setData(LOOK, null)
            return
        }
        val values = FloatArray(read.now.size) { Mth.lerp(partial, read.before[it], read.now[it]) }
        val shown = Shown(values, read.age + partial, read.halo, read.strength, read.cast)
        state.setData(LOOK, shown)
        // Vanilla's own shiver of a freezing body: every renderer knows it.
        if (shown[Channel.TREMBLE] > 0.5f) state.isFullyFrozen = true

        val heed = maxOf(shown[Channel.GAZE], shown[Channel.ATTACK])
        val about = if (heed > 0f) entity.level().getEntity(read.about) else null
        if (about == null || about === entity) return
        val to = about.getEyePosition(partial).subtract(entity.getEyePosition(partial))
        val yaw = Math.toDegrees(atan2(-to.x, to.z)).toFloat()
        val pitch = -Math.toDegrees(atan2(to.y, sqrt(to.x * to.x + to.z * to.z))).toFloat()
        state.yRot = Mth.rotLerp(heed, state.yRot, Mth.wrapDegrees(yaw - state.bodyRot).coerceIn(-NECK, NECK))
        state.xRot = Mth.lerp(heed, state.xRot, pitch.coerceIn(-NECK, NECK))
    }

    /** The end of a humanoid's own animation. */
    @JvmStatic
    fun pose(model: HumanoidModel<*>, state: HumanoidRenderState) {
        val shown = state.getData(LOOK) ?: return
        val right = model.rightArm
        val left = model.leftArm
        if (shown.act != null) return act(shown.act, shown.progress, model)
        stoop(shown, model.root(), model.head, state)

        val hunger = shown[Channel.HUNGER]
        if (hunger > 0f) {
            // Bent over the belly, a hand on it. The body turns about the neck, so the hips and the legs go back with it; the
            // whole of it comes forward by as much, for the feet to stay where they stand.
            val bend = HUNCH * hunger
            model.body.xRot += bend
            for (leg in listOf(model.rightLeg, model.leftLeg)) {
                leg.z += BODY * sin(bend)
                leg.y -= BODY * (1 - cos(bend))
            }
            model.root().z -= BODY * sin(bend)
            model.root().y += BODY * (1 - cos(bend))
            right.towards(-0.75f, -0.75f, 0.1f, hunger)
            left.xRot += 0.25f * hunger
        }
        val fear = shown[Channel.FEAR]
        if (fear > 0f) {
            // Shoulders up, the arms drawn in before the chest.
            right.y -= fear
            left.y -= fear
            right.towards(-1.25f, -0.55f, 0f, fear * (1 - hunger))
            left.towards(-1.35f, 0.55f, 0f, fear)
        }
        val limp = shown[Channel.LIMP]
        if (limp > 0f) {
            model.leftLeg.xRot *= 1 - 0.75f * limp
            model.leftLeg.zRot -= 0.12f * limp
            left.zRot -= 0.15f * limp
        }
        val attack = shown[Channel.ATTACK]
        if (attack > 0f) {
            model.head.xRot += 0.12f * attack
            right.zRot += 0.18f * attack
            left.zRot -= 0.18f * attack
        }
        val cast = shown[Channel.CAST]
        if (cast > 0f) {
            // The palms a little out and forward, held off the body: something is in them.
            right.zRot += 0.22f * cast
            left.zRot -= 0.22f * cast
            right.xRot -= 0.2f * cast
            left.xRot -= 0.2f * cast
        }
        val tremble = shown[Channel.TREMBLE]
        if (tremble > 0f) {
            right.xRot += SHAKE * tremble * sin(shown.age * 2.9f)
            right.zRot += SHAKE * tremble * cos(shown.age * 2.3f)
            left.xRot += SHAKE * tremble * sin(shown.age * 2.5f + 1)
            left.zRot += SHAKE * tremble * cos(shown.age * 3.1f)
        }
    }

    /** The end of a villager's own animation: the arms are folded, so the head, the lean and the shaking say it all. */
    @JvmStatic
    fun pose(model: VillagerModel, state: LivingEntityRenderState) {
        val shown = state.getData(LOOK) ?: return
        stoop(shown, model.root(), model.head, state)
        val arms = model.root().getChild("arms")
        val hunger = shown[Channel.HUNGER]
        arms.y += 3f * hunger
        model.head.xRot += 0.3f * hunger
        arms.y -= 1.2f * shown[Channel.FEAR]
        arms.zRot += SHAKE * shown[Channel.TREMBLE] * sin(shown.age * 2.9f)
    }

    /** What any upright body does: leans on the good leg and dips on the bad one, draws its head in, shakes it. */
    private fun stoop(shown: Shown, root: ModelPart, head: ModelPart, state: LivingEntityRenderState) {
        val limp = shown[Channel.LIMP]
        if (limp > 0f) {
            // About the feet, not about the neck the model hangs from.
            val lean = LEAN * limp
            root.zRot += lean
            root.x += FEET * sin(lean)
            root.y += FEET * (1 - cos(lean)) + DIP * limp * maxOf(0f, sin(state.walkAnimationPos * STEP)) * state.walkAnimationSpeed.coerceAtMost(1f)
        }
        head.y += NECK_IN * shown[Channel.FEAR]
        head.xRot += 0.18f * shown[Channel.HUNGER]
        head.zRot += SHAKE * 0.5f * shown[Channel.TREMBLE] * sin(shown.age * 2.1f)
    }

    private fun act(act: Act, t: Float, model: HumanoidModel<*>) {
        when (act) {
            Act.STRIKE -> {
                // Drawn back over the shoulder, then down across.
                val swing = if (t < 0.4f) Mth.lerp(t / 0.4f, -0.3f, -2.7f) else Mth.lerp(((t - 0.4f) / 0.25f).coerceAtMost(1f), -2.7f, -0.1f)
                model.rightArm.xRot = swing
                model.rightArm.yRot = -0.25f
                model.body.yRot = 0.25f * sin(t * PI.toFloat())
                model.leftArm.xRot = 0.3f
            }
            Act.SHOOT -> {
                model.rightArm.xRot = -PI.toFloat() / 2 + model.head.xRot
                model.rightArm.yRot = -0.1f + model.head.yRot
                model.leftArm.xRot = -PI.toFloat() / 2 + model.head.xRot
                // The string arm comes back, and lets go.
                model.leftArm.yRot = model.head.yRot + if (t < 0.6f) Mth.lerp(t / 0.6f, 0.1f, 0.7f) else 0.2f
            }
            Act.EAT -> {
                model.rightArm.xRot = -1.45f + 0.16f * sin(t * 30)
                model.rightArm.yRot = -0.6f
                model.head.xRot = 0.15f + 0.08f * sin(t * 30)
            }
        }
    }

    /** [color] as bright as [value] and far from grey: a pathway must be told by it at a glance, and some of them are dull. */
    private fun vivid(color: Int, value: Int): Int {
        val rgb = intArrayOf(ARGB.red(color), ARGB.green(color), ARGB.blue(color))
        val high = rgb.max().coerceAtLeast(1)
        val low = rgb.min()
        val pull = if (high > low) maxOf(1f, 0.65f * high / (high - low)) else 1f
        val (r, g, b) = rgb.map { ((high - (high - it) * pull) * value / high).toInt().coerceIn(0, 255) }
        return r shl 16 or (g shl 8) or b
    }

    private fun ModelPart.towards(x: Float, y: Float, z: Float, k: Float) {
        xRot = Mth.lerp(k, xRot, x)
        yRot = Mth.lerp(k, yRot, y)
        zRot = Mth.lerp(k, zRot, z)
    }

    /** The paint on a body the reader is reading, drawn as the whole model again, layer over layer. */
    class Layer<S : LivingEntityRenderState, M : EntityModel<in S>>(private val renderer: LivingEntityRenderer<*, S, M>) :
        RenderLayer<S, M>(renderer as RenderLayerParent<S, M>) {

        private val villager = renderer.model is VillagerModel

        override fun submit(pose: PoseStack, collector: SubmitNodeCollector, light: Int, state: S, yRot: Float, xRot: Float) {
            val shown = state.getData(LOOK) ?: return
            if (state.isInvisible || state.isBaby || shown.act != null) return
            val skin = renderer.getTextureLocation(state)

            fun paint(look: Look, alpha: Float, tint: Int = 0xFFFFFF, stage: Int = 0, order: Int = 1, glow: Boolean = false) {
                if (alpha <= 0.02f) return
                val texture: Identifier = BodyPaint.texture(skin, villager, look, stage) ?: return
                // Emissive under a shader pack is a white patch.
                val type = if (glow && !ShaderPacks.inUse) RenderTypes.entityTranslucentEmissive(texture) else RenderTypes.entityTranslucent(texture)
                collector.order(order).submitModel(
                    parentModel, state, pose, type, if (glow) FULL_BRIGHT else light, OverlayTexture.NO_OVERLAY,
                    (alpha.coerceAtMost(1f) * 255).toInt() shl 24 or (tint and 0xFFFFFF), null, 0, null,
                )
            }

            /**
             * Light of [color] in the air [width] blocks out from the edge of [look], with tongues [rise] blocks high: the
             * silhouette over and over, each a little aside, so that it thickens towards the body. All of it lies behind the
             * body and never on it: a scale about the camera moves a thing away without changing how it looks.
             */
            fun halo(look: Look, alpha: Float, color: Int, width: Float, rise: Float) {
                if (alpha <= 0.02f) return
                val texture = BodyPaint.texture(skin, villager, look) ?: return
                // The one material no light shades. A shader pack makes it many times brighter, and any other muddy or white.
                val type = RenderTypes.eyes(texture)
                val at = pose.last().pose().getTranslation(Vector3f())
                val side = Vector3f(at.z, 0f, -at.x).normalize()
                val away = 1 + HALO_BEHIND / at.length().coerceAtLeast(1f)
                val tint = (alpha * (if (ShaderPacks.inUse) HALO_ALPHA_PACK else HALO_ALPHA) * 255).toInt() shl 24 or
                    vivid(color, if (ShaderPacks.inUse) 150 else 245)
                fun shape(aside: Float, up: Float, narrow: Float) {
                    pose.pushPose()
                    pose.last().pose().scaleLocal(away).translateLocal(side.x * aside, up, side.z * aside)
                    pose.scale(narrow, 1f, narrow)
                    collector.order(1).submitModel(parentModel, state, pose, type, FULL_BRIGHT, OverlayTexture.NO_OVERLAY, tint, null, 0, null)
                    pose.popPose()
                }
                val out = width * (1 + 0.12f * sin(shown.age * 0.13f))
                for (ring in 1..HALO_RINGS) for (i in 0 until HALO_TURNS) {
                    val turn = (i + ring * 0.5f) * 2 * PI.toFloat() / HALO_TURNS
                    shape(sin(turn) * out * ring / HALO_RINGS, cos(turn) * out * ring / HALO_RINGS, 1f)
                }
                // The tongues: narrower the higher, swaying, each in its own time.
                val tongues = (rise / TONGUE_STEP).toInt()
                for (n in 1..tongues) {
                    val high = n.toFloat() / tongues
                    val lick = 1 + 0.25f * sin(shown.age * 0.23f + n * 1.7f)
                    shape(0.05f * high * sin(shown.age * 0.17f - n * 0.6f), width + rise * high * lick, 1 - 0.45f * high)
                }
            }

            val attack = shown[Channel.ATTACK]
            val calm = 1 - attack
            // The whole of it a little faded, clothes and all: patches of pallor would look like dirt.
            paint(Look.SHAPE, shown[Channel.TREMBLE] * PALLOR_ALPHA, PALLOR)
            val aura = shown.strength / 10f
            halo(Look.SHAPE, shown[Channel.HALO], shown.halo, HALO_THIN + HALO_WIDE * aura, HALO_RISE * aura)
            halo(Look.HANDS, shown[Channel.CAST], shown.cast, HANDS_WIDE, 0f)
            paint(Look.FEAR, shown[Channel.FEAR] * calm, order = 3)
            val gaze = shown[Channel.GAZE] * calm
            paint(Look.GAZE, gaze, order = 4)
            paint(Look.GAZE_GLOW, gaze, order = 5, glow = true)
            paint(Look.RAGE, attack, order = 4)
            paint(Look.RAGE_GLOW, attack, order = 5, glow = true)
            val band = shown.age % MASK_PERIOD / MASK_TICKS
            if (band < 1f) paint(Look.MASK, shown[Channel.HIDDEN], stage = (band * Look.MASK.stages).toInt(), order = 6)
        }
    }

    private const val FADE = 0.125f
    private const val NECK = 75f
    private const val NECK_IN = 1.8f
    private const val HUNCH = 0.38f
    private const val BODY = 12f
    private const val FEET = 24f
    private const val LEAN = 0.13f
    private const val DIP = 1.6f
    private const val STEP = 0.6662f
    private const val SHAKE = 0.09f

    private const val PALLOR = 0xE4EAF0
    private const val PALLOR_ALPHA = 0.3f

    /** How far the light reaches from the body, in blocks: at the weakest, and how much more at the strongest. */
    private const val HALO_THIN = 0.03f
    private const val HALO_WIDE = 0.14f
    private const val HALO_RISE = 0.24f
    private const val TONGUE_STEP = 0.04f
    private const val HANDS_WIDE = 0.09f
    private const val HALO_BEHIND = 0.5f
    private const val HALO_ALPHA = 0.2f
    private const val HALO_ALPHA_PACK = 0.07f
    private const val HALO_RINGS = 3
    private const val HALO_TURNS = 8

    /** The band runs down the face in [MASK_TICKS], and rests till [MASK_PERIOD]. */
    private const val MASK_TICKS = 14f
    private const val MASK_PERIOD = 26f
}
