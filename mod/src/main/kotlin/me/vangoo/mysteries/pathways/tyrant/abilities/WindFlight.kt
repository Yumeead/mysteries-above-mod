package me.vangoo.mysteries.pathways.tyrant.abilities

import me.vangoo.domain.services.SequenceScaler
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.session
import me.vangoo.mysteries.ability.sessionRunning
import me.vangoo.mysteries.ability.stopSession
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.sound
import me.vangoo.mysteries.pathways.tyrant.WindWalk
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.minecraft.network.chat.Component
import kotlin.math.roundToInt

/**
 * Tyrant, from Seq. 6 (Wind-Blessed) up: **Wind underfoot**. Called once, it stays until it is let go, and what it does is up to
 * how one moves ([WindWalk]): a run is twice as fast and goes over water, a second jump lifts, a fall ends on a cushion of air.
 * There are no modes: feet already say what they want.
 *
 * Out of spirituality, or out of breath, it does not end: it only cannot lift, and one glides.
 */
class WindFlight : ActiveAbility(AbilityIdentity.of("tyrant_wind_flight")) {

    override val displayName: Component = Component.literal("Вітер під ногами")

    /** To call it is free: one pays for running and for flying. */
    override val spiritualityCost: Int = 0

    /** The dearest of it, flight. The stronger one is, the lighter one lies upon the wind. */
    override fun periodicCost(sequence: Sequence): Int = cost(FLIES, sequence)

    override fun cooldownSeconds(sequence: Sequence): Int = COOLDOWN_SECONDS

    override fun description(sequence: Sequence): Component = Component.literal(
        "Вітер стелиться вам під ноги, доки ви його не відпустите. Що він робить, вирішує ваш рух.\n" +
            "▪ Біг: удвічі швидше, через уступи не спиняючись і по воді, мов по землі. Витрата ${cost(RUNS, sequence)} духовності/с\n" +
            "▪ Подвійний стрибок: політ. Витрата ${cost(FLIES, sequence)} духовності/с\n" +
            (if (sequence.level >= LEARNT) "▪ Вітру вистачає на ${(WindWalk.FULL * share(sequence, LEARNT) / TICKS_PER_SECOND).roundToInt()} с польоту, секунда на землі повертає три\n" else "") +
            "▪ Коли вітер чи духовність вичерпано або політ заборонено, ви не падаєте, а ковзаєте\n" +
            "▪ Падіння не ранить",
    )

    override fun cast(context: CastContext): AbilityOutcome {
        if (context.sessionRunning) {
            context.stopSession()
            return AbilityOutcome.Awaiting()
        }
        val sequence = context.sequence
        val (flight, run) = cost(FLIES, sequence) to cost(RUNS, sequence)
        val wind = WindWalk.Wind(context.caster.uuid, identity, sequence.level >= LEARNT, share(sequence, LEARNT))
        sound(context.level, context.origin.add(0.0, -1.0, 0.0), ModSounds.WIND_RISES, 0.9f, 1f)
        context.session {
            // What has been run and flown, in twentieths of a point: paid as soon as it makes a whole one.
            var owed = 0
            try {
                while (true) {
                    val player = owner ?: break
                    val mind = beyonder?.spirituality?.current ?: break
                    val state = wind.tick(player, mind * TICKS_PER_SECOND / flight, mind >= run)
                    owed += when {
                        state == WindWalk.State.FLIES -> flight
                        state == WindWalk.State.UNDERFOOT && player.isSprinting && mind >= run -> run
                        else -> 0
                    }
                    if (owed >= TICKS_PER_SECOND) {
                        payUpkeep((owed / TICKS_PER_SECOND).coerceAtMost(mind))
                        owed %= TICKS_PER_SECOND
                    }
                    waitTicks(1)
                }
            } finally {
                owner?.let {
                    wind.leave(it)
                    sound(it.level(), it.position().add(0.0, -1.0, 0.0), ModSounds.WIND_DROPS, 0.7f, 1f)
                }
            }
        }
        return AbilityOutcome.Done()
    }

    /** Off a page the wind holds worse, so the same flight costs more. */
    private fun cost(base: Int, sequence: Sequence): Int =
        (base / SequenceScaler.calculateMultiplier(sequence.level, SequenceScaler.ScalingStrategy.STRONG) / share(sequence, LEARNT)).roundToInt()

    private companion object {
        const val LEARNT = 6
        const val COOLDOWN_SECONDS = 1

        /** Seq. 6: 19 and 5 a second, Seq. 5: 16 and 4. */
        const val FLIES = 36
        const val RUNS = 9
    }
}
