package me.vangoo.mysteries.pathways.fool

import me.vangoo.domain.PathwayBranding
import me.vangoo.domain.valueobjects.RgbColor
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.FoolShape
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.Vec3

/*
 * The Fool's other matter: threads. Spirit Vision shows a Marionettist every body's own (see
 * `ThreadSight`); these are the ones a power spins in the open, from one body to another, and
 * everyone near sees them.
 */

/**
 * A thread from [from]'s hand to [to]'s body for [ticks]: it runs out of the hand, holds, and fades,
 * riding both bodies as they move. With [pull] it goes taut and flares — the jerk of a string.
 */
internal fun thread(
    level: ServerLevel,
    from: Entity,
    to: Entity,
    color: RgbColor,
    ticks: Int,
    pull: Boolean = false,
    except: ServerPlayer? = null,
) {
    val middle = from.position().add(to.position()).scale(0.5)
    ModChannels.WORLD_EFFECT.sendTo(
        PlayerLookup.around(level, middle, from.distanceTo(to) / 2 + AUDIENCE).filter { it !== except },
        FoolShape.Thread(from.id, to.id, color.packed, ticks, pull),
    )
}

/**
 * Stepping into a puppet or out of one is a string pulled: a thread from the body that stays to
 * the body that walks, jerked taut, with the click of it. Everyone near sees this one.
 *
 * A [driver] stepping in has no puppet on their own client to tie it to — a beast is taken off it,
 * and they stand in its place anyway — so theirs runs to their own body.
 */
internal fun pull(level: ServerLevel, from: LivingEntity, to: LivingEntity, driver: ServerPlayer? = null) {
    thread(level, from, to, FOOL_COLOR, PULL_TICKS, pull = true, except = driver)
    driver?.let { ModChannels.WORLD_EFFECT.sendTo(it, FoolShape.Thread(from.id, it.id, FOOL_COLOR.packed, PULL_TICKS, true)) }
    level.playSound(null, to.x, to.y + 1.0, to.z, SoundEvents.TRIPWIRE_CLICK_ON, SoundSource.PLAYERS, 0.9f, 0.6f)
}

/**
 * A ball of threads winding itself at [at] for [ticks] and closing when it is wound: a power
 * gathering itself out of a fallen puppet. One packet; the client winds it.
 *
 * ponytail: sent once, so whoever walks into range mid-wind hears the chime but sees no ball;
 * resend with the age already wound if that matters.
 */
internal fun spool(level: ServerLevel, at: Vec3, color: RgbColor, ticks: Int) {
    ModChannels.WORLD_EFFECT.sendTo(
        PlayerLookup.around(level, at, SPOOL_AUDIENCE),
        FoolShape.Spool(at, color.packed, ticks),
    )
}

/** A ball the size of a fist is seen further than a hairline. */
private const val SPOOL_AUDIENCE = 48.0

/** As far as a thread a pixel thick could be told from the air around it. */
private const val AUDIENCE = 40.0

private val FOOL_COLOR = PathwayBranding.liquidOf(Fool.NAME)
private const val PULL_TICKS = 12
