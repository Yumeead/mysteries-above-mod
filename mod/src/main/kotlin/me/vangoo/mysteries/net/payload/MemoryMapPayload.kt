package me.vangoo.mysteries.net.payload

import io.netty.handler.codec.DecoderException
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.pathways.visionary.MemoryMaps
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.codec.StreamDecoder
import net.minecraft.network.codec.StreamMemberEncoder
import net.minecraft.network.protocol.common.custom.CustomPacketPayload

/**
 * Server → client: one fragment of the Visionary's Memory map (a remembered home or grave), packed map colours row by
 * row from the north — sent once when it is drawn and again on joining. Kept apart from the cards: it is big and rare.
 */
data class MemoryMapPayload(val key: String, val colors: ByteArray) : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<MemoryMapPayload> = TYPE

    override fun equals(other: Any?): Boolean = other is MemoryMapPayload && other.key == key && other.colors.contentEquals(colors)
    override fun hashCode(): Int = key.hashCode() * 31 + colors.contentHashCode()

    companion object {
        val TYPE: CustomPacketPayload.Type<MemoryMapPayload> = CustomPacketPayload.Type(modId("memory_map"))

        private const val MAX_KEY = 128
        private const val AREA = MemoryMaps.SIZE * MemoryMaps.SIZE

        val CODEC: StreamCodec<RegistryFriendlyByteBuf, MemoryMapPayload> =
            CustomPacketPayload.codec(
                StreamMemberEncoder { payload, buf ->
                    buf.writeUtf(payload.key, MAX_KEY)
                    buf.writeBytes(payload.colors)
                },
                StreamDecoder { buf ->
                    val key = buf.readUtf(MAX_KEY)
                    if (buf.readableBytes() != AREA) throw DecoderException("Карта пам'яті не того розміру: ${buf.readableBytes()}")
                    MemoryMapPayload(key, ByteArray(AREA).also(buf::readBytes))
                },
            )
    }
}
