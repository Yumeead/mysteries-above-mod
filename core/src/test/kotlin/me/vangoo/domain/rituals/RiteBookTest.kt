package me.vangoo.domain.rituals

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue

internal class RiteBookTest {

    private fun altar(candles: Int, domain: RiteDomain? = null, offered: Map<String, Int> = emptyMap(), vararg has: Need) =
        AltarReading(candles, domain, offered, has.toSet())

    private fun rite(altar: AltarReading, sequence: Int = 7, tower: Boolean = true) = RiteBook.choose(altar, sequence, tower)

    @Test
    fun aPairOfColoursCallsItsRealmWhicheverStandsFirst() {
        assertEquals(RiteDomain.NIGHT, RiteDomain.of("red", "black"))
        assertEquals(RiteDomain.KNOWLEDGE, RiteDomain.of("light_blue", "brown"))
        assertNull(RiteDomain.of("red", "red"))
        // No two realms are called by one pair.
        assertEquals(RiteDomain.entries.size, RiteDomain.entries.map { setOf(it.candles.first, it.candles.second) }.toSet().size)
    }

    @Test
    fun theAltarSaysWhichRiteItIs() {
        assertEquals(Rite.SANCTIFICATION, rite(altar(1, null, mapOf("iron_ingot" to 1), Need.THING)))
        assertEquals(Rite.SANCTIFICATION, rite(altar(3, RiteDomain.SUN, mapOf("gold_ingot" to 1), Need.THING, Need.VALUABLE)))
        // The same things before another realm are only a gift.
        assertEquals(Rite.SACRIFICE, rite(altar(3, RiteDomain.STORM, mapOf("gold_ingot" to 1), Need.THING, Need.VALUABLE)))
        assertEquals(Rite.DUALITY, rite(altar(2, null, mapOf("x" to 1), Need.POWER, Need.VALUABLE)))
        assertEquals(Rite.MEDIUMSHIP, rite(altar(3, RiteDomain.NIGHT, mapOf("bone" to 1))))
        assertNull(rite(altar(3, RiteDomain.SUN, mapOf("bone" to 1))))
        assertEquals(Rite.MIRROR, rite(altar(3, RiteDomain.KNOWLEDGE, mapOf("glass" to 1, "amethyst_shard" to 1))))
        assertEquals(Rite.WALL, rite(altar(1, null, mapOf("lapis_lazuli" to 1))))
        assertEquals(Rite.SOULFALL, rite(altar(3, RiteDomain.KNOWLEDGE, mapOf("paper" to 1, "feather" to 1))))
        // Empty-handed: what is owed, and what is paid for in blood.
        assertEquals(Rite.BESTOWMENT, rite(altar(3, RiteDomain.STORM, emptyMap(), Need.FAVOUR)))
        assertEquals(Rite.SECRET_DEED, rite(altar(3, RiteDomain.STORM, emptyMap(), Need.FAVOUR, Need.BLOOD)))
        assertNull(rite(altar(3, RiteDomain.STORM, mapOf("dirt" to 1), Need.FAVOUR)))
        // Three candles of no realm speak to nobody.
        assertNull(rite(altar(3, null, mapOf("diamond" to 1), Need.VALUABLE)))
    }

    @Test
    fun theSequenceAndTheTowerOpenRites() {
        assertEquals(setOf(Rite.LUCK, Rite.SANCTIFICATION, Rite.SACRIFICE), RiteBook.known(9, false).toSet())
        assertEquals(6, RiteBook.known(8, false).size)
        assertEquals(8, RiteBook.known(7, false).size)
        assertEquals(10, RiteBook.known(7, true).size)
        assertNull(rite(altar(3, RiteDomain.KNOWLEDGE, mapOf("paper" to 1, "feather" to 1)), 5, tower = false))
    }

    @Test
    fun anAltarReadyForALaterSequenceSaysSo() {
        val bone = altar(3, RiteDomain.NIGHT, mapOf("bone" to 1))
        assertEquals(Rite.MEDIUMSHIP, RiteBook.beyond(bone, 9, true))
        assertNull(RiteBook.beyond(bone, 8, true))
        assertEquals(Rite.BESTOWMENT, RiteBook.beyond(altar(3, RiteDomain.NIGHT, emptyMap(), Need.FAVOUR), 9, true))
        // What only the Tower knows is promised to nobody else.
        assertNull(RiteBook.beyond(altar(3, RiteDomain.KNOWLEDGE, mapOf("paper" to 1, "feather" to 1)), 9, false))
        assertNull(RiteBook.beyond(altar(3, RiteDomain.NIGHT, mapOf("dirt" to 1)), 9, true))
    }

    @Test
    fun onlyAnExpertOfTheTowerMayOfferSomethingAkin() {
        val akin = altar(3, RiteDomain.NIGHT, mapOf("rotten_flesh" to 1))
        assertEquals(Rite.MEDIUMSHIP, rite(akin, 8))
        assertNull(rite(akin, 8, tower = false))
    }

    @Test
    fun aHalfBuiltAltarIsReadAsWhatItIsNearestTo() {
        val lack = RiteBook.nearest(altar(3, RiteDomain.KNOWLEDGE, mapOf("glass" to 1)), 7, false)!!
        assertEquals(Rite.MIRROR, lack.rite)
        assertEquals(listOf("amethyst_shard" to 1), lack.items)
        assertTrue(lack.candles.isEmpty())
        val unlit = RiteBook.nearest(altar(1, null, mapOf("bone" to 1)), 8, false)!!
        assertEquals(Rite.MEDIUMSHIP, unlit.rite)
        assertEquals(listOf("black_candle", "red_candle"), unlit.candles)
    }
}
