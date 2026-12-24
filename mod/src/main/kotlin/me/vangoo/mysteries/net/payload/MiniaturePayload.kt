package me.vangoo.mysteries.net.payload

import io.netty.handler.codec.DecoderException
import me.vangoo.mysteries.modId
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.codec.StreamDecoder
import net.minecraft.network.codec.StreamMemberEncoder
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.world.phys.Vec3

/**
 * Server → client: a place seen in someone's dream as a snow globe — the real blocks round their home, [width]² by
 * [height], x fastest, then z, then y, each a block state id — hung at [at] for [ticks] (Telepathy, Visionary plan
 * §8.10), or a far place in the Astrologer's crystal ball. It is [span] blocks across. Sent to the reader alone.
 */
data class MiniaturePayload(
    val at: Vec3, val width: Int, val height: Int, val states: IntArray, val ticks: Int, val span: Float = 1.35f,
) : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<MiniaturePayload> = TYPE

    override fun equals(other: Any?): Boolean = other is MiniaturePayload && other.at == at && other.width == width &&
        other.height == height && other.states.contentEquals(states) && other.ticks == ticks && other.span == span
    override fun hashCode(): Int = (at.hashCode() * 31 + width) * 31 + states.contentHashCode()

    companion object {
        val TYPE: CustomPacketPayload.Type<MiniaturePayload> = CustomPacketPayload.Type(modId("miniature"))

        const val MAX_SIDE = 16
        private const val MAX_TICKS = 400

        val CODEC: StreamCodec<RegistryFriendlyByteBuf, MiniaturePayload> =
            CustomPacketPayload.codec(
                StreamMemberEncoder { payload, buf ->
                    Vec3.STREAM_CODEC.encode(buf, payload.at)
                    buf.writeVarInt(payload.width)
                    buf.writeVarInt(payload.height)
                    buf.writeVarInt(payload.ticks)
                    buf.writeFloat(payload.span)
                    payload.states.forEach(buf::writeVarInt)
                },
                StreamDecoder { buf ->
                    val at = Vec3.STREAM_CODEC.decode(buf)
                    val width = buf.readVarInt()
                    val height = buf.readVarInt()
                    val ticks = buf.readVarInt()
                    val span = buf.readFloat().coerceIn(0.1f, 4f)
                    if (width !in 1..MAX_SIDE || height !in 1..MAX_SIDE || ticks !in 1..MAX_TICKS) {
                        throw DecoderException("Мініатюра не того розміру: $width × $height, $ticks тіків")
                    }
                    MiniaturePayload(at, width, height, IntArray(width * width * height) { buf.readVarInt() }, ticks, span)
                },
            )
    }
}
