package me.vangoo.mysteries.client.beyonder

import me.vangoo.mysteries.client.hud.PracticeHud
import me.vangoo.mysteries.net.payload.TowerPayload
import me.vangoo.mysteries.pathways.whitetower.Library.Degree
import me.vangoo.mysteries.pathways.whitetower.abilities.Imitation

/** The White Tower's Library as the server last sent it: colours the signs a Reader sees, and fills the book's shelf. */
object ClientLibrary {

    /** The Sequence that imitates. */
    private const val POLYMATH = 6

    var powers: Map<String, Degree> = emptyMap()
        private set
    /** The powers held ready for imitation, in the order they stand. */
    var ready: List<String> = emptyList()
        private set
    /** The passive powers worn in one's own body. */
    var worn: List<String> = emptyList()
        private set
    /** How far the imitations of each have come towards mastering it, 0 to 1. */
    var practice: Map<String, Float> = emptyMap()
        private set

    /** Nothing is told of what was on the shelf before. */
    private var stocked = false

    fun accept(payload: TowerPayload.Shelf) {
        val now = payload.practice.mapValues { it.value / 100f }
        if (stocked && (ClientAbilityState.roster?.sequence?.level ?: 9) <= POLYMATH) payload.powers.forEach { (power, degree) ->
            val was = powers[power]
            val before = practice[power] ?: 0f
            val after = if (degree == Degree.MASTERED) 1f else now[power] ?: 0f
            when {
                // What is worn is learnt all day long: it says so at every quarter only.
                was == Degree.UNDERSTOOD && after > before && (!Imitation.wearable(power) || (after * 4).toInt() > (before * 4).toInt()) -> PracticeHud.show(power, before, after)
                degree == Degree.UNDERSTOOD && (was ?: Degree.SEEN) < degree -> PracticeHud.show(power, after, after)
            }
        }
        stocked = true
        ready = payload.ready
        worn = payload.worn
        practice = now
        powers = payload.powers
    }

    fun clear() {
        stocked = false
        powers = emptyMap()
        ready = emptyList()
        worn = emptyList()
        practice = emptyMap()
    }
}
