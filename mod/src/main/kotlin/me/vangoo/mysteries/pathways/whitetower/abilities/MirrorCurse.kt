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
import me.vangoo.mysteries.effect.lasting
import me.vangoo.mysteries.event.IncomingDamage
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.TowerPayload.Mirror
import me.vangoo.mysteries.net.payload.TowerPayload.Mirror.Stage
import me.vangoo.mysteries.net.payload.TowerPayload.Mirror.Wound
import me.vangoo.mysteries.pathways.common.AntiDivination
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import net.minecraft.util.Mth
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.entity.LivingEntity
import java.util.UUID
import kotlin.math.roundToInt

/**
 * White Tower, Seq. 5 (Mysticism Magister): **Mirror Curse** (plan, §7.9).
 *
 * Edwina caught her enemy's body in a brass mirror, pinched the print of it on the glass and pulled: the wound was the worse
 * for it at once. It does not strike by itself: it says again what has been done to the target in the last [MEMORY] ticks, by
 * anybody. Nothing done, nothing to pinch.
 *
 * It is held in the left hand while the right one fights: whoever is wounded and looked at is in it, alive, wounds and all.
 *
 * | word | |
 * |---|---|
 * | the first | the mirror comes together in [GATHER] ticks and is held for [HELD] |
 * | the second | the hand pinches the print, and the target stops for half a beat; [PINCHED] ticks later it is torn: [FIRST] of the wound at once, and it bleeds [MORE] every [BEAT] ticks for [BLEEDS] more |
 *
 * The longer it is held, the more there is to tear; but every blow to the holder leaves a crack, and the [CRACKS]th breaks it.
 * Out of sight, or healed, there is nothing to tear. The price is paid when the wound opens, and not before.
 */
class MirrorCurse : ActiveAbility(AbilityIdentity.of("whitetower_mirror_curse")) {

    override val displayName: Component = Component.literal("Дзеркальне прокляття")

    override val spiritualityCost: Int = 150

    override fun cooldownSeconds(sequence: Sequence): Int = COOLDOWN_SECONDS

    override fun description(sequence: Sequence): Component = Component.literal(
        "Латунне дзеркало в лівій руці ловить відбиток ворога разом із його ранами. Розірвіть рану на склі, і вона розійдеться на тілі.\n" +
            "▪ Перше застосування: дзеркало у вас на ${HELD / 20} с. Бийтеся далі, у ньому видно пораненого, на якого ви дивитесь, до ${RANGE.toInt()} бл.\n" +
            "▪ Друге: ви рвете рану. Ціль завмирає на пів секунди, до неї одразу вертається ${percent(sequence, FIRST)}% шкоди, яку вона дістала від будь-кого за останні ${MEMORY / 20} с, ще ${percent(sequence, 1 - FIRST)}% сходить кров'ю\n" +
            "▪ За раз не більше ${(MOST_OF_LIFE * 100).roundToInt()}% здоров'я цілі\n" +
            "▪ Кожен удар по вас лишає на склі тріщину, третій розбиває дзеркало\n" +
            "▪ Ціль рятується, якщо сховається чи загоїться",
    )

    private fun percent(sequence: Sequence, part: Float) = (part * 100 * share(sequence, LEARNT)).roundToInt()

    /** What somebody holds up. [alone]: it pinches by itself, for whoever has no second word to say; [inward] is turned on its own holder. */
    private class Glass(var target: LivingEntity, val ticket: PendingCast?, val inward: Boolean, val much: Float, val alone: Boolean = inward) {
        var stage = Stage.SHOWN
        var since = 0
        var unseen = 0
        var shown: List<Wound> = emptyList()
        var wound = 0f
        var cracks = 0
        /** Another one looked at instead, and for how long. */
        var other: LivingEntity? = null
        var turned = 0
    }

