package me.vangoo.mysteries.pathways.common

import me.vangoo.mysteries.effect.sound
import me.vangoo.mysteries.effect.later
import me.vangoo.mysteries.effect.trick
import me.vangoo.domain.entities.Beyonder
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.DivinationOdds
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityContext
import me.vangoo.mysteries.ability.Ticking
import me.vangoo.mysteries.ability.ToggleablePassiveAbility
import me.vangoo.mysteries.ability.context.Fizzle
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Trick
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvents
import java.util.UUID

/**
 * Door, Seq. 7 (Astrologer): **Anti-Divination**.
 *
 * It does nothing by itself: its effect lives inside what others do. While it is on,
 *
 * - [DivinationArts] and the Fool's divination throw dice against its wearer, and a miss is fog or a false place;
 * - `DangerSense` of anyone else is silent about them until they strike: the novel's Anti-Divination blocks intuition too;
 * - they leave no scar where they pass through space ([Passages]).
 *
 * ## Why the shield is a toggle rather than a permanent passive
 *
 * It costs spirituality every second, so the choice between "I am hiding now" and "I can be found now" is the game. A
 * permanent shield would take that choice away and give nothing back.
 *
 * ## What is seen
 *
 * Five tiny dark doors shut round the head, click after click, and then nothing at all: a hiding that can be seen is no hiding.
 */
class AntiDivination : ToggleablePassiveAbility(IDENTITY), Ticking {

    override val tickPeriodTicks: Int = TICKS_PER_SECOND

    override val displayName: Component = Component.literal("Протидія ворожінню")

    override fun description(sequence: Sequence): Component = Component.literal(
        "Чуже ворожіння й чуже передчуття вас не бачать.\n" +
            "▪ Ворожбит може побачити туман або чуже місце замість вас; що сильніший він за вас, то рідше\n" +
            "▪ Ви відчуєте його погляд: над вами на мить розплющиться темне око\n" +
            "▪ Чужа інтуїція мовчить про вас, доки ви не вдарите\n" +
            "▪ Ваші переходи крізь простір не лишають шрамів\n" +
            "▪ Витрата $COST_PER_SECOND духовності/с",
    )

    override fun onEnable(context: AbilityContext) {
        val caster = context.caster
        val level = context.level
        trick(level, Trick(Trick.Kind.SEALED, caster.eyePosition, entity = caster.id, ticks = SEAL_TICKS))
        repeat(DOORS) { i ->
            later(context.scheduling, SHUT_FROM + i * SHUT_EVERY) {
                sound(level, caster.position(), SoundEvents.STONE_BUTTON_CLICK_OFF, 0.6f, 0.8f + i * 0.08f)
            }
        }
    }

    override fun onDisable(context: AbilityContext) =
        sound(context.level, context.origin, SoundEvents.STONE_BUTTON_CLICK_ON, 0.5f, 0.6f)

    override fun tick(context: AbilityContext) {
        if (!context.beyonder.payUpkeep(COST_PER_SECOND)) {
            context.messaging.hint(context.caster, Component.literal("Духовність вичерпана, вас знову видно"), Fizzle.EMPTY)
        }
    }

    companion object {
        val IDENTITY: AbilityIdentity = AbilityIdentity.of("door_anti_divination")

        /** Below this Sequence the shield does not hold: a stolen one does not hide an Apprentice from an Astrologer. */
        const val UNLOCK_SEQUENCE = 7

        private const val COST_PER_SECOND = 2

        /** Shared with the drawing: when the first of the doors shuts, and how long after it each of the rest. */
        const val DOORS = 5
        const val SHUT_FROM = 6
        const val SHUT_EVERY = 3
        const val SEAL_TICKS = 34

        /** Whether [who] is hidden now: the shield is on, and they have grown into it. */
        fun hides(who: UUID): Boolean {
            val beyonders = AbilityServices.beyonders
            return (beyonders.of(who)?.sequenceLevel ?: return false) <= UNLOCK_SEQUENCE && beyonders.isToggled(who, IDENTITY)
        }

        /** The chance of [diviner] to find [person] all the same; `null` — they do not hide, and there is nothing to throw. */
        fun odds(diviner: Beyonder, person: UUID): DivinationOdds? {
            if (!hides(person)) return null
            return DivinationOdds(diviner.sequenceLevel, AbilityServices.beyonders.of(person)?.sequenceLevel ?: return null)
        }
    }
}
