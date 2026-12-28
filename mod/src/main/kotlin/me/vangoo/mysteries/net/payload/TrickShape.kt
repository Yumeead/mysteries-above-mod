package me.vangoo.mysteries.net.payload

import io.netty.handler.codec.DecoderException
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Companion.MAX_TICKS
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Companion.NO_ANCHOR
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.world.phys.Vec3

/** The Trickmaster's sleights (Door, Seq. 8), and whatever else hides or conjures the same way. */
sealed interface TrickShape : WorldEffectPayload {

    /**
     * A Trickmaster's sleight (Door, Seq. 8). [kind] says what is seen; [at] is where, [to] a second place or a way,
     * [entity] whose body it is about ([NO_ANCHOR] — nobody's), [ticks] how long it stands.
     */
    data class Trick(
        val kind: Kind,
        val at: Vec3,
        val to: Vec3 = Vec3.ZERO,
        val entity: Int = NO_ANCHOR,
        val ticks: Int = 1,
    ) : TrickShape {

        enum class Kind {
            /** A scrap of flash paper flares between the fingers of [entity]; the flash itself comes [FLARE_TICKS] later. */
            PAPER,

            /** For the blinded alone: nothing but white for [WHITE_TICKS], and then a sight that comes back slowly. */
            DAZZLE,

            /** The air at [at] shudders once and dust falls off the blocks round it: a blast that was never there. */
            BANG,

            /** For whoever stood by the noise: they hear everything as from under water. */
            DEAF,

            /** A black cloth out of the fist of [entity], hanging over [at] (the middle of its hem) square to [to]. */
            CURTAIN,

            /** The cloth over [at] is struck at [to] and comes down torn. */
            RIP,

            /** Fog out of the sleeve of [entity], filling the ground round [at]. */
            FOG,

            /** The fog round [at] is blown apart along [to]. */
            SCATTER,

            /** [entity] rubs its fingers together: a spark between them. */
            SNAP,

            /** Crystals of ice grow in a chain from the hand of [entity] to [to], and rime spreads there. */
            FROST,

            /** Wind from [at] along [to]: leaves, dust and scraps of paper. */
            GUST,

            /** The ground round [at] shines as if greased. */
            SLICK,

            /** The feet of [entity] go from under it: it lies on its back, then gets up. */
            FALL,

            /** Unseen fingers close on [entity], or on the block at [at], and drag it along [to]. */
            HAND,

            /** For the Trickmaster alone: their own sight folds like a page and opens somewhere else. */
            FOLD,

            /** The stand-in [entity] at [at] was only clothes: it sinks to the ground and melts. */
            HUSK,

            /** Five tiny dark doors shut one after another round the head of [entity]: it is hidden from divination. */
            SEALED,

            /** For the one divined alone: an eye of darkness opens at [at], looks along [to] and shuts. */
            EYE,

            /** The unseen hand of [entity] runs out through the air to [at]: a Traveller's reaches far. */
            REACH,

            /** [entity] has slipped into the edge between worlds: for [ticks] it is a reflection behind glass; one tick, and it is back. */
            GLASS,
        }

        companion object {
            /** Ticks from the paper catching to the flash. Shared, so the eyes go white when the paper does. */
            const val FLARE_TICKS = 3

            /** How long a blinded eye sees nothing at all, before the white begins to thin. */
            const val WHITE_TICKS = 30

            /** Ticks from the fingers snapping to the flame on its mark. */
            const val SPARK_TICKS = 3

            /** Blocks a chain of ice grows in a tick: an arrow's speed. Shared, so the cold lands when the chain does. */
            const val FROST_SPEED = 3.0

            /** Ticks the cloth takes to pour out of the fist, and to come down at the end. */
            const val CLOTH_OPEN = 12
            const val CLOTH_FALL = 22

            /** Half the width and the height of the cloth, in blocks. */
            const val CLOTH_HALF = 2.5
            const val CLOTH_TALL = 3.0

            /** How far the fog and the grease reach, and how long either takes to get there. */
            const val FOG_RADIUS = 8.0
            const val FOG_RISE = 24
            const val FOG_THIN = 40
            const val SLICK_RADIUS = 2.5
            const val SLICK_SPREAD = 8
        }
    }

    /**
     * A discharge running along whatever conducts it, out of the hand of [entity]: [points] of its way and, for each, the
     * index in [parents] of the one it came from (-1 — the hand). It creeps outwards a step at a time.
     */
    data class Current(val entity: Int, val points: List<Vec3>, val parents: List<Int>) : TrickShape {
        companion object {
            const val MAX_POINTS = 128
        }
    }

    companion object {
        private const val TRICK = 0
        private const val CURRENT = 1

        internal fun write(buf: RegistryFriendlyByteBuf, payload: TrickShape) {
            when (payload) {
                is Trick -> {
                    buf.writeByte(TRICK)
                    buf.writeByte(payload.kind.ordinal)
                    Vec3.STREAM_CODEC.encode(buf, payload.at)
                    Vec3.STREAM_CODEC.encode(buf, payload.to)
                    buf.writeVarInt(payload.entity)
                    buf.writeVarInt(payload.ticks)
                }
                is Current -> {
                    buf.writeByte(CURRENT)
                    buf.writeVarInt(payload.entity)
                    buf.writeVarInt(payload.points.size)
                    payload.points.forEachIndexed { i, point ->
                        Vec3.STREAM_CODEC.encode(buf, point)
                        buf.writeVarInt(payload.parents[i] + 1)
                    }
                }
            }
        }

        internal fun read(buf: RegistryFriendlyByteBuf): TrickShape = when (val tag = buf.readByte().toInt()) {
            TRICK -> {
                val kind = Trick.Kind.entries.getOrNull(buf.readByte().toInt()) ?: throw DecoderException("Невідомий фокус")
                Trick(kind, Vec3.STREAM_CODEC.decode(buf), Vec3.STREAM_CODEC.decode(buf), buf.readVarInt(), buf.readVarInt().coerceIn(1, MAX_TICKS))
            }
            CURRENT -> {
                val entity = buf.readVarInt()
                val size = buf.readVarInt()
                if (size !in 0..Current.MAX_POINTS) throw DecoderException("Завеликий розряд: $size")
                val points = ArrayList<Vec3>(size)
                val parents = ArrayList<Int>(size)
                for (i in 0 until size) {
                    points += Vec3.STREAM_CODEC.decode(buf)
                    // Only ever from a point already read: a loop would never end on the client.
                    parents += (buf.readVarInt() - 1).coerceIn(-1, i - 1)
                }
                Current(entity, points, parents)
            }
            else -> throw DecoderException("Невідома форма TrickShape: $tag")
        }
    }
}
