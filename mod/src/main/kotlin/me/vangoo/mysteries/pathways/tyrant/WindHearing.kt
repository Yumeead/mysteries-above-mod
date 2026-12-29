package me.vangoo.mysteries.pathways.tyrant

import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.TyrantShape
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.minecraft.core.BlockPos
import net.minecraft.core.Holder
import net.minecraft.network.protocol.game.ClientboundSoundPacket
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.LevelEvent
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.UUID

/**
 * The wind left at a place brings the sounds of it to an ear, wherever its owner has gone since: whatever truly sounds there is
 * played again beside the listener, from the side it comes from. Nothing is made up, so whoever keeps still is not heard. A sound
 * shows whoever made it, or itself, to the listener's eyes only; and when it had been quiet there, a gust tells of it.
 *
 * From afar it brings only what people do: steps, doors, chests. The cows of one's own yard would sound in the ear all day.
 */
object WindHearing {
    class Place(val level: ServerLevel, val at: Vec3, val reach: Double) {
        /** The tick of the last sound made by people: a gust comes only after a quiet. */
        var stirred = level.server.tickCount
    }

    /** Who listens, and where to. */
    val ears = HashMap<UUID, Place>()

    fun reset() = ears.clear()

    /** A block broken is told to the clients as an event of the world, and each makes the sound of it by itself. */
    @JvmStatic
    fun onLevelEvent(level: ServerLevel, maker: Entity?, type: Int, at: BlockPos, data: Int) {
        if (ears.isEmpty() || type != LevelEvent.PARTICLES_DESTROY_BLOCK) return
        val kind = Block.stateById(data).soundType
        onSound(level, maker, Vec3.atCenterOf(at), Holder.direct(kind.breakSound), SoundSource.BLOCKS, (kind.volume + 1) / 2, kind.pitch * 0.8f, 0L)
    }

    /** Called by `ServerSoundMixin` for every sound the server plays; [maker]: whoever is known to have made it. */
    @JvmStatic
    fun onSound(level: ServerLevel, maker: Entity?, at: Vec3, sound: Holder<SoundEvent>, source: SoundSource, volume: Float, pitch: Float, seed: Long) {
        if (ears.isEmpty()) return
        for ((id, place) in ears) {
            if (place.level !== level) continue
            val far = at.distanceTo(place.at)
            if (far > place.reach) continue
            val listener = level.getPlayerByUUID(id) as? ServerPlayer ?: continue
            val eye = listener.eyePosition
            val people = source == SoundSource.PLAYERS || source == SoundSource.BLOCKS
            if (!people && eye.distanceTo(place.at) > AFAR) continue
            // A body sounds where it stands; a chest is nobody's, and must not give away who crouches by it.
            val by = maker ?: if (source == SoundSource.BLOCKS) null else level.getEntitiesOfClass(LivingEntity::class.java, AABB.ofSize(at, 1.0, 1.0, 1.0)).minByOrNull { it.distanceToSqr(at) }
            if (by === listener) continue
            val now = level.server.tickCount
            val calls = people && now - place.stirred > QUIET
            if (people) place.stirred = now
            ModChannels.WORLD_EFFECT.sendTo(listener, TyrantShape.Ripple(at, (0.3f + 0.7f * volume.coerceAtMost(1f)) * (1 - 0.5 * far / place.reach).toFloat(), by?.id ?: TyrantShape.Ripple.NOBODY, calls))
            val side = eye.add(at.subtract(eye).normalize().scale(1.5))
            if (calls) privateSound(listener, side, ModSounds.WIND_LISTENS, 0.6f, 0.8f)
            // Heard anyway: it would sound twice.
            if (at.distanceTo(eye) <= sound.value().getRange(volume)) continue
            // A step is a fifteenth of a shout: what the wind brings is lifted, or footsteps would be lost.
            val loud = (0.35f + 0.65f * volume.coerceAtMost(1f)) * (1 - 0.6 * far / place.reach).toFloat()
            listener.connection.send(ClientboundSoundPacket(sound, source, side.x, side.y, side.z, loud, pitch, seed))
        }
    }

    /** Further than this from the place only people are heard. */
    private const val AFAR = 48.0

    /** So long without a sound, and the next one comes with a gust. */
    private const val QUIET = 8 * TICKS_PER_SECOND
}
