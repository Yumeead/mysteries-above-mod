package me.vangoo.mysteries.net.payload

import io.netty.handler.codec.DecoderException
import me.vangoo.mysteries.modId
import net.minecraft.core.BlockPos
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.ComponentSerialization
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.codec.StreamDecoder
import net.minecraft.network.codec.StreamMemberEncoder
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.world.item.component.ResolvableProfile
import net.minecraft.world.phys.Vec3
import java.util.Optional
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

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
 */
sealed interface WorldEffectPayload : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<WorldEffectPayload> = TYPE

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
    ) : WorldEffectPayload

    /** A flash at [at]: those within [radius] who look at it see their screen whiten by up to [strength]. */
    data class Flash(val at: Vec3, val color: Int, val radius: Float, val strength: Float) : WorldEffectPayload

    /**
     * A door whose threshold's middle stands at [footing], opening **into** [facing] — an angle about
     * Y in radians, the direction being `(cos, 0, sin)`: into the wall, or the way one steps through.
     * [kind] says how it comes and goes; it stands open for [holdTicks]. Its rim is [color]; behind it
     * a corridor runs [depth] blocks in and glows [far] at its end — the colour of where it leads.
     * Depth 0 is no corridor at all. [end] says what is to be seen there.
     */
    data class Door(
        val footing: Vec3,
        val facing: Float,
        val kind: DoorKind,
        val holdTicks: Int,
        val depth: Float,
        val color: Int,
        val far: Int,
        val end: DoorEnd = DoorEnd.GLOW,
        /** How many times larger than a person's: a giant's door is a giant one. */
        val scale: Float = 1f,
    ) : WorldEffectPayload

    /**
     * Somebody has just gone through the door standing at [footing]: its leaves are dragged along and shudder. When it is
     * [wary], nobody has: the door itself feels what waits beyond it, and its rim reddens and its leaves tremble until it shuts.
     */
    data class Jolt(val footing: Vec3, val wary: Boolean = false) : WorldEffectPayload

    /** The door standing at [footing] stands [ticks] more and shuts, whatever it was told when it opened. */
    data class Shut(val footing: Vec3, val ticks: Int) : WorldEffectPayload

    /**
     * A Traveller's instant step (Door, Seq. 5): [entity] sets off from [from] in [delay] ticks and is at [to] in [flight]
     * more ([Passage.travelled]). What it leaves on the way are afterimages. One who steps behind somebody comes out facing
     * them: their own sight is carried round by [turn] and [tilt] degrees while they go.
     */
    data class Step(
        val entity: Int, val from: Vec3, val to: Vec3, val color: Int, val delay: Int, val flight: Int,
        val turn: Float = 0f, val tilt: Float = 0f,
    ) : WorldEffectPayload {
        companion object {
            /** A step shorter than this folds no passage: a leaf and the afterimages are all there is of it. */
            const val SHORT = 6.0

            /** Afterimages of a step, and the ticks the last of them takes to go out. */
            const val IMAGES = 3
            const val IMAGE_TICKS = 20
        }
    }

    /** For the Traveller alone, right after a step: [left] of their [MAX] steps are left, the next is back in [ticks]. */
    data class Charges(val left: Int, val ticks: Int) : WorldEffectPayload {
        companion object {
            const val MAX = 3
        }
    }

    /**
     * A door the size of a palm, its middle at [at] on a surface, opening along [into] (a unit vector). [kind] says
     * whose eyes it is for; it stands open for [holdTicks], or until a [Kind.SHUT] comes to the same place.
     */
    data class Peephole(val at: Vec3, val into: Vec3, val kind: Kind, val holdTicks: Int, val color: Int) : WorldEffectPayload {

        enum class Kind {
            /** For the one looking through: the wall's own face with a hole in it, and the server opens what is behind. */
            MINE,

            /** For whoever stands beside them: the little door and a glow in it. */
            SEEN,

            /** For whoever is on the far side: a speck of light in their wall. */
            SPECK,

            /** A lock or a shackle giving way: it opens and shuts by itself. */
            LATCH,

            /** Not a door: the one at this place shuts now. */
            SHUT,
        }

        companion object {
            /** The round is cut, then the leaf turns; shut, it leaves a scar. */
            const val CUT_TICKS = 4
            const val SWING_TICKS = 4
            const val SHUT_TICKS = 4
            const val SCAR_TICKS = 14
        }
    }

    /**
     * A passage folded through space from [from] to [to] — arch after arch of the door's own outline. It
     * builds itself out over [delay] ticks while the doors at its ends open, then for [flight] ticks the
     * Traveller rushes along it ([travelled] says how far), and then it goes out behind them.
     */
    data class Passage(val from: Vec3, val to: Vec3, val color: Int, val delay: Int, val flight: Int) : WorldEffectPayload {
        companion object {
            /**
             * How much of the way is behind the Traveller at [t] (0 → 1) of the flight: a sharp start that
             * eases into the arrival. Shared, so the arches flare exactly where the server has them.
             */
            fun travelled(t: Float): Float = t.coerceIn(0f, 1f).let { 1 - (1 - it) * (1 - it) }
        }
    }

    /**
     * A sheet of paper thrown from [from] to [to]: it spins flat through the air for [ticks] and, if it
     * [hit] something, tears into scraps where it lands; if not, it loses its speed and flutters down.
     */
    data class Sheet(val from: Vec3, val to: Vec3, val ticks: Int, val hit: Boolean) : WorldEffectPayload {
        companion object {
            /** Blocks a thrown sheet covers in a tick. Shared, so the blow lands when the sheet does. */
            const val SPEED = 2.5

            /** Ticks a sheet takes to fly [distance] blocks: never less than one. */
            fun flight(distance: Double): Int = maxOf(1, kotlin.math.ceil(distance / SPEED).toInt())
        }
    }

    /**
     * An air bullet from [from] to [to]: it flies [ticks] at [SPEED] and [end]s by bursting on a body,
     * stopping at a wall or spending itself in the air. [powered] — the heavier shot, bigger in all.
     */
    data class AirShot(val from: Vec3, val to: Vec3, val ticks: Int, val powered: Boolean, val end: End) : WorldEffectPayload {
        enum class End { AIR, WALL, BODY }

        companion object {
            /** Blocks an air bullet covers in a tick. Shared, so the blow lands when the bullet does. */
            const val SPEED = 8.0

            /** Ticks a bullet takes to fly [distance] blocks: never less than one. */
            fun flight(distance: Double): Int = maxOf(1, kotlin.math.ceil(distance / SPEED).toInt())
        }
    }

    /**
     * A spirit pendulum hanging from [holder]'s hand for [ticks]: leaning towards [yaw] (degrees, as
     * an entity faces) and swinging with [strength] (0 → 1). [swing] says how it moves.
     */
    data class Pendulum(val holder: Int, val yaw: Float, val strength: Float, val swing: Swing, val ticks: Int) : WorldEffectPayload {
        enum class Swing {
            /** Leans and swings towards the mark. */
            SEEK,

            /** Trembles: the mark is a Sequence above the Seer, and its way is only half there. */
            FOG,

            /** Hangs dead still: the mark is in no world the chain can reach. */
            STILL,

            /** Spins and snaps: the mark is far above the Seer, or shielded. */
            SNAP,

            /** A Hypnotist's pocket watch: gold, swinging ever wider towards [yaw] as [strength] grows, ticking slower. */
            WATCH,
        }
    }

    /** The dreamer's sight for [ticks]: grey and blurred, by [haze] (0 → 1). For the dreamer alone. */
    data class Vision(val ticks: Int, val haze: Float) : WorldEffectPayload

    /**
     * The body of [entity] becomes paper where it stood, at [at] facing [yaw] (degrees, as the body
     * turns): a paper figure in its very pose is struck through at once, falls apart into scraps and is
     * gone. The client takes the pose from the entity if it has it, and stands the figure upright if not.
     */
    data class Effigy(val entity: Int, val at: Vec3, val yaw: Float) : WorldEffectPayload

    /**
     * Words only this client sees, at [at] — or over the head of [anchor] and travelling with it, if it
     * is an entity id rather than [NO_ANCHOR]. They hang for [ticks] in [color] and fade.
     */
    data class Words(val at: Vec3, val anchor: Int, val text: Component, val color: Int, val ticks: Int) : WorldEffectPayload

    /**
     * A thread from the hand of [from] to the body of [to] — entity ids both, so it rides them frame
     * by frame. It runs out of the hand, holds for [ticks] and fades. With [pull] it goes taut and
     * flares as it is jerked, the way a puppet's string is.
     */
    data class Thread(val from: Int, val to: Int, val color: Int, val ticks: Int, val pull: Boolean) : WorldEffectPayload {
        companion object {
            /** Ticks a thread takes to run out of the hand to its end. */
            const val REACH_TICKS = 3
        }
    }

    /** [entities] glow for this client alone for [ticks]: an outline no one else sees. */
    data class Glow(val entities: List<Int>, val ticks: Int) : WorldEffectPayload

    /**
     * A ball of threads winding itself at [at] in [color] for [ticks], loop after loop, tighter as it
     * goes; wound, it closes on its middle and is gone — what is left there is the Characteristic.
     */
    data class Spool(val at: Vec3, val color: Int, val ticks: Int) : WorldEffectPayload

    /**
     * A face coming off a head or going onto one — the Faceless's trade. [from] and [to] are entity
     * ids; only [Kind.TAKE] travels between two heads, the rest stay on [from]'s.
     */
    data class Face(val kind: Kind, val from: Int, val to: Int) : WorldEffectPayload {
        enum class Kind {
            /** [from]'s face peels off, flies to [to]'s head and sinks into it. */
            TAKE,

            /** The face [from] wears now peels off, falls and tears to scraps. Sent before the skin goes back. */
            DROP,

            /** A blank paper mask settles on [from]'s face and sinks in. */
            MASK,

            /** The paper mask peels off [from]'s face, falls and tears to scraps. */
            UNMASK,

            /**
             * A scrap of paper with [from]'s face sketched on it comes off their head, flies to [to]'s
             * hand and is gone — the Faceless remembering a face. Sent to the Faceless alone.
             */
            SKETCH,
        }
    }

    /**
     * The Justiciar's law set in iron on [entity] (or in its hand), for [ticks]: [kind] says what is drawn.
     * It is gold for an instant and cools to iron; everything in it stands along the axes of the world.
     * [color] is the gold's RGB. The phases are the client's — ticks are all the server has to agree on.
     */
    data class Edict(val kind: EdictKind, val entity: Int, val color: Int, val ticks: Int) : WorldEffectPayload {
        companion object {
            /** Ticks Authority's aura builds for: three knocks, a pause, the blow. The client flares it on this tick. */
            const val SEAL_TICKS = 120

            /** Ticks between the knocks, each of which lifts the aura a step. */
            const val SEAL_KNOCK_TICKS = 40

            /** Ticks after the blow before the eyes go out. */
            const val STRIKE_TICKS = 2

            /** Ticks the aura takes to burn out after the blow: the tail of the packet's [ticks]. */
            const val AURA_FADE_TICKS = 20

            /** Ticks a hoop takes to break once its term is over: the tail of the packet's [ticks]. */
            const val BREAK_TICKS = 10

            /** Bonds: chains that break out of the ground, one every [BOND_STAGGER_TICKS], each coiling for [BOND_REACH_TICKS]. */
            const val BOND_CHAINS = 3
            const val BOND_STAGGER_TICKS = 3
            const val BOND_REACH_TICKS = 6

            /** The tick chain [chain] snaps tight on the body: the server's ratchet lands on it. */
            fun bondSnap(chain: Int): Int = chain * BOND_STAGGER_TICKS + BOND_REACH_TICKS

            /** The tick the crown, after the last chain, closes on the head. */
            val CROWN_SNAP: Int get() = bondSnap(BOND_CHAINS - 1) + 3

            /** Verdict, Exile: the ticks its wave of force takes to run out and die. */
            const val EXILE_TICKS = 16

            /** Verdict, Imprison: the walls close round the target one layer at a time. */
            const val IMPRISON_LAYERS = 3
            const val IMPRISON_LAYER_TICKS = 3

            /** Verdict, Death: the ticks the Judge's dash takes, the blow landing on the last. */
            const val DEATH_DASH_TICKS = 4

            /** Verdict, Flog: three strokes of the unseen whip, this many ticks apart. */
            const val FLOG_STROKES = 3
            const val FLOG_STROKE_TICKS = 6
        }
    }

    /**
     * A line between two bodies, riding both frame by frame: from [from]'s hand (the eyes, for a needle) to
     * [to]'s body. [shape] says how it is drawn and how long it lives ([Lash.life]).
     */
    /**
     * The Judge's Prohibition, a law over a round of ground: [sign] is what it forbids, [at] and [radius] where. With
     * [breach] set (an entity id, not [NO_ANCHOR]) it is not the law going up but someone breaking it: the sign
     * flashes over them and the law's weight comes down on them.
     */
    data class Prohibition(
        val at: Vec3,
        val radius: Float,
        val sign: ProhibitionSign,
        val ticks: Int,
        val color: Int,
        val breach: Int = NO_ANCHOR,
    ) : WorldEffectPayload {
        companion object {
            /** Ticks the law takes to spread from the Judge's palm to its edge. */
            const val SPREAD_TICKS = 30

            /** Ticks a breach is shown for. */
            const val BREACH_TICKS = 24
        }
    }

    /**
     * A Sheriff's Jurisdiction, the square of ground [half] blocks out from the block [centre]. [kind] says who is told:
     * [Kind.OWN] goes to the Sheriff alone and stands until [Kind.CLEAR] with the same [id]; [Kind.REVEAL] goes to someone
     * who has just walked in, and is only a wave of light running over the ground from [from], gone once it has passed.
     */
    data class Jurisdiction(
        val id: Int,
        val kind: Kind,
        val centre: BlockPos,
        val half: Int,
        val from: Vec3,
        val color: Int,
    ) : WorldEffectPayload {
        enum class Kind { OWN, REVEAL, CLEAR }

        companion object {
            /** Blocks the wave's front runs a tick. */
            const val WAVE_SPEED = 1.2f
        }
    }

    /**
     * The Sheriff's Recognition, for the Sheriff alone: [stage] [Scrutiny.Stage.GAZE] starts four corners closing round
     * [entity] over [ticks]; [Scrutiny.Stage.LOST] lets them go; [Scrutiny.Stage.KNOWN] snaps them shut and flashes.
     */
    data class Scrutiny(val entity: Int, val stage: Stage, val ticks: Int, val color: Int) : WorldEffectPayload {
        enum class Stage { GAZE, LOST, KNOWN }
    }

    data class Lash(val from: Int, val to: Int, val shape: Shape, val color: Int) : WorldEffectPayload {
        enum class Shape(val life: Int) {
            /** A segmented whip swung over the shoulder: it unrolls, cracks at [WHIP_CRACK_TICKS] and is drawn back. */
            WHIP(life = 14),

            /** Two bolts of lightning out of the eyes into the head, crackling; the target's spirit is knocked out of it. */
            NEEDLE(life = 10),

            /** A short arc of lightning that jumps from the blade onto what it struck. */
            BOLT(life = 6),

            /** Lightning crawling over the weapon in the caster's hand ([to] is the caster too), for its whole charge. */
            COAT(life = 200),

            /** Verdict, Death: the Judge's dash to the target, dragging afterimages, and the blow. */
            DASH(life = Edict.DEATH_DASH_TICKS + 14),

            /** Verdict, Flog: the strokes of an unseen whip, torn into the target's body. */
            FLOG(life = Edict.FLOG_STROKES * Edict.FLOG_STROKE_TICKS + 16),

            /**
             * Punishment: [from] (the Paladin) has chosen [to]. A dawn behind the Paladin, unseen shackles on the
             * target's feet, and in the target's own eyes the Paladin grows. As long as the mark lasts.
             */
            MARK(life = 30 * 20),
        }

        companion object {
            /** Ticks a needle or a bolt takes to reach its target. */
            const val REACH_TICKS = 2

            /** Ticks from the swing to the whip's crack. Shared, so the blow lands on the crack. */
            const val WHIP_CRACK_TICKS = 7
        }
    }

    /**
     * The Visionary's kit: what a mind sees, or what is seen of a mind. [from] and [to] are entity ids; [detail] and
     * [subject] mean what [kind] says. Everything but [Kind.RIPPLE] goes to one viewer alone: it is drawn in their head.
     */
    data class Mind(val kind: Kind, val from: Int, val to: Int, val ticks: Int, val detail: Int = 0, val subject: Int = 0) : WorldEffectPayload {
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
        enum class Lens { FOCUS, FRENZY, AWE, CALM, TRANCE, BLINDSPOT, DREAM, MIRROR }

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
    data class Bubble(val at: Vec3, val radius: Float, val ticks: Int, val flags: Int = 0) : WorldEffectPayload {
        companion object {
            const val DARK = 1
            const val POP = 2
            const val FAR = 4

            /** Shown in the waking world too, not only in the Mind World: a dream opening over a sleeper's head. */
            const val WAKE = 8
            const val MAX_RADIUS = 16f
        }
    }

    /**
     * A Trickmaster's sleight (Door, Seq. 8). [kind] says what is seen; [at] is where, [to] a second place or a way,
     * [entity] whose body it is about ([NO_ANCHOR] — nobody's), [ticks] how long it stands.
     */
    data class Trick(
        val kind: Kind,
        val at: Vec3,
        val to: Vec3 = Vec3.ZERO,
        val entity: Int = NO_ANCHOR,
        val ticks: Int = 1,
    ) : WorldEffectPayload {

        enum class Kind {
            /** A scrap of flash paper flares between the fingers of [entity]; the flash itself comes [FLARE_TICKS] later. */
            PAPER,

            /** For the blinded alone: nothing but white for [WHITE_TICKS], and then a sight that comes back slowly. */
            DAZZLE,

            /** The air at [at] shudders once and dust falls off the blocks round it: a blast that was never there. */
            BANG,

            /** For whoever stood by the noise: they hear everything as from under water. */
            DEAF,

            /** A black cloth out of the fist of [entity], hanging over [at] (the middle of its hem) square to [to]. */
            CURTAIN,

            /** The cloth over [at] is struck at [to] and comes down torn. */
            RIP,

            /** Fog out of the sleeve of [entity], filling the ground round [at]. */
            FOG,

            /** The fog round [at] is blown apart along [to]. */
            SCATTER,

            /** [entity] rubs its fingers together: a spark between them. */
            SNAP,

            /** Crystals of ice grow in a chain from the hand of [entity] to [to], and rime spreads there. */
            FROST,

            /** Wind from [at] along [to]: leaves, dust and scraps of paper. */
            GUST,

            /** The ground round [at] shines as if greased. */
            SLICK,

            /** The feet of [entity] go from under it: it lies on its back, then gets up. */
            FALL,

            /** Unseen fingers close on [entity], or on the block at [at], and drag it along [to]. */
            HAND,

            /** For the Trickmaster alone: their own sight folds like a page and opens somewhere else. */
            FOLD,

            /** The stand-in [entity] at [at] was only clothes: it sinks to the ground and melts. */
            HUSK,

            /** Five tiny dark doors shut one after another round the head of [entity]: it is hidden from divination. */
            SEALED,

            /** For the one divined alone: an eye of darkness opens at [at], looks along [to] and shuts. */
            EYE,

            /** The unseen hand of [entity] runs out through the air to [at]: a Traveller's reaches far. */
            REACH,

            /** [entity] has slipped into the edge between worlds: for [ticks] it is a reflection behind glass; one tick, and it is back. */
            GLASS,
        }

        companion object {
            /** Ticks from the paper catching to the flash. Shared, so the eyes go white when the paper does. */
            const val FLARE_TICKS = 3

            /** How long a blinded eye sees nothing at all, before the white begins to thin. */
            const val WHITE_TICKS = 30

            /** Ticks from the fingers snapping to the flame on its mark. */
            const val SPARK_TICKS = 3

            /** Blocks a chain of ice grows in a tick: an arrow's speed. Shared, so the cold lands when the chain does. */
            const val FROST_SPEED = 3.0

            /** Ticks the cloth takes to pour out of the fist, and to come down at the end. */
            const val CLOTH_OPEN = 12
            const val CLOTH_FALL = 22

            /** Half the width and the height of the cloth, in blocks. */
            const val CLOTH_HALF = 2.5
            const val CLOTH_TALL = 3.0

            /** How far the fog and the grease reach, and how long either takes to get there. */
            const val FOG_RADIUS = 8.0
            const val FOG_RISE = 24
            const val FOG_THIN = 40
            const val SLICK_RADIUS = 2.5
            const val SLICK_SPREAD = 8
        }
    }

    /**
     * A discharge running along whatever conducts it, out of the hand of [entity]: [points] of its way and, for each, the
     * index in [parents] of the one it came from (-1 — the hand). It creeps outwards a step at a time.
     */
    data class Current(val entity: Int, val points: List<Vec3>, val parents: List<Int>) : WorldEffectPayload {
        companion object {
            const val MAX_POINTS = 128
        }
    }

    /**
     * The Astrologer's crystal ball (Door, Seq. 7), hung at [at] before the eyes of [owner] for at most [ticks]. Everyone near
     * sees the ball and the dust of stars in it; the [marks], stars that mean something, are sent to the owner alone.
     * With [ring] they are what a likeness is to be compared with: they light only once it stands there, in a ring round it.
     */
    data class Ball(val owner: Int, val at: Vec3, val marks: List<Mark>, val ticks: Int, val ring: Boolean = false) : WorldEffectPayload {

        /** One star: what it stands for, its colour, and whose [face] it turns into when looked at. */
        class Mark(val kind: Kind, val color: Int, val face: ResolvableProfile? = null) {
            enum class Kind { PERSON, DEATH, BED }
        }

        companion object {
            const val MAX_MARKS = 12
            const val RADIUS = 0.5

            /** Ticks for the dark to gather, and then for the glass to close over it. */
            const val GATHER = 8
            const val GLASS = 14

            /** How long a star is looked at before the ball takes it for the answer. */
            const val DWELL = 20

            private const val SPREAD = 0.32
            private const val RING = 0.38
            private const val DRIFT = 0.004
            private const val GOLDEN = 2.399963

            /** How far off a star the eye may be and still be looking at it (cosine, about four and a half degrees). */
            private const val NEAR = 0.9969

            /**
             * Where star [index] of [count] stands in the ball at [at] for an [eye] looking into it, at [age] ticks. Both sides
             * ask it: the client draws the star there, the server finds which of them is being looked at.
             */
            fun spot(at: Vec3, eye: Vec3, index: Int, count: Int, age: Float, ring: Boolean = false): Vec3 {
                val toward = eye.subtract(at).normalize()
                val right = Vec3(toward.z, 0.0, -toward.x).let { if (it.lengthSqr() < 1e-6) Vec3(1.0, 0.0, 0.0) else it.normalize() }
                val up = toward.cross(right)
                val r = if (ring) RING else SPREAD * sqrt((index + 0.5) / count)
                val a = (if (ring) (index + 0.5) * 2 * PI / count else index * GOLDEN) + age * DRIFT
                return at.add(right.scale(cos(a) * r)).add(up.scale(sin(a) * r)).add(toward.scale(0.12))
            }

            /** Which star an [eye] looking along [look] is on, or -1. */
            fun gazed(at: Vec3, eye: Vec3, look: Vec3, count: Int, age: Float, ring: Boolean = false): Int {
                var best = -1
                var closest = NEAR
                for (i in 0 until count) {
                    val cos = spot(at, eye, i, count, age, ring).subtract(eye).normalize().dot(look)
                    if (cos > closest) { closest = cos; best = i }
                }
                return best
            }
        }
    }

    /** What happens in the ball of [owner]. [value] is a star's index or a body's id, whichever [kind] speaks of. */
    data class Omen(val owner: Int, val kind: Kind, val value: Int = 0) : WorldEffectPayload {
        enum class Kind {
            /** Star [value] was looked at long enough: the rest go out. */
            CHOSEN,

            /** Nothing answers but fog. */
            FOG,

            /** The likeness of body [value] falls into the ball: the first of two, or the second. */
            FIRST, SECOND,

            /** The first likeness is still there from the last time. */
            KEPT,

            /** Star [value] of the ring was looked at long enough: whoever it stands for steps out of it, the second likeness. */
            GUESS,

            /** The two likenesses close into one person, or part. */
            SAME, OTHERS,

            /** The glass cracks and goes out. */
            CRACK,
        }
    }

    /**
     * A star in one player's own sky, standing over what it was asked for: [way] is only a direction, for a place is never
     * told in numbers. Sent anew as the target moves. It rises out of [from], the ball it was seen in.
     */
    data class Star(val way: Vec3, val color: Int, val kind: Kind, val from: Vec3 = Vec3.ZERO) : WorldEffectPayload {
        enum class Kind {
            RISE, STAND,

            /** It comes off the sky and is gone. */
            FALL,

            /** It never rises: what it was asked for is in another world, and it sinks into the ground. */
            SINK,
        }
    }

    /**
     * The pattern of [power] (an ability's identity) over body [entity], for a Scribe's eyes alone (Door, Seq. 6): the sign
     * of what was used just now. [clear], 0 to 1, is how firmly it holds: a stronger owner's lines swim. [id] names it when
     * it is written down.
     */
    data class Pattern(val id: Int, val entity: Int, val power: String, val clear: Float) : WorldEffectPayload {
        companion object {
            /** It gathers in strokes, stands, and crumbles in the last ticks of these. */
            const val TICKS = 60
            const val GATHER = 8
            const val CRUMBLE = 12

            private const val SIZE = 0.8
            private const val NEAR = 9.0
            private const val GAP = 0.3

            /** How wide it is for an eye [distance] away: it grows with it, or thirty blocks off it would be a dot. */
            fun size(distance: Double): Double = SIZE * (distance / NEAR).coerceIn(1.0, 3.0)

            /** Its middle, over a body [tall] blocks high standing at [feet]. Both sides ask: one draws it there, the other finds it under the gaze. */
            fun spot(feet: Vec3, tall: Double, eye: Vec3): Vec3 {
                val head = feet.add(0.0, tall, 0.0)
                return head.add(0.0, GAP + size(eye.distanceTo(head)) / 2, 0.0)
            }

            /** Whether an [eye] looking along [look] is on the pattern at [spot]: anywhere on it, and a little past its edge. */
            fun gazed(spot: Vec3, eye: Vec3, look: Vec3): Boolean {
                val way = spot.subtract(eye)
                val far = way.length()
                if (far < 1e-3) return true
                val off = way.subtract(look.scale(way.dot(look))).length()
                return way.dot(look) > 0 && off <= size(far) * 0.75 + far * 0.03
            }
        }
    }

    /** A sheet of the Scribe's notebook in the hands of [entity], with [power] on it; [pattern] is the one it is written from, or -1. */
    data class Page(val kind: Kind, val entity: Int, val power: String, val pattern: Int = -1) : WorldEffectPayload {
        enum class Kind {
            /** The pattern comes off the air onto the paper, and the page folds away. */
            WRITE,

            /** The same, but the letters run and the sheet falls to pieces. */
            SMUDGE,

            /** The page tears out of the air and burns, and its letters make the pattern again. */
            CAST,

            /** The power did not come: the fire goes back and the page with it. */
            RETURN,
        }

        companion object {
            /** Writing: the strips are on the paper, the lines are down, the sheet begins to fold, and is put away. */
            const val LAID = 9
            const val LINES = 20
            const val FOLD = 26
            const val STOW = 38

            /** Using: the sheet is out, it has burnt, and the power comes out of the pattern. Shared: the power waits for it. */
            const val TORN = 4
            const val RELEASE = 12
        }
    }

    /** Scars where somebody passed through space, for the one who sees them ([scars] are added; none — all are forgotten). */
    data class Scars(val scars: List<Scar>) : WorldEffectPayload {

        /**
         * One scar at [at] (on the floor), its plane square to [yaw], [age] ticks old. [arrival]: they came out here, and
         * did not leave from here. Who passed is a [face], or else a [body] of some kind of creature (a registry id).
         */
        class Scar(
            val at: Vec3, val yaw: Float, val color: Int, val age: Int, val arrival: Boolean,
            val face: ResolvableProfile?, val body: Int,
        )

        companion object {
            const val MAX_SCARS = 32
            const val LIFE_TICKS = 6000
        }
    }

    companion object {

        const val NO_ANCHOR = -1
        const val MAX_SPOOL_TICKS = 1200

        /** A law outlasts a light: an edict or a prohibition may stand this long (the Prohibition, 45 s). */
        const val MAX_LAW_TICKS = 1200
        const val MAX_GLOW = 64
        const val MAX_TICKS = 200
        const val MAX_WIDTH = 4f
        const val MAX_SOURCE_WIDTH = 32f
        const val MAX_LENGTH = 256.0
        const val MAX_DEPTH = 8f
        private const val MAX_DOOR_SCALE = 4f
        const val MAX_PASSAGE = 64.0

        val TYPE: CustomPacketPayload.Type<WorldEffectPayload> = CustomPacketPayload.Type(modId("world_effect"))

        val CODEC: StreamCodec<RegistryFriendlyByteBuf, WorldEffectPayload> =
            CustomPacketPayload.codec(
                StreamMemberEncoder { payload, buf ->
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
                        is Door -> {
                            buf.writeByte(DOOR)
                            Vec3.STREAM_CODEC.encode(buf, payload.footing)
                            buf.writeFloat(payload.facing)
                            buf.writeByte(payload.kind.ordinal)
                            buf.writeVarInt(payload.holdTicks)
                            buf.writeFloat(payload.depth)
                            buf.writeInt(payload.color)
                            buf.writeInt(payload.far)
                            buf.writeByte(payload.end.ordinal)
                            buf.writeFloat(payload.scale)
                        }
                        is Trick -> {
                            buf.writeByte(TRICK)
                            buf.writeByte(payload.kind.ordinal)
                            Vec3.STREAM_CODEC.encode(buf, payload.at)
                            Vec3.STREAM_CODEC.encode(buf, payload.to)
                            buf.writeVarInt(payload.entity)
                            buf.writeVarInt(payload.ticks)
                        }
                        is Current -> {
                            buf.writeByte(CURRENT)
                            buf.writeVarInt(payload.entity)
                            buf.writeVarInt(payload.points.size)
                            payload.points.forEachIndexed { i, point ->
                                Vec3.STREAM_CODEC.encode(buf, point)
                                buf.writeVarInt(payload.parents[i] + 1)
                            }
                        }
                        is Shut -> {
                            buf.writeByte(SHUT)
                            Vec3.STREAM_CODEC.encode(buf, payload.footing)
                            buf.writeVarInt(payload.ticks)
                        }
                        is Step -> {
                            buf.writeByte(STEP)
                            buf.writeVarInt(payload.entity)
                            Vec3.STREAM_CODEC.encode(buf, payload.from)
                            Vec3.STREAM_CODEC.encode(buf, payload.to)
                            buf.writeInt(payload.color)
                            buf.writeVarInt(payload.delay)
                            buf.writeVarInt(payload.flight)
                            buf.writeFloat(payload.turn)
                            buf.writeFloat(payload.tilt)
                        }
                        is Charges -> {
                            buf.writeByte(CHARGES)
                            buf.writeByte(payload.left)
                            buf.writeVarInt(payload.ticks)
                        }
                        is Jolt -> {
                            buf.writeByte(JOLT)
                            Vec3.STREAM_CODEC.encode(buf, payload.footing)
                            buf.writeBoolean(payload.wary)
                        }
                        is Ball -> {
                            buf.writeByte(BALL)
                            buf.writeVarInt(payload.owner)
                            Vec3.STREAM_CODEC.encode(buf, payload.at)
                            buf.writeVarInt(payload.ticks)
                            buf.writeBoolean(payload.ring)
                            buf.writeVarInt(payload.marks.size)
                            for (mark in payload.marks) {
                                buf.writeByte(mark.kind.ordinal)
                                buf.writeInt(mark.color)
                                FACE_CODEC.encode(buf, Optional.ofNullable(mark.face))
                            }
                        }
                        is Omen -> {
                            buf.writeByte(OMEN)
                            buf.writeVarInt(payload.owner)
                            buf.writeByte(payload.kind.ordinal)
                            buf.writeVarInt(payload.value)
                        }
                        is Star -> {
                            buf.writeByte(STAR)
                            Vec3.STREAM_CODEC.encode(buf, payload.way)
                            buf.writeInt(payload.color)
                            buf.writeByte(payload.kind.ordinal)
                            Vec3.STREAM_CODEC.encode(buf, payload.from)
                        }
                        is Pattern -> {
                            buf.writeByte(PATTERN)
                            buf.writeVarInt(payload.id)
                            buf.writeVarInt(payload.entity)
                            buf.writeUtf(payload.power, MAX_POWER)
                            buf.writeFloat(payload.clear)
                        }
                        is Page -> {
                            buf.writeByte(PAGE)
                            buf.writeByte(payload.kind.ordinal)
                            buf.writeVarInt(payload.entity)
                            buf.writeUtf(payload.power, MAX_POWER)
                            buf.writeVarInt(payload.pattern + 1)
                        }
                        is Scars -> {
                            buf.writeByte(SCARS)
                            buf.writeVarInt(payload.scars.size)
                            for (scar in payload.scars) {
                                Vec3.STREAM_CODEC.encode(buf, scar.at)
                                buf.writeFloat(scar.yaw)
                                buf.writeInt(scar.color)
                                buf.writeVarInt(scar.age)
                                buf.writeBoolean(scar.arrival)
                                FACE_CODEC.encode(buf, Optional.ofNullable(scar.face))
                                buf.writeVarInt(scar.body)
                            }
                        }
                        is Peephole -> {
                            buf.writeByte(PEEPHOLE)
                            Vec3.STREAM_CODEC.encode(buf, payload.at)
                            Vec3.STREAM_CODEC.encode(buf, payload.into)
                            buf.writeByte(payload.kind.ordinal)
                            buf.writeVarInt(payload.holdTicks)
                            buf.writeInt(payload.color)
                        }
                        is Passage -> {
                            buf.writeByte(PASSAGE)
                            Vec3.STREAM_CODEC.encode(buf, payload.from)
                            Vec3.STREAM_CODEC.encode(buf, payload.to)
                            buf.writeInt(payload.color)
                            buf.writeVarInt(payload.delay)
                            buf.writeVarInt(payload.flight)
                        }
                        is Sheet -> {
                            buf.writeByte(SHEET)
                            Vec3.STREAM_CODEC.encode(buf, payload.from)
                            Vec3.STREAM_CODEC.encode(buf, payload.to)
                            buf.writeVarInt(payload.ticks)
                            buf.writeBoolean(payload.hit)
                        }
                        is AirShot -> {
                            buf.writeByte(AIR_SHOT)
                            Vec3.STREAM_CODEC.encode(buf, payload.from)
                            Vec3.STREAM_CODEC.encode(buf, payload.to)
                            buf.writeVarInt(payload.ticks)
                            buf.writeBoolean(payload.powered)
                            buf.writeByte(payload.end.ordinal)
                        }
                        is Pendulum -> {
                            buf.writeByte(PENDULUM)
                            buf.writeVarInt(payload.holder)
                            buf.writeFloat(payload.yaw)
                            buf.writeFloat(payload.strength)
                            buf.writeByte(payload.swing.ordinal)
                            buf.writeVarInt(payload.ticks)
                        }
                        is Vision -> {
                            buf.writeByte(VISION)
                            buf.writeVarInt(payload.ticks)
                            buf.writeFloat(payload.haze)
                        }
                        is Effigy -> {
                            buf.writeByte(EFFIGY)
                            buf.writeVarInt(payload.entity)
                            Vec3.STREAM_CODEC.encode(buf, payload.at)
                            buf.writeFloat(payload.yaw)
                        }
                        is Words -> {
                            buf.writeByte(WORDS)
                            Vec3.STREAM_CODEC.encode(buf, payload.at)
                            buf.writeVarInt(payload.anchor + 1)
                            ComponentSerialization.STREAM_CODEC.encode(buf, payload.text)
                            buf.writeInt(payload.color)
                            buf.writeVarInt(payload.ticks)
                        }
                        is Thread -> {
                            buf.writeByte(THREAD)
                            buf.writeVarInt(payload.from)
                            buf.writeVarInt(payload.to)
                            buf.writeInt(payload.color)
                            buf.writeVarInt(payload.ticks)
                            buf.writeBoolean(payload.pull)
                        }
                        is Glow -> {
                            buf.writeByte(GLOW)
                            buf.writeVarInt(payload.entities.size)
                            payload.entities.forEach(buf::writeVarInt)
                            buf.writeVarInt(payload.ticks)
                        }
                        is Spool -> {
                            buf.writeByte(SPOOL)
                            Vec3.STREAM_CODEC.encode(buf, payload.at)
                            buf.writeInt(payload.color)
                            buf.writeVarInt(payload.ticks)
                        }
                        is Face -> {
                            buf.writeByte(FACE)
                            buf.writeByte(payload.kind.ordinal)
                            buf.writeVarInt(payload.from)
                            buf.writeVarInt(payload.to)
                        }
                        is Edict -> {
                            buf.writeByte(EDICT)
                            buf.writeByte(payload.kind.ordinal)
                            buf.writeVarInt(payload.entity)
                            buf.writeInt(payload.color)
                            buf.writeVarInt(payload.ticks)
                        }
                        is Prohibition -> {
                            buf.writeByte(PROHIBITION)
                            Vec3.STREAM_CODEC.encode(buf, payload.at)
                            buf.writeFloat(payload.radius)
                            buf.writeByte(payload.sign.ordinal)
                            buf.writeVarInt(payload.ticks)
                            buf.writeInt(payload.color)
                            buf.writeVarInt(payload.breach)
                        }
                        is Jurisdiction -> {
                            buf.writeByte(JURISDICTION)
                            buf.writeVarInt(payload.id)
                            buf.writeByte(payload.kind.ordinal)
                            BlockPos.STREAM_CODEC.encode(buf, payload.centre)
                            buf.writeVarInt(payload.half)
                            Vec3.STREAM_CODEC.encode(buf, payload.from)
                            buf.writeInt(payload.color)
                        }
                        is Scrutiny -> {
                            buf.writeByte(SCRUTINY)
                            buf.writeVarInt(payload.entity)
                            buf.writeByte(payload.stage.ordinal)
                            buf.writeVarInt(payload.ticks)
                            buf.writeInt(payload.color)
                        }
                        is Lash -> {
                            buf.writeByte(LASH)
                            buf.writeVarInt(payload.from)
                            buf.writeVarInt(payload.to)
                            buf.writeByte(payload.shape.ordinal)
                            buf.writeInt(payload.color)
                        }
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
                },
                StreamDecoder { buf ->
                    when (val tag = buf.readByte().toInt()) {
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
                        DOOR -> {
                            val footing = Vec3.STREAM_CODEC.decode(buf)
                            val facing = buf.readFloat().takeIf { it.isFinite() } ?: 0f
                            val kind = DoorKind.entries.getOrNull(buf.readByte().toInt()) ?: throw DecoderException("Невідомі двері")
                            Door(footing, facing, kind, buf.readVarInt().coerceIn(0, MAX_TICKS), buf.readFloat().coerceIn(0f, MAX_DEPTH),
                                buf.readInt(), buf.readInt(),
                                DoorEnd.entries.getOrNull(buf.readByte().toInt()) ?: throw DecoderException("Невідомий кінець коридору"),
                                buf.readFloat().let { if (it.isFinite()) it.coerceIn(1f, MAX_DOOR_SCALE) else 1f })
                        }
                        JOLT -> Jolt(Vec3.STREAM_CODEC.decode(buf), buf.readBoolean())
                        SHUT -> Shut(Vec3.STREAM_CODEC.decode(buf), buf.readVarInt().coerceIn(0, MAX_TICKS))
                        STEP -> Step(
                            buf.readVarInt(), Vec3.STREAM_CODEC.decode(buf), Vec3.STREAM_CODEC.decode(buf), buf.readInt(),
                            buf.readVarInt().coerceIn(0, MAX_TICKS), buf.readVarInt().coerceIn(1, MAX_TICKS),
                            buf.readFloat().coerceIn(-180f, 180f), buf.readFloat().coerceIn(-180f, 180f),
                        )
                        CHARGES -> Charges(buf.readByte().toInt().coerceIn(0, Charges.MAX), buf.readVarInt().coerceAtLeast(0))
                        PEEPHOLE -> {
                            val at = Vec3.STREAM_CODEC.decode(buf)
                            val into = Vec3.STREAM_CODEC.decode(buf).let { if (it.lengthSqr() < 1e-6) Vec3(0.0, 0.0, 1.0) else it.normalize() }
                            val kind = Peephole.Kind.entries.getOrNull(buf.readByte().toInt()) ?: throw DecoderException("Невідоме вічко")
                            Peephole(at, into, kind, buf.readVarInt().coerceIn(0, MAX_TICKS), buf.readInt())
                        }
                        PASSAGE -> {
                            val from = Vec3.STREAM_CODEC.decode(buf)
                            var to = Vec3.STREAM_CODEC.decode(buf)
                            if (from.distanceTo(to) > MAX_PASSAGE) to = from.add(to.subtract(from).normalize().scale(MAX_PASSAGE))
                            Passage(from, to, buf.readInt(), buf.readVarInt().coerceIn(0, MAX_TICKS), buf.readVarInt().coerceIn(1, MAX_TICKS))
                        }
                        SHEET -> {
                            val from = Vec3.STREAM_CODEC.decode(buf)
                            var to = Vec3.STREAM_CODEC.decode(buf)
                            if (from.distanceTo(to) > MAX_PASSAGE) to = from.add(to.subtract(from).normalize().scale(MAX_PASSAGE))
                            Sheet(from, to, buf.readVarInt().coerceIn(1, MAX_TICKS), buf.readBoolean())
                        }
                        AIR_SHOT -> {
                            val from = Vec3.STREAM_CODEC.decode(buf)
                            var to = Vec3.STREAM_CODEC.decode(buf)
                            if (from.distanceTo(to) > MAX_PASSAGE) to = from.add(to.subtract(from).normalize().scale(MAX_PASSAGE))
                            val ticks = buf.readVarInt().coerceIn(1, MAX_TICKS)
                            val powered = buf.readBoolean()
                            val end = AirShot.End.entries.getOrNull(buf.readByte().toInt()) ?: throw DecoderException("Невідомий кінець кулі")
                            AirShot(from, to, ticks, powered, end)
                        }
                        PENDULUM -> Pendulum(
                            buf.readVarInt(),
                            buf.readFloat().takeIf { it.isFinite() } ?: 0f,
                            buf.readFloat().coerceIn(0f, 1f),
                            Pendulum.Swing.entries.getOrNull(buf.readByte().toInt()) ?: throw DecoderException("Невідомий розмах"),
                            buf.readVarInt().coerceIn(1, MAX_TICKS),
                        )
                        VISION -> Vision(buf.readVarInt().coerceIn(1, MAX_TICKS), buf.readFloat().coerceIn(0f, 1f))
                        EFFIGY -> Effigy(buf.readVarInt(), Vec3.STREAM_CODEC.decode(buf), buf.readFloat().takeIf { it.isFinite() } ?: 0f)
                        WORDS -> Words(Vec3.STREAM_CODEC.decode(buf), buf.readVarInt() - 1, ComponentSerialization.STREAM_CODEC.decode(buf),
                            buf.readInt(), buf.readVarInt().coerceIn(1, MAX_TICKS))
                        THREAD -> Thread(buf.readVarInt(), buf.readVarInt(), buf.readInt(), buf.readVarInt().coerceIn(1, MAX_TICKS), buf.readBoolean())
                        GLOW -> {
                            val count = buf.readVarInt()
                            if (count !in 0..MAX_GLOW) throw DecoderException("Забагато обрисів: $count")
                            Glow(List(count) { buf.readVarInt() }, buf.readVarInt().coerceIn(1, MAX_TICKS))
                        }
                        SPOOL -> Spool(Vec3.STREAM_CODEC.decode(buf), buf.readInt(), buf.readVarInt().coerceIn(1, MAX_SPOOL_TICKS))
                        FACE -> {
                            val kind = Face.Kind.entries.getOrNull(buf.readByte().toInt())
                                ?: throw DecoderException("Невідомий рух обличчя")
                            Face(kind, buf.readVarInt(), buf.readVarInt())
                        }
                        EDICT -> {
                            val kind = EdictKind.entries.getOrNull(buf.readByte().toInt()) ?: throw DecoderException("Невідомий едикт")
                            Edict(kind, buf.readVarInt(), buf.readInt(), buf.readVarInt().coerceIn(1, MAX_LAW_TICKS))
                        }
                        LASH -> {
                            val from = buf.readVarInt()
                            val to = buf.readVarInt()
                            val shape = Lash.Shape.entries.getOrNull(buf.readByte().toInt()) ?: throw DecoderException("Невідома лінія")
                            Lash(from, to, shape, buf.readInt())
                        }
                        PROHIBITION -> {
                            val at = Vec3.STREAM_CODEC.decode(buf)
                            val radius = buf.readFloat().takeIf { it.isFinite() }?.coerceIn(0f, MAX_LENGTH.toFloat()) ?: 0f
                            val sign = ProhibitionSign.entries.getOrNull(buf.readByte().toInt()) ?: throw DecoderException("Невідома заборона")
                            Prohibition(at, radius, sign, buf.readVarInt().coerceIn(1, MAX_LAW_TICKS), buf.readInt(), buf.readVarInt())
                        }
                        JURISDICTION -> {
                            val id = buf.readVarInt()
                            val kind = Jurisdiction.Kind.entries.getOrNull(buf.readByte().toInt()) ?: throw DecoderException("Невідома юрисдикція")
                            val centre = BlockPos.STREAM_CODEC.decode(buf)
                            val half = buf.readVarInt().coerceIn(0, MAX_JURISDICTION)
                            var from = Vec3.STREAM_CODEC.decode(buf)
                            // The wave starts on the ground it lights, not anywhere a broken packet says.
                            if (from.distanceTo(Vec3.atBottomCenterOf(centre)) > half * 1.5 + 4) from = Vec3.atBottomCenterOf(centre)
                            Jurisdiction(id, kind, centre, half, from, buf.readInt())
                        }
                        SCRUTINY -> {
                            val entity = buf.readVarInt()
                            val stage = Scrutiny.Stage.entries.getOrNull(buf.readByte().toInt()) ?: throw DecoderException("Невідомий погляд")
                            Scrutiny(entity, stage, buf.readVarInt().coerceIn(0, MAX_TICKS), buf.readInt())
                        }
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
                        TRICK -> {
                            val kind = Trick.Kind.entries.getOrNull(buf.readByte().toInt()) ?: throw DecoderException("Невідомий фокус")
                            Trick(kind, Vec3.STREAM_CODEC.decode(buf), Vec3.STREAM_CODEC.decode(buf), buf.readVarInt(), buf.readVarInt().coerceIn(1, MAX_TICKS))
                        }
                        CURRENT -> {
                            val entity = buf.readVarInt()
                            val size = buf.readVarInt()
                            if (size !in 0..Current.MAX_POINTS) throw DecoderException("Завеликий розряд: $size")
                            val points = ArrayList<Vec3>(size)
                            val parents = ArrayList<Int>(size)
                            for (i in 0 until size) {
                                points += Vec3.STREAM_CODEC.decode(buf)
                                // Only ever from a point already read: a loop would never end on the client.
                                parents += (buf.readVarInt() - 1).coerceIn(-1, i - 1)
                            }
                            Current(entity, points, parents)
                        }
                        BALL -> {
                            val owner = buf.readVarInt()
                            val at = Vec3.STREAM_CODEC.decode(buf)
                            val ticks = buf.readVarInt().coerceIn(1, MAX_LAW_TICKS)
                            val ring = buf.readBoolean()
                            val size = buf.readVarInt()
                            if (size !in 0..Ball.MAX_MARKS) throw DecoderException("Забагато зір у кулі: $size")
                            Ball(owner, at, List(size) {
                                val kind = Ball.Mark.Kind.entries.getOrNull(buf.readByte().toInt()) ?: throw DecoderException("Невідома зоря")
                                Ball.Mark(kind, buf.readInt(), FACE_CODEC.decode(buf).orElse(null))
                            }, ticks, ring)
                        }
                        OMEN -> {
                            val owner = buf.readVarInt()
                            val kind = Omen.Kind.entries.getOrNull(buf.readByte().toInt()) ?: throw DecoderException("Невідоме знамення")
                            Omen(owner, kind, buf.readVarInt())
                        }
                        STAR -> {
                            val way = Vec3.STREAM_CODEC.decode(buf).let { if (it.lengthSqr() < 1e-6) Vec3(0.0, 1.0, 0.0) else it.normalize() }
                            val color = buf.readInt()
                            val kind = Star.Kind.entries.getOrNull(buf.readByte().toInt()) ?: throw DecoderException("Невідома зоря")
                            Star(way, color, kind, Vec3.STREAM_CODEC.decode(buf))
                        }
                        PATTERN -> Pattern(buf.readVarInt(), buf.readVarInt(), buf.readUtf(MAX_POWER), buf.readFloat().let { if (it.isFinite()) it.coerceIn(0f, 1f) else 1f })
                        PAGE -> {
                            val kind = Page.Kind.entries.getOrNull(buf.readByte().toInt()) ?: throw DecoderException("Невідома сторінка")
                            Page(kind, buf.readVarInt(), buf.readUtf(MAX_POWER), buf.readVarInt() - 1)
                        }
                        SCARS -> {
                            val size = buf.readVarInt()
                            if (size !in 0..Scars.MAX_SCARS) throw DecoderException("Забагато шрамів: $size")
                            Scars(List(size) {
                                Scars.Scar(
                                    Vec3.STREAM_CODEC.decode(buf), buf.readFloat(), buf.readInt(),
                                    buf.readVarInt().coerceIn(0, Scars.LIFE_TICKS), buf.readBoolean(),
                                    FACE_CODEC.decode(buf).orElse(null), buf.readVarInt(),
                                )
                            })
                        }
                        else -> throw DecoderException("Невідома форма світла: $tag")
                    }
                },
            )

        private const val BEAM = 0
        private const val FLASH = 1
        private const val DOOR = 2
        private const val PASSAGE = 3
        private const val SHEET = 4
        private const val EFFIGY = 5
        private const val WORDS = 6
        private const val GLOW = 7
        private const val THREAD = 8
        private const val SPOOL = 9
        private const val FACE = 10
        private const val AIR_SHOT = 11
        private const val PENDULUM = 12
        private const val VISION = 13
        private const val EDICT = 14
        private const val LASH = 15
        private const val PROHIBITION = 16
        private const val JURISDICTION = 17
        private const val SCRUTINY = 18
        private const val MIND = 19
        private const val BUBBLE = 20
        private const val JOLT = 21
        private const val PEEPHOLE = 22
        private const val TRICK = 23
        private const val CURRENT = 24
        private const val BALL = 25
        private const val OMEN = 26
        private const val STAR = 27
        private const val SCARS = 28
        private const val PATTERN = 29
        private const val PAGE = 30
        private const val SHUT = 31
        private const val STEP = 32
        private const val CHARGES = 33

        /** The longest name of a power. */
        private const val MAX_POWER = 64

        private val FACE_CODEC = ByteBufCodecs.optional(ResolvableProfile.STREAM_CODEC)

        /** The widest a Sheriff's square may reach out from its centre. */
        const val MAX_JURISDICTION = 256
    }
}

