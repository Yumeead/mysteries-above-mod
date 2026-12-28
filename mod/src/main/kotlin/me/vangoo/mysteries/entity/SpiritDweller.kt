package me.vangoo.mysteries.entity

import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.world.SpiritWorld
import net.minecraft.network.syncher.EntityDataAccessor
import net.minecraft.network.syncher.EntityDataSerializers
import net.minecraft.network.syncher.SynchedEntityData
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.InterpolationHandler
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.Level
import net.minecraft.world.level.gamerules.GameRules
import net.minecraft.world.level.storage.ValueInput
import net.minecraft.world.level.storage.ValueOutput
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.UUID
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * One who lives in the Spirit World (Door plan, §4.3, the novel's chapters 546–547): the **Eye** without a head, the
 * **jellyfish** with lights running down its tentacles, and the headless **lady** on the spire of her castle.
 *
 * ## The rule of the gaze
 *
 * They do not hunt; they are *noticed*. Whoever looks at one for longer than [GAZE_TICKS] is looked back at, and then:
 *
 * | who | what it does | how it ends |
 * |---|---|---|
 * | Eye | swims up to one's face and presses on the mind | turn away and keep turned away |
 * | jellyfish | a tentacle takes hold and drags one in, ever harder; it stings | tear loose with a blink, get far enough before it pulls its hardest, or leave by a door |
 * | lady | nothing: four heads blink, she turns after one | |
 *
 * A shaken mind draws them twice as fast. What gives it away beforehand is [interest]: the client lights the dweller's
 * edges with it and lets the sea's own sound die down.
 *
 * It is nobody's target and nothing hits it: it is a part of the place. The look is the client's (`SpiritBodies`).
 */
class SpiritDweller(type: EntityType<out SpiritDweller>, level: Level) : Entity(type, level) {

    /** [radius] — how big it is to the eye: what counts as looking at it. */
    enum class Kind(val radius: Double) { EYE(2.4), JELLYFISH(6.5), LADY(2.0) }

    private val interpolation = InterpolationHandler(this, 3)

    init {
        noPhysics = true
        isNoGravity = true
    }

    var kind: Kind
        get() = Kind.entries[entityData.get(KIND)]
        set(value) = entityData.set(KIND, value.ordinal)

    /** Who holds its attention now, or `null`. */
    val watcher: Player? get() = level().getEntity(entityData.get(WATCHER)) as? Player

    /** 0 it has noticed nobody, 1 it is about to come. */
    val interest: Float get() = entityData.get(INTEREST) / 100f

    /** It has come for its [watcher]. */
    var hunting: Boolean
        get() = entityData.get(HUNTING)
        private set(value) = entityData.set(HUNTING, value)

    /** It is melting away. */
    val leaving: Boolean get() = entityData.get(LEAVING)

    override fun defineSynchedData(builder: SynchedEntityData.Builder) {
        builder.define(KIND, 0).define(WATCHER, NOBODY).define(INTEREST, 0).define(HUNTING, false).define(LEAVING, false)
    }

    // ── the client's own clocks ─────────────────────────────────────────────

    /** Ticks since it came for someone, since it began to go; and how it swims, for its body to trail behind. */
    var huntAge = 0
        private set
    var leaveAge = 0
        private set
    var drift: Vec3 = Vec3.ZERO
        private set

    /** The way it faces: where it swims, and more and more towards the one it has noticed. */
    private var look = Vec3(0.0, 0.0, 1.0)
    private var lookWas = look

    fun facing(partial: Float): Vec3 = lookWas.lerp(look, partial.toDouble()).normalize()

    private fun face() {
        lookWas = look
        val lady = kind == Kind.LADY
        val other = if (lady) level().getNearestPlayer(this, LADY_SEES) else watcher
        val to = other?.eyePosition?.subtract(position())?.let { if (lady) it.multiply(1.0, 0.0, 1.0) else it }
        val way = if (drift.lengthSqr() > 1e-4) drift.normalize() else look
        val share = if (lady || hunting) 1.0 else min(1.0, interest * 1.6)
        val goal = if (to == null || to.lengthSqr() < 1e-4) way else way.lerp(to.normalize(), share)
        look = look.lerp(goal, if (lady) 0.05 else 0.14).let { if (it.lengthSqr() < 1e-4) goal.add(0.01, 0.0, 0.01) else it }.normalize()
    }

    private fun follow() {
        val was = position()
        interpolation.interpolate()
        drift = drift.lerp(position().subtract(was), 0.12)
        huntAge = if (hunting) huntAge + 1 else 0
        leaveAge = if (leaving) leaveAge + 1 else 0
        face()
        val prey = watcher ?: return
        // The pull is felt where the body is flown, on its own client: sent as a velocity it would overrule the keys.
        if (hunting && kind == Kind.JELLYFISH && prey.isLocalPlayer) {
            prey.addDeltaMovement(position().subtract(prey.position()).normalize().scale(pull(huntAge)))
        }
    }

    // ── the server's mind ───────────────────────────────────────────────────

    private val gazes = HashMap<UUID, Int>()
    private var heading = Vec3.ZERO
    private var prey: UUID? = null
    private var age = 0
    private var held = 0
    private var averted = 0
    private var bites = 0
    private var lastSeen: Vec3? = null
    private var gone = 0

    /** Sets it swimming past [near] rather than at it. */
    fun passBy(near: Vec3) {
        val to = near.subtract(position()).multiply(1.0, 0.0, 1.0).normalize()
        val aside = PASS_ASIDE + random.nextDouble() * PASS_ASIDE
        val goal = near.add(-to.z * aside * if (random.nextBoolean()) 1 else -1, 0.0, to.x * aside)
        heading = goal.subtract(position()).normalize()
    }

    override fun tick() {
        super.tick()
        val level = level() as? ServerLevel ?: return follow()
        if (kind == Kind.LADY) return
        age++
        if (leaving) {
            swim(heading.scale(FLEE_SPEED))
            if (++gone > LEAVE_TICKS) discard()
            return
        }
        if (age % 20 == 0 && level.players().none { it.distanceToSqr(this) < TOO_FAR * TOO_FAR }) return discard()
        val taken = prey?.let(level::getPlayerByUUID) as? ServerPlayer
        when {
            prey == null -> wander(level)
            taken == null || !taken.isAlive || taken.isSpectator -> leave()
            kind == Kind.EYE -> stare(taken)
            hunting -> drag(taken)
            else -> close(taken)
        }
    }

    private fun wander(level: ServerLevel) {
        if (heading == Vec3.ZERO) heading = Vec3.directionFromRotation(0f, random.nextFloat() * 360f)
        swim(heading.scale(if (kind == Kind.EYE) EYE_SPEED else JELLYFISH_SPEED).add(0.0, BOB * sin(age * 0.05), 0.0))
        if (age > LIFE_TICKS && interest == 0f) return leave()

        var most = 0
        var who: ServerPlayer? = null
        for (player in level.players()) {
            if (player.isSpectator) continue
            val limit = if (shaken(player)) GAZE_TICKS / 2 else GAZE_TICKS
            val before = gazes[player.uuid] ?: 0
            val now = if (seenBy(player)) before + 1 else max(0, before - GAZE_FADE)
            gazes[player.uuid] = now
            val share = now * 100 / limit
            if (share > most) { most = share; who = player }
        }
        entityData.set(INTEREST, most.coerceAtMost(100))
        entityData.set(WATCHER, who?.id ?: NOBODY)
        if (who != null && most >= 100) come(who)
    }

    /** [player] looks at it: it lies within its own size of the middle of their view, and nothing stands between. */
    fun seenBy(player: ServerPlayer): Boolean {
        val eye = player.eyePosition
        val to = position().subtract(eye)
        val far = to.length()
        if (far > NOTICED_FROM || far < 1e-3) return false
        val spread = asin(min(1.0, kind.radius / far)) + GAZE_MARGIN
        if (player.lookAngle.dot(to.scale(1 / far)) < cos(min(spread, 1.2))) return false
        val sight = level().clip(ClipContext(eye, position(), ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, player))
        return sight.type == HitResult.Type.MISS
    }

    private fun come(player: ServerPlayer) {
        prey = player.uuid
        held = 0
        averted = 0
        bites = 0
        lastSeen = null
        entityData.set(INTEREST, 100)
        hunting = kind == Kind.EYE
        privateSound(player, player.eyePosition, ModSounds.SPIRIT_GAZE, 1f, 1f)
    }

    /** The jellyfish, noticed from afar, first swims within a tentacle's reach; turned away from by then, it swims by. */
    private fun close(player: ServerPlayer) {
        val far = player.position().distanceTo(position())
        averted = if (seenBy(player)) 0 else averted + 1
        if (averted > AVERTED_TICKS || far > NOTICED_FROM) return leave()
        if (far > GRASP_REACH) return swim(player.position().subtract(position()).normalize().scale(JELLYFISH_HASTE))
        hunting = true
        SpiritDwellers.held += player.uuid
        privateSound(player, player.eyePosition, ModSounds.SPIRIT_GRASP, 1f, 1f)
    }

    /** The Eye before one's face, for as long as one goes on looking. */
    private fun stare(player: ServerPlayer) {
        held++
        val to = player.eyePosition.subtract(position())
        val far = to.length()
        swim(to.normalize().scale(((far - EYE_REACH) * 0.16).coerceIn(-0.4, EYE_HASTE)))
        val facing = player.lookAngle.dot(to.normalize().reverse()) > FACING
        averted = if (facing) max(0, averted - 2) else averted + 1
        if (averted > AVERTED_TICKS || held > EYE_PATIENCE) return leave()
        if (facing && far < EYE_REACH + 4 && held % 20 == 0) press(player, EYE_PRESS)
    }

    /** The jellyfish's hold: the pull itself is the client's ([follow]); here is what it costs and what breaks it. */
    private fun drag(player: ServerPlayer) {
        held++
        val far = player.position().distanceTo(position())
        val was = lastSeen
        lastSeen = player.position()
        // Nobody flies like that in its hold: they went through space.
        val torn = was != null && held > SPENT_TICKS && was.distanceTo(player.position()) > TORN_AT
        if (torn || far > HOLD_REACH) return leave()
        swim(player.position().subtract(position()).normalize().scale(if (far > BITE_REACH) CREEP else 0.0))
        if (far > BITE_REACH || held % BITE_TICKS != 0) return
        // It feeds on the mind and lets the body live: what it holds is worth more to it alive.
        press(player, BITE_PRESS)
        if (player.health > BITE_SPARES) player.hurtServer(level() as ServerLevel, damageSources().magic(), BITE)
        if (++bites >= BITES) leave()
    }

    /** What it does to a mind: a Beyonder's grip on it slips; an ordinary guest's senses do. */
    private fun press(player: ServerPlayer, amount: Int) {
        val beyonder = AbilityServices.beyonders.of(player.uuid)
        if (beyonder != null) {
            // The heart that answers is the client's own: it beats for every loss of sanity.
            beyonder.increaseSanityLoss(amount)
        } else {
            player.addEffect(MobEffectInstance(MobEffects.NAUSEA, 120, 0, true, false))
            privateSound(player, player.eyePosition, ModSounds.HEARTBEAT, 1f, 0.9f)
        }
    }

    /** It has had enough, or has been left with nothing: it swims off and melts away. */
    fun leave() {
        if (leaving) return
        release()
        val from = watcher?.position()
        if (from != null) heading = position().subtract(from).normalize()
        hunting = false
        entityData.set(INTEREST, 0)
        entityData.set(LEAVING, true)
    }

    private fun release() {
        prey?.let { SpiritDwellers.held -= it }
        prey = null
    }

    override fun remove(reason: RemovalReason) {
        release()
        super.remove(reason)
    }

    private fun swim(step: Vec3) {
        val y = (this.y + step.y).coerceIn(SpiritWorld.DEPTHS, SpiritWorld.HEIGHTS)
        setPos(x + step.x, y, z + step.z)
        if (step.horizontalDistanceSqr() > 1e-6) yRot = Math.toDegrees(-atan2(step.x, step.z)).toFloat()
    }

    private fun shaken(player: ServerPlayer): Boolean =
        AbilityServices.beyonders.of(player.uuid)?.sanityLoss?.let { it.scale > SHAKEN } == true

    // ── what a part of the place is and is not ──────────────────────────────

    override fun getInterpolation(): InterpolationHandler = interpolation

    override fun hurtServer(level: ServerLevel, source: DamageSource, amount: Float): Boolean = false

    /** Its box says nothing of its size: vanilla would stop drawing it at sixty blocks. */
    override fun shouldRenderAtSqrDistance(distance: Double): Boolean = distance < SEEN_TO * SEEN_TO

    /** Only the lady stays with her castle; the rest come and go with those who look. */
    override fun shouldBeSaved(): Boolean = kind == Kind.LADY && super.shouldBeSaved()

    override fun readAdditionalSaveData(input: ValueInput) {
        kind = Kind.entries.firstOrNull { it.name == input.getStringOr(KIND_TAG, "") } ?: Kind.EYE
    }

    override fun addAdditionalSaveData(output: ValueOutput) = output.putString(KIND_TAG, kind.name)

    companion object {
        private val KIND: EntityDataAccessor<Int> = SynchedEntityData.defineId(SpiritDweller::class.java, EntityDataSerializers.INT)
        private val WATCHER: EntityDataAccessor<Int> = SynchedEntityData.defineId(SpiritDweller::class.java, EntityDataSerializers.INT)
        private val INTEREST: EntityDataAccessor<Int> = SynchedEntityData.defineId(SpiritDweller::class.java, EntityDataSerializers.INT)
        private val HUNTING: EntityDataAccessor<Boolean> = SynchedEntityData.defineId(SpiritDweller::class.java, EntityDataSerializers.BOOLEAN)
        private val LEAVING: EntityDataAccessor<Boolean> = SynchedEntityData.defineId(SpiritDweller::class.java, EntityDataSerializers.BOOLEAN)

        private const val KIND_TAG = "Kind"
        private const val NOBODY = -1

        /** The novel's three seconds, and how much faster looking away undoes it. */
        const val GAZE_TICKS = 60
        private const val GAZE_FADE = 3
        private const val GAZE_MARGIN = 0.035
        private const val NOTICED_FROM = 96.0

        /** Sanity loss past which one draws them twice as fast. */
        private const val SHAKEN = 40

        /** How long it takes to come out of the colours and to melt back. */
        const val APPEAR_TICKS = 50
        const val LEAVE_TICKS = 50

        private const val LADY_SEES = 90.0
        private const val SEEN_TO = 256.0
        private const val LIFE_TICKS = 900
        private const val TOO_FAR = 170.0
        private const val PASS_ASIDE = 13.0
        private const val EYE_SPEED = 0.26
        private const val JELLYFISH_SPEED = 0.17
        private const val FLEE_SPEED = 0.45
        private const val BOB = 0.03

        private const val EYE_REACH = 3.6
        private const val EYE_HASTE = 1.1
        private const val EYE_PRESS = 2
        private const val EYE_PATIENCE = 400
        private const val FACING = 0.35
        private const val AVERTED_TICKS = 25

        private const val JELLYFISH_HASTE = 0.55
        private const val GRASP_REACH = 32.0
        private const val HOLD_REACH = 46.0
        private const val CREEP = 0.05
        private const val TORN_AT = 1.6
        /** What speed they came with has run out by then. */
        private const val SPENT_TICKS = 15
        const val BITE_REACH = 9.5
        const val BITE_TICKS = 22
        private const val BITES = 4
        private const val BITE_PRESS = 5
        private const val BITE = 3f
        private const val BITE_SPARES = 7f

        /**
         * Blocks a tick, each tick, towards the jellyfish. A body in its hold flies at 0.02 a tick, so at first
         * one still gets away, and after three seconds no longer.
         */
        fun pull(huntAge: Int): Double = 0.006 + 0.022 * min(1.0, huntAge / 90.0)
    }
}

/** Who swims past those that are in the Spirit World. */
object SpiritDwellers {

    /** Those a jellyfish has hold of: they fly at a crawl ([me.vangoo.mysteries.world.Otherworlds.drift]). */
    val held = HashSet<UUID>()

    private val arrived = HashMap<UUID, Int>()

    fun tick(spirit: ServerLevel) {
        val now = spirit.server.tickCount
        if (now % PERIOD != 0 || !spirit.gameRules.get(GameRules.SPAWN_MOBS)) return
        arrived.keys.removeIf { id -> spirit.players().none { it.uuid == id } }
        for (player in spirit.players()) {
            if (player.isSpectator) continue
            // The newcomer sees the sea first, and only then who is in it.
            if (now - arrived.getOrPut(player.uuid) { now } < CALM_TICKS || spirit.random.nextInt(CHANCE) != 0) continue
            val near = spirit.getEntitiesOfClass(SpiritDweller::class.java, player.boundingBox.inflate(CROWD_REACH)) { it.kind != SpiritDweller.Kind.LADY }
            if (near.size >= CROWD) continue
            val jellyfish = near.none { it.kind == SpiritDweller.Kind.JELLYFISH } && spirit.random.nextInt(3) == 0
            spawn(spirit, player, if (jellyfish) SpiritDweller.Kind.JELLYFISH else SpiritDweller.Kind.EYE)
        }
    }

    /** Out of the colours ahead of [player], far enough to be only a shape, and on its way past them. */
    private fun spawn(spirit: ServerLevel, player: ServerPlayer, kind: SpiritDweller.Kind) {
        val random = spirit.random
        val way = Vec3.directionFromRotation(0f, player.yRot + (random.nextFloat() - 0.5f) * SPAWN_ARC)
        val at = player.position().add(way.scale(SPAWN_NEAR + random.nextDouble() * SPAWN_SPREAD)).add(0.0, (random.nextDouble() - 0.4) * SPAWN_RISE, 0.0)
        if (!spirit.isLoaded(net.minecraft.core.BlockPos.containing(at))) return
        val dweller = SpiritDweller(ModEntities.SPIRIT_DWELLER, spirit)
        dweller.kind = kind
        dweller.setPos(at.x, at.y.coerceIn(SpiritWorld.DEPTHS, SpiritWorld.HEIGHTS), at.z)
        dweller.passBy(player.position())
        spirit.addFreshEntity(dweller)
    }

    fun reset() {
        held.clear()
        arrived.clear()
    }

    private const val PERIOD = 20
    private const val CALM_TICKS = 100
    private const val CHANCE = 3
    private const val CROWD = 3
    private const val CROWD_REACH = 130.0
    private const val SPAWN_NEAR = 55.0
    private const val SPAWN_SPREAD = 25.0
    private const val SPAWN_ARC = 200f
    private const val SPAWN_RISE = 36.0
}
