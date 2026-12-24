package me.vangoo.mysteries.pathways.door.abilities

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityContext
import me.vangoo.mysteries.ability.Ticking
import me.vangoo.mysteries.ability.ToggleablePassiveAbility
import me.vangoo.mysteries.ability.context.Fizzle
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Scars
import me.vangoo.mysteries.pathways.door.Passages
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceKey
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.level.Level
import java.util.UUID

/**
 * Door, Seq. 7 (Astrologer): **Spiritual Vision**.
 *
 * Auras and outlines are what the Fool, the Death and the Visionary see. The Door sees what nobody else does: **where space
 * was opened**. Every passage of the last five minutes ([Passages]) is a scar in the air, bright while fresh and barely
 * flickering when old, in the colour of whose power it was, with a faint likeness of whoever passed.
 *
 * A scar is sent once, when it comes into sight: it fades by its own age on the Astrologer's client, and nobody else is
 * told of it.
 */
class SpiritualVision : ToggleablePassiveAbility(IDENTITY), Ticking {

    override val tickPeriodTicks: Int = TICKS_PER_SECOND / 2

    override val displayName: Component = Component.literal("Духовне бачення")

    override fun description(sequence: Sequence): Component = Component.literal(
        "Бачите, де відчиняли простір.\n" +
            "▪ Кожен перехід за останні ${Scars.LIFE_TICKS / TICKS_PER_SECOND / 60} хв лишає шрам у повітрі: сили, перлини, хорус, портали\n" +
            "▪ Свіжий шрам світиться, старий ледь мерехтить; колір каже, чия це сила\n" +
            "▪ Коло шраму видно відбиток того, хто пройшов\n" +
            "▪ Радіус ${RANGE.toInt()} бл., бачите лише ви\n" +
            "▪ Витрата $COST_PER_SECOND духовності/с",
    )

    /** What each Astrologer has been shown already, and in which world. */
    private class Sight(var level: ResourceKey<Level>, val shown: HashSet<Long> = HashSet(), var ticks: Int = 0)

    private val sights = HashMap<UUID, Sight>()

    override fun onEnable(context: AbilityContext) {
        sights[context.caster.uuid] = Sight(context.level.dimension())
        privateSound(context.caster, context.caster.eyePosition, SoundEvents.AMETHYST_BLOCK_RESONATE, 0.8f, 1.4f)
    }

    override fun onDisable(context: AbilityContext) {
        sights.remove(context.caster.uuid)
        ModChannels.WORLD_EFFECT.sendTo(context.caster, Scars(emptyList()))
        privateSound(context.caster, context.caster.eyePosition, SoundEvents.AMETHYST_BLOCK_RESONATE, 0.6f, 0.7f)
    }

    override fun tick(context: AbilityContext) {
        val caster = context.caster
        val level = caster.level()
        val sight = sights.getOrPut(caster.uuid) { Sight(level.dimension()) }
        sight.ticks += tickPeriodTicks
        if (sight.ticks % TICKS_PER_SECOND == 0 && !context.beyonder.payUpkeep(COST_PER_SECOND)) {
            context.messaging.hint(caster, Component.literal("Духовність вичерпана, шрами згасають"), Fizzle.EMPTY)
            return
        }
        // Another world has scars of its own; those of the last one are gone from sight with it.
        if (sight.level != level.dimension()) {
            sight.level = level.dimension()
            sight.shown.clear()
            ModChannels.WORLD_EFFECT.sendTo(caster, Scars(emptyList()))
        }
        val fresh = Passages.near(level, caster.position(), RANGE).filter { it.id !in sight.shown }.take(Scars.MAX_SCARS)
        if (fresh.isEmpty()) return
        fresh.forEach { sight.shown += it.id }
        ModChannels.WORLD_EFFECT.sendTo(caster, Scars(fresh.map(Passages::scar)))
    }

    companion object {
        val IDENTITY: AbilityIdentity = AbilityIdentity.of("door_spiritual_vision")
        private const val COST_PER_SECOND = 2
        private const val RANGE = 48.0
    }
}
