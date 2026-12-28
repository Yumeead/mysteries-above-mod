package me.vangoo.mysteries.pathways.visionary.abilities

import me.vangoo.domain.services.SequenceScaler
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityMode
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.SessionScope
import me.vangoo.mysteries.ability.context.Beyonders
import me.vangoo.mysteries.ability.context.Fizzle
import me.vangoo.mysteries.ability.context.Scheduling
import me.vangoo.mysteries.ability.session
import me.vangoo.mysteries.creature.Creatures
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.mindEcho
import me.vangoo.mysteries.effect.mindLens
import me.vangoo.mysteries.effect.mindWatch
import me.vangoo.mysteries.effect.mindWhisper
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.net.payload.VisionaryShape.Mind
import me.vangoo.mysteries.pathways.common.Faces
import me.vangoo.mysteries.pathways.justiciar.Dossiers
import me.vangoo.mysteries.pathways.visionary.Cues
import me.vangoo.mysteries.pathways.visionary.Psyche
import me.vangoo.mysteries.pathways.visionary.Slumber
import me.vangoo.mysteries.pathways.visionary.gap
import me.vangoo.mysteries.pathways.visionary.looksAt
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import me.vangoo.mysteries.schedule.TaskHandle
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.NeutralMob
import net.minecraft.world.entity.ai.memory.MemoryModuleType
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Visionary, Seq. 7 (Psychiatrist): **Psychological Cue** (Visionary plan, §6.9); from Seq. 6 (Hypnotist) the pocket watch
 * joins it, and with it **Hypnosis** (§6.10). The identity is the old Psychic Cue's throughout.
 *
 * Words said a certain way: a thought planted beforehand, which waits in the mind for its moment ([Cues] says what each
 * one does then). It is spoken, so the target must be near enough to hear it and calm enough to listen — not in a fight
 * these five seconds. "Hold on" is said to oneself when nobody is under the gaze.
 *
 * Onlookers see a thin ring from the caster's mouth to the target's ear and a seed of light sink into the head; the
 * target sees nothing. Body Language can tell something is hidden there, and only Appeasement takes it out.
 *
 * ## Hypnosis
 *
 * The Hypnotist makes the mind fix on something — a pocket watch swinging on its chain — and opens the door into it.
 * The target must watch it three seconds from no further than five blocks (a mob out of a fight fixes on it by itself);
 * its view curls slowly towards the watch, and on success the watch clicks and the world blanches. Two modes ask for it:
 *
 * | mode | what | for |
 * |---|---|---|
 * | Sleep | lies down asleep where it stands, eyes shut; a blow wakes it. A sleeper with no bed: the Dreamwalker's powers reach it | 30 s |
 * | Forget | a mob drops its anger; a Beyonder forgets the caster: Good Memory, a Sheriff's files, the Faceless's faces | — |
 *
 * A mind two Sequences above the caster's does not open.
 */
class PsychicCue : ActiveAbility(AbilityIdentity.of("visionary_psychic_cue")) {

    override val displayName: Component = Component.literal("Психологічна підказка")

    override val spoken: Boolean get() = true

    override val spiritualityCost: Int = COST

    override fun cooldownSeconds(sequence: Sequence): Int =
        (BASE_COOLDOWN_SECONDS / SequenceScaler.calculateMultiplier(sequence.level, SequenceScaler.ScalingStrategy.MODERATE)).roundToInt()

    override fun description(sequence: Sequence): Component = Component.literal(
        "Садить у чужий розум думку, і та до ${Cues.WAIT_TICKS / TICKS_PER_SECOND / 60} хв чекає своєї миті. Ціль має бути поруч і спокійною.\n" +
            "▪ Не болить: після першого сильного удару ${Cues.NUMB_TICKS / TICKS_PER_SECOND} с половина шкоди відкладається, а потім " +
            "наздоганяє поволі. Увесь цей час ціль не відчуває, скільки здоров'я лишилось\n" +
            "▪ Тримайся: перший шал, страх перед драконом чи зрив глузду розбивається об неї. Можна навіяти й собі\n" +
            "▪ Я свій: моби не чіпають вас, доки не вдарите їх самі; у людини зривається лише перший удар по вас\n" +
            (if (hypnosis(sequence)) {
                "▪ Засни: ціль ${FOCUS_TICKS / TICKS_PER_SECOND} с дивиться на годинник у вашій руці й ${SLEEP_TICKS / TICKS_PER_SECOND} с спить, де стоїть; удар будить\n" +
                    "▪ Забудь: теж годинник; моб забуває гнів, Потойбічний забуває вас\n"
            } else "") +
            "▪ Коли думка спрацює, ви почуєте серцебиття з того боку\n" +
            "▪ Одна на людину, щонайбільше ${Cues.MOST} водночас, дальність ${HEARING.toInt()} бл.",
    )

