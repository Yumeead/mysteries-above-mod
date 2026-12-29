package me.vangoo.mysteries.pathways.tyrant.abilities

import me.vangoo.domain.services.SequenceScaler
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityMode
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.session
import me.vangoo.mysteries.ability.sessionRunning
import me.vangoo.mysteries.ability.stopSession
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.sound
import me.vangoo.mysteries.net.payload.TyrantShape
import me.vangoo.mysteries.pathways.tyrant.Blades
import me.vangoo.mysteries.pathways.tyrant.Squall
import me.vangoo.mysteries.pathways.tyrant.Whirl
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.LivingEntity

/**
 * Tyrant, from Seq. 6 (Wind-Blessed) up: **Command of wind**. All one does to the air with one's hands is one power.
 *
 * - **Blades** wait round the forearms and leave with a swing, or go into whoever a blow lands on ([Blades]).
 * - **Squall**: a breath in, and out ([Squall.breathe]).
 * - **Call**: a thing comes to the hand ([Squall.call]).
 * - **Bonds** (from Seq. 5): a whirl shuts round a body and holds it ([Whirl]).
 *
 * The blades do not stand in the way of the rest: with them on one's arms one may still breathe out a squall.
 */
class WindControl : ActiveAbility(AbilityIdentity.of("tyrant_wind_control")) {

    override val displayName: Component = Component.literal("Володіння вітром")

    override val spiritualityCost: Int = 40

    /** The blades' own; the lighter two put theirs in its place. */
    override fun cooldownSeconds(sequence: Sequence): Int = BLADES_REST

    override fun modes(sequence: Sequence): List<AbilityMode> = buildList {
        add(AbilityMode(BLADES, Component.literal("Леза")))
        add(AbilityMode(SQUALL, Component.literal("Шквал")))
        add(AbilityMode(CALL, Component.literal("Поклик")))
        if (sequence.level <= 5) add(AbilityMode(BIND, Component.literal("Пута")))
    }

    override fun contestedTarget(context: CastContext): LivingEntity? = if (mode(context) == BIND) context.targeting.lookingAt(BINDS_AT) else null

    override fun description(sequence: Sequence): Component = Component.literal(
        "Вітер слухається ваших рук: ріже, відкидає й приносить.\n" +
            "▪ Леза: ${count(sequence)} на передпліччях, чекають ${WAITS / TICKS_PER_SECOND} с. Змах у повітря пускає лезо до ${TyrantShape.Blade.REACH.toInt()} бл., удар упритул витрачає його на ціль. Шкода ${harm(sequence)} крізь броню\n" +
            "▪ Лезо зрізає траву, листя, павутину, повідець і ліхтар на ланцюгу\n" +
            "▪ Шквал: усе в ${TyrantShape.Squall.REACH.toInt()} бл. відкидає, мокрих далі. Стріли розвертає, туман і хмари зілля здуває, свічки гасить\n" +
            "▪ Поклик: річ під прицілом до 20 бл. летить у долоню, без цілі летить усе в 8 бл.\n" +
            (if (sequence.level <= 5) "▪ Пута: вихор обвиває ціль до ${BINDS_AT.toInt()} бл. і ${BINDS / TICKS_PER_SECOND} с не дає їй ступити й кроку\n" else "") +
            "▪ Відкат: леза $BLADES_REST с, шквал $SQUALL_REST с, поклик $CALL_REST с" + if (sequence.level <= 5) ", пута $BIND_REST с" else "",
    )

    override fun cast(context: CastContext): AbilityOutcome = when (mode(context)) {
        SQUALL -> {
            Squall.breathe(context.caster, scale(3, context.sequence, SequenceScaler.ScalingStrategy.MODERATE).toFloat())
            rest(context, SQUALL_REST)
        }
        CALL -> {
            val things = Squall.things(context.caster)
            if (things.isEmpty()) AbilityOutcome.failed("Поруч немає нічого, що підхопив би вітер")
            else {
                Squall.call(context.caster, things)
                rest(context, CALL_REST)
            }
        }
        BIND -> {
            val target = context.targeting.lookingAt(BINDS_AT)
            if (target == null) AbilityOutcome.failed("Немає цілі на лінії зору")
            else {
                Whirl.bind(context.caster, target, BINDS)
                rest(context, BIND_REST)
            }
        }
        else -> blades(context)
    }

    private fun rest(context: CastContext, seconds: Int): AbilityOutcome {
        val (owner, cooldowns) = context.caster.uuid to context.cooldowns
        // After the ticket is settled, or it would put its own over this one.
        context.scheduling.after(1) { cooldowns.set(owner, identity, seconds) }
        return AbilityOutcome.Done()
    }

    private fun blades(context: CastContext): AbilityOutcome {
        if (context.sessionRunning) {
            context.stopSession()
            return AbilityOutcome.Awaiting()
        }
        val caster = context.caster
        val held = Blades.wind(caster, count(context.sequence), harm(context.sequence).toFloat())
        val cooldowns = context.cooldowns
        sound(context.level, caster.position(), ModSounds.WIND_BLADES, 0.9f, 1f)
        context.session {
            try {
                waitTicks(1)
                // While they wait the other two may be called.
                cooldowns.clear(ownerId, identity)
                while (held.left > 0 && ticksAlive < WAITS && owner != null) waitTicks(1)
            } finally {
                Blades.unwind(ownerId, held, owner)
                cooldowns.set(ownerId, identity, maxOf(BLADES_REST, cooldowns.remainingSeconds(ownerId, identity).toInt()))
            }
        }
        return AbilityOutcome.Done()
    }

    private fun count(sequence: Sequence): Int = if (sequence.level <= 5) 5 else 3
    private fun harm(sequence: Sequence): Int = scale(5, sequence, SequenceScaler.ScalingStrategy.MODERATE)

    companion object {
        const val BLADES = "blades"
        const val SQUALL = "squall"
        const val CALL = "call"
        const val BIND = "bind"
        private const val BINDS_AT = 20.0
        private const val BINDS = 4 * TICKS_PER_SECOND
        private const val BIND_REST = 25
        private const val WAITS = 10 * TICKS_PER_SECOND
        private const val BLADES_REST = 10
        private const val SQUALL_REST = 12
        private const val CALL_REST = 4
    }
}
