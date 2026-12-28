package me.vangoo.mysteries.net.payload

import io.netty.handler.codec.DecoderException
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Companion.FACE_CODEC
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Companion.MAX_PASSAGE
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Companion.MAX_TICKS
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.world.item.component.ResolvableProfile
import net.minecraft.world.phys.Vec3
import java.util.Optional
import kotlin.math.cos
import kotlin.math.sin

/** The Door's ways through space: doors, steps, passages and the scars they leave. */
sealed interface DoorShape : WorldEffectPayload {

    /**
     * A door whose threshold's middle stands at [footing], opening **into** [facing] — an angle about
     * Y in radians, the direction being `(cos, 0, sin)`: into the wall, or the way one steps through.
     * [kind] says how it comes and goes; it stands open for [holdTicks]. Its rim is [color]; behind it
     * a corridor runs [depth] blocks in and glows [far] at its end — the colour of where it leads.
     * Depth 0 is no corridor at all. [end] says what is to be seen there.
     */
    data class Door(
        val footing: Vec3,
        val facing: Float,
        val kind: DoorKind,
        val holdTicks: Int,
        val depth: Float,
        val color: Int,
        val far: Int,
        val end: DoorEnd = DoorEnd.GLOW,
        /** How many times larger than a person's: a giant's door is a giant one. */
        val scale: Float = 1f,
    ) : DoorShape

    /**
     * Somebody has just gone through the door standing at [footing]: its leaves are dragged along and shudder. When it is
     * [wary], nobody has: the door itself feels what waits beyond it, and its rim reddens and its leaves tremble until it shuts.
     */
    data class Jolt(val footing: Vec3, val wary: Boolean = false) : DoorShape

    /** The door standing at [footing] stands [ticks] more and shuts, whatever it was told when it opened. */
    data class Shut(val footing: Vec3, val ticks: Int) : DoorShape

    /**
     * A Traveller's instant step (Door, Seq. 5): [entity] sets off from [from] in [delay] ticks and is at [to] in [flight]
     * more ([Passage.travelled]). What it leaves on the way are afterimages. One who steps behind somebody comes out facing
     * them: their own sight is carried round by [turn] and [tilt] degrees while they go.
     */
    data class Step(
        val entity: Int, val from: Vec3, val to: Vec3, val color: Int, val delay: Int, val flight: Int,
        val turn: Float = 0f, val tilt: Float = 0f,
    ) : DoorShape {
        companion object {
            /** A step shorter than this folds no passage: a leaf and the afterimages are all there is of it. */
            const val SHORT = 6.0

            /** Afterimages of a step, and the ticks the last of them takes to go out. */
            const val IMAGES = 3
            const val IMAGE_TICKS = 20
        }
    }

    /** For the Traveller alone, right after a step: [left] of their [MAX] steps are left, the next is back in [ticks]. */
    data class Charges(val left: Int, val ticks: Int) : DoorShape {
        companion object {
            const val MAX = 3
        }
    }

    /**
     * A door the size of a palm, its middle at [at] on a surface, opening along [into] (a unit vector). [kind] says
     * whose eyes it is for; it stands open for [holdTicks], or until a [Kind.SHUT] comes to the same place.
     */
    data class Peephole(val at: Vec3, val into: Vec3, val kind: Kind, val holdTicks: Int, val color: Int) : DoorShape {

        enum class Kind {
            /** For the one looking through: the wall's own face with a hole in it, and the server opens what is behind. */
            MINE,

            /** For whoever stands beside them: the little door and a glow in it. */
            SEEN,

            /** For whoever is on the far side: a speck of light in their wall. */
            SPECK,

            /** A lock or a shackle giving way: it opens and shuts by itself. */
            LATCH,

            /** Not a door: the one at this place shuts now. */
            SHUT,
        }

        companion object {
            /** The round is cut, then the leaf turns; shut, it leaves a scar. */
            const val CUT_TICKS = 4
            const val SWING_TICKS = 4
            const val SHUT_TICKS = 4
            const val SCAR_TICKS = 14
        }
    }

    /**
     * A passage folded through space from [from] to [to] — arch after arch of the door's own outline. It
     * builds itself out over [delay] ticks while the doors at its ends open, then for [flight] ticks the
     * Traveller rushes along it ([travelled] says how far), and then it goes out behind them.
     */
    data class Passage(val from: Vec3, val to: Vec3, val color: Int, val delay: Int, val flight: Int) : DoorShape {
        companion object {
            /**
             * How much of the way is behind the Traveller at [t] (0 → 1) of the flight: a sharp start that
             * eases into the arrival. Shared, so the arches flare exactly where the server has them.
             */
            fun travelled(t: Float): Float = t.coerceIn(0f, 1f).let { 1 - (1 - it) * (1 - it) }
        }
    }

    /** Scars where somebody passed through space, for the one who sees them ([scars] are added; none — all are forgotten). */
    data class Scars(val scars: List<Scar>) : DoorShape {