/** What an [WorldEffectPayload.Edict] draws. */
/** What a Prohibition forbids: the novel's own examples. */
enum class ProhibitionSign {
    FLIGHT,
    TELEPORTATION,
    INVISIBILITY,
    UNDEAD,
}

enum class EdictKind {
    /** A square frame over the hand, built a side at a time, closed and struck down into the palm: Authority. */
    SEAL,

    /** Three square hoops dropped down the body — ankles, belt, chest — that snap shut and cool to iron. */
    BONDS,

    /** A small hoop on the head, after the others: for a Beyonder, whose powers are locked. */
    CROWN,

    /** Verdict, Exile: a wave of force out from the Judge. */
    EXILE,

    /** Verdict, Imprison: transparent walls closing round the target in layers, a viscous liquid running down them. */
    IMPRISON,

    /** Verdict, Confinement: a transparent cell round where the target stood, rippling where it is struck. */
    CONFINE,

    /** Nothing of its own: whatever holds the body (chains, ring, walls) comes apart in this many ticks. */
    LOOSEN,
}

/** What stands at the end of a door's corridor. */
enum class DoorEnd {
    /** A glow in the colour of the place it leads to. */
    GLOW,

    /** Blackness and white stars: the Door from Seq. 7 on, whose doors look out between places. */
    STARS,

