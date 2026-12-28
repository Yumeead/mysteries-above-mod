package me.vangoo.domain.spells

/** `link = form + essence [+ bend]`. The essence is the one set in the frame; what flies out of it is [carries]. */
data class Link(val form: Form, val essence: Essence, val bend: Bend? = null) {
    init {
        require(!essence.isInside) { "An essence is turned by a ring, not set turned" }
        require(bend != Bend.INVERT || essence.isPlain) { "An alloy has no inside" }
    }

    val carries: Essence get() = if (bend == Bend.INVERT) essence.inside!! else essence
    val sockets: Int get() = if (bend == null) 2 else 3
}

/** A finished spell. Two spells of the same details are the same spell, whatever their owners call them. */
data class Spell(val first: Link, val joint: Joint? = null, val second: Link? = null) {
    init {
        require((joint == null) == (second == null)) { "A joint holds two links" }
    }

    val links: List<Link> get() = listOfNotNull(first, second)
    val sockets: Int get() = links.sumOf { it.sockets }

    /** What it is written as: `ray.fire.echo-struck-wall.frost`. Good for an ability's identity as well. */
    val code: String get() = Draft(this).code

    val details: Set<Detail> get() = links.flatMap { listOfNotNull(it.form, it.essence, it.bend) }.toSet() + listOfNotNull(joint)

    /**
     * What it takes to cast. A detail gives behaviour and not harm, so all spells of a Sequence hit about as hard; what a
     * complex one costs more of is spirituality and time in the hand.
     */
    fun price(facets: List<Facet> = emptyList()): Int {
        val whole = links.sumOf { link -> 28 + (if (link.bend != null) 8 else 0) + (if (link.carries.isPlain) 0 else 8) } + (if (joint != null) 4 else 0)
        return (whole * (1 - 0.12 * facets.count { it == Facet.QUIET })).toInt()
    }

    /** Ticks in the palm before it flies: a blow in this time scatters it. */
    fun assembly(hits: Int, facets: List<Facet> = emptyList()): Int {
        val honed = Honing.level(hits)
        val whole = 12 - 8 * honed / Honing.THRESHOLDS.size + if (second != null) 3 else 0
        return (whole - facets.count { it == Facet.SWIFT }).coerceAtLeast(4)
    }

    fun cooldown(): Int = 5 + 2 * (sockets - 2)

    companion object {
        fun of(code: String): Spell? = Draft.of(code)?.spell
    }
}

/** How a spell grows in the hand of whoever uses it. */
object Honing {
    /** How many times it has to find somebody. */
    val THRESHOLDS = listOf(12, 40, 100)
    fun level(hits: Int): Int = THRESHOLDS.count { hits >= it }
}

/** Half of a stand: what is set there so far. */
data class Part(val form: Form? = null, val essence: Essence? = null, val bend: Bend? = null) {
    val isEmpty: Boolean get() = form == null && essence == null && bend == null
    val sockets: Int get() = listOfNotNull(form, essence, bend).size
    val link: Link? get() = if (form != null && essence != null) Link(form, essence, bend) else null
}

/** What stands on the stand, whole or not. It is kept in the book, so it can be gone on with tomorrow. */
data class Draft(val first: Part = Part(), val joint: Joint? = null, val second: Part = Part()) {

    constructor(spell: Spell) : this(spell.first.part, spell.joint, spell.second?.part ?: Part())

    val isEmpty: Boolean get() = first.isEmpty && joint == null && second.isEmpty
    val sockets: Int get() = first.sockets + second.sockets
    val spell: Spell? get() = first.link?.let { a -> if (joint == null) Spell(a) else second.link?.let { Spell(a, joint, it) } }
    val details: List<Detail> get() = listOfNotNull(first.form, first.essence, first.bend, joint, second.form, second.essence, second.bend)

    fun part(link: Int): Part = if (link == 0) first else second

