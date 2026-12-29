package me.vangoo.mysteries.pathways.fool.abilities

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityContext
import me.vangoo.mysteries.ability.Ticking
import me.vangoo.mysteries.ability.ToggleablePassiveAbility
import me.vangoo.mysteries.ability.context.Fizzle
import me.vangoo.mysteries.pathways.common.soul.Auras
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource

/**
 * Fool, Seq. 9 (Seer): **Spirit Vision**.
 *
 * What any Beyonder sees for a while in contemplation the Seer sees on the move and through walls: the light round every
 * living thing ([Auras]), an invisible one's too. It is drawn for **the Seer alone**.
 *
 * What the plugin's per-viewer colour coding was really for, telling a Beyonder apart from an ordinary target, is the core of
 * that light, in the colour of the pathway. A Clown's perfect mask ([ExpressionControl]) leaves the light without a core.
 */
class SeerSpiritVision :
    ToggleablePassiveAbility(AbilityIdentity.of("fool_spirit_vision")),
    Ticking {

    override val tickPeriodTicks: Int = Auras.EVERY_TICKS

    override val displayName: Component = Component.literal("Духовне бачення")

    override fun description(sequence: Sequence): Component = Component.literal(
        "Бачите ауру всього живого в радіусі ${RANGE.toInt()} бл., навіть невидимого й за стіною.\n" +
            "▪ Рівне біле світло: здоровий; тонке й тьмяне: поранений; темна пляма: там болить\n" +
            "▪ У Потойбічного в осерді світиться колір його шляху; маска Клоуна його ховає\n" +
            (if (sequence.level <= Auras.MOOD_SEQUENCE) "▪ Під білим видно почуття: синій спокій, червоний гнів, темний страх\n" else "") +
            "▪ Бачите лише ви, витрата $PERIODIC_COST духовності/с",
    )

    override fun onEnable(context: AbilityContext) = chime(context, SoundEvents.BEACON_ACTIVATE, 1.8f)

    override fun onDisable(context: AbilityContext) = chime(context, SoundEvents.BEACON_DEACTIVATE, 0.5f)

    override fun tick(context: AbilityContext) {
        // The light is looked at twice a second and paid for once.
        if (context.scheduling.tick / tickPeriodTicks % 2 == 0L && !context.beyonder.payUpkeep(PERIODIC_COST)) {
            context.messaging.hint(context.caster, Component.literal("Духовність вичерпана, бачення згасає"), Fizzle.EMPTY)
            return
        }
        Auras.show(context.caster, context.targeting.livingNear(RANGE), Auras.Sight(context.sequence.level, own = true)) { true }
    }

    private fun chime(context: AbilityContext, sound: SoundEvent, pitch: Float) {
        val at = context.origin
        context.level.playSound(null, at.x, at.y, at.z, sound, SoundSource.PLAYERS, 1.0f, pitch)
    }

    private companion object {
        const val PERIODIC_COST = 5
        const val RANGE = 15.0
    }
}
