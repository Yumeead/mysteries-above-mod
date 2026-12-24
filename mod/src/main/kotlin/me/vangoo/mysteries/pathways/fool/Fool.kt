package me.vangoo.mysteries.pathways.fool

import me.vangoo.mysteries.pathways.fool.abilities.PaperDolls
import me.vangoo.mysteries.pathways.fool.abilities.Dreams
import me.vangoo.mysteries.event.IncomingDamage
import me.vangoo.mysteries.event.GameEvent
import me.vangoo.mysteries.ability.runtime.WorldHooks
import me.vangoo.domain.entities.Pathway
import me.vangoo.domain.entities.PathwayGroup
import me.vangoo.mysteries.pathways.common.RitualMagic
import me.vangoo.mysteries.pathways.fool.abilities.AirBullet
import me.vangoo.mysteries.pathways.fool.abilities.AquaticBreath
import me.vangoo.mysteries.pathways.fool.abilities.Burning
import me.vangoo.mysteries.pathways.fool.abilities.ClownAgility
import me.vangoo.mysteries.pathways.fool.abilities.DamageTransfer
import me.vangoo.mysteries.pathways.fool.abilities.DangerIntuition
import me.vangoo.mysteries.pathways.fool.abilities.DivinationArts
import me.vangoo.mysteries.pathways.fool.abilities.ExpressionControl
import me.vangoo.mysteries.pathways.fool.abilities.FlameJump
import me.vangoo.mysteries.pathways.fool.abilities.IllusionCreation
import me.vangoo.mysteries.pathways.fool.abilities.MarionetteControl
import me.vangoo.mysteries.pathways.fool.abilities.PaperCutter
import me.vangoo.mysteries.pathways.fool.abilities.PaperSubstitution
import me.vangoo.mysteries.pathways.fool.abilities.Possession
import me.vangoo.mysteries.pathways.fool.abilities.SeerSpiritVision
import me.vangoo.mysteries.pathways.fool.abilities.Shapeshifting
import me.vangoo.mysteries.pathways.fool.abilities.ThreadSight

/**
 * The pathway of the Fool — divination and information first (Seer), then trickery and paper
 * (Clown, Magician), then identity itself (Faceless, Marionettist).
 *
 * **Phase 08, Seq. 9-5 filled.** The plugin never went above Seq. 5 on any pathway, so this is
 * the whole of the Fool there is to port.
 */
object Fool : WorldHooks {

    const val NAME: String = "Fool"

    /** The novel's canon; the list index **equals** the Sequence: 0 — Fool, 9 — Seer. */
    private val SEQUENCE_NAMES = listOf(
        "Fool", "Lord of Mysteries", "Attendant of Mysteries", "Scholar of Yore", "Bizarro Sorcerer",
        "Marionettist", "Faceless", "Magician", "Clown", "Seer",
    )

    fun create(): Pathway = Pathway(
        name = NAME,
        group = PathwayGroup.LordOfMysteries,
        sequenceNames = SEQUENCE_NAMES,
        roster = mapOf(
            9 to listOf(DivinationArts(), SeerSpiritVision(), DangerIntuition(), RitualMagic()),
            8 to listOf(PaperCutter(), ExpressionControl(), ClownAgility()),
            7 to listOf(
                FlameJump(), PaperSubstitution(), AirBullet(), DamageTransfer(),
                AquaticBreath(), IllusionCreation(), Burning(),
            ),
            // `GracefulDescent` is not here: it was the plugin's second class under `ClownAgility`'s
            // identity, and one identity carries one class — the upgrade lives inside that passive
            // and reads the Sequence, exactly as `PaperCutter` does one Sequence above.
            6 to listOf(Shapeshifting()),
            // `MarionetteSwapMenu` is not here and never will be: it was 60 lines of `ActiveAbility`
            // whose whole body opened a chest listing the caster's puppets. The row of threads on
            // the HUD answers the same question without a menu, and the mouse wheel answers it
            // faster — so the third slot went to `Possession`, which the plugin buried inside a
            // sneak-modifier on the control ability.
            5 to listOf(ThreadSight(), MarionetteControl(), Possession()),
        ),
    )

    override fun install() {
        // "Hold paper, right-click, throw" has no cast and no menu: the Beyonder's own list decides whether it bites.
        PaperThrowTrigger.install()
        PaperDolls.register()
        // Orders and possession are not casts, so they have their own channel and their own clock rather than a place in
        // the ability pipeline.
        Marionettes.install()
        // Who has seen whose face: the Faceless's gallery and the spirit pendulum's list of people.
        Faces.install()
        // Where to wake lies on the player, so a quit mid-dream wakes them on the next join.
        Dreams.install()
    }

    override fun onEvent(event: GameEvent) {
        if (event !is IncomingDamage) return
        RecentDamageLedger.record(event)
        PaperWeaponHits.onDamage(event)
    }

    override fun reset() {
        RecentDamageLedger.reset()
        Marionettes.reset()
    }
}
