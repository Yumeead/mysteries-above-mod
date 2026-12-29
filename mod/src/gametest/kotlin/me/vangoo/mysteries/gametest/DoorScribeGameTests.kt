package me.vangoo.mysteries.gametest

import me.vangoo.mysteries.pathways.tyrant.WindWalk
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.CastReport
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.creature.Creatures
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.payload.NotebookShape.Page
import me.vangoo.mysteries.net.payload.NotebookShape.Pattern
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.door.abilities.Record
import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.commands.arguments.EntityAnchorArgument
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.phys.Vec3

/** The Scribe (Door plan §6.10): a pattern seen, a page written, a power used once. */
class DoorScribeGameTests {

    /** Seen, written, used: the power works off the page, and there is no page after that. */
    @GameTest(maxTicks = 180, skyAccess = true)
    fun scribeWritesAPowerAndSpendsIt(helper: GameTestHelper) {
        val scribe = beyonder(helper, 4, 3, "Door", 6, "scribe-main")
        val donor = beyonder(helper, 4, 9, "Sun", 9, "scribe-donor")
        turn(scribe, donor.eyePosition)
        turn(donor, scribe.eyePosition)
        performed(helper, donor, SINGING)
        gaze(scribe, donor)
        performed(helper, scribe, RECORD)
        val page = "door_recorded_$SINGING"
        helper.assertTrue(has(scribe, page), "сторінки немає")
        helper.assertTrue(settled(scribe, RECORD), "запис нічого не коштував")
        helper.assertTrue(cast(scribe, RECORD).failed, "один візерунок записано двічі")
        helper.runAfterDelay(30) {
            AbilityServices.selection.select(scribe.uuid, AbilityIdentity.of(page))
            performed(helper, scribe, page)
            helper.assertTrue(has(scribe, page) && !settled(scribe, page), "сила вийшла раніше, ніж згорів аркуш")
        }
        // The song itself is four seconds long, and its page burns with the last note.
        helper.runAfterDelay(30L + Page.RELEASE + 95) {
            helper.assertTrue(settled(scribe, page), "сторінка згоріла, а сила не спрацювала")
            helper.assertTrue(!has(scribe, page), "витрачена сторінка лишилась")
            helper.assertTrue(AbilityServices.selection.of(scribe.uuid)?.id == RECORD, "у руці лишилась згоріла сторінка")
            done(helper, scribe, donor)
        }
    }

    /** Too late, not looking, or behind one's back: no page, and nothing spent. */
    @GameTest(maxTicks = 200, skyAccess = true)
    fun scribeMissesAPatternForFree(helper: GameTestHelper) {
        val scribe = beyonder(helper, 4, 3, "Door", 6, "scribe-late")
        val donor = beyonder(helper, 4, 9, "Sun", 9, "scribe-singer")
        turn(donor, scribe.eyePosition)
        turn(scribe, donor.eyePosition)
        performed(helper, donor, SINGING)
        turn(scribe, scribe.eyePosition.add(5.0, 0.0, 0.0))
        helper.assertTrue(cast(scribe, RECORD).failed, "записано, не глянувши")
        helper.runAfterDelay(Pattern.TICKS + 40L) {
            gaze(scribe, donor)
            helper.assertTrue(cast(scribe, RECORD).failed, "записано розсипаний візерунок")
            // With one's back to it there was never a pattern to see.
            turn(scribe, scribe.eyePosition.add(0.0, 0.0, -5.0))
            performed(helper, donor, SINGING)
            gaze(scribe, donor)
            helper.assertTrue(cast(scribe, RECORD).failed, "побачено спиною")
            helper.assertTrue(!settled(scribe, RECORD), "промах коштував духовності")
            done(helper, scribe, donor)
        }
    }

    /** The seventh simple page pushes out the first, and the hard ones have places of their own. */
    @GameTest(maxTicks = 60, skyAccess = true)
    fun scribeNotebookDropsItsOldestPage(helper: GameTestHelper) {
        val scribe = beyonder(helper, 4, 3, "Door", 6, "scribe-full")
        val donor = beyonder(helper, 4, 9, "Sun", 9, "scribe-choir")
        val mine = AbilityServices.beyonders.of(scribe.uuid)!!
        val simple = listOf("fool_air_bullet", "tyrant_wrath", "fool_burning", "sun_halo", "sun_sunshine", "tyrant_water_control")
        val hard = listOf("door_blink", "tyrant_lightning_strike")
        for (power in simple + hard) check(mine.grantOffPathway(Record.page(AbilityIdentity.of("door_recorded_$power"))!!)) { power }
        turn(donor, scribe.eyePosition)
        turn(scribe, donor.eyePosition)
        performed(helper, donor, SINGING)
        gaze(scribe, donor)
        performed(helper, scribe, RECORD)
        helper.assertTrue(has(scribe, "door_recorded_$SINGING"), "нової сторінки немає")
        helper.assertTrue(!has(scribe, "door_recorded_${simple[0]}"), "найстаріша сторінка не випала")
        helper.assertTrue((simple.drop(1) + hard).all { has(scribe, "door_recorded_$it") }, "випало зайве")
        done(helper, scribe, donor)
    }

