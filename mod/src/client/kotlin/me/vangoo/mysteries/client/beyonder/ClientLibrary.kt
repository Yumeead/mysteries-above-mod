package me.vangoo.mysteries.client.beyonder

import me.vangoo.mysteries.net.payload.TowerPayload
import me.vangoo.mysteries.pathways.whitetower.Library.Degree

/** The White Tower's Library as the server last sent it: colours the signs a Reader sees, and fills the book's shelf. */
object ClientLibrary {

    var powers: Map<String, Degree> = emptyMap()
        private set
    /** The powers held ready for imitation, in the order they stand. */
    var ready: List<String> = emptyList()
        private set
    /** How far the imitations of each have come towards mastering it, 0 to 1. */
    var practice: Map<String, Float> = emptyMap()
        private set

    fun accept(payload: TowerPayload.Shelf) {
        ready = payload.ready
        practice = payload.practice.mapValues { it.value / 100f }
        powers = payload.powers
    }

    fun clear() {
        powers = emptyMap()
        ready = emptyList()
        practice = emptyMap()
    }
}
