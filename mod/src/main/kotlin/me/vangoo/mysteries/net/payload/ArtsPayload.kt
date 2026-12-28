package me.vangoo.mysteries.net.payload

import me.vangoo.mysteries.modId
import net.minecraft.core.BlockPos
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.world.phys.Vec3

/**
 * Server → client: what is going on over the lectern at [at], for everybody near. [stand] is the draft as `Draft.code`;
 * [details] are those the [master] has to offer, [held] the one in the air after their gaze.
 */
data class WorkshopPayload(
    val at: BlockPos, val master: Int, val what: What, val stand: String, val details: List<String>, val held: String, val link: Int, val room: Int, val tint: Int,
) : CustomPacketPayload {

    /** [SIGN]: done, and the master is asked for its name. The last two: the pressed essences have made something, or blown up. */
    enum class What { OPEN, HOLD, SAT, OFF, REFUSED, DYED, DONE, SIGN, SHUT, FUSED, BURST }

    override fun type(): CustomPacketPayload.Type<WorkshopPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<WorkshopPayload> = CustomPacketPayload.Type(modId("workshop"))
        val CODEC: StreamCodec<RegistryFriendlyByteBuf, WorkshopPayload> = StreamCodec.ofMember({ it, buf ->
            buf.writeBlockPos(it.at); buf.writeVarInt(it.master); buf.writeEnum(it.what); buf.writeUtf(it.stand)
            buf.writeCollection(it.details) { b, word -> b.writeUtf(word) }
            buf.writeUtf(it.held); buf.writeVarInt(it.link); buf.writeVarInt(it.room); buf.writeInt(it.tint)
        }, { buf ->
            WorkshopPayload(buf.readBlockPos(), buf.readVarInt(), buf.readEnum(What::class.java), buf.readUtf(), buf.readList { it.readUtf() }, buf.readUtf(), buf.readVarInt(), buf.readVarInt(), buf.readInt())
        })
    }
}

/** Client → server: the hand over the workshop. [detail] is a `Detail.id` or a `Facet.id`, or, for [What.SIGN], the name the spell is given; [link] the half of the stand it is about. */
data class WorkshopHandPayload(val what: What, val detail: String, val link: Int) : CustomPacketPayload {
    enum class What { HOLD, SET, OFF, SIGN }

    override fun type(): CustomPacketPayload.Type<WorkshopHandPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<WorkshopHandPayload> = CustomPacketPayload.Type(modId("workshop_hand"))
        val CODEC: StreamCodec<RegistryFriendlyByteBuf, WorkshopHandPayload> = StreamCodec.ofMember(
            { it, buf -> buf.writeEnum(it.what); buf.writeUtf(it.detail, 32); buf.writeVarInt(it.link) },
            { buf -> WorkshopHandPayload(buf.readEnum(What::class.java), buf.readUtf(32), buf.readVarInt()) },
        )
    }
}

/**
 * Server → client: one stage of a spell at work. The figure is the client's to build out of the spell itself; the server says
 * when it goes together, when a link sets out ([at], along [way], for [ticks]) and where and whom it met.
 *
 * [work] is the number of the cast, [link] which of its two links, [part] which of that link's several bodies (three balls, a
 * seal, a cloud). [essence] is what is there now: after a meeting of two spells it may be neither's.
 */
data class ArtPayload(
    val caster: Int, val work: Int, val link: Int, val part: Int, val spell: String, val essence: Int, val stage: Stage,
    val at: Vec3, val way: Vec3, val ticks: Int, val size: Float, val tint: Int, val met: List<Int>, val path: List<Vec3>,
) : CustomPacketPayload {

    enum class Stage {
        /** The sign in the palm, and the mechanism round it, for [ticks]. */
        ASSEMBLE,
        /** A blow has scattered it. */
        BREAK,
        /** A link sets out. */
        LOOSE,
        /** It has touched: a place, and those in [met]. */
        MEET,
        /** The brass knee opens, and the second link comes out of it. */
        KNEE,
        /** It flies back to the caster. */
        BACK,
        /** What stays in the air there, [size] blocks each way. */
        STAY,
        /** That part of it is over. */
        GONE,
    }

    override fun type(): CustomPacketPayload.Type<ArtPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<ArtPayload> = CustomPacketPayload.Type(modId("art"))
        val CODEC: StreamCodec<RegistryFriendlyByteBuf, ArtPayload> = StreamCodec.ofMember({ it, buf ->
            buf.writeVarInt(it.caster); buf.writeVarInt(it.work); buf.writeVarInt(it.link); buf.writeVarInt(it.part); buf.writeUtf(it.spell); buf.writeVarInt(it.essence); buf.writeEnum(it.stage)
            Vec3.STREAM_CODEC.encode(buf, it.at); Vec3.STREAM_CODEC.encode(buf, it.way); buf.writeVarInt(it.ticks); buf.writeFloat(it.size); buf.writeInt(it.tint)
            buf.writeCollection(it.met) { b, id -> b.writeVarInt(id) }
            buf.writeCollection(it.path) { b, at -> Vec3.STREAM_CODEC.encode(b, at) }
        }, { buf ->
            ArtPayload(
                buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readUtf(), buf.readVarInt(), buf.readEnum(Stage::class.java),
                Vec3.STREAM_CODEC.decode(buf), Vec3.STREAM_CODEC.decode(buf), buf.readVarInt(), buf.readFloat(), buf.readInt(), buf.readList { it.readVarInt() }, buf.readList { Vec3.STREAM_CODEC.decode(it) },
            )
        })
        const val NO_TINT = -1
    }
}
