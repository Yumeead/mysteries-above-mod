package me.vangoo.mysteries.effect

import me.vangoo.domain.valueobjects.RgbColor
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.FoolShape
import me.vangoo.mysteries.net.payload.VisionaryShape
import me.vangoo.mysteries.net.payload.WorldEffectPayload
import me.vangoo.mysteries.net.payload.VisionaryShape.Mind
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.Entity
import net.minecraft.world.item.Item
import net.minecraft.world.phys.Vec3

/*
 * The Visionary's kit, server side: the pathway changes not the world but whoever looks at it, so nearly all of it
 * goes down one connection and is drawn in that one head. Only the ripple is the world's: it is what onlookers see of
 * a blow at a mind. The client builds every shape itself (`client/render/MindLens`, `Echoes`, `MindBody`, `MindSigns`).
 */

/** [viewer]'s own sight bent by [lens] for [ticks], held on [focus] if given (it follows the body on screen). */
fun mindLens(viewer: ServerPlayer, lens: Mind.Lens, ticks: Int, focus: Entity? = null) {
    send(viewer, Mind(Mind.Kind.LENS, viewer.id, focus?.id ?: WorldEffectPayload.NO_ANCHOR, ticks, lens.ordinal))
}

/**
 * Rings from [from]'s eyes to [to]'s head, seen by everyone near, with the pathway's signature. They arrive after
 * [Mind.RIPPLE_TICKS]: a blow that lands with them waits as long, and whoever broke the line of sight meanwhile
 * dodged it.
 */
fun mindRipple(level: ServerLevel, from: Entity, to: Entity) {
    val middle = from.eyePosition.add(to.eyePosition).scale(0.5)
    ModChannels.WORLD_EFFECT.sendTo(
        PlayerLookup.around(level, middle, from.distanceTo(to) / 2.0 + AUDIENCE),
        Mind(Mind.Kind.RIPPLE, from.id, to.id, Mind.RIPPLE_TICKS),
    )
    mindSignature(level, from.eyePosition)
}

/**
 * A cue whispered from [from]'s mouth to [to]'s ear: one thin ring and a seed sinking into the head. [to] sees none of it
 * (the cue is taken in unnoticed), and there is no signature: nothing about it is loud.
 */
fun mindWhisper(level: ServerLevel, from: Entity, to: Entity) {
    val middle = from.eyePosition.add(to.eyePosition).scale(0.5)
    ModChannels.WORLD_EFFECT.sendTo(
        PlayerLookup.around(level, middle, from.distanceTo(to) / 2.0 + AUDIENCE).filter { it !== to },
        Mind(Mind.Kind.RIPPLE, from.id, to.id, Mind.RIPPLE_TICKS, Mind.WHISPER),
    )
}

/** The Mental Dragon rearing up behind [caster] for [viewers], for [ticks]; [pale] for the caster's own faint sight. */
fun mindLoom(viewers: Collection<ServerPlayer>, caster: Entity, ticks: Int, pale: Boolean = false) {
    if (viewers.isEmpty()) return
    ModChannels.WORLD_EFFECT.sendTo(viewers.toList(), Mind(Mind.Kind.LOOM, caster.id, caster.id, ticks, if (pale) Mind.PALE else 0))
}

/** A thing of [dreamer]'s dream beside them for [viewer] alone, lying towards [yaw]; [item] for a keepsake. */
fun mindDream(viewer: ServerPlayer, dreamer: Entity, dream: Mind.Dream, yaw: Float, ticks: Int, item: Item? = null) {
    val heading = Math.floorMod(yaw.toInt(), 360)
    send(viewer, Mind(Mind.Kind.DREAM, viewer.id, dreamer.id, ticks, dream.ordinal or (heading shl 8), item?.let(BuiltInRegistries.ITEM::getId) ?: 0))
}

/** What [target]'s body gives away, shown to [viewer] alone by the body itself. */
fun mindTells(viewer: ServerPlayer, target: Entity, tells: Set<Mind.Tell>, ticks: Int) {
    if (tells.isEmpty()) return
    send(viewer, Mind(Mind.Kind.TELLS, viewer.id, target.id, ticks, tells.fold(0) { mask, tell -> mask or (1 shl tell.ordinal) }))
}

/**
 * What [thinker]'s mind wants, shown to [viewer] alone by the body itself; [about] whoever it thinks of, [power] the colour
 * of the power it readies ([Mind.Intent.CAST]). Resent while it lasts, it is extended.
 */
fun mindIntent(viewer: ServerPlayer, thinker: Entity, intents: Set<Mind.Intent>, ticks: Int, about: Entity? = null, power: RgbColor? = null) {
    val flags = intents.fold(0) { mask, intent -> mask or (1 shl intent.ordinal) }
    val detail = flags or ((power?.packed ?: 0) and 0xFFFFFF shl Mind.INTENT_BITS)
    send(viewer, Mind(Mind.Kind.INTENT, viewer.id, thinker.id, ticks, detail, about?.id ?: WorldEffectPayload.NO_ANCHOR))
}

