package me.vangoo.mysteries.net.payload

import me.vangoo.domain.rituals.RiteDomain
import me.vangoo.mysteries.modId
import net.minecraft.core.registries.Registries
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.ComponentSerialization
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.world.entity.EntityType
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.component.ResolvableProfile
import net.minecraft.world.phys.Vec3
import java.util.Optional

/**
 * Server → client: a rite as everybody near sees it (White Tower plan, §5), and what comes of it.
 *
 * The rite itself is told as a **state**, over and over ([Frame], every [Frame.EVERY] ticks): whoever walks up in the middle
 * of it sees it as it is, and nothing hangs in the air once the server has stopped speaking of it.
 */
sealed interface RitePayload : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<RitePayload> = TYPE

    enum class Stage {
        /** The film is being drawn after the knife. */
        WALL,
        /** The wicks are lit by the gaze. */
        CANDLES,
        /** Set aside by an expert: all of it stands still until they return. */
        ASIDE,
        /** The flames lean to the offering, the words run round the wall. */
        PRAYER,
        /** Somebody, or one's own strength, answers. */
        ANSWER,
        /** The candles are put out in the reverse order. */
        FAREWELL,
        /** A wall that stands by itself, no rite in it. */
        STANDING,
        /** Nobody took leave of whoever listened: black flames. */
        HAUNTED,
    }

    /** One candle: [heat] 0 → 1 is how near its wick is to catching, or, burning, to going out. */
    data class Flame(val at: Vec3, val color: Int, val heat: Float, val lit: Boolean)

    /**
     * [swept] radians of the wall drawn from [from], as an angle of the look; [progress] 0 → 1 of the stage. [offering] is what
     * burns over [altar]. [words] are written before [caster] while the prayer lasts; they, whose rite it is, read them as they are.
     */
    data class Frame(
        val id: Int, val caster: Int, val at: Vec3, val radius: Float, val stage: Stage, val from: Float, val swept: Float, val progress: Float,
        val domain: RiteDomain?, val color: Int, val flames: List<Flame>, val altar: Vec3, val offering: List<ItemStack>, val words: Component,
    ) : RitePayload {
        companion object {
            const val EVERY = 2
            /** What stands by itself is spoken of seldom. */
            const val SELDOM = 10
            /** The share of the prayer its words take; the rest is left to read the last of them. */
            const val WRITTEN = 0.85f
        }
    }

    /** The wall comes down: gently, or [torn]. */
    data class Gone(val id: Int, val torn: Boolean) : RitePayload

    /** Whoever passed the mirror, the latest first; [hidden]: no divination gets a likeness out of them. */
    data class Face(val type: EntityType<*>, val profile: Optional<ResolvableProfile>, val things: List<ItemStack>, val hidden: Boolean)

    data class Mirror(val at: Vec3, val yaw: Float, val faces: List<Face>) : RitePayload {
        companion object {
            const val MAX = 8
            const val OPEN = 16
            /** How long one face stays in the glass. */
            const val EACH = 34
            fun ticks(faces: Int): Int = OPEN * 2 + faces.coerceAtLeast(1) * EACH
        }
    }

    /** For the medium alone: the last of [scene] through the eyes of its actor [who]. */
    data class LastSight(val scene: ScenePayload, val who: Int) : RitePayload {
        companion object {
            /** How much of its life is shown, and how long the dark stays after. */
            const val BEFORE = 110
            const val DARK = 24
        }
    }

    /** A soul come to an altar from afar: a cast of [profile] with their own turn of the head. [there] false: it leaves. */
    data class Guest(val id: Int, val at: Vec3, val profile: ResolvableProfile, val things: List<ItemStack>, val body: Float, val head: Float, val pitch: Float, val crouched: Boolean, val there: Boolean) : RitePayload

    /** A charm crushed in the hand of [entity]; it opens [Charm.BREAK] ticks later at [at], towards [way]. */
    data class Charm(val entity: Int, val domain: RiteDomain, val at: Vec3, val way: Vec3) : RitePayload {
        companion object {
            const val BREAK = 9
        }
    }

    companion object {
        val TYPE: CustomPacketPayload.Type<RitePayload> = CustomPacketPayload.Type(modId("rite"))
        private const val MAX_LIST = 32

        private fun <E : Enum<E>> of(entries: List<E>): StreamCodec<io.netty.buffer.ByteBuf, E> =
            ByteBufCodecs.VAR_INT.map({ entries[it.coerceIn(0, entries.size - 1)] }, { it.ordinal })

        private val STAGE = of(Stage.entries)
        private val DOMAIN = of(RiteDomain.entries)
        private val STACKS = ItemStack.OPTIONAL_STREAM_CODEC.apply(ByteBufCodecs.list(MAX_LIST))
        private val PROFILE = ByteBufCodecs.optional(ResolvableProfile.STREAM_CODEC)
        private val ENTITY = ByteBufCodecs.registry(Registries.ENTITY_TYPE)
        private val FLAME: StreamCodec<RegistryFriendlyByteBuf, Flame> = StreamCodec.composite(
            Vec3.STREAM_CODEC, Flame::at, ByteBufCodecs.INT, Flame::color, ByteBufCodecs.FLOAT, Flame::heat, ByteBufCodecs.BOOL, Flame::lit, ::Flame,
        )
        private val FLAMES = FLAME.apply(ByteBufCodecs.list(MAX_LIST))
        private val FACE: StreamCodec<RegistryFriendlyByteBuf, Face> = StreamCodec.composite(
            ENTITY, Face::type, PROFILE, Face::profile, STACKS, Face::things, ByteBufCodecs.BOOL, Face::hidden, ::Face,
        )
        private val FACES = FACE.apply(ByteBufCodecs.list(Mirror.MAX))

        val CODEC: StreamCodec<RegistryFriendlyByteBuf, RitePayload> = StreamCodec.of(
            { buf, it ->
                when (it) {
                    is Frame -> {
                        buf.writeByte(0)
                        buf.writeInt(it.id); buf.writeVarInt(it.caster); Vec3.STREAM_CODEC.encode(buf, it.at); buf.writeFloat(it.radius); STAGE.encode(buf, it.stage)
                        buf.writeFloat(it.from); buf.writeFloat(it.swept); buf.writeFloat(it.progress)
                        buf.writeByte(it.domain?.ordinal ?: -1); buf.writeInt(it.color)
                        FLAMES.encode(buf, it.flames); Vec3.STREAM_CODEC.encode(buf, it.altar); STACKS.encode(buf, it.offering)
                        ComponentSerialization.STREAM_CODEC.encode(buf, it.words)
                    }
                    is Gone -> { buf.writeByte(1); buf.writeInt(it.id); buf.writeBoolean(it.torn) }
                    is Mirror -> { buf.writeByte(2); Vec3.STREAM_CODEC.encode(buf, it.at); buf.writeFloat(it.yaw); FACES.encode(buf, it.faces) }
                    is LastSight -> { buf.writeByte(3); ScenePayload.CODEC.encode(buf, it.scene); buf.writeVarInt(it.who) }
                    is Guest -> {
                        buf.writeByte(4)
                        buf.writeInt(it.id); Vec3.STREAM_CODEC.encode(buf, it.at); ResolvableProfile.STREAM_CODEC.encode(buf, it.profile); STACKS.encode(buf, it.things)
                        buf.writeFloat(it.body); buf.writeFloat(it.head); buf.writeFloat(it.pitch); buf.writeBoolean(it.crouched); buf.writeBoolean(it.there)
                    }
                    is Charm -> { buf.writeByte(5); buf.writeVarInt(it.entity); DOMAIN.encode(buf, it.domain); Vec3.STREAM_CODEC.encode(buf, it.at); Vec3.STREAM_CODEC.encode(buf, it.way) }
                }
            },
            { buf ->
                when (val kind = buf.readByte().toInt()) {
                    0 -> Frame(
                        buf.readInt(), buf.readVarInt(), Vec3.STREAM_CODEC.decode(buf), buf.readFloat(), STAGE.decode(buf), buf.readFloat(), buf.readFloat(), buf.readFloat(),
                        RiteDomain.entries.getOrNull(buf.readByte().toInt()), buf.readInt(), FLAMES.decode(buf), Vec3.STREAM_CODEC.decode(buf), STACKS.decode(buf),
                        ComponentSerialization.STREAM_CODEC.decode(buf),
                    )
                    1 -> Gone(buf.readInt(), buf.readBoolean())
                    2 -> Mirror(Vec3.STREAM_CODEC.decode(buf), buf.readFloat(), FACES.decode(buf))
                    3 -> LastSight(ScenePayload.CODEC.decode(buf), buf.readVarInt())
                    4 -> Guest(
                        buf.readInt(), Vec3.STREAM_CODEC.decode(buf), ResolvableProfile.STREAM_CODEC.decode(buf), STACKS.decode(buf),
                        buf.readFloat(), buf.readFloat(), buf.readFloat(), buf.readBoolean(), buf.readBoolean(),
                    )
                    5 -> Charm(buf.readVarInt(), DOMAIN.decode(buf), Vec3.STREAM_CODEC.decode(buf), Vec3.STREAM_CODEC.decode(buf))
                    else -> throw IllegalArgumentException("Unknown rite payload $kind")
                }
            },
        )
    }
}
