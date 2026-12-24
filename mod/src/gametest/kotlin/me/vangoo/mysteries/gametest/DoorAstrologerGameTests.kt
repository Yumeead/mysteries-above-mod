package me.vangoo.mysteries.gametest

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.Ability
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.CastReport
import me.vangoo.mysteries.ability.Disguise
import me.vangoo.mysteries.ability.ToggleablePassiveAbility
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Ball
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.common.DangerSense
import me.vangoo.mysteries.pathways.door.Passages
import me.vangoo.mysteries.pathways.door.abilities.AntiDivination
import me.vangoo.mysteries.pathways.door.abilities.DivinationArts
import me.vangoo.mysteries.pathways.fool.Faces
import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.commands.arguments.EntityAnchorArgument
import net.minecraft.core.BlockPos
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.gameevent.GameEvent
import net.minecraft.world.phys.Vec3

/** The Astrologer (Door plan §6.6–6.9): the crystal ball, the scars of passages, the hiding and the doors that warn. */
class DoorAstrologerGameTests {

    // ── The ball ─────────────────────────────────────────────────────────────────

    /** The question is asked with the eyes: no star held, no answer, and nothing spent. */
    @GameTest(maxTicks = 160, skyAccess = true)
    fun doorBallAnswersTheStarLookedAt(helper: GameTestHelper) {
        val player = astrologer(helper)
        val friend = helper.player(4, 10, "door-friend")
        turn(player, friend.eyePosition)
        helper.assertTrue(cast(player, BALL, DivinationArts.STAR).failed, "куля зібралась без друзи")
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack(Items.AMETHYST_CLUSTER))
        helper.runAfterDelay(25) {
            helper.assertTrue(Faces.seenBy(player).any { it.first.id == friend.uuid }, "зустрічного не запам'ятали")
            performed(helper, player, BALL, DivinationArts.STAR)
        }
        // Straight up: at no star at all.
        helper.runAfterDelay(26) { player.xRot = -80f }
        helper.runAfterDelay(65) {
            helper.assertTrue(!settled(player, BALL), "куля відповіла, хоч на зорю не дивились")
            val eye = player.eyePosition
            val count = Faces.seenBy(player).count { helper.level.server.playerList.getPlayer(it.first.id) != null }.coerceAtMost(Ball.MAX_MARKS)
            turn(player, Ball.spot(eye.add(0.0, -0.12, 1.7), eye, 0, count, 40f))
        }
        helper.runAfterDelay(95) {
            helper.assertTrue(settled(player, BALL), "зоря під поглядом не відповіла")
            done(helper, player, friend)
        }
    }

    /** One body under two faces is two likenesses; the same body with the same face is not a second one. */
    @GameTest(maxTicks = 160, skyAccess = true)
    fun doorBallTellsAMaskFromTheFaceUnderIt(helper: GameTestHelper) {
        val player = astrologer(helper)
        val suspect = helper.player(4, 10, "door-suspect")
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack(Items.AMETHYST_CLUSTER))
        turn(player, suspect.eyePosition)
        performed(helper, player, BALL, DivinationArts.FACES)
        helper.runAfterDelay(60) {
            helper.assertTrue(!settled(player, BALL), "одне обличчя куля порівняла саме з собою")
            Disguise.wear(suspect, Disguise.faceOf(player))
        }
        helper.runAfterDelay(90) {
            helper.assertTrue(settled(player, BALL), "ту саму людину під личиною куля не взяла")
            Disguise.remove(suspect)
            done(helper, player, suspect)
        }
    }

    /** A stranger is held against those met before: the wrong star keeps the suspect in the ball, and the next needs only a star. */
    @GameTest(maxTicks = 260, skyAccess = true)
    fun doorBallKnowsAMaskByAMemory(helper: GameTestHelper) {
        val player = astrologer(helper)
        val suspect = helper.player(4, 10, "door-suspect")
        val friend = helper.player(6, 10, "door-friend")
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack(Items.AMETHYST_CLUSTER))
        turn(player, suspect.eyePosition)
        var met = emptyList<java.util.UUID>()
        var at = Vec3.ZERO
        fun ball() {
            performed(helper, player, BALL, DivinationArts.FACES)
            met = Faces.seenBy(player).map { it.first.id }.filter { helper.level.server.playerList.getPlayer(it) != null }.take(Ball.MAX_MARKS)
            // Where the ball hangs: before the eyes and well under the line of sight.
            at = player.eyePosition.add(0.0, -0.72, 0.0).add(player.lookAngle.multiply(1.0, 0.0, 1.0).normalize().scale(1.7))
        }
        fun star(who: ServerPlayer) = turn(player, Ball.spot(at, player.eyePosition, met.indexOf(who.uuid), met.size, 45f, ring = true))
        helper.runAfterDelay(25) {
            helper.assertTrue(Faces.seenBy(player).map { it.first.id }.containsAll(listOf(suspect.uuid, friend.uuid)), "зустрічних не запам'ятали")
            // By the time they are suspected they are masked already.
            Disguise.wear(suspect, Disguise.faceOf(player))
            ball()
        }
        helper.runAfterDelay(60) {
            helper.assertTrue(!settled(player, BALL), "куля відповіла з одного обличчя")
            star(friend)
        }
        helper.runAfterDelay(90) { helper.assertTrue(settled(player, BALL), "зірка знайомого не вийшла назустріч подобизні") }
        helper.runAfterDelay(165) {
            suspect.snapTo(helper.at(4, 0))
            turn(player, player.eyePosition.add(0.0, 0.0, 9.0))
            ball()
        }
        helper.runAfterDelay(185) { star(suspect) }
        helper.runAfterDelay(215) {
            helper.assertTrue(settled(player, BALL), "куля забула підозрюваного після хибної здогадки")
            Disguise.remove(suspect)
            done(helper, player, suspect, friend)
        }
    }

    // ── Scars ────────────────────────────────────────────────────────────────────

    /** Both ends of a passage are kept, whoever went; of one who hides from divination, nothing is. */
    @GameTest(maxTicks = 80, skyAccess = true)
    fun doorPassagesLeaveScarsUnlessHidden(helper: GameTestHelper) {
        val player = astrologer(helper, 5)
        fun mine(who: Entity) = Passages.near(helper.level, player.position(), 40.0).filter { it.who == who.uuid }
        val (from, to) = player.position() to helper.at(4, 11)
        player.teleportTo(to.x, to.y, to.z)
        val scars = mine(player)
        helper.assertTrue(scars.size == 2, "перехід лишив шрамів: ${scars.size}")
        helper.assertTrue(scars.single { !it.arrival }.at.distanceTo(from) < 0.1 && scars.single { it.arrival }.at.distanceTo(to) < 0.1, "шрами не там, де проходили")
        player.teleportTo(to.x + 0.3, to.y, to.z)
        helper.assertTrue(mine(player).size == 2, "поправка на місці лишила шрам")

        val enderman = helper.spawn(EntityTypes.ENDERMAN, BlockPos(1, 1, 1))
        helper.level.gameEvent(GameEvent.TELEPORT, helper.at(6, 1), GameEvent.Context.of(enderman))
        helper.assertTrue(mine(enderman).size == 2, "ендермен пройшов без сліду")
        enderman.discard()

        hide(player)
        player.teleportTo(from.x, from.y, from.z)
        helper.assertTrue(mine(player).size == 2, "той, хто ховається, лишив шрам")
        // A blink is a flight: it answers for itself.
        hide(player)
        turn(player, player.eyePosition.add(0.0, 0.0, 9.0))
        performed(helper, player, BLINK)
        helper.runAfterDelay(30) {
            helper.assertTrue(mine(player).size == 4, "миттєвий крок не лишив шрамів: ${mine(player).size}")
            done(helper, player)
        }
    }

    // ── Hiding ───────────────────────────────────────────────────────────────────

    /** Intuition is silent about one who hides, until they strike. */
    @GameTest(maxTicks = 40, skyAccess = true)
    fun doorHidingSilencesIntuition(helper: GameTestHelper) {
        val player = astrologer(helper)
        val foe = Ascension.let { a -> helper.player(4, 8, "door-hidden").also { a.bestow(it, ModPathways.byName("Door")!!, Sequence(7)) } }
        val beyonder = AbilityServices.beyonders.of(player.uuid)!!
        val context = AbilityServices.contexts.of(player, beyonder, beyonder.abilities.first { it.identity == INTUITION } as Ability)
        helper.assertTrue(DangerSense().fresh(context, foe), "відкритого ворога не відчуто")
        hide(foe)
        helper.assertTrue(!DangerSense().fresh(context, foe), "відчуто того, хто ховається")
        player.lastHurtByMob = foe
        helper.assertTrue(DangerSense().fresh(context, foe), "удар не видав того, хто ховався")
        done(helper, player, foe)
    }

    // ── Doors that warn ──────────────────────────────────────────────────────────

    /** Beside lava the first cast only shows the door; the second, at once, goes. */
    @GameTest(maxTicks = 80, skyAccess = true)
    fun doorBlinkIntoLavaAsksTwice(helper: GameTestHelper) {
        val player = astrologer(helper, 5)
        for (x in 2..6) for (y in 1..4) helper.setBlock(BlockPos(x, y, 12), Blocks.STONE_BRICKS)
        for (x in 3..5) helper.setBlock(BlockPos(x, 0, 11), Blocks.LAVA)
        helper.setBlock(BlockPos(4, 0, 11), Blocks.STONE)
        turn(player, player.eyePosition.add(0.0, 0.0, 9.0))
        val from = player.position()
        performed(helper, player, BLINK)
        helper.runAfterDelay(20) {
            helper.assertTrue(player.position().distanceTo(from) < 0.5, "крок у лаву стався без попередження")
            helper.assertTrue(!settled(player, BLINK), "попередження коштувало відкату")
            performed(helper, player, BLINK)
        }
        helper.runAfterDelay(50) {
            helper.assertTrue(player.position().distanceTo(from) > 4, "повторений крок не ступив")
            for (x in 3..5) helper.setBlock(BlockPos(x, 0, 11), Blocks.STONE)
            done(helper, player)
        }
    }

    /** A passage with a monster behind it does not carry its opener through. */
    @GameTest(maxTicks = 60, skyAccess = true)
    fun doorPassageWaitsWhenAFoeIsBehind(helper: GameTestHelper) {
        val player = astrologer(helper)
        for (x in 2..6) for (y in 1..4) helper.setBlock(BlockPos(x, y, 5), Blocks.STONE_BRICKS)
        val foe = helper.spawn(EntityTypes.HUSK, BlockPos(4, 1, 8)).also { it.isNoAi = true }
        val near = helper.at(4, 4)
        player.snapTo(near.x, near.y, near.z)
        turn(player, player.eyePosition.add(0.0, -0.4, 1.0))
        performed(helper, player, PASSAGE)
        helper.runAfterDelay(20) {
            helper.assertTrue(player.position().distanceTo(near) < 0.5, "двері затягли назустріч ворогові")
            foe.discard()
            performed(helper, player, PASSAGE)
        }
        helper.runAfterDelay(45) {
            helper.assertTrue(player.position().z > near.z + 1.5, "безпечний прохід не провів: ${player.position()}")
            done(helper, player)
        }
    }

    // ── The scene ────────────────────────────────────────────────────────────────

    private fun astrologer(helper: GameTestHelper, sequence: Int = 7): ServerPlayer {
        helper.floor()
        return helper.player(4, 3, "door-astrologer").also { Ascension.bestow(it, ModPathways.byName("Door")!!, Sequence(sequence)) }
    }

    private fun hide(player: ServerPlayer) {
        val shield = AbilityServices.beyonders.of(player.uuid)!!.abilities.first { it.identity == AntiDivination.IDENTITY }
        AbilityServices.passives.toggle(player, shield as ToggleablePassiveAbility)
    }

    /** Nobody ticks a mock player, and a gaze is measured from where the head was a tick ago. */
    private fun turn(player: ServerPlayer, at: Vec3) {
        player.lookAt(EntityAnchorArgument.Anchor.EYES, at)
        player.yHeadRot = player.yRot
        player.yHeadRotO = player.yRot
        player.xRotO = player.xRot
        player.yRotO = player.yRot
    }

    private fun settled(player: ServerPlayer, ability: String) = AbilityServices.cooldowns.isOnCooldown(player.uuid, AbilityIdentity.of(ability))

    private fun cast(player: ServerPlayer, ability: String, mode: String? = null): CastReport {
        val beyonder = AbilityServices.beyonders.of(player.uuid) ?: error("Гравець не Потойбічний")
        AbilityServices.cooldowns.forget(player.uuid)
        beyonder.setSpirituality(Spirituality.full(beyonder.maxSpirituality))
        val identity = AbilityIdentity.of(ability)
        if (mode != null) check(AbilityServices.modes.select(player.uuid, beyonder.abilities.first { it.identity == identity } as Ability, beyonder.sequence, mode)) { "немає режиму $mode" }
        return AbilityRequests.cast(player, identity)
    }

    private val CastReport.failed get() = this is CastReport.Performed && outcome is AbilityOutcome.Failed

    private fun performed(helper: GameTestHelper, player: ServerPlayer, ability: String, mode: String? = null) {
        val report = cast(player, ability, mode)
        helper.assertTrue(report is CastReport.Performed && !report.failed, "каст не вдався: $report")
    }

    private fun done(helper: GameTestHelper, vararg players: ServerPlayer) {
        for (player in players) {
            Ascension.forget(player)
            helper.level.server.playerList.remove(player)
        }
        helper.succeed()
    }

    private companion object {
        const val BALL = "door_divination_arts"
        const val BLINK = "door_blink"
        const val PASSAGE = "door_opening"
        val INTUITION: AbilityIdentity = AbilityIdentity.of("door_spiritual_intuition")
    }
}
