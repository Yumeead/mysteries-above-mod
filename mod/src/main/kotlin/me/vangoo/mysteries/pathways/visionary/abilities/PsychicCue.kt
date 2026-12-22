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
import me.vangoo.mysteries.ability.context.Events
import me.vangoo.mysteries.ability.context.Fizzle
import me.vangoo.mysteries.ability.context.Scheduling
import me.vangoo.mysteries.ability.context.on
import me.vangoo.mysteries.ability.session
import me.vangoo.mysteries.creature.Creatures
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.mindEcho
import me.vangoo.mysteries.effect.mindLens
import me.vangoo.mysteries.effect.mindWatch
import me.vangoo.mysteries.effect.mindWhisper
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.event.IncomingDamage
import me.vangoo.mysteries.event.MobTargeting
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Mind
import me.vangoo.mysteries.pathways.fool.Faces
import me.vangoo.mysteries.pathways.justiciar.Dossiers
import me.vangoo.mysteries.pathways.visionary.Psyche
import me.vangoo.mysteries.pathways.visionary.Slumber
import me.vangoo.mysteries.pathways.visionary.gap
import me.vangoo.mysteries.pathways.visionary.looksAt
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import me.vangoo.mysteries.schedule.TaskHandle
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.NeutralMob
import net.minecraft.world.entity.ai.memory.MemoryModuleType
import net.minecraft.world.phys.Vec3
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Visionary, Seq. 7 (Psychiatrist): **Psychological Cue** (Visionary plan, §6.9); from Seq. 6 (Hypnotist) it changes in
 * kind and becomes **Hypnosis** (§6.10). The identity is the old Psychic Cue's throughout.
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
 *
 * ## Hypnosis
 *
 * The Hypnotist makes the mind fix on something — a pocket watch swinging on its chain — and opens the door into it.
 * The target must watch it three seconds from no further than five blocks (a mob out of a fight fixes on it by itself);
 * its view curls slowly towards the watch, and on success the watch clicks and the world blanches. What is planted now
 * holds five minutes, and three more modes come:
 *
 * | mode | what | for |
 * |---|---|---|
 * | Sleep | lies down asleep where it stands, eyes shut; a blow wakes it. A sleeper with no bed: the Dreamwalker's powers reach it | 30 s |
 * | Follow me | follows three blocks behind the caster; a player is walked so, until they resist | 2 min |
 * | Forget | a mob drops its anger; a Beyonder forgets the caster: Good Memory, a Sheriff's files, the Faceless's faces | — |
 *
 * A mind two Sequences above the caster's does not open. Suicide, a leap into lava or throwing a weapon away cannot be
 * suggested: there is no such mode.
 */
class PsychicCue : ActiveAbility(AbilityIdentity.of("visionary_psychic_cue")) {

    override val displayName: Component = Component.literal("Психологічна підказка")

    override val spiritualityCost: Int = COST

    override fun cooldownSeconds(sequence: Sequence): Int =
        (BASE_COOLDOWN_SECONDS / SequenceScaler.calculateMultiplier(sequence.level, SequenceScaler.ScalingStrategy.MODERATE)).roundToInt()

    override fun description(sequence: Sequence): Component =
        if (hypnosis(sequence)) {
            Component.literal(
                "Гіпноз: ціль ${FOCUS_TICKS / TICKS_PER_SECOND} с дивиться на годинник у вашій руці й виконує навіяне, сама того не помічаючи.\n" +
                    "▪ Я не ворог, Іди: тепер ${HYPNOSIS_TICKS / TICKS_PER_SECOND / 60} хв\n" +
                    "▪ Засни: ${SLEEP_TICKS / TICKS_PER_SECOND} с спить, де стоїть; удар будить\n" +
                    "▪ Іди за мною: ${FOLLOW_TICKS / TICKS_PER_SECOND / 60} хв іде слідом\n" +
                    "▪ Забудь: моб забуває гнів, Потойбічний забуває вас\n" +
                    "▪ Ясність: на собі, ${CLARITY_TICKS / TICKS_PER_SECOND} с захищає розум від шалу й страху\n" +
                    "▪ Дальність ${WATCH_REACH.toInt()} бл.",
            )
        } else {
            Component.literal(
                "Навіює цілі домовленість, і та виконує її, сама того не помічаючи. Ціль має бути поруч і спокійною.\n" +
                    "▪ Я не ворог: ${FRIEND_TICKS / TICKS_PER_SECOND} с не нападає на вас, поки ви не вдарите першим\n" +
                    "▪ Іди: найближчий до вас ${GO_TICKS / TICKS_PER_SECOND} с сам іде туди, куди ви дивитесь; гравець зупиняється, лише коли опирається\n" +
                    "▪ Ясність: на собі, ${CLARITY_TICKS / TICKS_PER_SECOND} с захищає розум від шалу й страху\n" +
                    "▪ Дальність ${HEARING.toInt()} бл.",
            )
        }

