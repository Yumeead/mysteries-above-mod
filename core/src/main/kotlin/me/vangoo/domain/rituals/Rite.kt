package me.vangoo.domain.rituals

/** [count] of any of [items] on the altar; for whoever knows rites well, any of its [kin] will do. Vanilla item names. */
class Offering(val count: Int, val items: List<String>, val kin: List<String> = emptyList()) {

    fun met(offered: Map<String, Int>, expert: Boolean): Boolean = accepted(expert).sumOf { offered[it] ?: 0 } >= count

    fun accepted(expert: Boolean): List<String> = if (expert) items + kin else items
}

/** What a rite wants of its altar that is not a plain item. */
enum class Need {
    /** A thing to be hallowed lies there. */
    THING,
    /** Something worth giving up. */
    VALUABLE,
    /** Something that already holds a power: an ingredient, a Characteristic. */
    POWER,
    /** This realm has been given to before, and owes. */
    FAVOUR,
    /** The caster's own blood. */
    BLOOD,
}

/**
 * The rites (White Tower plan, §5.3), the particular ones before the general: an altar is read from the top.
 *
 * [candles]: how many stand on it, which is **to whom** it speaks: one, to oneself; two, to the power in the thing itself;
 * three, to a realm, one of [domains] or any.
 */
enum class Rite(
    val sequence: Int,
    val candles: Set<Int>,
    val offerings: List<Offering> = emptyList(),
    val needs: Set<Need> = emptySet(),
    val domains: Set<RiteDomain> = RiteDomain.entries.toSet(),
    val towerOnly: Boolean = false,
) {
    /** Bread in four corners and a walk round them: no altar, no wall, no knife. It is found by its bread ([RiteBook] never picks it). */
    LUCK(9, setOf(0), listOf(Offering(4, listOf("bread"), listOf("potato", "baked_potato", "wheat", "cookie")))),
    SOULFALL(7, setOf(3), listOf(Offering(1, listOf("paper"), listOf("book", "map")), Offering(1, listOf("feather"), listOf("ink_sac", "glow_ink_sac"))), domains = setOf(RiteDomain.KNOWLEDGE), towerOnly = true),
    MEDIUMSHIP(8, setOf(3), listOf(Offering(1, listOf("bone"), listOf("bone_meal", "rotten_flesh", "skeleton_skull"))), domains = setOf(RiteDomain.NIGHT)),
    MIRROR(7, setOf(3), listOf(Offering(1, listOf("glass"), listOf("glass_pane", "tinted_glass", "ice")), Offering(1, listOf("amethyst_shard"), listOf("quartz", "prismarine_crystals"))), domains = setOf(RiteDomain.NIGHT, RiteDomain.KNOWLEDGE)),
    WALL(7, setOf(1), listOf(Offering(1, listOf("lapis_lazuli"), listOf("amethyst_shard", "prismarine_crystals")))),
    SANCTIFICATION(9, setOf(1, 3), listOf(Offering(1, listOf("iron_ingot", "gold_ingot"), listOf("copper_ingot"))), setOf(Need.THING), setOf(RiteDomain.SUN)),
    DUALITY(8, setOf(2), needs = setOf(Need.POWER)),
    SACRIFICE(9, setOf(3), needs = setOf(Need.VALUABLE)),
    SECRET_DEED(7, setOf(3), needs = setOf(Need.BLOOD), towerOnly = true),
    BESTOWMENT(8, setOf(3), needs = setOf(Need.FAVOUR));

    val id: String = name.lowercase()

    /** These two ask with empty hands: whatever lies there belongs to another rite. */
    val bare: Boolean get() = this == SECRET_DEED || this == BESTOWMENT
}

/** An altar as it stands: [candles] on it, the realm two of them call (`null` for none), and what is offered. */
class AltarReading(val candles: Int, val domain: RiteDomain?, val offered: Map<String, Int>, val has: Set<Need>)

/** What an altar still wants before it becomes [rite]. [candles] and [items] are vanilla item names. */
class Lack(val rite: Rite, val candles: List<String>, val items: List<Pair<String, Int>>, val needs: Set<Need>) {
    val count: Int get() = candles.size + items.size + needs.size
}

object RiteBook {

    /** The realm of a rite's two "god" candles is asked for only where there are two. */
    const val DEITY = 3

    fun known(sequence: Int, tower: Boolean): List<Rite> = Rite.entries.filter { sequence <= it.sequence && (tower || !it.towerOnly) }

    /** Thrift of an expert: an offering of the same nature will do (Student of Ratiocination, White Tower). */
    fun expert(sequence: Int, tower: Boolean): Boolean = tower && sequence <= 8

    /** A Detective of the White Tower is a master of rites. */
    fun master(sequence: Int, tower: Boolean): Boolean = tower && sequence <= 7

    /** The rite this altar **is**, for whoever stands at it. */
    fun choose(altar: AltarReading, sequence: Int, tower: Boolean): Rite? = altars(sequence, tower).firstOrNull { rite ->
        altar.candles in rite.candles && lack(rite, altar, expert(sequence, tower)).count == 0 && !(rite.bare && altar.offered.isNotEmpty())
    }

    /** The rite this altar already is for somebody further along: all is in place but the Sequence. */
    fun beyond(altar: AltarReading, sequence: Int, tower: Boolean): Rite? = choose(altar, 0, tower)?.takeIf { it.sequence < sequence }

    /** The rite this altar is nearest to, and what it lacks. */
    fun nearest(altar: AltarReading, sequence: Int, tower: Boolean): Lack? = choose(altar, sequence, tower)?.let { Lack(it, emptyList(), emptyList(), emptySet()) }
        ?: altars(sequence, tower).filterNot { it.bare && altar.offered.isNotEmpty() }.map { lack(it, altar, expert(sequence, tower)) }
            // Of two as near, the one something was already laid for.
            .minWithOrNull(compareBy({ it.count }, { -given(it.rite, altar) }))

    private fun altars(sequence: Int, tower: Boolean) = known(sequence, tower).filter { it != Rite.LUCK }

    private fun given(rite: Rite, altar: AltarReading): Int = rite.offerings.count { it.met(altar.offered, true) } + rite.needs.count { it in altar.has }

    private fun lack(rite: Rite, altar: AltarReading, expert: Boolean): Lack {
        val wanted = rite.candles.filter { it >= altar.candles }.minOrNull() ?: rite.candles.max()
        val candles = when {
            wanted != DEITY -> List((wanted - altar.candles).coerceAtLeast(0)) { "candle" }
            altar.candles == DEITY && altar.domain in rite.domains -> emptyList()
            else -> rite.domains.first().candles.toList().map { "${it}_candle" } + if (altar.candles == 0) listOf("candle") else emptyList()
        }
        return Lack(
            rite, candles,
            rite.offerings.filterNot { it.met(altar.offered, expert) }.map { it.items.first() to it.count },
            rite.needs - altar.has,
        )
    }
}
