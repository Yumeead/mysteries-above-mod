package me.vangoo.mysteries.pathways.door

import me.vangoo.domain.entities.Pathway
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Mastery
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.pathways.ModPathways

/**
 * The rules of the Scribe's notebook (Door plan §6.10): how many pages it holds and what a copy is worth. The pages
 * themselves are off-pathway powers of the Scribe ([me.vangoo.mysteries.pathways.door.abilities.Record]).
 */
object Notebook {

    const val PAGE_PREFIX = "door_recorded_"

    /** The power itself behind [id], whether it is cast by its owner or off a page: a law and a trace mean both. */
    fun source(id: String): String = id.removePrefix(PAGE_PREFIX)

    /** The Sequence a power first comes at, on whichever pathway has it. */
    fun levelOf(power: AbilityIdentity): Int = (Pathway.SEQUENCE_COUNT - 1 downTo 0).firstOrNull { level ->
        ModPathways.all.any { pathway -> pathway.abilitiesFor(level).any { it.identity == power } }
    } ?: (Pathway.SEQUENCE_COUNT - 1)

    /** Powers of the middle Sequences are the hard ones: fewer pages, weaker copies. */
    fun isHigh(level: Int): Boolean = level <= HIGH

    /** Six pages for low powers and two for high ones, growing with the mastery of this potion; the next Sequence has them all. */
    fun capacity(high: Boolean, scribe: Sequence, mastery: Mastery): Int {
        val grown = if (scribe.level < SCRIBE) 1.0 else mastery.value / 100
        return if (high) 2 + (2 * grown).toInt() else 6 + (4 * grown).toInt()
    }

    /**
     * The Sequence a copy works at in the hands of [scribe]. A low power is one step below their own, and never below where
     * it is first learnt; a high one is a beginner's, which by [me.vangoo.domain.services.SequenceScaler] is some 60 % of it.
     */
    fun strength(scribe: Sequence, level: Int): Sequence =
        if (isHigh(level)) Sequence.starter() else Sequence((scribe.level + 1).coerceAtMost(level))

    private const val SCRIBE = 6
    private const val HIGH = 6
}
