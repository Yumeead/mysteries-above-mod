package me.vangoo.mysteries.pathways.door

import me.vangoo.domain.valueobjects.SequenceBasedSuccessChance
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.WorldEffectPayload
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.level.Level
import net.minecraft.world.phys.Vec3
import java.util.UUID

/**
 * The patterns of powers just used, each standing for [WorldEffectPayload.Pattern.TICKS] over whoever used it and seen by
 * one Scribe: what they may still write down. Where it stands is worked out by the same rule on both sides.
 */
object Patterns {

    class Pattern(
        val id: Int, val power: ActiveAbility, val sequence: Int, val until: Long,
        private val level: ResourceKey<Level>, private val body: Int, private val feet: Vec3, private val tall: Double,
    ) {
        fun spot(reader: ServerPlayer): Vec3? {
            if (reader.level().dimension() != level) return null
            val now = reader.level().getEntity(body)?.position() ?: feet
            return WorldEffectPayload.Pattern.spot(now, tall, reader.eyePosition)
        }
    }

    private val seen = HashMap<UUID, MutableList<Pattern>>()
    private var ids = 0

    /** [reader] sees the pattern of [power] over [body], if it happened before their eyes. */
    fun show(reader: ServerPlayer, body: LivingEntity, power: ActiveAbility, sequence: Int) {
        val now = AbilityServices.scheduling.tick
        seen.values.forEach { all -> all.removeAll { it.until < now } }
        seen.values.removeAll { it.isEmpty() }
        if (reader.level() !== body.level() || reader.distanceToSqr(body) > RANGE * RANGE) return
        val pattern = Pattern(
            ids++, power, sequence, now + WorldEffectPayload.Pattern.TICKS + LATE_TICKS,
            body.level().dimension(), body.id, body.position(), body.bbHeight.toDouble(),
        )
        val spot = pattern.spot(reader) ?: return
        if (spot.subtract(reader.eyePosition).normalize().dot(reader.lookAngle) < IN_VIEW || !reader.hasLineOfSight(body)) return
        seen.getOrPut(reader.uuid) { mutableListOf() } += pattern
        val chance = chance(reader, pattern).calculateChance().toFloat()
        ModChannels.WORLD_EFFECT.sendTo(reader, WorldEffectPayload.Pattern(pattern.id, body.id, power.identity.id, chance))
        privateSound(reader, spot, SoundEvents.ENCHANTMENT_TABLE_USE, 0.35f, 1.7f)
    }

    fun chance(reader: ServerPlayer, pattern: Pattern): SequenceBasedSuccessChance = SequenceBasedSuccessChance(
        AbilityServices.beyonders.of(reader.uuid)?.sequenceLevel ?: 9, pattern.sequence,
    )

    /** The one [reader] is looking at now. */
    fun under(reader: ServerPlayer): Pattern? {
        val now = AbilityServices.scheduling.tick
        val eye = reader.eyePosition
        val look = reader.lookAngle
        return seen[reader.uuid].orEmpty()
            .filter { it.until >= now && WorldEffectPayload.Pattern.gazed(it.spot(reader) ?: return@filter false, eye, look) }
            .maxByOrNull { it.spot(reader)!!.subtract(eye).normalize().dot(look) }
    }

    /** Off the air and onto the paper: it cannot be written twice. */
    fun take(reader: ServerPlayer, pattern: Pattern) {
        seen[reader.uuid]?.remove(pattern)
    }

    fun reset() = seen.clear()

    const val RANGE = 30.0

    /** Within sixty degrees of where the Scribe looks: seen, if only out of the corner of the eye. */
    private const val IN_VIEW = 0.5

    /** The client sees it a little later than it was sent, and its answer comes later still. */
    private const val LATE_TICKS = 5
}
