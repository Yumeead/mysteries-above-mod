package me.vangoo.mysteries.client.beyonder

import com.mojang.blaze3d.platform.NativeImage
import me.vangoo.mysteries.MOD_ID
import me.vangoo.mysteries.net.payload.MemoryMapPayload
import me.vangoo.mysteries.net.payload.RecollectionsPayload
import me.vangoo.mysteries.pathways.visionary.MemoryMaps
import me.vangoo.mysteries.pathways.visionary.Whereabouts.Place
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.resources.Identifier
import net.minecraft.world.level.material.MapColor
import kotlin.math.min

/**
 * The Visionary's Memory as the server last sent it (`RECOLLECTIONS`, `MEMORY_MAP`): the book shows «Пам'ять» while it
 * is not empty, each map fragment is a texture of its own, and the place pinned in the book is what the dream thread
 * leads to ([me.vangoo.mysteries.client.render.DreamThread]). Nobody else receives the packets.
 */
object ClientMemory {

    var entries: List<RecollectionsPayload.Entry> = emptyList()
        private set

    /** The place the dream thread leads to, chosen in the book; until it is reached or let go. */
    var pinned: Place? = null

    /** The map the book last showed (`COMPASS`, `HOME`, `GRAVE`): it opens on it again. */
    var shown: String = "COMPASS"

    private val maps = HashMap<String, Identifier>()

    fun accept(payload: RecollectionsPayload) {
        entries = payload.entries
    }

    /** The map fragment under [key], drawn; null while the server is still surveying the land. */
    fun map(key: String): Identifier? = maps[key]

    fun acceptMap(payload: MemoryMapPayload) {
        val id = maps.getOrPut(payload.key) { Identifier.fromNamespaceAndPath(MOD_ID, "memory_map/${maps.size}") }
        val image = NativeImage(MemoryMaps.SIZE, MemoryMaps.SIZE, true)
        paint(image, payload.colors)
        val texture = DynamicTexture({ "Memory map ${payload.key}" }, image)
        Minecraft.getInstance().textureManager.register(id, texture)
    }

    fun clear() {
        entries = emptyList()
        pinned = null
        shown = "COMPASS"
        // Disconnecting is heard on the network thread; a texture is only let go on the render thread.
        val gone = maps.values.toList()
        maps.clear()
        val client = Minecraft.getInstance()
        client.execute { gone.forEach(client.textureManager::release) }
    }

    /**
     * The fragment as a remembered map: the land in its map colours, a fog of old paper where the land never came, and
     * a torn edge — the border eaten away by a noise, so no two fragments tear alike.
     */
    private fun paint(image: NativeImage, colors: ByteArray) {
        val size = MemoryMaps.SIZE
        for (y in 0 until size) for (x in 0 until size) {
            val edge = min(min(x, y), min(size - 1 - x, size - 1 - y))
            val noise = hash(x, y)
            val torn = edge < TEAR_MIN + (noise * TEAR_SPAN).toInt() + if (edge < 8) ((hash(x / 3, y / 3) * 3).toInt()) else 0
            if (torn) { image.setPixel(x, y, 0); continue }
            val packed = colors[y * size + x].toInt() and 0xFF
            // A memory is never quite the land: its colours lean a little towards old paper.
            val rgb = if (packed == 0) fog(noise) else sepia(MapColor.getColorFromPackedId(packed) and 0xFFFFFF)
            // The last pixels before the tear fade: paper thins there.
            val alpha = if (edge < TEAR_MIN + TEAR_SPAN + 2) 0xB0 else 0xFF
            image.setPixel(x, y, (alpha shl 24) or rgb)
        }
    }

    /** Old paper with a mottle: where the dream did not reach, the memory is only its colour. */
    private fun fog(noise: Float): Int {
        val shade = (0.86f + noise * 0.1f)
        return (((0xC8 * shade).toInt()) shl 16) or (((0xBC * shade).toInt()) shl 8) or (0x9C * shade).toInt()
    }

    private fun sepia(rgb: Int): Int {
        fun mix(shift: Int, paper: Int) = (((rgb shr shift) and 0xFF) * (1 - SEPIA) + paper * SEPIA).toInt() shl shift
        return mix(16, 0xC8) or mix(8, 0xB4) or mix(0, 0x8C)
    }

    private fun hash(x: Int, y: Int): Float {
        var h = x * 374761393 + y * 668265263
        h = (h xor (h ushr 13)) * 1274126177
        return ((h xor (h ushr 16)) and 0xFFFF) / 65535f
    }

    private const val SEPIA = 0.22f
    private const val TEAR_MIN = 1
    private const val TEAR_SPAN = 3
}