    override fun modes(sequence: Sequence): List<AbilityMode> = listOf(
        AbilityMode(NO_PAIN, Component.literal("Не болить")),
        AbilityMode(STEADY, Component.literal("Тримайся")),
        AbilityMode(KIN, Component.literal("Я свій")),
    ) + if (hypnosis(sequence)) listOf(
        AbilityMode(SLEEP, Component.literal("Засни")),
        AbilityMode(FORGET, Component.literal("Забудь")),
    ) else emptyList()

    override fun cast(context: CastContext): AbilityOutcome {
        val caster = context.caster
        if (caster.isShiftKeyDown) {
            val next = context.modes.cycle(caster.uuid, this, context.sequence)
            return AbilityOutcome.Awaiting(Component.literal("Підказка: ${next?.name?.string}"))
        }
        return when (val mode = mode(context)) {
            SLEEP, FORGET -> hypnotise(context, mode)
            STEADY -> whisper(context, Cues.Cue.STEADY)
            KIN -> whisper(context, Cues.Cue.KIN)
            else -> whisper(context, Cues.Cue.NO_PAIN)
        }
    }

    /** A thought said aloud and taken in unnoticed: it is in the mind once the ring has reached the ear. */
    private fun whisper(context: CastContext, cue: Cues.Cue): AbilityOutcome {
        val caster = context.caster
        val casterId = caster.uuid
        val target = context.targeting.lookingAt(HEARING)
        if (target == null) {
            if (cue != Cues.Cue.STEADY) return AbilityOutcome.failed("Ціль має бути поруч, щоб почути")
            Cues.plant(caster, cue, casterId)
            privateSound(caster, caster.eyePosition, ModSounds.MIND_WHISPER, 0.5f, 1.4f)
            return AbilityOutcome.Done()
        }
        if (agitated(target)) return AbilityOutcome.failed("Ціль надто збуджена, щоб слухати")
        mindWhisper(context.level, caster, target)
        context.scheduling.after(Mind.RIPPLE_TICKS) { if (target.isAlive) Cues.plant(target, cue, casterId) }
        return AbilityOutcome.Done()
    }

    private fun hypnotise(context: CastContext, mode: String): AbilityOutcome {
        val target = context.targeting.lookingAt(WATCH_REACH) ?: return AbilityOutcome.failed("Ціль має бути поруч, щоб побачити годинник")
        if (agitated(target)) return AbilityOutcome.failed("Ціль надто збуджена, щоб слухати")
        if (gap(context.beyonders, context.sequence, target) <= -ABOVE_BY) return AbilityOutcome.failed("Цей розум сильніший за ваш")
        val casterId = context.caster.uuid
        val scheduling = context.scheduling
        val beyonders = context.beyonders
        val ticket = context.cast
        val messaging = context.messaging
        context.session {
            if (!focus(target)) {
                messaging.hint(ownerId, Component.literal("Ціль відвела погляд від годинника"), Fizzle.SPARK)
                return@session
            }
            val owner = owner ?: return@session
            ticket.complete()
            owner.level().playSound(null, owner.x, owner.y, owner.z, SoundEvents.LEVER_CLICK, SoundSource.PLAYERS, 0.6f, 1.8f)
            if (target is ServerPlayer) mindLens(target, Mind.Lens.DREAM, BLANCH_TICKS)
            if (mode == SLEEP) sleep(target, casterId, scheduling) else forget(target, owner, beyonders)
        }
        return AbilityOutcome.Awaiting()
    }

