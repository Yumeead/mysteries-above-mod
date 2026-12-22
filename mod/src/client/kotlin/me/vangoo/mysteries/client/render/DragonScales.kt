package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.vertex.PoseStack
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Mind
import net.minecraft.client.Minecraft
import net.minecraft.client.model.player.PlayerModel
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.entity.RenderLayerParent
import net.minecraft.client.renderer.entity.layers.RenderLayer
import net.minecraft.client.renderer.entity.state.AvatarRenderState
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.util.ARGB
import kotlin.math.roundToInt

/**
 * The Hypnotist's Dragon Scale on a player's body: from where a blow struck, a patch of grey-white scale spreads over
 * [SPREAD_TICKS] and, after a moment, slides back the way it came over the last [RECEDE_TICKS]; its glyphs flash while
 * it is whole. The patch is a skin-layout texture per side and stage (`tools/visionary/dragon_scale.py`), drawn as the
 * whole model again on the same faces, as spider eyes are: there is nothing to cut out per frame.
 */
object DragonScales {

    private class Patch(val side: Mind.Side, val ticks: Int) {
        var age = 0
    }

    private val patches = HashMap<Int, Patch>()

    fun accept(payload: Mind) {
        val side = Mind.Side.entries.getOrNull(payload.detail) ?: return
        patches[payload.to] = Patch(side, payload.ticks)
    }

    fun tick() {
        patches.values.removeIf { ++it.age >= it.ticks }
    }

    fun clear() = patches.clear()

    /** How far the patch has spread on [id] this frame (0 → [STAGES]), or `null` with none on it. */
    private fun spread(id: Int, partial: Float): Float? {
        val patch = patches[id] ?: return null
        val age = patch.age + partial
        val left = patch.ticks - age
        return when {
            age < SPREAD_TICKS -> STAGES * (age + 1) / SPREAD_TICKS
            left < RECEDE_TICKS -> STAGES * left / RECEDE_TICKS
            else -> STAGES.toFloat()
        }.coerceIn(0f, STAGES.toFloat())
    }

    private fun sideOf(id: Int): Mind.Side? = patches[id]?.side

    private val TEXTURES = Mind.Side.entries.associateWith { side ->
        (0 until STAGES).map { modId("textures/entity/dragon_scale_${side.name.lowercase()}_$it.png") }
    }
    private val GLYPHS = Mind.Side.entries.associateWith { modId("textures/entity/dragon_scale_glyphs_${it.name.lowercase()}.png") }

    class Layer(parent: RenderLayerParent<AvatarRenderState, PlayerModel>) : RenderLayer<AvatarRenderState, PlayerModel>(parent) {
        override fun submit(pose: PoseStack, collector: SubmitNodeCollector, light: Int, state: AvatarRenderState, yRot: Float, xRot: Float) {
            if (state.isInvisible) return
            val partial = Minecraft.getInstance().deltaTracker.getGameTimeDeltaPartialTick(false)
            val spread = spread(state.id, partial) ?: return
            val side = sideOf(state.id) ?: return
            val stage = spread.roundToInt() - 1
            if (stage < 0) return
            val texture = TEXTURES.getValue(side)[stage.coerceAtMost(STAGES - 1)]
            collector.order(1).submitModel(
                parentModel, state, pose, RenderTypes.entityTranslucent(texture), light, OverlayTexture.NO_OVERLAY,
                -1, null, state.outlineColor, null,
            )
            if (spread < STAGES) return
            // The glyphs flash while the scale is whole: lit in the dark, the way eyes are.
            val glint = (0.6f + 0.4f * kotlin.math.sin((Minecraft.getInstance().level?.gameTime ?: 0L) * GLINT_RATE)).coerceIn(0f, 1f)
            val shade = (glint * 255).roundToInt()
            collector.order(2).submitModel(
                parentModel, state, pose, RenderTypes.eyes(GLYPHS.getValue(side)), light, OverlayTexture.NO_OVERLAY,
                ARGB.color(255, shade, shade, shade), null, state.outlineColor, null,
            )
        }
    }

    private const val STAGES = 4
    private const val SPREAD_TICKS = 4f
    private const val RECEDE_TICKS = 20f
    private const val GLINT_RATE = 0.9f
}