    /** Bound between the tearing of the page and the power, the Scribe keeps the page. */
    @GameTest(maxTicks = 60, skyAccess = true)
    fun scribeKeepsAPageThatDidNotCome(helper: GameTestHelper) {
        val scribe = beyonder(helper, 4, 3, "Door", 6, "scribe-bound")
        val page = "door_recorded_tyrant_wrath"
        AbilityServices.beyonders.of(scribe.uuid)!!.grantOffPathway(Record.page(AbilityIdentity.of(page))!!)
        performed(helper, scribe, page)
        Restraints.hold(scribe, 100)
        helper.runAfterDelay(Page.RELEASE + 6L) {
            helper.assertTrue(has(scribe, page), "сторінка згоріла без сили")
            helper.assertTrue(!settled(scribe, page), "сила, що не вийшла, коштувала")
            Restraints.release(scribe)
            performed(helper, scribe, page)
        }
        helper.runAfterDelay(2 * Page.RELEASE + 16L) {
            helper.assertTrue(!has(scribe, page), "друга спроба не спрацювала")
            done(helper, scribe)
        }
    }

    /** A power that is kept up keeps its page open, to be stopped by a second word; and then the page burns. */
    @GameTest(maxTicks = 80, skyAccess = true)
    fun scribePageOfAKeptPowerIsStoppedByHand(helper: GameTestHelper) {
        val scribe = beyonder(helper, 4, 3, "Door", 6, "scribe-halo")
        val page = "door_recorded_sun_halo"
        AbilityServices.beyonders.of(scribe.uuid)!!.grantOffPathway(Record.page(AbilityIdentity.of(page))!!)
        performed(helper, scribe, page)
        helper.runAfterDelay(Page.RELEASE + 10L) {
            helper.assertTrue(has(scribe, page) && AbilityServices.scheduling.isRunning(scribe.uuid, AbilityIdentity.of(page)), "тривала сила не триває")
            helper.assertTrue(!Record.isPage(AbilityServices.beyonders.of(scribe.uuid)!!.abilityBy(AbilityIdentity.of(page))!!), "розпочату сторінку збережено на потім")
            cast(scribe, page)
            helper.assertTrue(!has(scribe, page), "зупинена сила лишила сторінку")
            done(helper, scribe)
        }
    }

    /** The page is worth what its owner was worth, whoever reads it: also in the part of the power that comes later. */
    @GameTest(maxTicks = 120, skyAccess = true)
    fun scribePageIsAsStrongAsItsOwnerWas(helper: GameTestHelper) {
        val scribe = beyonder(helper, 4, 3, "Door", 5, "scribe-strong")
        val mine = AbilityServices.beyonders.of(scribe.uuid)!!
        mine.grantOffPathway(Record.page(AbilityIdentity.of("door_recorded_visionary_appeasement@7"))!!)
        mine.increaseSanityLoss(50)
        val before = mine.sanityLoss.scale
        turn(scribe, scribe.eyePosition.add(0.0, 0.0, -5.0))
        performed(helper, scribe, "door_recorded_visionary_appeasement")
        helper.runAfterDelay(Page.RELEASE + 50L) {
            // 10 x 1.3 of a Seq. 7; the Scribe's own Seq. 5 would have made it 16.
            helper.assertTrue(before - mine.sanityLoss.scale == 13, "копія повернула ${before - mine.sanityLoss.scale} глузду, а не 13")
            done(helper, scribe)
        }
    }

    /** A hard power whose numbers do not grow with the Sequence is weaker off a page all the same. */
    @GameTest(maxTicks = 80, skyAccess = true)
    fun scribeHardPageIsWeakerThanThePower(helper: GameTestHelper) {
        val scribe = beyonder(helper, 4, 3, "Door", 6, "scribe-runner")
        val sailor = beyonder(helper, 4, 9, "Tyrant", 6, "scribe-sailor")
        AbilityServices.beyonders.of(scribe.uuid)!!.grantOffPathway(Record.page(AbilityIdentity.of("door_recorded_tyrant_wind_flight@6"))!!)
        performed(helper, sailor, "tyrant_wind_flight")
        performed(helper, scribe, "door_recorded_tyrant_wind_flight")
        helper.runAfterDelay(Page.RELEASE + 10L) {
            val (own, copy) = listOf(sailor, scribe).map { WindWalk.of(it).left }
            helper.assertTrue(own > 600 && copy in own / 3..own * 4 / 5, "вітру у власника й у копії: $own, $copy")
            done(helper, scribe, sailor)
        }
    }

