package me.vangoo.mysteries.gametest

import com.mojang.serialization.JsonOps
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.pathways.visionary.Alterations
import me.vangoo.mysteries.pathways.visionary.Alterations.Kind
import me.vangoo.mysteries.pathways.visionary.Slumber
import net.minecraft.core.GlobalPos
import net.minecraft.server.level.ServerPlayer
import me.vangoo.mysteries.pathways.visionary.abilities.DreamTraversal
import me.vangoo.mysteries.world.MindWorld
import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.core.BlockPos
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.phys.Vec3

/**
 * The Dreamwalker's rules (Visionary plan, §4, §6.14–6.16): who dreams, the 500-block reach between dreams, and what an
 * Alteration leaves in a mind (planted here directly: the cast needs the Mind World). The game-test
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

    /** Affection: the altered player's blow at the Dreamwalker does not land; anyone else's does. */
    @GameTest(maxTicks = 20, skyAccess = true)
    fun visionaryAffectionStaysTheHand(helper: GameTestHelper) = pair(helper) { walker, target ->
        Alterations.plant(target, Kind.AFFECTION, walker.uuid)
        val before = walker.health
        walker.hurtServer(helper.level, helper.level.damageSources().playerAttack(target), 4f)
        helper.assertTrue(walker.health == before, "закоханий поранив Сновиду: ${walker.health} з $before")
        target.hurtServer(helper.level, helper.level.damageSources().playerAttack(walker), 4f)
        helper.assertTrue(target.health < target.maxHealth, "Сновиду теж не можна поранити")
    }

    /** Habit: the blow slips and a charge goes; a blow taken buckles the legs and takes another. */
    @GameTest(maxTicks = 100, skyAccess = true)
    fun visionaryHabitTremblesAndBuckles(helper: GameTestHelper) = pair(helper, ends = 80) { walker, target ->
        Alterations.plant(target, Kind.HABIT, walker.uuid)
        val villager = helper.spawn(EntityTypes.VILLAGER, BlockPos(2, 1, 6)).also { it.isNoAi = true }
        villager.hurtServer(helper.level, helper.level.damageSources().playerAttack(target), 4f)
        helper.assertTrue(villager.health == villager.maxHealth, "удар зі звичкою не зірвався")
        helper.assertTrue(Alterations.of(target).single().charges == Alterations.HABIT_CHARGES - 1, "заряд не витрачено")
        helper.runAfterDelay(65) {
            target.hurtServer(helper.level, helper.level.damageSources().cactus(), 1f)
            helper.assertTrue(Restraints.isRestrained(target), "ноги не підкосились")
            helper.assertTrue(Alterations.of(target).single().charges == Alterations.HABIT_CHARGES - 2, "другий заряд не витрачено")
        }
    }

    /** A villager's affection is a real gossip about the Dreamwalker, and taking the alteration out takes it too. */
    @GameTest(maxTicks = 20, skyAccess = true)
    fun visionaryAffectionIsAGossip(helper: GameTestHelper) = pair(helper) { walker, _ ->
        val villager = helper.spawn(EntityTypes.VILLAGER, BlockPos(2, 1, 6)).also { it.isNoAi = true }
        Alterations.plant(villager, Kind.AFFECTION, walker.uuid)
        helper.assertTrue(villager.getPlayerReputation(walker) > 0, "житель не прихильний")
        helper.assertTrue(Alterations.clear(villager), "видозміни не було")
        helper.assertTrue(villager.getPlayerReputation(walker) == 0, "плітка лишилась після зняття")
    }

    /** What is saved with the body comes back as it was: kind, author, end, place and charges. */
    @GameTest(maxTicks = 5)
    fun visionaryAlterationOutlivesTheSave(helper: GameTestHelper) {
        val planted = listOf(
            Alterations.Planted(Kind.DREAD, java.util.UUID.randomUUID(), 48_000L, GlobalPos(helper.level.dimension(), BlockPos(3, 64, -9)), 0),
            Alterations.Planted(Kind.HABIT, java.util.UUID.randomUUID(), 30_000L, null, 4),
        )
        val codec = Alterations.Planted.CODEC.listOf()
        val read = codec.parse(JsonOps.INSTANCE, codec.encodeStart(JsonOps.INSTANCE, planted).getOrThrow()).getOrThrow()
        helper.assertTrue(read == planted, "збережене повернулось іншим: $read")
        helper.succeed()
    }

    /** Two players on a floor; [body] arranges and checks, and the test passes [ends] ticks in. */
    private fun pair(helper: GameTestHelper, ends: Int = 5, body: (ServerPlayer, ServerPlayer) -> Unit) {
        helper.floor()
        val walker = helper.player(3, 3, "visionary-dreamwalker")
        val target = helper.player(6, 3, "visionary-dreamt")
        val done = {
            Alterations.clear(target)
            listOf(walker, target).forEach(helper.level.server.playerList::remove)
        }
        try {
            body(walker, target)
        } catch (failure: Throwable) {
            done()
            throw failure
        }
        helper.runAfterDelay(ends.toLong()) {
            done()
            helper.succeed()
        }
    }
}
