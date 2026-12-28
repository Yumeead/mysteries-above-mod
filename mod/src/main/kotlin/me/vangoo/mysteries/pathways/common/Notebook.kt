package me.vangoo.mysteries.pathways.common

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

    /** What a Polymath of the White Tower has put together out of a power taken apart ([me.vangoo.mysteries.pathways.whitetower.abilities.Imitation]). */
    const val IMITATION_PREFIX = "whitetower_imitated_"

    /** A spell a Magister of the White Tower has composed: it is nobody's power, so there is nothing to copy, steal or read in it. */
    const val ART_PREFIX = "whitetower_art_"

    fun isImitation(id: String): Boolean = id.startsWith(IMITATION_PREFIX)
    fun isArt(id: String): Boolean = id.startsWith(ART_PREFIX)

    /** Put together by its owner and not a power of the pathway: whoever goes over somebody's powers passes these by. */
    fun isHandmade(id: String): Boolean = isImitation(id) || isArt(id)

    /** The power itself behind [id], whether it is cast by its owner, off a page or by an imitator: a law and a trace mean all of them. */
    fun source(id: String): String = id.removePrefix(PAGE_PREFIX).removePrefix(IMITATION_PREFIX)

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
     * The Sequence a copy works at. It is [owner]'s power that is copied, so it is their strength that counts and not the
     * Scribe's: a Seq. 7 power shown by a Seq. 5 comes off the page as a Seq. 6 one. A low power is one step below its
     * owner, and never below where it is first learnt. Of a high one a third of the owner's steps is left, which by
     * [me.vangoo.domain.services.SequenceScaler] is over half of the power (a little under it only for the strongest demigods), and always below where it is learnt: that
     * is how a power whose numbers do not grow knows it is a copy ([me.vangoo.domain.services.SequenceScaler.share]).
     */
    fun strength(owner: Sequence, level: Int): Sequence =
        if (isHigh(level)) Sequence((WEAKEST - (WEAKEST - owner.level + 1) / 3).coerceAtLeast(level + 1))
        else Sequence((owner.level + 1).coerceAtMost(level))

    /** What is kept of a page over a restart: the power on it and the Sequence of whoever showed it. */
    fun saved(page: AbilityIdentity, owner: Sequence): String = page.id + OWNER_MARK + owner.level

    /** The Sequence written on a [saved] page; the pages written before it was kept have none. */
    fun ownerOf(saved: String): Sequence? = saved.substringAfter(OWNER_MARK, "").toIntOrNull()?.takeIf { it in 0..WEAKEST }?.let(::Sequence)

    /** The identity in a [saved] page. */
    fun identityOf(saved: String): String = saved.substringBefore(OWNER_MARK)

    private const val SCRIBE = 6
    private const val WEAKEST = Pathway.SEQUENCE_COUNT - 1
    private const val OWNER_MARK = '@'
    private const val HIGH = 6
}
