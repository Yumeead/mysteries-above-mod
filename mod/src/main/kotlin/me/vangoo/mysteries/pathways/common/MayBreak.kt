package me.vangoo.mysteries.pathways.common

import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.block.state.BlockState

/** Whether a power of theirs may take the block at [pos] away: whoever guards a place from their hands guards it from that too. */
internal fun ServerPlayer.mayBreak(pos: BlockPos, state: BlockState): Boolean {
    val level = level()
    return mayBuild() && level.mayInteract(this, pos) && PlayerBlockBreakEvents.BEFORE.invoker().beforeBlockBreak(level, this, pos, state, level.getBlockEntity(pos))
}
