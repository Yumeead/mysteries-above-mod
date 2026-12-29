package me.vangoo.mysteries.net.payload

import me.vangoo.mysteries.modId
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload

/** The player has struck at the air or at a block. Vanilla tells the server of an arm that swings, but not whether it was a blow or digging. */
data object SwingPayload : CustomPacketPayload {

    val TYPE: CustomPacketPayload.Type<SwingPayload> = CustomPacketPayload.Type(modId("swing"))
    val CODEC: StreamCodec<RegistryFriendlyByteBuf, SwingPayload> = StreamCodec.unit(SwingPayload)

    override fun type(): CustomPacketPayload.Type<SwingPayload> = TYPE
}
