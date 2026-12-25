package me.vangoo.mysteries.net.payload

import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.ModChannels
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.server.level.ServerPlayer

/**
 * Server → client: what the player is about will cost them sanity, and they can still leave it.
 *
 * Only for a price one can get out of: that is what the warning is for. A price that falls at once, or by chance, needs no
 * packet at all, for the client sees the loss itself.
 */
data class SanityThreatPayload(
    /** How much of it; 0: it is over, paid or left. */
    val price: Int,
    /** How close it is, 0 → 1. */
    val near: Float = 0f,
    /** It comes by itself in so many ticks; 0: only the player can bring it nearer. */
    val ticks: Int = 0,
) : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<SanityThreatPayload> = TYPE

    companion object {

        val TYPE: CustomPacketPayload.Type<SanityThreatPayload> = CustomPacketPayload.Type(modId("sanity_threat"))

        val CODEC: StreamCodec<RegistryFriendlyByteBuf, SanityThreatPayload> = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, SanityThreatPayload::price,
            ByteBufCodecs.FLOAT, SanityThreatPayload::near,
            ByteBufCodecs.VAR_INT, SanityThreatPayload::ticks,
            ::SanityThreatPayload,
        )

        fun over(player: ServerPlayer, price: Int, near: Float = 0f, ticks: Int = 0) =
            ModChannels.SANITY_THREAT.sendTo(listOf(player), SanityThreatPayload(price, near, ticks))

        fun lift(player: ServerPlayer) = over(player, 0)
    }
}
