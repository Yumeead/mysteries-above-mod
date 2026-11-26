package me.vangoo.mysteries.gametest

import me.vangoo.mysteries.pathways.visionary.Slumber
import me.vangoo.mysteries.pathways.visionary.abilities.DreamTraversal
import me.vangoo.mysteries.world.MindWorld
import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.core.BlockPos
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.phys.Vec3

/**
 * The Dreamwalker's rules (Visionary plan, §4, §6.14): who dreams and the 500-block reach between dreams. The game-test
 * server has no datapack dimensions, so everything that goes into the Mind World itself is checked by
 * `VisionaryDreamwalkerClientGameTest`. `-Ponly=visionary`.
 */
class VisionaryDreamwalkerGameTests {

    /** A villager in a hypnotic sleep dreams; an awake one does not. */
    @GameTest(maxTicks = 20, skyAccess = true)
    fun visionaryDreamersAreSleepingMinds(helper: GameTestHelper) {
        helper.floor()
        val sleeper = helper.spawn(EntityTypes.VILLAGER, BlockPos(2, 1, 2)).also { it.isNoAi = true }
        val awake = helper.spawn(EntityTypes.VILLAGER, BlockPos(6, 1, 2)).also { it.isNoAi = true }
        Slumber.fallAsleep(sleeper)
        helper.runAfterDelay(2) {
            val dreams = MindWorld.dreamersNear(helper.level, sleeper.x, sleeper.z, 16.0)
            helper.assertTrue(sleeper in dreams, "сплячий житель не сниться")
            helper.assertTrue(awake !in dreams, "неспляче сниться")
            Slumber.wake(sleeper)
            helper.succeed()
        }
    }

    /** From the last dream the next is at most 500 blocks away. */
    @GameTest(maxTicks = 5)
    fun visionaryDreamReachIsFiveHundred(helper: GameTestHelper) {
        val anchor = Vec3(0.0, 130.0, 0.0)
        helper.assertTrue(!DreamTraversal.beyondReach(anchor, Vec3(300.0, 130.0, 399.0), 500.0), "сон за 499 бл. недосяжний")
        helper.assertTrue(DreamTraversal.beyondReach(anchor, Vec3(301.0, 130.0, 400.0), 500.0), "сон за 501 бл. досяжний")
        helper.succeed()
    }
}
