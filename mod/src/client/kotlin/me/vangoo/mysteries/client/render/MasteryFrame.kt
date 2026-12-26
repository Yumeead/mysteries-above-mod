package me.vangoo.mysteries.client.render

import me.vangoo.mysteries.client.beyonder.ClientLibrary
import me.vangoo.mysteries.pathways.whitetower.Library
import me.vangoo.mysteries.pathways.whitetower.Library.Degree
import net.minecraft.client.gui.GuiGraphicsExtractor

/**
 * How far a power taken apart is mastered: brass that closes round its sign, a part for every good try, and the same in
 * percent. The Library, the wheel and the flash after a cast all show it with this.
 */
object MasteryFrame {

    /** [much], 0 to 1, of the frame round [size] pixels at [x], [y] is brass; the last [fresh] parts of it are lit by [glow]. */
    fun draw(graphics: GuiGraphicsExtractor, power: String, x: Int, y: Int, size: Int, much: Float, alpha: Float = 1f, fresh: Int = 0, glow: Float = 0f) {
        val parts = Library.tries(power)
        val done = (much * parts + 0.01f).toInt()
        val round = 4 * (size - 1)
        for (part in 0 until parts) {
            val rgb = if (part >= done) EMPTY else if (part >= done - fresh) blend(BRASS, 0xFFFFFF, glow) else BRASS
            // Whole, it is one frame: the gaps close too.
            val gap = if (done >= parts) 0 else 1
            run(graphics, x, y, size, part * round / parts, (part + 1) * round / parts - gap, UiTheme.argb(rgb, alpha))
        }
    }

    /** The stretch from [from] to [to] of the way round, clockwise from the middle of the top. */
    private fun run(graphics: GuiGraphicsExtractor, x: Int, y: Int, size: Int, from: Int, to: Int, colour: Int) {
        val side = size - 1
        var at = from + side / 2
        val end = to + side / 2
        while (at < end) {
            val u = at % side
            val v = minOf(side, u + end - at)
            when (at / side % 4) {
                0 -> graphics.fill(x + u, y, x + v, y + THICK, colour)
                1 -> graphics.fill(x + size - THICK, y + u, x + size, y + v, colour)
                2 -> graphics.fill(x + size - v, y + size - THICK, x + size - u, y + size, colour)
                else -> graphics.fill(x, y + size - v, x + THICK, y + size - u, colour)
            }
            at += v - u
        }
    }

    /** The sign of [power] in its own colours, or, [pale], as a bare cast. */
    fun sign(graphics: GuiGraphicsExtractor, power: String, x: Int, y: Int, alpha: Float, pale: Boolean = false) {
        for (cell in PowerSign.of(power).cells) {
            val grey = ((cell.rgb shr 16 and 255) + (cell.rgb shr 8 and 255) + (cell.rgb and 255)) / 3 / 255f
            graphics.fill(x + 1 + cell.x, y + 1 + cell.y, x + 2 + cell.x, y + 2 + cell.y, UiTheme.argb(0, 0.55f * alpha))
            graphics.fill(x + cell.x, y + cell.y, x + 1 + cell.x, y + 1 + cell.y, UiTheme.argb(if (pale) blend(0xA3977F, 0xF4ECDA, grey) else cell.rgb, alpha))
        }
    }

    /** [percent] in digits three pixels wide, its middle at [x]: the shelf has no room for the game's own. */
    fun small(graphics: GuiGraphicsExtractor, percent: Int, x: Int, y: Int, colour: Int) {
        val text = "$percent%"
        var left = x - (text.length * 4 - 1) / 2
        for (c in text) {
            val rows = DIGITS.getValue(c)
            for (i in rows.indices) if (rows[i] == '#') graphics.fill(left + i % 3, y + i / 3, left + i % 3 + 1, y + i / 3 + 1, colour)
            left += 4
        }
    }

    /** How far the practice of [power] has come, 0 to 1. */
    fun of(power: String): Float = if (ClientLibrary.powers[power] == Degree.MASTERED) 1f else ClientLibrary.practice[power] ?: 0f

    fun percent(power: String): Int = (of(power) * 100 + 0.5f).toInt()

    const val BRASS = 0xE0A94A
    private const val EMPTY = 0x65584A
    private const val THICK = 2

    private val DIGITS = mapOf(
        '0' to "####.##.##.####", '1' to ".#.##..#..#.###", '2' to "###..#####..###", '3' to "###..####..####", '4' to "#.##.####..#..#",
        '5' to "####..###..####", '6' to "####..####.####", '7' to "###..#..#.#..#.", '8' to "####.#####.####", '9' to "####.####..####",
        '%' to "#.#..#.#.#..#.#",
    )
}
