package me.vangoo.mysteries.pathways.door.abilities

import me.vangoo.mysteries.effect.sound
import me.vangoo.domain.services.SequenceScaler
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.session
import me.vangoo.mysteries.event.Teleported
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.DoorKind
import me.vangoo.mysteries.net.payload.WorldEffectPayload
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Charges
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Step
import me.vangoo.mysteries.pathways.door.Passages
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.util.Mth
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.PositionMoveRotation
import net.minecraft.world.entity.Relative
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.UUID
import kotlin.math.atan2
import kotlin.math.ceil

/**
 * Door, Seq. 5 (Traveller): **Instant Step**.
 *
 * The Traveller's simplest power and their most frequent: fifteen blocks in the direction of the gaze, in a blink. Three
 * steps are always at hand and each comes back by itself, so a Traveller does not leave a fight with it but **circles in
 * it**: a step at somebody is a step behind their back, facing it, and where the Traveller was a moment ago an afterimage
 * still stands.
 *
 * ## A door, a passage, a door
 *
 * The first revisions teleported in the tick of the cast, and the power was a jump cut. Now space opens a pale door just
 * ahead of the Traveller and another at the landing, folds a passage between them — arch after arch of the door's own
 * outline — and the Traveller **rushes along it**: a few ticks of real motion, a sharp start easing into the arrival, the
 * body seen flying by everyone and the camera carried with it. A step shorter than [Step.SHORT] has the one leaf it comes
 * out of and nothing else, or three in a row would fill the sight with frames.
 *
 * The motion is the server pushing the player each tick ([ServerPlayer.hurtMarked] sends it to their own client, which
 * moves itself); the last tick puts them exactly on the landing. The turn to face whoever they stepped behind is the
 * client's own, frame by frame ([Step]): a view turned by packets goes round in jerks.
 *
 * ## A safe spot is searched for, not guaranteed
 *
 * The ray gives a point, and a point can be in lava, in a ceiling or in mid-air over a chasm. The search is the same as in
 * the plugin — up to three blocks down and up — and its reason for existing is the same: without it the power would
 * regularly kill its owner, and instead of "blink" the player would be thinking "or should I not blink into lava".
 *
 * Footing underneath is deliberately **not** required: otherwise stepping off a cliff would become impossible, and that is
 * half of what the power is for.
 */
class Blink : ActiveAbility(AbilityIdentity.of("door_blink")) {

    override val displayName: Component = Component.literal("Миттєвий крок")

    override val spiritualityCost: Int = 60

    /** How long one step takes to come back. The power itself is out of reach only when none is left ([spend]). */
    override fun cooldownSeconds(sequence: Sequence): Int = COOLDOWN_SECONDS

    override fun description(sequence: Sequence): Component = Component.literal(
        "Ривок крізь простір у бік погляду.\n" +
            "▪ Три кроки поспіль, кожен відновлюється ${COOLDOWN_SECONDS} с\n" +
            "▪ Дальність ${distance(sequence).toInt()} бл.; якщо на шляху стіна, станете перед нею\n" +
            "▪ Дивлячись на істоту, опинитесь у неї за спиною, обличчям до неї\n" +
            "▪ На шляху ще мить стоять ваші відбитки",
    )

    /** Where a step leads, and behind whose back it is, if anybody's. */
    private class Landing(val at: Vec3, val foe: LivingEntity?)

