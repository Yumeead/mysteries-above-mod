package me.vangoo.mysteries.net.payload

import kotlin.math.ceil
import kotlin.math.abs
import io.netty.handler.codec.DecoderException
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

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
            const val GATHER = 5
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
     * [slick]: what it leaves on the ground is no plain water, and nobody keeps their feet on it.
     */
    data class Wave(val id: Int, val from: Vec3, val way: Vec3, val full: Boolean, val slick: Boolean = false) : TyrantShape {
        companion object {
            /** Ticks for the lights to cross and the hump to grow before it goes. */
            const val GATHER = 14

            /** Ticks for which nobody keeps their feet where a slick one went over. */
            const val SLICK = 120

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

    /** A blade of wind leaves [body]: from [from] along [way] for [reach] blocks, its edge lying along [across]. */
    data class Blade(val body: Int, val from: Vec3, val way: Vec3, val across: Vec3, val reach: Float) : TyrantShape {
        companion object {
            const val REACH = 22.0
            /** Blocks a tick, and half of its edge. */
            const val SPEED = 1.15
            const val HALF = 0.95
        }
    }

    /** [body] draws the air in for [IN] ticks and lets it go in a ring. */
    data class Squall(val body: Int) : TyrantShape {
        companion object {
            const val IN = 10
            const val OUT = 13
            const val REACH = 10.0

            /** How far out the ring is [since] ticks after it was let go: fast at first, and spent at the end. */
            fun front(since: Double): Double = (since / OUT).coerceIn(0.0, 1.0).let { REACH * (1 - (1 - it) * (1 - it)) }
        }
    }

    /** The wind brings [things] to the palm of [body]. */
    data class Call(val body: Int, val things: List<Int>) : TyrantShape {
        companion object {
            const val TICKS = 60
            /** Ticks a thing rolls over the ground before it flies up. */
            const val ROLLS = 10
        }
    }

    /**
     * A wall of water stands up in an arc, its middle at [from], bulging [way], until a [Break]: `wall` there means that it falls
     * forward and is a [Wave]. [id] is below nought, as a wave's. What flies stops at it, unless it is [owner]'s ([meets]).
     */
    data class Curtain(val id: Int, val from: Vec3, val way: Vec3, val full: Boolean, val owner: Int) : TyrantShape {
        private val side: Vec3 get() = Vec3(-way.z, 0.0, way.x)

        /** The place of it [off] blocks along it from the middle. */
        fun at(off: Double): Vec3 = from.add(side.scale(BOW * sin(off / BOW))).add(way.scale(BOW * (cos(off / BOW) - 1)))

        /** The other way about: how far along it [place] is, and how far before it (less than nothing: behind). */
        fun of(place: Vec3): Pair<Double, Double> {
            val o = place.subtract(from.subtract(way.scale(BOW)))
            val (x, z) = o.dot(side) to o.dot(way)
            return BOW * atan2(x, z) to hypot(x, z) - BOW
        }

        /** Where something that flies straight on from [start] to [end] comes against it; `null`: it goes by. */
        fun meets(start: Vec3, end: Vec3): Vec3? {
            val steps = ceil(start.distanceTo(end) / 0.25).toInt()
            var last = start
            var was = of(start).second
            for (i in 1..steps) {
                val next = start.lerp(end, i / steps.toDouble())
                val now = of(next).second
                if (was * now <= 0 && was != now) {
                    val at = last.lerp(next, was / (was - now))
                    if (abs(of(at).first) <= wide(full) / 2 && at.y in from.y - 0.8..from.y + high(full) + 0.1) return at
                }
                last = next
                was = now
            }
            return null
        }

        companion object {
            const val TICKS = 160
            /** Ticks for it to stand up. */
            const val RISES = 9
            /** The arc is one of a circle so big. */
            const val BOW = 4.2
            fun wide(full: Boolean): Double = if (full) 6.0 else 4.0
            fun high(full: Boolean): Double = if (full) 3.0 else 2.0
        }
    }

    /** Something has flown into the [Curtain] of this [id] at [at] and is lost in it, [hard] of 1 like an arrow: the water gives way there and closes again. */
    data class Dent(val id: Int, val at: Vec3, val hard: Float) : TyrantShape

    /**
     * Told to the one who listens to a far place, and to nobody else: something sounded at [at], as [loud] as 0 → 1. [body] is
     * the id of whoever made the sound, or [NOBODY]. [calls]: it had been quiet there, and a gust goes by from that side.
     */
    data class Ripple(val at: Vec3, val loud: Float, val body: Int, val calls: Boolean) : TyrantShape {
        companion object {
            const val NOBODY = -1
        }
    }

    /** The wind goes from the one who is told to [at] and stays there to listen; `null`: it lets the place go. */
    data class Listen(val at: Vec3?) : TyrantShape

    /** The air under a falling body took the fall upon itself at [at]; [hard] 0 → 1. */
    data class Cushion(val at: Vec3, val hard: Float) : TyrantShape

    /**
     * Lightning is called by [body] down upon [mark] (or [NOBODY]), who is at [at]; [age]: how much of the calling is over already.
     * It gathers, a thread rises from the head of the chosen one, a leader feels its way down, and at [STRIKES] it waits for
     * the [Discharge] of the same [id], which says where it fell in truth.
     */
    data class Bolt(val id: Int, val body: Int, val mark: Int, val at: Vec3, val age: Int, val seed: Int) : TyrantShape {
        companion object {
            const val NOBODY = -1
            const val THREAD = 8
            const val STRIKES = 14
        }
    }

    /**
     * Lightning is let into the world at [at]: the [Bolt] or the [Shaft] called [id] has fallen, or, with an [id] of 0, it came out
     * of a blow. [struck]: the bodies it went through, in pairs: from whom (or [Bolt.NOBODY]: out of [at] itself) to whom. For
     * [reach] blocks it runs out over the ground.
     */
    data class Discharge(val id: Int, val at: Vec3, val reach: Float, val struck: List<Int>) : TyrantShape

    /** An arrow let go from [from] towards [to] by [body]: in [FALLS] ticks lightning falls upon it, and it is a line of silver to the end of its way. */
    data class Shaft(val id: Int, val body: Int, val from: Vec3, val to: Vec3, val seed: Int) : TyrantShape {
        companion object {
            const val FALLS = 3
            const val REACH = 60.0
        }
    }

    /** Words made of sparks out of lightning that went into the ground at [at], for the one they are meant for. */
    data class Herald(val at: Vec3, val text: String, val from: String) : TyrantShape {
        companion object {
            const val TICKS = 130
            const val LONGEST = 256
        }
    }

    /** A cloud gathers [high] above [at], a ball of water swells under it for [HANGS] ticks and bursts, and a corrosive rain falls for [RAINS]; a [Break] of the same [id] disperses it. */
    data class Deluge(val id: Int, val at: Vec3, val high: Float) : TyrantShape {
        companion object {
            const val HANGS = 34
            const val RAINS = 160
            const val RADIUS = 6.0
        }
    }

    /** A whirl of wind holds [body] for [ticks]; 0: it lets go. */
    data class Whirl(val body: Int, val ticks: Int) : TyrantShape

    /** The heart of [body] strikes once, as a storm does, and all the water about it leaps up. */
    data class Heart(val body: Int) : TyrantShape

    /** The [wave]-th wave of the [voice] of [body] goes out of its mouth; [BROKEN]: the song broke off. */
    data class Voice(val body: Int, val voice: Kind, val wave: Int) : TyrantShape {
        enum class Kind { CHARM, DISCORD, THUNDER, SEA }

        companion object {
            const val BROKEN = -1
            const val RADIUS = 14.0
            /** Blocks a wave of it goes in a tick. */
            const val SPEED = 0.9
            /** So near to the singer it is a surf that throws one back. */
            const val NEAR = 8.0
        }
    }

    /** Something comes up out of the depth at [at], [size] blocks across: its shadow is seen for [TICKS] before it. */
    data class Rise(val at: Vec3, val size: Float) : TyrantShape {
        companion object {
            const val TICKS = 26
        }
    }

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
        private const val BLADE = 11
        private const val SQUALL = 12
        private const val CALL = 13
        private const val CURTAIN = 14
        private const val RIPPLE = 15
        private const val LISTEN = 16
        private const val CUSHION = 17
        private const val BOLT = 18
        private const val DISCHARGE = 19
        private const val SHAFT = 20
        private const val HERALD = 21
        private const val DELUGE = 22
        private const val WHIRL = 23
        private const val HEART = 24
        private const val VOICE = 25
        private const val RISE = 26
        private const val DENT = 27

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
                    buf.writeBoolean(payload.slick)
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
                is Blade -> {
                    buf.writeByte(BLADE)
                    buf.writeVarInt(payload.body)
                    Vec3.STREAM_CODEC.encode(buf, payload.from)
                    Vec3.STREAM_CODEC.encode(buf, payload.way)
                    Vec3.STREAM_CODEC.encode(buf, payload.across)
                    buf.writeFloat(payload.reach)
                }
                is Squall -> {
                    buf.writeByte(SQUALL)
                    buf.writeVarInt(payload.body)
                }
                is Call -> {
                    buf.writeByte(CALL)
                    buf.writeVarInt(payload.body)
                    buf.writeVarInt(payload.things.size)
                    payload.things.forEach(buf::writeVarInt)
                }
                is Curtain -> {
                    buf.writeByte(CURTAIN)
                    buf.writeVarInt(payload.id)
                    Vec3.STREAM_CODEC.encode(buf, payload.from)
                    Vec3.STREAM_CODEC.encode(buf, payload.way)
                    buf.writeBoolean(payload.full)
                    buf.writeVarInt(payload.owner)
                }
                is Dent -> {
                    buf.writeByte(DENT)
                    buf.writeVarInt(payload.id)
                    Vec3.STREAM_CODEC.encode(buf, payload.at)
                    buf.writeFloat(payload.hard)
                }
                is Ripple -> {
                    buf.writeByte(RIPPLE)
                    Vec3.STREAM_CODEC.encode(buf, payload.at)
                    buf.writeFloat(payload.loud)
                    buf.writeVarInt(payload.body)
                    buf.writeBoolean(payload.calls)
                }
                is Listen -> {
                    buf.writeByte(LISTEN)
                    place(buf, payload.at)
                }
                is Cushion -> {
                    buf.writeByte(CUSHION)
                    Vec3.STREAM_CODEC.encode(buf, payload.at)
                    buf.writeFloat(payload.hard)
                }
                is Bolt -> {
                    buf.writeByte(BOLT)
                    buf.writeVarInt(payload.id)
                    buf.writeVarInt(payload.body)
                    buf.writeVarInt(payload.mark)
                    Vec3.STREAM_CODEC.encode(buf, payload.at)
                    buf.writeVarInt(payload.age)
                    buf.writeVarInt(payload.seed)
                }
                is Discharge -> {
                    buf.writeByte(DISCHARGE)
                    buf.writeVarInt(payload.id)
                    Vec3.STREAM_CODEC.encode(buf, payload.at)
                    buf.writeFloat(payload.reach)
                    buf.writeVarInt(payload.struck.size)
                    payload.struck.forEach(buf::writeVarInt)
                }
                is Shaft -> {
                    buf.writeByte(SHAFT)
                    buf.writeVarInt(payload.id)
                    buf.writeVarInt(payload.body)
                    Vec3.STREAM_CODEC.encode(buf, payload.from)
                    Vec3.STREAM_CODEC.encode(buf, payload.to)
                    buf.writeVarInt(payload.seed)
                }
                is Herald -> {
                    buf.writeByte(HERALD)
                    Vec3.STREAM_CODEC.encode(buf, payload.at)
                    buf.writeUtf(payload.text, Herald.LONGEST)
                    buf.writeUtf(payload.from, Herald.LONGEST)
                }
                is Deluge -> {
                    buf.writeByte(DELUGE)
                    buf.writeVarInt(payload.id)
                    Vec3.STREAM_CODEC.encode(buf, payload.at)
                    buf.writeFloat(payload.high)
                }
                is Whirl -> {
                    buf.writeByte(WHIRL)
                    buf.writeVarInt(payload.body)
                    buf.writeVarInt(payload.ticks)
                }
                is Heart -> {
                    buf.writeByte(HEART)
                    buf.writeVarInt(payload.body)
                }
                is Voice -> {
                    buf.writeByte(VOICE)
                    buf.writeVarInt(payload.body)
                    buf.writeByte(payload.voice.ordinal)
                    buf.writeVarInt(payload.wave)
                }
                is Rise -> {
                    buf.writeByte(RISE)
                    Vec3.STREAM_CODEC.encode(buf, payload.at)
                    buf.writeFloat(payload.size)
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
            WAVE -> Wave(buf.readVarInt(), Vec3.STREAM_CODEC.decode(buf), way(buf), buf.readBoolean(), buf.readBoolean())
            CLOT -> Clot(buf.readVarInt(), buf.readVarInt())
            STREAM -> Stream(buf.readVarInt(), buf.readVarInt().coerceIn(1, LONGEST))
            WASH -> Wash(Vec3.STREAM_CODEC.decode(buf), way(buf), buf.readBoolean())
            GUIDE -> Guide(place(buf), buf.readVarInt().coerceIn(0, LONGEST))
            BLADE -> Blade(buf.readVarInt(), Vec3.STREAM_CODEC.decode(buf), way(buf), way(buf), buf.readFloat().coerceIn(0f, Blade.REACH.toFloat() + 1))
            SQUALL -> Squall(buf.readVarInt())
            CALL -> Call(buf.readVarInt(), List(buf.readVarInt().coerceIn(0, 256)) { buf.readVarInt() })
            CURTAIN -> Curtain(buf.readVarInt(), Vec3.STREAM_CODEC.decode(buf), way(buf), buf.readBoolean(), buf.readVarInt())
            DENT -> Dent(buf.readVarInt(), Vec3.STREAM_CODEC.decode(buf), buf.readFloat())
            RIPPLE -> Ripple(Vec3.STREAM_CODEC.decode(buf), buf.readFloat().coerceIn(0f, 1f), buf.readVarInt(), buf.readBoolean())
            LISTEN -> Listen(place(buf))
            CUSHION -> Cushion(Vec3.STREAM_CODEC.decode(buf), buf.readFloat().coerceIn(0f, 1f))
            BOLT -> Bolt(buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), Vec3.STREAM_CODEC.decode(buf), buf.readVarInt().coerceIn(0, Bolt.STRIKES), buf.readVarInt())
            DISCHARGE -> Discharge(buf.readVarInt(), Vec3.STREAM_CODEC.decode(buf), buf.readFloat().coerceIn(0f, 16f), List(buf.readVarInt().coerceIn(0, 256)) { buf.readVarInt() })
            SHAFT -> Shaft(buf.readVarInt(), buf.readVarInt(), Vec3.STREAM_CODEC.decode(buf), Vec3.STREAM_CODEC.decode(buf), buf.readVarInt())
            HERALD -> Herald(Vec3.STREAM_CODEC.decode(buf), buf.readUtf(Herald.LONGEST), buf.readUtf(Herald.LONGEST))
            DELUGE -> Deluge(buf.readVarInt(), Vec3.STREAM_CODEC.decode(buf), buf.readFloat().coerceIn(1f, 32f))
            WHIRL -> Whirl(buf.readVarInt(), buf.readVarInt().coerceIn(0, LONGEST))
            HEART -> Heart(buf.readVarInt())
            VOICE -> Voice(buf.readVarInt(), Voice.Kind.entries.getOrNull(buf.readByte().toInt()) ?: throw DecoderException("Невідомий голос"), buf.readVarInt())
            RISE -> Rise(Vec3.STREAM_CODEC.decode(buf), buf.readFloat().coerceIn(0.1f, 6f))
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
