package me.vangoo.mysteries.net.payload

import io.netty.handler.codec.DecoderException
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Companion.MAX_LENGTH
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Companion.MAX_TICKS
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Companion.NO_ANCHOR
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.ComponentSerialization
import net.minecraft.world.phys.Vec3

/** What any pathway may ask for: light, and what is shown to one pair of eyes alone. */
sealed interface CommonShape : WorldEffectPayload {

    /**
     * A line of light from [from] to [to], sown anew every tick for [ticks]; then it fades.
     * [width] 0 is a thread, 1 a pillar a block across; [sourceWidth] is its width at [from] — a shaft
     * out of the sun is as broad as the sun up there. [color] is RGB.
     */
    data class Beam(
        val from: Vec3,
        val to: Vec3,
        val color: Int,
        val ticks: Int,
        val width: Float,
        val sourceWidth: Float = width,
    ) : CommonShape

    /** A flash at [at]: those within [radius] who look at it see their screen whiten by up to [strength]. */
    data class Flash(val at: Vec3, val color: Int, val radius: Float, val strength: Float) : CommonShape

    /**
     * Words only this client sees, at [at] — or over the head of [anchor] and travelling with it, if it
     * is an entity id rather than [NO_ANCHOR]. They hang for [ticks] in [color] and fade.
     */
    data class Words(val at: Vec3, val anchor: Int, val text: Component, val color: Int, val ticks: Int) : CommonShape

    /** [entities] glow for this client alone for [ticks]: an outline no one else sees. */
    data class Glow(val entities: List<Int>, val ticks: Int) : CommonShape

    companion object {
        const val MAX_GLOW = 64
        const val MAX_WIDTH = 4f
        const val MAX_SOURCE_WIDTH = 32f

        private const val BEAM = 0
        private const val FLASH = 1
        private const val WORDS = 2
        private const val GLOW = 3

        internal fun write(buf: RegistryFriendlyByteBuf, payload: CommonShape) {
            when (payload) {
                is Beam -> {
                    buf.writeByte(BEAM)
                    Vec3.STREAM_CODEC.encode(buf, payload.from)
                    Vec3.STREAM_CODEC.encode(buf, payload.to)
                    buf.writeInt(payload.color)
                    buf.writeVarInt(payload.ticks)
                    buf.writeFloat(payload.width)
                    buf.writeFloat(payload.sourceWidth)
                }
                is Flash -> {
                    buf.writeByte(FLASH)
                    Vec3.STREAM_CODEC.encode(buf, payload.at)
                    buf.writeInt(payload.color)
                    buf.writeFloat(payload.radius)
                    buf.writeFloat(payload.strength)
                }
                is Words -> {
                    buf.writeByte(WORDS)
                    Vec3.STREAM_CODEC.encode(buf, payload.at)
                    buf.writeVarInt(payload.anchor + 1)
                    ComponentSerialization.STREAM_CODEC.encode(buf, payload.text)
                    buf.writeInt(payload.color)
                    buf.writeVarInt(payload.ticks)
                }
                is Glow -> {
                    buf.writeByte(GLOW)
                    buf.writeVarInt(payload.entities.size)
                    payload.entities.forEach(buf::writeVarInt)
                    buf.writeVarInt(payload.ticks)
                }
            }
        }

        internal fun read(buf: RegistryFriendlyByteBuf): CommonShape = when (val tag = buf.readByte().toInt()) {
            BEAM -> {
                var from = Vec3.STREAM_CODEC.decode(buf)
                val to = Vec3.STREAM_CODEC.decode(buf)
                // Cut from the source: where a beam lands is what it is about.
                if (from.distanceTo(to) > MAX_LENGTH) from = to.add(from.subtract(to).normalize().scale(MAX_LENGTH))
                Beam(from, to, buf.readInt(), buf.readVarInt().coerceIn(1, MAX_TICKS),
                    buf.readFloat().coerceIn(0f, MAX_WIDTH), buf.readFloat().coerceIn(0f, MAX_SOURCE_WIDTH))
            }
            FLASH -> Flash(Vec3.STREAM_CODEC.decode(buf), buf.readInt(), buf.readFloat().coerceIn(0f, MAX_LENGTH.toFloat()),
                buf.readFloat().coerceIn(0f, 1f))
            WORDS -> Words(Vec3.STREAM_CODEC.decode(buf), buf.readVarInt() - 1, ComponentSerialization.STREAM_CODEC.decode(buf),
                buf.readInt(), buf.readVarInt().coerceIn(1, MAX_TICKS))
            GLOW -> {
                val count = buf.readVarInt()
                if (count !in 0..MAX_GLOW) throw DecoderException("Забагато обрисів: $count")
                Glow(List(count) { buf.readVarInt() }, buf.readVarInt().coerceIn(1, MAX_TICKS))
            }
            else -> throw DecoderException("Невідома форма CommonShape: $tag")
        }
    }
}
