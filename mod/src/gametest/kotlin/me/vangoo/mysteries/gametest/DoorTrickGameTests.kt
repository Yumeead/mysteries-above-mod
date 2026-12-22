package me.vangoo.mysteries.gametest

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.CastReport
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.door.Diversions
import me.vangoo.mysteries.pathways.door.abilities.Distraction
import me.vangoo.mysteries.pathways.door.abilities.PettyTricks
import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.commands.arguments.EntityAnchorArgument
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.AreaEffectCloud
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.decoration.Mannequin
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.player.Input
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.CandleBlock
import net.minecraft.world.level.block.LeverBlock
import net.minecraft.world.level.block.state.properties.AttachFace
import net.minecraft.world.level.gameevent.GameEvent
import net.minecraft.world.phys.Vec3

/** The Trickmaster (Door plan §6.2–6.5): distractions, the Vanishing Trick, petty tricks and unseen fingers. */
class DoorTrickGameTests {

    // ── Distraction ──────────────────────────────────────────────────────────────

    @GameTest(maxTicks = 60, skyAccess = true)
    fun doorFlashBlindsOnlyWhoLooks(helper: GameTestHelper) {
        val player = trickster(helper)
        val looking = zombie(helper, 4, 8, player, facing = true)
        val away = zombie(helper, 6, 8, player, facing = false)
        performed(helper, player, FLASH, Distraction.FLASH)
        helper.runAfterDelay(6) {
            helper.assertTrue(looking.target == null, "хто дивився, не осліп")
            helper.assertTrue(away.target === player, "осліп і той, хто відвернувся")
            looking.target = player
            helper.assertTrue(looking.target == null, "осліплений одразу знайшов ціль")
            done(helper, player)
        }
    }

    @GameTest(maxTicks = 60, skyAccess = true)
    fun doorCurtainHidesUntilStruck(helper: GameTestHelper) {
        val player = trickster(helper)
        look(helper, player, BlockPos(4, 2, 8))
        val behind = zombie(helper, 4, 8, player, facing = true)
        performed(helper, player, FLASH, Distraction.CURTAIN)
        helper.runAfterDelay(14) {
            helper.assertTrue(behind.target == null, "істота бачить крізь завісу")
            behind.target = player
            helper.assertTrue(behind.target == null, "істота знайшла ціль крізь завісу")
            // Not the player: a mock one never ticks, and a blow is counted by the body's own tick.
            behind.swing(InteractionHand.MAIN_HAND)
        }
        helper.runAfterDelay(20) {
            behind.target = player
            helper.assertTrue(behind.target === player, "удар не зірвав завісу")
            done(helper, player)
        }
    }

    @GameTest(maxTicks = 80, skyAccess = true)
    fun doorGustBlowsTheFogAway(helper: GameTestHelper) {
        val player = trickster(helper)
        look(helper, player, BlockPos(4, 2, 8))
        val zombie = zombie(helper, 4, 9, player, facing = true)
        performed(helper, player, FLASH, Distraction.FOG)
        helper.runAfterDelay(8) {
            helper.assertTrue(zombie.target == null, "істота бачить крізь туман")
            performed(helper, player, PETTY, PettyTricks.GUST)
        }
        helper.runAfterDelay(12) {
            zombie.target = player
            helper.assertTrue(zombie.target === player, "порив не розвіяв туману")
            done(helper, player)
        }
    }

    // ── The Vanishing Trick ──────────────────────────────────────────────────────

