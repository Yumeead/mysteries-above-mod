package me.vangoo.mysteries.client.beyonder

import me.vangoo.domain.spells.Sign
import me.vangoo.domain.spells.Spell
import me.vangoo.mysteries.net.payload.TowerPayload
import me.vangoo.mysteries.pathways.common.Notebook

/** The spells the player has in mind, as the server last sent them, by the identity each is cast under. */
object ClientArts {

    class Art(val known: TowerPayload.Arts.Known, val spell: Spell) { val sign: Sign = Sign.of(spell) }

    private var arts: Map<String, Art> = emptyMap()

    fun accept(payload: TowerPayload.Arts) {
        arts = payload.arts.mapNotNull { known -> Spell.of(known.spell)?.let { Notebook.ART_PREFIX + known.spell to Art(known, it) } }.toMap()
    }

    fun of(identity: String): Art? = arts[identity]

    fun clear() { arts = emptyMap() }
}