/** [target]'s aura for [viewer] alone: light of its pathway's [color] close round the body, the wider the greater its [strength] (1 to 10). */
fun mindHalo(viewer: ServerPlayer, target: Entity, color: RgbColor, strength: Int, ticks: Int) {
    send(viewer, Mind(Mind.Kind.HALO, viewer.id, target.id, ticks, color.packed and 0xFFFFFF, strength.coerceIn(1, MAX_AURA)))
}

/** A see-through double of [body] for [viewers], moving as [echo] says. */
fun mindEcho(viewers: Collection<ServerPlayer>, body: Entity, echo: Mind.Echo, ticks: Int) {
    if (viewers.isEmpty()) return
    ModChannels.WORLD_EFFECT.sendTo(viewers.toList(), Mind(Mind.Kind.ECHO, body.id, body.id, ticks, echo.ordinal))
}

/** Calm let into [target], for [viewer] alone: [rings] rings of [color] round the body. */
fun mindAura(viewer: ServerPlayer, target: Entity, color: RgbColor, rings: Int, ticks: Int) {
    send(viewer, Mind(Mind.Kind.AURA, viewer.id, target.id, ticks, color.packed, rings.coerceIn(1, MAX_AURA)))
}

/** [viewer]'s view narrowed [factor] times for [ticks]; `1f` lets it go at once. */
fun mindZoom(viewer: ServerPlayer, factor: Float, ticks: Int) {
    send(viewer, Mind(Mind.Kind.ZOOM, viewer.id, viewer.id, ticks, (factor * 10).toInt().coerceIn(10, MAX_ZOOM_TENTHS)))
}

/** [viewer] keeps [body] in memory, at most [capacity] bodies: their client records how it moves while in sight. */
fun mindKeep(viewer: ServerPlayer, body: Entity, capacity: Int) {
    send(viewer, Mind(Mind.Kind.MEMORY, viewer.id, body.id, 1, Mind.Memory.KEEP.ordinal, capacity))
}

/** [viewer] no longer keeps [body]: someone made them forget. */
fun mindForget(viewer: ServerPlayer, body: Entity) {
    send(viewer, Mind(Mind.Kind.MEMORY, viewer.id, body.id, 1, Mind.Memory.FORGET.ordinal))
}

/** Every body [viewer] keeps replays its last seconds where it was last seen, within [Mind.RECALL_REACH] blocks. */
fun mindRecall(viewer: ServerPlayer) {
    send(viewer, Mind(Mind.Kind.MEMORY, viewer.id, viewer.id, 1, Mind.Memory.RECALL.ordinal))
}

/** Dragon scale spreading over [body] from its [side] and sliding back, seen by all near: it is skin, not a head. */
fun mindScales(level: ServerLevel, body: Entity, side: Mind.Side) {
    ModChannels.WORLD_EFFECT.sendTo(
        PlayerLookup.around(level, body.position(), AUDIENCE),
        Mind(Mind.Kind.SCALES, body.id, body.id, SCALES_TICKS, side.ordinal),
    )
}

/** One beat of a Hypnotist's pocket watch swinging from [holder]'s hand towards [toward], wider as [strength] grows. */
fun mindWatch(holder: Entity, toward: Entity, strength: Float, ticks: Int) {
    val to = toward.position().subtract(holder.position())
    val yaw = Math.toDegrees(kotlin.math.atan2(-to.x, to.z)).toFloat()
    ModChannels.WORLD_EFFECT.sendTo(
        PlayerLookup.around(holder.level() as ServerLevel, holder.position(), AUDIENCE),
        FoolShape.Pendulum(holder.id, yaw, strength.coerceIn(0f, 1f), FoolShape.Pendulum.Swing.WATCH, ticks),
    )
}

/** A dream bubble in the Mind World at [at] for [viewer] alone; resent while it lasts, it is extended. */
fun dreamBubble(viewer: ServerPlayer, at: Vec3, radius: Double, ticks: Int, flags: Int = 0) {
    ModChannels.WORLD_EFFECT.sendTo(listOf(viewer), VisionaryShape.Bubble(at, radius.toFloat(), ticks, flags))
}

/** The pathway's signature: a heartbeat, two knocks, and a far whisper. Heard by all near [at]. */
fun mindSignature(level: ServerLevel, at: Vec3) {
    level.playSound(null, at.x, at.y, at.z, ModSounds.MIND_PULSE, SoundSource.PLAYERS, 1f, 1f)
    level.playSound(null, at.x, at.y, at.z, ModSounds.MIND_WHISPER, SoundSource.PLAYERS, 1f, 1f)
}

// A vanilla client has no such channel: the list form asks before it sends.
private fun send(viewer: ServerPlayer, payload: Mind) = ModChannels.WORLD_EFFECT.sendTo(listOf(viewer), payload)

/** How far past the line between the two a ripple is still seen. */
private const val AUDIENCE = 32.0

private const val MAX_AURA = 10

/** Spread over 4 ticks, held, slid back over the last second. */
const val SCALES_TICKS = 30
private const val MAX_ZOOM_TENTHS = 40