    override fun modes(sequence: Sequence): List<AbilityMode> = listOf(
        AbilityMode(FRIEND, Component.literal("Я не ворог")),
        AbilityMode(GO, Component.literal("Іди")),
        AbilityMode(CLARITY, Component.literal("Ясність")),
    ) + if (hypnosis(sequence)) listOf(
        AbilityMode(SLEEP, Component.literal("Засни")),
        AbilityMode(FOLLOW, Component.literal("Іди за мною")),
        AbilityMode(FORGET, Component.literal("Забудь")),
    ) else emptyList()

    override fun cast(context: CastContext): AbilityOutcome {
        val caster = context.caster
        if (caster.isShiftKeyDown) {
            val next = context.modes.cycle(caster.uuid, this, context.sequence)
            return AbilityOutcome.Awaiting(Component.literal("Підказка: ${next?.name?.string}"))
        }
        val mode = mode(context) ?: FRIEND
        if (mode == CLARITY) {
            Psyche.mark(caster, Psyche.Mark.CLARITY, CLARITY_TICKS)
            privateSound(caster, caster.eyePosition, ModSounds.MIND_WHISPER, 0.5f, 1.4f)
            return AbilityOutcome.Done()
        }
        val hypnosis = hypnosis(context.sequence)
        val reach = if (hypnosis) WATCH_REACH else HEARING

        // Go: the eyes are on the place, so the cue goes to whoever stands nearest; otherwise to whoever is looked at.
        val place = if (mode == GO) {
            context.targeting.blockLookingAt(GO_REACH)?.above() ?: return AbilityOutcome.failed("Подивіться туди, куди її послати")
        } else null
        val target = (if (place != null) context.targeting.livingNear(reach).minByOrNull { it.distanceToSqr(caster) } else context.targeting.lookingAt(reach))
            ?: return AbilityOutcome.failed(if (hypnosis) "Ціль має бути поруч, щоб побачити годинник" else "Ціль має бути поруч, щоб почути")
        if (agitated(target)) return AbilityOutcome.failed("Ціль надто збуджена, щоб слухати")
        if (hypnosis && gap(context.beyonders, context.sequence, target) <= -ABOVE_BY) return AbilityOutcome.failed("Цей розум сильніший за ваш")

        val casterId = caster.uuid
        val scheduling = context.scheduling
        val events = context.events
        val beyonders = context.beyonders
        if (!hypnosis) {
            mindWhisper(context.level, caster, target)
            scheduling.after(Mind.RIPPLE_TICKS) {
                if (target.isAlive) plant(mode, caster, casterId, target, place, FRIEND_TICKS, GO_TICKS, scheduling, events, beyonders)
            }
            return AbilityOutcome.Done()
        }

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
            plant(mode, owner, casterId, target, place, HYPNOSIS_TICKS, HYPNOSIS_TICKS, scheduling, events, beyonders)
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

    /** Plants [mode] in [target]'s mind; [friendTicks] and [goTicks] are a cue's or a hypnosis's. */
    private fun plant(
        mode: String,
        caster: ServerPlayer,
        casterId: UUID,
        target: LivingEntity,
        place: BlockPos?,
        friendTicks: Int,
        goTicks: Int,
        scheduling: Scheduling,
        events: Events,
        beyonders: Beyonders,
    ) {
        when (mode) {
            GO -> {
                val at = place ?: return
                val sway = if (target is ServerPlayer) Psyche.Sway(Psyche.Sway.Kind.WALK, at = at) else null
                Psyche.mark(target, Psyche.Mark.CUE, goTicks, casterId, sway)
                if (target is Mob) walk(target, Vec3.atBottomCenterOf(at), scheduling)
            }
            SLEEP -> sleep(target, casterId, scheduling)
            FOLLOW -> {
                val sway = if (target is ServerPlayer) Psyche.Sway(Psyche.Sway.Kind.FOLLOW, entity = caster.id) else null
                Psyche.mark(target, Psyche.Mark.CUE, FOLLOW_TICKS, casterId, sway)
                if (target is Mob) follow(target, caster, scheduling)
            }
            FORGET -> forget(target, caster, beyonders)
            else -> {
                Psyche.mark(target, Psyche.Mark.CUE, friendTicks, casterId)
                if ((target as? Mob)?.target?.uuid == casterId) target.target = null
                events.on<MobTargeting>(friendTicks) { event ->
                    if (event.mob === target && event.target.uuid == casterId && Psyche.by(target, Psyche.Mark.CUE) == casterId) event.deny()
                }
                events.on<IncomingDamage>(friendTicks) { damage ->
                    if (Psyche.by(target, Psyche.Mark.CUE) != casterId) return@on
                    when {
                        damage.attacker === target && damage.victim.uuid == casterId -> damage.cancel()
                        // Struck first: the arrangement no longer holds.
                        damage.attacker?.uuid == casterId && damage.victim === target -> Psyche.remove(target, Psyche.Mark.CUE)
                    }
                }
            }
        }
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

    /** A mob sent somewhere walks there of its own accord while the cue holds, and stays once it is there. */
    private fun walk(mob: Mob, goal: Vec3, scheduling: Scheduling) {
        var beat: TaskHandle? = null
        beat = scheduling.every(WALK_STEP_TICKS, delayTicks = 0) {
            if (!mob.isAlive || !Psyche.has(mob, Psyche.Mark.CUE) || mob.position().distanceTo(goal) < ARRIVED) {
                beat?.cancel()
                return@every
            }
            mob.navigation.moveTo(goal.x, goal.y, goal.z, WALK_SPEED)
        }
    }

    /** A mob told to follow keeps a few blocks behind the caster while the hypnosis holds. */
    private fun follow(mob: Mob, caster: ServerPlayer, scheduling: Scheduling) {
        var beat: TaskHandle? = null
        beat = scheduling.every(WALK_STEP_TICKS / 2, delayTicks = 0) {
            if (!mob.isAlive || !Psyche.has(mob, Psyche.Mark.CUE) || !caster.isAlive || caster.level() !== mob.level()) {
                beat?.cancel()
                return@every
            }
            if (mob.distanceTo(caster) > BEHIND) mob.navigation.moveTo(caster, WALK_SPEED) else mob.navigation.stop()
        }
    }

    /** In a fight these five seconds, or set on someone: a mind like that does not listen. */
    private fun agitated(target: LivingEntity): Boolean {
        fun recent(stamp: Int) = stamp > 0 && target.tickCount - stamp < CALM_TICKS
        return (target as? Mob)?.target != null || recent(target.lastHurtByMobTimestamp) || recent(target.lastHurtMobTimestamp)
    }

    private fun hypnosis(sequence: Sequence): Boolean = sequence.level <= HYPNOTIST

    private companion object {
        const val FRIEND = "friend"
        const val GO = "go"
        const val CLARITY = "clarity"
        const val SLEEP = "sleep"
        const val FOLLOW = "follow"
        const val FORGET = "forget"
        const val HYPNOTIST = 6
        const val HEARING = 6.0
        const val WATCH_REACH = 5.0
        const val GO_REACH = 32.0
        const val AUDIENCE = 32.0
        const val COST = 40
        const val BASE_COOLDOWN_SECONDS = 20
        const val CALM_TICKS = 5 * TICKS_PER_SECOND
        const val FRIEND_TICKS = 60 * TICKS_PER_SECOND
        const val GO_TICKS = 30 * TICKS_PER_SECOND
        const val CLARITY_TICKS = 60 * TICKS_PER_SECOND
        const val HYPNOSIS_TICKS = 5 * 60 * TICKS_PER_SECOND
        const val SLEEP_TICKS = 30 * TICKS_PER_SECOND
        const val FOLLOW_TICKS = 2 * 60 * TICKS_PER_SECOND
        const val FOCUS_TICKS = 3 * TICKS_PER_SECOND

        /** How long the watch swings waiting for the gaze before it gives up. */
        const val FOCUS_LIMIT_TICKS = 6 * TICKS_PER_SECOND
        const val BEAT_TICKS = 5
        const val BLANCH_TICKS = 8
        const val WAKE_CHECK_TICKS = 5
        const val ABOVE_BY = 2
        const val WALK_STEP_TICKS = 20
        const val WALK_SPEED = 1.0
        const val ARRIVED = 1.5
        const val BEHIND = 3.0
    }
}
