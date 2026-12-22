package me.vangoo.mysteries.net.payload

import me.vangoo.mysteries.modId
import me.vangoo.mysteries.pathways.visionary.Recollections
import me.vangoo.mysteries.pathways.visionary.Recollections.Recollection
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.world.item.component.ResolvableProfile
import java.util.Optional

/**
 * Server → client: the Visionary's Memory (Good Memory's cards, filled by Telepathy), whole, newest first — sent on
 * joining and whenever a card is kept, read or its body dies. The book's «Пам'ять» draws it; the map fragments travel
 * apart ([MemoryMapPayload]).
 */
data class RecollectionsPayload(val entries: List<Entry>) : CustomPacketPayload {

    /** One card, the face the one remembered truly has, and the face of the one they fear. */
    data class Entry(val card: Recollection, val face: ResolvableProfile?, val fearFace: ResolvableProfile?)

    override fun type(): CustomPacketPayload.Type<RecollectionsPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<RecollectionsPayload> = CustomPacketPayload.Type(modId("recollections"))

        /** More than the Memory keeps; past it the list is foreign input. */
        private const val MAX_CARDS = 64

        private val FACE = ByteBufCodecs.optional(ResolvableProfile.STREAM_CODEC)

        private val ENTRY: StreamCodec<RegistryFriendlyByteBuf, Entry> = StreamCodec.composite(
            ByteBufCodecs.fromCodec(Recollections.RECOLLECTION), Entry::card,
            FACE, { Optional.ofNullable(it.face) },
            FACE, { Optional.ofNullable(it.fearFace) },
        ) { card, face, fear -> Entry(card, face.orElse(null), fear.orElse(null)) }

        val CODEC: StreamCodec<RegistryFriendlyByteBuf, RecollectionsPayload> =
            ENTRY.apply(ByteBufCodecs.list(MAX_CARDS)).map(::RecollectionsPayload, RecollectionsPayload::entries)
    }
}
