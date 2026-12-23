package me.vangoo.mysteries.gametest

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.Ability
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.SelectiveVisibility
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.visionary.Psyche
import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.commands.arguments.EntityAnchorArgument
import net.minecraft.core.BlockPos
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.level.block.Blocks

/**
 * The Hypnotist's rules (Visionary plan, §6.10–6.13), cast for real through the request a key press sends: hypnosis puts a
 * villager to sleep where it stands and a blow wakes it, Battle Hypnotism turns a zombie on its own kind and keeps a
 * player's hand off the caster, the invisibility falls when a block breaks beside someone, and the scale softens a blow of
 * the body but not of fire. `-Ponly=visionary`.
 */
class VisionaryHypnotistGameTests {

    /** Three seconds on the watch, and the villager lies down asleep with no bed; a blow wakes it and frees it. */
    @GameTest(maxTicks = 140, skyAccess = true)
    fun visionaryHypnosisSleepsAndWakes(helper: GameTestHelper) = scene(helper, ends = 110) { caster, _ ->
        val villager = helper.spawn(EntityTypes.VILLAGER, BlockPos(4, 1, 6)).also { it.isNoAi = true }
        look(caster, villager)
        mode(caster, "visionary_psychic_cue", "sleep")
        cast(caster, "visionary_psychic_cue")
        helper.runAfterDelay(80) {
            helper.assertTrue(villager.isSleeping, "житель не заснув")
            helper.assertTrue(villager.y == helper.absolutePos(BlockPos(4, 1, 6)).y.toDouble(), "сплячий висить у повітрі: ${villager.y}")
            helper.assertTrue(Restraints.isRestrained(villager), "сплячий не скутий")
            villager.hurtServer(helper.level, helper.level.damageSources().playerAttack(caster), 1f)
        }
        helper.runAfterDelay(95) {
            helper.assertTrue(!villager.isSleeping, "удар не розбудив")
            helper.assertTrue(!Restraints.isRestrained(villager) && !Psyche.has(villager, Psyche.Mark.CUE), "прокинутий досі під гіпнозом")
        }
    }

    /** Friends as foes: the zombie goes for the other zombie, not for the caster. */
    @GameTest(maxTicks = 80, skyAccess = true)
    fun visionaryBattleHypnotismTurnsTheMob(helper: GameTestHelper) = scene(helper) { caster, _ ->
        val zombie = helper.spawn(EntityTypes.ZOMBIE, BlockPos(4, 1, 7)).also { it.isNoAi = true; it.setPersistenceRequired() }
        val kin = helper.spawn(EntityTypes.ZOMBIE, BlockPos(6, 1, 7)).also { it.isNoAi = true; it.setPersistenceRequired() }
        look(caster, zombie)
        mode(caster, "visionary_battle_hypnotism", "turn")
        cast(caster, "visionary_battle_hypnotism")
        helper.runAfterDelay(30) {
            helper.assertTrue(Psyche.has(zombie, Psyche.Mark.TRANCE), "зомбі не загіпнотизований")
            helper.assertTrue(zombie.target === kin, "зомбі цілить у ${zombie.target?.name?.string}, а не в свого")
        }
    }

    /** Avoid: the player's blow at the caster does not land, and their client is told to keep away from the caster. */
    @GameTest(maxTicks = 80, skyAccess = true)
    fun visionaryBattleHypnotismAvoid(helper: GameTestHelper) = scene(helper) { caster, victim ->
        look(caster, victim)
        cast(caster, "visionary_battle_hypnotism")
        helper.runAfterDelay(25) {
            helper.assertTrue(victim.getAttached(Psyche.SWAY)?.kind == Psyche.Sway.Kind.AVOID, "гравця не відвернуто від кастера")
            val before = caster.health
            caster.hurtServer(helper.level, helper.level.damageSources().playerAttack(victim), 4f)
            helper.assertTrue(caster.health == before, "удар пройшов: ${caster.health} з $before")
        }
    }

