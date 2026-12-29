package me.vangoo.mysteries.pathways.tyrant

import me.vangoo.mysteries.ability.Ability
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.later
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.payload.TyrantShape
import me.vangoo.mysteries.pathways.tyrant.abilities.SailorBody
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentSyncPredicate
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.Registries
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundSource
import net.minecraft.tags.BlockTags
import net.minecraft.tags.DamageTypeTags
import net.minecraft.tags.FluidTags
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.damagesource.DamageTypes
import net.minecraft.world.effect.MobEffectUtil
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.animal.golem.AbstractGolem
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.level.block.CampfireBlock
import java.util.UUID

/**
 * A film of water drawn tight over a head (the Seafarer's). What it takes is the breath the game itself keeps: three times as
 * fast as the sea does, and only when none is left does it hurt. Whoever wears it cannot speak ([Ability.spoken]).
 *
 * It goes when its time is over, when its maker lets it go or takes a heavy blow, when fire comes near it, and in real water,
 * where it is only water among water.
 */
object Film {

    /** Synced to everybody: the head in it is for all to see, and the world through it for whoever wears it. */
    private val ON: AttachmentType<Boolean> by lazy {
        AttachmentRegistry.create(modId("water_film")) { it.syncWith(ByteBufCodecs.BOOL, AttachmentSyncPredicate.all()) }
    }

    private class Worn(val body: LivingEntity, val by: LivingEntity, val harm: Float, var left: Int) {
        var air = body.airSupply.toFloat()
        var choked = 0
    }

    private val worn = HashMap<UUID, Worn>()

    fun install() {
        ON
        ServerTickEvents.END_SERVER_TICK.register { tick() }
        ServerLivingEntityEvents.AFTER_DAMAGE.register { victim, source, _, taken, _ ->
            if (worn.isEmpty()) return@register
            if (source.`is`(DamageTypeTags.IS_FIRE)) takeOff(victim, boils = true)
            if (taken >= HEAVY) worn.values.filter { it.by.uuid == victim.uuid && it.body !== victim }.forEach { takeOff(it.body) }
        }
    }

    fun reset() = worn.clear()

    fun covers(body: Entity): Boolean = body.getAttached(ON) == true

    /** The dead, the fish, whoever breathes water and what was never alive: there is no breath to take from them. */
    fun breathes(body: LivingEntity): Boolean =
        !body.canBreatheUnderwater() && !MobEffectUtil.hasWaterBreathing(body) && body !is AbstractGolem && body !is ArmorStand && (SailorBody.of(body) ?: 10) > 5

    /** The clot flies from the hands of [by] into the face of [prey]: [close] it there [TyrantShape.Clot.FLIGHT] ticks later. `false`: a curtain in the way has drunk it. */
    fun send(by: LivingEntity, prey: LivingEntity): Boolean {
        Curtain.meets(by.world, by.eyePosition, prey.eyePosition, by.uuid)?.let { water ->
            later(AbilityServices.scheduling, TyrantShape.Clot.FLIGHT / 2) { water.splash() }
            return false
        }
        tell(by, TyrantShape.Clot(by.id, prey.id))
        return true
    }

    /** It has come to the face of [prey], if they are still there, and draws tight. */
    fun close(prey: LivingEntity, by: LivingEntity, ticks: Int, harm: Float) {
        if (!prey.isAlive || prey.level() !== by.level()) return
        wrap(prey, by, ticks, harm)
        prey.level().playSound(null, prey.x, prey.eyeY, prey.z, ModSounds.FILM_CLOSES, SoundSource.PLAYERS, 1f, 1f)
    }

    /** [body] wears it for [ticks]; [harm] a second once there is nothing left to breathe. */
    fun wrap(body: LivingEntity, by: LivingEntity, ticks: Int, harm: Float) {
        worn[body.uuid] = Worn(body, by, harm, ticks)
        body.setAttached(ON, true)
        Soaked.soak(body)
        hush(body)
    }

    fun takeOff(body: LivingEntity, boils: Boolean = false) {
        worn.remove(body.uuid) ?: return
        body.removeAttached(ON)
        body.level().playSound(null, body.x, body.eyeY, body.z, if (boils) ModSounds.FILM_BOILS else ModSounds.FILM_FALLS, SoundSource.PLAYERS, 0.9f, 1f)
    }

    /** What the wearer was saying is cut short. */
    private fun hush(body: LivingEntity) {
        Song.hush(body)
        val speaker = AbilityServices.beyonders.of(body.uuid) ?: return
        for (power in speaker.abilities) if (power is Ability && power.spoken) AbilityServices.scheduling.stop(body.uuid, power.identity)
    }

    private fun tick() {
        for (film in worn.values.toList()) {
            val body = film.body
            when {
                body.isRemoved || !body.isAlive -> { worn.remove(body.uuid); body.removeAttached(ON) }
                --film.left <= 0 || !film.by.isAlive || film.by.isRemoved || body.isInWater -> takeOff(body)
                body.isOnFire || film.left % LOOKS == 0 && nearFire(body) -> takeOff(body, boils = true)
                else -> choke(film)
            }
        }
    }

    private fun choke(film: Worn) {
        val body = film.body
        val level = body.level() as? net.minecraft.server.level.ServerLevel ?: return
        if (body is ServerPlayer && (body.abilities.invulnerable || body.isSpectator)) return
        // One who can hold their breath in the sea can hold it here.
        val keeps = body.attributes.let { if (it.hasAttribute(Attributes.OXYGEN_BONUS)) it.getValue(Attributes.OXYGEN_BONUS) else 0.0 }
        if (keeps <= 0 || body.random.nextDouble() < 1 / (keeps + 1)) film.air -= SPENDS
        // Vanilla has just given some of it back: the body is out of the water for all it knows.
        body.airSupply = film.air.toInt().coerceIn(0, body.maxAirSupply)
        if (film.air > 0 || film.choked++ % SECOND != 0) return
        body.hurtServer(level, DamageSource(level.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(DamageTypes.DROWN), film.by), film.harm)
    }

    private fun nearFire(body: LivingEntity): Boolean {
        val level = body.level()
        return BlockPos.betweenClosedStream(body.boundingBox.inflate(NEAR)).anyMatch { pos ->
            val state = level.getBlockState(pos)
            state.`is`(BlockTags.FIRE) || state.fluidState.`is`(FluidTags.LAVA) || state.block is CampfireBlock && CampfireBlock.isLitCampfire(state)
        }
    }

    /** Ticks for the water to come to the hands. */
    const val GATHERS = 8

    /** A breath a tick is what the sea takes. */
    private const val SPENDS = 3f
    private const val SECOND = 20
    private const val LOOKS = 5
    private const val NEAR = 1.0
    /** A blow this hard breaks the hold its maker has on it. */
    const val HEAVY = 4f
}
