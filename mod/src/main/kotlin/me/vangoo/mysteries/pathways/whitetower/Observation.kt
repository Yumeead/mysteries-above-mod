package me.vangoo.mysteries.pathways.whitetower

import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.TowerPayload
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.inventory.AbstractContainerMenu
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.block.BasePressurePlateBlock
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.BrushableBlock
import net.minecraft.world.level.block.DispenserBlock
import net.minecraft.world.level.block.InfestedBlock
import net.minecraft.world.level.block.TntBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.Vec3
import java.util.UUID

/**
 * What a Student of the White Tower notices without being asked (plan, §7.3): a trap, a stone with something living in it,
 * sand that hides a thing pale for a moment, once for each place; and in a chest somebody has been at, what they took
 * still stands in its places as an imprint.
 */
object Observation {

    private val noticed = HashMap<UUID, HashSet<BlockPos>>()
    private val opened = HashMap<UUID, AbstractContainerMenu>()

    fun install() {
        ServerPlayConnectionEvents.DISCONNECT.register { handler, _ -> forget(handler.player.uuid) }
    }

    fun forget(id: UUID) {
        noticed.remove(id)
        opened.remove(id)
    }

    /** Once a second. */
    fun look(player: ServerPlayer) {
        val level = player.level()
        val known = noticed.getOrPut(player.uuid, ::HashSet)
        val eye = player.eyePosition
        val ahead = player.getViewVector(1f)
        val fresh = BlockPos.betweenClosedStream(player.boundingBox.inflate(REACH)).filter { at ->
            odd(level, at, level.getBlockState(at)) && at !in known && inSight(player, eye, ahead, at)
        }.map(BlockPos::immutable).toList()
        if (fresh.isEmpty()) return
        // ponytail: forgets everything at once when there is too much of it; those places pale a second time.
        if (known.size > MOST) known.clear()
        known += fresh
        ModChannels.TOWER.sendTo(listOf(player), TowerPayload.Noticed(fresh.take(TowerPayload.MAX_FOUND)))
        privateSound(player, Vec3.atCenterOf(fresh.first()), ModSounds.PIECE_CLICK, 0.5f, 0.75f)
    }

    private fun odd(level: ServerLevel, at: BlockPos, state: BlockState): Boolean = when (state.block) {
        Blocks.TRIPWIRE, Blocks.TRIPWIRE_HOOK, Blocks.TRAPPED_CHEST -> true
        is InfestedBlock, is BrushableBlock -> true
        is BasePressurePlateBlock -> (1..2).any { level.getBlockState(at.below(it)).block.let { b -> b is TntBlock || b is DispenserBlock } }
        else -> false
    }

    private fun inSight(player: ServerPlayer, eye: Vec3, ahead: Vec3, at: BlockPos): Boolean {
        val spot = Vec3.atCenterOf(at)
        val to = spot.subtract(eye)
        if (to.length() > REACH || to.length() > 1.5 && to.normalize().dot(ahead) < SIGHT) return false
        val hit = player.level().clip(ClipContext(eye, spot, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, player))
        return hit.blockPos == at || hit.location.distanceTo(spot) < 0.9
    }

    /** Several times a second: a chest just opened is asked who else has been in it. */
    fun chest(player: ServerPlayer) {
        val menu = player.containerMenu
        if (menu === player.inventoryMenu) {
            opened.remove(player.uuid)
            return
        }
        if (opened.put(player.uuid, menu) === menu) return
        val at = Keepsakes.whole(player.level(), Scenes.touchedBy(player) ?: return)
        val gone = LinkedHashMap<Int, net.minecraft.world.item.ItemStack>()
        for (theft in Scenes.takenFrom(player.level(), at, player.uuid)) for (slot in theft.slots) gone[slot] = theft.item
        gone.keys.removeIf { slot -> menu.slots.getOrNull(slot)?.hasItem() != false }
        if (gone.isNotEmpty()) ModChannels.TOWER.sendTo(listOf(player), TowerPayload.Missing(menu.containerId, gone.toList().take(TowerPayload.MAX_FOUND)))
    }

    private const val REACH = 8.0
    /** What is on the screen, near enough. */
    private const val SIGHT = 0.6
    private const val MOST = 4096
}
