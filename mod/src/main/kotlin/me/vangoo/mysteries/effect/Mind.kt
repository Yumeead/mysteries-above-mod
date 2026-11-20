package me.vangoo.mysteries.effect

import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.WorldEffectPayload
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Mind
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
 * a blow at a mind. The client builds every shape itself (`client/render/MindLens`, `Echoes`, `MindSigns`).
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

/** What [target]'s body gives away, shown to [viewer] alone where on the body each is read. */
fun mindTells(viewer: ServerPlayer, target: Entity, tells: Set<Mind.Tell>, ticks: Int) {
    if (tells.isEmpty()) return
    send(viewer, Mind(Mind.Kind.TELLS, viewer.id, target.id, ticks, tells.fold(0) { mask, tell -> mask or (1 shl tell.ordinal) }))
}

/** A thought over [thinker]'s head for [viewer] alone: of [about] for a [Mind.Thought.TARGET]. */
fun mindThought(viewer: ServerPlayer, thinker: Entity, thought: Mind.Thought, ticks: Int, about: Entity? = null) {
    send(viewer, Mind(Mind.Kind.THOUGHT, viewer.id, thinker.id, ticks, thought.ordinal, about?.id ?: WorldEffectPayload.NO_ANCHOR))
}

/** A thought of using [item], over [thinker]'s head for [viewer] alone. */
fun mindThought(viewer: ServerPlayer, thinker: Entity, item: Item, ticks: Int) {
    send(viewer, Mind(Mind.Kind.THOUGHT, viewer.id, thinker.id, ticks, Mind.Thought.ITEM.ordinal, BuiltInRegistries.ITEM.getId(item)))
}

/** A see-through double of [body] for [viewers], moving as [echo] says. */
fun mindEcho(viewers: Collection<ServerPlayer>, body: Entity, echo: Mind.Echo, ticks: Int) {
    if (viewers.isEmpty()) return
    ModChannels.WORLD_EFFECT.sendTo(viewers.toList(), Mind(Mind.Kind.ECHO, body.id, body.id, ticks, echo.ordinal))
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
