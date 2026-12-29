package me.vangoo.mysteries.pathways.tyrant.abilities

import me.vangoo.domain.services.SequenceScaler
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.SessionScope
import me.vangoo.mysteries.ability.session
import me.vangoo.mysteries.ability.sessionRunning
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.TyrantShape
import me.vangoo.mysteries.net.payload.TyrantShape.Lunge.Kind
import me.vangoo.mysteries.pathways.tyrant.Swell
import kotlinx.coroutines.isActive
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.sin

/**
 * Tyrant, Seq. 9 (Sailor): **Sea Lunge**. The sea does not throw the Sailor, it carries them.
 *
 * - On land a swell rises under the feet and is ridden for [LAND_REACH] blocks. Whoever stands in the way is taken along to
 *   the end of it, and dashed against the wall if there is one ([Swell]).
 * - In water one turns like a drill, any way one looks.
 * - From Seq. 6 one more lunge may be had in the air before landing: until then the cooldown of the first one waits.
 */
class SeaLunge : ActiveAbility(AbilityIdentity.of("tyrant_sea_lunge")) {

    override val displayName: Component = Component.literal("Морський ривок")

    override val spiritualityCost: Int = 35

    override fun cooldownSeconds(sequence: Sequence): Int = COOLDOWN_SECONDS

    override fun description(sequence: Sequence): Component = Component.literal(
        "Під ногами здіймається хвиля й несе вас уперед разом з усіма, хто на шляху.\n" +
            "▪ Шкода: ${contact(sequence)}, об стіну ще ${slam(sequence)}\n" +
            "▪ Дальність ${LAND_REACH.toInt()} бл., під дощем на третину далі\n" +
            "▪ У воді: ${WATER_REACH.toInt()} бл. туди, куди дивитесь" +
            if (sequence.level <= AIRY) "\n▪ Поки не приземлились, можна зробити ще один у повітрі" else "",
    )

    override fun cast(context: CastContext): AbilityOutcome {
        val caster = context.caster
        val level = context.level
        val again = context.sessionRunning
        val floor = Swell.floor(level, caster, caster.position(), 0.6, NEAR_GROUND)
        val kind = when {
            caster.isInWater && (caster.isUnderWater || !caster.onGround()) -> Kind.SPIN
            context.sequence.level <= AIRY && (again || floor == null) -> Kind.LEAP
            floor != null -> Kind.WAVE
            else -> return AbilityOutcome.failed("Хвилі нізвідки здійнятися: під ногами порожньо")
        }
        val look = context.look
        val way = if (kind == Kind.WAVE) Vec3(look.x, 0.0, look.z).let { if (it.lengthSqr() < 1e-4) Vec3.directionFromRotation(0f, caster.yRot) else it.normalize() } else look.normalize()
        val rain = if (kind != Kind.SPIN && level.isRainingAt(BlockPos.containing(caster.eyePosition))) RAIN else 1.0
        val swell = Swell(contact(context.sequence).toFloat(), slam(context.sequence).toFloat())
        val airy = context.sequence.level <= AIRY
        val cooldowns = context.cooldowns
        val scheduling = context.scheduling

        ModChannels.WORLD_EFFECT.sendTo(PlayerLookup.tracking(caster) + caster, TyrantShape.Lunge(caster.id, way, kind))
        sound(caster, if (kind == Kind.WAVE) ModSounds.TIDE_GATHER else ModSounds.TIDE_RUN)

        context.session {
            // The first of two: its cooldown begins when there is no second to come.
            val waits = airy && kind == Kind.WAVE
            waitTicks(1)
            if (waits) cooldowns.clear(ownerId, identity)
            var wall = false
            try {
                if (kind == Kind.WAVE) {
                    waitTicks(TyrantShape.Lunge.GATHER - 1)
                    owner?.let { sound(it, ModSounds.TIDE_RUN) }
                    wall = ride(swell, way, LAND_REACH * rain)
                } else {
                    wall = dart(swell, way, kind, ((if (kind == Kind.SPIN) WATER_REACH else AIR_REACH) * rain / (if (kind == Kind.SPIN) WATER_SPEED else AIR_SPEED)).toInt())
                }
            } finally {
                // A second lunge has taken over from this one: the shape and the body are its own already.
                val replaced = !isActive && scheduling.isRunning(ownerId, identity)
                if (!replaced) owner?.let {
                    if (kind == Kind.SPIN) it.setLivingEntityFlag(SPINNING, false)
                    ModChannels.WORLD_EFFECT.sendTo(PlayerLookup.tracking(it) + it, TyrantShape.Break(it.id, wall))
                    if (kind == Kind.WAVE) sound(it, ModSounds.TIDE_CRASH)
                }
            }
            if (!waits) return@session
            var left = HANG
            while (left-- > 0 && owner?.onGround() == false) waitTicks(1)
            cooldowns.set(ownerId, identity, COOLDOWN_SECONDS)
        }
        return AbilityOutcome.Done(Component.empty())
    }