    override fun cast(context: CastContext): AbilityOutcome {
        val caster = context.caster
        val level = context.level
        val now = context.scheduling.tick
        // A page of a Scribe's notebook is one step and burns: it neither has steps in reserve nor takes them.
        val own = context.ability.identity == identity
        val stride = strides.getOrPut(caster.uuid) { Stride() }
        if (now < stride.busyUntil) return AbilityOutcome.failed("Ви ще не ступили")
        if (own && stride.left(now) == 0) return AbilityOutcome.failed("Простір ще не розправився")

        val reach = distance(context.sequence)
        val look = context.look
        val landing = behind(context, reach) ?: run {
            // A step back from the wall: the player does not fit exactly in its plane.
            val aim = caster.pick(reach, 1.0f, false).location.subtract(look.scale(CLEARANCE))
            Landing(safeSpot(level, aim) ?: return AbilityOutcome.failed("Там немає безпечного місця"), null)
        }

        val from = context.origin
        val ahead = horizontal(if (landing.foe == null) look else landing.at.subtract(from))
        // Whoever the step is aimed at is no news to the Traveller: only the ground itself is worth a warning then.
        val threat = Threat.beyond(caster, level, BlockPos.containing(landing.at)).takeIf { landing.foe == null || it == Threat.DEADLY } ?: Threat.NONE
        // Into lava or a pit the first cast only shows the door, red and trembling. Asked again at once, it means it.
        if (threat == Threat.DEADLY && !insists(caster.uuid, now)) {
            val door = from.add(ahead.scale(WARNING_GAP))
            doorway(context.scheduling, level, door, ahead, WARNING_TICKS, context.effects.pathwayColor.shade(PALE), DoorKind.BLINK)
            wary(caster, door)
            return AbilityOutcome.Awaiting()
        }

        val pale = context.effects.pathwayColor.shade(PALE)
        val way = from.distanceTo(landing.at)
        val flight = flightTicks(way)
        val opened = DoorKind.BLINK.opened
        stride.busyUntil = now + maxOf(BETWEEN_TICKS, opened + flight + 1)

        // Both doors open the way the Traveller goes: they push through the first, and the second shuts behind them — one
        // who turns round to face somebody has their back to its far side. The passage runs between the two.
        val arrival = landing.at.subtract(ahead.scale(if (landing.foe == null) DOOR_GAP else -DOOR_GAP))
        doorway(context.scheduling, level, arrival, ahead.reverse(), flight, pale, DoorKind.BLINK)
        if (way >= Step.SHORT) {
            val departure = from.add(ahead.scale(DOOR_GAP))
            doorway(context.scheduling, level, departure, ahead.reverse(), flight, pale, DoorKind.BLINK)
            passage(level, departure, arrival, pale, opened, flight)
            if (threat != Threat.NONE) wary(caster, departure)
        }
        if (threat != Threat.NONE) wary(caster, arrival)
        val (turn, tilt) = landing.foe?.let { facing(caster, landing.at, it) } ?: (0f to 0f)
        ModChannels.WORLD_EFFECT.sendTo(
            PlayerLookup.tracking(caster) + caster,
            Step(caster.id, from, landing.at, context.effects.pathwayColor.packed, opened, flight, turn, tilt),
        )
        sound(level, from, SoundEvents.AMETHYST_BLOCK_CHIME, 1.4f)

        context.session {
            // The door opens first, then they go.
            waitTicks(opened)
            val start = owner?.position() ?: return@session
            owner?.let { sound(it.level() as ServerLevel, start, SoundEvents.ILLUSIONER_MIRROR_MOVE, 1.3f) }
            try {
                for (tick in 1..flight) {
                    val traveller = owner ?: return@session
                    // Open loop: each tick's step along the curve, whatever the server last heard of
                    // where the client is — a late packet must not turn into a lurch.
                    val behind = WorldEffectPayload.Passage.travelled((tick - 1).toFloat() / flight)
                    val next = WorldEffectPayload.Passage.travelled(tick.toFloat() / flight)
                    traveller.deltaMovement = landing.at.subtract(start).scale((next - behind).toDouble())
                    traveller.hurtMarked = true
                    traveller.resetFallDistance()
                    waitTicks(1)
                }
            } finally {
                owner?.let {
                    // A flight, not a teleport: nobody but the blink itself knows space was opened here.
                    Passages.record(Teleported(it, it.level(), start, it.level(), landing.at))
                    arrive(it, landing.at)
                }
            }
        }

        if (own) {
            context.cast.complete()
            spend(context, stride, now)
        }
        return AbilityOutcome.Done()
    }

    // ── Steps at hand ───────────────────────────────────────────────────────────────

    /** The steps of one Traveller. They come back one after another, so when the last of them is back says how many there are. */
    private class Stride {
        var fullAt = 0L
        var busyUntil = 0L

        fun left(now: Long): Int = Charges.MAX - ceil((fullAt - now).coerceAtLeast(0) / CHARGE_TICKS.toDouble()).toInt()

        /** Ticks until the next step is back; 0 — none is missing. */
        fun next(now: Long): Int = (fullAt - now).coerceAtLeast(0).let { if (it == 0L) 0 else ((it - 1) % CHARGE_TICKS + 1).toInt() }
    }

    private val strides = HashMap<UUID, Stride>()

    /** Takes one step off; the power rests only when that was the last one, and only until the next is back. */
    private fun spend(context: CastContext, stride: Stride, now: Long) {
        val caster = context.caster
        stride.fullAt = maxOf(now, stride.fullAt) + CHARGE_TICKS
        val left = stride.left(now)
        val next = stride.next(now)
        context.cooldowns.clear(caster.uuid, identity)
        if (left == 0) context.cooldowns.set(caster.uuid, identity, ceil(next / TICKS_PER_SECOND.toDouble()).toInt())
        ModChannels.WORLD_EFFECT.sendTo(caster, Charges(left, next))
    }

    // ── Behind somebody's back ──────────────────────────────────────────────────────

