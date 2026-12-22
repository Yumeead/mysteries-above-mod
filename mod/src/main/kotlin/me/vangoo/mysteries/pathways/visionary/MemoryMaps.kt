package me.vangoo.mysteries.pathways.visionary

import com.mojang.serialization.Codec
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.MemoryMapPayload
import me.vangoo.mysteries.pathways.visionary.Whereabouts.Place
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.Registries
import net.minecraft.resources.Identifier
import net.minecraft.resources.ResourceKey
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.level.TicketType
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.level.material.MapColor
import java.nio.ByteBuffer
import java.util.UUID

/**
 * The places of the Visionary's Memory, drawn the way a vanilla map draws a land: the colour of the top block of each
 * column, lighter where the ground rises (Visionary plan, §8.10). One [SIZE]² fragment at [SCALE] blocks a pixel round
 * each remembered home or grave, kept on the Visionary (it is what they saw, not what the place is now) and sent to
 * their own client once.
 *
 * A place is usually far away and unloaded: a survey holds a ticket on its chunks and waits for them, up to
 * [PATIENCE] ticks, then draws whatever came. What never loaded stays 0 — the client's fog of a fading memory.
 */
object MemoryMaps {

    const val SIZE = 96
    const val SCALE = 1

    /** Lazy, and touched in [install]: Fabric registers attachments through a mixin, unit tests have none. */
    private val MAPS: AttachmentType<Map<String, ByteBuffer>> by lazy {
        AttachmentRegistry.create(modId("memory_maps")) { it.persistent(Codec.unboundedMap(Codec.STRING, Codec.BYTE_BUFFER)) }
    }

    private class Survey(val viewer: UUID, val key: String, val place: Place, val then: ((ServerPlayer, ServerLevel) -> Unit)?) {
        var waited = 0
    }

    private val pending = ArrayList<Survey>()

    fun install() {
        MAPS
        ServerTickEvents.END_SERVER_TICK.register { server -> if (pending.isNotEmpty() && server.tickCount % STEP == 0) step(server) }
        ServerPlayConnectionEvents.JOIN.register { handler, _, _ -> sendAll(handler.player) }
    }

    /** The map key of [who]'s [what] (`home`, `grave`). */
    fun key(who: UUID, what: String): String = "$who/$what"

    /**
     * Draws [place] for [viewer] under [key], replacing what was there, once its land has loaded; [then] runs right after,
     * while the land is still held (Telepathy takes its snow globe of the home there).
     */
    fun survey(viewer: ServerPlayer, key: String, place: Place, then: ((ServerPlayer, ServerLevel) -> Unit)? = null) {
        pending.removeAll { it.viewer == viewer.uuid && it.key == key }
        pending += Survey(viewer.uuid, key, place, then)
    }

    /** The fragment [viewer] keeps under [key], if it has been drawn. */
    fun of(viewer: ServerPlayer, key: String): ByteArray? =
        viewer.getAttached(MAPS)?.get(key)?.let { buffer -> ByteArray(buffer.remaining()).also { buffer.duplicate().get(it) } }

    /** [viewer] forgets every map of [who]. */
    fun forget(viewer: ServerPlayer, who: UUID) {
        val maps = viewer.getAttached(MAPS) ?: return
        viewer.setAttached(MAPS, maps.filterKeys { !it.startsWith("$who/") })
    }

    private fun step(server: MinecraftServer) {
        val done = ArrayList<Survey>()
        for (survey in pending) {
            val viewer = server.playerList.getPlayer(survey.viewer)
            val level = levelOf(server, survey.place.dimension)
            if (viewer == null || level == null) { done += survey; continue }
            val center = ChunkPos.containing(survey.place.pos)
            level.chunkSource.addTicketWithRadius(TicketType.ENDER_PEARL, center, CHUNKS)
            survey.waited += STEP
            if (!loaded(level, center) && survey.waited < PATIENCE) continue
            val colors = draw(level, survey.place.pos)
            viewer.setAttached(MAPS, viewer.getAttached(MAPS).orEmpty() + (survey.key to ByteBuffer.wrap(colors)))
            ModChannels.MEMORY_MAP.sendTo(viewer, MemoryMapPayload(survey.key, colors))
            survey.then?.invoke(viewer, level)
            done += survey
        }
        pending.removeAll(done)
    }

    private fun sendAll(viewer: ServerPlayer) {
        for ((key, buffer) in viewer.getAttached(MAPS).orEmpty()) {
            val bytes = ByteArray(buffer.remaining()).also { buffer.duplicate().get(it) }
            if (bytes.size == SIZE * SIZE) ModChannels.MEMORY_MAP.sendTo(viewer, MemoryMapPayload(key, bytes))
        }
    }

    private fun levelOf(server: MinecraftServer, dimension: String): ServerLevel? =
        Identifier.tryParse(dimension)?.let { server.getLevel(ResourceKey.create(Registries.DIMENSION, it)) }

    private fun loaded(level: ServerLevel, center: ChunkPos): Boolean {
        for (dx in -CHUNKS..CHUNKS) for (dz in -CHUNKS..CHUNKS) {
            if (level.chunkSource.getChunkNow(center.x() + dx, center.z() + dz) == null) return false
        }
        return true
    }

    /**
     * The fragment round [center], row by row from the north: each pixel the packed map colour of its column, lit by how
     * the ground rises from the pixel north of it, water darker the deeper it is — as `MapItem` shades a map.
     */
    private fun draw(level: ServerLevel, center: BlockPos): ByteArray {
        val out = ByteArray(SIZE * SIZE)
        val half = SIZE * SCALE / 2
        val above = IntArray(SIZE) { Int.MIN_VALUE }
        val cursor = BlockPos.MutableBlockPos()
        for (pz in 0 until SIZE) for (px in 0 until SIZE) {
            val x = center.x - half + px * SCALE
            val z = center.z - half + pz * SCALE
            val chunk = level.chunkSource.getChunkNow(x shr 4, z shr 4) ?: continue
            var y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x and 15, z and 15) + 1
            var color = MapColor.NONE
            while (y > level.minY) {
                y--
                cursor.set(x, y, z)
                color = chunk.getBlockState(cursor).getMapColor(level, cursor)
                if (color != MapColor.NONE) break
            }
            var depth = 0
            if (color == MapColor.WATER) {
                while (depth < 10 && y - depth > level.minY && !chunk.getFluidState(cursor.set(x, y - depth, z)).isEmpty) depth++
            }
            val brightness = if (color == MapColor.WATER) {
                val shade = depth * 0.1 + ((px + pz) and 1) * 0.2
                when {
                    shade < 0.5 -> MapColor.Brightness.HIGH
                    shade > 0.9 -> MapColor.Brightness.LOW
                    else -> MapColor.Brightness.NORMAL
                }
            } else {
                val rise = if (above[px] == Int.MIN_VALUE) 0.0 else (y - above[px]) * 4.0 / (SCALE + 4) + (((px + pz) and 1) - 0.5) * 0.4
                when {
                    rise > 0.6 -> MapColor.Brightness.HIGH
                    rise < -0.6 -> MapColor.Brightness.LOW
                    else -> MapColor.Brightness.NORMAL
                }
            }
            above[px] = y
            if (color != MapColor.NONE) out[pz * SIZE + px] = color.getPackedId(brightness)
        }
        return out
    }

    /** Chunks round the place's own: the fragment's half-width in chunks, and one more for its shading. */
    private const val CHUNKS = SIZE * SCALE / 2 / 16 + 1
    private const val STEP = 10
    private const val PATIENCE = 10 * 20
}
