package me.vangoo.mysteries.pathways.door.abilities

import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.Vec3

/*
 * What the Trickmaster's four powers share.
 */

/**
 * A spot near [aim] where a player fits: air is needed at the feet and at the head.
 *
 * The point itself is checked, then down to [SEARCH] blocks and, failing that, up, because the commonest miss is
 * "hit the floor", not "hit the ceiling".
 */
internal fun safeSpot(level: ServerLevel, aim: Vec3): Vec3? {
    val base = BlockPos.containing(aim)
    for (dy in 0..SEARCH) {
        fits(level, base.below(dy))?.let { return it }
        if (dy > 0) fits(level, base.above(dy))?.let { return it }
    }
    return null
}

internal fun fits(level: ServerLevel, pos: BlockPos): Vec3? {
    if (!open(level, pos) || !open(level, pos.above())) return null
    return Vec3(pos.x + 0.5, pos.y.toDouble(), pos.z + 0.5)
}

/** Air, or a door's light: another Traveller's door may stand lit right there. */
private fun open(level: ServerLevel, pos: BlockPos): Boolean =
    level.getBlockState(pos).let { it.isAir || it.`is`(Blocks.LIGHT) }

private const val SEARCH = 3
