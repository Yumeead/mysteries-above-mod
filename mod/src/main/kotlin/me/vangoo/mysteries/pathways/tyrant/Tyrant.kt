package me.vangoo.mysteries.pathways.tyrant

import me.vangoo.domain.entities.Pathway
import me.vangoo.domain.entities.PathwayGroup
import me.vangoo.mysteries.event.GameEvent
import me.vangoo.mysteries.event.ProjectileLaunched
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import me.vangoo.mysteries.ability.Fear
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.runtime.WorldHooks
import me.vangoo.mysteries.pathways.tyrant.abilities.CorrosiveDeluge
import me.vangoo.mysteries.pathways.tyrant.abilities.Eavesdrop
import me.vangoo.mysteries.pathways.tyrant.abilities.Navigation
import me.vangoo.mysteries.pathways.tyrant.abilities.IllusoryScales
import me.vangoo.mysteries.pathways.tyrant.abilities.LightningBoltArrow
import me.vangoo.mysteries.pathways.tyrant.abilities.LightningStrike
import me.vangoo.mysteries.pathways.tyrant.abilities.PressureWave
import me.vangoo.mysteries.pathways.tyrant.abilities.RestorativeWater
import me.vangoo.mysteries.pathways.tyrant.abilities.SailorBody
import me.vangoo.mysteries.pathways.tyrant.abilities.SeaLunge
import me.vangoo.mysteries.pathways.tyrant.abilities.SeaTongue
import me.vangoo.mysteries.pathways.tyrant.abilities.Singing
import me.vangoo.mysteries.pathways.tyrant.abilities.SlickWater
import me.vangoo.mysteries.pathways.tyrant.abilities.StormHeart
import me.vangoo.mysteries.pathways.tyrant.abilities.ThunderVoice
import me.vangoo.mysteries.pathways.tyrant.abilities.WaterControl
import me.vangoo.mysteries.pathways.tyrant.abilities.WaterCurtain
import me.vangoo.mysteries.pathways.tyrant.abilities.WindBinding
import me.vangoo.mysteries.pathways.tyrant.abilities.WindFlight
import me.vangoo.mysteries.pathways.tyrant.abilities.WindImbuedHands
import me.vangoo.mysteries.pathways.tyrant.abilities.WindPull
import me.vangoo.mysteries.pathways.tyrant.abilities.WindSprint
import me.vangoo.mysteries.pathways.tyrant.abilities.Windblades
import me.vangoo.mysteries.pathways.tyrant.abilities.Wrath

/**
 * The pathway of the Tyrant — the sea, the storm and the wind.
 *
 * Not a subclass of `Pathway` as in the plugin: there the base constructor called the overridden
 * `initializeAbilities()`, i.e. the subclass filled a field that did not exist yet. Here a
 * pathway is simply a value, and this is the factory that assembles it.
 *
 * Being reworked by `docs/pathways/tyrant-rework-plan.md`: Seq. 9 to 7 are new, the rest is still the port. The body and the
 * scales are one trait each for all Sequences and read their strength off the Sequence.
 *
 * **Seq. 9-5.** The plugin never went above Seq. 5 for any pathway, so this roster
 * stops there too — writing Seq. 4-0 would be new game design, not a port.
 */
object Tyrant : WorldHooks {

    const val NAME: String = "Tyrant"

    /** The novel's canon; the list index **equals** the Sequence: 0 — Tyrant, 9 — Sailor. */
    private val SEQUENCE_NAMES = listOf(
        "Tyrant", "God of Thunder", "Calamity", "Sea King", "Calamity Patron",
        "Ocean Songster", "Wind-Blessed", "Seafarer", "Furious One", "Sailor",
    )

    override fun install() {
        Soaked.install()
        Anger.install()
        Film.install()
        SailorBody.SEA
        ServerTickEvents.END_SERVER_TICK.register { SureHand.tick() }
    }

    override fun onEvent(event: GameEvent) {
        if (event is ProjectileLaunched) SureHand.launched(event.projectile)
    }

    override fun reset() {
        Soaked.reset()
        Anger.reset()
        Film.reset()
        SureHand.reset()
        Fear.steady.clear()
        Restraints.slippery.clear()
    }

    fun create(): Pathway = Pathway(
        name = NAME,
        group = PathwayGroup.GodAlmighty,
        sequenceNames = SEQUENCE_NAMES,
        roster = mapOf(
            9 to listOf(
                SailorBody(),
                IllusoryScales(),
                SeaLunge(),
            ),
            8 to listOf(
                Wrath(),
            ),
            7 to listOf(
                Navigation(),
                WaterControl(),
                RestorativeWater(),
            ),
            6 to listOf(
                Windblades(),
                PressureWave(),
                WindFlight(),
                WindSprint(),
                WindImbuedHands(),
                WindPull(),
                Eavesdrop(),
            ),
            5 to listOf(
                StormHeart(),
                LightningStrike(),
                LightningBoltArrow(),
                ThunderVoice(),
                Singing(),
                SeaTongue(),
                WaterCurtain(),
                CorrosiveDeluge(),
                SlickWater(),
                WindBinding(),
            ),
        ),
    )
}
