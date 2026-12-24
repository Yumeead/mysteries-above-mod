package me.vangoo.mysteries.client.beyonder

import me.vangoo.mysteries.net.payload.TowerPayload
import me.vangoo.mysteries.pathways.whitetower.Library.Degree

/** The White Tower's Library as the server last sent it: colours the signs a Reader sees, and fills the book's shelf. */
object ClientLibrary {

    var powers: Map<String, Degree> = emptyMap()
        private set

    fun accept(payload: TowerPayload.Shelf) {
        powers = payload.powers
    }

    fun clear() {
        powers = emptyMap()
    }
}