    /** What became of a detail brought to the stand. */
    sealed interface Set {
        data class Sat(val draft: Draft) : Set
        /** Two essences in one frame: [alloy] is what they make, `null` if they blow up instead. */
        data class Pressed(val draft: Draft, val a: Essence, val b: Essence, val alloy: Essence?) : Set
        data object Refused : Set
    }

    /** [detail] is set on [link], out of [room] sockets in all. A detail of the same kind gives up its place, except an essence: that is pressed. */
    fun set(link: Int, detail: Detail, room: Int): Set {
        if (link !in 0..1 || link == 1 && joint == null && detail !is Joint) return Set.Refused
        val part = part(link)
        if (detail is Essence && part.essence != null) {
            if (!detail.isPlain || !part.essence.isPlain || part.bend == Bend.INVERT || detail == part.essence) return Set.Refused
            val alloy = Essence.alloy(part.essence, detail)
            return Set.Pressed(with(link, part.copy(essence = alloy)), part.essence, detail, alloy)
        }
        val next = when (detail) {
            is Joint -> copy(joint = detail)
            is Form -> with(link, part.copy(form = detail))
            is Essence -> if (part.bend == Bend.INVERT && !detail.isPlain) return Set.Refused else with(link, part.copy(essence = detail))
            is Bend -> if (detail == Bend.INVERT && part.essence?.isPlain == false) return Set.Refused else with(link, part.copy(bend = detail))
        }
        return if (next.sockets > room) Set.Refused else Set.Sat(next)
    }

    /** The last thing on [link] comes off: the ring, then the essence, then the frame, and then the joint that held it. */
    fun take(link: Int): Pair<Draft, Detail>? {
        val part = part(link)
        return when {
            part.bend != null -> with(link, part.copy(bend = null)) to part.bend
            part.essence != null -> with(link, part.copy(essence = null)) to part.essence
            part.form != null -> with(link, part.copy(form = null)) to part.form
            link == 1 && joint != null -> copy(joint = null) to joint
            else -> null
        }
    }

    private fun with(link: Int, part: Part) = if (link == 0) copy(first = part) else copy(second = part)

    val code: String get() {
        fun Part.write() = listOf(form, essence, bend).joinToString(".") { it?.id ?: "" }.trimEnd('.')
        return if (joint == null) first.write() else "${first.write()}-${joint.id}-${second.write()}"
    }

    companion object {
        /** `null`: it is no writing of ours. Never throws: books come from other people. */
        fun of(code: String): Draft? {
            val halves = code.split('-')
            if (halves.size != 1 && halves.size != 3) return null
            fun part(text: String): Part? {
                val words = text.split('.')
                if (words.size > 3) return null
                fun <T : Detail> read(at: Int, all: List<T>): T? = words.getOrNull(at)?.takeIf { it.isNotEmpty() }?.let { word -> all.firstOrNull { it.id == word } ?: return@let null }
                val part = Part(read(0, Form.entries), read(1, Essence.entries), read(2, Bend.entries))
                val said = words.count { it.isNotEmpty() }
                return part.takeIf { it.sockets == said && it.essence?.isInside != true && !(it.bend == Bend.INVERT && it.essence?.isPlain == false) }
            }
            val first = part(halves[0]) ?: return null
            if (halves.size == 1) return Draft(first)
            return Draft(first, Joint.entries.firstOrNull { it.id == halves[1] } ?: return null, part(halves[2]) ?: return null)
        }

        /** Four sockets at first, a fifth and a sixth as the potion is digested. */
        fun room(digested: Double): Int = 4 + (if (digested >= 0.35) 1 else 0) + (if (digested >= 0.8) 1 else 0)

        /** How many spells a Magister keeps in mind. */
        fun memory(digested: Double): Int = 6 + (7 * digested.coerceIn(0.0, 1.0)).toInt()
    }
}

private val Link.part: Part get() = Part(form, essence, bend)
