package me.vangoo.mysteries.pathways.door

import me.vangoo.mysteries.pathways.door.abilities.Peepholes
import me.vangoo.mysteries.event.Teleported
import me.vangoo.mysteries.event.GameEvent
import me.vangoo.mysteries.event.Commotion
import me.vangoo.mysteries.ability.runtime.WorldHooks
import me.vangoo.domain.entities.Pathway
import me.vangoo.domain.entities.PathwayGroup
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.mysteries.pathways.common.PhysicalEnhancement
import me.vangoo.mysteries.pathways.common.RitualMagic
import me.vangoo.mysteries.pathways.common.AntiDivination
import me.vangoo.mysteries.pathways.door.abilities.Blink
import me.vangoo.mysteries.pathways.door.abilities.PettyTricks
import me.vangoo.mysteries.pathways.door.abilities.DecryptPatterns
import me.vangoo.mysteries.pathways.door.abilities.DivinationArts
import me.vangoo.mysteries.pathways.door.abilities.DoorOpening
import me.vangoo.mysteries.pathways.door.abilities.SleightOfHand
import me.vangoo.mysteries.pathways.door.abilities.EscapeTrick
import me.vangoo.mysteries.pathways.door.abilities.Distraction
import me.vangoo.mysteries.pathways.door.abilities.Record
import me.vangoo.mysteries.pathways.door.abilities.SpiritualIntuition
import me.vangoo.mysteries.pathways.door.abilities.SpiritualVision
import me.vangoo.mysteries.pathways.door.abilities.TravellersDoor
import net.minecraft.network.chat.Component
import net.minecraft.world.effect.MobEffects

/**
 * The pathway of the Door — space, distance and other people's knowledge.
 *
 * The third pathway of phase 08. The Sun solved the problem of "many powers, all of them
 * striking with light"; the Door has the opposite one: here almost no power strikes at all, and
 * they have to be told apart not by the force of a blow but by **what exactly each of them
 * shortens**.
 *
 * | Seq. | what is shortened |
 * |---|---|
 * | 9 | the thickness of a wall — `Відкриття дверей` |
 * | 8 | the distance to an escape — `Відволікання`, `Трюк зі зникненням`, `Дрібні фокуси`, `Спритні руки` |
 * | 7 | the distance to someone's knowledge — `Астрологія`, `Духовне бачення` |
 * | 6 | the distance to someone's power — `Запис здібності`, `Розшифрування патернів` |
 * | 5 | distance itself — `Двері Мандрівника`, `Миттєвий крок`, `Невидима рука` |
 *
 * **Filled for Seq. 9–5** — as much as the plugin filled.
 *
 * ## What is deliberately absent
 *
 * The plugin solved **every** question of choice with a chest menu: divination
 * opened five submenus, `Запис` a list of nearby players' heads, `Двері Мандрівника` asked for
 * coordinates in chat. There is not a single menu here — and not because there are no screens
 * yet (phase 11), but because each of the three cases has an answer **in the world**: a star
 * in the ball is chosen with the eyes, a power is recorded off the pattern under the gaze, and a lodestone
 * compass carries a coordinate the player has already earned. The same move `RitualMagic` made
 * with a real altar instead of `openChoiceMenu`.
 */
object Door : WorldHooks {

    const val NAME: String = "Door"

    /** The novel's canon; the list index **equals** the Sequence: 0 — Door, 9 — Apprentice. */
    private val SEQUENCE_NAMES = listOf(
        "Door", "Key of Stars", "Planeswalker", "Wanderer", "Secrets Sorcerer",
        "Traveler", "Scribe", "Astrologer", "Trickmaster", "Apprentice",
    )

    fun create(): Pathway = Pathway(
        name = NAME,
        group = PathwayGroup.LordOfMysteries,
        sequenceNames = SEQUENCE_NAMES,
        roster = mapOf(
            9 to listOf(DoorOpening(), RitualMagic(AbilityIdentity.of("door_ritual_magic"))),
            8 to listOf(Distraction(), EscapeTrick(), PettyTricks(), SleightOfHand()),
            7 to listOf(DivinationArts(), SpiritualVision(), SpiritualIntuition(), AntiDivination()),
            6 to listOf(
                Record(),
                DecryptPatterns(),
                PhysicalEnhancement(
                    identity = AbilityIdentity.of("door_physical_enhancement"),
                    displayName = Component.literal("Фізичні посилення"),
                    flavour = "Простір слухається вас, і тіло звикає рухатись швидше за нього.",
                    hearts = 3,
                    MobEffects.SPEED,
                ),
            ),
            5 to listOf(TravellersDoor(), Blink(), SleightOfHand(far = true)),
        ),
    )

    override fun install() {
        // A peephole shows a room; it is not a way for a hand to reach into it.
        Peepholes.install()
    }

    override fun onEvent(event: GameEvent) {
        if (event is Commotion) Diversions.record(event)
        if (event is Teleported) Passages.record(event)
    }

    override fun reset() {
        Passages.reset()
        Patterns.reset()
    }
}