    @GameTest(maxTicks = 120, skyAccess = true)
    fun doorTrickLeavesABodyBehind(helper: GameTestHelper) {
        val player = trickster(helper)
        look(helper, player, BlockPos(4, 2, 12))
        // Somebody else's test may be making a noise next door.
        helper.assertTrue(Diversions.open(player) || cast(player, TRICK).failed, "трюк вдався, хоч усі дивились")
        val zombie = zombie(helper, 7, 3, player, facing = false)
        val from = player.position()
        // Not the bang: it turns the heads of the neighbours' mobs too.
        performed(helper, player, FLASH, Distraction.CURTAIN)
        performed(helper, player, TRICK)
        helper.runAfterDelay(5) {
            helper.assertTrue(player.position().distanceTo(from) > 4, "фокусник не перенісся")
            val decoy = decoys(helper, from).singleOrNull() ?: throw helper.assertionException("на місці нікого немає")
            helper.assertTrue(decoy.profile.partialProfile().name() == player.gameProfile.name, "двійник не схожий на фокусника")
            zombie.target = player
            helper.assertTrue(zombie.target !== player, "істота не обманулась")
        }
        helper.runAfterDelay(60) {
            helper.assertTrue(decoys(helper, from).size == 1, "двійник зник зарано")
        }
        helper.runAfterDelay(82) {
            helper.assertTrue(decoys(helper, from).isEmpty(), "двійник не зник")
            done(helper, player)
        }
    }

    @GameTest(maxTicks = 60, skyAccess = true)
    fun doorTrickDecoyScattersWhenStruck(helper: GameTestHelper) {
        val player = trickster(helper)
        look(helper, player, BlockPos(4, 2, 12))
        val from = player.position()
        helper.level.gameEvent(GameEvent.EXPLODE, from.add(3.0, 0.0, 0.0), GameEvent.Context.of(player))
        helper.assertTrue(Diversions.open(player), "вибух поруч не відволік")
        performed(helper, player, TRICK)
        helper.runAfterDelay(6) {
            val decoy = decoys(helper, from).single()
            decoy.hurtServer(helper.level, helper.level.damageSources().generic(), 1f)
            helper.assertTrue(decoy.isRemoved, "удар не розсипав двійника")
            done(helper, player)
        }
    }

    // ── Petty tricks ─────────────────────────────────────────────────────────────

