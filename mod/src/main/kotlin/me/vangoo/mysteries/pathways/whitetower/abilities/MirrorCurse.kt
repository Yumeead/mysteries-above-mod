package me.vangoo.mysteries.pathways.whitetower.abilities

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.PendingCast
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.context.on
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.ability.session
import me.vangoo.mysteries.effect.EyeGlow
import me.vangoo.mysteries.effect.Eyes
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.event.IncomingDamage
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.TowerPayload.Mirror
import me.vangoo.mysteries.net.payload.TowerPayload.Mirror.Stage
import me.vangoo.mysteries.net.payload.TowerPayload.Mirror.Wound
import me.vangoo.mysteries.pathways.common.AntiDivination
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import net.minecraft.util.Mth
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.Vec3
import java.util.UUID
import kotlin.math.roundToInt

/**
 * White Tower, Seq. 5 (Mysticism Magister): **Mirror Curse** (plan, §7.9).
 *
 * Edwina caught her enemy's body in a brass mirror, pinched the print of it on the glass and pulled: the wound was the worse
 * for it at once. It does not strike by itself: it says again what has been done to the target in the last [MEMORY] ticks, by
 * anybody. Nothing done, nothing to pinch.
 *
 * | word | |
 * |---|---|
 * | the first | the mirror comes together in the left hand, and the target is alive in it, wounds and all |
 * | the second | the print is pinched: the target stops for half a beat and feels where |
 * | the gaze goes aside | the pull: [FIRST] of the wound at once and [MORE] of it every [BEAT] ticks, up to the whole of it |
 *
 * Out of sight, healed, or a blow to the holder: it lets go. The price is paid when the wound first opens, and not before.
 */
class MirrorCurse : ActiveAbility(AbilityIdentity.of("whitetower_mirror_curse")) {

    override val displayName: Component = Component.literal("Дзеркальне прокляття")

    override val spiritualityCost: Int = 150

    override fun cooldownSeconds(sequence: Sequence): Int = COOLDOWN_SECONDS

    override fun description(sequence: Sequence): Component = Component.literal(
        "Латунне дзеркало ловить відбиток ворога разом із його ранами. Защипніть рану на склі, потягніть, і вона розійдеться на тілі.\n" +
            "▪ Перше застосування: дзеркало показує того, на кого ви дивитесь, до ${RANGE.toInt()} бл.\n" +
            "▪ Друге: ви защипнули рану. Тепер різко відведіть погляд убік, це й буде потяг\n" +
            "▪ Повторює шкоду, яку ціль дістала за останні ${MEMORY / 20} с від будь-кого: від ${(FIRST * 100 * share(sequence, LEARNT)).roundToInt()}% до ${(100 * share(sequence, LEARNT)).roundToInt()}%, якщо тягнути 2 с\n" +
            "▪ Неушкодженого щипати нема за що\n" +
            "▪ Дзеркало відпускає, якщо ціль сховалась чи загоїлась або якщо вас ударили",
    )

    /** What somebody holds up. */
    private class Glass(var target: LivingEntity, val ticket: PendingCast, val inward: Boolean, val much: Float) {
        var stage = Stage.SHOWN
        var since = 0
        var unseen = 0
        var shown: List<Wound> = emptyList()
        var look: Vec3 = Vec3.ZERO
        var wound = 0f
        var opened = 0f
        var struck = false
    }

    override fun cast(context: CastContext): AbilityOutcome {
        val caster = context.caster
        val seen = context.targeting.lookingAt(RANGE)
        val held = glasses[caster.uuid]
        if (held != null) {
            // Another body before it: that one is in it now.
            if (held.stage == Stage.SHOWN && seen != null && seen !== held.target) {
                if (!visible(caster, seen)) return AbilityOutcome.failed("Скло лишається каламутним")
                held.target = seen
                held.since = 0
                show(caster, held)
                return AbilityOutcome.Awaiting()
            }
            if (held.stage != Stage.SHOWN || held.since < GATHER) return AbilityOutcome.failed("Дзеркало ще не готове")
            return if (pinch(caster, held)) AbilityOutcome.Awaiting() else AbilityOutcome.failed("На відбитку немає рани")
        }

        val target = seen ?: return AbilityOutcome.failed("Дзеркалу нема кого показувати")
        if (!visible(caster, target)) return AbilityOutcome.failed("Скло лишається каламутним")
        val glass = Glass(target, context.cast, target === caster, share(context.sequence, LEARNT).toFloat())
        glasses[caster.uuid] = glass
        val blow = context.events.on<IncomingDamage>(durationTicks = HELD + PINCHED + PULL + 40) {
            if (it.victim.uuid == caster.uuid && it.amount > 0 && it.attacker != null && it.attacker !== it.victim && glass.stage != Stage.SHOWN) glass.struck = true
        }
        context.session {
            var end = Stage.AWAY
            try {
                show(caster, glass)
                while (true) {
                    waitTicks(1)
                    val holder = owner?.takeIf { it === caster && it.isAlive } ?: return@session
                    glass.since++
                    end = step(holder, glass) ?: continue
                    return@session
                }
            } finally {
                blow.cancel()
                glasses.remove(caster.uuid, glass)
                glass.stage = end
                tell(caster, glass)
                Eyes.dim(caster)
                if (end == Stage.BROKEN) sound(caster, ModSounds.CHARM_BREAK, 0.9f, 0.7f)
            }
        }
        return AbilityOutcome.Awaiting()
    }