    override fun cast(context: CastContext): AbilityOutcome {
        val caster = context.caster
        glasses[caster.uuid]?.let { held ->
            if (held.stage != Stage.SHOWN || held.since < GATHER) return AbilityOutcome.failed("Дзеркало ще не готове")
            return if (pinch(caster, held)) AbilityOutcome.Awaiting() else AbilityOutcome.failed("На відбитку немає рани")
        }

        val target = context.targeting.lookingAt(RANGE) ?: return AbilityOutcome.failed("Дзеркалу нема кого показувати")
        if (!visible(caster, target)) return AbilityOutcome.failed("Скло лишається каламутним")
        val glass = Glass(target, context.cast, target === caster, share(context.sequence, LEARNT).toFloat())
        glasses[caster.uuid] = glass
        val blow = context.events.on<IncomingDamage>(durationTicks = HELD + PINCHED + 10) {
            if (it.victim.uuid == caster.uuid && it.amount > 0 && it.attacker != null && it.attacker !== it.victim) crack(caster, glass)
        }
        context.session {
            var end = Stage.AWAY
            try {
                show(caster, glass)
                while (true) {
                    waitTicks(1)
                    val holder = owner?.takeIf { it === caster && it.isAlive } ?: return@session
                    glass.since++
                    if (glass.stage == Stage.SHOWN && !glass.inward) follow(holder, glass, context.targeting.lookingAt(RANGE))
                    end = step(holder, glass) ?: continue
                    // Broken before it has torn anything, it cannot be had back at once.
                    if (end == Stage.BROKEN && glass.stage != Stage.PULLED) context.cooldowns.set(holder.uuid, identity, SHATTERED_SECONDS)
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

    /** The same mirror in a creature's hands: it looks for [WATCHED] ticks, pinches and tears, for [much] of the wound. One blow breaks it. */
    fun hold(caster: LivingEntity, target: LivingEntity, much: Float) {
        if (caster.uuid in glasses) return
        val glass = Glass(target, null, inward = false, much, alone = true)
        glasses[caster.uuid] = glass
        val blow = AbilityServices.events.scopeOf(caster.uuid, identity).on<IncomingDamage>(durationTicks = WATCHED + PINCHED + 10) {
            if (it.victim === caster && it.amount > 0 && it.attacker != null && it.attacker !== caster) glass.cracks = CRACKS
        }
        var end = Stage.AWAY
        show(caster, glass)
        lasting(AbilityServices.scheduling, HELD, 1, end = {
            blow.cancel()
            glasses.remove(caster.uuid, glass)
            glass.stage = end
            tell(caster, glass)
            Eyes.dim(caster)
            if (end == Stage.BROKEN) sound(caster, ModSounds.CHARM_BREAK, 0.9f, 0.7f)
        }) {
            glass.since++
            val over = if (!caster.isAlive || caster.isRemoved || Restraints.isRestrained(caster)) Stage.BROKEN else step(caster, glass)
            if (over != null) end = over
            over == null
        }
    }

    /** Whether [target] has anything to be pinched by, and can be seen. */
    fun sees(caster: LivingEntity, target: LivingEntity): Boolean =
        visible(caster, target) && Wounds.of(target).sumOf { it.much.toDouble() } >= SCRATCH * 3 && target.health < target.maxHealth

    /** Whoever is looked at for [TURN] ticks comes into the glass; one without a scratch does not push a wounded one out of it. */
    private fun follow(caster: LivingEntity, glass: Glass, seen: LivingEntity?) {
        val other = seen?.takeIf { it !== glass.target && visible(caster, it) && (Wounds.of(it).isNotEmpty() || Wounds.of(glass.target).isEmpty() || !glass.target.isAlive) }
        glass.turned = if (other != null && other === glass.other) glass.turned + 1 else 0
        glass.other = other
        if (other == null || glass.turned < TURN) return
        glass.target = other
        glass.unseen = 0
        show(caster, glass)
    }

    private fun crack(caster: LivingEntity, glass: Glass) {
        if (glass.stage == Stage.PULLED || glass.cracks >= CRACKS) return
        glass.cracks++
        tell(caster, glass)
        sound(caster, ModSounds.PLASTER_CRACK, 0.8f, 1.2f + 0.2f * glass.cracks)
    }

    /** One tick of it; what it ended with, once it has. */
    private fun step(caster: LivingEntity, glass: Glass): Stage? {
        val target = glass.target
        if (glass.stage == Stage.PULLED) return if (glass.since >= SNAP) Stage.BROKEN else null
        if (glass.cracks >= CRACKS) return Stage.BROKEN
        Eyes.light(caster, EyeGlow.TOWER)
        val gone = !target.isAlive || target.level() !== caster.level()
        glass.unseen = if (!gone && visible(caster, target)) 0 else glass.unseen + 1
        return when (glass.stage) {
            Stage.SHOWN -> when {
                // Whoever fell leaves it empty for the next one a while.
                glass.unseen > BLIND || glass.since > HELD -> Stage.AWAY
                glass.alone && glass.since >= (if (glass.inward) GATHER else WATCHED) -> if (pinch(caster, glass)) null else Stage.AWAY
                else -> { if (glass.since % 5 == 0 && Wounds.of(target) != glass.shown) show(caster, glass, fresh = false); null }
            }
            Stage.PINCHED -> when {
                glass.unseen > 0 || target.health >= target.maxHealth -> Stage.BROKEN
                glass.since < PINCHED -> null
                else -> {
                    glass.stage = Stage.PULLED
                    glass.since = 0
                    glass.ticket?.complete()
                    open(caster, glass, FIRST)
                    tell(caster, glass)
                    sound(target, ModSounds.RITE_TEAR, 1f, 0.7f)
                    if (!glass.inward) bleed(caster, glass)
                    null
                }
            }
            else -> glass.stage
        }
    }

    private fun pinch(caster: LivingEntity, glass: Glass): Boolean {
        if (!glass.target.isAlive || !visible(caster, glass.target)) return false
        glass.shown = Wounds.of(glass.target)
        val wound = glass.shown.sumOf { it.much.toDouble() }.toFloat()
        if (wound < SCRATCH) return false
        glass.wound = minOf(wound * glass.much, glass.target.maxHealth * MOST_OF_LIFE)
        if (glass.inward) glass.wound = glass.wound.coerceAtMost(OWN / FIRST)
        glass.stage = Stage.PINCHED
        glass.since = 0
        Restraints.hold(glass.target, HALF_BEAT)
        tell(caster, glass)
        sound(glass.target, ModSounds.HEARTBEAT, 1f, 1.3f)
        sound(caster, ModSounds.PIECE_CLICK, 0.6f, 0.6f)
        return true
    }

    /** The mirror is gone and the hands are free: the wound runs by itself, till it is healed. */
    private fun bleed(caster: LivingEntity, glass: Glass) = lasting(AbilityServices.scheduling, BLEEDS, BEAT) { age ->
        val body = glass.target
        val runs = body.isAlive && !caster.isRemoved && body.level() === caster.level() && body.health < body.maxHealth
        if (runs) {
            open(caster, glass, MORE)
            sound(body, ModSounds.RITE_TEAR, 0.45f, 1f + 0.4f * age / BLEEDS)
        }
        runs
    }

    /** The wound comes open by one more [part] of what it was. */
    private fun open(caster: LivingEntity, glass: Glass, part: Float) {
        val body = glass.target
        val level = caster.level() as ServerLevel
        val sources = level.damageSources()
        val hurt = glass.wound * part
        val (moved, marked) = body.deltaMovement to body.hurtMarked
        tearing = true
        try {
            // It is the same wound and not a new blow: no breath is given between.
            body.invulnerableTime = 0
            if (glass.inward) body.hurtServer(level, sources.magic(), hurt.coerceAtMost(body.health - 1f).coerceAtLeast(0f))
            else body.hurtServer(level, sources.indirectMagic(caster, caster), hurt)
        } finally {
            tearing = false
        }
        // Nobody has struck it, and nothing throws it back.
        body.deltaMovement = moved
        body.hurtMarked = marked
    }

    private fun visible(caster: LivingEntity, body: LivingEntity): Boolean =
        body === caster || !body.isInvisible && !AntiDivination.hides(body.uuid) && caster.distanceToSqr(body) <= LOST * LOST && caster.hasLineOfSight(body)

    /** [fresh]: another body has come into the glass. */
    private fun show(caster: LivingEntity, glass: Glass, fresh: Boolean = true) {
        glass.shown = Wounds.of(glass.target)
        tell(caster, glass)
        if (fresh) sound(caster, ModSounds.BRASS_TOLL, 0.35f, 1.5f)
    }

    private fun tell(caster: LivingEntity, glass: Glass) =
        ModChannels.TOWER.sendTo((PlayerLookup.tracking(caster) + listOfNotNull(caster as? ServerPlayer)).distinct(), Mirror(caster.id, glass.target.id, glass.stage, glass.shown, glass.cracks))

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
        private const val SHATTERED_SECONDS = 8
        /** How long a wound is fresh. */
        const val MEMORY = 200
        /** The mirror comes together. */
        const val GATHER = 6
        const val HELD = 200
        /** From the pinch to the tear. */
        const val PINCHED = 8
        const val HALF_BEAT = 10
        /** How long a creature looks into it before it pinches: time to be gone from its eyes. */
        const val WATCHED = 30
        /** From the tear till the glass cracks in two. */
        private const val SNAP = 6
        const val BLEEDS = 40
        private const val BEAT = 10
        const val FIRST = 0.7f
        private const val MORE = (1 - FIRST) * BEAT / BLEEDS
        /** What share of a body's whole life one tear may take: many hands may have made the wound. */
        const val MOST_OF_LIFE = 0.4f
        const val CRACKS = 3
        private const val TURN = 4
        private const val BLIND = 30
        private const val SCRATCH = 1f
        private const val LEARNT = 5
        /** What one's own mirror may do to oneself, gone wrong. */
        const val OWN = 6f
        private const val MOST = 8
        private const val CROWD = 256
    }
}
