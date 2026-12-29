package me.vangoo.mysteries.net.payload

import io.netty.handler.codec.DecoderException
import me.vangoo.mysteries.modId
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.codec.StreamDecoder
import net.minecraft.network.codec.StreamMemberEncoder
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.world.item.component.ResolvableProfile

/**
 * Server → client: a shape of light the client builds itself.
 *
 * A beam drawn by the server would be a stream of particle packets every tick for as long as it
 * holds; here it is one packet, and the client sows the light along the line on its own clock.
 * The flash goes the same way for a different reason: only the client knows where its camera
 * looks, so only it can say how hard the flash hits.
 *
 * Every number is clamped on reading: a broken packet must not make a client sow a beam to the
 * edge of the world.
 *
 * One packet, and a file of shapes for each kit ([DoorShape], [FoolShape] and the rest): a group writes
 * and reads its own, here only which group it is. A new shape goes into its group's file; a new
 * group adds itself to both sides of [CODEC].
 */
sealed interface WorldEffectPayload : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<WorldEffectPayload> = TYPE

    companion object {

        const val NO_ANCHOR = -1

        // What the groups clamp by; a limit only one of them needs lives with it.
        const val MAX_TICKS = 200

        /** A law outlasts a light: an edict or a prohibition may stand this long (the Prohibition, 45 s). */
        const val MAX_LAW_TICKS = 1200
        const val MAX_LENGTH = 256.0
        const val MAX_PASSAGE = 64.0

        internal val FACE_CODEC = ByteBufCodecs.optional(ResolvableProfile.STREAM_CODEC)

        val TYPE: CustomPacketPayload.Type<WorldEffectPayload> = CustomPacketPayload.Type(modId("world_effect"))

        private const val COMMON = 0
        private const val FOOL = 1
        private const val JUSTICIAR = 2
        private const val VISIONARY = 3
        private const val DOOR = 4
        private const val TRICK = 5
        private const val STAR = 6
        private const val NOTEBOOK = 7
        private const val TYRANT = 8

        val CODEC: StreamCodec<RegistryFriendlyByteBuf, WorldEffectPayload> =
            CustomPacketPayload.codec(
                StreamMemberEncoder { payload, buf ->
                    when (payload) {
                        is CommonShape -> {
                            buf.writeByte(COMMON)
                            CommonShape.write(buf, payload)
                        }
                        is FoolShape -> {
                            buf.writeByte(FOOL)
                            FoolShape.write(buf, payload)
                        }
                        is JusticiarShape -> {
                            buf.writeByte(JUSTICIAR)
                            JusticiarShape.write(buf, payload)
                        }
                        is VisionaryShape -> {
                            buf.writeByte(VISIONARY)
                            VisionaryShape.write(buf, payload)
                        }
                        is DoorShape -> {
                            buf.writeByte(DOOR)
                            DoorShape.write(buf, payload)
                        }
                        is TrickShape -> {
                            buf.writeByte(TRICK)
                            TrickShape.write(buf, payload)
                        }
                        is StarShape -> {
                            buf.writeByte(STAR)
                            StarShape.write(buf, payload)
                        }
                        is NotebookShape -> {
                            buf.writeByte(NOTEBOOK)
                            NotebookShape.write(buf, payload)
                        }
                        is TyrantShape -> {
                            buf.writeByte(TYRANT)
                            TyrantShape.write(buf, payload)
                        }
                    }
                },
                StreamDecoder { buf ->
                    when (val group = buf.readByte().toInt()) {
                        COMMON -> CommonShape.read(buf)
                        FOOL -> FoolShape.read(buf)
                        JUSTICIAR -> JusticiarShape.read(buf)
                        VISIONARY -> VisionaryShape.read(buf)
                        DOOR -> DoorShape.read(buf)
                        TRICK -> TrickShape.read(buf)
                        STAR -> StarShape.read(buf)
                        NOTEBOOK -> NotebookShape.read(buf)
                        TYRANT -> TyrantShape.read(buf)
                        else -> throw DecoderException("Невідома група форм: $group")
                    }
                },
            )
    }
}