    /** One tick of it; what it ended with, once it has. */
    private fun step(caster: ServerPlayer, glass: Glass): Stage? {
        val target = glass.target
        if (!target.isAlive || target.level() !== caster.level()) return if (glass.stage == Stage.SHOWN) Stage.AWAY else Stage.BROKEN
        Eyes.light(caster, EyeGlow.TOWER)
        glass.unseen = if (visible(caster, target)) 0 else glass.unseen + 1
        return when (glass.stage) {
            Stage.SHOWN -> when {
                glass.unseen > BLIND || glass.since > HELD -> Stage.AWAY
                // Told to look at its own holder, it asks for no second word.
                glass.inward && glass.since >= GATHER -> if (pinch(caster, glass)) null else Stage.AWAY
                else -> { if (glass.since % 5 == 0 && Wounds.of(target) != glass.shown) show(caster, glass, fresh = false); null }
            }
            Stage.PINCHED -> when {
                glass.struck || glass.unseen > 0 || target.health >= target.maxHealth -> Stage.BROKEN
                glass.since > PINCHED -> Stage.AWAY
                glass.inward && glass.since >= HALF_BEAT || caster.lookAngle.dot(glass.look) <= ASIDE -> {
                    glass.stage = Stage.PULLED
                    glass.since = 0
                    glass.ticket.complete()
                    open(caster, glass, FIRST)
                    tell(caster, glass)
                    sound(target, ModSounds.RITE_TEAR, 1f, 0.7f)
                    if (glass.inward) Stage.BROKEN else null
                }
                else -> null
            }
            Stage.PULLED -> when {
                glass.struck || glass.unseen > 0 || target.health >= target.maxHealth -> Stage.BROKEN
                // The eyes came back: it is let go of.
                caster.lookAngle.dot(glass.look) > BACK -> Stage.BROKEN
                glass.since % BEAT != 0 -> null
                else -> {
                    open(caster, glass, MORE)
                    sound(target, ModSounds.RITE_TEAR, 0.7f, 0.8f + 0.4f * glass.since / PULL)
                    if (glass.since >= PULL) Stage.BROKEN else null
                }
            }
            else -> glass.stage
        }
    }

    private fun pinch(caster: ServerPlayer, glass: Glass): Boolean {
        glass.shown = Wounds.of(glass.target)
        glass.wound = glass.shown.sumOf { it.much.toDouble() }.toFloat()
        if (glass.wound < SCRATCH) return false
        if (glass.inward) glass.wound = glass.wound.coerceAtMost(OWN / FIRST)
        glass.stage = Stage.PINCHED
        glass.since = 0
        glass.look = caster.lookAngle
        Restraints.hold(glass.target, HALF_BEAT)
        tell(caster, glass)
        sound(glass.target, ModSounds.HEARTBEAT, 1f, 1.3f)
        sound(caster, ModSounds.PIECE_CLICK, 0.6f, 0.6f)
        return true
    }

    /** The wound comes open by one more [part] of what it was. */
    private fun open(caster: ServerPlayer, glass: Glass, part: Float) {
        val body = glass.target
        val sources = caster.level().damageSources()
        glass.opened += part
        val hurt = glass.wound * part * glass.much
        tearing = true
        try {
            // It is the same wound and not a new blow: no breath is given between.
            body.invulnerableTime = 0
            if (glass.inward) body.hurtServer(caster.level(), sources.magic(), hurt.coerceAtMost(body.health - 1f).coerceAtLeast(0f))
            else body.hurtServer(caster.level(), sources.indirectMagic(caster, caster), hurt)
        } finally {
            tearing = false
        }
    }

