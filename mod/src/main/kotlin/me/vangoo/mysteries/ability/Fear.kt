package me.vangoo.mysteries.ability

import net.minecraft.core.Holder
import net.minecraft.world.effect.MobEffect
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import java.util.UUID

/**
 * How long fear holds a body. Whoever frightens asks here for the length of it, and a pathway whose people are hardened
 * against fear puts them among the [steady]: neither has to know of the other.
 */
object Fear {

    /** Those who get over a fright in half the time. */
    val steady: MutableSet<UUID> = HashSet()

    fun ticks(body: Entity, ticks: Int): Int = if (body.uuid in steady) (ticks / 2).coerceAtLeast(1) else ticks

    /**
     * Takes [ticks] off what is left of [effect] on [body]. `true`: that was the end of it.
     *
     * Put in place of the old one by force: the vanilla `addEffect` keeps the longer of the two.
     */
    fun hurry(body: LivingEntity, effect: Holder<MobEffect>, ticks: Int): Boolean {
        val active = body.getEffect(effect) ?: return false
        if (active.isInfiniteDuration) return false
        val left = active.duration - ticks
        if (left <= 0) return body.removeEffect(effect)
        body.forceAddEffect(MobEffectInstance(effect, left, active.amplifier, active.isAmbient, active.isVisible, active.showIcon()), null)
        return false
    }
}
