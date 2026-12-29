package me.vangoo.mysteries.net.payload

import io.netty.handler.codec.DecoderException
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Companion.MAX_LAW_TICKS
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Companion.MAX_TICKS
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Companion.NO_ANCHOR
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.world.phys.Vec3

/** The Visionary's sight of minds and dreams. */
sealed interface VisionaryShape : WorldEffectPayload {

    /**
     * The Visionary's kit: what a mind sees, or what is seen of a mind. [from] and [to] are entity ids; [detail] and
     * [subject] mean what [kind] says. Everything but [Kind.RIPPLE] goes to one viewer alone: it is drawn in their head.
     */
    data class Mind(val kind: Kind, val from: Int, val to: Int, val ticks: Int, val detail: Int = 0, val subject: Int = 0) : VisionaryShape {
        enum class Kind {
            /** The viewer's own sight bent for [ticks]: [detail] is a [Lens], [to] the body it holds in focus (or [NO_ANCHOR]). */
            LENS,

            /**
             * Rings running from [from]'s eyes to [to]'s head over [RIPPLE_TICKS]: a blow at a mind, seen by all near.
             * [detail] [WHISPER] is a cue instead: one thin ring from the mouth to the ear, and a seed sinking into the head.
             */
            RIPPLE,

            /** The body language of [to]: [detail] is a bitmask of [Tell]s, each shown by the body itself. */
            TELLS,

            /**
             * What [to]'s mind wants, shown by the body itself: [detail] is a bitmask of [Intent]s in its low [INTENT_BITS] and
             * the colour of the power it readies above them; [subject] the entity it thinks of (or [NO_ANCHOR]).
             */
            INTENT,

            /** A see-through double of [to] for [ticks]: [detail] is an [Echo], how it moves. */
            ECHO,

            /** Calm let into [to] for [ticks]: [subject] rings of the colour [detail] round it. */
            AURA,

            /** [to]'s aura, light close round the body for [ticks]: [detail] its pathway's colour, [subject] how strong it is, 1 to 10. */
            HALO,

            /** The viewer's sight narrowed [detail] / 10 times for [ticks], as a spyglass narrows it; 10 lets it go. */
            ZOOM,

            /** The viewer's memory: [detail] is a [Memory]; [to] the body kept, [subject] how many it holds at most. */
            MEMORY,

            /** The Mental Dragon rearing up behind [to] for [ticks]; [detail] [PALE] is the caster's own faint sight of it. */
            LOOM,

            /**
             * A thing of [to]'s dream beside them for [ticks]: [detail] is a [Dream] in its low byte and the heading it lies
             * towards (degrees of yaw) above it; [subject] the raw id of the item a [Dream.KEEPSAKE] shows.
             */
            DREAM,

            /** Dragon scale spreading over [to]'s body from where a blow struck and sliding back: [detail] is the [Side]. */
            SCALES,
        }

        /** Which side of a body a blow came from, as the body faces. */
        enum class Side { FRONT, BACK, LEFT, RIGHT }

        /** What the bottom of a dream gives away: where home is, what is kept closest, where death came. */
        enum class Dream { BED, KEEPSAKE, GRAVE }

        /** What a memory does: keeps a body (the client records its motion while it is in sight), replays them all, or lets one go. */
        enum class Memory { KEEP, RECALL, FORGET }

        /** How a mind's sight is bent: one preset of `MindLens` each. */
        enum class Lens { FOCUS, FRENZY, AWE, CALM, TRANCE, BLINDSPOT, DREAM, MIRROR, UNWIND, CONTEMPLATION, STRUCK }

        /** What a body gives away about how it is. */
        enum class Tell { TREMBLE, LIMP, HUNGER, FEAR, HIDDEN }

        /** What a mind wants: to strike, to reach someone in thought, to use the power it holds ready. */
        enum class Intent { ATTACK, GAZE, CAST }

