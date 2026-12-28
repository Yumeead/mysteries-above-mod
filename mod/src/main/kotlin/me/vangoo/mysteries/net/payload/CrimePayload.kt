package me.vangoo.mysteries.net.payload

import me.vangoo.mysteries.modId
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.world.item.component.ResolvableProfile
import net.minecraft.world.phys.Vec3
import java.util.Optional

/**
 * Server → client: a Reconstruction of the White Tower's Detective (plan, §7.4), seen by everybody near. [by] is the body of
 * the Detective who raised it: several may stand at once.
 */
sealed interface CrimePayload : CustomPacketPayload {

    val by: Int

    override fun type(): CustomPacketPayload.Type<CrimePayload> = TYPE

    /** [scene] in [episodes]; [leads]: the wheel of whoever gets this is its clock. [veiled] are those who hide from divination. */
    class Open(override val by: Int, val leads: Boolean, val scene: ScenePayload, val episodes: List<Episode>, val veiled: List<Int>, val now: Float) : CrimePayload

    /** [length] ticks of the scene from [start]; [day] is the hour it was then, in ticks of a day. */
    class Episode(val start: Int, val length: Int, val day: Int)

    /** Where the Detective has turned the clock to. */
    class Clock(override val by: Int, val now: Float) : CrimePayload

    /** The gaze has settled on [actor]: known, with a [face] if it is a person, or not. [cracked]: the face they went about in was not their own. */
    class Told(override val by: Int, val actor: Int, val known: Boolean, val face: Optional<ResolvableProfile>, val cracked: Boolean) : CrimePayload

    /** The steps by which [actor] left, for the Detective alone: each a place and a turn. */
    class Steps(override val by: Int, val actor: Int, val steps: List<Pair<Vec3, Float>>) : CrimePayload

    class Shut(override val by: Int) : CrimePayload

    companion object {
        val TYPE: CustomPacketPayload.Type<CrimePayload> = CustomPacketPayload.Type(modId("scene"))

        /** How long the clock and the raised casts take to be there. */
        const val RISE = 45
        /** The steps lie this long. */
        const val STEPS = 1800

        private val INT = ByteBufCodecs.VAR_INT
        private val EPISODE: StreamCodec<RegistryFriendlyByteBuf, Episode> = StreamCodec.composite(INT, Episode::start, INT, Episode::length, INT, Episode::day, ::Episode)
        private val OPEN: StreamCodec<RegistryFriendlyByteBuf, Open> = StreamCodec.composite(
            INT, Open::by, ByteBufCodecs.BOOL, Open::leads, ScenePayload.CODEC, Open::scene, EPISODE.apply(ByteBufCodecs.list(256)), Open::episodes,
            INT.apply(ByteBufCodecs.list(ScenePayload.MAX_ACTORS)).cast(), Open::veiled, ByteBufCodecs.FLOAT, Open::now, ::Open,
        )
        private val CLOCK: StreamCodec<RegistryFriendlyByteBuf, Clock> = StreamCodec.composite(INT, Clock::by, ByteBufCodecs.FLOAT, Clock::now, ::Clock)
        private val TOLD: StreamCodec<RegistryFriendlyByteBuf, Told> = StreamCodec.composite(
            INT, Told::by, INT, Told::actor, ByteBufCodecs.BOOL, Told::known, ByteBufCodecs.optional(ResolvableProfile.STREAM_CODEC), Told::face, ByteBufCodecs.BOOL, Told::cracked, ::Told,
        )
        private val STEP: StreamCodec<RegistryFriendlyByteBuf, Pair<Vec3, Float>> = StreamCodec.composite(Vec3.STREAM_CODEC, { it.first }, ByteBufCodecs.FLOAT, { it.second }, ::Pair)
        private val WAY: StreamCodec<RegistryFriendlyByteBuf, Steps> = StreamCodec.composite(INT, Steps::by, INT, Steps::actor, STEP.apply(ByteBufCodecs.list(512)), Steps::steps, ::Steps)

        val CODEC: StreamCodec<RegistryFriendlyByteBuf, CrimePayload> = StreamCodec.of(
            { buffer, payload ->
                when (payload) {
                    is Open -> { buffer.writeByte(0); OPEN.encode(buffer, payload) }
                    is Clock -> { buffer.writeByte(1); CLOCK.encode(buffer, payload) }
                    is Told -> { buffer.writeByte(2); TOLD.encode(buffer, payload) }
                    is Steps -> { buffer.writeByte(3); WAY.encode(buffer, payload) }
                    is Shut -> { buffer.writeByte(4); buffer.writeVarInt(payload.by) }
                }
            },
            { buffer ->
                when (val kind = buffer.readByte().toInt()) {
                    0 -> OPEN.decode(buffer)
                    1 -> CLOCK.decode(buffer)
                    2 -> TOLD.decode(buffer)
                    3 -> WAY.decode(buffer)
                    4 -> Shut(buffer.readVarInt())
                    else -> throw IllegalArgumentException("Unknown crime payload $kind")
                }
            },
        )
    }
}

/** The Detective's own clock, as their wheel has it now. */
data class SceneClockPayload(val now: Float) : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<SceneClockPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<SceneClockPayload> = CustomPacketPayload.Type(modId("scene_clock"))
        val CODEC: StreamCodec<RegistryFriendlyByteBuf, SceneClockPayload> = ByteBufCodecs.FLOAT.map(::SceneClockPayload, SceneClockPayload::now).cast()
    }
}
