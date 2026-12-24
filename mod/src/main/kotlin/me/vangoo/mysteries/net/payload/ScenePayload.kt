package me.vangoo.mysteries.net.payload

import io.netty.handler.codec.DecoderException
import me.vangoo.mysteries.modId
import net.minecraft.core.registries.Registries
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.codec.StreamDecoder
import net.minecraft.network.codec.StreamMemberEncoder
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.world.entity.EntityType
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.component.ResolvableProfile
import net.minecraft.world.phys.Vec3
import java.util.Optional

/** Server → client: what happened round [at] in the [length] ticks the record holds of it, for the Detective to walk through. */
data class ScenePayload(val at: Vec3, val radius: Float, val length: Int, val actors: List<Actor>, val moments: List<Moment>) : CustomPacketPayload {

    /** [steps]: tick from the start, then place from the middle in 1/256 of a block, three packed turns, marks and six things. */
    class Actor(val type: EntityType<*>, val face: Optional<ResolvableProfile>, val things: List<ItemStack>, val ticks: IntArray, val places: ShortArray, val rest: ByteArray)

    /** [actor] and [victim] are places in [actors], or -1. */
    class Moment(val kind: Int, val tick: Int, val at: Vec3, val actor: Int, val victim: Int, val block: Int, val item: ItemStack)

    override fun type(): CustomPacketPayload.Type<ScenePayload> = TYPE

    companion object {
        /** Bytes of [Actor.rest] to a frame. */
        const val REST = 10
        const val FINE = 256.0
        const val MAX_ACTORS = 64
        private const val MAX_FRAMES = 6000
        private const val MAX_MOMENTS = 256
        val TYPE: CustomPacketPayload.Type<ScenePayload> = CustomPacketPayload.Type(modId("scene"))
        private val ENTITY = ByteBufCodecs.registry(Registries.ENTITY_TYPE)
        private val FACE = ByteBufCodecs.optional(ResolvableProfile.STREAM_CODEC)

        val CODEC: StreamCodec<RegistryFriendlyByteBuf, ScenePayload> = CustomPacketPayload.codec(
            StreamMemberEncoder { scene, buf ->
                Vec3.STREAM_CODEC.encode(buf, scene.at)
                buf.writeFloat(scene.radius)
                buf.writeVarInt(scene.length)
                buf.writeVarInt(scene.actors.size)
                for (actor in scene.actors) {
                    ENTITY.encode(buf, actor.type)
                    FACE.encode(buf, actor.face)
                    buf.writeVarInt(actor.things.size)
                    actor.things.forEach { ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, it) }
                    buf.writeVarInt(actor.ticks.size)
                    var last = 0
                    for (tick in actor.ticks) { buf.writeVarInt(tick - last); last = tick }
                    actor.places.forEach { buf.writeShort(it.toInt()) }
                    buf.writeBytes(actor.rest)
                }
                buf.writeVarInt(scene.moments.size)
                for (m in scene.moments) {
                    buf.writeByte(m.kind)
                    buf.writeVarInt(m.tick)
                    Vec3.STREAM_CODEC.encode(buf, m.at)
                    buf.writeByte(m.actor)
                    buf.writeByte(m.victim)
                    buf.writeVarInt(m.block)
                    ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, m.item)
                }
            },
            StreamDecoder { buf ->
                fun count(max: Int): Int = buf.readVarInt().also { if (it !in 0..max) throw DecoderException("Завелика сцена: $it") }
                val at = Vec3.STREAM_CODEC.decode(buf)
                val radius = buf.readFloat()
                val length = buf.readVarInt()
                val actors = List(count(MAX_ACTORS)) {
                    val type = ENTITY.decode(buf)
                    val face = FACE.decode(buf)
                    val things = List(count(Byte.MAX_VALUE.toInt())) { ItemStack.OPTIONAL_STREAM_CODEC.decode(buf) }
                    val n = count(MAX_FRAMES)
                    var last = 0
                    Actor(type, face, things, IntArray(n) { last += buf.readVarInt(); last }, ShortArray(n * 3) { buf.readShort() }, ByteArray(n * REST).also(buf::readBytes))
                }
                val moments = List(count(MAX_MOMENTS)) {
                    Moment(buf.readByte().toInt(), buf.readVarInt(), Vec3.STREAM_CODEC.decode(buf), buf.readByte().toInt(), buf.readByte().toInt(), buf.readVarInt(), ItemStack.OPTIONAL_STREAM_CODEC.decode(buf))
                }
                ScenePayload(at, radius, length, actors, moments)
            },
        )
    }
}
