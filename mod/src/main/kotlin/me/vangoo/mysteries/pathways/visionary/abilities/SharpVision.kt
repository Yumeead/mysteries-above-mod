package me.vangoo.mysteries.pathways.visionary.abilities

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityContext
import me.vangoo.mysteries.ability.PermanentPassiveAbility
import me.vangoo.mysteries.ability.Ticking
import me.vangoo.mysteries.effect.mindEcho
import me.vangoo.mysteries.effect.mindZoom
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Mind
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.minecraft.network.chat.Component
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.phys.Vec3
import java.util.UUID

/**
 * Visionary, Seq. 9 (Spectator): **Sharp Vision** — a trait, no button (Visionary plan, §6.3).
 *
 * "Sharp enough to make out small movements at the other end of a ballroom." Crouch and keep still for a second and
 * the view narrows as through a spyglass (×2, ×3 from Seq. 7); while it is narrowed, whatever moves in front of the
 * Spectator drags a faint double behind it and whatever keeps still does not — an archer in the bushes gives himself
 * away. From Seq. 7 the Psychiatrist sees in the dark: night vision with no icon and no swirl.
 *
 * The zoom is the client's own spyglass hook (`client/render/Zoom`), held by the server while the stillness lasts and
 * let go the tick it ends.
 */
class SharpVision : PermanentPassiveAbility(AbilityIdentity.of("visionary_sharp_vision")), Ticking {

    override val displayName: Component = Component.literal("Гострий зір")

    override val tickPeriodTicks: Int = PERIOD

    override fun description(sequence: Sequence): Component = Component.literal(
        "Присядьте й завмріть на секунду, і погляд наблизиться, як у підзорну трубу. Усе, що рухається, тягне за " +
            "собою блідий слід, а нерухоме не тягне.\n" +
            "▪ Наближення ×${zoom(sequence).toInt()}, дальність ${REACH.toInt()} бл.\n" +
            (if (sequence.level <= DARK_SEQUENCE) "▪ Ви бачите в темряві\n" else "") +
            "▪ Працює завжди, без витрати",
    )

    private class Watch(var at: Vec3, var still: Int = 0, var zoomed: Boolean = false) {
        /** Where each body in the narrowed view stood last period: `xo` is no measure, a teleport resets it. */
        val bodies = HashMap<Int, Vec3>()
    }

    private val watches = HashMap<UUID, Watch>()

    override fun onDeactivate(context: AbilityContext) {
        if (watches.remove(context.caster.uuid)?.zoomed == true) mindZoom(context.caster, 1f, 1)
        // Only our own, hidden one: a potion's night vision is the player's.
        if (context.caster.getEffect(MobEffects.NIGHT_VISION)?.let { it.isAmbient && !it.isVisible } == true) {
            context.caster.removeEffect(MobEffects.NIGHT_VISION)
        }
    }

    override fun cleanUp() = watches.clear()

    override fun tick(context: AbilityContext) {
        val spectator = context.caster
        if (context.sequence.level <= DARK_SEQUENCE && (spectator.getEffect(MobEffects.NIGHT_VISION)?.duration ?: 0) < DARK_REFRESH) {
            spectator.addEffect(MobEffectInstance(MobEffects.NIGHT_VISION, DARK_TICKS, 0, true, false, false))
        }

        val watch = watches.getOrPut(spectator.uuid) { Watch(spectator.position()) }
        val moved = spectator.position().subtract(watch.at).horizontalDistanceSqr() > STILL * STILL
        watch.at = spectator.position()
        watch.still = if (spectator.isShiftKeyDown && !moved) watch.still + PERIOD else 0

        if (watch.still < SETTLE_TICKS) {
            if (watch.zoomed) mindZoom(spectator, 1f, 1)
            watch.zoomed = false
            watch.bodies.clear()
            return
        }
        watch.zoomed = true
        mindZoom(spectator, zoom(context.sequence), HOLD_TICKS)

        // What moves in the narrowed view drags a double; resent while it moves, it carries on rather than restarting.
        val look = spectator.getViewVector(1f)
        val viewers = listOf(spectator)
        val near = context.targeting.livingNear(REACH)
        watch.bodies.keys.retainAll(near.map { it.id }.toSet())
        for (body in near) {
            val before = watch.bodies.put(body.id, body.position()) ?: continue
            if (body.position().subtract(before).horizontalDistanceSqr() < MOVING * MOVING) continue
            val toBody = body.boundingBox.center.subtract(spectator.eyePosition)
            if (toBody.normalize().dot(look) < VIEW_CONE || !spectator.hasLineOfSight(body)) continue
            mindEcho(viewers, body, Mind.Echo.TRAIL, HOLD_TICKS)
        }
    }

    private fun zoom(sequence: Sequence): Float = if (sequence.level <= DARK_SEQUENCE) 3f else 2f

    private companion object {
        const val PERIOD = 5
        const val SETTLE_TICKS = TICKS_PER_SECOND
        const val HOLD_TICKS = 10
        const val REACH = 64.0

        /** Inside the narrowed view: about 25° each way. */
        const val VIEW_CONE = 0.9
        const val STILL = 0.05
        /** Per period, not per tick: a slow walk still counts. */
        const val MOVING = 0.15
        const val DARK_SEQUENCE = 7
        const val DARK_TICKS = 25 * TICKS_PER_SECOND
        const val DARK_REFRESH = 15 * TICKS_PER_SECOND
    }
}
