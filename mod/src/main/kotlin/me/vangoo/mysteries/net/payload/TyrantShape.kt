package me.vangoo.mysteries.net.payload

import io.netty.handler.codec.DecoderException
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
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

    /**
     * The Seafarer draws water to the hands of [body]: out of the pool or the sky at [source], or, where all is dry, out of
     * their own palms. [lights]: two azure lights cross before the chest meanwhile, as they do before a great wave.
     */
    data class Draw(val body: Int, val source: Vec3?, val ticks: Int, val lights: Boolean) : TyrantShape

    /**
     * A wall of water that nobody rides: it rises at [from] and rolls [way], [full] if there was water to raise it from. How far
     * it has come at any tick both sides reckon by [pace]. [id] is below nought, so that [Caught] and [Break] tell it from a body.
     */
    data class Wave(val id: Int, val from: Vec3, val way: Vec3, val full: Boolean) : TyrantShape {
        companion object {
            /** Ticks for the lights to cross and the hump to grow before it goes. */
            const val GATHER = 14

            fun wide(full: Boolean): Double = if (full) 7.0 else 5.0
            fun high(full: Boolean): Double = if (full) 3.5 else 2.5
            fun reach(full: Boolean): Double = if (full) 16.0 else 12.0

            /** Blocks it goes in its tick [tick] on the way, having gone [gone]: it gets under way slowly and slows as the crest begins to fall. */
            fun pace(tick: Int, gone: Double, full: Boolean): Double = minOf(0.12 + tick * 0.035, 0.4, 0.22 + (reach(full) - gone) * 0.07)

            /** What it goes over without parting, and how high what it parts round may begin. */
            const val STEP = 1.15
            private const val TOP = 1.9

            /** It closes again so many blocks behind what it has parted round: there it is dry. */
            const val SHELTER = 2.0

            /** How much of its front parts and closes as one. */
            const val LANE = 0.6

            /** Whether at [at] there stands what it does not go over. */
            fun parts(level: Level, at: Vec3): Boolean = !level.noCollision(AABB.ofSize(at.add(0.0, (STEP + TOP) / 2, 0.0), 0.3, TOP - STEP, 0.3))
        }
    }

    /** A clot of water leaves the hands of [body] for the face of [prey]; it is there in [FLIGHT] ticks. */
    data class Clot(val body: Int, val prey: Int) : TyrantShape {
        companion object {
            const val FLIGHT = 9
        }
    }

    /** Living water climbs [body] from the feet to the head, over and over for [ticks], and runs off. */
    data class Stream(val body: Int, val ticks: Int) : TyrantShape {
        companion object {
            /** Ticks from the feet to the head. */
            const val CLIMB = 14
        }
    }

    /** Water washes over the ground or the wall at [at], which faces [side]; [old]: it did so long ago, and only the wet is left to be seen. */
    data class Wash(val at: Vec3, val side: Vec3, val old: Boolean) : TyrantShape {
        companion object {
            const val RADIUS = 3.0
        }
    }

    /** For [ticks] a wind blows past the one who is told of it, towards [to]; `null`: it drops. */
    data class Guide(val to: Vec3?, val ticks: Int) : TyrantShape

    companion object {
        private const val LUNGE = 0
        private const val BREAK = 1
        private const val SCALES = 2
        private const val CAUGHT = 3
        private const val BLOW = 4
        private const val DRAW = 5
        private const val WAVE = 6
        private const val CLOT = 7
        private const val STREAM = 8
        private const val WASH = 9
        private const val GUIDE = 10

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
                is Draw -> {
                    buf.writeByte(DRAW)
                    buf.writeVarInt(payload.body)
                    place(buf, payload.source)
                    buf.writeVarInt(payload.ticks)
                    buf.writeBoolean(payload.lights)
                }
                is Wave -> {
                    buf.writeByte(WAVE)
                    buf.writeVarInt(payload.id)
                    Vec3.STREAM_CODEC.encode(buf, payload.from)
                    Vec3.STREAM_CODEC.encode(buf, payload.way)
                    buf.writeBoolean(payload.full)
                }
                is Clot -> {
                    buf.writeByte(CLOT)
                    buf.writeVarInt(payload.body)
                    buf.writeVarInt(payload.prey)
                }
                is Stream -> {
                    buf.writeByte(STREAM)
                    buf.writeVarInt(payload.body)
                    buf.writeVarInt(payload.ticks)
                }
                is Wash -> {
                    buf.writeByte(WASH)
                    Vec3.STREAM_CODEC.encode(buf, payload.at)
                    Vec3.STREAM_CODEC.encode(buf, payload.side)
                    buf.writeBoolean(payload.old)
                }
                is Guide -> {
                    buf.writeByte(GUIDE)
                    place(buf, payload.to)
                    buf.writeVarInt(payload.ticks)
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
            DRAW -> Draw(buf.readVarInt(), place(buf), buf.readVarInt().coerceIn(1, LONGEST), buf.readBoolean())
            WAVE -> Wave(buf.readVarInt(), Vec3.STREAM_CODEC.decode(buf), way(buf), buf.readBoolean())
            CLOT -> Clot(buf.readVarInt(), buf.readVarInt())
            STREAM -> Stream(buf.readVarInt(), buf.readVarInt().coerceIn(1, LONGEST))
            WASH -> Wash(Vec3.STREAM_CODEC.decode(buf), way(buf), buf.readBoolean())
            GUIDE -> Guide(place(buf), buf.readVarInt().coerceIn(0, LONGEST))
            else -> throw DecoderException("Невідома форма TyrantShape: $tag")
        }

        /** Nothing told by a server keeps a figure alive for longer. */
        private const val LONGEST = 1200

        private fun place(buf: RegistryFriendlyByteBuf, at: Vec3?) {
            buf.writeBoolean(at != null)
            if (at != null) Vec3.STREAM_CODEC.encode(buf, at)
        }

        private fun place(buf: RegistryFriendlyByteBuf): Vec3? = if (buf.readBoolean()) Vec3.STREAM_CODEC.decode(buf) else null

        private fun way(buf: RegistryFriendlyByteBuf): Vec3 = Vec3.STREAM_CODEC.decode(buf).let { if (it.lengthSqr() < 1e-6) Vec3(1.0, 0.0, 0.0) else it.normalize() }
    }
}
