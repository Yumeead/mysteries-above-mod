package me.vangoo.mysteries.pathways.whitetower

import me.vangoo.mysteries.GameRegistries
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.whitetower.Library.Degree
import me.vangoo.mysteries.pathways.whitetower.abilities.Imitation
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test

/** An imitation is unlimited, so it may never come near the real thing (White Tower plan, §7.7 and §10). */
class ImitationStrengthTest {

    companion object {
        @JvmStatic
        @BeforeAll
        fun bootstrapRegistries() = GameRegistries.bootstrap()
    }

    @Test
    fun `the lists of what cannot be turned name powers that exist`() {
        val known = ModPathways.all.flatMap { pathway -> (0..9).flatMap { pathway.abilitiesFor(it) } }.map { it.identity.id }.toSet()
        assertEquals(emptySet<String>(), (Mutation.OUTWARD + Mutation.AIMLESS) - known)
        assertEquals(emptySet<String>(), Mutation.OUTWARD intersect Mutation.AIMLESS)
    }

    @Test
    fun `it is a fifth to a half of the power, and three fifths at most`() {
        for (level in 5..9) {
            var last = 0.0
            for (practice in listOf(0.0, 0.3, 0.6, 1.0)) {
                val polymath = Imitation.strength(6, level, practice)
                val magister = Imitation.strength(5, level, practice)
                assertTrue(polymath in 0.1999..0.5001) { "Seq. $level at $practice: $polymath" }
                assertTrue(magister in polymath..0.6001) { "Seq. $level at $practice: $magister" }
                assertTrue(polymath > last)
                last = polymath
            }
        }
    }

    @Test
    fun `a master seldom errs, and harder powers go wrong more often`() {
        assertEquals(0.25, Imitation.risk(9, Degree.UNDERSTOOD))
        assertEquals(0.05, Imitation.risk(9, Degree.MASTERED))
        assertTrue(Imitation.risk(5, Degree.UNDERSTOOD) > Imitation.risk(8, Degree.UNDERSTOOD))
    }

    @Test
    fun `putting it together takes one to two and a half seconds`() {
        for (level in 5..9) for (degree in listOf(Degree.UNDERSTOOD, Degree.MASTERED)) assertTrue(Imitation.length(level, degree) in 20..50)
        assertTrue(Imitation.length(9, Degree.MASTERED) < Imitation.length(5, Degree.UNDERSTOOD))
    }

    @Test
    fun `a lone power never turns into another`() {
        assertTrue(Mutation.OTHER !in Mutation.of("sun_singing", kin = false))
        assertTrue(Mutation.CRUMBLED in Mutation.of("sun_singing", kin = false))
    }
}
