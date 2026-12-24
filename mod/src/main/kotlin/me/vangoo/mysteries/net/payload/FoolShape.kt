package me.vangoo.mysteries.net.payload

import io.netty.handler.codec.DecoderException
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Companion.MAX_PASSAGE
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Companion.MAX_TICKS
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.world.phys.Vec3

/** The Fool's paper, threads, faces and divination. */
sealed interface FoolShape : WorldEffectPayload {

    /**
     * A sheet of paper thrown from [from] to [to]: it spins flat through the air for [ticks] and, if it
     * [hit] something, tears into scraps where it lands; if not, it loses its speed and flutters down.
     */
    data class Sheet(val from: Vec3, val to: Vec3, val ticks: Int, val hit: Boolean) : FoolShape {
        companion object {
            /** Blocks a thrown sheet covers in a tick. Shared, so the blow lands when the sheet does. */
            const val SPEED = 2.5

            /** Ticks a sheet takes to fly [distance] blocks: never less than one. */
            fun flight(distance: Double): Int = maxOf(1, kotlin.math.ceil(distance / SPEED).toInt())
        }
    }

    /**
     * An air bullet from [from] to [to]: it flies [ticks] at [SPEED] and [end]s by bursting on a body,
     * stopping at a wall or spending itself in the air. [powered] — the heavier shot, bigger in all.
     */
    data class AirShot(val from: Vec3, val to: Vec3, val ticks: Int, val powered: Boolean, val end: End) : FoolShape {
        enum class End { AIR, WALL, BODY }

        companion object {
            /** Blocks an air bullet covers in a tick. Shared, so the blow lands when the bullet does. */
            const val SPEED = 8.0

            /** Ticks a bullet takes to fly [distance] blocks: never less than one. */
            fun flight(distance: Double): Int = maxOf(1, kotlin.math.ceil(distance / SPEED).toInt())
        }
    }

    /**
     * A spirit pendulum hanging from [holder]'s hand for [ticks]: leaning towards [yaw] (degrees, as
     * an entity faces) and swinging with [strength] (0 → 1). [swing] says how it moves.
     */
    data class Pendulum(val holder: Int, val yaw: Float, val strength: Float, val swing: Swing, val ticks: Int) : FoolShape {
        enum class Swing {
            /** Leans and swings towards the mark. */
            SEEK,

            /** Trembles: the mark is a Sequence above the Seer, and its way is only half there. */
            FOG,

            /** Hangs dead still: the mark is in no world the chain can reach. */
            STILL,

            /** Spins and snaps: the mark is far above the Seer, or shielded. */
            SNAP,

            /** A Hypnotist's pocket watch: gold, swinging ever wider towards [yaw] as [strength] grows, ticking slower. */
            WATCH,
        }
    }

    /** The dreamer's sight for [ticks]: grey and blurred, by [haze] (0 → 1). For the dreamer alone. */
    data class Vision(val ticks: Int, val haze: Float) : FoolShape

    /**
     * The body of [entity] becomes paper where it stood, at [at] facing [yaw] (degrees, as the body
     * turns): a paper figure in its very pose is struck through at once, falls apart into scraps and is
     * gone. The client takes the pose from the entity if it has it, and stands the figure upright if not.
     */
    data class Effigy(val entity: Int, val at: Vec3, val yaw: Float) : FoolShape

    /**
     * A thread from the hand of [from] to the body of [to] — entity ids both, so it rides them frame
     * by frame. It runs out of the hand, holds for [ticks] and fades. With [pull] it goes taut and
     * flares as it is jerked, the way a puppet's string is.
     */
    data class Thread(val from: Int, val to: Int, val color: Int, val ticks: Int, val pull: Boolean) : FoolShape {
        companion object {
            /** Ticks a thread takes to run out of the hand to its end. */
            const val REACH_TICKS = 3
        }
    }

    /**
     * A ball of threads winding itself at [at] in [color] for [ticks], loop after loop, tighter as it
     * goes; wound, it closes on its middle and is gone — what is left there is the Characteristic.
     */
    data class Spool(val at: Vec3, val color: Int, val ticks: Int) : FoolShape

    /**
     * A face coming off a head or going onto one — the Faceless's trade. [from] and [to] are entity
     * ids; only [Kind.TAKE] travels between two heads, the rest stay on [from]'s.
     */
    data class Face(val kind: Kind, val from: Int, val to: Int) : FoolShape {
        enum class Kind {
            /** [from]'s face peels off, flies to [to]'s head and sinks into it. */
            TAKE,

            /** The face [from] wears now peels off, falls and tears to scraps. Sent before the skin goes back. */
            DROP,

            /** A blank paper mask settles on [from]'s face and sinks in. */
            MASK,

            /** The paper mask peels off [from]'s face, falls and tears to scraps. */
            UNMASK,

            /**
             * A scrap of paper with [from]'s face sketched on it comes off their head, flies to [to]'s
             * hand and is gone — the Faceless remembering a face. Sent to the Faceless alone.
             */
            SKETCH,
        }
    }