        /**
         * One scar at [at] (on the floor), its plane square to [yaw], [age] ticks old. [arrival]: they came out here, and
         * did not leave from here. Who passed is a [face], or else a [body] of some kind of creature (a registry id).
         */
        class Scar(
            val at: Vec3, val yaw: Float, val color: Int, val age: Int, val arrival: Boolean,
            val face: ResolvableProfile?, val body: Int,
        )

        companion object {
            const val MAX_SCARS = 32
            const val LIFE_TICKS = 6000
        }
    }

    companion object {
        const val MAX_DEPTH = 8f
        private const val MAX_DOOR_SCALE = 4f

        private const val DOOR = 0
        private const val JOLT = 1
        private const val SHUT = 2
        private const val STEP = 3
        private const val CHARGES = 4
        private const val PEEPHOLE = 5
        private const val PASSAGE = 6
        private const val SCARS = 7

        internal fun write(buf: RegistryFriendlyByteBuf, payload: DoorShape) {
            when (payload) {
                is Door -> {
                    buf.writeByte(DOOR)
                    Vec3.STREAM_CODEC.encode(buf, payload.footing)
                    buf.writeFloat(payload.facing)
                    buf.writeByte(payload.kind.ordinal)
                    buf.writeVarInt(payload.holdTicks)
                    buf.writeFloat(payload.depth)
                    buf.writeInt(payload.color)
                    buf.writeInt(payload.far)
                    buf.writeByte(payload.end.ordinal)
                    buf.writeFloat(payload.scale)
                }
                is Jolt -> {
                    buf.writeByte(JOLT)
                    Vec3.STREAM_CODEC.encode(buf, payload.footing)
                    buf.writeBoolean(payload.wary)
                }
                is Shut -> {
                    buf.writeByte(SHUT)
                    Vec3.STREAM_CODEC.encode(buf, payload.footing)
                    buf.writeVarInt(payload.ticks)
                }
                is Step -> {
                    buf.writeByte(STEP)
                    buf.writeVarInt(payload.entity)
                    Vec3.STREAM_CODEC.encode(buf, payload.from)
                    Vec3.STREAM_CODEC.encode(buf, payload.to)
                    buf.writeInt(payload.color)
                    buf.writeVarInt(payload.delay)
                    buf.writeVarInt(payload.flight)
                    buf.writeFloat(payload.turn)
                    buf.writeFloat(payload.tilt)
                }
                is Charges -> {
                    buf.writeByte(CHARGES)
                    buf.writeByte(payload.left)
                    buf.writeVarInt(payload.ticks)
                }
                is Peephole -> {
                    buf.writeByte(PEEPHOLE)
                    Vec3.STREAM_CODEC.encode(buf, payload.at)
                    Vec3.STREAM_CODEC.encode(buf, payload.into)
                    buf.writeByte(payload.kind.ordinal)
                    buf.writeVarInt(payload.holdTicks)
                    buf.writeInt(payload.color)
                }
                is Passage -> {
                    buf.writeByte(PASSAGE)
                    Vec3.STREAM_CODEC.encode(buf, payload.from)
                    Vec3.STREAM_CODEC.encode(buf, payload.to)
                    buf.writeInt(payload.color)
                    buf.writeVarInt(payload.delay)
                    buf.writeVarInt(payload.flight)
                }
                is Scars -> {
                    buf.writeByte(SCARS)
                    buf.writeVarInt(payload.scars.size)
                    for (scar in payload.scars) {
                        Vec3.STREAM_CODEC.encode(buf, scar.at)
                        buf.writeFloat(scar.yaw)
                        buf.writeInt(scar.color)
                        buf.writeVarInt(scar.age)
                        buf.writeBoolean(scar.arrival)
                        FACE_CODEC.encode(buf, Optional.ofNullable(scar.face))
                        buf.writeVarInt(scar.body)
                    }
                }
            }
        }

        internal fun read(buf: RegistryFriendlyByteBuf): DoorShape = when (val tag = buf.readByte().toInt()) {
            DOOR -> {
                val footing = Vec3.STREAM_CODEC.decode(buf)
                val facing = buf.readFloat().takeIf { it.isFinite() } ?: 0f
                val kind = DoorKind.entries.getOrNull(buf.readByte().toInt()) ?: throw DecoderException("Невідомі двері")
                Door(footing, facing, kind, buf.readVarInt().coerceIn(0, MAX_TICKS), buf.readFloat().coerceIn(0f, MAX_DEPTH),
                    buf.readInt(), buf.readInt(),
                    DoorEnd.entries.getOrNull(buf.readByte().toInt()) ?: throw DecoderException("Невідомий кінець коридору"),
                    buf.readFloat().let { if (it.isFinite()) it.coerceIn(1f, MAX_DOOR_SCALE) else 1f })
            }
            JOLT -> Jolt(Vec3.STREAM_CODEC.decode(buf), buf.readBoolean())
            SHUT -> Shut(Vec3.STREAM_CODEC.decode(buf), buf.readVarInt().coerceIn(0, MAX_TICKS))
            STEP -> Step(
                buf.readVarInt(), Vec3.STREAM_CODEC.decode(buf), Vec3.STREAM_CODEC.decode(buf), buf.readInt(),
                buf.readVarInt().coerceIn(0, MAX_TICKS), buf.readVarInt().coerceIn(1, MAX_TICKS),
                buf.readFloat().coerceIn(-180f, 180f), buf.readFloat().coerceIn(-180f, 180f),
            )
            CHARGES -> Charges(buf.readByte().toInt().coerceIn(0, Charges.MAX), buf.readVarInt().coerceAtLeast(0))
            PEEPHOLE -> {
                val at = Vec3.STREAM_CODEC.decode(buf)
                val into = Vec3.STREAM_CODEC.decode(buf).let { if (it.lengthSqr() < 1e-6) Vec3(0.0, 0.0, 1.0) else it.normalize() }
                val kind = Peephole.Kind.entries.getOrNull(buf.readByte().toInt()) ?: throw DecoderException("Невідоме вічко")
                Peephole(at, into, kind, buf.readVarInt().coerceIn(0, MAX_TICKS), buf.readInt())
            }
            PASSAGE -> {
                val from = Vec3.STREAM_CODEC.decode(buf)
                var to = Vec3.STREAM_CODEC.decode(buf)
                if (from.distanceTo(to) > MAX_PASSAGE) to = from.add(to.subtract(from).normalize().scale(MAX_PASSAGE))
                Passage(from, to, buf.readInt(), buf.readVarInt().coerceIn(0, MAX_TICKS), buf.readVarInt().coerceIn(1, MAX_TICKS))
            }
            SCARS -> {
                val size = buf.readVarInt()
                if (size !in 0..Scars.MAX_SCARS) throw DecoderException("Забагато шрамів: $size")
                Scars(List(size) {
                    Scars.Scar(
                        Vec3.STREAM_CODEC.decode(buf), buf.readFloat(), buf.readInt(),
                        buf.readVarInt().coerceIn(0, Scars.LIFE_TICKS), buf.readBoolean(),
                        FACE_CODEC.decode(buf).orElse(null), buf.readVarInt(),
                    )
                })
            }
            else -> throw DecoderException("Невідома форма DoorShape: $tag")
        }
    }
}

