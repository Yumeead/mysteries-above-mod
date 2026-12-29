package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.platform.NativeImage
import me.vangoo.mysteries.modId
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.resources.Identifier
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * What a Visionary reads off a face, painted for the very skin it wears ([MindBody] draws it as the whole model again): brows
 * and lids sit round the eyes the skin has ([EyeFinder]). **Only eyes, brows and the slipping mask are ever painted:** anything
 * laid over skin or clothes reads as dirt, so the rest is said by the pose and by light round the body ([Look.SHAPE], [Look.HANDS]).
 * Each look is a texture of its own, made once per skin the first time it is asked for.
 *
 * Two layouts are known: the player's (which every humanoid mob shares) and the villager's, whose face is ten rows tall
 * with the eyes on its seventh.
 */
internal object BodyPaint {

    enum class Look(val stages: Int = 1) {
        /** All the skin covers, plain white: the body's silhouette, for light round it. */
        SHAPE,

        /** The hands alone, plain white. */
        HANDS,

        /** A frightened one: eyes wide open, the pupils small. */
        FEAR,

        /** One that means to strike: brows drawn down to the nose, the eyes narrowed and dark for [RAGE_GLOW] to burn in. */
        RAGE,
        RAGE_GLOW,

        /** One whose mind is on somebody: the eyes dark for [GAZE_GLOW] to shine in. */
        GAZE,
        GAZE_GLOW,

        /** Something hidden: a band runs down the face, and under it the face slips aside like a mask. */
        MASK(12),
    }

    /** No [look]: the bare silhouette. */
    private data class Key(val skin: Identifier, val look: Look?, val stage: Int)

    private class Skin(val pixels: IntArray, val width: Int, val height: Int, val villager: Boolean) {
        /** Skin packs draw at twice or more the size: one pixel of the layout is a block of these. */
        val scale = width / LAYOUT
        val rows = if (villager) 10 else 8

        fun at(x: Int, y: Int): Int = if (y * scale >= height) 0 else pixels[y * scale * width + x * scale]

        /** The face as it is seen, the second layer over the first. */
        fun face(c: Int, r: Int): Int {
            if (villager) return at(FACE + c, FACE + r)
            val over = at(FACE + OVER + c, FACE + r)
            return if (opaque(over)) over else at(FACE + c, FACE + r)
        }

        val tone: Int = (3 until rows - 1).flatMap { r -> (0..7).map { c -> at(FACE + c, FACE + r) and RGB } }.groupingBy { it }.eachCount().maxBy { it.value }.key
        val eyes: Set<EyeFinder.Cell> = if (villager) VILLAGER_EYES else EyeFinder.find { x, y -> at(x, y) } ?: EyeFinder.STEVE
        val top = eyes.minOf { it.r }
        val bottom = eyes.maxOf { it.r }
    }

    private val skins = HashMap<Identifier, Skin?>()
    private val painted = HashMap<Key, Identifier?>()
    private var serial = 0

    /** [look] at [stage] for the skin at [path], or `null` where that texture is not a body's. On the render thread. */
    fun texture(path: Identifier, villager: Boolean, look: Look, stage: Int = 0): Identifier? {
        val at = stage.coerceIn(0, look.stages - 1)
        return painted.getOrPut(Key(path, look, at)) {
            val skin = skins.getOrPut(path) { read(path, villager) } ?: return@getOrPut null
            val mask = Mask(skin)
            mask.paint(look, at)
            val id = modId("dynamic/body_${serial++}_${look.name.lowercase()}")
            Minecraft.getInstance().textureManager.register(id, DynamicTexture({ id.toString() }, mask.image))
            id
        }
    }

    /** The whole of the texture at [path] plain white, whatever body it is of: a silhouette for the light round it. On the render thread. */
    fun silhouette(path: Identifier): Identifier? = painted.getOrPut(Key(path, null, 0)) {
        val image = image(path) { NativeImage(it.width, it.height, false).apply { copyFrom(it) } } ?: return@getOrPut null
        for (y in 0 until image.height) for (x in 0 until image.width) image.setPixel(x, y, image.getPixel(x, y) or RGB)
        val id = modId("dynamic/body_${serial++}_silhouette")
        Minecraft.getInstance().textureManager.register(id, DynamicTexture({ id.toString() }, image))
        id
    }

    /** Lets go of every texture: a world left. On the render thread, as [SkinEyes.clear]. */
    fun clear() {
        val client = Minecraft.getInstance()
        client.execute {
            painted.values.filterNotNull().forEach(client.textureManager::release)
            painted.clear()
            skins.clear()
        }
    }

    private fun read(path: Identifier, villager: Boolean): Skin? = image(path) { skinOf(it, villager) }

    private fun <T> image(path: Identifier, take: (NativeImage) -> T): T? {
        val client = Minecraft.getInstance()
        val live = (client.textureManager.getTexture(path) as? DynamicTexture)?.pixels
        if (live != null) return take(live)
        val file = client.resourceManager.getResource(path).orElse(null) ?: return null
        return file.open().use { NativeImage.read(it) }.use(take)
    }

    private fun skinOf(image: NativeImage, villager: Boolean): Skin? {
        if (image.width < LAYOUT || image.width % LAYOUT != 0 || image.height < image.width / 2) return null
        return Skin(image.pixels, image.width, image.height, villager)
    }

    private class Mask(val skin: Skin) {
        val image = NativeImage(skin.width, skin.height, true)

        /** One pixel of the layout, and the same on the second layer where the skin has something drawn over it. */
        private fun put(x: Int, y: Int, argb: Int, over: Boolean = true) {
            block(x, y, argb)
            if (!over || skin.villager) return
            val (ox, oy) = overlayOf(x, y) ?: return
            if (opaque(skin.at(ox, oy))) block(ox, oy, argb)
        }

