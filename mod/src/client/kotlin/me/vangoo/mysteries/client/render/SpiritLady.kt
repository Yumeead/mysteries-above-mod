package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import me.vangoo.mysteries.modId
import net.minecraft.client.model.EntityModel
import net.minecraft.client.model.geom.ModelPart
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.entity.EntityRendererProvider
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.util.LightCoordsUtil
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.sin

/**
 * The headless lady of the castle: a model of cubes like any body of the game's own, for she stands on its blocks. The
 * model is drawn by `tools/door/spirit_lady.py`; here its bones are moved. No wind stirs her, and yet the gown breathes,
 * and each of the four heads swings, looks about and blinks in its own time.
 */
class SpiritLady(context: EntityRendererProvider.Context) :
    EntityModel<SpiritBodies.State>(BbModel.load(context.resourceManager, modId("bbmodel/spirit_lady.bbmodel")).root) {

    private val bones = root.createPartLookup()
    private fun bone(name: String): ModelPart = checkNotNull(bones.apply(name)) { "The lady has no bone $name" }

    private val torso = bone("torso")
    private val arms = listOf("arm_right", "arm_left").map(::bone)
    private val panels = listOf("skirt_front", "fold_fl", "skirt_left", "fold_bl", "skirt_back", "fold_br", "skirt_right", "fold_fr").map(::bone)
    private val hangs = List(HEADS) { bone("hang_$it") }
    private val heads = List(HEADS) { bone("head_$it") }
    private val loose = List(HEADS) { bone("loose_$it") }
    private val lids = List(HEADS) { bone("lids_$it") }

    override fun setupAnim(state: SpiritBodies.State) {
        super.setupAnim(state)
        val time = state.ageInTicks + state.seed * 7
        val breath = sin(time * 0.05f)
        torso.xRot += 0.012f * breath
        for ((i, arm) in arms.withIndex()) arm.zRot += 0.015f * breath * if (i == 0) 1 else -1
        // A slow swell runs round the gown.
        for ((i, panel) in panels.withIndex()) panel.xRot -= 0.030f + 0.030f * sin(time * 0.045f - i * (2 * PI / panels.size).toFloat())
        for (n in 0 until HEADS) {
            val own = time + n * 53
            hangs[n].zRot += 0.075f * sin(own * 0.041f)
            hangs[n].xRot += 0.055f * sin(own * 0.033f + n)
            heads[n].yRot += 0.30f * sin(own * 0.021f + n * 2)
            heads[n].xRot += 0.07f * sin(own * 0.027f)
            // The hair hangs on a little behind the head.
            loose[n].xRot += 0.10f * sin(own * 0.033f + n - 0.9f)
            lids[n].visible = own % (84 + n * 17) < BLINK_TICKS
        }
    }

    fun submit(state: SpiritBodies.State, poses: PoseStack, collector: SubmitNodeCollector) {
        poses.pushPose()
        // As vanilla stands its own bodies up: turned about, upside down, a head and a half up.
        poses.mulPose(Axis.YP.rotationDegrees(180 - Math.toDegrees(atan2(-state.facing.x, state.facing.z)).toFloat()))
        poses.scale(-1f, -1f, 1f)
        poses.translate(0f, -MODEL_Y_OFFSET_UP, 0f)
        collector.submitModel(this, state, poses, RenderTypes.entityCutout(TEXTURE), LightCoordsUtil.pack(OWN_LIGHT, 15), OverlayTexture.NO_OVERLAY, 0, null)
        poses.popPose()
    }

    private companion object {
        val TEXTURE = modId("textures/entity/spirit_lady.png")
        const val HEADS = 4
        const val BLINK_TICKS = 5
        const val OWN_LIGHT = 7
        const val MODEL_Y_OFFSET_UP = 1.501f
    }
}
