package me.vangoo.mysteries.net.payload

import io.netty.handler.codec.DecoderException
import net.minecraft.core.registries.Registries
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.codec.StreamDecoder
import net.minecraft.network.codec.StreamMemberEncoder
import net.minecraft.world.entity.EntityType
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.component.ResolvableProfile
import net.minecraft.world.phys.Vec3
import java.util.Optional

/** What happened round [at], [length] ticks of it: played by the Detective's Reconstruction ([CrimePayload]) and by the last sight of the dead. */
data class ScenePayload(val at: Vec3, val radius: Float, val length: Int, val actors: List<Actor>, val moments: List<Moment>) {

    /** [steps]: tick from the start, then place from the middle in 1/256 of a block, three packed turns, marks and six things. */
    class Actor(val type: EntityType<*>, val face: Optional<ResolvableProfile>, val things: List<ItemStack>, val ticks: IntArray, val places: ShortArray, val rest: ByteArray) {

        /** The stretches it was really watched through, as frames: between two of them it was elsewhere, or came there at one stride. */
        val runs: List<IntRange> by lazy {
            val out = ArrayList<IntRange>()
            var from = 0
            for (i in 1..ticks.size) if (i == ticks.size || ticks[i] - ticks[i - 1] > GAP || place(i).distanceTo(place(i - 1)) > LEAP) {
                out += from until i
                from = i
            }
            out
        }

        /** Where frame [i] stood, from the middle of the scene. */
        fun place(i: Int) = Vec3(places[i * 3] / FINE, places[i * 3 + 1] / FINE, places[i * 3 + 2] / FINE)

        fun marks(i: Int): Int = rest[i * REST + 3].toInt() and 0xFF

        /** Where it stands at [now], from the middle of the scene, if it is there. */
        fun at(now: Float): Vec3? {
            val run = runs.firstOrNull { now >= ticks[it.first] && now <= ticks[it.last] } ?: return null
            val i = frame(run, now)
            val j = minOf(i + 1, run.last)
            return if (i == j) place(i) else place(i).lerp(place(j), ((now - ticks[i]) / (ticks[j] - ticks[i])).toDouble())
        }

        /** The frame of [run] that [now] has come to. */
        fun frame(run: IntRange, now: Float): Int {
            val found = ticks.binarySearch(now.toInt(), run.first, run.last + 1)
            return (if (found >= 0) found else -found - 2).coerceIn(run)
        }

        /** The same body with nothing to know it by. */
        fun faceless() = Actor(type, Optional.empty(), things, ticks, places, rest)
    }

    /** [actor] and [victim] are places in [actors], or -1. */
    class Moment(val kind: Int, val tick: Int, val at: Vec3, val actor: Int, val victim: Int, val block: Int, val item: ItemStack, val power: String = "")

    companion object {
        /** Bytes of [Actor.rest] to a frame. */
        const val REST = 10
        const val FINE = 256.0
        const val MAX_ACTORS = 64
        private const val GAP = 5
        private const val LEAP = 3.0
        private const val MAX_FRAMES = 6000
        private const val MAX_MOMENTS = 256
        private val ENTITY = ByteBufCodecs.registry(Registries.ENTITY_TYPE)
        private val FACE = ByteBufCodecs.optional(ResolvableProfile.STREAM_CODEC)

        val CODEC: StreamCodec<RegistryFriendlyByteBuf, ScenePayload> = StreamCodec.ofMember(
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
                    buf.writeUtf(m.power)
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
                    Moment(buf.readByte().toInt(), buf.readVarInt(), Vec3.STREAM_CODEC.decode(buf), buf.readByte().toInt(), buf.readByte().toInt(), buf.readVarInt(), ItemStack.OPTIONAL_STREAM_CODEC.decode(buf), buf.readUtf())
                }
                ScenePayload(at, radius, length, actors, moments)
            },
        )
    }
}
