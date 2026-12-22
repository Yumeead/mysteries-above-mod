package me.vangoo.mysteries.pathways.visionary.abilities

import me.vangoo.domain.PathwayBranding
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.SessionEnd
import me.vangoo.mysteries.ability.context.Beyonders
import me.vangoo.mysteries.ability.context.Fizzle
import me.vangoo.mysteries.ability.runtime.LiveTargeting
import me.vangoo.mysteries.ability.session
import me.vangoo.mysteries.ability.sessionRunning
import me.vangoo.mysteries.ability.stopSession
import me.vangoo.mysteries.ability.sustain
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.mindHalo
import me.vangoo.mysteries.effect.mindLens
import me.vangoo.mysteries.effect.mindTells
import me.vangoo.mysteries.effect.privateGlow
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Mind
import me.vangoo.mysteries.pathways.visionary.tellsOf
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.LivingEntity
import java.util.UUID

/**
 * Visionary, Seq. 9 (Spectator): **Body Language** (Visionary plan, §6.1). The identity is the old Scan Gaze's.
 *
 * Hold the gaze on someone for a second: the world past them greys, they stay in colour, and then their own body shows how
 * it is — it pales and trembles, limps, hunches over an empty belly, shrinks in fear, and a face that hides something
 * slips like a mask (`client/render/MindBody`). No signs, no numbers. The reader alone sees any of it; the target sees nothing.
 *
 * - **Seq. 8**, deeper, to the aura: the air close round a Beyonder glows with the colour of their pathway, the wider the
 *   stronger they are ([mindHalo]). A Telepathist's own tells read as calm ([me.vangoo.mysteries.pathways.visionary.ACTING_SEQUENCE]).
 * - **Seq. 7**, constant and indirect: one cast keeps it open for a small upkeep, and whoever the gaze rests on for a
 *   second is read with no cast at all. Someone the reader remembers ([GoodMemory]) is read through a wall too, and
 *   then outlined, since the wall would hide the tells.
 *
 * Whoever is read is kept by Good Memory: reading a face is how it is remembered.
 */
class ScanGaze : ActiveAbility(AbilityIdentity.of("visionary_scan_gaze")) {

    override val displayName: Component = Component.literal("Аналіз мови тіла")

    override val spiritualityCost: Int = 5

    override fun periodicCost(sequence: Sequence): Int = if (constant(sequence)) UPKEEP else 0

    override fun cooldownSeconds(sequence: Sequence): Int = if (constant(sequence)) TOGGLE_COOLDOWN_SECONDS else COOLDOWN_SECONDS

    override fun description(sequence: Sequence): Component = Component.literal(
        if (constant(sequence)) {
            "Ви читаєте тіло кожного, на кому затримали погляд на секунду. Тих, кого пам'ятаєте, читаєте й крізь стіну.\n" +
                "▪ Навколо Потойбічного світиться аура: колір каже шлях, а чим вона ширша, тим він сильніший\n" +
                "▪ Дальність ${RANGE.toInt()} бл., витрата $UPKEEP духовності/с, повторне застосування вимикає"
        } else {
            "Затримайте погляд на цілі на секунду, і її тіло видасть, що з нею: поранений блідне й тремтить, ледь живий кульгає, " +
                "голодний горбиться, наляканий втягує голову, а в того, хто щось приховує, обличчя пливе, мов маска.\n" +
                (if (sequence.level <= AURA_SEQUENCE) "▪ Навколо Потойбічного світиться аура: колір каже шлях, а чим вона ширша, тим він сильніший\n" else "") +
                "▪ Бачите лише ви, ціль нічого не помічає\n" +
                "▪ Дальність ${RANGE.toInt()} бл., відкат $COOLDOWN_SECONDS с"
        },
    )

    override fun cast(context: CastContext): AbilityOutcome {
        if (constant(context.sequence)) return toggle(context)

        val target = context.targeting.lookingAt(RANGE) ?: return AbilityOutcome.failed("Нікого немає під поглядом")
        val beyonders = context.beyonders
        val messaging = context.messaging
        val ticket = context.cast
        val targetId = target.uuid
        mindLens(context.caster, Mind.Lens.FOCUS, HOLD_TICKS + LENS_AFTER_TICKS, target)

        context.session {
            // The gaze is held a second; looking away breaks it, and the reading was never paid for.
            repeat(HOLD_TICKS / HOLD_CHECK) {
                waitTicks(HOLD_CHECK)
                val reader = owner ?: return@session
                if (LiveTargeting(reader).lookingAt(RANGE)?.uuid != targetId) {
                    mindLens(reader, Mind.Lens.FOCUS, 1)
                    messaging.hint(reader, Component.literal("Погляд зірвався"), Fizzle.SPARK)
                    return@session
                }
            }
            val reader = owner ?: return@session
            val sequence = beyonder?.sequence ?: return@session
            ticket.complete()
            read(reader, target, beyonders, sequence, indirect = false)
        }
        return AbilityOutcome.Awaiting()
    }

