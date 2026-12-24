package me.vangoo.mysteries.net.payload

import io.netty.handler.codec.DecoderException
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Companion.FACE_CODEC
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Companion.MAX_LAW_TICKS
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.world.item.component.ResolvableProfile
import net.minecraft.world.phys.Vec3
import java.util.Optional
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** The Astrologer's crystal ball and the stars over what it found (Door, Seq. 7). */
sealed interface StarShape : WorldEffectPayload {

    /**
     * The Astrologer's crystal ball (Door, Seq. 7), hung at [at] before the eyes of [owner] for at most [ticks]. Everyone near
     * sees the ball and the dust of stars in it; the [marks], stars that mean something, are sent to the owner alone.
     * With [ring] they are what a likeness is to be compared with: they light only once it stands there, in a ring round it.
     */
    data class Ball(val owner: Int, val at: Vec3, val marks: List<Mark>, val ticks: Int, val ring: Boolean = false) : StarShape {

        /** One star: what it stands for, its colour, and whose [face] it turns into when looked at. */
        class Mark(val kind: Kind, val color: Int, val face: ResolvableProfile? = null) {
            enum class Kind { PERSON, DEATH, BED }
        }

        companion object {
            const val MAX_MARKS = 12
            const val RADIUS = 0.5

            /** Ticks for the dark to gather, and then for the glass to close over it. */
            const val GATHER = 8
            const val GLASS = 14

            /** How long a star is looked at before the ball takes it for the answer. */
            const val DWELL = 20

            private const val SPREAD = 0.32
            private const val RING = 0.38
            private const val DRIFT = 0.004
            private const val GOLDEN = 2.399963

            /** How far off a star the eye may be and still be looking at it (cosine, about four and a half degrees). */
            private const val NEAR = 0.9969

            /**
             * Where star [index] of [count] stands in the ball at [at] for an [eye] looking into it, at [age] ticks. Both sides
             * ask it: the client draws the star there, the server finds which of them is being looked at.
             */
            fun spot(at: Vec3, eye: Vec3, index: Int, count: Int, age: Float, ring: Boolean = false): Vec3 {
                val toward = eye.subtract(at).normalize()
                val right = Vec3(toward.z, 0.0, -toward.x).let { if (it.lengthSqr() < 1e-6) Vec3(1.0, 0.0, 0.0) else it.normalize() }
                val up = toward.cross(right)
                val r = if (ring) RING else SPREAD * sqrt((index + 0.5) / count)
                val a = (if (ring) (index + 0.5) * 2 * PI / count else index * GOLDEN) + age * DRIFT
                return at.add(right.scale(cos(a) * r)).add(up.scale(sin(a) * r)).add(toward.scale(0.12))
            }

            /** Which star an [eye] looking along [look] is on, or -1. */
            fun gazed(at: Vec3, eye: Vec3, look: Vec3, count: Int, age: Float, ring: Boolean = false): Int {
                var best = -1
                var closest = NEAR
                for (i in 0 until count) {
                    val cos = spot(at, eye, i, count, age, ring).subtract(eye).normalize().dot(look)
                    if (cos > closest) { closest = cos; best = i }
                }
                return best
            }
        }
    }

    /** What happens in the ball of [owner]. [value] is a star's index or a body's id, whichever [kind] speaks of. */
    data class Omen(val owner: Int, val kind: Kind, val value: Int = 0) : StarShape {
        enum class Kind {
            /** Star [value] was looked at long enough: the rest go out. */
            CHOSEN,

            /** Nothing answers but fog. */
            FOG,

            /** The likeness of body [value] falls into the ball: the first of two, or the second. */
            FIRST, SECOND,

            /** The first likeness is still there from the last time. */
            KEPT,

            /** Star [value] of the ring was looked at long enough: whoever it stands for steps out of it, the second likeness. */
            GUESS,

            /** The two likenesses close into one person, or part. */
            SAME, OTHERS,

            /** The glass cracks and goes out. */
            CRACK,
        }
    }

    /**
     * A star in one player's own sky, standing over what it was asked for: [way] is only a direction, for a place is never
     * told in numbers. Sent anew as the target moves. It rises out of [from], the ball it was seen in.
     */
    data class Star(val way: Vec3, val color: Int, val kind: Kind, val from: Vec3 = Vec3.ZERO) : StarShape {
        enum class Kind {
            RISE, STAND,

            /** It comes off the sky and is gone. */
            FALL,

            /** It never rises: what it was asked for is in another world, and it sinks into the ground. */
            SINK,
        }
    }

    companion object {
        private const val BALL = 0
        private const val OMEN = 1
        private const val STAR = 2

        internal fun write(buf: RegistryFriendlyByteBuf, payload: StarShape) {
            when (payload) {
                is Ball -> {
                    buf.writeByte(BALL)
                    buf.writeVarInt(payload.owner)
                    Vec3.STREAM_CODEC.encode(buf, payload.at)
                    buf.writeVarInt(payload.ticks)
                    buf.writeBoolean(payload.ring)
                    buf.writeVarInt(payload.marks.size)
                    for (mark in payload.marks) {
                        buf.writeByte(mark.kind.ordinal)
                        buf.writeInt(mark.color)
                        FACE_CODEC.encode(buf, Optional.ofNullable(mark.face))
                    }
                }
                is Omen -> {
                    buf.writeByte(OMEN)
                    buf.writeVarInt(payload.owner)
                    buf.writeByte(payload.kind.ordinal)
                    buf.writeVarInt(payload.value)
                }
                is Star -> {
                    buf.writeByte(STAR)
                    Vec3.STREAM_CODEC.encode(buf, payload.way)
                    buf.writeInt(payload.color)
                    buf.writeByte(payload.kind.ordinal)
                    Vec3.STREAM_CODEC.encode(buf, payload.from)
                }
            }
        }

        internal fun read(buf: RegistryFriendlyByteBuf): StarShape = when (val tag = buf.readByte().toInt()) {
            BALL -> {
                val owner = buf.readVarInt()
                val at = Vec3.STREAM_CODEC.decode(buf)
                val ticks = buf.readVarInt().coerceIn(1, MAX_LAW_TICKS)
                val ring = buf.readBoolean()
                val size = buf.readVarInt()
                if (size !in 0..Ball.MAX_MARKS) throw DecoderException("Забагато зір у кулі: $size")
                Ball(owner, at, List(size) {
                    val kind = Ball.Mark.Kind.entries.getOrNull(buf.readByte().toInt()) ?: throw DecoderException("Невідома зоря")
                    Ball.Mark(kind, buf.readInt(), FACE_CODEC.decode(buf).orElse(null))
                }, ticks, ring)
            }
            OMEN -> {
                val owner = buf.readVarInt()
                val kind = Omen.Kind.entries.getOrNull(buf.readByte().toInt()) ?: throw DecoderException("Невідоме знамення")
                Omen(owner, kind, buf.readVarInt())
            }
            STAR -> {
                val way = Vec3.STREAM_CODEC.decode(buf).let { if (it.lengthSqr() < 1e-6) Vec3(0.0, 1.0, 0.0) else it.normalize() }
                val color = buf.readInt()
                val kind = Star.Kind.entries.getOrNull(buf.readByte().toInt()) ?: throw DecoderException("Невідома зоря")
                Star(way, color, kind, Vec3.STREAM_CODEC.decode(buf))
            }
            else -> throw DecoderException("Невідома форма StarShape: $tag")
        }
    }
}