        /**
         * How a double moves: splits off the body and back, runs ahead of where it goes, slides into its place, or drags
         * behind it. Resending a [LEAD] or a [TRAIL] that is still shown extends it rather than starting it over. The last four
         * step out of the body and do first what it is about to do.
         */
        enum class Echo { SPLIT, LEAD, SETTLE, TRAIL, STRIKE, SHOOT, EAT, FLEE }

        companion object {
            /** Ticks a ripple takes from the eyes to the head. Shared, so the blow lands when the rings do. */
            const val RIPPLE_TICKS = 6

            /** Ticks from the first glimmer of a [Kind.LOOM] to its roar. Shared, so the blow lands when the forefeet do. */
            const val ROAR_TICK = 25

            /** A [Kind.LOOM] no longer than this is one already standing let go at once: its viewer had braced for it. */
            const val BRACED_TICKS = 8

            /** How far from the viewer a kept body is still recalled. */
            const val RECALL_REACH = 64.0

            /** Ticks of motion a memory keeps of each body, and replays. */
            const val MEMORY_TICKS = 60

            /** How many low bits of an [Kind.INTENT]'s detail are its flags: a colour is what is left. */
            const val INTENT_BITS = 8

            /** Ticks a double takes to do what its body is about to. */
            const val ACT_TICKS = 24

            /** A [Kind.RIPPLE] that is a cue whispered, not a blow struck. */
            const val WHISPER = 1

            /** A [Kind.LOOM] the caster sees: the dragon is theirs, so to them it is only a pale shape. */
            const val PALE = 1
        }
    }

    /**
     * A dream bubble in the Mind World at [at], [radius] blocks across, for [ticks]: resent while it lasts, it is extended
     * rather than started over. [flags]: [DARK] — the dreamer is far stronger than the viewer; [POP] — the dream ended; [FAR] — out of sight
     * but within reach, shown as a light on the horizon in its direction.
     */
    data class Bubble(val at: Vec3, val radius: Float, val ticks: Int, val flags: Int = 0) : VisionaryShape {
        companion object {
            const val DARK = 1
            const val POP = 2
            const val FAR = 4

            /** Shown in the waking world too, not only in the Mind World: a dream opening over a sleeper's head. */
            const val WAKE = 8
            const val MAX_RADIUS = 16f
        }
    }

    companion object {
        private const val MIND = 0
        private const val BUBBLE = 1

        internal fun write(buf: RegistryFriendlyByteBuf, payload: VisionaryShape) {
            when (payload) {
                is Mind -> {
                    buf.writeByte(MIND)
                    buf.writeByte(payload.kind.ordinal)
                    buf.writeVarInt(payload.from)
                    buf.writeVarInt(payload.to)
                    buf.writeVarInt(payload.ticks)
                    buf.writeVarInt(payload.detail)
                    buf.writeVarInt(payload.subject)
                }
                is Bubble -> {
                    buf.writeByte(BUBBLE)
                    Vec3.STREAM_CODEC.encode(buf, payload.at)
                    buf.writeFloat(payload.radius)
                    buf.writeVarInt(payload.ticks)
                    buf.writeVarInt(payload.flags)
                }
            }
        }

        internal fun read(buf: RegistryFriendlyByteBuf): VisionaryShape = when (val tag = buf.readByte().toInt()) {
            MIND -> {
                val kind = Mind.Kind.entries.getOrNull(buf.readByte().toInt()) ?: throw DecoderException("Невідома дія розуму")
                Mind(kind, buf.readVarInt(), buf.readVarInt(), buf.readVarInt().coerceIn(1, MAX_LAW_TICKS), buf.readVarInt(), buf.readVarInt())
            }
            BUBBLE -> Bubble(
                Vec3.STREAM_CODEC.decode(buf),
                buf.readFloat().coerceIn(0.5f, Bubble.MAX_RADIUS),
                buf.readVarInt().coerceIn(1, MAX_TICKS),
                buf.readVarInt(),
            )
            else -> throw DecoderException("Невідома форма VisionaryShape: $tag")
        }
    }
}