    companion object {
        const val MAX_SPOOL_TICKS = 1200

        private const val SHEET = 0
        private const val AIR_SHOT = 1
        private const val PENDULUM = 2
        private const val VISION = 3
        private const val EFFIGY = 4
        private const val THREAD = 5
        private const val SPOOL = 6
        private const val FACE = 7

        internal fun write(buf: RegistryFriendlyByteBuf, payload: FoolShape) {
            when (payload) {
                is Sheet -> {
                    buf.writeByte(SHEET)
                    Vec3.STREAM_CODEC.encode(buf, payload.from)
                    Vec3.STREAM_CODEC.encode(buf, payload.to)
                    buf.writeVarInt(payload.ticks)
                    buf.writeBoolean(payload.hit)
                }
                is AirShot -> {
                    buf.writeByte(AIR_SHOT)
                    Vec3.STREAM_CODEC.encode(buf, payload.from)
                    Vec3.STREAM_CODEC.encode(buf, payload.to)
                    buf.writeVarInt(payload.ticks)
                    buf.writeBoolean(payload.powered)
                    buf.writeByte(payload.end.ordinal)
                }
                is Pendulum -> {
                    buf.writeByte(PENDULUM)
                    buf.writeVarInt(payload.holder)
                    buf.writeFloat(payload.yaw)
                    buf.writeFloat(payload.strength)
                    buf.writeByte(payload.swing.ordinal)
                    buf.writeVarInt(payload.ticks)
                }
                is Vision -> {
                    buf.writeByte(VISION)
                    buf.writeVarInt(payload.ticks)
                    buf.writeFloat(payload.haze)
                }
                is Effigy -> {
                    buf.writeByte(EFFIGY)
                    buf.writeVarInt(payload.entity)
                    Vec3.STREAM_CODEC.encode(buf, payload.at)
                    buf.writeFloat(payload.yaw)
                }
                is Thread -> {
                    buf.writeByte(THREAD)
                    buf.writeVarInt(payload.from)
                    buf.writeVarInt(payload.to)
                    buf.writeInt(payload.color)
                    buf.writeVarInt(payload.ticks)
                    buf.writeBoolean(payload.pull)
                }
                is Spool -> {
                    buf.writeByte(SPOOL)
                    Vec3.STREAM_CODEC.encode(buf, payload.at)
                    buf.writeInt(payload.color)
                    buf.writeVarInt(payload.ticks)
                }
                is Face -> {
                    buf.writeByte(FACE)
                    buf.writeByte(payload.kind.ordinal)
                    buf.writeVarInt(payload.from)
                    buf.writeVarInt(payload.to)
                }
            }
        }

        internal fun read(buf: RegistryFriendlyByteBuf): FoolShape = when (val tag = buf.readByte().toInt()) {
            SHEET -> {
                val from = Vec3.STREAM_CODEC.decode(buf)
                var to = Vec3.STREAM_CODEC.decode(buf)
                if (from.distanceTo(to) > MAX_PASSAGE) to = from.add(to.subtract(from).normalize().scale(MAX_PASSAGE))
                Sheet(from, to, buf.readVarInt().coerceIn(1, MAX_TICKS), buf.readBoolean())
            }
            AIR_SHOT -> {
                val from = Vec3.STREAM_CODEC.decode(buf)
                var to = Vec3.STREAM_CODEC.decode(buf)
                if (from.distanceTo(to) > MAX_PASSAGE) to = from.add(to.subtract(from).normalize().scale(MAX_PASSAGE))
                val ticks = buf.readVarInt().coerceIn(1, MAX_TICKS)
                val powered = buf.readBoolean()
                val end = AirShot.End.entries.getOrNull(buf.readByte().toInt()) ?: throw DecoderException("Невідомий кінець кулі")
                AirShot(from, to, ticks, powered, end)
            }
            PENDULUM -> Pendulum(
                buf.readVarInt(),
                buf.readFloat().takeIf { it.isFinite() } ?: 0f,
                buf.readFloat().coerceIn(0f, 1f),
                Pendulum.Swing.entries.getOrNull(buf.readByte().toInt()) ?: throw DecoderException("Невідомий розмах"),
                buf.readVarInt().coerceIn(1, MAX_TICKS),
            )
            VISION -> Vision(buf.readVarInt().coerceIn(1, MAX_TICKS), buf.readFloat().coerceIn(0f, 1f))
            EFFIGY -> Effigy(buf.readVarInt(), Vec3.STREAM_CODEC.decode(buf), buf.readFloat().takeIf { it.isFinite() } ?: 0f)
            THREAD -> Thread(buf.readVarInt(), buf.readVarInt(), buf.readInt(), buf.readVarInt().coerceIn(1, MAX_TICKS), buf.readBoolean())
            SPOOL -> Spool(Vec3.STREAM_CODEC.decode(buf), buf.readInt(), buf.readVarInt().coerceIn(1, MAX_SPOOL_TICKS))
            FACE -> {
                val kind = Face.Kind.entries.getOrNull(buf.readByte().toInt())
                    ?: throw DecoderException("Невідомий рух обличчя")
                Face(kind, buf.readVarInt(), buf.readVarInt())
            }
            else -> throw DecoderException("Невідома форма FoolShape: $tag")
        }
    }
}