    /** A block broken beside someone is noticed: the invisibility falls. */
    @GameTest(maxTicks = 60, skyAccess = true)
    fun visionaryInvisibilityFallsOnABrokenBlock(helper: GameTestHelper) = scene(helper) { caster, watcher ->
        val block = BlockPos(6, 1, 3)
        helper.setBlock(block, Blocks.STONE)
        cast(caster, "visionary_psychological_invisibility")
        helper.runAfterDelay(10) {
            helper.assertTrue(SelectiveVisibility.inBlindSpot(caster, 10), "кастер не сховався")
            caster.gameMode.destroyBlock(helper.absolutePos(block))
        }
        helper.runAfterDelay(20) {
            helper.assertTrue(!SelectiveVisibility.inBlindSpot(caster, 10), "невидимість не спала біля ${watcher.name.string}")
        }
    }

    /** The scale takes a third off a blow of the body (a cactus: it does not scale with difficulty), and nothing off fire. */
    @GameTest(maxTicks = 60, skyAccess = true)
    fun visionaryDragonScaleSoftensTheBody(helper: GameTestHelper) = scene(helper) { caster, _ ->
        helper.runAfterDelay(5) {
            val beyonder = AbilityServices.beyonders.of(caster.uuid)!!
            beyonder.setSpirituality(Spirituality.full(beyonder.maxSpirituality))
            caster.health = caster.maxHealth
            caster.hurtServer(helper.level, helper.level.damageSources().cactus(), 10f)
            helper.assertTrue(caster.health == caster.maxHealth - 7f, "луска не пом'якшила удар: ${caster.health} з ${caster.maxHealth}, духовність ${AbilityServices.beyonders.of(caster.uuid)?.spirituality}")
            caster.health = caster.maxHealth
            caster.invulnerableTime = 0
            caster.hurtServer(helper.level, helper.level.damageSources().inFire(), 4f)
            helper.assertTrue(caster.health == caster.maxHealth - 4f, "луска пом'якшила вогонь: ${caster.health}")
        }
    }

    /** At the middle of the body: that is where a gaze is said to rest ([me.vangoo.mysteries.pathways.visionary.looksAt]). */
    private fun look(who: Entity, at: Entity) = who.lookAt(EntityAnchorArgument.Anchor.EYES, at.boundingBox.center)

    private fun mode(player: ServerPlayer, identity: String, mode: String) {
        val beyonder = AbilityServices.beyonders.of(player.uuid) ?: error("Гравець не Потойбічний")
        val ability = beyonder.abilities.first { it.identity.id == identity } as Ability
        check(AbilityServices.modes.select(player.uuid, ability, beyonder.sequence, mode)) { "Режиму $mode немає" }
    }

    /** The request a key press sends, with a full tank and no cooldown in the way. */
    private fun cast(player: ServerPlayer, identity: String) {
        val beyonder = AbilityServices.beyonders.of(player.uuid) ?: error("Гравець не Потойбічний")
        AbilityServices.cooldowns.forget(player.uuid)
        beyonder.setSpirituality(Spirituality.full(beyonder.maxSpirituality))
        AbilityRequests.cast(player, AbilityIdentity.of(identity))
    }

    /** A Hypnotist and a mortal player; [body] arranges and checks, and the test passes [ends] ticks in. */
    private fun scene(helper: GameTestHelper, ends: Int = 55, body: (ServerPlayer, ServerPlayer) -> Unit) {
        helper.floor()
        val caster = helper.player(4, 3, "visionary-hypnotist")
        // Beside the caster, not on the line to whatever the caster looks at.
        val other = helper.player(7, 3, "visionary-subject")
        Ascension.bestow(caster, ModPathways.byName("Visionary")!!, Sequence(6))
        val done = {
            for (player in listOf(caster, other)) {
                Ascension.forget(player)
                helper.level.server.playerList.remove(player)
            }
        }
        try {
            body(caster, other)
        } catch (failure: Throwable) {
            done()
            throw failure
        }
        // ponytail: a check that fails later ends the test before this runs, and its players stay; fine for a red run.
        helper.runAfterDelay(ends.toLong()) {
            done()
            helper.succeed()
        }
    }
}