    /**
     * The spot at the back of whoever the Traveller looks at: straight behind them, or as near to it as a wall or a pit lets.
     * `null` — they look at nobody, or there is no room behind.
     */
    private fun behind(context: CastContext, reach: Double): Landing? {
        val foe = context.targeting.lookingAt(reach) ?: return null
        val level = context.level
        val caster = context.caster
        val back = Vec3.directionFromRotation(0f, foe.yBodyRot).reverse().scale(foe.bbWidth / 2.0 + BEHIND)
        val chest = foe.position().add(0.0, foe.bbHeight * 0.5, 0.0)
        val spots = AROUND.map { foe.position().add(back.yRot(Math.toRadians(it).toFloat())) }.mapNotNull { spot ->
            val room = caster.boundingBox.move(spot.subtract(caster.position()))
            val at = if (level.noCollision(caster, room)) spot else safeSpot(level, spot) ?: return@mapNotNull null
            // Not through the wall they have their back to.
            val sight = ClipContext(chest, at.add(0.0, 1.0, 0.0), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, caster)
            if (level.clip(sight).type == HitResult.Type.MISS) at else null
        }
        val at = spots.firstOrNull { Threat.beyond(caster, level, BlockPos.containing(it)) != Threat.DEADLY } ?: spots.firstOrNull()
        return at?.let { Landing(it, foe) }
    }

    /** How far the Traveller's own sight has to turn and tilt to rest on [foe] from [at]. */
    private fun facing(caster: ServerPlayer, at: Vec3, foe: LivingEntity): Pair<Float, Float> {
        val off = foe.position().add(0.0, foe.bbHeight * 0.7, 0.0).subtract(at.add(0.0, caster.eyeHeight.toDouble(), 0.0))
        val yaw = Math.toDegrees(atan2(-off.x, off.z)).toFloat()
        val pitch = -Math.toDegrees(atan2(off.y, off.horizontalDistance())).toFloat()
        return Mth.wrapDegrees(yaw - caster.yRot) to pitch - caster.xRot
    }

    /** When each Traveller was last warned off. */
    private val warned = HashMap<UUID, Long>()

    private fun insists(id: UUID, now: Long): Boolean {
        val last = warned.put(id, now) ?: return false
        return now - last <= INSIST_TICKS
    }

    /** Puts the Traveller exactly on the landing, at rest — unless it was walled up on the way. */
    private fun arrive(traveller: ServerPlayer, landing: Vec3) {
        val level = traveller.level() as? ServerLevel ?: return
        traveller.deltaMovement = Vec3.ZERO
        traveller.hurtMarked = true
        traveller.resetFallDistance()
        // Not `teleportTo(x, y, z)`: that one keeps the client's own velocity (`Relative.DELTA`), and the
        // Traveller would sail on a few blocks past the landing. Here the velocity is set to nothing.
        if (fits(level, BlockPos.containing(landing)) != null || level.noCollision(traveller, traveller.boundingBox.move(landing.subtract(traveller.position())))) {
            // Already there for the server: what is left of a lagging flight must not count as a passage of its own.
            traveller.setPos(landing)
            traveller.connection.teleport(PositionMoveRotation(landing, Vec3.ZERO, 0f, 0f), Relative.ROTATION)
        }
        sound(level, landing, SoundEvents.AMETHYST_BLOCK_CHIME, 1.6f)
    }

    private fun sound(level: ServerLevel, at: Vec3, event: SoundEvent, pitch: Float) =
        level.playSound(null, at.x, at.y + 1.0, at.z, event, SoundSource.PLAYERS, 1.0f, pitch)

    /** About [SPEED] blocks a tick on average — fast enough to be a blink, slow enough to be seen. */
    private fun flightTicks(distance: Double): Int = ceil(distance / SPEED).toInt().coerceIn(MIN_FLIGHT, MAX_FLIGHT)

    private fun distance(sequence: Sequence): Double =
        scale(BASE_DISTANCE, sequence, SequenceScaler.ScalingStrategy.MODERATE).toDouble()

    private companion object {
        const val BASE_DISTANCE = 15

        /** A door that only warns: how far ahead it stands, for how long, and how soon the same cast counts as asked twice. */
        const val WARNING_GAP = 1.6
        const val WARNING_TICKS = 24
        const val INSIST_TICKS = 40
        const val COOLDOWN_SECONDS = 8
        const val CHARGE_TICKS = COOLDOWN_SECONDS * TICKS_PER_SECOND
        /** The least between two steps, however short they are. */
        const val BETWEEN_TICKS = 10
        /** How far behind a body one comes out, and where round it a spot is looked for, in the order of preference. */
        const val BEHIND = 1.3
        val AROUND = listOf(0.0, 35.0, -35.0, 70.0, -70.0)
        const val CLEARANCE = 0.6
        /** How far ahead of the Traveller the first door stands, and behind them the second. */
        const val DOOR_GAP = 0.6
        /**
         * Blocks a tick, on average. The curve starts at twice that, and the server takes a client
         * moving more than ten blocks a tick for a cheat — so it stays well under.
         */
        const val SPEED = 4.0
        const val MIN_FLIGHT = 3
        const val MAX_FLIGHT = 8
        /** The doors and the passage are paler than the pathway: space itself, not the Traveller's light. */
        const val PALE = 0.35
    }
}