    /** The same power from a stronger hand is written over the weak page; from a weaker one it is not written at all. */
    @GameTest(maxTicks = 60, skyAccess = true)
    fun scribeWritesABetterPageOverAWorse(helper: GameTestHelper) {
        val scribe = beyonder(helper, 4, 3, "Door", 6, "scribe-again")
        val donor = beyonder(helper, 4, 9, "Sun", 7, "scribe-better")
        val mine = AbilityServices.beyonders.of(scribe.uuid)!!
        fun pages() = Record.pagesOf(mine.abilities)
        fun shown() {
            turn(donor, scribe.eyePosition)
            turn(scribe, donor.eyePosition)
            // The first song is still in the air.
            AbilityServices.scheduling.stopAll(donor.uuid)
            performed(helper, donor, SINGING)
            gaze(scribe, donor)
        }
        mine.grantOffPathway(Record.page(AbilityIdentity.of("door_recorded_$SINGING@9"))!!)
        shown()
        performed(helper, scribe, RECORD)
        helper.assertTrue(pages() == listOf("door_recorded_$SINGING@7"), "сильніший запис не замінив слабшого: ${pages()}")
        shown()
        helper.assertTrue(cast(scribe, RECORD).failed, "такий самий запис зроблено вдруге")
        done(helper, scribe, donor)
    }

    /** Alone in the world, a Scribe learns from wild Beyonders. */
    @GameTest(maxTicks = 400, skyAccess = true, padding = 48)
    fun scribeWritesAWildBeyondersTechnique(helper: GameTestHelper) {
        val scribe = beyonder(helper, 4, 3, "Door", 6, "scribe-alone")
        val at = helper.at(4, 10)
        fun roll(): Mob = Creatures.spawn(helper.level, Creatures.creatureKey(modId("wild_beyonder")), at)!!
        var wild = roll()
        // The two pathways whose every technique is a player's power, and a Sequence that does not dread a Scribe.
        var tries = 0
        while (wild.getAttached(Creatures.PERSONA)!!.let { it.sequence != 7 || it.pathway !in setOf("Sun", "Tyrant") } && tries++ < 400) {
            wild.discard()
            wild = roll()
        }
        // An equal is left alone until they strike.
        helper.runAfterDelay(3) { wild.hurtServer(helper.level, helper.level.damageSources().playerAttack(scribe), 1f) }
        var written = false
        for (t in 5L..380L step 2) helper.runAfterDelay(t) {
            if (written) return@runAfterDelay
            scribe.health = scribe.maxHealth
            wild.health = wild.maxHealth
            gaze(scribe, wild)
            if (cast(scribe, RECORD).failed) return@runAfterDelay
            val pages = AbilityServices.beyonders.of(scribe.uuid)!!.abilities.filter(Record::isPage)
            // A blot: the next technique, then.
            if (pages.isEmpty()) return@runAfterDelay
            written = true
            val pathway = wild.getAttached(Creatures.PERSONA)!!.pathway!!.lowercase()
            helper.assertTrue(pages.size == 1 && pages.single().identity.id.startsWith("door_recorded_${pathway}_"), "записано не те: $pages")
            wild.discard()
            done(helper, scribe)
        }
    }

    // ── The scene ────────────────────────────────────────────────────────────────

    private fun beyonder(helper: GameTestHelper, x: Int, z: Int, pathway: String, sequence: Int, name: String): ServerPlayer {
        helper.floor()
        return helper.player(x, z, name).also { Ascension.bestow(it, ModPathways.byName(pathway)!!, Sequence(sequence)) }
    }

    private fun gaze(scribe: ServerPlayer, body: LivingEntity) = turn(scribe, Pattern.spot(body.position(), body.bbHeight.toDouble(), scribe.eyePosition))

    private fun turn(player: ServerPlayer, at: Vec3) {
        player.lookAt(EntityAnchorArgument.Anchor.EYES, at)
        player.yHeadRot = player.yRot
        player.yHeadRotO = player.yRot
        player.xRotO = player.xRot
        player.yRotO = player.yRot
    }

    private fun has(player: ServerPlayer, ability: String) = AbilityServices.beyonders.of(player.uuid)!!.abilityBy(AbilityIdentity.of(ability)) != null

    private fun settled(player: ServerPlayer, ability: String) = AbilityServices.cooldowns.isOnCooldown(player.uuid, AbilityIdentity.of(ability))

    private fun cast(player: ServerPlayer, ability: String): CastReport {
        AbilityServices.cooldowns.forget(player.uuid)
        AbilityServices.beyonders.of(player.uuid)!!.let { it.setSpirituality(Spirituality.full(it.maxSpirituality)) }
        return AbilityRequests.cast(player, AbilityIdentity.of(ability))
    }

    private val CastReport.failed get() = this is CastReport.Performed && outcome is AbilityOutcome.Failed

    private fun performed(helper: GameTestHelper, player: ServerPlayer, ability: String) {
        val report = cast(player, ability)
        helper.assertTrue(report is CastReport.Performed && !report.failed, "каст $ability не вдався: $report")
    }

    private fun done(helper: GameTestHelper, vararg players: ServerPlayer) {
        for (player in players) {
            Ascension.forget(player)
            helper.level.server.playerList.remove(player)
        }
        helper.succeed()
    }

    private companion object {
        const val RECORD = "door_record"
        const val SINGING = "sun_singing"
    }
}
