package me.vangoo.mysteries.gametest

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.Ability
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.visionary.Cues
import me.vangoo.mysteries.pathways.visionary.Psyche
import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.commands.arguments.EntityAnchorArgument
import net.minecraft.core.BlockPos
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityTypes

/**
 * The Psychiatrist's rules (Visionary plan, §6.5–6.9), cast for real through the request a key press sends: Frenzy turns
 * a mob on the nearest living thing, Awe freezes, panics and spares whoever braced for it, a cue of "I am no enemy" stops
 * a blow, and Appeasement takes a frenzy away. `-Ponly=visionary`.
 */
class VisionaryPsychiatristGameTests {

    /** A frenzied zombie goes for the villager beside it, not for the caster. */
    @GameTest(maxTicks = 80, skyAccess = true)
    fun visionaryFrenzyTurnsTheMob(helper: GameTestHelper) = scene(helper) { caster, _ ->
        // No mind of its own to pick a target meanwhile: the frenzy alone chooses.
        val zombie = helper.spawn(EntityTypes.ZOMBIE, BlockPos(4, 1, 7)).also { it.isNoAi = true; it.setPersistenceRequired() }
        val villager = helper.spawn(EntityTypes.VILLAGER, BlockPos(5, 1, 7)).also { it.isNoAi = true }
        look(caster, zombie)
        cast(caster, "visionary_surge_of_insanity")
        helper.runAfterDelay(30) {
            helper.assertTrue(Psyche.has(zombie, Psyche.Mark.FRENZY), "зомбі не в шалі")
            helper.assertTrue(zombie.target === villager, "зомбі цілить у ${zombie.target?.name?.string}, а не в жителя")
        }
    }

    /**
     * Awe on three mobs and two players: the lone zombie and the mortal player freeze, the villager and the pig run, and
     * the player who looked at the caster and crouched through the wind-up is untouched.
     */
    @GameTest(maxTicks = 80, skyAccess = true)
    fun visionaryAweFreezesAndSparesTheBraced(helper: GameTestHelper) = scene(helper) { caster, mortal ->
        val braced = helper.player(1, 4, "visionary-braced")
        try {
            val zombie = helper.spawn(EntityTypes.ZOMBIE, BlockPos(6, 1, 4)).also { it.setPersistenceRequired() }
            val villager = helper.spawn(EntityTypes.VILLAGER, BlockPos(4, 1, 1))
            val pig = helper.spawn(EntityTypes.PIG, BlockPos(2, 1, 2))
            look(mortal, caster)
            look(braced, caster)
            braced.isShiftKeyDown = true
            cast(caster, "visionary_awe")
            helper.runAfterDelay(32) {
                helper.assertTrue(Restraints.isRestrained(zombie), "самотній зомбі не завмер")
                helper.assertTrue(Restraints.isRestrained(mortal), "смертний гравець не завмер")
                helper.assertTrue(!Restraints.isRestrained(villager) && Psyche.has(villager, Psyche.Mark.AWE), "житель не тікає")
                helper.assertTrue(Psyche.has(pig, Psyche.Mark.AWE), "свиня не злякалась")
                helper.assertTrue(!Restraints.isRestrained(braced) && !Psyche.has(braced, Psyche.Mark.AWE), "підготовлений піддався")
            }
        } finally {
            helper.runAfterDelay(36) { helper.level.server.playerList.remove(braced) }
        }
    }

    /** "No pain": the first strong blow lands by half, and the other half comes due after the numbness. */
    @GameTest(maxTicks = 620, skyAccess = true)
    fun visionaryCuePutsThePainOff(helper: GameTestHelper) = scene(helper, ticks = 560) { caster, _ ->
        val villager = helper.spawn(EntityTypes.VILLAGER, BlockPos(4, 1, 7)).also { it.isNoAi = true }
        look(caster, villager)
        mode(caster, "no_pain")
        cast(caster, "visionary_psychic_cue")
        helper.runAfterDelay(15) {
            villager.hurtServer(helper.level, helper.level.damageSources().generic(), 8f)
            helper.assertTrue(villager.health == 16f, "удар не зменшено: ${villager.health}")
            helper.assertTrue(villager.getAttached(Cues.NUMB) == true, "тіло не заніміло")
        }
        helper.runAfterDelay(10L + Cues.NUMB_TICKS) { helper.assertTrue(villager.health == 16f, "біль прийшов завчасно: ${villager.health}") }
        helper.runAfterDelay(135L + Cues.NUMB_TICKS) {
            helper.assertTrue(villager.health == 12f, "відкладене не наздогнало: ${villager.health}")
            helper.assertTrue(villager.getAttached(Cues.NUMB) == null, "тіло досі заніміле")
        }
    }

    /** "Hold on": the first frenzy shatters against it and spends it. */
    @GameTest(maxTicks = 100, skyAccess = true)
    fun visionaryCueHoldsTheMind(helper: GameTestHelper) = scene(helper) { caster, patient ->
        look(caster, patient)
        mode(caster, "steady")
        cast(caster, "visionary_psychic_cue")
        helper.runAfterDelay(15) {
            helper.assertTrue(Cues.of(patient) == Cues.Cue.STEADY, "підказку не посаджено")
            cast(caster, "visionary_surge_of_insanity")
        }
        helper.runAfterDelay(45) {
            helper.assertTrue(!Psyche.has(patient, Psyche.Mark.FRENZY), "шал пройшов крізь підказку")
            helper.assertTrue(Cues.of(patient) == null, "підказка не витратилась")
        }
    }

