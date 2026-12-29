package me.vangoo.mysteries.pathways.tyrant.abilities

import me.vangoo.domain.services.SequenceScaler
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.session
import me.vangoo.mysteries.ability.sessionRunning
import me.vangoo.mysteries.net.payload.TyrantShape.Lunge.Kind
import me.vangoo.mysteries.pathways.tyrant.Surge
import me.vangoo.mysteries.pathways.tyrant.Swell
import kotlinx.coroutines.isActive
import net.minecraft.network.chat.Component

/**
 * Tyrant, Seq. 9 (Sailor): **Sea Lunge**. The sea does not throw the Sailor, it carries them.
 *
 * - On land a swell rises under the feet and is ridden for [Surge.LAND_REACH] blocks. Whoever stands in the way is taken along to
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
            "▪ Дальність ${Surge.LAND_REACH.toInt()} бл., під дощем на третину далі\n" +
            "▪ У воді: ${Surge.WATER_REACH.toInt()} бл. туди, куди дивитесь" +
            if (sequence.level <= AIRY) "\n▪ Поки не приземлились, можна зробити ще один у повітрі" else "",
    )

    override fun cast(context: CastContext): AbilityOutcome {
        val caster = context.caster
        val airy = context.sequence.level <= AIRY
        val ground = Surge.kind(caster)
        val kind = if (ground != Kind.SPIN && airy && (context.sessionRunning || ground == null)) Kind.LEAP
        else ground ?: return AbilityOutcome.failed("Хвилі нізвідки здійнятися: під ногами порожньо")
        val surge = Surge.start(caster, kind, context.look, contact(context.sequence).toFloat(), slam(context.sequence).toFloat())
        val cooldowns = context.cooldowns
        val scheduling = context.scheduling

        context.session {
            // The first of two: its cooldown begins when there is no second to come.
            val waits = airy && kind == Kind.WAVE
            waitTicks(1)
            if (waits) cooldowns.clear(ownerId, identity)
            try {
                while (owner?.let(surge::step) == true) waitTicks(1)
            } finally {
                // A second lunge has taken over from this one: the shape and the body are its own already.
                val replaced = !isActive && scheduling.isRunning(ownerId, identity)
                if (!replaced) owner?.let(surge::close)
            }
            if (!waits) return@session
            var left = HANG
            while (left-- > 0 && owner?.onGround() == false) waitTicks(1)
            cooldowns.set(ownerId, identity, COOLDOWN_SECONDS)
        }
        return AbilityOutcome.Done(Component.empty())
    }

    private fun contact(sequence: Sequence): Int = scale(3, sequence, SequenceScaler.ScalingStrategy.MODERATE)
    private fun slam(sequence: Sequence): Int = scale(5, sequence, SequenceScaler.ScalingStrategy.MODERATE)

    private companion object {
        const val COOLDOWN_SECONDS = 6
        const val AIRY = 6
        /** How long the second lunge may be waited for in the air. */
        const val HANG = 40
    }
}
