package me.vangoo.mysteries.pathways.visionary.abilities

import me.vangoo.domain.PathwayBranding
import me.vangoo.domain.services.SequenceScaler
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.context.Fizzle
import me.vangoo.mysteries.ability.context.on
import me.vangoo.mysteries.ability.session
import me.vangoo.mysteries.effect.ModParticles
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.mindAura
import me.vangoo.mysteries.effect.mindLens
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.event.IncomingDamage
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Mind
import me.vangoo.mysteries.pathways.visionary.Alterations
import me.vangoo.mysteries.pathways.visionary.Psyche
import me.vangoo.mysteries.pathways.visionary.Visionary
import me.vangoo.mysteries.pathways.visionary.gap
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.LivingEntity
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Visionary, Seq. 7 (Psychiatrist): **Appeasement** (Visionary plan, §6.7).
 *
 * A session of two seconds with a patient under the gaze, or with oneself (crouching, nobody under the gaze, or bound):
 * the two stay close and nothing may strike either of them, or the calm breaks. On oneself it works whatever has the
 * mind: a frenzy that will not let one crouch, the dragon's stupor that holds the body, any loss of control. It works on the mind and only the mind — whatever the rest of the
 * pathway sets there goes (frenzy, the dragon's awe, a planted cue), and so do the harms that are the mind's (Nausea,
 * Blindness, Darkness); sanity comes back, the more the stronger the caster stands above the patient. Poison, withering
 * and levitation stay: the body is not this power's to heal.
 *
 * Soft rings breathe round both, thoughts circle the patient's head and settle; on the patient's screen red and
 * iridescence ebb and the colours come back, the heart slowing. From Seq. 5 up to three patients at once.
 */
class Appeasement : ActiveAbility(AbilityIdentity.of("visionary_appeasement")) {

    override val displayName: Component = Component.literal("Умиротворення")

    override val spiritualityCost: Int = 50

    override fun cooldownSeconds(sequence: Sequence): Int = COOLDOWN_SECONDS

    /** Bonds hold the body; one's own calm needs none of it. Bound, the caster appeases only themselves. */
    override val castsWhileRestrained: Boolean get() = true

    override fun description(sequence: Sequence): Component = Component.literal(
        "Дві секунди спокою повертають розум цілі під поглядом. Якщо нікого не видно або ви присіли, заспокоюєте себе, " +
            "навіть у шалі чи заціпенінні.\n" +
            "▪ Знімає шал, страх перед драконом, навіяне, Нудоту, Сліпоту й Темряву; повертає глузд\n" +
            "▪ Тіла не лікує; удар по будь-кому з вас перериває\n" +
            (if (sequence.level <= GROUP_SEQUENCE) "▪ Діє одразу на трьох поруч\n" else "") +
            "▪ Дальність ${RANGE.toInt()} бл., відкат $COOLDOWN_SECONDS с",
    )

    override fun cast(context: CastContext): AbilityOutcome {
        val caster = context.caster
        val patients = patients(context)
        val ticket = context.cast
        val beyonders = context.beyonders
        val messaging = context.messaging
        val level = context.level
        val calm = PathwayBranding.liquidOf(Visionary.NAME)
        val involved = (patients + caster).map { it.uuid }.toSet()
        var broken = false
        val watch = context.events.on<IncomingDamage>(SESSION_TICKS) { damage ->
            if (damage.victim.uuid in involved) broken = true
        }

        for (patient in patients) {
            for (viewer in listOfNotNull(caster, patient as? ServerPlayer).distinct()) {
                mindAura(viewer, patient, calm, RINGS, SESSION_TICKS + AFTER_TICKS)
                if (patient !== caster) mindAura(viewer, caster, calm, RINGS, SESSION_TICKS + AFTER_TICKS)
            }
            if (patient is ServerPlayer) mindLens(patient, Mind.Lens.CALM, SESSION_TICKS + AFTER_TICKS)
        }

        context.session {
            try {
                var age = 0
                while (age < SESSION_TICKS) {
                    waitTicks(STEP_TICKS)
                    age += STEP_TICKS
                    val me = owner ?: return@session
                    val away = patients.any { !it.isAlive || (it !== me && it.distanceTo(me) > RANGE + SLACK) }
                    if (broken || away) {
                        patients.filterIsInstance<ServerPlayer>().forEach { mindLens(it, Mind.Lens.CALM, 1) }
                        messaging.hint(ownerId, Component.literal("Спокій зірвався"), Fizzle.SPARK)
                        return@session
                    }
                    patients.forEach { circle(level, it, age) }
                }
                val me = owner ?: return@session
                val sequence = beyonder?.sequence ?: return@session
                ticket.complete()
                for (patient in patients) {
                    Psyche.cure(patient)
                    Alterations.clear(patient)
                    MIND_HARMS.forEach { patient.removeEffect(it) }
                    beyonders.of(patient.uuid)?.decreaseSanityLoss(restored(sequence, gap(beyonders, sequence, patient)))
                    if (patient is ServerPlayer) privateSound(patient, patient.eyePosition, ModSounds.MIND_PULSE, 0.6f, 0.7f)
                }
                level.playSound(null, me.x, me.y, me.z, SoundEvents.AMETHYST_BLOCK_RESONATE, SoundSource.PLAYERS, 0.8f, 0.6f)
            } finally {
                watch.cancel()
            }
        }
        return AbilityOutcome.Awaiting()
    }

    /**
     * Whoever is under the gaze; the caster themselves when crouching, when nobody is, or when bound. From Seq. 5 two more
     * of the nearest besides, unless the caster is bound: then their own mind is all they reach.
     */
    private fun patients(context: CastContext): List<LivingEntity> {
        val caster = context.caster
        if (Restraints.isRestrained(caster)) return listOf(caster)
        val first = if (caster.isShiftKeyDown) caster else context.targeting.lookingAt(RANGE) ?: caster
        if (context.sequence.level > GROUP_SEQUENCE) return listOf(first)
        val more = context.targeting.livingNear(RANGE).filter { it !== first }.sortedBy { it.distanceToSqr(context.caster) }
        return (listOf(first) + more).take(GROUP)
    }

    /**
     * Two thoughts circling the head, lower and slower each beat, until they settle. Not for the patient's own eyes: at
     * the head they would fill the screen.
     */
    private fun circle(level: ServerLevel, patient: LivingEntity, age: Int) {
        val settle = 1.0 - age.toDouble() / SESSION_TICKS
        val head = patient.eyePosition
        val mote = ModParticles.thought(PathwayBranding.liquidOf(Visionary.NAME))
        val onlookers = level.players().filter { it !== patient && it.distanceToSqr(patient) < AUDIENCE * AUDIENCE }
        for (i in 0 until 2) {
            val angle = age * 0.35 + i * PI
            val r = 0.5 + 0.2 * settle
            for (viewer in onlookers) {
                level.sendParticles(
                    viewer, mote, false, false,
                    head.x + cos(angle) * r, head.y + 0.25 * settle, head.z + sin(angle) * r,
                    0, -sin(angle) * 0.02, 0.0, cos(angle) * 0.02, 1.0,
                )
            }
        }
    }

    /** Sanity given back: more the further above the patient the caster stands. */
    private fun restored(sequence: Sequence, below: Int): Int =
        scale(BASE_SANITY, sequence, SequenceScaler.ScalingStrategy.MODERATE) + SANITY_PER_GAP * below.coerceIn(0, MAX_GAP)

    private companion object {
        const val RANGE = 4.0
        const val AUDIENCE = 32.0
        const val SLACK = 1.0
        const val COOLDOWN_SECONDS = 30
        const val SESSION_TICKS = 2 * TICKS_PER_SECOND
        const val AFTER_TICKS = 20
        const val STEP_TICKS = 4
        const val RINGS = 2
        const val BASE_SANITY = 10
        const val SANITY_PER_GAP = 3
        const val MAX_GAP = 5
        const val GROUP_SEQUENCE = 5
        const val GROUP = 3

        /** The harms that are the mind's, not the body's. */
        val MIND_HARMS = listOf(MobEffects.NAUSEA, MobEffects.BLINDNESS, MobEffects.DARKNESS)
    }
}
