package me.vangoo.mysteries.pathways.whitetower

import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.item.Loot
import me.vangoo.mysteries.item.ModComponents
import me.vangoo.mysteries.item.TreatiseData
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.Container
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.entity.LecternBlockEntity
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity
import net.minecraft.world.phys.Vec3
import java.util.UUID

/**
 * The rustle (White Tower plan, §4): a treatise nobody has read turns its pages where it lies, in a chest, on a shelf, on
 * the ground, and a Reader near it hears where from. A few times, and then that place is silent: it asks, it does not nag.
 */
object Unread {

    /** How many times each place has rustled for each reader. */
    private val heard = HashMap<UUID, HashMap<BlockPos, Int>>()

    fun install() {
        ServerPlayConnectionEvents.DISCONNECT.register { handler, _ -> forget(handler.player.uuid) }
    }

    fun forget(id: UUID) {
        heard.remove(id)
    }

    /** Once in a couple of seconds: the nearest unread book that still has something to say. */
    fun listen(player: ServerPlayer) {
        val places = heard.getOrPut(player.uuid, ::HashMap)
        val at = near(player).filter { (places[BlockPos.containing(it)] ?: 0) < TIMES }.minByOrNull { it.distanceToSqr(player.eyePosition) } ?: return
        places.merge(BlockPos.containing(at), 1, Int::plus)
        privateSound(player, at, ModSounds.PAGE_RUSTLE, 0.9f, 0.9f + player.random.nextFloat() * 0.2f)
    }

    private fun near(player: ServerPlayer): List<Vec3> {
        val level = player.level()
        val middle = player.chunkPosition()
        val found = ArrayList<Vec3>()
        for (x in middle.x() - 1..middle.x() + 1) for (z in middle.z() - 1..middle.z() + 1) {
            for ((at, body) in level.chunkSource.getChunkNow(x, z)?.blockEntities ?: continue) {
                val spot = Vec3.atCenterOf(at)
                if (spot.closerThan(player.position(), RANGE) && books(level, at, body).any { !Library.holds(player, it) }) found += spot
            }
        }
        level.getEntitiesOfClass(ItemEntity::class.java, player.boundingBox.inflate(RANGE)) { body -> read(body.item)?.let { !Library.holds(player, it) } == true }
            .mapTo(found) { it.position() }
        return found
    }

    private fun books(level: ServerLevel, at: BlockPos, body: BlockEntity): List<TreatiseData> {
        // Nobody has opened it yet, and to look inside would be to roll what is there.
        (body as? RandomizableContainerBlockEntity)?.lootTable?.let { return listOfNotNull(Loot.treatise(level, at, it.identifier().path, tower = true)) }
        if (body is LecternBlockEntity) return listOfNotNull(read(body.book))
        return (body as? Container)?.let { box -> (0 until box.containerSize).mapNotNull { read(box.getItem(it)) } }.orEmpty()
    }

    private fun read(stack: ItemStack): TreatiseData? = stack.get(ModComponents.TREATISE)

    private const val RANGE = 12.0
    private const val TIMES = 3
}
