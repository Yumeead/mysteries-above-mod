package me.vangoo.mysteries.pathways.visionary.abilities

import me.vangoo.domain.services.SequenceScaler
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.context.Beyonders
import me.vangoo.mysteries.ability.context.Events
import me.vangoo.mysteries.ability.context.Fizzle
import me.vangoo.mysteries.ability.context.Scheduling
import me.vangoo.mysteries.ability.context.on
import me.vangoo.mysteries.ability.session
import me.vangoo.mysteries.creature.Creatures
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.mindLens
import me.vangoo.mysteries.effect.mindRipple
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.event.IncomingDamage
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Mind
import me.vangoo.mysteries.pathways.visionary.Guard
import me.vangoo.mysteries.pathways.visionary.Psyche
import me.vangoo.mysteries.pathways.visionary.glaze
import me.vangoo.mysteries.pathways.visionary.guardOf
import me.vangoo.mysteries.pathways.visionary.settle
import me.vangoo.mysteries.pathways.visionary.windup
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import me.vangoo.mysteries.schedule.TaskHandle
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import kotlin.math.roundToInt

/**
 * Visionary, Seq. 7 (Psychiatrist): **Frenzy** (Visionary plan, §6.5). The identity is the old Surge of Insanity's.
 *
 * One mind, not a crowd: the caster's pupils widen, a double ring runs from their eyes to the target's head, and where it
 * lands the target's emotions are stirred into a frenzy. A player's screen throbs red and iridescent with their heart,
 * and for six seconds they cannot crouch or raise a shield and take a fifth more damage; a Beyonder loses sanity too,
 * more the less of it is left. A mob turns on whatever lives nearest, friend or foe.
 *
 * Seen coming: the ring flies for a few ticks, and whoever broke the line of sight meanwhile dodged it. Looking the caster
 * in the eye through the wind-up lets it in half again as hard; crouching while looking, or a cue of clarity, halves it.
 */
class Frenzy : ActiveAbility(AbilityIdentity.of("visionary_surge_of_insanity")) {

    override val displayName: Component = Component.literal("Шал")

    override val spiritualityCost: Int = 60

    override fun cooldownSeconds(sequence: Sequence): Int = COOLDOWN_SECONDS

    override fun description(sequence: Sequence): Component = Component.literal(
        "Розбурхує розум цілі під поглядом і кидає її в шал на ${frenzyTicks(sequence) / TICKS_PER_SECOND} с.\n" +
            "▪ Гравець не може присісти й підняти щит і отримує на ${((DAMAGE_TAKEN - 1) * 100).roundToInt()} % більше шкоди\n" +
            "▪ Потойбічний втрачає глузд; моб кидається на найближче живе\n" +
            "▪ Хто сховався від брижі, ухилився; хто дивився вам в очі, отримує сильніше\n" +
            "▪ Дальність ${RANGE.toInt()} бл., відкат $COOLDOWN_SECONDS с",
    )

    override fun cast(context: CastContext): AbilityOutcome {
        val target = context.targeting.lookingAt(RANGE) ?: return AbilityOutcome.failed("Нікого немає під поглядом")
        val ticket = context.cast
        val beyonders = context.beyonders
        val messaging = context.messaging
        val scheduling = context.scheduling
        val events = context.events
        val level = context.level

        context.session {
            try {
                val watch = windup(WINDUP_TICKS, listOf(target))?.single() ?: return@session
                val caster = owner ?: return@session
                val sequence = beyonder?.sequence ?: return@session
                ticket.complete()
                mindRipple(level, caster, target)
                waitTicks(Mind.RIPPLE_TICKS)
                if (!target.isAlive || !caster.hasLineOfSight(target)) {
                    messaging.hint(ownerId, Component.literal("Ціль сховалась від погляду"), Fizzle.SPARK)
                    return@session
                }
                val guard = guardOf(beyonders, sequence, watch)
                if (guard == Guard.ABOVE) {
                    messaging.hint(ownerId, Component.literal("Цей розум сильніший за ваш"), Fizzle.SPARK)
                    return@session
                }
                if (guard == Guard.HELD) {
                    messaging.hint(ownerId, Component.literal("Цей розум щось тримає"), Fizzle.SPARK)
                    return@session
                }
                land(level, caster, target, sequence, guard, beyonders, scheduling, events)
            } finally {
                settle(owner)
            }
        }
        return AbilityOutcome.Awaiting()
    }

