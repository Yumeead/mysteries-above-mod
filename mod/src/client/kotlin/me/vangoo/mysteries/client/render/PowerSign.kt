package me.vangoo.mysteries.client.render

import me.vangoo.domain.spells.Sign
import me.vangoo.domain.spells.Spell
import me.vangoo.mysteries.pathways.common.Notebook
import com.mojang.blaze3d.platform.NativeImage
import net.minecraft.client.Minecraft
import net.minecraft.util.ARGB

/**
 * The sign of a power (Door plan §3.4): sixteen by sixteen pixels made out of the power's own icon. What is bright in the
 * icon is the sign, what is dark is only its background; a power without an icon has its engraved pictogram.
 */
class PowerSign private constructor(val cells: List<Cell>) {

    /** One pixel of the sign, from the top left; [order], 0 to 1, is when the pen comes to it. */
    class Cell(val x: Int, val y: Int, val rgb: Int, val order: Float)

    companion object {
        const val SIDE = 16
        private const val ICON = 32
        private const val PALE = 0x8FE6F2

        private val known = HashMap<String, PowerSign>()

        fun of(power: String): PowerSign = known.getOrPut(power) { PowerSign(strokes(written(power) ?: painted(power) ?: engraved(power))) }

        /** A spell has a sign of its own ([Sign]), a little larger than this one: its outermost pixels are left out. */
        private fun written(power: String): IntArray? {
            if (!Notebook.isArt(power)) return null
            val spell = Spell.of(power.removePrefix(Notebook.ART_PREFIX)) ?: return null
            val sign = Sign.of(spell)
            val off = (Sign.SIZE - SIDE) / 2
            return IntArray(SIDE * SIDE) { i ->
                when (sign[i % SIDE + off, i / SIDE + off]) {
                    0 -> 0
                    Sign.FRAME -> 0xFF000000.toInt() or MasteryFrame.BRASS
                    Sign.FIRST -> 0xFF000000.toInt() or spell.first.carries.colour
                    else -> 0xFF000000.toInt() or (spell.second ?: spell.first).carries.colour
                }
            }
        }

        /** The icons may have changed with the resource packs. */
        fun forget() = known.clear()

        private fun painted(power: String): IntArray? {
            val sprite = BookAbilityIcons.source(power) ?: return null
            val file = sprite.withPath { "textures/gui/sprites/$it.png" }
            val image = Minecraft.getInstance().resourceManager.getResource(file).orElse(null)?.open()?.use(NativeImage::read) ?: return null
            return image.use {
                if (it.width != ICON || it.height != ICON) return null
                val averaged = IntArray(SIDE * SIDE) { i ->
                    val at = Array(4) { k -> it.getPixel(i % SIDE * 2 + k % 2, i / SIDE * 2 + k / 2) }
                    ARGB.color(at.sumOf(ARGB::red) / 4, at.sumOf(ARGB::green) / 4, at.sumOf(ARGB::blue) / 4)
                }
                bright(averaged)
            }
        }

        /** Only what stands out of the background, at full brightness of its own hue; 0 where there is nothing. */
        internal fun bright(pixels: IntArray): IntArray {
            fun light(p: Int): Int = (maxOf(ARGB.red(p), ARGB.green(p), ARGB.blue(p)) * 0.6f + (ARGB.red(p) * 0.3f + ARGB.green(p) * 0.59f + ARGB.blue(p) * 0.11f) * 0.4f).toInt()
            // The icon's bevel is a frame, not a part of the sign.
            val inside = pixels.indices.filter { it % SIDE in 1..SIDE - 2 && it / SIDE in 1..SIDE - 2 }
            val lights = inside.map { light(pixels[it]) }
            // Where to cut: the threshold that parts the pixels into the two most different halves.
            val cut = (8..240 step 4).maxByOrNull { t ->
                val (over, under) = lights.partition { it >= t }
                if (over.isEmpty() || under.isEmpty()) 0.0 else (over.average() - under.average()).let { it * it } * over.size * under.size
            } ?: 0
            return IntArray(pixels.size).also { out ->
                for (i in inside) {
                    val p = pixels[i]
                    if (light(p) < cut) continue
                    val top = maxOf(ARGB.red(p), ARGB.green(p), ARGB.blue(p)).coerceAtLeast(1)
                    fun full(c: Int) = c * 235 / top
                    out[i] = 0xFF000000.toInt() or (full(ARGB.red(p)) shl 16) or (full(ARGB.green(p)) shl 8) or full(ARGB.blue(p))
                }
            }
        }

        private fun engraved(power: String): IntArray {
            val rows = BookAbilityIcons.patterns.getValue(BookAbilityIcons.symbol(power))
            return IntArray(SIDE * SIDE) { i ->
                when (rows.getOrNull(i / SIDE)?.getOrNull(i % SIDE)) {
                    null, '.' -> 0
                    '+' -> 0xFFF4FBFF.toInt()
                    else -> 0xFF000000.toInt() or PALE
                }
            }
        }

        /** The order a pen would go in: from pixel to neighbouring pixel, one unbroken piece after another. */
        internal fun strokes(pixels: IntArray): List<Cell> {
            val left = pixels.indices.filterTo(LinkedHashSet()) { pixels[it] != 0 }
            val way = ArrayList<Int>()
            while (left.isNotEmpty()) {
                val queue = ArrayDeque(listOf(left.first().also(left::remove)))
                while (queue.isNotEmpty()) {
                    val at = queue.removeLast()
                    way += at
                    for (dy in -1..1) for (dx in -1..1) {
                        val x = at % SIDE + dx
                        val y = at / SIDE + dy
                        if (x in 0 until SIDE && y in 0 until SIDE && left.remove(y * SIDE + x)) queue += y * SIDE + x
                    }
                }
            }
            return way.mapIndexed { n, i -> Cell(i % SIDE, i / SIDE, pixels[i] and 0xFFFFFF, n.toFloat() / way.size) }
        }
    }
}
