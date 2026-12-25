package me.vangoo.mysteries.pathways.whitetower

import me.vangoo.mysteries.pathways.whitetower.arts.Arts
import me.vangoo.mysteries.event.MobTargeting
import me.vangoo.mysteries.event.GameEvent
import me.vangoo.mysteries.event.CreatureCast
import me.vangoo.mysteries.event.AbilityCast
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.ability.runtime.WorldHooks
import me.vangoo.domain.entities.Pathway
import me.vangoo.domain.entities.PathwayGroup
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.mysteries.pathways.common.CombatProficiency
import me.vangoo.mysteries.pathways.common.PhysicalEnhancement
import me.vangoo.mysteries.pathways.common.RitualMagic
import me.vangoo.mysteries.pathways.whitetower.abilities.Agility
import me.vangoo.mysteries.pathways.whitetower.abilities.Analysis
import me.vangoo.mysteries.pathways.whitetower.abilities.CrimeReconstruction
import me.vangoo.mysteries.pathways.whitetower.abilities.Deduction
import me.vangoo.mysteries.pathways.whitetower.abilities.EnhancedMind
import me.vangoo.mysteries.pathways.whitetower.abilities.MirrorCurse
import me.vangoo.mysteries.pathways.whitetower.abilities.Reading
import me.vangoo.mysteries.pathways.whitetower.abilities.Spellcasting
import net.minecraft.network.chat.Component

/**
 * The pathway of the White Tower — knowledge, deduction, light. Being reworked by `docs/pathways/whitetower-rework-plan.md`:
 * Seq. 9 and 7 are new, the rest is still the port. What the pathway knows of other powers is in [Library].
 *
 * **Filled for Seq. 9–5.** The plugin never went higher at all — not one of its twenty-two
 * pathways has a roster for Seq. 4–0. Writing those is a new game, not a port.
 */
object WhiteTower : WorldHooks {

    const val NAME: String = "WhiteTower"

    /** The list index **equals** the Sequence: 0 — White Tower, 9 — Reader. */
    private val SEQUENCE_NAMES = listOf(
        "White Tower", "Omniscient Eye", "Wisdom Angel", "Cognizer", "Prophet",
        "Mysticism Magister", "Polymath", "Detective", "Student", "Reader",
    )

    override fun install() {
        Scenes.install { AbilityServices.scheduler.tick }
        Arts.install()
        Library.install()
        Keepsakes.install()
        Unread.install()
        Insight.install()
        CrimeReconstruction.install()
    }

    override fun onEvent(event: GameEvent) {
        if (event is AbilityCast) Scenes.record(event)
        if (event is CreatureCast) Scenes.record(event)
        // A frightened beast does not take whom it runs from for its prey.
        if (event is MobTargeting) Insight.onTargeting(event)
    }

    override fun reset() {
        Scenes.reset()
        CrimeReconstruction.reset()
        Arts.reset()
    }

    fun create(): Pathway = Pathway(
        name = NAME,
        group = PathwayGroup.GodAlmighty,
        sequenceNames = SEQUENCE_NAMES,
        roster = mapOf(
            9 to listOf(RitualMagic(AbilityIdentity.of("whitetower_ritual_magic"), tower = true), Reading(), EnhancedMind()),
            8 to listOf(Deduction()),
            7 to listOf(
                CombatProficiency(),
                Agility(),
                PhysicalEnhancement(
                    identity = AbilityIdentity.of("whitetower_physical_enhancement"),
                    displayName = Component.literal("Фізичні посилення"),
                    flavour = "Роки над книгами не зробили вас слабким, навпаки.",
                    hearts = 3,
                ),
                CrimeReconstruction(),
            ),
            6 to listOf(Analysis()),
            5 to listOf(Spellcasting(), MirrorCurse()),
        ),
    )
}
