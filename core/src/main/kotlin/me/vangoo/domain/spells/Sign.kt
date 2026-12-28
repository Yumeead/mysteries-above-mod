package me.vangoo.domain.spells

/**
 * The sign of a spell, made of its details and nothing else: the same spell has the same sign in anybody's hand, so whoever
 * has met it once knows what is coming. The frame draws the outline, the essence stands inside it, the ring notches it; the
 * second link stands behind the first, larger, with the joint where they meet.
 */
class Sign private constructor(private val tones: IntArray) {

    /** 0: nothing; [FRAME]: metal; [FIRST], [SECOND]: the light of a link's essence. */
    operator fun get(x: Int, y: Int): Int = tones[y * SIZE + x]

    override fun equals(other: Any?): Boolean = other is Sign && other.tones.contentEquals(tones)
    override fun hashCode(): Int = tones.contentHashCode()
    override fun toString(): String = tones.toList().chunked(SIZE).joinToString("\n") { row -> row.joinToString("") { " #*o"[it].toString() } }

    companion object {
        const val SIZE = 19
        const val FRAME = 1
        const val FIRST = 2
        const val SECOND = 3

        fun of(spell: Spell): Sign {
            val tones = IntArray(SIZE * SIZE)
            fun put(x: Int, y: Int, tone: Int) { if (x in 0 until SIZE && y in 0 until SIZE) tones[y * SIZE + x] = tone }
            fun outline(form: Form, middle: Int, r: Int, broken: Boolean) {
                fun inside(x: Int, y: Int) = holds(form, x.toFloat() / r, y.toFloat() / r)
                for (y in -r..r) for (x in -r..r) {
                    if (!inside(x, y) || inside(x - 1, y) && inside(x + 1, y) && inside(x, y - 1) && inside(x, y + 1)) continue
                    // The one behind is drawn with gaps: it has not come yet.
                    if (!broken || Math.floorMod(x - y, 4) != 0) put(middle + x, middle + y, FRAME)
                }
            }
            fun core(link: Link, cx: Int, cy: Int, tone: Int) {
                val glyph = glyph(link.carries)
                for (y in 0..4) for (x in 0..4) if (glyph[y][x] == '#') put(cx - 2 + x, cy - 2 + y, tone)
            }
            fun ring(bend: Bend?, middle: Int, r: Int) {
                val marks = when (bend) {
                    null -> return
                    Bend.ECHO -> listOf(-r - 1 to -1, -r - 1 to 1, r + 1 to -1, r + 1 to 1)
                    Bend.LEAP -> listOf(-r to -r - 1, 0 to -r - 2, r to -r - 1)
                    Bend.SPLIT -> listOf(-3 to r + 1, 0 to r + 1, 3 to r + 1)
                    Bend.RETURN -> listOf(r + 1 to 0, r + 1 to 1, r to 2, r - 1 to 3)
                    Bend.QUIET -> listOf(-r to -r, r to -r, -r to r, r to r)
                    Bend.INVERT -> listOf(-1 to -r - 1, 0 to -r - 1, 1 to -r - 1, -1 to r + 1, 0 to r + 1, 1 to r + 1)
                }
                for ((x, y) in marks) put(middle + x, middle + y, FRAME)
            }
            val middle = SIZE / 2
            val second = spell.second
            if (second == null) {
                outline(spell.first.form, middle, 7, false)
                ring(spell.first.bend, middle, 7)
                core(spell.first, middle, middle, FIRST)
            } else {
                outline(second.form, middle, 9, true)
                outline(spell.first.form, middle, 5, false)
                core(spell.first, middle, middle, FIRST)
                ring(spell.first.bend, middle, 5)
                // The other essence looks out of the corners.
                val glyph = glyph(second.carries)
                for ((dx, dy) in listOf(0 to 0, SIZE - 3 to 0, 0 to SIZE - 3, SIZE - 3 to SIZE - 3)) for (y in 0..2) for (x in 0..2) if (glyph[y + 1][x + 1] == '#') put(dx + x, dy + y, SECOND)
                if (second.bend != null) for (k in -1..1) put(middle + k * (second.bend.ordinal % 3 + 1), SIZE - 1, SECOND)
                val at = when (spell.joint!!) { Joint.STRUCK -> listOf(0 to 7, 0 to 6); Joint.LATER -> listOf(-1 to 7, 1 to 7); Joint.HURT -> listOf(-7 to 0, -6 to 0); Joint.CLICK -> listOf(7 to 0, 6 to 0) }
                for ((x, y) in at) put(middle + x, middle + y, SECOND)
            }
            return Sign(tones)
        }

        /** Whether a frame of radius one holds the point. */
        private fun holds(form: Form, x: Float, y: Float): Boolean {
            val (ax, ay) = kotlin.math.abs(x) to kotlin.math.abs(y)
            return when (form) {
                Form.RAY -> ax + ay <= 1.02f
                Form.BALL -> x * x + y * y <= 1.08f
                Form.WALL -> ax <= 1f && ay <= 0.75f
                Form.ARMOUR -> ax <= 0.9f && y >= -0.95f && (y <= 0.1f || ax <= 0.95f * (1.05f - y) / 0.95f) && !(y < -0.6f && ax < 0.3f)
                Form.SEAL -> x * x + y * y <= 0.72f || (ax <= 0.18f || ay <= 0.18f) && maxOf(ax, ay) <= 1f
                Form.TOUCH -> y <= 0.95f && ax <= 0.35f + 0.6f * (y + 1f) / 2f && y >= -1f && !(y > 0.4f && ax < 0.2f)
            }
        }

        private val PLAIN = mapOf(
            Essence.FIRE to listOf("  #  ", " ##  ", " ### ", "## ##", " ### "),
            Essence.FROST to listOf("# # #", " ### ", "## ##", " ### ", "# # #"),
            Essence.WIND to listOf(" ### ", "    #", "#### ", "     ", "### #"),
            Essence.LIGHT to listOf("  #  ", "# # #", " ### ", "# # #", "  #  "),
            Essence.STONE to listOf("     ", " ### ", "#### ", "#####", "#####"),
            Essence.LIGHTNING to listOf("   ##", "  ## ", " ####", "  ## ", " #   "),
            Essence.LIFE to listOf("   ##", "## ##", "###  ", "  #  ", "  #  "),
        )

        /** One read from the end is drawn from the end; an alloy is half of one and half of the other. */
        private fun glyph(essence: Essence): List<String> {
            essence.of?.let { (a, b) -> return List(5) { y -> PLAIN.getValue(a)[y].take(3) + PLAIN.getValue(b)[y].drop(3) } }
            return PLAIN[essence] ?: PLAIN.getValue(essence.inside!!).reversed().map { it.reversed().map { c -> if (c == '#') ' ' else '#' }.joinToString("") }
        }
    }
}
