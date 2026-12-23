package me.vangoo.mysteries.pathways.door

import me.vangoo.mysteries.net.payload.WorldEffectPayload.Ball
import me.vangoo.mysteries.pathways.door.abilities.DivinationArts
import net.minecraft.world.phys.Vec3
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AstrologyTest {

    @Test
    fun `the farther the one sought, the lower their star, and it points at them`() {
        val ways = listOf(5.0, 64.0, 200.0, 20_000.0).map { DivinationArts.wayTo(Vec3.ZERO, Vec3(it, -40.0, 0.0)) }
        assertTrue(ways.zipWithNext().all { (near, far) -> near.y >= far.y }, "$ways")
        assertTrue(ways.all { it.x > 0 && it.z == 0.0 && it.y > 0.2 }, "$ways")
        assertTrue(ways.first().y > 0.99)
        assertEquals(Vec3(0.0, 1.0, 0.0), DivinationArts.wayTo(Vec3.ZERO, Vec3(0.2, 9.0, 0.2)))
    }

    @Test
    fun `each star in the ball can be looked at apart from its neighbours`() {
        val eye = Vec3(3.0, 65.6, -2.0)
        val at = eye.add(0.0, -0.12, 1.7)
        for (count in 1..Ball.MAX_MARKS) for (i in 0 until count) {
            val look = Ball.spot(at, eye, i, count, 90f).subtract(eye).normalize()
            assertEquals(i, Ball.gazed(at, eye, look, count, 90f), "star $i of $count")
        }
    }
}
