package me.vangoo.mysteries.pathways.death

import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.world.Otherworlds
import net.minecraft.core.registries.Registries
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.level.Level
import net.minecraft.world.phys.Vec3

/**
 * The **Underworld** — the mod's second world, and the place a Gatekeeper's door actually leads.
 *
 * The plugin's Door to the Underworld "swallowed" a target by setting its health to zero: the
 * underworld was a word in the description and a number in the code. Here it is a dimension —
 * soul soil under a sky that never lightens, ash in the air — and whoever the gate swallows
 * **goes there**: a player spends the swallow on the far side under the Underworld's own
 * withering, and is spat back out where the gate stood when it lets go.
 *
 * Like the spirit world it is data (`data/mysteries_above/dimension*`, `worldgen/.../underworld.json`);
 * there is exactly as much code here as it takes to take someone in and bring them back.
 *
 * ## Coming back survives anything
 *
 * Where to return lies on the player the moment they are swallowed ([Otherworlds]): a player who
 * logs out in the dark, or a server that crashes with them there, finds them back where they were
 * taken from on the next join.
 */
object Underworld {

    val LEVEL: ResourceKey<Level> = ResourceKey.create(Registries.DIMENSION, modId("underworld"))

    fun holds(player: ServerPlayer): Boolean = player.level().dimension() == LEVEL

    fun of(level: ServerLevel): ServerLevel? = level.server.getLevel(LEVEL)

    /**
     * Takes [player] through the gate for [ticks], then brings them back to where they stood.
     * `false` — the Underworld is missing (a datapack removed it), or they are already there.
     */
    fun swallow(player: ServerPlayer, ticks: Int): Boolean {
        if (holds(player) || Otherworlds.isAway(player)) return false
        val underworld = of(player.level()) ?: return false

        Otherworlds.enter(player, underworld, Vec3(player.x, Otherworlds.surface(underworld, player.x, player.z), player.z), weightless = false)
        player.addEffect(MobEffectInstance(MobEffects.WITHER, ticks, 1))
        player.addEffect(MobEffectInstance(MobEffects.DARKNESS, ticks + 40, 0))
        underworld.playSound(null, player.x, player.y, player.z, SoundEvents.SOUL_ESCAPE.value(), SoundSource.HOSTILE, 1.0f, 0.4f)
        AbilityServices.messaging.tell(player, Component.literal("☠ Брама Загробного Світу проковтнула вас"))

        val id = player.uuid
        AbilityServices.scheduling.after(ticks) { AbilityServices.playerOf(id)?.let(::release) }
        return true
    }

    /** Back out — to where the gate took them, or to the world spawn if that world is gone. */
    fun release(player: ServerPlayer) {
        if (!holds(player) || !Otherworlds.leave(player)) return
        player.removeEffect(MobEffects.WITHER)
        player.level().playSound(null, player.x, player.y, player.z, SoundEvents.RESPAWN_ANCHOR_DEPLETE.value(), SoundSource.PLAYERS, 0.8f, 0.6f)
        AbilityServices.messaging.tell(player, Component.literal("☠ Загробний Світ відпустив вас"))
    }

    /** A player who left the game in the dark is given back on the next join by [Otherworlds]. */
    fun install() = Otherworlds.register(LEVEL)
}
