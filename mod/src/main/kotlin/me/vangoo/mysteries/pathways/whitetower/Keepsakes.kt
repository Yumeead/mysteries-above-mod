package me.vangoo.mysteries.pathways.whitetower

import com.mojang.serialization.Codec
import com.mojang.serialization.codecs.RecordCodecBuilder
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.payload.TowerPayload
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.inventory.AbstractContainerMenu
import net.minecraft.world.item.Item
import net.minecraft.world.level.block.ChestBlock
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity
import net.minecraft.world.level.block.state.properties.ChestType
import java.util.UUID

/**
 * The Reader's memory of things (White Tower plan, §7.2): what was in every container they looked into, as it was when they
 * shut it. It may have changed since: this is what they remember, not what is there.
 */
object Keepsakes {

    private data class Kept(val world: String, val at: BlockPos, val things: List<Pair<Item, Int>>)

    private class Open(val menu: AbstractContainerMenu, val world: String, val at: BlockPos)

    private val THING: Codec<Pair<Item, Int>> = RecordCodecBuilder.create { row ->
        row.group(
            BuiltInRegistries.ITEM.byNameCodec().fieldOf("item").forGetter { it.first },
            Codec.INT.fieldOf("count").forGetter { it.second },
        ).apply(row, ::Pair)
    }

    private val KEPT: Codec<Kept> = RecordCodecBuilder.create { row ->
        row.group(
            Codec.STRING.fieldOf("world").forGetter(Kept::world),
            BlockPos.CODEC.fieldOf("at").forGetter(Kept::at),
            THING.listOf().fieldOf("things").forGetter(Kept::things),
        ).apply(row, ::Kept)
    }

    private val CHESTS: AttachmentType<List<Kept>> by lazy {
        AttachmentRegistry.create(modId("keepsakes")) { it.persistent(KEPT.listOf()).copyOnDeath() }
    }

    private val open = HashMap<UUID, Open>()

    fun install() {
        CHESTS
        ServerPlayConnectionEvents.DISCONNECT.register { handler, _ -> forget(handler.player.uuid) }
    }

    fun forget(id: UUID) {
        open.remove(id)
    }

    /** Several times a second: a container opened is noted, and once shut its things are committed to memory. */
    fun watch(player: ServerPlayer) {
        val menu = player.containerMenu
        val was = open[player.uuid]
        if (was?.menu === menu) return
        if (was != null) {
            open.remove(player.uuid)
            commit(player, was)
        }
        if (menu === player.inventoryMenu) return
        val at = Scenes.touchedBy(player) ?: return
        if (player.level().getBlockEntity(at) is BaseContainerBlockEntity) open[player.uuid] = Open(menu, world(player), whole(player.level(), at))
    }

    private fun commit(player: ServerPlayer, was: Open) {
        val things = was.menu.slots.filter { it.container !is Inventory && it.hasItem() }.groupingBy { it.item.item }.fold(0) { n, slot -> n + slot.item.count }
        val kept = Kept(was.world, was.at, things.toList())
        player.setAttached(CHESTS, (listOf(kept) + player.getAttached(CHESTS).orEmpty().filter { it.at != was.at || it.world != was.world }).take(CAPACITY))
    }

    /** The chests within [REACH] where [player] last saw [item], and how many of it: as it was then, not as it is. */
    fun of(player: ServerPlayer, item: Item): List<Pair<BlockPos, Int>> {
        val level = player.level()
        val here = world(player)
        // A chest no longer there is no longer remembered.
        val kept = player.getAttached(CHESTS).orEmpty().filter { it.world != here || !level.isLoaded(it.at) || level.getBlockEntity(it.at) is BaseContainerBlockEntity }
        player.setAttached(CHESTS, kept)
        return kept.filter { it.world == here && it.at.closerToCenterThan(player.position(), REACH) }
            .mapNotNull { chest -> chest.things.firstOrNull { it.first === item }?.let { chest.at to it.second } }.take(TowerPayload.MAX_FOUND)
    }

    /** Both halves of a large chest are one chest. */
    internal fun whole(level: ServerLevel, at: BlockPos): BlockPos {
        val state = level.getBlockState(at)
        if (state.block !is ChestBlock || state.getValue(ChestBlock.TYPE) != ChestType.RIGHT) return at.immutable()
        return ChestBlock.getConnectedBlockPos(at, state).immutable()
    }

    private fun world(player: ServerPlayer): String = player.level().dimension().identifier().toString()

    private const val CAPACITY = 64
    private const val REACH = 48.0
}
