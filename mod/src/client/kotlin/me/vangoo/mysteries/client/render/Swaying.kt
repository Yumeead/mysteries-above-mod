package me.vangoo.mysteries.client.render

import net.fabricmc.fabric.api.client.model.loading.v1.ModelLoadingPlugin
import net.fabricmc.fabric.api.client.model.loading.v1.ModelModifier
import net.fabricmc.fabric.api.client.model.loading.v1.wrapper.WrapperBlockStateModel
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter
import net.minecraft.client.renderer.block.BlockAndTintGetter
import net.minecraft.client.renderer.block.dispatch.BlockStateModel
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.tags.BlockTags
import net.minecraft.util.RandomSource
import net.minecraft.world.level.block.DoublePlantBlock
import net.minecraft.world.level.block.LiquidBlockContainer
import net.minecraft.world.level.block.VegetationBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf
import java.util.function.Predicate
import kotlin.math.roundToInt

/**
 * What grows and can give way to the wind: grass, flowers, crops, the leaves of trees. Its corners carry a mark in their alpha, how high above the
 * root each is, and `terrain.vsh` bends them by it while a wind blows ([Breeze]). The shader makes the alpha whole again; where
 * another draws the terrain (Sodium, a shader pack) nothing bends, and a hundredth of alpha is not to be seen.
 */
internal class Swaying(model: BlockStateModel, private val leaf: Boolean, private val root: Float) : WrapperBlockStateModel(model) {

    override fun emitQuads(emitter: QuadEmitter, level: BlockAndTintGetter, pos: BlockPos, state: BlockState, random: RandomSource, cull: Predicate<Direction?>) {
        emitter.pushTransform { quad ->
            for (k in 0..3) {
                val mark = if (leaf) LEAF else ((root + quad.y(k)) * 4).roundToInt().coerceIn(0, LEAF - 1)
                if (mark > 0) quad.color(k, (quad.color(k) and 0xFFFFFF) or ((255 - mark) shl 24))
            }
            true
        }
        try {
            super.emitQuads(emitter, level, pos, state, random, cull)
        } finally {
            emitter.popTransform()
        }
    }

    companion object {
        /** The same number as in `terrain.vsh`. */
        private const val LEAF = 9

        fun install() = ModelLoadingPlugin.register { plugin ->
            plugin.modifyBlockModelAfterBake().register(ModelModifier.WRAP_PHASE) { model, context ->
                val state = context.state()
                when {
                    state.`is`(BlockTags.LEAVES) -> Swaying(model, true, 0f)
                    // What grows under water has no wind.
                    state.block is VegetationBlock && state.block !is LiquidBlockContainer ->
                        Swaying(model, false, if (state.block is DoublePlantBlock && state.getValue(DoublePlantBlock.HALF) == DoubleBlockHalf.UPPER) 1f else 0f)
                    else -> model
                }
            }
        }
    }
}
