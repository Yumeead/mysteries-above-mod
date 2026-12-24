package me.vangoo.mysteries.pathways.door.abilities

import me.vangoo.domain.PathwayBranding
import me.vangoo.domain.valueobjects.RgbColor
import me.vangoo.mysteries.ability.context.Scheduling
import me.vangoo.mysteries.effect.douse
import me.vangoo.mysteries.effect.flare
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.DoorEnd
import me.vangoo.mysteries.net.payload.DoorKind
import me.vangoo.mysteries.net.payload.WorldEffectPayload
import me.vangoo.mysteries.pathways.door.Door
import me.vangoo.mysteries.schedule.TaskHandle
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.BlockParticleOption
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.server.level.ServerLevel
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.PositionMoveRotation
import net.minecraft.world.entity.Relative
import net.minecraft.server.level.ServerPlayer
import me.vangoo.mysteries.ability.SelectiveVisibility
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.Vec3
import kotlin.math.atan2

/**
 * The Door pathway's shared layer: **the door itself**.
 *
 * Three ask for it — `DoorOpening` (both ends of a passage through a wall), `TravellersDoor` (the
 * entrance into space and the way back out) and `Blink` (a door at either end of the passage the
 * Traveller rushes through).
 *
 * ## One packet, built by the client
 *
 * The door is a single [WorldEffectPayload.Door], and each client builds it frame by frame as a
 * function of its age (`client/render/Doors`): a crack runs round the arch, the leaves swing open
 * on the jambs and stop dead, a corridor recedes behind them deeper than the wall is thick, and
 * once they shut a hairline scar goes out pixel by pixel. Its phases are [DoorKind]'s, shared, so
 * the server knows to the tick when a door stands open.
 *
 * The first revisions drew the door from the server out of glyph particles: about 57 packets every
 * two ticks per door, and an outline of dots that could never become a surface, let alone swing.
 *
 * ## What stays on the server
 *
 * What must be the same for everyone: the real light in front of the threshold ([flare]) and the
 * sound — the Door's amethyst chime while it opens and a stone click when it shuts.
 */
internal fun doorway(
    scheduling: Scheduling,
    level: ServerLevel,
    /** The middle of the threshold, on the floor; for a door in a wall, on the wall's face. */
    footing: Vec3,
    /** The horizontal direction **into** the door — into the wall, or the way one steps through. */
    facing: Vec3,
    /** How long it stands open, once open. */
    holdTicks: Int,
    color: RgbColor,
    kind: DoorKind = DoorKind.FREE,
    /** How far its corridor runs in; 0 — nothing behind it. */
    depth: Float = 0f,
    /** The glow at the corridor's end: the colour of where the door leads. */
    far: RgbColor = color.shade(FAR_SHADE),
    /** What is to be seen at that end. */
    end: DoorEnd = DoorEnd.GLOW,
    /** How many times larger than a person's it is ([doorFor]). */
    scale: Float = 1f,
): Standing {
    require(holdTicks >= 0) { "Двері не можуть стояти від'ємний час: $holdTicks" }
    val into = horizontal(facing)
    ModChannels.WORLD_EFFECT.sendTo(
        PlayerLookup.around(level, footing, AUDIENCE),
        WorldEffectPayload.Door(footing, atan2(into.z, into.x).toFloat(), kind, holdTicks, depth, color.packed, far.packed, end, scale),
    )

    val shut = kind.shut(holdTicks)
    // A door that only blinks past lights nothing worth a block.
    val lit = if (shut < LIT_FROM) null
    else flare(scheduling, level, BlockPos.containing(footing.add(into.scale(-0.5)).add(0.0, 1.0, 0.0)), shut, DOOR_LIGHT)
    if (kind.cut == 0) return Standing(scheduling, level, footing, kind, lit, null)

    // Three notes while it opens, rising: they mark that the line has set off, not every step of it.
    for ((i, tick) in (0 until kind.opened step CHIME_EVERY).withIndex()) {
        later(scheduling, tick) { sound(level, footing, SoundEvents.AMETHYST_BLOCK_CHIME, 0.45f, OPEN_PITCH + i * OPEN_PITCH_STEP) }
    }
    return Standing(scheduling, level, footing, kind, lit, scheduling.after(shut) { clickShut(level, footing) })
}

