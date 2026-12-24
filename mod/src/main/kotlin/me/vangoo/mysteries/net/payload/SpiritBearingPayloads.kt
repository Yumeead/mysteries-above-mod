package me.vangoo.mysteries.net.payload

import io.netty.handler.codec.DecoderException
import me.vangoo.mysteries.modId
import net.minecraft.core.BlockPos
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.codec.StreamDecoder
import net.minecraft.network.codec.StreamMemberEncoder
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.world.phys.Vec3

/**
 * Server → client: the projection a village casts into the Spirit World — the outline of its own houses, hung with its
 * middle at [at]. Sent once to whoever flies near; the client keeps it until they leave that world.
 */
class SpiritVillagePayload(val at: BlockPos, val houses: List<House>) : CustomPacketPayload {

    /**
     * One building: [width] by [depth] columns from ([x], [z]) off the middle, z fastest. A column stands from [low] to
     * [high] in the colour [tint] (5-6-5) of its topmost block; one with no height at all is open air.
     */
    class House(val x: Int, val z: Int, val width: Int, val depth: Int, val low: ByteArray, val high: ByteArray, val tint: ShortArray)

    override fun type(): CustomPacketPayload.Type<SpiritVillagePayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<SpiritVillagePayload> = CustomPacketPayload.Type(modId("spirit_village"))

        const val MAX_HOUSES = 256
        const val MAX_SIDE = 48

        val CODEC: StreamCodec<RegistryFriendlyByteBuf, SpiritVillagePayload> = CustomPacketPayload.codec(
            StreamMemberEncoder { payload, buf ->
                buf.writeBlockPos(payload.at)
                buf.writeVarInt(payload.houses.size)
                for (house in payload.houses) {
                    buf.writeShort(house.x)
                    buf.writeShort(house.z)
                    buf.writeVarInt(house.width)
                    buf.writeVarInt(house.depth)
                    buf.writeBytes(house.low)
                    buf.writeBytes(house.high)
                    house.tint.forEach { buf.writeShort(it.toInt()) }
                }
            },
            StreamDecoder { buf ->
                val at = buf.readBlockPos()
                val count = buf.readVarInt()
                if (count !in 0..MAX_HOUSES) throw DecoderException("Проєкція селища має $count будинків")
                SpiritVillagePayload(at, List(count) {
                    val x = buf.readShort().toInt()
                    val z = buf.readShort().toInt()
                    val width = buf.readVarInt()
                    val depth = buf.readVarInt()
                    if (width !in 1..MAX_SIDE || depth !in 1..MAX_SIDE) throw DecoderException("Будинок у проєкції: $width × $depth")
                    House(
                        x, z, width, depth, ByteArray(width * depth).also(buf::readBytes), ByteArray(width * depth).also(buf::readBytes),
                        ShortArray(width * depth) { buf.readShort() },
                    )
                })
            },
        )
    }
}

/** Server → client: something the Traveller steers by, hung at [at] until they leave the Spirit World. */
data class SpiritMarkPayload(val at: Vec3, val kind: Kind) : CustomPacketPayload {

    enum class Kind {
        /** Where they came in: a thread runs back to it. Told only to a Traveller. */
        ENTRY,

        /** A lodestone of the real world: a far steady light. */
        LODESTONE,

        /** The sea is about to let go of them, in [EBB_TICKS] or so; and it holds them again. Where does not matter. */
        EBB, FLOW,
    }

    override fun type(): CustomPacketPayload.Type<SpiritMarkPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<SpiritMarkPayload> = CustomPacketPayload.Type(modId("spirit_mark"))

        /** How long before the end the sea's lights begin to go out. */
        const val EBB_TICKS = 300

        val CODEC: StreamCodec<RegistryFriendlyByteBuf, SpiritMarkPayload> = CustomPacketPayload.codec(
            StreamMemberEncoder { payload, buf ->
                Vec3.STREAM_CODEC.encode(buf, payload.at)
                buf.writeEnum(payload.kind)
            },
            StreamDecoder { buf -> SpiritMarkPayload(Vec3.STREAM_CODEC.decode(buf), buf.readEnum(Kind::class.java)) },
        )
    }
}
