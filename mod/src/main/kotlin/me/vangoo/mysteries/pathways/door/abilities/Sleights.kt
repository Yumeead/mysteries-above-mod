package me.vangoo.mysteries.pathways.door.abilities

import me.vangoo.mysteries.ability.context.Scheduling
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.WorldEffectPayload
import me.vangoo.mysteries.schedule.TaskHandle
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.Vec3

/*
 * What the Trickmaster's four powers share.
 */

/** Shows a sleight to everyone near enough to make it out. */
internal fun trick(level: ServerLevel, shown: WorldEffectPayload.Trick) =
    ModChannels.WORLD_EFFECT.sendTo(PlayerLookup.around(level, shown.at, SLEIGHT_AUDIENCE), shown)

/** Shows it to [viewer] alone: it happens in their own eyes or ears. */
internal fun trick(viewer: ServerPlayer, shown: WorldEffectPayload.Trick) =
    ModChannels.WORLD_EFFECT.sendTo(listOf(viewer), shown)

/**
 * Runs [tick] with its age every [period] ticks for [ticks] in all, or until it answers `false`, and then [end].
 *
 * Not a session: a session is replaced by the next cast of the same power, and what a trick left in the world (a cloth,
 * a puddle) stays there whatever the Trickmaster does next.
 */
internal fun lasting(scheduling: Scheduling, ticks: Int, period: Int, end: () -> Unit = {}, tick: (Int) -> Boolean) {
    var age = 0
    var handle: TaskHandle? = null
    handle = scheduling.every(period) {
        age += period
        if (age > ticks || !tick(age)) {
            handle?.cancel()
            end()
        }
    }
}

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

private const val SLEIGHT_AUDIENCE = 64.0
private const val SEARCH = 3
