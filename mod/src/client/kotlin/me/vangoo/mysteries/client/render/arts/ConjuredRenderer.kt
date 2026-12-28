package me.vangoo.mysteries.client.render.arts

import com.mojang.blaze3d.vertex.PoseStack
import me.vangoo.mysteries.client.render.Mesh
import me.vangoo.mysteries.client.render.Plaster
import me.vangoo.mysteries.client.render.smooth
import me.vangoo.mysteries.pathways.whitetower.arts.Conjured
import me.vangoo.mysteries.pathways.whitetower.arts.ConjuredEntity
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.OrderedSubmitNodeCollector
import net.minecraft.client.renderer.Sheets
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer
import net.minecraft.client.renderer.blockentity.BlockEntityRenderers
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState
import net.minecraft.client.renderer.feature.ModelFeatureRenderer
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.core.BlockPos
import net.minecraft.util.LightCoordsUtil
import net.minecraft.util.RandomSource
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.Vec3

/** A block a spell has put there: it comes up out of the ground and goes down into it again. */
class ConjuredRenderer : BlockEntityRenderer<ConjuredEntity, ConjuredRenderer.State> {

    class State : BlockEntityRenderState() {
        var look: BlockState? = null
        var grown = 1f
    }

    override fun createRenderState() = State()

    override fun extractRenderState(entity: ConjuredEntity, state: State, partial: Float, camera: Vec3, cracks: ModelFeatureRenderer.CrumblingOverlay?) {
        BlockEntityRenderState.extractBase(entity, state, cracks)
        val level = entity.level ?: return
        val now = level.levelData.gameTime
        if (entity.seen < 0) entity.seen = now
        state.look = entity.look
        // One that was there before this client came has long been grown.
        val age = now - entity.seen + partial
        state.grown = minOf(Painter.spring(age / 7f), 1 - smooth((now + partial - (entity.until - 6)) / 6f))
        // Its own cell is as dark as the block is thick: it takes the light of the brightest side.
        state.lightCoords = around(entity.blockPos)
    }

    override fun submit(state: State, poses: PoseStack, collector: SubmitNodeCollector, camera: CameraRenderState) {
        block(poses, collector, state.look ?: return, state.lightCoords, state.grown)
    }

    override fun shouldRenderOffScreen() = false

    companion object {
        private val parts = HashMap<BlockState, List<BlockStateModelPart>>()
        /** Grass and leaves are simply green, as in the dream's miniature. */
        private val TINTS = intArrayOf(0xFF7CBD6B.toInt())

        private val ICE = Mesh().box(0f, 0f, 0f, 1f, 1f, 1f, 16f)

        fun install() {
            BlockEntityRenderers.register(Conjured.ENTITY) { ConjuredRenderer() }
        }

        private fun around(pos: BlockPos): Int {
            val level = Minecraft.getInstance().level ?: return LightCoordsUtil.FULL_BRIGHT
            return net.minecraft.core.Direction.entries.fold(LightCoordsUtil.getLightCoords(level, pos)) { light, side -> LightCoordsUtil.max(light, LightCoordsUtil.getLightCoords(level, pos.relative(side))) }
        }

        /** [look] with its lowest corner where [poses] stand, [grown] 0 → 1 out of the ground; the theatre builds its walls of the same. */
        internal fun block(poses: PoseStack, collector: OrderedSubmitNodeCollector, look: BlockState, light: Int, grown: Float) {
            if (grown <= 0.02f) return
            // Cold here has no colour: vanilla's ice is far too merry a blue for it.
            val dull = look.block === Blocks.PACKED_ICE
            val model = if (dull) emptyList() else parts.getOrPut(look) { ArrayList<BlockStateModelPart>().also { Minecraft.getInstance().modelManager.blockStateModelSet.get(look).collectParts(RandomSource.create(0), it) } }
            poses.pushPose()
            poses.translate(0.5f, 0f, 0.5f)
            poses.scale(0.7f + 0.3f * grown.coerceAtMost(1f), grown, 0.7f + 0.3f * grown.coerceAtMost(1f))
            poses.translate(-0.5f, 0f, -0.5f)
            if (dull) ICE.submit(poses, collector, RenderTypes.entityCutout(Plaster.FROST), light, 0xDDE4E6) else collector.submitBlockModel(poses, Sheets.cutoutBlockItemSheet(), model, TINTS, light, OverlayTexture.NO_OVERLAY, 0)
            poses.popPose()
        }
    }
}
