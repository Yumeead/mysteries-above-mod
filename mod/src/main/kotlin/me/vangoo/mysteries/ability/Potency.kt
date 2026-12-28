package me.vangoo.mysteries.ability

import net.fabricmc.fabric.api.entity.event.v1.effect.ServerMobEffectEvents
import net.minecraft.world.effect.MobEffectCategory
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.entity.LivingEntity
import java.util.UUID

/**
 * How much of its strength a power has while its code runs: 1 for one's own, less for an imitation (White Tower plan §7.7).
 * The scheduler hands it on to whatever the power puts off till later, sessions included, so the share stays with the cast.
 *
 * Three things listen: damage, the length of an effect, the length of a hold.
 *
 * Whose power it is travels the same way ([from]), so that somebody can be ready for that one power of that one body: the
 * three then ask [guard] what share of it reaches them.
 */
object Potency {

    @JvmStatic
    var share: Double = 1.0
        private set

    private class Origin(val caster: UUID, val power: String)

    private var origin: Origin? = null

    /** What share of [power] of the caster reaches a body: 1 for whoever is not ready for it. */
    var guard: (body: LivingEntity, caster: UUID, power: String) -> Double = { _, _, _ -> 1.0 }

    /** By how many Sequences the first stands higher against the second than they are, and against nobody else (White Tower, Analysis). */
    var edge: (caster: UUID, target: UUID) -> Int = { _, _ -> 0 }

    fun <T> at(share: Double, block: () -> T): T = with(share, origin, block)

    /** Whether what runs now is [power] of [caster] itself. */
    fun isOf(caster: UUID, power: String): Boolean = origin?.let { it.caster == caster && it.power == power } ?: false

    /** [block] is [power] at work, and so is whatever it puts off till later. */
    fun <T> from(caster: UUID, power: String, block: () -> T): T = with(share, Origin(caster, power), block)

    private fun <T> with(share: Double, origin: Origin?, block: () -> T): T {
        val (shareWas, originWas) = this.share to this.origin
        this.share = share
        this.origin = origin
        try {
            return block()
        } finally {
            this.share = shareWas
            this.origin = originWas
        }
    }

    /** The share of the power at work now that reaches [body]. */
    @JvmStatic
    fun reaching(body: LivingEntity): Double = share * (origin?.takeIf { it.caster != body.uuid }?.let { guard(body, it.caster, it.power) } ?: 1.0)

    /** [block], to be run later with the strength it was asked for now. */
    fun carry(block: () -> Unit): () -> Unit {
        val (mine, whose) = share to origin
        return if (mine == 1.0 && whose == null) block else ({ with(mine, whose, block) })
    }

    fun ticks(ticks: Int, body: LivingEntity): Int = reaching(body).let { if (it == 1.0) ticks else (ticks * it).toInt().coerceAtLeast(1) }

    fun install() {
        ServerMobEffectEvents.AFTER_ADD.register { effect, body, _ ->
            val mine = if (effect.effect.value().category == MobEffectCategory.HARMFUL) reaching(body) else share
            if (mine != 1.0 && !effect.isInfiniteDuration) with(1.0, null) {
                val left = MobEffectInstance(effect).withScaledDuration(mine.toFloat())
                body.removeEffect(effect.effect)
                body.addEffect(left)
            }
        }
    }
}