    /** Over the ground on top of the swell, which goes up steps and off edges as water would. `true`: it broke on a wall. */
    private suspend fun SessionScope.ride(swell: Swell, way: Vec3, reach: Double): Boolean {
        var gone = 0.0
        var tick = 0
        // Where the back of the wave is. The place of a player comes here late: steered by it alone, they are thrown up over the water and sink in it by turns.
        var back = owner?.y ?: return false
        while (gone < reach) {
            // So much water does not start at once, and it slows as its crest begins to fall.
            val speed = minOf(START + tick * GAINS, LAND_SPEED, FALLING + (reach - gone) * 0.09)
            val pace = way.scale(speed)
            val rocks = 0.1 * sin(tick * 0.45)
            gone += speed
            tick++
            val rider = owner ?: return false
            val level = rider.level()
            val here = Swell.floor(level, rider, rider.position(), 0.4, FALLS)
            val next = Swell.floor(level, rider, rider.position().add(way), 0.4, FALLS)
            // Off the edge of a cliff the water falls, and its rider flies on.
            if (here == null) return false.also { swell.letGo(pace); Swell.push(rider, pace.add(0.0, 0.1, 0.0)) }
            val floor = maxOf(here, next ?: here)
            if (Swell.blocked(level, rider, pace, over = (floor + STEP - rider.y).coerceAtLeast(0.1))) {
                swell.dashAll(rider)
                Swell.push(rider, way.scale(-0.12).add(0.0, 0.12, 0.0))
                return true
            }
            val rise = ((floor + LIFT + rocks - back) * 0.4).coerceIn(-0.5, 0.45)
            Swell.push(rider, pace.add(0.0, rise + (back - rider.y).coerceIn(-1.0, 1.0) * 0.15, 0.0))
            back += rise
            val heart = Vec3(rider.x, floor + 0.35, rider.z).add(way.scale(1.3))
            swell.take(rider, AABB.ofSize(heart.add(0.0, 0.6, 0.0), 2.4, 2.2, 2.4))
            if (swell.carry(rider, pace, heart)) {
                Swell.push(rider, way.scale(0.1))
                return true
            }
            waitTicks(1)
        }
        // The crest goes over and throws them all on.
        owner?.let { Swell.push(it, way.scale(0.2).add(0.0, 0.05, 0.0)) }
        swell.letGo(way.scale(0.42).add(0.0, 0.28, 0.0))
        return false
    }

    /** Straight along the look, with nothing to ride on. */
    private suspend fun SessionScope.dart(swell: Swell, way: Vec3, kind: Kind, ticks: Int): Boolean {
        val pace = way.scale(if (kind == Kind.SPIN) WATER_SPEED else AIR_SPEED)
        repeat(ticks) {
            val diver = owner ?: return false
            // Out of the sea it goes as a dolphin does.
            if (kind == Kind.SPIN && !diver.isInWater) return false.also { Swell.push(diver, pace.scale(0.75)); swell.letGo(pace.scale(0.5)) }
            if (kind == Kind.SPIN) diver.setLivingEntityFlag(SPINNING, true)
            if (Swell.blocked(diver.level(), diver, pace, over = 0.1)) {
                swell.dashAll(diver)
                Swell.push(diver, way.scale(-0.1))
                return true
            }
            Swell.push(diver, pace)
            swell.take(diver, diver.boundingBox.inflate(0.9).move(way.scale(0.6)))
            if (swell.carry(diver, pace, diver.position().add(way.scale(1.2)))) return true
            waitTicks(1)
        }
        owner?.let { Swell.push(it, way.scale(0.3)) }
        swell.letGo(way.scale(0.5))
        return false
    }

    private fun sound(at: ServerPlayer, sound: SoundEvent) =
        at.level().playSound(null, at.x, at.y, at.z, sound, SoundSource.PLAYERS, 1f, 0.95f + at.random.nextFloat() * 0.1f)

    private fun contact(sequence: Sequence): Int = scale(3, sequence, SequenceScaler.ScalingStrategy.MODERATE)
    private fun slam(sequence: Sequence): Int = scale(5, sequence, SequenceScaler.ScalingStrategy.MODERATE)

    private companion object {
        const val COOLDOWN_SECONDS = 6
        const val LAND_REACH = 8.0
        const val WATER_REACH = 34.0
        const val AIR_REACH = 8.0
        /** Blocks a tick: more than twice as fast as one runs. Its water has to gather sooner then as well (`Tides.RISE`). */
        const val LAND_SPEED = 0.68
        const val START = 0.26
        const val GAINS = 0.11
        const val FALLING = 0.34
        const val AIR_SPEED = 0.9
        const val WATER_SPEED = 1.7
        const val RAIN = 4 / 3.0
        const val AIRY = 6
        /** How far below the feet there may be ground for a wave to rise from. */
        const val NEAR_GROUND = 2.5
        const val FALLS = 3.0
        const val LIFT = 1.0
        /** What the swell goes over without breaking on it. */
        const val STEP = 1.1
        /** How long the second lunge may be waited for in the air. */
        const val HANG = 40
        /** The vanilla flag of one spinning with a trident (`LivingEntity.LIVING_ENTITY_FLAG_SPIN_ATTACK`). */
        const val SPINNING = 4
    }
}
