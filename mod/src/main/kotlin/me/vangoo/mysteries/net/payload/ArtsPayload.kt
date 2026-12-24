package me.vangoo.mysteries.net.payload

import me.vangoo.mysteries.modId
import net.minecraft.core.BlockPos
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.world.phys.Vec3

/** Server → client: the workshop over a lectern opens at [at], or the one that is open is finished. */
data class WorkshopPayload(val at: BlockPos, val open: Boolean) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<WorkshopPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<WorkshopPayload> = CustomPacketPayload.Type(modId("workshop"))
        val CODEC: StreamCodec<RegistryFriendlyByteBuf, WorkshopPayload> = StreamCodec.composite(
            BlockPos.STREAM_CODEC, WorkshopPayload::at, ByteBufCodecs.BOOL, WorkshopPayload::open, ::WorkshopPayload,
        )
    }
}

/** Client → server: what came off the skeleton, as `Spell.code`; the server asks whether it is one. */
data class SpellPayload(val spell: Int) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<SpellPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<SpellPayload> = CustomPacketPayload.Type(modId("spell"))
        val CODEC: StreamCodec<RegistryFriendlyByteBuf, SpellPayload> = StreamCodec.composite(ByteBufCodecs.VAR_INT, SpellPayload::spell, ::SpellPayload)
    }
}

/**
 * Server → client: one stage of [caster]'s spell. The figure is the client's to build; the server says when it goes
 * together, when it leaves the hand along [way], and where and whom it met.
 */
data class ArtPayload(val caster: Int, val spell: Int, val stage: Int, val at: Vec3, val way: Vec3, val met: List<Int>) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<ArtPayload> = TYPE

    companion object {
        const val ASSEMBLE = 0
        const val LOOSE = 1
        const val MEET = 2
        const val BREAK = 3

        val TYPE: CustomPacketPayload.Type<ArtPayload> = CustomPacketPayload.Type(modId("art"))
        val CODEC: StreamCodec<RegistryFriendlyByteBuf, ArtPayload> = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, ArtPayload::caster, ByteBufCodecs.VAR_INT, ArtPayload::spell, ByteBufCodecs.VAR_INT, ArtPayload::stage,
            Vec3.STREAM_CODEC, ArtPayload::at, Vec3.STREAM_CODEC, ArtPayload::way,
            ByteBufCodecs.VAR_INT.apply(ByteBufCodecs.list(32)), ArtPayload::met, ::ArtPayload,
        )
    }
}
