package me.vangoo.mysteries.pathways.door

import me.vangoo.mysteries.pathways.common.Notebook
import me.vangoo.domain.services.SequenceScaler
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.GameRegistries
import me.vangoo.mysteries.ability.Ability
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.door.abilities.Record
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test

/** What a page of the Scribe's notebook is worth (Door plan §6.10). */
class PageStrengthTest {

    companion object {
        @JvmStatic
        @BeforeAll
        fun bootstrap() = GameRegistries.bootstrap()
    }

    @Test
    fun `a low power is one step below whoever showed it`() {
        assertEquals(6, Notebook.strength(Sequence(5), 7).level)
        assertEquals(7, Notebook.strength(Sequence(6), 9).level)
        // Never below where the power is learnt at all.
        assertEquals(9, Notebook.strength(Sequence(9), 9).level)
        assertEquals(7, Notebook.strength(Sequence(7), 7).level)
    }

    @Test
    fun `over half of a hard power is left, and never all of it`() {
        for (level in 5..6) for (owner in 0..level) {
            val copy = Notebook.strength(Sequence(owner), level)
            assertTrue(copy.level > level, "Seq. $level of a Seq. $owner is copied whole")
            // The wiki promises the half of the powers of Seq. 5-6, not of a demigod's might behind them.
            if (owner >= 2) for (growth in listOf(SequenceScaler.ScalingStrategy.MODERATE, SequenceScaler.ScalingStrategy.STRONG)) {
                val left = SequenceScaler.calculateMultiplier(copy.level, growth) / SequenceScaler.calculateMultiplier(owner, growth)
                assertTrue(left > 0.5 && left < 0.85, "Seq. $level of a Seq. $owner, $growth: $left")
            }
        }
    }

    /** The page says what it does, so a hard power whose page reads like the power itself is copied whole: use `share`. */
    @Test
    fun `every hard power is weaker on paper, and says so`() {
        val whole = ModPathways.all.flatMap { pathway -> (5..6).flatMap(pathway::abilitiesFor) }
            .filter { Record.isRecordable(it) && Notebook.isHigh(Notebook.levelOf(it.identity)) }
            .map { it as Ability }
            .filter { power ->
                val level = Notebook.levelOf(power.identity)
                val copy = Notebook.strength(Sequence(level), level)
                power.description(Sequence(level)).string == power.description(copy).string
            }
        assertEquals(emptyList<String>(), whole.map { it.identity.id })
    }

    @Test
    fun `a page keeps the hand it was copied from`() {
        val power = AbilityIdentity.of("sun_halo")
        fun page(saved: String) = Record.page(AbilityIdentity.of(saved)) as Ability
        val strong = page("door_recorded_sun_halo@5")
        val weak = page("door_recorded_sun_halo@7")
        assertEquals(strong.identity, weak.identity)
        assertEquals("door_recorded_sun_halo", strong.identity.id)
        // Whoever holds the notebook, the page is worth the same.
        assertEquals(strong.description(Sequence(9)).string, strong.description(Sequence(0)).string)
        assertTrue(strong.description(Sequence(6)).string.endsWith((ModPathways.ability(power) as Ability).description(Sequence(6)).string))
        assertEquals(listOf("door_recorded_sun_halo@5"), Record.pagesOf(listOf(strong)))
        // Written before the hand was kept.
        assertEquals(weak.description(Sequence(6)).string, page("door_recorded_sun_halo").description(Sequence(6)).string)
    }
}