/** A door that stands, for whoever has to shut it before its time or hold it a little past it. */
internal class Standing(
    private val scheduling: Scheduling,
    private val level: ServerLevel,
    val footing: Vec3,
    private val kind: DoorKind,
    private val lit: BlockPos?,
    private var click: TaskHandle?,
) {
    /** It stands [ticks] more, and shuts. */
    fun shut(ticks: Int) {
        ModChannels.WORLD_EFFECT.sendTo(PlayerLookup.around(level, footing, AUDIENCE), WorldEffectPayload.Shut(footing, ticks))
        click?.cancel()
        click = scheduling.after(ticks + kind.close) {
            clickShut(level, footing)
            lit?.let { douse(level, it) }
        }
    }
}

private fun clickShut(level: ServerLevel, footing: Vec3) = sound(level, footing, SoundEvents.STONE_BUTTON_CLICK_OFF, 0.7f, CLOSE_PITCH)

/**
 * The passage a blink folds through space from [from] to [to]: it builds itself out over [delay]
 * ticks and is rushed along for [flight]. One packet; the client draws it.
 */
internal fun passage(level: ServerLevel, from: Vec3, to: Vec3, color: RgbColor, delay: Int, flight: Int) {
    ModChannels.WORLD_EFFECT.sendTo(
        PlayerLookup.around(level, from.add(to).scale(0.5), from.distanceTo(to) / 2 + AUDIENCE),
        WorldEffectPayload.Passage(from, to, color.packed, delay, flight),
    )
}

/** Somebody goes through the door standing at [footing]: everyone sees its leaves dragged along and shuddering. */
internal fun jolt(level: ServerLevel, footing: Vec3) =
    ModChannels.WORLD_EFFECT.sendTo(PlayerLookup.around(level, footing, AUDIENCE), WorldEffectPayload.Jolt(footing))

/**
 * A Prohibition of teleportation as the Door meets it: [caster]'s own door only begins to run, and a heavy rusted leaf
 * comes down across it. It lets nobody through and hurts nobody; it is the refusal itself, and everyone near sees it.
 * It bars the way for [stands] ticks.
 */
internal fun rustedDoor(scheduling: Scheduling, caster: LivingEntity, stands: Int = RUST_TICKS) {
    val level = caster.level() as? ServerLevel ?: return
    val ahead = horizontal(caster.lookAngle)
    // At arm's length, or against the wall if that is nearer: it must not fall inside one.
    val chest = caster.position().add(0.0, 1.0, 0.0)
    val hit = level.clip(ClipContext(chest, chest.add(ahead.scale(RUST_REACH)), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, caster))
    val reach = (hit.location.distanceTo(chest) - RUST_CLEARANCE).coerceAtLeast(RUST_CLOSEST)
    val footing = caster.position().add(ahead.scale(reach))
    val color = PathwayBranding.liquidOf(Door.NAME)
    ModChannels.WORLD_EFFECT.sendTo(
        PlayerLookup.around(level, footing, AUDIENCE),
        WorldEffectPayload.Door(footing, atan2(ahead.z, ahead.x).toFloat(), DoorKind.RUSTED, stands, 0f, color.packed, color.packed),
    )
    sound(level, footing, SoundEvents.AMETHYST_BLOCK_CHIME, 0.45f, OPEN_PITCH)
    later(scheduling, DoorKind.RUSTED.opened) {
        sound(level, footing, SoundEvents.ANVIL_LAND, 0.9f, 0.5f)
        sound(level, footing, SoundEvents.IRON_DOOR_CLOSE, 1.2f, 0.5f)
        val ground = level.getBlockState(BlockPos.containing(footing.subtract(0.0, 0.1, 0.0)))
        if (!ground.isAir) level.sendParticles(BlockParticleOption(ParticleTypes.BLOCK, ground), footing.x, footing.y + 0.05, footing.z, 26, 0.45, 0.02, 0.45, 0.12)
    }
    later(scheduling, DoorKind.RUSTED.opened + stands) { sound(level, footing, SoundEvents.GRAVEL_BREAK, 0.6f, 0.6f) }
}

