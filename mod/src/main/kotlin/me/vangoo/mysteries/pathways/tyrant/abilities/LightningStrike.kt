package me.vangoo.mysteries.pathways.tyrant.abilities

import me.vangoo.domain.services.SequenceScaler
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityMode
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.session
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.sound
import me.vangoo.mysteries.pathways.tyrant.Charge
import me.vangoo.mysteries.pathways.tyrant.Thunder
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.minecraft.network.chat.Component

/**
 * Tyrant, Seq. 5 (Ocean Songster): **Lightning**. The sky answers here for the first time.
 *
 * - **Strike**: it is called down upon whoever one looks at ([Thunder.call]).
 * - **Infusion**: it goes into what the hand holds ([Charge]); into a bow, it is the Lightning Arrow of the novel.
 */
class LightningStrike : ActiveAbility(AbilityIdentity.of("tyrant_lightning_strike")) {

    override val displayName: Component = Component.literal("Блискавка")

    override val spiritualityCost: Int = 150

    override fun cooldownSeconds(sequence: Sequence): Int = COOLDOWN_SECONDS

    override fun modes(sequence: Sequence): List<AbilityMode> = listOf(
        AbilityMode(STRIKE, Component.literal("Удар")),
        AbilityMode(INFUSE, Component.literal("Насичення")),
    )

    override fun description(sequence: Sequence): Component = Component.literal(
        "Небо відповідає вам сріблясто-білою блискавкою. Броня від неї не рятує, а нежить і нечисть дістають удвічі.\n" +
            "▪ Удар: ціль під прицілом до ${RANGE.toInt()} бл., шкода ${damage(sequence)} і заціпеніння на 1 с\n" +
            "▪ Мокрому в півтора раза більше. Розряд перескакує на кожного мокрого чи вбраного в метал у ${Thunder.REACH.toInt()} бл., по воді у ${Thunder.OVER_WATER.toInt()} бл. Своїх не розрізняє, вас минає\n" +
            "▪ Від удару рятує громовідвід поруч або стрибок в інше місце за мить до нього\n" +
            "▪ Насичення: блискавка йде в те, що в руці, на ${HOLDS / TICKS_PER_SECOND} с\n" +
            "▪ Зброя чи кулак: $BLOWS ударів із розрядом на ${blow(sequence)}\n" +
            "▪ Лук чи арбалет: наступний постріл стає срібною лінією до 60 бл. крізь усіх, шкода ${arrow(sequence)}\n" +
            "▪ Тризуб: блискавка б'є туди, куди він влучить",
    )

    override fun cast(context: CastContext): AbilityOutcome = if (mode(context) == INFUSE) infuse(context) else strike(context)

    private fun strike(context: CastContext): AbilityOutcome {
        val mark = context.targeting.lookingAt(RANGE) ?: return AbilityOutcome.failed("Немає цілі на лінії зору")
        Thunder.call(context.caster, mark, mark.position(), damage(context.sequence).toFloat())
        return AbilityOutcome.Done()
    }

    private fun infuse(context: CastContext): AbilityOutcome {
        val caster = context.caster
        val harm = when (Charge.Into.of(caster.mainHandItem)) {
            Charge.Into.HAND -> blow(context.sequence)
            Charge.Into.BOW -> arrow(context.sequence)
            Charge.Into.TRIDENT -> damage(context.sequence)
        }
        val held = Charge.lay(caster, harm.toFloat(), BLOWS)
        sound(context.level, caster.position(), ModSounds.CHARGE_LAID, 1f, 1f)
        context.session {
            try {
                while (held.left > 0 && ticksAlive < HOLDS && owner != null) waitTicks(1)
            } finally {
                Charge.lift(ownerId, held, owner)
            }
        }
        return AbilityOutcome.Done()
    }

    private fun damage(sequence: Sequence): Int = scale(10, sequence, SequenceScaler.ScalingStrategy.MODERATE)
    private fun blow(sequence: Sequence): Int = scale(3, sequence, SequenceScaler.ScalingStrategy.MODERATE)
    private fun arrow(sequence: Sequence): Int = scale(18, sequence, SequenceScaler.ScalingStrategy.MODERATE)

    companion object {
        const val STRIKE = "strike"
        const val INFUSE = "infuse"
        private const val RANGE = 30.0
        private const val BLOWS = 5
        private const val HOLDS = 30 * TICKS_PER_SECOND
        private const val COOLDOWN_SECONDS = 25
    }
}
