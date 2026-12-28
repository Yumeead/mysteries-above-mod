package me.vangoo.mysteries.net.payload

import io.netty.handler.codec.DecoderException
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.world.phys.Vec3

/** Other people's powers as a Scribe sees and writes them (Door, Seq. 6). */
sealed interface NotebookShape : WorldEffectPayload {

    /**
     * The pattern of [power] (an ability's identity) over body [entity], for a Scribe's eyes alone (Door, Seq. 6): the sign
     * of what was used just now. [clear], 0 to 1, is how firmly it holds: a stronger owner's lines swim. [id] names it when
     * it is written down.
     */
    data class Pattern(val id: Int, val entity: Int, val power: String, val clear: Float) : NotebookShape {
        companion object {
            /** It gathers in strokes, stands, and crumbles in the last ticks of these. */
            const val TICKS = 60
            const val GATHER = 8
            const val CRUMBLE = 12

            private const val SIZE = 0.8
            private const val NEAR = 9.0
            private const val GAP = 0.3

            /** How wide it is for an eye [distance] away: it grows with it, or thirty blocks off it would be a dot. */
            fun size(distance: Double): Double = SIZE * (distance / NEAR).coerceIn(1.0, 3.0)

            /** Its middle, over a body [tall] blocks high standing at [feet]. Both sides ask: one draws it there, the other finds it under the gaze. */
            fun spot(feet: Vec3, tall: Double, eye: Vec3): Vec3 {
                val head = feet.add(0.0, tall, 0.0)
                return head.add(0.0, GAP + size(eye.distanceTo(head)) / 2, 0.0)
            }

            /** Whether an [eye] looking along [look] is on the pattern at [spot]: anywhere on it, and a little past its edge. */
            fun gazed(spot: Vec3, eye: Vec3, look: Vec3): Boolean {
                val way = spot.subtract(eye)
                val far = way.length()
                if (far < 1e-3) return true
                val off = way.subtract(look.scale(way.dot(look))).length()
                return way.dot(look) > 0 && off <= size(far) * 0.75 + far * 0.03
            }
        }
    }

    /** A sheet of the Scribe's notebook in the hands of [entity], with [power] on it; [pattern] is the one it is written from, or -1. */
    data class Page(val kind: Kind, val entity: Int, val power: String, val pattern: Int = -1) : NotebookShape {
        enum class Kind {
            /** The pattern comes off the air onto the paper, and the page folds away. */
            WRITE,

            /** The same, but the letters run and the sheet falls to pieces. */
            SMUDGE,

            /** The page tears out of the air and burns, and its letters make the pattern again. */
            CAST,

            /** The power did not come: the fire goes back and the page with it. */
            RETURN,
        }

        companion object {
            /** Writing: the strips are on the paper, the lines are down, the sheet begins to fold, and is put away. */
            const val LAID = 9
            const val LINES = 20
            const val FOLD = 26
            const val STOW = 38

            /** Using: the sheet is out, it has burnt, and the power comes out of the pattern. Shared: the power waits for it. */
            const val TORN = 4
            const val RELEASE = 12
        }
    }

    companion object {
        /** The longest name of a power. */
        private const val MAX_POWER = 64

        private const val PATTERN = 0
        private const val PAGE = 1

        internal fun write(buf: RegistryFriendlyByteBuf, payload: NotebookShape) {
            when (payload) {
                is Pattern -> {
                    buf.writeByte(PATTERN)
                    buf.writeVarInt(payload.id)
                    buf.writeVarInt(payload.entity)
                    buf.writeUtf(payload.power, MAX_POWER)
                    buf.writeFloat(payload.clear)
                }
                is Page -> {
                    buf.writeByte(PAGE)
                    buf.writeByte(payload.kind.ordinal)
                    buf.writeVarInt(payload.entity)
                    buf.writeUtf(payload.power, MAX_POWER)
                    buf.writeVarInt(payload.pattern + 1)
                }
            }
        }

        internal fun read(buf: RegistryFriendlyByteBuf): NotebookShape = when (val tag = buf.readByte().toInt()) {
            PATTERN -> Pattern(buf.readVarInt(), buf.readVarInt(), buf.readUtf(MAX_POWER), buf.readFloat().let { if (it.isFinite()) it.coerceIn(0f, 1f) else 1f })
            PAGE -> {
                val kind = Page.Kind.entries.getOrNull(buf.readByte().toInt()) ?: throw DecoderException("Невідома сторінка")
                Page(kind, buf.readVarInt(), buf.readUtf(MAX_POWER), buf.readVarInt() - 1)
            }
            else -> throw DecoderException("Невідома форма NotebookShape: $tag")
        }
    }
}
