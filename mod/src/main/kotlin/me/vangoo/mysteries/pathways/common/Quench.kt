package me.vangoo.mysteries.pathways.common

import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.tags.BlockTags
import net.minecraft.world.level.block.AbstractCandleBlock
import net.minecraft.world.level.block.CampfireBlock
import net.minecraft.world.level.block.state.properties.BlockStateProperties

/** Puts out whatever burns at [pos]: fire, a campfire, a candle. */
fun quench(level: ServerLevel, pos: BlockPos): Boolean {
    val state = level.getBlockState(pos)
    when {
        state.`is`(BlockTags.FIRE) -> level.removeBlock(pos, false)
        state.block is CampfireBlock && state.getValue(CampfireBlock.LIT) -> {
            CampfireBlock.dowse(null, level, pos, state)
            level.setBlockAndUpdate(pos, state.setValue(CampfireBlock.LIT, false))
        }
        state.block is AbstractCandleBlock && state.getValue(BlockStateProperties.LIT) -> AbstractCandleBlock.extinguish(null, state, level, pos)
        else -> return false
    }
    level.playSound(null, pos, SoundEvents.FIRE_EXTINGUISH, SoundSource.PLAYERS, 0.4f, 1.6f)
    return true
}