    private fun land(
        level: ServerLevel,
        caster: ServerPlayer,
        target: LivingEntity,
        sequence: Sequence,
        guard: Guard,
        beyonders: Beyonders,
        scheduling: Scheduling,
        events: Events,
    ) {
        val strength = when (guard) {
            Guard.MET -> EYES_MET
            Guard.PREPARED -> BRACED
            else -> 1.0
        }
        val ticks = (frenzyTicks(sequence) * minOf(strength, 1.0)).roundToInt()
        val victimId = target.uuid
        Psyche.mark(target, Psyche.Mark.FRENZY, ticks, caster.uuid, Psyche.Sway(Psyche.Sway.Kind.FRENZY))
        events.on<IncomingDamage>(ticks) { damage ->
            if (damage.victim.uuid == victimId && Psyche.has(damage.victim, Psyche.Mark.FRENZY)) damage.scale(DAMAGE_TAKEN)
        }
        target.hurtServer(level, level.damageSources().indirectMagic(caster, caster), (BASE_DAMAGE * strength).toFloat())
        glaze(target, ticks, scheduling)

        if (target is ServerPlayer) {
            mindLens(target, Mind.Lens.FRENZY, ticks)
            privateSound(target, target.eyePosition, ModSounds.MIND_PULSE, 1f, 1.3f)
            beyonders.of(victimId)?.let { mind ->
                // A mind already slipping gives way faster.
                val slipping = if (mind.sanityLoss.scale >= SLIPPING) SLIPPING_EXTRA else 1.0
                mind.increaseSanityLoss((sanityLoss(sequence) * strength * slipping).roundToInt())
            }
        } else if (target is Mob) {
            rampage(target, scheduling)
        }
    }

    /** A frenzied mob goes for whatever lives nearest, without telling friend from foe, while the frenzy lasts. */
    private fun rampage(mob: Mob, scheduling: Scheduling) {
        var beat: TaskHandle? = null
        beat = scheduling.every(RETARGET_TICKS, delayTicks = 0) {
            if (!mob.isAlive || !Psyche.has(mob, Psyche.Mark.FRENZY)) {
                beat?.cancel()
                if (mob.isAlive) mob.target = null
                return@every
            }
            val prey = mob.level().getEntitiesOfClass(LivingEntity::class.java, mob.boundingBox.inflate(RAMPAGE_REACH)) {
                it !== mob && it.isAlive && !(it is ServerPlayer && it.isSpectator)
            }.minByOrNull { it.distanceToSqr(mob) } ?: return@every
            // ponytail: a creature-engine mind picks targets itself; a heavy grudge steers it the same way.
            Creatures.mindOf(mob)?.threat?.add(prey.uuid, RAMPAGE_GRUDGE)
            if (mob.target !== prey) mob.target = prey
        }
    }

    private fun frenzyTicks(sequence: Sequence): Int =
        scale(BASE_FRENZY_SECONDS, sequence, SequenceScaler.ScalingStrategy.WEAK) * TICKS_PER_SECOND

    private fun sanityLoss(sequence: Sequence): Int = scale(BASE_SANITY_LOSS, sequence, SequenceScaler.ScalingStrategy.MODERATE)

    private companion object {
        const val RANGE = 16.0
        const val COOLDOWN_SECONDS = 20
        const val WINDUP_TICKS = 8
        const val BASE_FRENZY_SECONDS = 6
        const val BASE_SANITY_LOSS = 6
        const val BASE_DAMAGE = 3.0
        const val DAMAGE_TAKEN = 1.2
        const val EYES_MET = 1.5
        const val BRACED = 0.5
        const val SLIPPING = 50
        const val SLIPPING_EXTRA = 1.5
        const val RETARGET_TICKS = 10
        const val RAMPAGE_REACH = 12.0
        const val RAMPAGE_GRUDGE = 1000.0
    }
}
