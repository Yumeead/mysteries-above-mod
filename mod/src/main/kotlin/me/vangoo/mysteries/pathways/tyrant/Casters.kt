package me.vangoo.mysteries.pathways.tyrant

import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.creature.Creatures
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.TyrantShape
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.LivingEntity

/*
 * Whoever has the Tyrant's powers: a player, or a creature of the sea (`creature/TyrantMechanics.kt`). The water, the wind and the
 * voice are one and the same for both, and what differs between them is only here.
 */

internal val LivingEntity.world: ServerLevel get() = level() as ServerLevel

/** [body] as it is now: a player is another object after a death. `null`: there is nobody any more. */
internal fun present(body: LivingEntity): LivingEntity? = if (body is ServerPlayer) AbilityServices.playerOf(body.uuid) else body.takeUnless { it.isRemoved }

/** Whether a power of [caster] takes [body] along: the sea of a player does not tell friend from foe, a creature's spares its own side. */
internal fun takes(caster: LivingEntity, body: LivingEntity): Boolean =
    body !== caster && body.isAlive && !body.isSpectator && (caster is ServerPlayer || Creatures.isFoe(caster, body))

/** Shows [shape] to everybody who sees [body], and to themselves. */
internal fun tell(body: LivingEntity, shape: TyrantShape) = ModChannels.WORLD_EFFECT.sendTo((PlayerLookup.tracking(body) + listOfNotNull(body as? ServerPlayer)).distinct(), shape)

private var waters = 0

/** A name for a water that goes or stands by itself: below nought, so that it is told from a body. */
internal fun nextWater(): Int = --waters
