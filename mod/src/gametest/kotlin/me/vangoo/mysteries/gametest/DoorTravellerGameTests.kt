package me.vangoo.mysteries.gametest

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.RgbColor
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.CastReport
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.net.payload.ProhibitionSign
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.justiciar.Prohibitions
import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.commands.arguments.EntityAnchorArgument
import net.minecraft.core.BlockPos
import net.minecraft.core.GlobalPos
import net.minecraft.core.component.DataComponents
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.projectile.arrow.AbstractArrow
import net.minecraft.world.entity.projectile.arrow.Arrow
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.LodestoneTracker
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.Optional
import java.util.UUID

/** The Traveller (Door plan, phase 6): three steps in a fight, doors to a place, the chase, the glass, and the long hand. */
class DoorTravellerGameTests {

    // ── Instant Step ─────────────────────────────────────────────────────────────

    /** Three steps are at hand, the fourth has to wait, and the first is back on its own. */
    @GameTest(maxTicks = 260, skyAccess = true)
    fun travellerHasThreeSteps(helper: GameTestHelper) {
        val player = traveller(helper)
        for ((i, z) in listOf(9, 4, 9).withIndex()) helper.runAfterDelay(1L + i * 16) {
            look(helper, player, BlockPos(4, 1, z))
            performed(helper, player, BLINK)
            if (i == 0) helper.assertTrue(cast(player, BLINK).failed, "другий крок вдався посеред першого")
            helper.assertTrue(resting(player) == (i == 2), "після ${i + 1} кроку відкат: ${resting(player)}")
        }
        helper.runAfterDelay(49) {
            val from = player.position()
            val report = cast(player, BLINK)
            helper.assertTrue(report !is CastReport.Performed || report.failed, "четвертий крок вдався: $report")
            helper.assertTrue(player.position() == from, "четвертий крок поніс")
        }
        helper.runAfterDelay(175) {
            look(helper, player, BlockPos(4, 1, 5))
            performed(helper, player, BLINK)
            helper.assertTrue(resting(player), "повернувся більш ніж один крок")
        }
        helper.runAfterDelay(200) { done(helper, player) }
    }

    /** A step at somebody comes out behind their back; with a wall there, beside it. */
    @GameTest(maxTicks = 80, skyAccess = true)
    fun travellerStepsBehindABack(helper: GameTestHelper) {
        val player = traveller(helper)
        val husk = husk(helper, 4, 9, yaw = 180f)
        player.lookAt(EntityAnchorArgument.Anchor.EYES, husk.boundingBox.center)
        performed(helper, player, BLINK)
        helper.runAfterDelay(20) {
            val off = player.position().subtract(husk.position())
            helper.assertTrue(off.z in 1.0..2.5 && kotlin.math.abs(off.x) < 0.3, "не за спиною: $off")
            for (x in 1..7) for (y in 1..3) helper.setBlock(x, y, 10, Blocks.STONE)
            player.teleportTo(helper.at(4, 3).x, helper.at(4, 3).y, helper.at(4, 3).z)
            player.lookAt(EntityAnchorArgument.Anchor.EYES, husk.boundingBox.center)
            performed(helper, player, BLINK)
        }
        helper.runAfterDelay(42) {
            val off = player.position().subtract(husk.position())
            helper.assertTrue(off.length() < 2.6 && helper.level.noCollision(player), "крок до того, хто при стіні: $off")
            husk.discard()
            done(helper, player)
        }
    }

    // ── Doors to a place ─────────────────────────────────────────────────────────

