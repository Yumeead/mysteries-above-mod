package me.vangoo.mysteries.net.payload

import io.netty.handler.codec.DecoderException
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.world.phys.Vec3

/** The Tyrant's sea: what it throws up under the feet and what it hides under the skin. */
sealed interface TyrantShape : WorldEffectPayload {

    /**
     * [body] is carried by the sea along [way], for as long as the client is not told of a [Break]. The shape goes where the
     * body goes, on every client by its own sight of it: nothing about its place is sent.
     */
    data class Lunge(val body: Int, val way: Vec3, val kind: Kind) : TyrantShape {
        enum class Kind {
            /** A swell rises out of the ground and is ridden. */
            WAVE,

            /** In water: one turns in it like a drill. */
            SPIN,

            /** In the air, with nothing under the feet. */
            LEAP,
        }

        companion object {
            /** Ticks for the water to gather under the feet before it goes. */
            const val GATHER = 8
        }
    }

    /**
     * The water that carries [body] has taken [prey] along. Other bodies reach a client later than they go, by two blocks at
     * this speed, and would trail behind the wave that carries them: the client keeps them in it by itself.
     */
    data class Caught(val body: Int, val prey: Int) : TyrantShape

    /** The sea lets [body] go: the crest falls here, or [wall]: it broke upon one. */
    data class Break(val body: Int, val wall: Boolean) : TyrantShape

    /** Scales come up out of the skin of [body] round [at], a place given from between its feet; [cracked]: they gave their all and flew apart. */
    data class Scales(val body: Int, val at: Vec3, val cracked: Boolean) : TyrantShape {
        companion object {
            /** How long the place stays bare after they cracked. */
            const val BARE = 70
        }
    }

    /**
     * A Raging Blow of [body]: the sea comes out of the fist at [from] and goes [way]. Where it is at any tick both sides
     * reckon by the numbers here, so nothing more is sent.
     */
    data class Blow(val body: Int, val from: Vec3, val way: Vec3) : TyrantShape {
        companion object {
            const val START = 0.7
            const val STEP = 0.7
            const val REACH = 4.0
        }
    }

    companion object {
        private const val LUNGE = 0
        private const val BREAK = 1
        private const val SCALES = 2
        private const val CAUGHT = 3
        private const val BLOW = 4

        internal fun write(buf: RegistryFriendlyByteBuf, payload: TyrantShape) {
            when (payload) {
                is Lunge -> {
                    buf.writeByte(LUNGE)
                    buf.writeVarInt(payload.body)
                    Vec3.STREAM_CODEC.encode(buf, payload.way)
                    buf.writeByte(payload.kind.ordinal)
                }
                is Caught -> {
                    buf.writeByte(CAUGHT)
                    buf.writeVarInt(payload.body)
                    buf.writeVarInt(payload.prey)
                }
                is Break -> {
                    buf.writeByte(BREAK)
                    buf.writeVarInt(payload.body)
                    buf.writeBoolean(payload.wall)
                }
                is Scales -> {
                    buf.writeByte(SCALES)
                    buf.writeVarInt(payload.body)
                    Vec3.STREAM_CODEC.encode(buf, payload.at)
                    buf.writeBoolean(payload.cracked)
                }
                is Blow -> {
                    buf.writeByte(BLOW)
                    buf.writeVarInt(payload.body)
                    Vec3.STREAM_CODEC.encode(buf, payload.from)
                    Vec3.STREAM_CODEC.encode(buf, payload.way)
                }
            }
        }

        internal fun read(buf: RegistryFriendlyByteBuf): TyrantShape = when (val tag = buf.readByte().toInt()) {
            LUNGE -> {
                val body = buf.readVarInt()
                val way = way(buf)
                Lunge(body, way, Lunge.Kind.entries.getOrNull(buf.readByte().toInt()) ?: throw DecoderException("Невідомий ривок"))
            }
            CAUGHT -> Caught(buf.readVarInt(), buf.readVarInt())
            BREAK -> Break(buf.readVarInt(), buf.readBoolean())
            SCALES -> Scales(buf.readVarInt(), Vec3.STREAM_CODEC.decode(buf), buf.readBoolean())
            BLOW -> Blow(buf.readVarInt(), Vec3.STREAM_CODEC.decode(buf), way(buf))
            else -> throw DecoderException("Невідома форма TyrantShape: $tag")
        }

        private fun way(buf: RegistryFriendlyByteBuf): Vec3 = Vec3.STREAM_CODEC.decode(buf).let { if (it.lengthSqr() < 1e-6) Vec3(1.0, 0.0, 0.0) else it.normalize() }
    }
}