    /** Seq. 7: the reading stays open, and the gaze resting on someone for a second is the cast. */
    private fun toggle(context: CastContext): AbilityOutcome {
        if (context.sessionRunning) {
            context.stopSession()
            return AbilityOutcome.Done()
        }
        val beyonders = context.beyonders
        val messaging = context.messaging
        context.session {
            var watching: UUID? = null
            var watched = 0
            val readAt = HashMap<UUID, Long>()
            val end = sustain(periodTicks = HOLD_CHECK, upkeep = periodicCost) { reader ->
                val sequence = beyonder?.sequence ?: return@sustain
                val seen = LiveTargeting(reader).lookingAt(RANGE)
                val target = seen ?: remembered(reader, beyonders)
                if (target?.uuid != watching) {
                    watching = target?.uuid
                    watched = 0
                    return@sustain
                }
                if (target == null) return@sustain
                watched += HOLD_CHECK
                val last = readAt[target.uuid]
                if (watched < HOLD_TICKS || (last != null && ticksAlive - last < TELLS_TICKS)) return@sustain
                readAt[target.uuid] = ticksAlive
                read(reader, target, beyonders, sequence, indirect = seen == null)
            }
            if (end == SessionEnd.EXHAUSTED) messaging.hint(ownerId, Component.literal("Духовність скінчилась"), Fizzle.EMPTY)
        }
        return AbilityOutcome.Done()
    }

    /** A remembered body the reader looks straight towards, wall or no wall. */
    private fun remembered(reader: ServerPlayer, beyonders: Beyonders): LivingEntity? {
        val memory = GoodMemory.of(beyonders, reader) ?: return null
        val look = reader.getViewVector(1f)
        return memory.kept(reader.uuid).asSequence()
            .mapNotNull { reader.level().getEntity(it) as? LivingEntity }
            .filter { it.isAlive && it.distanceTo(reader) <= INDIRECT_RANGE }
            .firstOrNull { it.boundingBox.center.subtract(reader.eyePosition).normalize().dot(look) > INDIRECT_AIM }
    }

    private fun read(reader: ServerPlayer, target: LivingEntity, beyonders: Beyonders, sequence: Sequence, indirect: Boolean) {
        mindTells(reader, target, tellsOf(reader, target, beyonders, sequence), TELLS_TICKS)
        val beyonder = beyonders.of(target.uuid)
        if (beyonder != null && sequence.level <= AURA_SEQUENCE) {
            mindHalo(reader, target, PathwayBranding.liquidOf(beyonder.pathway.name), STRENGTH_AT_ZERO - beyonder.sequence.level, TELLS_TICKS)
        }
        if (indirect) privateGlow(reader, listOf(target), TELLS_TICKS)
        privateSound(reader, target.eyePosition, ModSounds.MIND_WHISPER, 0.35f, 1.2f)
        GoodMemory.of(beyonders, reader)?.remember(reader, target, GoodMemory.capacity(sequence))
    }

    private fun constant(sequence: Sequence): Boolean = sequence.level <= CONSTANT_SEQUENCE

    private companion object {
        const val RANGE = 12.0
        const val INDIRECT_RANGE = 32.0

        /** About six degrees: looking at where they are, not just their way. */
        const val INDIRECT_AIM = 0.995
        const val HOLD_TICKS = TICKS_PER_SECOND
        const val HOLD_CHECK = 5
        const val LENS_AFTER_TICKS = 10
        const val TELLS_TICKS = 4 * TICKS_PER_SECOND
        const val COOLDOWN_SECONDS = 4
        const val TOGGLE_COOLDOWN_SECONDS = 2
        const val UPKEEP = 1
        const val AURA_SEQUENCE = 8
        const val CONSTANT_SEQUENCE = 7

        /** At Seq. 9 a hair of light round the body, at Seq. 0 a tall flame. */
        const val STRENGTH_AT_ZERO = 10
    }
}
