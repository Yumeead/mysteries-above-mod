package me.vangoo.mysteries.pathways.whitetower.abilities

import me.vangoo.domain.services.SequenceScaler
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityContext
import me.vangoo.mysteries.ability.PermanentPassiveAbility
import me.vangoo.mysteries.ability.grantAttribute
import me.vangoo.mysteries.ability.modifierId
import me.vangoo.mysteries.ability.revokeAttribute
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.ai.attributes.AttributeModifier
import net.minecraft.world.entity.ai.attributes.Attributes
import kotlin.math.roundToInt

/**
 * White Tower, Seq. 7 (Detective): **Agility** (plan, §7.4).
 *
 * The body keeps up with the mind: a Detective runs faster, does not break stride at a step as high as a block, stops
 * fearing a height that would break an ordinary person's legs, and is a little harder to put down. All of it attributes.
 */
class Agility : PermanentPassiveAbility(AbilityIdentity.of("whitetower_agility")) {

    override val displayName: Component = Component.literal("Спритність")

    private val speedModifier = modifierId(identity.id, "movement_speed")
    private val fallModifier = modifierId(identity.id, "safe_fall_distance")
    private val stepModifier = modifierId(identity.id, "step_height")
    private val healthModifier = modifierId(identity.id, "max_health")

    override fun description(sequence: Sequence): Component = Component.literal(
        "Ваше тіло стає легким і швидким.\n" +
            "▪ Швидкість: +${(speedFactor(sequence) * 100).roundToInt()}%\n" +
            "▪ Падіння: без шкоди до ${SAFE_FALL_BASE + safeFallBonus(sequence)} бл.\n" +
            "▪ Уступ на цілий блок не збиває з бігу\n" +
            "▪ Здоров'я: +1 серце",
    )

    override fun onActivate(context: AbilityContext) {
        val player = context.caster
        player.grantAttribute(
            Attributes.MOVEMENT_SPEED, speedModifier,
            speedFactor(context.sequence), AttributeModifier.Operation.ADD_MULTIPLIED_BASE,
        )
        player.grantAttribute(
            Attributes.SAFE_FALL_DISTANCE, fallModifier,
            safeFallBonus(context.sequence).toDouble(),
        )
        player.grantAttribute(Attributes.STEP_HEIGHT, stepModifier, STEP)
        player.grantAttribute(Attributes.MAX_HEALTH, healthModifier, HEART)
    }

    override fun onDeactivate(context: AbilityContext) {
        context.caster.revokeAttribute(Attributes.MOVEMENT_SPEED, speedModifier)
        context.caster.revokeAttribute(Attributes.SAFE_FALL_DISTANCE, fallModifier)
        context.caster.revokeAttribute(Attributes.STEP_HEIGHT, stepModifier)
        context.caster.revokeAttribute(Attributes.MAX_HEALTH, healthModifier)
    }

    private fun speedFactor(sequence: Sequence): Double =
        scale(BASE_SPEED_PERCENT, sequence, SequenceScaler.ScalingStrategy.MODERATE) / 100.0

    private fun safeFallBonus(sequence: Sequence): Int =
        scale(BASE_SAFE_FALL_BONUS, sequence, SequenceScaler.ScalingStrategy.MODERATE)

    private companion object {
        /** +20 % at Seq. 9 — the same as the vanilla `SPEED I` gave, only without the step. */
        const val BASE_SPEED_PERCENT = 20
        /** The vanilla step is 0.6 of a block. */
        const val STEP = 0.45
        const val HEART = 2.0
        /** The vanilla safe fall distance the bonus is measured from. */
        const val SAFE_FALL_BASE = 3
        /** Seq. 7 reaches the plugin's 20 blocks; beyond that it grows. */
        const val BASE_SAFE_FALL_BONUS = 13
    }
}