    @GameTest(maxTicks = 40, skyAccess = true)
    fun doorPettyLightsACandle(helper: GameTestHelper) {
        val player = trickster(helper)
        val at = BlockPos(4, 2, 5)
        helper.setBlock(at.below(), Blocks.STONE)
        helper.setBlock(at, Blocks.CANDLE)
        player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(helper.absolutePos(at)).subtract(0.0, 0.3, 0.0))
        performed(helper, player, PETTY, PettyTricks.IGNITE)
        helper.runAfterDelay(6) {
            helper.assertTrue(helper.getBlockState(at).getValue(CandleBlock.LIT), "свічка не зайнялась")
            performed(helper, player, PETTY, PettyTricks.GUST)
            helper.assertTrue(!helper.getBlockState(at).getValue(CandleBlock.LIT), "порив не загасив свічки")
            done(helper, player)
        }
    }

    @GameTest(maxTicks = 40, skyAccess = true)
    fun doorPettyColdFreezes(helper: GameTestHelper) {
        val player = trickster(helper)
        // Not in the floor: a neighbouring test lays its own yard over this one.
        val pool = BlockPos(4, 1, 7)
        for (rim in listOf(pool.north(), pool.south(), pool.east(), pool.west())) helper.setBlock(rim, Blocks.STONE)
        helper.setBlock(pool, Blocks.WATER)
        look(helper, player, pool)
        performed(helper, player, PETTY, PettyTricks.COLD)
        helper.runAfterDelay(6) {
            helper.assertTrue(helper.getBlockState(pool).`is`(Blocks.FROSTED_ICE), "вода не замерзла: ${helper.getBlockState(pool)}, над нею ${helper.getBlockState(pool.above())}")
            val zombie = zombie(helper, 4, 8, player, facing = true)
            player.lookAt(EntityAnchorArgument.Anchor.EYES, zombie.eyePosition)
            performed(helper, player, PETTY, PettyTricks.COLD)
            helper.runAfterDelay(6) {
                helper.assertTrue(zombie.isFullyFrozen, "істота не замерзла")
                done(helper, player)
            }
        }
    }

    @GameTest(maxTicks = 40, skyAccess = true)
    fun doorPettyShockRunsAlongMetal(helper: GameTestHelper) {
        val player = trickster(helper)
        for (z in 5..10) helper.setBlock(BlockPos(4, 1, z), Blocks.IRON_BLOCK)
        val on = zombie(helper, 4, 10, player, facing = true)
        on.setPos(on.x, on.y + 1, on.z)
        val beside = zombie(helper, 7, 8, player, facing = true)
        look(helper, player, BlockPos(4, 1, 5))
        performed(helper, player, PETTY, PettyTricks.SHOCK)
        helper.assertTrue(on.health < on.maxHealth, "розряд не добіг металом")
        helper.assertTrue(beside.health == beside.maxHealth, "розряд ударив того, хто металу не торкався")
        done(helper, player)
    }

    @GameTest(maxTicks = 40, skyAccess = true)
    fun doorPettyGustDropsAnArrow(helper: GameTestHelper) {
        val player = trickster(helper)
        look(helper, player, BlockPos(4, 2, 9))
        val arrow = EntityTypes.ARROW.create(helper.level, net.minecraft.world.entity.EntitySpawnReason.COMMAND)!!
        arrow.setPos(player.eyePosition.add(player.lookAngle.scale(5.0)))
        arrow.deltaMovement = player.lookAngle.scale(-1.5)
        helper.level.addFreshEntity(arrow)
        performed(helper, player, PETTY, PettyTricks.GUST)
        helper.assertTrue(arrow.deltaMovement.length() < 0.5, "порив не збив стріли")
        done(helper, player)
    }

    @GameTest(maxTicks = 80, skyAccess = true)
    fun doorPettySlickDropsWhoSteps(helper: GameTestHelper) {
        val player = trickster(helper)
        val zombie = zombie(helper, 4, 6, player, facing = true)
        val walker = helper.player(5, 7, "door-walker")
        walker.setOnGround(true)
        helper.runAfterDelay(3) {
            player.lookAt(EntityAnchorArgument.Anchor.EYES, zombie.eyePosition)
            performed(helper, player, PETTY, PettyTricks.SLICK)
        }
        helper.runAfterDelay(16) {
            helper.assertTrue(zombie.getAttributeValue(Attributes.FRICTION_MODIFIER) < 0.5, "під ціллю не слизько")
            helper.assertTrue(!Restraints.isRestrained(zombie) && !Restraints.isRestrained(walker), "упав той, хто стояв")
            zombie.setPos(zombie.x + 0.4, zombie.y, zombie.z)
            walker.lastClientInput = Input(true, false, false, false, false, false, false)
        }
        helper.runAfterDelay(19) {
            helper.assertTrue(Restraints.isRestrained(zombie), "істота зробила крок і не впала")
            helper.assertTrue(Restraints.isRestrained(walker), "гравець пішов і не впав")
        }
        helper.runAfterDelay(43) {
            helper.assertTrue(!Restraints.isRestrained(zombie) && !Restraints.isRestrained(walker), "лежать довше секунди")
            zombie.setPos(zombie.x, zombie.y, zombie.z + 6)
        }
        helper.runAfterDelay(47) {
            helper.assertTrue(zombie.getAttributeValue(Attributes.FRICTION_MODIFIER) > 0.9, "слизькість не зійшла")
            helper.level.server.playerList.remove(walker)
            done(helper, player)
        }
    }

    // ── Sleight of hand ──────────────────────────────────────────────────────────

    @GameTest(maxTicks = 60, skyAccess = true)
    fun doorHandPullsAThing(helper: GameTestHelper) {
        val player = trickster(helper)
        val spot = helper.at(4, 7)
        val item = ItemEntity(helper.level, spot.x, spot.y, spot.z, ItemStack(Items.GOLD_INGOT), 0.0, 0.0, 0.0)
        helper.level.addFreshEntity(item)
        player.lookAt(EntityAnchorArgument.Anchor.EYES, item.boundingBox.center)
        val before = item.distanceTo(player)
        performed(helper, player, HAND)
        helper.runAfterDelay(14) {
            helper.assertTrue(item.isRemoved || item.distanceTo(player) < before - 1, "предмет не рушив до рук")
            done(helper, player)
        }
    }

    @GameTest(maxTicks = 40, skyAccess = true)
    fun doorHandPullsALever(helper: GameTestHelper) {
        val player = trickster(helper)
        val at = BlockPos(4, 1, 7)
        helper.setBlock(at, Blocks.LEVER.defaultBlockState().setValue(LeverBlock.FACE, AttachFace.FLOOR).setValue(LeverBlock.FACING, Direction.NORTH))
        player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atBottomCenterOf(helper.absolutePos(at)).add(0.0, 0.15, 0.0))
        performed(helper, player, HAND)
        helper.runAfterDelay(6) {
            helper.assertTrue(helper.getBlockState(at).getValue(LeverBlock.POWERED), "важіль не спрацював")
            done(helper, player)
        }
    }

    @GameTest(maxTicks = 60, skyAccess = true)
    fun doorHandHurlsACloud(helper: GameTestHelper) {
        val player = trickster(helper)
        val spot = helper.at(4, 6)
        val cloud = AreaEffectCloud(helper.level, spot.x, spot.y, spot.z)
        cloud.radius = 2f
        cloud.duration = 200
        helper.level.addFreshEntity(cloud)
        look(helper, player, BlockPos(4, 0, 13))
        performed(helper, player, HAND)
        helper.runAfterDelay(20) {
            helper.assertTrue(cloud.z - spot.z > 4, "хмара не полетіла: ${cloud.z - spot.z}")
            done(helper, player)
        }
    }

    // ── The scene ────────────────────────────────────────────────────────────────

    private fun trickster(helper: GameTestHelper): ServerPlayer {
        helper.floor()
        return helper.player(4, 3, "door-trickster").also {
            Ascension.bestow(it, ModPathways.byName("Door")!!, Sequence(8))
        }
    }

    /** A zombie with no mind of its own, already after [player]. */
    private fun zombie(helper: GameTestHelper, x: Int, z: Int, player: ServerPlayer, facing: Boolean): Mob {
        val zombie = helper.spawn(EntityTypes.HUSK, BlockPos(x, 1, z))
        zombie.isNoAi = true
        zombie.setOnGround(true)
        zombie.lookAt(EntityAnchorArgument.Anchor.EYES, player.eyePosition)
        if (!facing) zombie.yRot += 180f
        zombie.yHeadRot = zombie.yRot
        zombie.target = player
        return zombie
    }

    private fun decoys(helper: GameTestHelper, at: Vec3) =
        helper.level.getEntitiesOfClass(Mannequin::class.java, net.minecraft.world.phys.AABB.ofSize(at, 3.0, 4.0, 3.0))

    private fun look(helper: GameTestHelper, player: ServerPlayer, at: BlockPos) =
        player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(helper.absolutePos(at)))

    private fun cast(player: ServerPlayer, ability: String, mode: String? = null): CastReport {
        val beyonder = AbilityServices.beyonders.of(player.uuid) ?: error("Гравець не Потойбічний")
        AbilityServices.cooldowns.forget(player.uuid)
        beyonder.setSpirituality(Spirituality.full(beyonder.maxSpirituality))
        val identity = AbilityIdentity.of(ability)
        if (mode != null) {
            val spec = beyonder.abilities.first { it.identity == identity } as me.vangoo.mysteries.ability.Ability
            check(AbilityServices.modes.select(player.uuid, spec, beyonder.sequence, mode)) { "немає режиму $mode" }
        }
        return AbilityRequests.cast(player, identity)
    }

    private val CastReport.failed get() = this is CastReport.Performed && outcome is AbilityOutcome.Failed

    private fun performed(helper: GameTestHelper, player: ServerPlayer, ability: String, mode: String? = null) {
        val report = cast(player, ability, mode)
        helper.assertTrue(report is CastReport.Performed && !report.failed, "каст не вдався: $report")
    }

    private fun done(helper: GameTestHelper, player: ServerPlayer) {
        Ascension.forget(player)
        helper.level.server.playerList.remove(player)
        helper.succeed()
    }

    private companion object {
        const val FLASH = "door_flash"
        const val TRICK = "door_escape_trick"
        const val PETTY = "door_burning"
        const val HAND = "door_invisible_hand"
    }
}
