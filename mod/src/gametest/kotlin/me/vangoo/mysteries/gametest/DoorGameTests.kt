package me.vangoo.mysteries.gametest

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.RgbColor
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.CastReport
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.net.payload.ProhibitionSign
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.justiciar.Prohibitions
import net.fabricmc.fabric.api.event.player.AttackEntityCallback
import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.commands.arguments.EntityAnchorArgument
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.DoorBlock
import net.minecraft.world.level.block.entity.ChestBlockEntity
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf
import net.minecraft.world.phys.Vec3
import java.util.UUID

/** Door Opening on everything that is shut (Door plan §6.1): locks, bonds, webs, snow, a wall with a room behind it. */
class DoorGameTests {

    @GameTest(maxTicks = 160, skyAccess = true)
    fun doorIronDoorOpensAndShutsItself(helper: GameTestHelper) {
        val player = apprentice(helper, 9)
        val at = BlockPos(4, 1, 5)
        val door = Blocks.IRON_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.SOUTH)
        helper.setBlock(at.above(), door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER))
        helper.setBlock(at, door)
        helper.setBlock(at.above(), door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER))
        look(helper, player, at)
        performed(helper, player)
        fun open() = helper.getBlockState(at).let { it.`is`(Blocks.IRON_DOOR) && it.getValue(DoorBlock.OPEN) }
        helper.runAfterDelay(12) { helper.assertTrue(open(), "залізні двері не відчинились") }
        helper.runAfterDelay(95) { helper.assertTrue(open(), "двері зачинились зарано") }
        helper.runAfterDelay(120) {
            helper.assertTrue(!open(), "двері не зачинились самі")
            done(helper, player)
        }
    }

    @GameTest(maxTicks = 60, skyAccess = true)
    fun doorLockedChestOpensAndStaysLocked(helper: GameTestHelper) {
        val player = apprentice(helper, 9)
        val at = BlockPos(4, 1, 5)
        helper.setBlock(at, Blocks.CHEST)
        val pos = helper.absolutePos(at)
        helper.level.server.commands.performPrefixedCommand(
            helper.level.server.createCommandSourceStack().withLevel(helper.level),
            "data merge block ${pos.x} ${pos.y} ${pos.z} {lock:{items:\"minecraft:stick\"}}",
        )
        val chest = helper.level.getBlockEntity(pos) as ChestBlockEntity
        helper.assertTrue(chest.isLocked && !chest.canOpen(player), "скриня не замкнулась: сцена хибна")
        look(helper, player, at)
        performed(helper, player)
        helper.runAfterDelay(10) {
            helper.assertTrue(player.containerMenu is ChestMenu, "замкнена скриня не показала вмісту")
            helper.assertTrue(chest.isLocked && !chest.canOpen(player), "замок зник для всіх")
            done(helper, player)
        }
    }

    @GameTest(maxTicks = 80, skyAccess = true)
    fun doorBondsAreHalvedOnce(helper: GameTestHelper) {
        val player = apprentice(helper, 8)
        val binder = beyonder(helper, 7, 7, "Justiciar", 7, "door-binder")
        Restraints.hold(player, 60, binder)
        performed(helper, player)
        helper.assertTrue(cast(player).failed, "ті самі пута піддались удруге")
        helper.runAfterDelay(20) { helper.assertTrue(Restraints.isRestrained(player), "пута спали одразу, а не вдвічі швидше") }
        helper.runAfterDelay(36) {
            helper.assertTrue(!Restraints.isRestrained(player), "пута не стали коротшими")
            leave(helper, binder)
            done(helper, player)
        }
    }

    @GameTest(maxTicks = 40, skyAccess = true)
    fun doorBondsOfAStrongerHandHold(helper: GameTestHelper) {
        val player = apprentice(helper, 9)
        val binder = beyonder(helper, 7, 7, "Justiciar", 7, "door-binder")
        Restraints.hold(player, 60, binder)
        helper.assertTrue(cast(player).failed, "пута сильнішого на дві Послідовності піддались")
        Restraints.release(player)
        // A stupor is no bond: nobody's lock.
        Restraints.hold(player, 60)
        helper.assertTrue(cast(player).failed, "заціпеніння відчинилось, мов замок")
        Restraints.release(player)
        leave(helper, binder)
        done(helper, player)
    }

    @GameTest(maxTicks = 40, skyAccess = true)
    fun doorCobwebLetsGo(helper: GameTestHelper) {
        val player = apprentice(helper, 9)
        helper.setBlock(BlockPos(4, 1, 3), Blocks.COBWEB)
        helper.setBlock(BlockPos(4, 2, 3), Blocks.COBWEB)
        performed(helper, player)
        helper.assertTrue(helper.getBlockState(BlockPos(4, 1, 3)).isAir && helper.getBlockState(BlockPos(4, 2, 3)).isAir, "павутина тримає")
        done(helper, player)
    }

    @GameTest(maxTicks = 40, skyAccess = true)
    fun doorPowderSnowLetsGo(helper: GameTestHelper) {
        val player = apprentice(helper, 9)
        for (x in 3..5) for (z in 2..4) for (y in 1..2) helper.setBlock(BlockPos(x, y, z), Blocks.POWDER_SNOW)
        performed(helper, player)
        val inside = BlockPos.betweenClosed(player.boundingBox).any { helper.level.getBlockState(it).`is`(Blocks.POWDER_SNOW) }
        helper.assertTrue(!inside, "учень лишився в снігу")
        helper.assertTrue(player.y >= helper.at(4, 3).y - 0.01, "учня винесло під землю")
        done(helper, player)
    }

    /** Under a Prohibition of teleportation the passage is barred, and a lock is still a lock. */
    @GameTest(maxTicks = 60, skyAccess = true)
    fun doorProhibitionBarsThePassageOnly(helper: GameTestHelper) {
        val player = apprentice(helper, 9)
        val law = Prohibitions.Law(
            helper.level, player.position(), 6.0, ProhibitionSign.TELEPORTATION, UUID.randomUUID(), RgbColor.of(235, 195, 142),
            helper.level.server.tickCount + 100L,
        )
        for (x in 3..5) for (y in 1..3) helper.setBlock(BlockPos(x, y, 5), Blocks.STONE_BRICKS)
        Prohibitions.proclaim(law)
        look(helper, player, BlockPos(4, 2, 5))
        val from = player.position()
        helper.assertTrue(cast(player).failed, "прохід відчинився попри заборону")
        helper.setBlock(BlockPos(4, 2, 5), Blocks.IRON_TRAPDOOR.defaultBlockState())
        // A shut hatch is a thin plate at the bottom of its block.
        player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atBottomCenterOf(helper.absolutePos(BlockPos(4, 2, 5))).add(0.0, 0.1, 0.0))
        helper.runAfterDelay(20) {
            helper.assertTrue(player.position().distanceTo(from) < 0.5, "учень пройшов крізь заборону")
            val lock = cast(player)
            Prohibitions.repeal(law)
            helper.assertTrue(!lock.failed && lock is CastReport.Performed, "заборона телепортації замкнула й замки: $lock")
            done(helper, player)
        }
    }

    /** A room behind the wall: the peephole opens, the wall itself is untouched, and no blow passes through it. */
    @GameTest(maxTicks = 80, skyAccess = true)
    fun doorPeepholeShowsARoomAndLetsNoHandIn(helper: GameTestHelper) {
        val player = apprentice(helper, 7)
        for (x in 2..6) for (y in 1..4) helper.setBlock(BlockPos(x, y, 5), Blocks.STONE_BRICKS)
        val pig = helper.spawn(EntityTypes.PIG, BlockPos(4, 1, 7))
        player.isShiftKeyDown = true
        look(helper, player, BlockPos(4, 2, 5))
        val from = player.position()
        performed(helper, player)
        helper.runAfterDelay(15) {
            helper.assertTrue(player.position().distanceTo(from) < 0.5, "замість вічка відчинився прохід")
            helper.assertTrue(helper.getBlockState(BlockPos(4, 2, 5)).`is`(Blocks.STONE_BRICKS), "стіна змінилась насправді")
            val blow = AttackEntityCallback.EVENT.invoker().interact(player, helper.level, InteractionHand.MAIN_HAND, pig, null)
            helper.assertTrue(blow == InteractionResult.FAIL, "крізь вічко можна вдарити: $blow")
        }
        // The hand shut it; a blow is a blow again.
        helper.runAfterDelay(25) {
            val blow = AttackEntityCallback.EVENT.invoker().interact(player, helper.level, InteractionHand.MAIN_HAND, pig, null)
            helper.assertTrue(blow == InteractionResult.PASS, "вічко не зачинилось: $blow")
            done(helper, player)
        }
    }

    /** Solid rock has nothing to show, and before Seq. 7 a crouching Apprentice opens the usual passage. */
    @GameTest(maxTicks = 60, skyAccess = true)
    fun doorPeepholeNeedsAHollow(helper: GameTestHelper) {
        val player = apprentice(helper, 7)
        for (x in 3..5) for (y in 1..3) for (z in 5..10) helper.setBlock(BlockPos(x, y, z), Blocks.STONE)
        player.isShiftKeyDown = true
        look(helper, player, BlockPos(4, 2, 5))
        helper.assertTrue(cast(player).failed, "вічко відчинилось у суцільній скелі")
        done(helper, player)
    }

    // ── The scene ───────────────────────────────────────────────────────────────

    /** An Apprentice in the middle of the yard, a block and a half from whatever stands at z = 5. */
    private fun apprentice(helper: GameTestHelper, sequence: Int): ServerPlayer {
        helper.floor()
        return beyonder(helper, 4, 3, "Door", sequence, "door-apprentice")
    }

    private fun beyonder(helper: GameTestHelper, x: Int, z: Int, pathway: String, sequence: Int, name: String): ServerPlayer =
        helper.player(x, z, name).also {
            Ascension.bestow(it, ModPathways.byName(pathway)!!, Sequence(sequence))
        }

    private fun look(helper: GameTestHelper, player: ServerPlayer, at: BlockPos) =
        player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(helper.absolutePos(at)))

    private fun cast(player: ServerPlayer): CastReport {
        val beyonder = AbilityServices.beyonders.of(player.uuid) ?: error("Гравець не Потойбічний")
        AbilityServices.cooldowns.forget(player.uuid)
        beyonder.setSpirituality(Spirituality.full(beyonder.maxSpirituality))
        return AbilityRequests.cast(player, AbilityIdentity.of("door_opening"))
    }

    private val CastReport.failed get() = this is CastReport.Performed && outcome is AbilityOutcome.Failed

    private fun performed(helper: GameTestHelper, player: ServerPlayer) {
        val report = cast(player)
        helper.assertTrue(report is CastReport.Performed && !report.failed, "каст не вдався: $report")
    }

    private fun leave(helper: GameTestHelper, player: ServerPlayer) {
        Ascension.forget(player)
        helper.level.server.playerList.remove(player)
    }

    private fun done(helper: GameTestHelper, player: ServerPlayer) {
        leave(helper, player)
        helper.succeed()
    }
}
