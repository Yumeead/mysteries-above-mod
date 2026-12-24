package me.vangoo.mysteries.entity

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents

/**
 * Entities the mod made for a moment and that must never come back from disk: a bound spirit, the corpse guise's shell, a
 * stand-in, words hanging in the air. A crash or a chunk saved in the middle would otherwise leave them in the world for good.
 */
object Ephemeral {

    /**
     * Added **after** the entity enters the level, so the load event of its own spawn does not see it; only a reload from a
     * saved chunk does. The string is in saved worlds: do not change it.
     */
    const val TAG: String = "mysteries_above.ephemeral"

    fun install() {
        ServerEntityEvents.ENTITY_LOAD.register { entity, _ ->
            if (TAG in entity.entityTags()) entity.discard()
        }
    }
}
