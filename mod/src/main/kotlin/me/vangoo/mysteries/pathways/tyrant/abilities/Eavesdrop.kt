package me.vangoo.mysteries.pathways.tyrant.abilities

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.session
import me.vangoo.mysteries.ability.sessionRunning
import me.vangoo.mysteries.ability.stopSession
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.TyrantShape
import me.vangoo.mysteries.pathways.tyrant.Anger
import me.vangoo.mysteries.pathways.tyrant.WindHearing
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.minecraft.network.chat.Component
import net.minecraft.world.level.ClipContext
import kotlin.math.roundToInt

/**
 * Tyrant, from Seq. 6 (Wind-Blessed) up: **a far voice**. One looks at a place and leaves the wind there to listen, a small eddy
 * only its owner sees, and goes about one's business: what sounds there comes to the ear from that side for minutes on end, and
 * after a quiet a gust tells that somebody has come. Behind a wall a step shows whoever made it ([WindHearing]). Nothing is made
 * up: whoever crouches there and keeps still is not there.
 */
class Eavesdrop : ActiveAbility(AbilityIdentity.of("tyrant_eavesdrop")) {

    override val displayName: Component = Component.literal("Далекий голос")

    override val spiritualityCost: Int = 30

    override fun cooldownSeconds(sequence: Sequence): Int = COOLDOWN_SECONDS

    override fun description(sequence: Sequence): Component = Component.literal(
        "Подивіться на місце, і вітер лишиться там слухати, хоч би куди ви пішли.\n" +
            "▪ До ${RANGE.toInt()} бл., чути все в ${HEARS.toInt()} бл. довкола того місця, ${ticks(sequence) / TICKS_PER_SECOND / 60} хв\n" +
            "▪ Хтось прийшов після тиші: з того боку налітає порив\n" +
            "▪ Кого чути за стіною, того на мить видно обрисом\n" +
            "▪ Здалеку вітер доносить лише людей, двері й скрині\n" +
            "▪ Хто присів і мовчить, того не чути\n" +
            "▪ Подивіться на інше місце, і вітер перелетить туди. На те саме: відпустите його, відкат $COOLDOWN_SECONDS с",
    )

    override fun cast(context: CastContext): AbilityOutcome {
        val caster = context.caster
        val far = context.eye.add(context.look.scale(RANGE))
        val hit = context.level.clip(ClipContext(context.eye, far, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, caster)).location
        if (context.sessionRunning && WindHearing.ears[caster.uuid]?.let { it.level === context.level && it.at.distanceTo(hit) < SAME } == true) {
            context.stopSession()
            return AbilityOutcome.Awaiting()
        }
        Anger.unsteady(caster)?.let { return it }
        // It lets the old place go before it is sent to the new one.
        context.stopSession()
        val place = WindHearing.Place(context.level, hit, HEARS)
        val ticks = ticks(context.sequence)
        ModChannels.WORLD_EFFECT.sendTo(caster, TyrantShape.Listen(hit))
        privateSound(caster, caster.eyePosition, ModSounds.WIND_LISTENS, 0.9f, 1f)
        val cooldowns = context.cooldowns
        context.session {
            try {
                WindHearing.ears[ownerId] = place
                waitTicks(1)
                // As long as it listens it may be sent elsewhere or let go.
                cooldowns.clear(ownerId, identity)
                waitTicks(ticks)
            } finally {
                cooldowns.set(ownerId, identity, COOLDOWN_SECONDS)
                if (WindHearing.ears.remove(ownerId, place)) owner?.let { ModChannels.WORLD_EFFECT.sendTo(it, TyrantShape.Listen(null)) }
            }
        }
        return AbilityOutcome.Done()
    }

    private fun ticks(sequence: Sequence): Int = (TICKS * share(sequence, LEARNT)).roundToInt()

    private companion object {
        const val LEARNT = 6
        const val RANGE = 48.0
        const val HEARS = 12.0

        /** Looking this near to where it listens is looking at it. */
        const val SAME = 3.0
        const val TICKS = 5 * 60 * TICKS_PER_SECOND
        const val COOLDOWN_SECONDS = 20
    }
}