    /** The Spirit World's sea of colours. */
    SPIRIT,
}

/**
 * How a door comes and goes, in ticks of each phase — in this order, any of them possibly none:
 * a line widens into a door ([unfold]), its outline is cut round the arch ([cut]), its leaves swing
 * open ([open]), it stands open (the packet's hold), they swing shut ([close]), it narrows back into
 * a line ([fold]), and what is left of its outline goes out pixel by pixel ([scar]).
 *
 * Shared by both sides so the server's passage waits exactly as long as the leaves take to open.
 */
enum class DoorKind(
    val unfold: Int,
    val cut: Int,
    val open: Int,
    val close: Int,
    val fold: Int,
    val scar: Int,
    val leaves: Leaves,
) {
    /** A door in a wall: a crack runs round the arch, and the wall's own face swings open on its jambs. */
    WALL(unfold = 0, cut = 5, open = 3, close = 5, fold = 0, scar = 40, leaves = Leaves.WALL),

    /** A door in the air: its outline is drawn, then the corridor widens out of a line between the jambs. */
    FREE(unfold = 0, cut = 8, open = 6, close = 8, fold = 0, scar = 30, leaves = Leaves.NONE),

    /**
     * Either end of a blink: a line widens into a pale door that swings open at once, stands while the
     * Traveller rushes through, shuts behind them and folds away.
     */
    BLINK(unfold = 1, cut = 0, open = 2, close = 3, fold = 2, scar = 0, leaves = Leaves.PLAIN),

    /**
     * Not the Door's own: a Prohibition of teleportation standing in its way. The crack of a door begins to run, and
     * a heavy rusted leaf falls across it before it can open; later it crumbles away. It never opens.
     */
    RUSTED(unfold = 0, cut = 4, open = 4, close = 0, fold = 0, scar = 18, leaves = Leaves.IRON);

    /** Ticks from the packet until the door stands fully open. */
    val opened: Int get() = unfold + cut + open

    /** Ticks from the packet until the door is shut, held for [hold]. */
    fun shut(hold: Int): Int = opened + hold + close

    /** Ticks from the packet until nothing of the door is left. */
    fun life(hold: Int): Int = shut(hold) + fold + scar

    /** What swings open: the wall's own surface, a pale pane of the pathway's light, or nothing at all; iron falls. */
    enum class Leaves { NONE, WALL, PLAIN, IRON }
}
