package me.vangoo.domain.valueobjects

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SpiritualityTest {

    @Test
    fun `a cost strains the mind when it leaves the tank all but empty`() {
        val tank = Spirituality(100, 1000)
        assertFalse(tank.strainedBy(49))
        assertTrue(tank.strainedBy(50))
        assertTrue(tank.strainedBy(100))
        assertFalse(tank.strainedBy(101), "What cannot be cast costs nothing")
    }
}
