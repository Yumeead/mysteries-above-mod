package me.vangoo.mysteries.effect

import me.vangoo.mysteries.ability.context.Scheduling
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.WorldEffectPayload
import me.vangoo.mysteries.schedule.TaskHandle
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import net.minecraft.world.phys.Vec3

/*
 * Small things any power stages itself with: a sleight shown, a sound, something done a little later or for a while.
 */

/** Shows a sleight to everyone near enough to make it out. */
internal fun trick(level: ServerLevel, shown: WorldEffectPayload.Trick) =
    ModChannels.WORLD_EFFECT.sendTo(PlayerLookup.around(level, shown.at, AUDIENCE), shown)

/** Shows it to [viewer] alone: it happens in their own eyes or ears. */
internal fun trick(viewer: ServerPlayer, shown: WorldEffectPayload.Trick) =
    ModChannels.WORLD_EFFECT.sendTo(listOf(viewer), shown)

/**
 * Runs [tick] with its age every [period] ticks for [ticks] in all, or until it answers `false`, and then [end].
 *
 * Not a session: a session is replaced by the next cast of the same power, and what a trick left in the world (a cloth,
 * a puddle) stays there whatever the caster does next.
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

/** Runs [block] in [ticks], or now if there is nothing to wait for. */
internal fun later(scheduling: Scheduling, ticks: Int, block: () -> Unit) {
    if (ticks <= 0) block() else scheduling.after(ticks, block)
}

/** A sound everybody near hears, at the height of a body standing [at]. */
internal fun sound(level: ServerLevel, at: Vec3, event: SoundEvent, volume: Float, pitch: Float) =
    level.playSound(null, at.x, at.y + 1.0, at.z, event, SoundSource.PLAYERS, volume, pitch)

private const val AUDIENCE = 64.0
