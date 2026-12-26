package me.vangoo.domain.spells

/** Anything that is set on the stand of the workshop. [id] is what is written into books and saves. */
sealed interface Detail {
    val id: String

    companion object {
        val all: List<Detail> = Form.entries + Essence.entries + Bend.entries + Joint.entries
        private val byId = all.associateBy { it.id }
        fun of(id: String): Detail? = byId[id]
    }
}

/** How a link travels. It knows nothing of what it carries and only reports whom and what it touches. */
enum class Form : Detail {
    /** Follows the gaze: one draws with it. */
    RAY,
    /** Flies in an arc, comes down and spreads. */
    BALL,
    /** Grows out of the ground across the gaze and stands. */
    WALL,
    /** Covers a body and answers whoever strikes it. */
    ARMOUR,
    /** Lies on a block and waits for a foot. */
    SEAL,
    /** Glows on the hand until the first blow. */
    TOUCH;

    override val id = name.lowercase()
}

/**
 * What a link carries. Seven are plain; each has its [inside], the same principle read from the end; eight are alloys of two
 * plain ones ([of]). [colour] is its light.
 */
enum class Essence(val colour: Int, private val made: Pair<Int, Int>? = null) : Detail {
    FIRE(0xFF8A2A), FROST(0xC9D4D6), WIND(0xB9D8C4), LIGHT(0xFFE9A8), STONE(0x9A8F80), LIGHTNING(0x9FC4FF), LIFE(0x8CCB5E),

    SMOULDER(0x7A5148), THIRST(0xD2B27A), PULL(0x6F86B8), DARK(0x3A3450), LIFT(0xE6DCF2), HUSH(0x8A93A0), WITHER(0x9C4A5E),

    STEAM(0xE4E6E4, 0 to 1), WHIRL(0xFF6A3A, 0 to 2), EMBER(0xE0522A, 0 to 4), BLIZZARD(0xF2F6FA, 1 to 2),
    CRYSTAL(0xD9C8F2, 1 to 3), STORM(0x8FA8E8, 5 to 2), ROOTS(0x8A6B42, 4 to 6), DAWN(0xFFC98A, 3 to 6);

    override val id = name.lowercase()

    val isPlain: Boolean get() = ordinal < PLAIN
    val isInside: Boolean get() = ordinal in PLAIN until PLAIN * 2
    val isAlloy: Boolean get() = made != null

    /** Turned inside out; only a plain one can be, and the turned one turns back. */
    val inside: Essence? get() = when { isPlain -> entries[ordinal + PLAIN]; isInside -> entries[ordinal - PLAIN]; else -> null }

    /** The two plain ones it is made of. */
    val of: Pair<Essence, Essence>? get() = made?.let { (a, b) -> entries[a] to entries[b] }

    companion object {
        private const val PLAIN = 7
        val plain: List<Essence> get() = entries.take(PLAIN)
        val alloys: List<Essence> get() = entries.filter { it.isAlloy }

        /** What two essences pressed into one frame become; `null`: they do not hold together. */
        fun alloy(a: Essence, b: Essence): Essence? = alloys.firstOrNull { it.of == (a to b) || it.of == (b to a) }
    }
}

/** A ring on a frame: how the form moves, or, for [INVERT], which way round the essence sits. */
enum class Bend : Detail {
    /** Once more a second later, half as strong. */
    ECHO,
    /** From the body touched to the ones beside it. */
    LEAP,
    /** Three smaller ones. */
    SPLIT,
    /** It comes back to the caster and catches everything on the way. */
    RETURN,
    /** Without light or sound. */
    QUIET,
    INVERT;

    override val id = name.lowercase()
}

/** The brass knee between two links: when the second one goes off. */
enum class Joint : Detail {
    /** Where the first one touched. */
    STRUCK,
    /** Two seconds later, there. */
    LATER,
    /** When whoever bears the first one is struck. */
    HURT,
    /** When the spell is cast again. */
    CLICK;

    override val id = name.lowercase()
}

/** What honing gives to choose from at each threshold. */
enum class Facet { SWIFT, WIDE, QUIET;
    /** Never the same as a detail's: there is a quiet ring too. */
    val id = "cut_${name.lowercase()}"
}
