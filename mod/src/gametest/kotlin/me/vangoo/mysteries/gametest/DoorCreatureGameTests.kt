package me.vangoo.mysteries.gametest

import me.vangoo.domain.valueobjects.RgbColor
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.creature.CreatureRegistries
import me.vangoo.mysteries.creature.CreatureSkill
import me.vangoo.mysteries.creature.Creatures
import me.vangoo.mysteries.creature.fits
import me.vangoo.mysteries.creature.release
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.payload.ProhibitionSign
import me.vangoo.mysteries.pathways.justiciar.Prohibitions
import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.commands.arguments.EntityAnchorArgument
import net.minecraft.core.BlockPos
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.projectile.arrow.Arrow
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.Vec3
import java.util.UUID

/** The Door's tricks in creatures' hands (Door plan, phase 7), and what a player does against each. */
class DoorCreatureGameTests {

    /** A player walled up in stone: the creature comes to the wall by itself, opens a door in it and is inside. */
    @GameTest(maxTicks = 300, skyAccess = true, padding = PADDING)
    fun creatureComesThroughAWall(helper: GameTestHelper) {
        helper.floor()
        for (x in 1..7) for (z in 3..7) for (y in 1..4) if (x == 1 || x == 7 || z == 3 || z == 7) helper.setBlock(x, y, z, Blocks.STONE)
        val player = helper.sturdy(4, 5)
        val beast = helper.creature("door_spirit_eater_8", 4, 0)
        // It has met them already; now it knows where they hide.
        Creatures.mindOf(beast)!!.threat.add(player.uuid, 10.0)
        val inside = helper.absolutePos(BlockPos(2, 0, 4))
        helper.succeedWhen {
            val at = beast.blockPosition().subtract(inside)
            helper.assertTrue(at.x in 0..4 && at.z in 0..2, "не ввійшов: $at, ціль ${beast.target?.name?.string}")
        }
    }

    /** No door where there is nothing behind the wall, and none for a body that would not fit there. */
    @GameTest(maxTicks = 20, skyAccess = true, padding = PADDING)
    fun creatureOpensNoDoorIntoRock(helper: GameTestHelper) {
        helper.floor()
        for (x in 0..7) for (y in 1..4) for (z in 3..6) helper.setBlock(x, y, z, Blocks.STONE)
        val player = helper.sturdy(4, 10)
        val beast = helper.creature("door_spirit_eater_8", 4, 1)
        helper.assertTrue(!helper.skill("opening").fits(beast, player), "двері в товщу каменя")
        for (x in 0..7) for (y in 1..2) helper.setBlock(x, y, 4, Blocks.AIR)
        val giant = helper.creature("door_void_drifter_5", 2, 1)
        helper.assertTrue(helper.skill("opening").fits(beast, player), "немає дверей у прохід на його зріст")
        helper.assertTrue(!helper.skill("opening").fits(giant, player), "велетень зайшов у щілину")
        helper.succeed()
    }

    @GameTest(maxTicks = 20, skyAccess = true, padding = PADDING)
    fun creatureKeepsItsFlashForOpenEyes(helper: GameTestHelper) {
        helper.floor()
        val beast = helper.creature("door_spirit_eater_8", 4, 1)
        val player = helper.sturdy(4, 7)
        player.lookAt(EntityAnchorArgument.Anchor.EYES, beast.eyePosition)
        helper.assertTrue(helper.skill("flash").fits(beast, player), "дивиться, а спалаху немає")
        player.yRot += 180f
        player.yHeadRot = player.yRot
        helper.assertTrue(!helper.skill("flash").fits(beast, player), "спалах у потилицю")
        helper.succeed()
    }

    /** It is elsewhere, its likeness stands there and is nobody: no mind, no loot, and it falls apart at a blow. */
    @GameTest(maxTicks = 40, skyAccess = true, padding = PADDING)
    fun creatureLeavesALikeness(helper: GameTestHelper) {
        helper.floor()
        val beast = helper.creature("door_spirit_eater_8", 4, 4).also { it.isNoAi = true }
        val player = helper.sturdy(4, 7)
        val from = beast.position()
        helper.use("escape_trick", beast, player)
        helper.assertTrue(beast.position().distanceTo(from) > 2, "нікуди не зник")
        helper.runAfterDelay(4) {
            val twin = helper.level.getEntitiesOfClass(Mob::class.java, beast.boundingBox.move(from.subtract(beast.position()))) { it !== beast }.singleOrNull()
            helper.assertTrue(twin != null && twin.type == beast.type, "на старому місці нікого")
            helper.assertTrue(Creatures.mindOf(twin!!) == null, "у двійника є розум")
            twin.hurtServer(helper.level, helper.level.damageSources().playerAttack(player), 5f)
            helper.assertTrue(twin.isRemoved, "двійник пережив удар")
            helper.assertTrue(helper.level.getEntitiesOfClass(ItemEntity::class.java, twin.boundingBox.inflate(3.0)).isEmpty(), "з двійника щось випало")
            helper.succeed()
        }
    }