    /** The door to a lodestone carries nobody until they walk in; whoever walks in behind comes too, and pays nothing. */
    @GameTest(maxTicks = 120, skyAccess = true)
    fun travellerDoorTakesWhoFollows(helper: GameTestHelper) {
        val player = traveller(helper)
        val friend = helper.player(1, 3, "door-friend")
        val stone = helper.absolutePos(BlockPos(4, 0, 14))
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack(Items.COMPASS).also {
            it.set(DataComponents.LODESTONE_TRACKER, LodestoneTracker(Optional.of(GlobalPos.of(helper.level.dimension(), stone)), true))
        })
        look(helper, player, BlockPos(7, 2, 3))
        player.isShiftKeyDown = true
        val from = player.position()
        performed(helper, player, DOOR)
        player.isShiftKeyDown = false
        val door = from.add(1.6, 0.0, 0.0)
        val landing = Vec3.atBottomCenterOf(stone.above())
        helper.runAfterDelay(10) {
            helper.assertTrue(player.position() == from, "каст переніс сам")
            helper.assertTrue(!resting(player, DOOR), "заплачено ще до порога")
        }
        helper.runAfterDelay(30) { player.setPos(door) }
        helper.runAfterDelay(34) {
            helper.assertTrue(player.position().distanceTo(landing) < 1, "двері не привели до лодестона: ${player.position().subtract(landing)}")
            helper.assertTrue(resting(player, DOOR), "увійшов і не заплатив")
            friend.setPos(door)
        }
        helper.runAfterDelay(40) {
            helper.assertTrue(friend.position().distanceTo(landing) < 1, "хто зайшов слідом, лишився")
            friend.setPos(from)
        }
        helper.runAfterDelay(98) { friend.setPos(door) }
        helper.runAfterDelay(104) {
            helper.assertTrue(friend.position().distanceTo(door) < 0.5, "двері впустили запізнілого")
            done(helper, player, friend)
        }
    }

    /** A scar left by whoever fled is a door to where they fled. Without the sight open it is only air. */
    @GameTest(maxTicks = 100, skyAccess = true)
    fun travellerChasesThroughAScar(helper: GameTestHelper) {
        val player = traveller(helper)
        val prey = helper.player(4, 6, "door-prey")
        val scar = prey.position()
        val refuge = helper.at(-4, 14)
        prey.teleportTo(refuge.x, refuge.y, refuge.z)
        performed(helper, player, SIGHT)
        player.lookAt(EntityAnchorArgument.Anchor.EYES, scar.add(0.0, 1.0, 0.0))
        performed(helper, player, DOOR)
        helper.runAfterDelay(8) { player.setPos(scar.add(0.0, 0.0, -1.5)) }
        // Whoever fled has a second of warning.
        helper.runAfterDelay(12) {
            player.setPos(scar)
            helper.assertTrue(player.position() == scar, "погоня пустила без попередження")
        }
        helper.runAfterDelay(17) { helper.assertTrue(player.position() == scar, "погоня пустила зарано") }
        helper.runAfterDelay(26) {
            helper.assertTrue(player.position().distanceTo(refuge) < 1.5, "погоня привела не туди: ${player.position().subtract(refuge)}")
            done(helper, player, prey)
        }
    }

    // ── The glass ────────────────────────────────────────────────────────────────

    /** Barred from every other place, the Traveller is a reflection: missiles pass, a fist does not, and their own blow ends it. */
    @GameTest(maxTicks = 80, skyAccess = true)
    fun travellerHidesBehindGlass(helper: GameTestHelper) {
        val player = traveller(helper)
        val law = Prohibitions.Law(
            helper.level, player.position(), 6.0, ProhibitionSign.TELEPORTATION, UUID.randomUUID(), RgbColor.of(235, 195, 142),
            helper.level.server.tickCount + 200L,
        )
        Prohibitions.proclaim(law)
        val far = husk(helper, 4, 12, yaw = 180f)
        val near = husk(helper, 4, 5, yaw = 180f)
        far.target = player
        performed(helper, player, DOOR)
        val arrow = Arrow(helper.level, player.x, player.y + 1, player.z + 2, ItemStack(Items.ARROW), null)
        val sources = helper.level.damageSources()
        helper.assertTrue(far.target == null, "істота здалеку не загубила мандрівника")
        far.target = player
        helper.assertTrue(far.target == null, "істота здалеку одразу знайшла його")
        val whole = player.health
        player.hurtServer(helper.level, sources.arrow(arrow, far), 4f)
        helper.assertTrue(player.health == whole, "стріла влучила у відбиток")
        player.hurtServer(helper.level, sources.mobAttack(near), 4f)
        helper.assertTrue(player.health < whole, "удар зблизька не дістав")
        near.hurtServer(helper.level, sources.playerAttack(player), 1f)
        far.target = player
        helper.assertTrue(far.target === player, "власний удар не вивів зі скла")
        player.invulnerableTime = 0
        val hurt = player.health
        player.hurtServer(helper.level, sources.arrow(arrow, far), 6f)
        helper.assertTrue(player.health < hurt, "стріла летить крізь того, хто вже вийшов")
        Prohibitions.repeal(law)
        far.discard()
        near.discard()
        done(helper, player)
    }

    // ── The invisible hand ───────────────────────────────────────────────────────

    /** An arrow in flight stops in the fingers and drops to the Traveller; crouched, they send it on as their own. */
    @GameTest(maxTicks = 100, skyAccess = true)
    fun travellerCatchesAnArrow(helper: GameTestHelper) {
        val player = traveller(helper)
        look(helper, player, BlockPos(4, 2, 12))
        val whole = player.health
        val first = arrow(helper, 4, 9)
        performed(helper, player, HAND)
        helper.assertTrue(first.deltaMovement.length() < 0.01, "стріла не спинилась")
        helper.runAfterDelay(16) {
            helper.assertTrue(first.isRemoved, "стріла не стала предметом")
            helper.assertTrue(helper.level.getEntitiesOfClass(ItemEntity::class.java, player.boundingBox.inflate(12.0)) { it.item.item == Items.ARROW }.isNotEmpty(), "стріла зникла")
            helper.assertTrue(player.health == whole, "спійману стрілу спіймав і тілом")
        }
        var second: AbstractArrow? = null
        helper.runAfterDelay(50) {
            helper.level.getEntitiesOfClass(ItemEntity::class.java, player.boundingBox.inflate(12.0)).forEach { it.discard() }
            second = arrow(helper, 4, 9)
            player.isShiftKeyDown = true
            performed(helper, player, HAND)
        }
        helper.runAfterDelay(64) {
            val sent = second!!
            helper.assertTrue(sent.owner === player, "стріла не стала своєю")
            helper.assertTrue(sent.isRemoved || sent.z > helper.at(4, 9).z + 1, "стріла не полетіла за поглядом")
            sent.discard()
            player.isShiftKeyDown = false
            done(helper, player)
        }
    }

    /** A small body comes to the hand; a big one stays, and the Traveller goes to it. */
    @GameTest(maxTicks = 80, skyAccess = true)
    fun travellerPullsOrIsPulled(helper: GameTestHelper) {
        val player = traveller(helper)
        val hen = helper.spawn(EntityTypes.CHICKEN, BlockPos(4, 1, 10))
        player.lookAt(EntityAnchorArgument.Anchor.EYES, hen.boundingBox.center)
        performed(helper, player, HAND)
        helper.runAfterDelay(30) {
            helper.assertTrue(hen.distanceTo(player) < 3, "курка не прилетіла: ${hen.distanceTo(player)}")
            hen.discard()
            val husk = husk(helper, 4, 14, yaw = 180f)
            player.lookAt(EntityAnchorArgument.Anchor.EYES, husk.boundingBox.center)
            performed(helper, player, HAND)
            helper.runAfterDelay(8) {
                // Nobody ticks this player: the push is all there is to see of it.
                helper.assertTrue(player.deltaMovement.z > 0.3, "до більшого не тягне: ${player.deltaMovement}")
                helper.assertTrue(husk.position().distanceTo(helper.at(4, 14)) < 0.5, "велике зрушило саме")
                husk.discard()
                done(helper, player)
            }
        }
    }

    // ── The scene ────────────────────────────────────────────────────────────────

    private fun traveller(helper: GameTestHelper): ServerPlayer {
        helper.floor()
        return helper.player(4, 3, "door-traveller").also { Ascension.bestow(it, ModPathways.byName("Door")!!, Sequence(5)) }
    }

    private fun husk(helper: GameTestHelper, x: Int, z: Int, yaw: Float): Mob = helper.spawn(EntityTypes.HUSK, BlockPos(x, 1, z)).also {
        it.isNoAi = true
        it.setOnGround(true)
        it.yRot = yaw
        it.yHeadRot = yaw
        it.yBodyRot = yaw
    }

    /** An arrow on its way to the Traveller, one a hand may keep. */
    private fun arrow(helper: GameTestHelper, x: Int, z: Int): AbstractArrow {
        val spot = helper.at(x, z)
        val arrow = Arrow(helper.level, spot.x, spot.y + 1.4, spot.z, ItemStack(Items.ARROW), null)
        arrow.pickup = AbstractArrow.Pickup.ALLOWED
        arrow.shoot(0.0, 0.0, -1.0, 1.2f, 0f)
        helper.level.addFreshEntity(arrow)
        return arrow
    }

    private fun look(helper: GameTestHelper, player: ServerPlayer, at: BlockPos) =
        player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(helper.absolutePos(at)))

    private fun resting(player: ServerPlayer, ability: String = BLINK) = AbilityServices.cooldowns.isOnCooldown(player.uuid, AbilityIdentity.of(ability))

    /** The cooldowns stand, unlike in the other suites: the steps are what is tested. The hand's own is let off. */
    private fun cast(player: ServerPlayer, ability: String): CastReport {
        val beyonder = AbilityServices.beyonders.of(player.uuid) ?: error("Гравець не Потойбічний")
        if (ability != BLINK) AbilityServices.cooldowns.clear(player.uuid, AbilityIdentity.of(ability))
        beyonder.setSpirituality(Spirituality.full(beyonder.maxSpirituality))
        return AbilityRequests.cast(player, AbilityIdentity.of(ability))
    }

    private val CastReport.failed get() = this is CastReport.Performed && outcome is AbilityOutcome.Failed

    private fun performed(helper: GameTestHelper, player: ServerPlayer, ability: String) {
        val report = cast(player, ability)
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
        const val BLINK = "door_blink"
        const val DOOR = "door_travellers_door"
        const val HAND = "door_invisible_hand"
        const val SIGHT = "door_spiritual_vision"
    }
}
