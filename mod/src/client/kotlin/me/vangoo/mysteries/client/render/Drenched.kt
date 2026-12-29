package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.vertex.PoseStack
import me.vangoo.mysteries.pathways.tyrant.Soaked
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey
import net.minecraft.client.Minecraft
import net.minecraft.client.model.EntityModel
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.entity.LivingEntityRenderer
import net.minecraft.client.renderer.entity.RenderLayerParent
import net.minecraft.client.renderer.entity.layers.RenderLayer
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.Vec3
import kotlin.math.cos
import kotlin.math.sin

/**
 * A wet body ([Soaked]): its own skin over itself once more, darker and colder, as wet cloth is, and water that runs off it
 * and drips. It darkens at once and dries slowly.
 */
object Drenched {

    private val AMOUNT: RenderStateDataKey<Float> = RenderStateDataKey.create { "mysteries_above:drenched" }

    /** How wet each body looks, 0 → 1. */
    private val wet = HashMap<Int, Float>()

    fun tick() {
        val client = Minecraft.getInstance()
        val level = client.level ?: return clear()
        for (body in level.entitiesForRendering()) {
            if (body !is LivingEntity || body.getAttached(Soaked.WET) != true) continue
            wet[body.id] = ((wet[body.id] ?: 0f) + 0.2f).coerceAtMost(1f + DRYING)
            if (body.isInvisible || body.isInWaterOrRain || client.player?.let { it.distanceToSqr(body) > FAR * FAR } != false) continue
            // The bigger, the more runs off; from one's own chin it would fall before one's eyes.
            val much = (body.bbWidth * body.bbHeight * 0.35f).coerceAtMost(1.5f)
            if (level.random.nextFloat() > much) continue
            val r = body.bbWidth * 0.5
            val turn = level.random.nextDouble() * Math.PI * 2
            Tides.drip(Vec3(body.x + cos(turn) * r, body.y + body.bbHeight * (0.12 + 0.6 * level.random.nextDouble()), body.z + sin(turn) * r))
        }
        wet.entries.removeIf { it.setValue(it.value - DRYING); it.value <= 0f }
    }

    fun clear() = wet.clear()

    @JvmStatic
    fun extract(entity: LivingEntity, state: LivingEntityRenderState) = state.setData(AMOUNT, wet[entity.id]?.coerceAtMost(1f))

    class Layer<S : LivingEntityRenderState, M : EntityModel<in S>>(private val renderer: LivingEntityRenderer<*, S, M>) :
        @Suppress("UNCHECKED_CAST") RenderLayer<S, M>(renderer as RenderLayerParent<S, M>) {

        override fun submit(pose: PoseStack, collector: SubmitNodeCollector, light: Int, state: S, yRot: Float, xRot: Float) {
            val much = state.getData(AMOUNT) ?: return
            if (state.isInvisible || ShaderPacks.shadowPass) return
            // A pack lights this second skin anew, and thin and grey it would not be seen at all.
            val (thick, cold) = if (ShaderPacks.inUse) 175 to 0x2E4250 else 150 to COLD
            collector.order(1).submitModel(parentModel, state, pose, RenderTypes.entityTranslucent(renderer.getTextureLocation(state)), light, OverlayTexture.NO_OVERLAY, (much * thick).toInt() shl 24 or cold, null, 0, null)
        }
    }

    private const val DRYING = 0.02f
    private const val FAR = 40.0
    private const val COLD = 0x4A6478
}
