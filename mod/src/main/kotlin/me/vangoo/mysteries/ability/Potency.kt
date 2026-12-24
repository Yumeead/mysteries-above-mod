package me.vangoo.mysteries.ability

import net.fabricmc.fabric.api.entity.event.v1.effect.ServerMobEffectEvents
import net.minecraft.world.effect.MobEffectInstance

/**
 * How much of its strength a power has while its code runs: 1 for one's own, less for an imitation (White Tower plan §7.7).
 * The scheduler hands it on to whatever the power puts off till later, sessions included, so the share stays with the cast.
 *
 * Three things listen: damage, the length of an effect, the length of a hold.
 */
object Potency {

    @JvmStatic
    var share: Double = 1.0
        private set

    fun <T> at(share: Double, block: () -> T): T {
        val before = this.share
        this.share = share
        try {
            return block()
        } finally {
            this.share = before
        }
    }

    /** [block], to be run later with the strength it was asked for now. */
    fun carry(block: () -> Unit): () -> Unit {
        val mine = share
        return if (mine == 1.0) block else ({ at(mine, block) })
    }

    fun ticks(ticks: Int): Int = if (share == 1.0) ticks else (ticks * share).toInt().coerceAtLeast(1)

    fun install() {
        ServerMobEffectEvents.AFTER_ADD.register { effect, body, _ ->
            val mine = share
            if (mine != 1.0 && !effect.isInfiniteDuration) at(1.0) {
                val left = MobEffectInstance(effect).withScaledDuration(mine.toFloat())
                body.removeEffect(effect.effect)
                body.addEffect(left)
            }
        }
    }
}
