package me.vangoo.mysteries.pathways.visionary.abilities

import me.vangoo.domain.services.SequenceScaler
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityMode
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.context.Scheduling
import me.vangoo.mysteries.ability.context.on
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.mindWhisper
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.event.IncomingDamage
import me.vangoo.mysteries.event.MobTargeting
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Mind
import me.vangoo.mysteries.pathways.visionary.Psyche
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import me.vangoo.mysteries.schedule.TaskHandle
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.phys.Vec3
import kotlin.math.roundToInt

/**
 * Visionary, Seq. 7 (Psychiatrist): **Psychological Cue** (Visionary plan, §6.9). The identity is the old Psychic Cue's.
 *
 * Words said a certain way: the Psychiatrist suggests an arrangement, and the target keeps it without noticing. The cue
 * is spoken, so the target must be near enough to hear it and calm enough to listen — not in a fight these five
 * seconds. None of the modes is a potion:
 *
 * | mode | what is suggested | for |
 * |---|---|---|
 * | I am no enemy | the target will not take the caster for a target, nor strike them, until the caster strikes first | 60 s |
 * | Go | the one nearest the caster goes where the caster looks: a mob walks there; a player's legs take them there as if the game had their controls, until they resist with a key of their own | 30 s |
 * | Clarity (on oneself) | less sanity lost in the Mind World, and the frenzy and the dragon's awe find one braced | 60 s |
 *
 * Onlookers see a thin ring from the caster's mouth to the target's ear and a seed of light sink into the head; the
 * target sees nothing. Body Language can tell something is hidden there, and only Appeasement takes it out.
 */
class PsychicCue : ActiveAbility(AbilityIdentity.of("visionary_psychic_cue")) {

    override val displayName: Component = Component.literal("Психологічна підказка")

    override val spiritualityCost: Int = COST

    override fun cooldownSeconds(sequence: Sequence): Int =
        (BASE_COOLDOWN_SECONDS / SequenceScaler.calculateMultiplier(sequence.level, SequenceScaler.ScalingStrategy.MODERATE)).roundToInt()

    override fun description(sequence: Sequence): Component = Component.literal(
        "Навіює цілі домовленість, і та виконує її, сама того не помічаючи. Ціль має бути поруч і спокійною.\n" +
            "▪ Я не ворог: ${FRIEND_TICKS / TICKS_PER_SECOND} с не нападає на вас, поки ви не вдарите першим\n" +
            "▪ Іди: найближчий до вас ${GO_TICKS / TICKS_PER_SECOND} с сам іде туди, куди ви дивитесь; гравець зупиняється, лише коли опирається\n" +
            "▪ Ясність: на собі, ${CLARITY_TICKS / TICKS_PER_SECOND} с захищає розум від шалу й страху\n" +
            "▪ Дальність ${HEARING.toInt()} бл.",
    )

    override fun modes(sequence: Sequence): List<AbilityMode> = listOf(
        AbilityMode(FRIEND, Component.literal("Я не ворог")),
        AbilityMode(GO, Component.literal("Іди")),
        AbilityMode(CLARITY, Component.literal("Ясність")),
    )

    override fun cast(context: CastContext): AbilityOutcome {
        val caster = context.caster
        if (caster.isShiftKeyDown) {
            val next = context.modes.cycle(caster.uuid, this, context.sequence)
            return AbilityOutcome.Awaiting(Component.literal("Підказка: ${next?.name?.string}"))
        }
        val mode = mode(context)
        if (mode == CLARITY) {
            Psyche.mark(caster, Psyche.Mark.CLARITY, CLARITY_TICKS)
            privateSound(caster, caster.eyePosition, ModSounds.MIND_WHISPER, 0.5f, 1.4f)
            return AbilityOutcome.Done()
        }

        // Go: the eyes are on the place, so the cue goes to whoever stands nearest; otherwise to whoever is looked at.
        val place = if (mode == GO) {
            context.targeting.blockLookingAt(GO_REACH)?.above() ?: return AbilityOutcome.failed("Подивіться туди, куди її послати")
        } else null
        val target = (if (place != null) context.targeting.livingNear(HEARING).minByOrNull { it.distanceToSqr(caster) } else context.targeting.lookingAt(HEARING))
            ?: return AbilityOutcome.failed("Ціль має бути поруч, щоб почути")
        if (agitated(target)) return AbilityOutcome.failed("Ціль надто збуджена, щоб слухати")

        mindWhisper(context.level, caster, target)
        val casterId = caster.uuid
        val scheduling = context.scheduling
        val events = context.events
        scheduling.after(Mind.RIPPLE_TICKS) {
            if (!target.isAlive) return@after
            if (place == null) {
                Psyche.mark(target, Psyche.Mark.CUE, FRIEND_TICKS, casterId)
                if ((target as? Mob)?.target?.uuid == casterId) target.target = null
                events.on<MobTargeting>(FRIEND_TICKS) { event ->
                    if (event.mob === target && event.target.uuid == casterId && Psyche.by(target, Psyche.Mark.CUE) == casterId) event.deny()
                }
                events.on<IncomingDamage>(FRIEND_TICKS) { damage ->
                    if (Psyche.by(target, Psyche.Mark.CUE) != casterId) return@on
                    when {
                        damage.attacker === target && damage.victim.uuid == casterId -> damage.cancel()
                        // Struck first: the arrangement no longer holds.
                        damage.attacker?.uuid == casterId && damage.victim === target -> Psyche.remove(target, Psyche.Mark.CUE)
                    }
                }
            } else {
                val sway = if (target is ServerPlayer) Psyche.Sway(Psyche.Sway.Kind.WALK, at = place) else null
                Psyche.mark(target, Psyche.Mark.CUE, GO_TICKS, casterId, sway)
                if (target is Mob) walk(target, place, scheduling)
            }
        }
        return AbilityOutcome.Done()
    }

    /** A mob sent somewhere walks there of its own accord while the cue holds, and stays once it is there. */
    private fun walk(mob: Mob, place: BlockPos, scheduling: Scheduling) {
        val goal = Vec3.atBottomCenterOf(place)
        var beat: TaskHandle? = null
        beat = scheduling.every(WALK_STEP_TICKS, delayTicks = 0) {
            if (!mob.isAlive || !Psyche.has(mob, Psyche.Mark.CUE) || mob.position().distanceTo(goal) < ARRIVED) {
                beat?.cancel()
                return@every
            }
            mob.navigation.moveTo(goal.x, goal.y, goal.z, WALK_SPEED)
        }
    }

    /** In a fight these five seconds, or set on someone: a mind like that does not listen. */
    private fun agitated(target: LivingEntity): Boolean {
        fun recent(stamp: Int) = stamp > 0 && target.tickCount - stamp < CALM_TICKS
        return (target as? Mob)?.target != null || recent(target.lastHurtByMobTimestamp) || recent(target.lastHurtMobTimestamp)
    }

    private companion object {
        const val FRIEND = "friend"
        const val GO = "go"
        const val CLARITY = "clarity"
        const val HEARING = 6.0
        const val GO_REACH = 32.0
        const val COST = 40
        const val BASE_COOLDOWN_SECONDS = 20
        const val CALM_TICKS = 5 * TICKS_PER_SECOND
        const val FRIEND_TICKS = 60 * TICKS_PER_SECOND
        const val GO_TICKS = 30 * TICKS_PER_SECOND
        const val CLARITY_TICKS = 60 * TICKS_PER_SECOND
        const val WALK_STEP_TICKS = 20
        const val WALK_SPEED = 1.0
        const val ARRIVED = 1.5
    }
}