    /** The ice lands on the mark: who stands there is chilled, who stepped off is not. */
    @GameTest(maxTicks = 40, skyAccess = true, padding = PADDING)
    fun creatureIceMissesWhoSteppedOff(helper: GameTestHelper) {
        helper.floor()
        val beast = helper.creature("door_spirit_eater_8", 4, 0).also { it.isNoAi = true }
        val player = helper.sturdy(4, 6)
        val frost = helper.skill("frost")
        frost.release(beast, player, player.position().add(4.0, 0.0, 0.0), 1f)
        helper.runAfterDelay(8) {
            helper.assertTrue(player.ticksFrozen == 0, "лід влучив повз мітку")
            frost.release(beast, player, player.position(), 1f)
        }
        helper.runAfterDelay(16) {
            helper.assertTrue(player.ticksFrozen > 0, "лід не влучив у мітку")
            helper.succeed()
        }
    }

    /** By touch, or along water: a dry step away from both and there is nothing to run along. */
    @GameTest(maxTicks = 20, skyAccess = true, padding = PADDING)
    fun creatureShockRunsAlongWater(helper: GameTestHelper) {
        helper.floor()
        for (z in 0..7) helper.setBlock(4, 0, z, Blocks.IRON_BLOCK)
        val beast = helper.creature("door_spirit_eater_8", 4, 0).also { it.isNoAi = true }
        val player = helper.sturdy(4, 7)
        val healthy = player.health
        helper.assertTrue(helper.skill("shock").fits(beast, player), "метал не проводить")
        helper.use("shock", beast, player)
        helper.assertTrue(player.health < healthy, "розряд не добіг")
        helper.setBlock(4, 0, 3, Blocks.STONE)
        helper.assertTrue(!helper.skill("shock").fits(beast, player), "розряд через розрив")
        helper.succeed()
    }

    /** Three steps, the last at the player's back, and the blow comes late enough to be stepped away from. */
    @GameTest(maxTicks = 100, skyAccess = true, padding = PADDING)
    fun creatureCirclesAndStrikesFromBehind(helper: GameTestHelper) {
        helper.floor()
        val beast = helper.creature("door_asmann_6", 4, -2).also { it.isNoAi = true }
        val player = helper.sturdy(4, 6)
        player.yRot = 180f
        player.yHeadRot = 180f
        val healthy = player.health
        helper.use("blink", beast, player)
        val sides = HashSet<Int>()
        helper.onEachTick { if (beast.distanceTo(player) < 4) sides += Math.signum(beast.x - player.x).toInt() }
        helper.runAfterDelay(60) {
            val off = beast.position().subtract(player.position())
            helper.assertTrue(off.z in 0.5..3.0 && kotlin.math.abs(off.x) < 1.2, "не за спиною: $off")
            helper.assertTrue(sides.containsAll(listOf(-1, 1)), "не кружляв: $sides")
            helper.assertTrue(player.health < healthy, "не вдарив")
            helper.succeed()
        }
    }

    /** A Prohibition of teleportation is law for a wild Traveller too. */
    @GameTest(maxTicks = 60, skyAccess = true, padding = PADDING)
    fun creatureHeedsAProhibition(helper: GameTestHelper) {
        helper.floor()
        val beast = helper.creature("door_asmann_6", 4, 0).also { it.isNoAi = true }
        val player = helper.sturdy(4, 6)
        val law = Prohibitions.Law(
            helper.level, helper.at(4, 4), 12.0, ProhibitionSign.TELEPORTATION, UUID.randomUUID(), RgbColor.of(255, 200, 80),
            helper.level.server.tickCount + 200L,
        )
        Prohibitions.proclaim(law)
        val from = beast.position()
        for (skill in listOf("blink", "escape_trick", "travellers_door")) helper.use(skill, beast, player)
        helper.runAfterDelay(40) {
            Prohibitions.repeal(law)
            helper.assertTrue(beast.position().distanceTo(from) < 0.5, "закон не втримав: ${beast.position().subtract(from)}")
            helper.succeed()
        }
    }

