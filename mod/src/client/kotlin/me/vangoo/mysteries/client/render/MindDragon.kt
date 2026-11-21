package me.vangoo.mysteries.client.render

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
import kotlin.math.cos
import kotlin.math.sin

/**
 * The Mental Dragon of Awe (Visionary plan, §6.6): a grey-white silhouette many times a man's height, rearing up behind
 * the caster with signs glowing on its scales, drawn for those it strikes. It rises out of the ground through the
 * wind-up, breathes with its wings spread and its head bent over the caster, and crumbles into swimming thoughts.
 * The caster sees a pale shape of it.
 *
 * The model is a Blockbench file like the creatures' (`bbmodel/visionary_mental_dragon.bbmodel`, built by
 * `tools/visionary/mind_dragon.py`); it is drawn as a free part, not as an entity — nothing is in the world to be hit.
 * Scales and signs are two passes of the same model: the signs pulse on their own.
 */
object MindDragon {

    private class Loom(val caster: Int, val ticks: Int, val pale: Boolean) {
        var age = 0
    }

    private val looms = mutableListOf<Loom>()
    private var model: ModelPart? = null

    fun accept(payload: Mind) {
        looms.removeAll { it.caster == payload.to }
        looms += Loom(payload.to, payload.ticks, payload.detail == Mind.PALE)
    }

    fun tick() {
        for (loom in looms) {
            if (loom.age == loom.ticks - CRUMBLE_TICKS.toInt() && loom.ticks > 2 * CRUMBLE_TICKS) crumble(loom)
        }
        looms.removeAll { ++it.age >= it.ticks }
    }

    fun clear() = looms.clear()

    fun submit(context: LevelRenderContext) {
        if (looms.isEmpty()) return
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val root = model ?: BbModel.load(mc.resourceManager, modId("bbmodel/visionary_mental_dragon.bbmodel")).root.also { model = it }
        val partial = mc.deltaTracker.getGameTimeDeltaPartialTick(false)
        val camera = context.levelState().cameraRenderState.pos
        val poses = context.poseStack()
        val collector = context.submitNodeCollector()

        for (loom in looms) {
            val body = level.getEntity(loom.caster) as? LivingEntity ?: continue
            val age = loom.age + partial
            val rise = (age / RISE_TICKS).coerceIn(0f, 1f).let { 1 - (1 - it) * (1 - it) }
            val gone = ((loom.ticks - age) / CRUMBLE_TICKS).coerceIn(0f, 1f)
            val alpha = (if (loom.pale) PALE_ALPHA else ALPHA) * rise * gone
            if (alpha <= 0.01f) continue

            val yaw = Mth.rotLerp(partial, body.yBodyRotO, body.yBodyRot)
            val r = Math.toRadians(yaw.toDouble())
            val feet = body.getPosition(partial)
            // Behind the caster, out of the ground: it is the size of a house, so it climbs rather than appears.
            val x = feet.x + sin(r) * BEHIND
            val z = feet.z - cos(r) * BEHIND
            val y = feet.y - (1 - rise) * SINK

            pose(root, age)
            poses.pushPose()
            poses.translate(x - camera.x, y - camera.y, z - camera.z)
            poses.mulPose(Axis.YP.rotationDegrees(180f - yaw))
            poses.scale(-SCALE, -SCALE, SCALE)
            poses.translate(0.0, MODEL_DROP, 0.0)
            collector.submitModelPart(root, poses, RenderTypes.entityTranslucentEmissive(SCALES), FULL_BRIGHT, OverlayTexture.NO_OVERLAY, null, argb(alpha, SCALE_TINT), null)
            val glow = alpha * (SIGNS_LOW + (1 - SIGNS_LOW) * (0.5f + 0.5f * sin(age * SIGNS_RATE)))
            collector.submitModelPart(root, poses, RenderTypes.entityTranslucentEmissive(SIGNS), FULL_BRIGHT, OverlayTexture.NO_OVERLAY, null, argb(glow, SIGN_TINT), null)
            poses.popPose()
        }
    }

    /** Wings breathe, the head sways over the caster: slow, as something that large moves. */
    private fun pose(root: ModelPart, age: Float) {
        val dragon = root.getChild("dragon")
        val breath = sin(age * BREATH_RATE)
        dragon.getChild("wing_l").also { it.resetPose(); it.zRot += breath * WING_SWING }
        dragon.getChild("wing_r").also { it.resetPose(); it.zRot -= breath * WING_SWING }
        dragon.getChild("tail").also { it.resetPose(); it.yRot += sin(age * BREATH_RATE * 0.6f) * TAIL_SWING }
        dragon.getChild("neck").getChild("head").also { it.resetPose(); it.xRot += breath * HEAD_NOD }
    }

    /** The dragon breaks into thoughts that swim off: a few dozen motes up the height of it. */
    private fun crumble(loom: Loom) {
        val level = Minecraft.getInstance().level ?: return
        val body = level.getEntity(loom.caster) as? LivingEntity ?: return
        val r = Math.toRadians(body.yBodyRot.toDouble())
        val mote = ModParticles.thought(PathwayBranding.liquidOf("Visionary"))
        repeat(if (loom.pale) MOTES / 3 else MOTES) {
            val side = (level.random.nextDouble() - 0.5) * WINGSPAN
            val up = level.random.nextDouble() * HEIGHT
            val x = body.x + sin(r) * BEHIND + cos(r) * side
            val z = body.z - cos(r) * BEHIND + sin(r) * side
            level.addParticle(mote, x, body.y + up, z, level.random.nextGaussian() * 0.02, 0.0, level.random.nextGaussian() * 0.02)
        }
    }

    private fun argb(alpha: Float, rgb: Int): Int = (alpha.coerceIn(0f, 1f) * 255).toInt() shl 24 or rgb

    private val SCALES = modId("textures/entity/visionary_mental_dragon.png")
    private val SIGNS = modId("textures/entity/visionary_mental_dragon_signs.png")

    private const val SCALE = 2.6f
    private const val MODEL_DROP = -1.501
    private const val BEHIND = 2.2
    private const val SINK = 4.0
    private const val HEIGHT = 7.0
    private const val WINGSPAN = 9.0
    private const val RISE_TICKS = 10f
    private const val CRUMBLE_TICKS = 20f
    private const val ALPHA = 0.8f
    private const val PALE_ALPHA = 0.28f
    private const val SCALE_TINT = 0xF0F2F6
    private const val SIGN_TINT = 0xC8DCFF
    private const val SIGNS_LOW = 0.35f
    private const val SIGNS_RATE = 0.25f
    private const val BREATH_RATE = 0.12f
    private const val WING_SWING = 0.12f
    private const val TAIL_SWING = 0.2f
    private const val HEAD_NOD = 0.06f
    private const val MOTES = 36
}
