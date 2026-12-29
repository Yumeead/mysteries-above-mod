package me.vangoo.mysteries.pathways.tyrant.abilities

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityMode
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
import me.vangoo.mysteries.pathways.tyrant.Film
import me.vangoo.mysteries.pathways.tyrant.Swell
import me.vangoo.mysteries.pathways.tyrant.Thunder
import me.vangoo.mysteries.pathways.tyrant.WindHearing
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundSource
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.Vec3
import kotlin.math.roundToInt

/**
 * Tyrant, from Seq. 6 (Wind-Blessed) up: **a far voice**. One looks at a place and leaves the wind there to listen, a small eddy
 * only its owner sees, and goes about one's business: what sounds there comes to the ear from that side for minutes on end, and
 * after a quiet a gust tells that somebody has come. Behind a wall a step shows whoever made it ([WindHearing]). Nothing is made
 * up: whoever crouches there and keeps still is not there.
 *
 * From Seq. 5 up the voice goes the other way too: one **calls out** to somebody wherever they are, and lightning brings the words
 * and writes them in sparks before the eyes of that one alone. The thunder of it everybody hears.
 */
class Eavesdrop : ActiveAbility(AbilityIdentity.of("tyrant_eavesdrop")) {

    override val displayName: Component = Component.literal("Далекий голос")

    override val spiritualityCost: Int = 30

    override fun cooldownSeconds(sequence: Sequence): Int = COOLDOWN_SECONDS

    override fun modes(sequence: Sequence): List<AbilityMode> =
        if (sequence.level > CALLS) emptyList() else listOf(AbilityMode(LISTEN, Component.literal("Слухати")), AbilityMode(CALL_OUT, Component.literal("Гукнути")))

    override fun description(sequence: Sequence): Component = Component.literal(
        "Подивіться на місце, і вітер лишиться там слухати, хоч би куди ви пішли.\n" +
            "▪ До ${RANGE.toInt()} бл., чути все в ${HEARS.toInt()} бл. довкола того місця, ${ticks(sequence) / TICKS_PER_SECOND / 60} хв\n" +
            "▪ Хтось прийшов після тиші: з того боку налітає порив\n" +
            "▪ Кого чути за стіною, того на мить видно обрисом\n" +
            "▪ Здалеку вітер доносить лише людей, двері й скрині\n" +
            "▪ Хто присів і мовчить, того не чути\n" +
            (if (sequence.level <= CALLS) "▪ Гукнути: блискавка несе ваші слова кому завгодно, хоч би де він був, і пише їх іскрами перед його очима. Слова бачить лише він, гуркіт чують усі\n" else "") +
            "▪ Подивіться на інше місце, і вітер перелетить туди. На те саме: відпустите його, відкат $COOLDOWN_SECONDS с",
    )

    override fun cast(context: CastContext): AbilityOutcome = if (mode(context) == CALL_OUT) callOut(context) else listen(context)

    // ── Calling out ──────────────────────────────────────────────────────────

    private fun callOut(context: CastContext): AbilityOutcome {
        val caster = context.caster
        Anger.unsteady(caster)?.let { return it }
        if (Film.covers(caster)) return AbilityOutcome.failed("Вода на обличчі не дає вимовити ні слова")
        val server = context.level.server
        val those = server.playerList.players.filter { it !== caster }
        if (those.isEmpty()) return AbilityOutcome.failed("Нікого кликати, ви самі в цьому світі")
        val (ticket, casterId) = context.cast to caster.uuid
        val ids = those.map { it.uuid }
        context.pendingChoices.offer(casterId, Component.literal("Кого гукнути і що сказати"), those.map { it.name }, withText = true) { index, text ->
            // The screen may stay open a while: both ends are looked up again.
            val speaker = server.playerList.getPlayer(casterId) ?: return@offer
            val called = server.playerList.getPlayer(ids[index]) ?: return@offer
            ticket.complete()
            deliver(speaker, called, text)
        }
        return AbilityOutcome.Awaiting()
    }

    /** Lightning goes into the ground a few steps before the eyes of [called], and out of it come the words. */
    private fun deliver(speaker: ServerPlayer, called: ServerPlayer, text: String) {
        speaker.level().playSound(null, speaker.x, speaker.eyeY, speaker.z, ModSounds.THUNDER_ROLLS, SoundSource.PLAYERS, 1f, 1.3f)
        val level = called.level()
        val eye = called.eyePosition
        val way = called.lookAngle.multiply(1.0, 0.0, 1.0).let { if (it.lengthSqr() < 1e-4) Vec3.directionFromRotation(0f, called.yRot) else it.normalize() }
        val before = level.clip(ClipContext(eye, eye.add(way.scale(BEFORE)), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, called)).location.subtract(way.scale(0.4))
        val at = Vec3(before.x, Swell.floor(level, called, before, 0.2, 5.0) ?: called.y, before.z)
        Thunder.herald(called, at, TyrantShape.Herald(at, text.take(TyrantShape.Herald.LONGEST), speaker.name.string))
    }

    // ── Listening ────────────────────────────────────────────────────────────

    private fun listen(context: CastContext): AbilityOutcome {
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

    companion object {
        const val LISTEN = "listen"
        const val CALL_OUT = "call_out"
        private const val CALLS = 5
        private const val BEFORE = 3.6
        private const val LEARNT = 6
        private const val RANGE = 48.0
        private const val HEARS = 12.0

        /** Looking this near to where it listens is looking at it. */
        private const val SAME = 3.0
        private const val TICKS = 5 * 60 * TICKS_PER_SECOND
        private const val COOLDOWN_SECONDS = 20
    }
}
