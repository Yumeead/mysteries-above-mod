package me.vangoo.mysteries.pathways.tyrant

import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.TyrantShape
import net.minecraft.core.BlockPos
import net.minecraft.core.Holder
import net.minecraft.network.protocol.game.ClientboundSoundPacket
import net.minecraft.server.level.ServerLevel
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.LevelEvent
import net.minecraft.world.phys.Vec3
import java.util.UUID

/**
 * The wind brings the sounds of a far place to an ear: whatever truly sounds there is played again beside the listener, from
 * the side it comes from, as loud as if they stood in that place. Nothing is made up, so whoever keeps still is not heard. Each sound is a ripple in the air as well, for the listener's eyes only.
 */
object WindHearing {
    class Place(val level: ServerLevel, val at: Vec3, val reach: Double)

    /** Who listens, and where to. */
    val ears = HashMap<UUID, Place>()

    fun reset() = ears.clear()

    /** A block broken is told to the clients as an event of the world, and each makes the sound of it by itself. */
    @JvmStatic
    fun onLevelEvent(level: ServerLevel, type: Int, at: BlockPos, data: Int) {
        if (ears.isEmpty() || type != LevelEvent.PARTICLES_DESTROY_BLOCK) return
        val kind = Block.stateById(data).soundType
        onSound(level, Vec3.atCenterOf(at), Holder.direct(kind.breakSound), SoundSource.BLOCKS, (kind.volume + 1) / 2, kind.pitch * 0.8f, 0L)
    }

    /** Called by `ServerSoundMixin` for every sound the server plays. */
    @JvmStatic
    fun onSound(level: ServerLevel, at: Vec3, sound: Holder<SoundEvent>, source: SoundSource, volume: Float, pitch: Float, seed: Long) {
        if (ears.isEmpty()) return
        for ((id, place) in ears) {
            if (place.level !== level) continue
            val far = at.distanceTo(place.at)
            if (far > place.reach) continue
            val listener = level.getPlayerByUUID(id) as? net.minecraft.server.level.ServerPlayer ?: continue
            val eye = listener.eyePosition
            ModChannels.WORLD_EFFECT.sendTo(listener, TyrantShape.Ripple(at, (0.3f + 0.7f * volume.coerceAtMost(1f)) * (1 - 0.5 * far / place.reach).toFloat()))
            // Heard anyway: it would sound twice.
            if (at.distanceTo(eye) <= sound.value().getRange(volume)) continue
            val by = eye.add(at.subtract(eye).normalize().scale(1.5))
            // A step is a fifteenth of a shout: what the wind brings is lifted, or footsteps would be lost.
            val loud = (0.35f + 0.65f * volume.coerceAtMost(1f)) * (1 - 0.6 * far / place.reach).toFloat()
            listener.connection.send(ClientboundSoundPacket(sound, source, by.x, by.y, by.z, loud, pitch, seed))
        }
    }
}