    /** It leaves by a door, and a player who runs in after it comes out beside it. */
    @GameTest(maxTicks = 80, skyAccess = true, padding = PADDING)
    fun creatureFleesByADoorOneCanFollow(helper: GameTestHelper) {
        helper.floor()
        val beast = helper.creature("door_asmann_6", 4, 4).also { it.isNoAi = true }
        val player = helper.sturdy(4, 1)
        val from = beast.position()
        helper.use("travellers_door", beast, player)
        helper.runAfterDelay(10) { helper.assertTrue(beast.position() == from, "пішов, поки двері ще відчиняються") }
        helper.runAfterDelay(24) {
            helper.assertTrue(beast.position().distanceTo(from) > 5, "не пішов: ${beast.position().subtract(from)}")
            val door = from.add(0.0, 0.0, beast.bbWidth / 2 + 0.9)
            player.setPos(door)
        }
        helper.runAfterDelay(30) {
            helper.assertTrue(player.distanceTo(beast) < 3, "слідом не пустило: ${player.distanceTo(beast)}")
            helper.succeed()
        }
    }

    /** An arrow stops short of it and goes back to the archer. */
    @GameTest(maxTicks = 60, skyAccess = true, padding = PADDING)
    fun creatureSendsAnArrowBack(helper: GameTestHelper) {
        helper.floor()
        val beast = helper.creature("door_asmann_6", 4, 0).also { it.isNoAi = true }
        val player = helper.sturdy(4, 7)
        val arrow = Arrow(EntityTypes.ARROW, helper.level)
        arrow.setPos(player.eyePosition.add(0.0, 0.0, -1.0))
        arrow.owner = player
        arrow.shoot(0.0, 0.02, -1.0, 1.2f, 0f)
        helper.level.addFreshEntity(arrow)
        val hand = helper.skill("invisible_hand")
        var caught = false
        val healthy = beast.health
        helper.onEachTick {
            if (!caught && hand.fits(beast, player)) {
                caught = true
                hand.release(beast, player, player.position(), 1f)
            }
        }
        helper.runAfterDelay(40) {
            helper.assertTrue(caught, "стріли не помічено")
            helper.assertTrue(beast.health == healthy, "стріла таки влучила")
            helper.assertTrue(arrow.owner === beast, "стріла досі чужа")
            helper.succeed()
        }
    }

    /** A page burns first, and then somebody else's power comes out of it; a Scribe who is held gets nothing out of one. */
    @GameTest(maxTicks = 90, skyAccess = true, padding = PADDING)
    fun creatureReadsAPage(helper: GameTestHelper) {
        helper.floor()
        val beast = helper.creature("door_asmann_6", 4, 0).also { it.isNoAi = true }
        val player = helper.sturdy(4, 7)
        val healthy = player.health
        Restraints.hold(beast, 30)
        helper.use("page", beast, player)
        helper.runAfterDelay(35) {
            helper.assertTrue(player.health == healthy, "скутий прочитав сторінку")
            helper.use("page", beast, player)
        }
        helper.runAfterDelay(43) { helper.assertTrue(player.health == healthy, "сила вийшла раніше, ніж сторінка згоріла") }
        helper.runAfterDelay(80) {
            helper.assertTrue(player.health < healthy, "зі сторінки нічого не вийшло")
            helper.succeed()
        }
    }

    private fun GameTestHelper.creature(id: String, x: Int, z: Int): Mob =
        Creatures.spawn(level, Creatures.creatureKey(modId(id)), at(x, z)) ?: throw AssertionError("Не вдалося викликати $id")

    /** A player who lives through anything here: strong, and with plenty of hearts left to count. */
    private fun GameTestHelper.sturdy(x: Int, z: Int): ServerPlayer = player(x, z).also {
        it.addEffect(MobEffectInstance(MobEffects.HEALTH_BOOST, 1000, 19))
        it.health = it.maxHealth
        it.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, ItemStack(Items.STICK))
    }

    private fun GameTestHelper.skill(name: String): CreatureSkill =
        Creatures.skill(level, ResourceKey.create(CreatureRegistries.SKILL, modId("door/$name")))!!

    private fun GameTestHelper.use(name: String, caster: LivingEntity, target: LivingEntity) =
        skill(name).release(caster, target, target.position(), 1f)

    private companion object {
        const val PADDING = 32
    }
}