    private fun visible(caster: ServerPlayer, body: LivingEntity): Boolean =
        body === caster || !body.isInvisible && !AntiDivination.hides(body.uuid) && caster.distanceToSqr(body) <= LOST * LOST && caster.hasLineOfSight(body)

    /** [fresh]: another body has come into the glass. */
    private fun show(caster: ServerPlayer, glass: Glass, fresh: Boolean = true) {
        glass.shown = Wounds.of(glass.target)
        tell(caster, glass)
        if (fresh) sound(caster, ModSounds.BRASS_TOLL, 0.35f, 1.5f)
    }

    private fun tell(caster: ServerPlayer, glass: Glass) =
        ModChannels.TOWER.sendTo((PlayerLookup.tracking(caster) + caster).distinct(), Mirror(caster.id, glass.target.id, glass.stage, glass.shown))

    private fun sound(at: LivingEntity, sound: SoundEvent, volume: Float, pitch: Float) =
        at.level().playSound(null, at.x, at.eyeY, at.z, sound, SoundSource.PLAYERS, volume, pitch)

    /** What has been done to every body lately, and where on it. */
    private object Wounds {
        private class Done(val tick: Long, val wound: Wound)

        private val done = HashMap<UUID, ArrayDeque<Done>>()

        fun note(body: LivingEntity, source: DamageSource, taken: Float) {
            val from = source.sourcePosition
            val side = if (from == null) 0f else Mth.wrapDegrees((Mth.atan2(from.z - body.z, from.x - body.x) * Mth.RAD_TO_DEG).toFloat() - 90f - body.yBodyRot)
            // A shot is where it came in; a blow falls about the breast, not twice in one place.
            val shot = source.directEntity?.takeIf { it !== source.entity }
            val high = if (shot != null) ((shot.y - body.y) / body.bbHeight).toFloat() else 0.56f + body.random.nextFloat() * 0.18f
            val own = done.getOrPut(body.uuid, ::ArrayDeque)
            own.addLast(Done(AbilityServices.scheduling.tick, Wound(taken, side, high.coerceIn(0.2f, 0.9f))))
            if (own.size > MOST) own.removeFirst().let { own[0] = Done(own[0].tick, own[0].wound.copy(much = own[0].wound.much + it.wound.much)) }
            if (done.size > CROWD) sweep()
        }

        private fun sweep() = done.values.removeIf { it.last().tick < AbilityServices.scheduling.tick - MEMORY }

        /** What of it is still open: healed is healed, the oldest first. */
        fun of(body: LivingEntity): List<Wound> {
            val own = done[body.uuid] ?: return emptyList()
            val since = AbilityServices.scheduling.tick - MEMORY
            while (own.isNotEmpty() && own.first().tick < since) own.removeFirst()
            if (own.isEmpty()) { done.remove(body.uuid); return emptyList() }
            var left = body.maxHealth - body.health
            return own.reversed().mapNotNull { it.wound.copy(much = it.wound.much.coerceAtMost(left)).takeIf { w -> w.much > 0.01f }?.also { w -> left -= w.much } }
        }

        fun clear() = done.clear()
    }

    companion object {
        private val glasses = HashMap<UUID, Glass>()
        /** What the mirror itself does is no new wound, or it would feed on itself. */
        private var tearing = false

        fun install() = ServerLivingEntityEvents.AFTER_DAMAGE.register { body, source, _, taken, _ -> if (taken > 0f && !tearing) Wounds.note(body, source, taken) }

        fun reset() {
            glasses.clear()
            Wounds.clear()
        }

        const val RANGE = 20.0
        /** The print holds on a little farther than it is caught. */
        private const val LOST = 28.0
        private const val COOLDOWN_SECONDS = 25
        /** How long a wound is fresh. */
        const val MEMORY = 200
        /** The mirror comes together. */
        const val GATHER = 12
        private const val HELD = 300
        private const val PINCHED = 80
        const val HALF_BEAT = 10
        const val PULL = 40
        const val BEAT = 10
        const val FIRST = 0.4f
        const val MORE = 0.15f
        private const val BLIND = 10
        private const val SCRATCH = 1f
        /** What one's own mirror may do to oneself, gone wrong. */
        private const val LEARNT = 5
        const val OWN = 6f
        private const val MOST = 8
        private const val CROWD = 256
        private val ASIDE = kotlin.math.cos(Math.toRadians(30.0))
        private val BACK = kotlin.math.cos(Math.toRadians(15.0))
    }
}
