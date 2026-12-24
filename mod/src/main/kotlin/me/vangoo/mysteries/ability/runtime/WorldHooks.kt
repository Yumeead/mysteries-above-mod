package me.vangoo.mysteries.ability.runtime

import me.vangoo.mysteries.event.GameEvent

/**
 * What a pathway keeps in the world besides its abilities: hooks that hang once for the process, events it must see
 * whoever is playing, and state that dies with the world.
 *
 * Given to [AbilityServices.attach] in one piece, so that nobody can hang the hooks and forget the clearing up.
 */
interface WorldHooks {

    /** Once per process, at mod init: a Fabric event cannot be unregistered. */
    fun install() {}

    /** Every event of the mod, before any ability subscribed to it hears of it. */
    fun onEvent(event: GameEvent) {}

    /** The server has stopped. In a single-player game the next world comes up in this same process, and its clock starts from nought. */
    fun reset() {}
}
