package me.vangoo.mysteries.client.render

import me.vangoo.mysteries.client.beyonder.ClientLibrary
import me.vangoo.mysteries.pathways.whitetower.Library
import me.vangoo.mysteries.pathways.whitetower.Library.Degree
import net.minecraft.client.gui.GuiGraphicsExtractor

/**
 * How far a power taken apart is mastered: brass that grows from the four corners along the sides of its icon, a little with
 * every good try, and meets in a stud in the middle of each side when the power is mastered. The Library, the wheel and the
 * flash after a cast all show it with this; the Library and the flash say it in percent too. At three quarters the last corner
 * goes dark, till the real power has been seen once more.
 */
object MasteryFrame {

    /** [much], 0 to 1, of the frame round [size] pixels at [x], [y] is brass; what the last [fresh] tries added is lit by [glow]. */
    fun draw(graphics: GuiGraphicsExtractor, power: String, x: Int, y: Int, size: Int, much: Float, alpha: Float = 1f, fresh: Int = 0, glow: Float = 0f) {
        val tries = Library.tries(power)
        val done = (much * tries + 0.01f).toInt()
        val whole = done >= tries
        val stuck = done == tries * 3 / 4
        val half = (size + 1) / 2
        fun arm(of: Int) = if (of >= tries) half else CORNER + (half - 1 - CORNER) * of.coerceAtLeast(0) / tries
        graphics.outline(x, y, size, size, UiTheme.argb(EMPTY, alpha))
        val long = arm(done)
        // A try too small for a pixel lights the last one all the same.
        val old = if (fresh <= 0) long else minOf(arm(done - fresh), long - 1)
        // On a large icon the brass has a thickness: a dark inner edge.
        if (size >= THICK) arms(graphics, x + 1, y + 1, size - 2, 0, long - 1, UiTheme.argb(INNER, alpha), UiTheme.argb(INNER, alpha), stuck)
        fun metal(rgb: Int, lit: Float) = UiTheme.argb(blend(if (done == 0) blend(rgb, EMPTY, 0.5f) else rgb, 0xFFFFFF, lit), alpha)
        arms(graphics, x, y, size, 0, old, metal(LIGHT, 0f), metal(SHADE, 0f), stuck)
        arms(graphics, x, y, size, old, long, metal(LIGHT, glow), metal(SHADE, glow), stuck)
        if (!whole) return
        // A stud where they meet, and one on every corner.
        val (from, to) = (size - 1) / 2 to size / 2 + 1
        val stud = metal(GLINT, glow)
        graphics.fill(x + from, y, x + to, y + 2, stud); graphics.fill(x + from, y + size - 2, x + to, y + size, stud)
        graphics.fill(x, y + from, x + 2, y + to, stud); graphics.fill(x + size - 2, y + from, x + size, y + to, stud)
        for (cx in intArrayOf(x, x + size - 1)) for (cy in intArrayOf(y, y + size - 1)) graphics.fill(cx, cy, cx + 1, cy + 1, stud)
    }

    /** From every corner of the square both ways, the stretch between [from] and [to]: lit from above and from the left. [open]: but for the last corner. */
    private fun arms(graphics: GuiGraphicsExtractor, x: Int, y: Int, size: Int, from: Int, to: Int, light: Int, shade: Int, open: Boolean) {
        if (to <= from) return
        val (right, low) = x + size to y + size
        graphics.fill(x + from, low - 1, x + to, low, shade)
        graphics.fill(right - 1, y + from, right, y + to, shade)
        if (!open) { graphics.fill(right - to, low - 1, right - from, low, shade); graphics.fill(right - 1, low - to, right, low - from, shade) }
        graphics.fill(x + from, y, x + to, y + 1, light); graphics.fill(right - to, y, right - from, y + 1, light)
        graphics.fill(x, y + from, x + 1, y + to, light); graphics.fill(x, low - to, x + 1, low - from, light)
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

    /** Whether practice has nothing more to teach till [power] is seen again. */
    fun isStuck(power: String): Boolean = percent(power) == STUCK

    fun percent(power: String): Int = (of(power) * 100 + 0.5f).toInt()

    const val BRASS = 0xE0A94A
    const val STUCK = 75
    private const val LIGHT = 0xF0BE68
    private const val SHADE = 0xB07C34
    private const val INNER = 0x6E4A1E
    private const val GLINT = 0xFFEBB8
    private const val EMPTY = 0x3E362D
    /** What stands in the corners before the first good try. */
    private const val CORNER = 2
    private const val THICK = 22

    private val DIGITS = mapOf(
        '0' to "####.##.##.####", '1' to ".#.##..#..#.###", '2' to "###..#####..###", '3' to "###..####..####", '4' to "#.##.####..#..#",
        '5' to "####..###..####", '6' to "####..####.####", '7' to "###..#..#.#..#.", '8' to "####.#####.####", '9' to "####.####..####",
        '%' to "#.#..#.#.#..#.#",
    )
}