/** A door the size of a palm giving way in a lock or a shackle, for everyone near to see. */
internal fun latch(level: ServerLevel, at: Vec3, into: Vec3, color: RgbColor) =
    ModChannels.WORLD_EFFECT.sendTo(
        PlayerLookup.around(level, at, AUDIENCE),
        WorldEffectPayload.Peephole(at, into, WorldEffectPayload.Peephole.Kind.LATCH, LATCH_TICKS, color.packed),
    )

/** How large a door [body] needs: an arch is two blocks tall, and nobody goes through one knee-high to them. */
internal fun doorFor(body: LivingEntity): Float = (body.bbHeight / FITS_A_DOOR).coerceAtLeast(1f)

/**
 * [body] is at [landing] at once. Clients would draw it sliding there through everything on the way, so nobody else sees
 * it until it has arrived.
 */
internal fun vault(scheduling: Scheduling, body: LivingEntity, landing: Vec3) {
    val watching = PlayerLookup.tracking(body).filter { it !== body }
    watching.forEach { SelectiveVisibility.hide(body, it) }
    if (body is ServerPlayer) body.connection.teleport(PositionMoveRotation(landing, Vec3.ZERO, 0f, 0f), Relative.ROTATION)
    else body.teleportTo(landing.x, landing.y, landing.z)
    body.resetFallDistance()
    later(scheduling, UNSEEN_TICKS) {
        if (!body.isRemoved) watching.filter { !it.isRemoved && it.level() === body.level() }.forEach { SelectiveVisibility.show(body, it) }
    }
}

/** The horizontal component of a direction; the degenerate case faces north. */
internal fun horizontal(direction: Vec3): Vec3 = Vec3(direction.x, 0.0, direction.z).let {
    if (it.lengthSqr() < 1.0e-6) Vec3(0.0, 0.0, 1.0) else it.normalize()
}

internal fun later(scheduling: Scheduling, ticks: Int, block: () -> Unit) {
    if (ticks <= 0) block() else scheduling.after(ticks, block)
}

internal fun sound(level: ServerLevel, at: Vec3, event: SoundEvent, volume: Float, pitch: Float) =
    level.playSound(null, at.x, at.y + 1.0, at.z, event, SoundSource.PLAYERS, volume, pitch)

/** Who is sent a door: anyone near enough to make it out. */
private const val AUDIENCE = 64.0
/** The real light in front of an open door: cold, a little less than a torch. */
private const val DOOR_LIGHT = 7
/** A door that stands shorter than this lights nothing. */
private const val LIT_FROM = 20
/** The corridor's end glows a lighter tone of the rim unless told where it leads. */
private const val FAR_SHADE = 0.45
private const val CHIME_EVERY = 3
/** The tallest body that goes through a plain arch without ducking. */
private const val FITS_A_DOOR = 2f
private const val UNSEEN_TICKS = 4
private const val OPEN_PITCH = 1.15f
private const val OPEN_PITCH_STEP = 0.06f
private const val CLOSE_PITCH = 0.7f

/** How far ahead the rusted door falls, how far off a wall it keeps, how near it may come, how long it stands. */
private const val RUST_REACH = 2.2
private const val RUST_CLEARANCE = 0.3
private const val RUST_CLOSEST = 0.7
internal const val RUST_TICKS = 44

/** In front of a Traveller it crumbles sooner: behind it there is a reflection to be seen. */
internal const val RUST_BRIEF_TICKS = 10
/** How long the little door in a lock stands open. */
private const val LATCH_TICKS = 8
