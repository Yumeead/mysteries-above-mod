package me.vangoo.mysteries.pathways.visionary

import me.vangoo.mysteries.ability.runtime.WorldHooks
import me.vangoo.domain.entities.Pathway
import me.vangoo.domain.entities.PathwayGroup
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.mysteries.pathways.common.PhysicalEnhancement
import me.vangoo.mysteries.pathways.visionary.abilities.Alteration
import me.vangoo.mysteries.pathways.visionary.abilities.Appeasement
import me.vangoo.mysteries.pathways.visionary.abilities.Awe
import me.vangoo.mysteries.pathways.visionary.abilities.BattleHypnotism
import me.vangoo.mysteries.pathways.visionary.abilities.DragonScale
import me.vangoo.mysteries.pathways.visionary.abilities.DreamTraversal
import me.vangoo.mysteries.pathways.visionary.abilities.Frenzy
import me.vangoo.mysteries.pathways.visionary.abilities.GoodMemory
import me.vangoo.mysteries.pathways.visionary.abilities.Guidance
import me.vangoo.mysteries.pathways.visionary.abilities.IntentReader
import me.vangoo.mysteries.pathways.visionary.abilities.PsychicCue
import me.vangoo.mysteries.pathways.visionary.abilities.PsychologicalInvisibility
import me.vangoo.mysteries.pathways.visionary.abilities.ScanGaze
import me.vangoo.mysteries.pathways.visionary.abilities.SharpVision
import me.vangoo.mysteries.pathways.visionary.abilities.Telepathy
import me.vangoo.mysteries.world.MindWorld
import net.minecraft.network.chat.Component
import net.minecraft.world.effect.MobEffects

/**
 * The pathway of the Visionary — a mind that reads other minds, from a glance that lingers to
 * one that reaches all the way into someone else's dream.
 *
 * The fifth pathway of phase 08, and the first from `GodAlmighty` rather than
 * `LordOfMysteries` — the domain enum already carried both groups from phase 00.
 *
 * | Seq. | what it reads |
 * |---|---|
 * | 9 | a body — `Хороша пам'ять`, `Аналіз мови тіла`, `Гострий зір` |
 * | 8 | a thought — `Читання думок` (Body Language reaches the aura) |
 * | 7 | a mind under duress — `Шал`, `Благоговіння`, `Умиротворення`, `Телепатія`, `Психологічна підказка` |
 * | 6 | a fight — `Психологічна невидимість`, `Бойовий гіпноз`, `Луска дракона` (a trait); the cue becomes Hypnosis |
 * | 5 | a dream — `Видозміна`, `Спрямування`, `Мандри снами` (in the [MindWorld]) |
 *
 * **Filled for Seq. 9–5** — as much as the plugin filled. Seq. 9–8 are reworked after the Visionary plan
 * (`docs/pathways/visionary-rework-plan.md`, §6.1–6.4): seen by the caster alone, with no text and no vanilla
 * particles. Body Language becomes constant at Seq. 7 by its own Sequence, not by a second entry. Seq. 7 is reworked
 * after §6.5–6.9: seen by the victim, and every blow at a mind is seen coming ([MindContest]); what it leaves in a mind
 * lives in [Psyche], which Appeasement empties.
 *
 * ## No chest menus
 *
 * `PsychicCue`'s cue became a mode, picked before the touch; `Alteration` asks for its trigger
 * and effect on a screen ([me.vangoo.mysteries.ability.runtime.PendingChoices]). `DreamTraversal`'s
 * menu is not carried forward at all — see its own doc for why the choice itself was cut.
 *
 * ## Battle Hypnotism needed new ground, not a borrowed effect
 *
 * [me.vangoo.mysteries.ability.SelectiveVisibility] exists because this pathway is the first to
 * need "invisible to exactly one viewer" rather than to everyone (`Flash`'s vanilla-invisibility
 * shortcut) — Seq. 6 already has a public invisibility in `PsychologicalInvisibility`, and a second
 * one would have been the same power twice.
 */
object Visionary : WorldHooks {

    const val NAME: String = "Visionary"

    /** The novel's canon; the list index **equals** the Sequence: 0 — Visionary, 9 — Spectator. */
    private val SEQUENCE_NAMES = listOf(
        "Visionary", "Author", "Discerner", "Dream Weaver", "Manipulator",
        "Dreamwalker", "Hypnotist", "Psychiatrist", "Telepathist", "Spectator",
    )

    /** What outlives a cast: the marks a mind carries, thoughts said in chat during Telepathy, the world noticing a hider, the Mind World's own rules, what a Dreamwalker changed in a dream, and the Memory Telepathy fills. */
    override fun install() {
        Psyche.install()
        Cues.install()
        Alterations.install()
        Telepathy.install()
        PsychologicalInvisibility.install()
        MindWorld.install()
        Whereabouts.install()
        Recollections.install()
        MemoryMaps.install()
    }

    override fun reset() = Alterations.reset()

    fun create(): Pathway = Pathway(
        name = NAME,
        group = PathwayGroup.GodAlmighty,
        sequenceNames = SEQUENCE_NAMES,
        roster = mapOf(
            9 to listOf(GoodMemory(), ScanGaze(), SharpVision()),
            8 to listOf(IntentReader()),
            7 to listOf(
                Frenzy(),
                Awe(),
                Appeasement(),
                Telepathy(),
                PhysicalEnhancement(
                    identity = AbilityIdentity.of("visionary_physical_enhancement"),
                    displayName = Component.literal("Фізичні посилення"),
                    flavour = "Ви отримуєте сильне тіло та надзвичайну швидкість.",
                    hearts = 3,
                    MobEffects.SPEED,
                ),
                PsychicCue(),
            ),
            6 to listOf(PsychologicalInvisibility(), BattleHypnotism(), DragonScale()),
            5 to listOf(Alteration(), Guidance(), DreamTraversal()),
        ),
    )
}