/** What stands at the end of a door's corridor. */
enum class DoorEnd {
    /** A glow in the colour of the place it leads to. */
    GLOW,

    /** Blackness and white stars: the Door from Seq. 7 on, whose doors look out between places. */
    STARS,

    /** The Spirit World's sea of colours. */
    SPIRIT,
}

/**
 * How a door comes and goes, in ticks of each phase — in this order, any of them possibly none:
 * a line widens into a door ([unfold]), its outline is cut round the arch ([cut]), its leaves swing
 * open ([open]), it stands open (the packet's hold), they swing shut ([close]), it narrows back into
 * a line ([fold]), and what is left of its outline goes out pixel by pixel ([scar]).
 *
 * Shared by both sides so the server's passage waits exactly as long as the leaves take to open.
 */
enum class DoorKind(
    val unfold: Int,
    val cut: Int,
    val open: Int,
    val close: Int,
    val fold: Int,
    val scar: Int,
    val leaves: Leaves,
) {
    /** A door in a wall: a crack runs round the arch, and the wall's own face swings open on its jambs. */
    WALL(unfold = 0, cut = 5, open = 3, close = 5, fold = 0, scar = 40, leaves = Leaves.WALL),

    /** A door in the air: its outline is drawn, then the corridor widens out of a line between the jambs. */
    FREE(unfold = 0, cut = 8, open = 6, close = 8, fold = 0, scar = 30, leaves = Leaves.NONE),

    /**
     * Either end of a blink: a line widens into a pale door that swings open at once, stands while the
     * Traveller rushes through, shuts behind them and folds away.
     */
    BLINK(unfold = 1, cut = 0, open = 2, close = 3, fold = 2, scar = 0, leaves = Leaves.PLAIN),

    /**
     * Not the Door's own: a Prohibition of teleportation standing in its way. The crack of a door begins to run, and
     * a heavy rusted leaf falls across it before it can open; later it crumbles away. It never opens.
     */
    RUSTED(unfold = 0, cut = 4, open = 4, close = 0, fold = 0, scar = 18, leaves = Leaves.IRON);

    /** Ticks from the packet until the door stands fully open. */
    val opened: Int get() = unfold + cut + open

    /** Ticks from the packet until the door is shut, held for [hold]. */
    fun shut(hold: Int): Int = opened + hold + close

    /** Ticks from the packet until nothing of the door is left. */
    fun life(hold: Int): Int = shut(hold) + fold + scar

    /** What swings open: the wall's own surface, a pale pane of the pathway's light, or nothing at all; iron falls. */
    enum class Leaves { NONE, WALL, PLAIN, IRON }
}
