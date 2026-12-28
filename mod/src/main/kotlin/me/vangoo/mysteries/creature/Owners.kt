package me.vangoo.mysteries.creature

import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import java.util.UUID

/**
 * Whose will a body does when it is not its own: a servant of the dead, a puppet on its threads.
 *
 * The engine asks here and knows no pathway by name; a pathway that takes bodies [join]s when it is installed.
 */
object Owners {

    interface Holder {

        /** Who holds [body], or `null` if it is none of this holder's. */
        fun ownerOf(body: Entity): UUID?

        /** Whether a technique of [body], held by [owner], may land on [other] in passing; `null` leaves it to the body's own nature. */
        fun isFoe(body: LivingEntity, owner: UUID, other: LivingEntity): Boolean? = null
    }

    private val holders = mutableListOf<Holder>()

    /** Once per process, from the holder's own install. */
    fun join(holder: Holder) {
        holders += holder
    }

    fun ownerOf(body: Entity): UUID? = holders.firstNotNullOfOrNull { it.ownerOf(body) }

    /** What the holder of [body] says of [other]; `null` if nobody holds it, or its holder does not say. */
    fun isFoe(body: LivingEntity, other: LivingEntity): Boolean? =
        holders.firstNotNullOfOrNull { holder -> holder.ownerOf(body)?.let { holder.isFoe(body, it, other) } }
}
