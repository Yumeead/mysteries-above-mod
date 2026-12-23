package me.vangoo.mysteries.pathways.door

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Mastery
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.GameRegistries
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Pattern
import net.minecraft.world.phys.Vec3
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test

class NotebookTest {

    companion object {
        @JvmStatic
        @BeforeAll
        fun bootstrap() = GameRegistries.bootstrap()
    }

    @Test
    fun `the notebook grows with mastery and is whole a Sequence later`() {
        val scribe = Sequence(6)
        assertEquals(6 to 2, Notebook.capacity(false, scribe, Mastery.zero()) to Notebook.capacity(true, scribe, Mastery.zero()))
        assertEquals(8 to 3, Notebook.capacity(false, scribe, Mastery.of(50.0)) to Notebook.capacity(true, scribe, Mastery.of(50.0)))
        assertEquals(10 to 4, Notebook.capacity(false, scribe, Mastery.max()) to Notebook.capacity(true, scribe, Mastery.max()))
        assertEquals(10 to 4, Notebook.capacity(false, Sequence(5), Mastery.zero()) to Notebook.capacity(true, Sequence(5), Mastery.zero()))
    }

    @Test
    fun `a copy is weaker than its writer, and a hard one is a beginner's`() {
        assertEquals(7, Notebook.strength(Sequence(6), 9).level)
        assertEquals(6, Notebook.strength(Sequence(5), 7).level)
        assertEquals(9, Notebook.strength(Sequence(5), 5).level)
        // Never below where the power is learnt at all.
        assertEquals(7, Notebook.strength(Sequence(9), 7).level)
    }

    @Test
    fun `a page is the same power as its source`() {
        assertEquals("door_blink", Notebook.source("door_recorded_door_blink"))
        assertEquals("door_blink", Notebook.source("door_blink"))
        assertEquals(9, Notebook.levelOf(AbilityIdentity.of("sun_singing")))
        assertEquals(5, Notebook.levelOf(AbilityIdentity.of("door_blink")))
    }

    @Test
    fun `a pattern is caught by a look at it and not by one beside it`() {
        val eye = Vec3(0.0, 1.6, 0.0)
        for (far in listOf(2.0, 8.0, 30.0)) {
            val spot = Pattern.spot(Vec3(0.0, 0.0, far), 1.8, eye)
            val way = spot.subtract(eye).normalize()
            assertTrue(Pattern.gazed(spot, eye, way), "at $far")
            assertFalse(Pattern.gazed(spot, eye, way.add(0.5, 0.0, 0.0).normalize()), "beside, at $far")
            assertFalse(Pattern.gazed(spot, eye, way.reverse()), "behind, at $far")
        }
    }
}