    /** "I am your own", to a player: the first blow on the caster slips, the second lands. */
    @GameTest(maxTicks = 60, skyAccess = true)
    fun visionaryCueSpendsOnOneBlow(helper: GameTestHelper) = scene(helper) { caster, other ->
        look(caster, other)
        mode(caster, "kin")
        cast(caster, "visionary_psychic_cue")
        helper.runAfterDelay(15) {
            helper.assertTrue(Cues.of(other) == Cues.Cue.KIN, "підказку не посаджено")
            val before = caster.health
            val blow = helper.level.damageSources().playerAttack(other)
            caster.hurtServer(helper.level, blow, 4f)
            helper.assertTrue(caster.health == before, "перший удар пройшов")
            caster.hurtServer(helper.level, blow, 4f)
            helper.assertTrue(caster.health < before, "другий удар теж зірвався")
        }
    }

    /** "I am your own", to a mob: its blows on the caster do not land for as long as the cue lies there. */
    @GameTest(maxTicks = 60, skyAccess = true)
    fun visionaryCueStopsTheBlow(helper: GameTestHelper) = scene(helper) { caster, _ ->
        val zombie = helper.spawn(EntityTypes.ZOMBIE, BlockPos(4, 1, 7)).also { it.isNoAi = true; it.setPersistenceRequired() }
        look(caster, zombie)
        mode(caster, "kin")
        cast(caster, "visionary_psychic_cue")
        helper.runAfterDelay(15) {
            helper.assertTrue(Psyche.by(zombie, Psyche.Mark.CUE) == caster.uuid, "підказку не посаджено")
            val before = caster.health
            repeat(2) { caster.hurtServer(helper.level, helper.level.damageSources().mobAttack(zombie), 4f) }
            helper.assertTrue(caster.health == before, "удар пройшов: ${caster.health} з $before")
        }
    }

    /** Frenzied and bound, with nobody under the gaze, a Psychiatrist still calms themselves. */
    @GameTest(maxTicks = 80, skyAccess = true)
    fun visionaryAppeasementOnOneself(helper: GameTestHelper) = scene(helper) { caster, _ ->
        Psyche.mark(caster, Psyche.Mark.FRENZY, 400)
        Restraints.hold(caster, 200)
        caster.lookAt(EntityAnchorArgument.Anchor.EYES, caster.eyePosition.add(0.0, 10.0, 0.0))
        cast(caster, "visionary_appeasement")
        helper.runAfterDelay(50) {
            helper.assertTrue(!Psyche.has(caster, Psyche.Mark.FRENZY), "шал на собі не знято")
            Restraints.release(caster)
        }
    }

    /** Two seconds of calm take a frenzy out of a mind. */
    @GameTest(maxTicks = 80, skyAccess = true)
    fun visionaryAppeasementCures(helper: GameTestHelper) = scene(helper) { caster, patient ->
        Psyche.mark(patient, Psyche.Mark.FRENZY, 400)
        look(caster, patient)
        cast(caster, "visionary_appeasement")
        helper.runAfterDelay(50) { helper.assertTrue(!Psyche.has(patient, Psyche.Mark.FRENZY), "шал не знято") }
    }

    /** At the middle of the body: that is where a gaze is said to rest ([me.vangoo.mysteries.pathways.visionary.looksAt]). */
    private fun look(who: Entity, at: Entity) = who.lookAt(EntityAnchorArgument.Anchor.EYES, at.boundingBox.center)

    private fun mode(player: ServerPlayer, mode: String) {
        val beyonder = AbilityServices.beyonders.of(player.uuid) ?: error("Гравець не Потойбічний")
        val cue = beyonder.abilities.first { it.identity.id == "visionary_psychic_cue" } as Ability
        AbilityServices.modes.select(player.uuid, cue, beyonder.sequence, mode)
    }

    /** The request a key press sends, with a full tank and no cooldown in the way. */
    private fun cast(player: ServerPlayer, identity: String) {
        val beyonder = AbilityServices.beyonders.of(player.uuid) ?: error("Гравець не Потойбічний")
        AbilityServices.cooldowns.forget(player.uuid)
        beyonder.setSpirituality(Spirituality.full(beyonder.maxSpirituality))
        AbilityRequests.cast(player, AbilityIdentity.of(identity))
    }

    /** A Psychiatrist and a mortal player; [body] arranges and checks, and the test passes once its checks have run. */
    private fun scene(helper: GameTestHelper, ticks: Int = 55, body: (ServerPlayer, ServerPlayer) -> Unit) {
        helper.floor()
        val caster = helper.player(4, 3, "visionary-psychiatrist")
        // Beside the caster, not on the line to whatever the caster looks at.
        val other = helper.player(7, 3, "visionary-patient")
        Ascension.bestow(caster, ModPathways.byName("Visionary")!!, Sequence(7))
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
        // Every check above is scheduled; the last of them runs before this.
        helper.runAfterDelay(ticks.toLong()) {
            done()
            helper.succeed()
        }
    }
}
