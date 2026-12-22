package me.vangoo.mysteries.gametest

import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.core.BlockPos
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.ai.gossip.GossipType
import net.minecraft.world.entity.npc.villager.VillagerProfession
import net.minecraft.world.level.GameType
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult

/** Phase 0 of the Visionary plan, the server's spikes: (d) the block under the gaze, (f) a villager's gossip. Throwaway. */
class VisionarySpikeGameTests {

    /** (d) `pick` sees the block through a creature in the way, as `Targeting.blockLookingAt` does. */
    @GameTest(maxTicks = 20, skyAccess = true)
    fun blockUnderTheGaze(helper: GameTestHelper) {
        helper.floor()
        helper.setBlock(4, 2, 7, Blocks.GOLD_BLOCK)
        val player = helper.player(4, 1)
        val zombie = helper.spawn(EntityTypes.ZOMBIE, BlockPos(4, 1, 4))
        zombie.isNoAi = true
        val eye = player.eyePosition
        val gold = net.minecraft.world.phys.Vec3.atCenterOf(helper.absolutePos(BlockPos(4, 2, 7)))
        player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, gold)
        helper.runAfterDelay(2) {
            val hit = player.pick(12.0, 1.0f, false)
            helper.level.server.playerList.remove(player)
            val pos = (hit as? BlockHitResult)?.takeIf { it.type == HitResult.Type.BLOCK }?.blockPos
            if (pos != helper.absolutePos(BlockPos(4, 2, 7))) helper.fail("погляд з $eye влучив у $pos, а не в золото")
            else helper.succeed()
        }
    }

    /** (f) A Major Positive gossip about a player is a real discount at trade. */
    @GameTest(maxTicks = 20, skyAccess = true)
    fun gossipIsADiscount(helper: GameTestHelper) {
        helper.floor()
        val player = helper.player(2, 2)
        player.setGameMode(GameType.SURVIVAL)
        val villager = helper.spawn(EntityTypes.VILLAGER, BlockPos(4, 1, 4))
        villager.isNoAi = true
        villager.villagerData = villager.villagerData.withProfession(helper.level.registryAccess(), VillagerProfession.FARMER).withLevel(1)
        val offer = villager.offers.firstOrNull() ?: return helper.fail("у фермера немає угод")
        val before = offer.costA.count
        villager.gossips.add(player.uuid, GossipType.MAJOR_POSITIVE, 20)
        val reputation = villager.getPlayerReputation(player)
        villager.mobInteract(player, InteractionHand.MAIN_HAND)
        val after = villager.offers.first().let { it.costA.count + it.specialPriceDiff }
        helper.level.server.playerList.remove(player)
        if (reputation <= 0 || after >= before) helper.fail("репутація $reputation, ціна $before → $after")
        else {
            println("VISIONARY SPIKE (f) reputation $reputation, price $before -> $after")
            helper.succeed()
        }
    }
}