        private fun block(x: Int, y: Int, argb: Int) {
            for (dy in 0 until skin.scale) for (dx in 0 until skin.scale) {
                val px = x * skin.scale + dx
                val py = y * skin.scale + dy
                if (px < skin.width && py < skin.height) image.setPixel(px, py, argb)
            }
        }

        private fun face(c: Int, r: Int, argb: Int) {
            if (c in 0..7 && r in 0 until skin.rows) put(FACE + c, FACE + r, argb)
        }

        /** The same cell on both halves of the face. */
        private fun both(c: Int, r: Int, argb: Int) {
            face(c, r, argb)
            face(7 - c, r, argb)
        }

        fun paint(look: Look, stage: Int) = when (look) {
            Look.SHAPE -> for (y in 0 until skin.height) for (x in 0 until skin.width) {
                if (opaque(skin.pixels[y * skin.width + x])) image.setPixel(x, y, -1)
            }
            Look.HANDS -> for ((ox, oy) in ARMS) {
                for (r in 16 - HAND_ROWS until 16) for (x in 0 until 16) put(ox + x, oy + r, -1)
                for (y in 0 until 4) for (x in 8 until 12) put(ox + x, oy + y, -1)
            }
            Look.FEAR -> {
                for (cell in skin.eyes) for (r in skin.top - 1..skin.bottom) face(cell.c, r, argb(255, 0xF4F6F8))
                val pupil = skin.eyes.filter { it.c <= 3 }.maxOf { it.c }
                both(pupil, skin.bottom, argb(255, 0x1A1A22))
                // Brows flown up in the middle.
                both(2, skin.top - 3, argb(210, shade(skin.tone, 0.35f)))
                both(1, skin.top - 2, argb(210, shade(skin.tone, 0.35f)))
            }
            Look.RAGE -> {
                val brow = argb(255, shade(skin.tone, 0.22f))
                for (cell in skin.eyes) face(cell.c, cell.r, if (cell.r == skin.bottom) argb(255, 0x3A0606) else argb(255, shade(skin.tone, 0.7f)))
                both(0, skin.top - 2, brow)
                both(1, skin.top - 2, brow)
                both(1, skin.top - 1, brow)
                both(2, skin.top - 1, brow)
                both(3, skin.top, brow)
            }
            Look.RAGE_GLOW -> eyes(0xFF4A2A, 0xC01408, skin.bottom..skin.bottom)
            Look.GAZE -> for (cell in skin.eyes) face(cell.c, cell.r, argb(255, 0x14233F))
            Look.GAZE_GLOW -> eyes(0xE8F3FF, 0x6FA8FF, skin.top..skin.bottom)
            Look.MASK -> {
                val middle = stage.toFloat() / (Look.MASK.stages - 1) * (skin.rows + 1) - 1
                for (r in 0 until skin.rows) {
                    val far = abs(r - middle)
                    if (far >= 2f) continue
                    val near = 1 - far / 2f
                    val slip = if (r % 2 == 0) 1 else -1
                    for (c in 0..7) {
                        val moved = skin.face((c + slip).coerceIn(0, 7), r)
                        face(c, r, argb((255 * minOf(1f, near * 1.6f)).roundToInt(), mix(moved and RGB, FILM[(c + r + stage) % FILM.size], 0.62f * near)))
                    }
                }
            }
        }

        private fun eyes(core: Int, rim: Int, rows: IntRange) {
            for (cell in skin.eyes) {
                if (cell.r !in rows) continue
                val inward = if (cell.c <= 3) 1 else -1
                face(cell.c, cell.r, argb(255, if (EyeFinder.Cell(cell.c + inward, cell.r) in skin.eyes) rim else core))
            }
        }
    }

    /** Where the second layer lies over a pixel of the first, or `null` for one that is on the second layer itself. */
    private fun overlayOf(x: Int, y: Int): Pair<Int, Int>? = when {
        y < 16 -> if (x < 32) x + 32 to y else null
        y < 32 -> x to y + 16
        y < 48 -> null
        x in 16..31 -> x - 16 to y
        x in 32..47 -> x + 16 to y
        else -> null
    }

    private fun opaque(argb: Int) = argb ushr 24 > 127

    private fun argb(alpha: Int, rgb: Int) = alpha.coerceIn(0, 255) shl 24 or (rgb and RGB)

    private inline fun channels(a: Int, b: Int, of: (Int, Int) -> Float): Int {
        var out = 0
        for (shift in intArrayOf(16, 8, 0)) out = out or (of(a ushr shift and 0xFF, b ushr shift and 0xFF).roundToInt().coerceIn(0, 255) shl shift)
        return out
    }

    private fun shade(rgb: Int, k: Float) = channels(rgb, 0) { a, _ -> a * k }

    private fun mix(a: Int, b: Int, k: Float) = channels(a, b) { x, y -> x + (y - x) * k }

    private const val LAYOUT = 64
    private const val FACE = 8
    private const val OVER = 32
    private const val RGB = 0xFFFFFF
    private const val HAND_ROWS = 4
    private val VILLAGER_EYES = setOf(EyeFinder.Cell(1, 6), EyeFinder.Cell(2, 6), EyeFinder.Cell(5, 6), EyeFinder.Cell(6, 6))
    private val ARMS = listOf(40 to 16, 32 to 48)

    /** The oily film of a mind, pale. */
    private val FILM = intArrayOf(0xB9C8FF, 0xC9B9FF, 0xF0B9FF, 0xFFC2D9, 0xFFE2B9, 0xD6FFB9, 0xB9FFE0, 0xB9EFFF)
}