    /**
     * The watch swings for [FOCUS_TICKS] of [target]'s gaze on it, ever wider; `true` once the gaze has rested on it that
     * long, `false` if it never did in time or the target walked off. A mob out of a fight fixes on it by itself.
     */
    private suspend fun SessionScope.focus(target: LivingEntity): Boolean {
        var held = 0
        var waited = 0
        while (held < FOCUS_TICKS) {
            waitTicks(1)
            val caster = owner ?: return false
            if (!target.isAlive || target.distanceTo(caster) > WATCH_REACH + 1 || ++waited > FOCUS_LIMIT_TICKS) return false
            if (target !is ServerPlayer || looksAt(target, caster)) held++
            if (waited % BEAT_TICKS != 1) continue
            val strength = held.toFloat() / FOCUS_TICKS
            mindWatch(caster, target, strength, BEAT_TICKS + 2)
            if (target is ServerPlayer && held > 0) mindLens(target, Mind.Lens.TRANCE, FOCUS_TICKS - held + BEAT_TICKS, focus = caster)
            // Onlookers see the target stand rooted, its outline faintly doubled.
            val onlookers = PlayerLookup.around(caster.level(), target.position(), AUDIENCE).filter { it !== target }
            if (held > 0) mindEcho(onlookers, target, Mind.Echo.SPLIT, BEAT_TICKS + 2)
        }
        return true
    }

    /** Sleep: lies down where it stands; a blow wakes it, and so does the sleep running out or Appeasement. */
    private fun sleep(target: LivingEntity, casterId: UUID, scheduling: Scheduling) {
        Slumber.fallAsleep(target)
        Restraints.hold(target, SLEEP_TICKS)
        Psyche.mark(target, Psyche.Mark.CUE, SLEEP_TICKS, casterId) {
            Slumber.wake(target)
            Restraints.release(target)
        }
        var beat: TaskHandle? = null
        beat = scheduling.every(WAKE_CHECK_TICKS) {
            if (!Psyche.has(target, Psyche.Mark.CUE)) {
                beat?.cancel()
                return@every
            }
            // Woken by a blow: vanilla stops anyone's sleep on a hurt.
            if (!target.isAlive || !target.isSleeping) {
                beat?.cancel()
                Psyche.remove(target, Psyche.Mark.CUE)
            }
        }
    }

    /** Forget: a mob lets its anger go; a Beyonder no longer keeps the caster in any memory a power reads. */
    private fun forget(target: LivingEntity, caster: ServerPlayer, beyonders: Beyonders) {
        if (target is Mob) {
            if (target.target === caster) target.target = null
            (target as? NeutralMob)?.stopBeingAngry()
            target.brain.eraseMemory(MemoryModuleType.ANGRY_AT)
            target.brain.eraseMemory(MemoryModuleType.ATTACK_TARGET)
            Creatures.mindOf(target)?.threat?.forget(caster.uuid)
            return
        }
        if (target !is ServerPlayer) return
        if (beyonders.of(target.uuid) != null) GoodMemory.of(beyonders, target)?.forget(target, caster)
        Dossiers.forget(target, caster.uuid)
        Faces.forget(target, caster.uuid)
    }

    /** In a fight these five seconds, or set on someone: a mind like that does not listen. */
    private fun agitated(target: LivingEntity): Boolean {
        fun recent(stamp: Int) = stamp > 0 && target.tickCount - stamp < CALM_TICKS
        return (target as? Mob)?.target != null || recent(target.lastHurtByMobTimestamp) || recent(target.lastHurtMobTimestamp)
    }

    private fun hypnosis(sequence: Sequence): Boolean = sequence.level <= HYPNOTIST

    private companion object {
        const val NO_PAIN = "no_pain"
        const val STEADY = "steady"
        const val KIN = "kin"
        const val SLEEP = "sleep"
        const val FORGET = "forget"
        const val HYPNOTIST = 6
        const val HEARING = 6.0
        const val WATCH_REACH = 5.0
        const val AUDIENCE = 32.0
        const val COST = 40
        const val BASE_COOLDOWN_SECONDS = 20
        const val CALM_TICKS = 5 * TICKS_PER_SECOND
        const val SLEEP_TICKS = 30 * TICKS_PER_SECOND
        const val FOCUS_TICKS = 3 * TICKS_PER_SECOND

        /** How long the watch swings waiting for the gaze before it gives up. */
        const val FOCUS_LIMIT_TICKS = 6 * TICKS_PER_SECOND
        const val BEAT_TICKS = 5
        const val BLANCH_TICKS = 8
        const val WAKE_CHECK_TICKS = 5
        const val ABOVE_BY = 2
    }
}
