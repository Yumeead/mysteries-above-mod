package me.vangoo.mysteries.net.payload

import net.minecraft.world.entity.EntityType
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.pathways.common.Notebook
import me.vangoo.mysteries.pathways.whitetower.Library
import me.vangoo.mysteries.pathways.whitetower.Library.Degree
import me.vangoo.mysteries.pathways.whitetower.Weakness
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.Registries
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.ComponentSerialization
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.component.ResolvableProfile
import net.minecraft.world.phys.Vec3
import java.util.Optional

/** Server → client: what a mind of the White Tower sees and nobody beside it does (plan, §4 and §7). */
sealed interface TowerPayload : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<TowerPayload> = TYPE

    /** The whole Library: which powers are known and how well, which are held [ready], how far [practice] has come, in hundredths, and which are [worn]. */
    data class Shelf(val powers: Map<String, Degree>, val ready: List<String> = emptyList(), val practice: Map<String, Int> = emptyMap(), val worn: List<String> = emptyList()) : TowerPayload

    /**
     * A thing comes apart at [at] and says its nature in [facts]. [stack] or [block] (a state's id, 0 for none) is the thing
     * itself; with neither it is a body, [entity]. The facts always hang before the reader's own eyes. [danger]: what is in it looks back.
     */
    data class Reading(val entity: Int, val at: Vec3, val stack: ItemStack, val block: Int, val facts: List<Fact>, val danger: Boolean) : TowerPayload {
        /** When all of it begins to go home: where there is something to choose there is time to choose. */
        val hang: Int get() = if (facts.any { it.grip != Fact.Grip.NONE }) CHOICE else HANG

        companion object {
            /** The whitening and the parting; before this the gaze may still leave, and nothing was read. */
            const val OPEN = 20
            /** What is too high for the reader has been looked at long enough to be known. */
            const val HANG = 100
            const val CHOICE = 180
            /** From the last look till the pieces are home. */
            const val HOME = 24
        }
    }

    /** The gaze has left, or the thing is gone: the pieces go home at once. */
    data object Shut : TowerPayload

    /**
     * One thing read off another. [id] is a power's or an entity type's, by the kind; [text] is what it is called, when
     * the client cannot name it from the rest.
     */
    data class Fact(val kind: Kind, val stack: ItemStack = ItemStack.EMPTY, val id: String = "", val text: Component = Component.empty(), val bad: Boolean = false, val grip: Grip = Grip.NONE) {

        /**
         * What it takes to make use of the fact: [ticks] of a steady gaze and a [share] of all one's spirituality. No number is
         * ever shown; what is dear is slow to give in.
         */
        enum class Grip(val ticks: Int, val share: Double) {
            /** There is nothing to do with it but know it. */
            NONE(0, 0.0),
            LIGHT(30, 0.1),
            /** Cheap, but a thing is destroyed by it: a passing glance must not. */
            SLOW(50, 0.1),
            FIRM(45, 0.3),
            HEAVY(60, 0.8),
        }

        enum class Kind {
            /** What it is made of. */
            MATTER,
            /** An enchantment or an effect; a curse is [bad]. */
            RUNE,
            FEAR,
            DROP,
            POWER,
            /** What takes a block. */
            TOOL,
            /** What an altar still lacks. */
            LACK,
        }
    }

    /** The answer to a [TowerChoicePayload]: the fact is used, or ([done] is false) would not give in. */
    data class Chosen(val index: Int, val done: Boolean) : TowerPayload

    /**
     * A power seen for the first time: its sign leaves [from] and comes to the reader. [spent]: the reader was ready for it, and
     * the sign loses its colour on the way.
     */
    data class Learned(val power: String, val from: Vec3, val spent: Boolean = false) : TowerPayload

    /** Every chest the reader remembers [thing] in, and how many lay there. */
    data class Found(val thing: ItemStack, val chests: List<Pair<BlockPos, Int>>) : TowerPayload {
        companion object {
            const val TICKS = 200
        }
    }

    /** Everything each of the enchanting table's three offers would give. */
    data class Runes(val offers: List<List<Component>>) : TowerPayload

    /** Deduction: what a body has given away, [part] by part. [CRACKED][Stage.CRACKED] alone is told to everybody. */
    data class Clue(val body: Int, val part: Weakness, val stage: Stage, val count: Int) : TowerPayload {
        enum class Stage {
            /** The study begins; [count] clues are known already. */
            STUDIED,
            SHOWN,
            /** Looked at in time: the clue takes place [count] over the head. */
            CAUGHT,
            /** Gone unseen, or the weak place has closed. */
            FADED,
            WEAK,
            /** Struck: the part does not obey for [count] ticks. */
            CRACKED,
            OVER,
        }
    }

    /** Places that are not what they seem: they pale for a moment. */
    data class Noticed(val places: List<BlockPos>) : TowerPayload

    /** What somebody took out of the menu [menu], by its slots. */
    data class Missing(val menu: Int, val things: List<Pair<Int, ItemStack>>) : TowerPayload

    // ── Analysis ────────────────────────────────────────────────────────────

    /**
     * [power] has just been used, and its current is seen running through [body]. [foreign]: nothing of its pathway is
     * understood yet. [known]: the power itself is, and to follow it once more is to strike at whoever used it.
     */
    data class Used(val body: Int, val power: String, val foreign: Boolean, val known: Boolean) : TowerPayload {
        companion object {
            const val TICKS = 100
        }
    }

    /**
     * The current of [power] in [body], or in the shade of one that rises from [from], is to be followed with the eyes from the
     * heart to where it leaves, and there are [ticks] for it; the knots in [set] are passed already. [danger]: it looks back.
     * [known]: followed to the end, it is torn.
     */
    data class Trace(val body: Int, val power: String, val from: Vec3, val set: Int, val ticks: Int, val danger: Boolean, val foreign: Boolean, val known: Boolean) : TowerPayload {
        companion object {
            /** It is seen whole first, so that one knows what it is, and only then goes pale. */
            const val OPEN = 20
            /** How long the gaze is on its way from one knot to the next. */
            const val HOLD = 8

            /** How many knots there are on the way: the harder a power is learnt, the more. */
            fun knots(power: String): Int = when (Notebook.levelOf(AbilityIdentity.of(power))) { in 8..9 -> 4; 7 -> 5; else -> 6 }
        }
    }

    /** The following is over. */
    data class Traced(val end: End) : TowerPayload {
        enum class End {
            SOLVED,
            /** Not all of it; what is passed waits for the next time. */
            KEPT,
            /** The eyes were averted in time. */
            SHUT,
        }
    }

    /**
     * To everybody else: [reader] draws the current of [power] out of [body] as a thread, and has [share] of it by now, in [ticks]
     * at the most. With [end] it is over.
     */
    data class Pulled(val reader: Int, val body: Int, val power: String, val share: Float, val ticks: Int, val danger: Boolean, val end: Traced.End?) : TowerPayload

    /** To everybody: the current of [power] is torn in [body], which is the weaker for it for [ticks]. */
    data class Undone(val body: Int, val power: String, val ticks: Int) : TowerPayload

    // ── Imitation ───────────────────────────────────────────────────────────

    /**
     * To everybody: [caster] winds the current of [power] between their palms in [ticks]. [rough], 0 to 1, is how unsteadily
     * it runs in unpractised arms, and nought is a master's; [crooked]: at the last it tangles.
     */
    data class Making(val caster: Int, val power: String, val ticks: Int, val rough: Float, val crooked: Boolean) : TowerPayload {
        companion object {
            /** What share of the time it is all wound at: what is left there is to see whether it tangles, and to let go. */
            const val WHOLE = 0.72f
        }
    }

    /** What came of it, [at] the place it left from and along [yaw] and [pitch]; [other] is the power that came out instead. */
    data class Made(val caster: Int, val end: End, val at: Vec3, val yaw: Float, val pitch: Float, val other: String = "") : TowerPayload {
        enum class End {
            /** It goes out as it should. */
            OUT,
            INWARD,
            ASKEW,
            /** It stays hanging where it was made, and goes off later. */
            LATE,
            OTHER,
            CRUMBLED,
            /** A blow knocked it out of the hands. */
            STRUCK,
            /** Nothing for it to work on: it folds up again. */
            BACK,
            /** It went into the book in the hand. */
            WRITTEN,
        }

        companion object {
            /** How long after it was made a late one goes off. */
            const val LATE = 40
        }
    }

    /** To everybody: with this cast [caster] has mastered [power], and its course sets into brass on their arms. */
    data class Mastered(val caster: Int, val power: String) : TowerPayload

    /** To everybody: the passive [power] in an organ of [wearer]'s own body, and what has become of it. */
    data class Worn(val wearer: Int, val power: String, val state: State) : TowerPayload {
        enum class State { SETS, SLIPS, WAKES, LEAVES }
    }

    /** The dead Beyonders round a Polymath with something in them to be cut out, told anew every second. */
    data class Remains(val bodies: List<Lying>) : TowerPayload {
        companion object { const val MOST = 16 }
    }

    /** One of them, by the number it had alive: it lies [at] and faced along [yaw]. */
    data class Lying(val id: Int, val type: EntityType<*>, val at: Vec3, val yaw: Float, val face: Optional<ResolvableProfile>)

    /** The spells a Magister has in mind, all of them. */
    data class Arts(val arts: List<Known>) : TowerPayload {
        /** [facets]: what honing has given it so far. [tint] is `ArtPayload.NO_TINT` for the colour it was born with. */
        data class Known(val spell: String, val name: String, val tint: Int, val hits: Int, val facets: List<String>)
    }

    /**
     * Analysis draws [detail] out of [body] or of what is [at] for [ticks]; [reader] stands and looks. [end]: 0 it begins, 1 it has come
     * out, 2 the thread is broken.
     */
    data class Drawn(val reader: Int, val body: Int, val at: Vec3, val detail: String, val ticks: Int, val end: Int) : TowerPayload

    /** To everybody: the mirror in the hand of [caster] with [body] in it, and the [wounds] it can be torn by; the glass has so many [cracks]. */
    data class Mirror(val caster: Int, val body: Int, val stage: Stage, val wounds: List<Wound>, val cracks: Int) : TowerPayload {
        enum class Stage {
            SHOWN,
            PINCHED,
            PULLED,
            /** Folded up again: nothing came of it. */
            AWAY,
            /** Cracked in two. */
            BROKEN,
        }

        /** [much] of it, from [side] (degrees off where the body faces) and so [high] on it, 0 to 1. */
        data class Wound(val much: Float, val side: Float, val high: Float)
    }

    /**
     * To everybody: [reader] reads the weapon [item] in the hand of [holder], where it comes apart for [READ] ticks; or, with [TURNED] for
     * a holder, a blow with it has done little to the reader, [at] that place on their body.
     */
    data class Weapon(val reader: Int, val holder: Int, val item: ItemStack, val at: Vec3) : TowerPayload {
        companion object {
            const val READ = 30
            const val TURNED = -1

            /** [reader] raises [item] to strike with it, and for so many ticks holds it up. */
            const val RAISED = -2
            const val UP = 14
        }
    }

    companion object {
        val TYPE: CustomPacketPayload.Type<TowerPayload> = CustomPacketPayload.Type(modId("tower"))

        private const val MAX_FACTS = 16
        const val MAX_FOUND = 64

        private fun <E : Enum<E>> of(entries: List<E>): StreamCodec<io.netty.buffer.ByteBuf, E> =
            ByteBufCodecs.VAR_INT.map({ entries[it.coerceIn(0, entries.size - 1)] }, { it.ordinal })

        private val SHELF: StreamCodec<RegistryFriendlyByteBuf, Shelf> = ByteBufCodecs.map(::HashMap, ByteBufCodecs.STRING_UTF8, of(Degree.entries), 1024)
            
            .let { powers ->
                StreamCodec.composite(
                    powers, { HashMap(it.powers) },
                    ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list(16)), Shelf::ready,
                    ByteBufCodecs.map(::HashMap, ByteBufCodecs.STRING_UTF8, ByteBufCodecs.VAR_INT, 1024), { HashMap(it.practice) },
                    ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list(256)), Shelf::worn,
                    ::Shelf,
                )
            }.cast()

        private val FACT: StreamCodec<RegistryFriendlyByteBuf, Fact> = StreamCodec.composite(
            of(Fact.Kind.entries), Fact::kind,
            ItemStack.OPTIONAL_STREAM_CODEC, Fact::stack,
            ByteBufCodecs.STRING_UTF8, Fact::id,
            ComponentSerialization.STREAM_CODEC, Fact::text,
            ByteBufCodecs.BOOL, Fact::bad,
            of(Fact.Grip.entries), Fact::grip,
            ::Fact,
        )

        private val READING: StreamCodec<RegistryFriendlyByteBuf, Reading> = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, Reading::entity,
            Vec3.STREAM_CODEC, Reading::at,
            ItemStack.OPTIONAL_STREAM_CODEC, Reading::stack,
            ByteBufCodecs.VAR_INT, Reading::block,
            FACT.apply(ByteBufCodecs.list(MAX_FACTS)), Reading::facts,
            ByteBufCodecs.BOOL, Reading::danger,
            ::Reading,
        )

        private val LEARNED: StreamCodec<RegistryFriendlyByteBuf, Learned> =
            StreamCodec.composite(ByteBufCodecs.STRING_UTF8, Learned::power, Vec3.STREAM_CODEC, Learned::from, ByteBufCodecs.BOOL, Learned::spent, ::Learned)

        private val SPOT: StreamCodec<RegistryFriendlyByteBuf, Pair<BlockPos, Int>> =
            StreamCodec.composite(BlockPos.STREAM_CODEC, { it.first }, ByteBufCodecs.VAR_INT, { it.second }, ::Pair)

        private val FOUND: StreamCodec<RegistryFriendlyByteBuf, Found> =
            StreamCodec.composite(ItemStack.OPTIONAL_STREAM_CODEC, Found::thing, SPOT.apply(ByteBufCodecs.list(MAX_FOUND)), Found::chests, ::Found)

        private val CHOSEN: StreamCodec<RegistryFriendlyByteBuf, Chosen> =
            StreamCodec.composite(ByteBufCodecs.VAR_INT, Chosen::index, ByteBufCodecs.BOOL, Chosen::done, ::Chosen)

        private val RUNES: StreamCodec<RegistryFriendlyByteBuf, Runes> =
            ComponentSerialization.STREAM_CODEC.apply(ByteBufCodecs.list(16)).apply(ByteBufCodecs.list(3)).map(::Runes, Runes::offers)

        private val CLUE: StreamCodec<RegistryFriendlyByteBuf, Clue> =
            StreamCodec.composite(ByteBufCodecs.VAR_INT, Clue::body, of(Weakness.entries), Clue::part, of(Clue.Stage.entries), Clue::stage, ByteBufCodecs.VAR_INT, Clue::count, ::Clue)

        private val NOTICED: StreamCodec<RegistryFriendlyByteBuf, Noticed> =
            BlockPos.STREAM_CODEC.apply(ByteBufCodecs.list(MAX_FOUND)).map(::Noticed, Noticed::places).cast()

        private val TAKEN: StreamCodec<RegistryFriendlyByteBuf, Pair<Int, ItemStack>> =
            StreamCodec.composite(ByteBufCodecs.VAR_INT, { it.first }, ItemStack.OPTIONAL_STREAM_CODEC, { it.second }, ::Pair)

        private val MISSING: StreamCodec<RegistryFriendlyByteBuf, Missing> =
            StreamCodec.composite(ByteBufCodecs.VAR_INT, Missing::menu, TAKEN.apply(ByteBufCodecs.list(MAX_FOUND)), Missing::things, ::Missing)

        private val USED: StreamCodec<RegistryFriendlyByteBuf, Used> =
            StreamCodec.composite(ByteBufCodecs.VAR_INT, Used::body, ByteBufCodecs.STRING_UTF8, Used::power, ByteBufCodecs.BOOL, Used::foreign, ByteBufCodecs.BOOL, Used::known, ::Used)

        private val TRACE: StreamCodec<RegistryFriendlyByteBuf, Trace> = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, Trace::body, ByteBufCodecs.STRING_UTF8, Trace::power, Vec3.STREAM_CODEC, Trace::from, ByteBufCodecs.VAR_INT, Trace::set,
            ByteBufCodecs.VAR_INT, Trace::ticks, ByteBufCodecs.BOOL, Trace::danger, ByteBufCodecs.BOOL, Trace::foreign, ByteBufCodecs.BOOL, Trace::known, ::Trace,
        )

        private val TRACED: StreamCodec<RegistryFriendlyByteBuf, Traced> = of(Traced.End.entries).map(::Traced, Traced::end).cast()

        private val PULLED: StreamCodec<RegistryFriendlyByteBuf, Pulled> = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, Pulled::reader, ByteBufCodecs.VAR_INT, Pulled::body, ByteBufCodecs.STRING_UTF8, Pulled::power, ByteBufCodecs.FLOAT, Pulled::share,
            ByteBufCodecs.VAR_INT, Pulled::ticks, ByteBufCodecs.BOOL, Pulled::danger, ByteBufCodecs.VAR_INT, { it.end?.ordinal ?: -1 },
            { reader, body, power, share, ticks, danger, end -> Pulled(reader, body, power, share, ticks, danger, Traced.End.entries.getOrNull(end)) },
        )

        private val UNDONE: StreamCodec<RegistryFriendlyByteBuf, Undone> =
            StreamCodec.composite(ByteBufCodecs.VAR_INT, Undone::body, ByteBufCodecs.STRING_UTF8, Undone::power, ByteBufCodecs.VAR_INT, Undone::ticks, ::Undone)

        private val MAKING: StreamCodec<RegistryFriendlyByteBuf, Making> = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, Making::caster, ByteBufCodecs.STRING_UTF8, Making::power, ByteBufCodecs.VAR_INT, Making::ticks,
            ByteBufCodecs.FLOAT, Making::rough, ByteBufCodecs.BOOL, Making::crooked, ::Making,
        )

        private val MADE: StreamCodec<RegistryFriendlyByteBuf, Made> = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, Made::caster, of(Made.End.entries), Made::end, Vec3.STREAM_CODEC, Made::at,
            ByteBufCodecs.FLOAT, Made::yaw, ByteBufCodecs.FLOAT, Made::pitch, ByteBufCodecs.STRING_UTF8, Made::other, ::Made,
        )

        private val MASTERED: StreamCodec<RegistryFriendlyByteBuf, Mastered> =
            StreamCodec.composite(ByteBufCodecs.VAR_INT, Mastered::caster, ByteBufCodecs.STRING_UTF8, Mastered::power, ::Mastered)

        private val WORN: StreamCodec<RegistryFriendlyByteBuf, Worn> =
            StreamCodec.composite(ByteBufCodecs.VAR_INT, Worn::wearer, ByteBufCodecs.STRING_UTF8, Worn::power, of(Worn.State.entries), Worn::state, ::Worn)

        private val REMAINS: StreamCodec<RegistryFriendlyByteBuf, Remains> = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, Lying::id, ByteBufCodecs.registry(Registries.ENTITY_TYPE), Lying::type, Vec3.STREAM_CODEC, Lying::at, ByteBufCodecs.FLOAT, Lying::yaw,
            ByteBufCodecs.optional(ResolvableProfile.STREAM_CODEC), Lying::face, ::Lying,
        ).apply(ByteBufCodecs.list(Remains.MOST)).map(::Remains, Remains::bodies)

        private val ARTS: StreamCodec<RegistryFriendlyByteBuf, Arts> = StreamCodec.composite(
            ByteBufCodecs.STRING_UTF8, Arts.Known::spell, ByteBufCodecs.STRING_UTF8, Arts.Known::name, ByteBufCodecs.INT, Arts.Known::tint, ByteBufCodecs.VAR_INT, Arts.Known::hits,
            ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list(8)), Arts.Known::facets, Arts::Known,
        ).apply(ByteBufCodecs.list(64)).map(::Arts, Arts::arts).cast()

        private val DRAWN: StreamCodec<RegistryFriendlyByteBuf, Drawn> = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, Drawn::reader, ByteBufCodecs.VAR_INT, { it.body + 1 }, Vec3.STREAM_CODEC, Drawn::at, ByteBufCodecs.STRING_UTF8, Drawn::detail,
            ByteBufCodecs.VAR_INT, Drawn::ticks, ByteBufCodecs.VAR_INT, Drawn::end, { reader, body, at, detail, ticks, end -> Drawn(reader, body - 1, at, detail, ticks, end) },
        )

        private val MIRROR: StreamCodec<RegistryFriendlyByteBuf, Mirror> = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, Mirror::caster, ByteBufCodecs.VAR_INT, Mirror::body, of(Mirror.Stage.entries), Mirror::stage,
            StreamCodec.composite(ByteBufCodecs.FLOAT, Mirror.Wound::much, ByteBufCodecs.FLOAT, Mirror.Wound::side, ByteBufCodecs.FLOAT, Mirror.Wound::high, Mirror::Wound).apply(ByteBufCodecs.list(16)), Mirror::wounds, ByteBufCodecs.VAR_INT, Mirror::cracks,
            ::Mirror,
        )

        private val WEAPON: StreamCodec<RegistryFriendlyByteBuf, Weapon> = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, Weapon::reader, ByteBufCodecs.INT, Weapon::holder, ItemStack.OPTIONAL_STREAM_CODEC, Weapon::item, Vec3.STREAM_CODEC, Weapon::at, ::Weapon,
        )

        val CODEC: StreamCodec<RegistryFriendlyByteBuf, TowerPayload> = StreamCodec.of(
            { buffer, payload ->
                when (payload) {
                    is Shelf -> { buffer.writeByte(0); SHELF.encode(buffer, payload) }
                    is Reading -> { buffer.writeByte(1); READING.encode(buffer, payload) }
                    Shut -> buffer.writeByte(2)
                    is Learned -> { buffer.writeByte(3); LEARNED.encode(buffer, payload) }
                    is Found -> { buffer.writeByte(4); FOUND.encode(buffer, payload) }
                    is Runes -> { buffer.writeByte(5); RUNES.encode(buffer, payload) }
                    is Chosen -> { buffer.writeByte(6); CHOSEN.encode(buffer, payload) }
                    is Clue -> { buffer.writeByte(7); CLUE.encode(buffer, payload) }
                    is Noticed -> { buffer.writeByte(8); NOTICED.encode(buffer, payload) }
                    is Missing -> { buffer.writeByte(9); MISSING.encode(buffer, payload) }
                    is Used -> { buffer.writeByte(10); USED.encode(buffer, payload) }
                    is Trace -> { buffer.writeByte(11); TRACE.encode(buffer, payload) }
                    is Traced -> { buffer.writeByte(12); TRACED.encode(buffer, payload) }
                    is Undone -> { buffer.writeByte(13); UNDONE.encode(buffer, payload) }
                    is Making -> { buffer.writeByte(14); MAKING.encode(buffer, payload) }
                    is Made -> { buffer.writeByte(15); MADE.encode(buffer, payload) }
                    is Arts -> { buffer.writeByte(16); ARTS.encode(buffer, payload) }
                    is Drawn -> { buffer.writeByte(17); DRAWN.encode(buffer, payload) }
                    is Mirror -> { buffer.writeByte(18); MIRROR.encode(buffer, payload) }
                    is Weapon -> { buffer.writeByte(19); WEAPON.encode(buffer, payload) }
                    is Mastered -> { buffer.writeByte(20); MASTERED.encode(buffer, payload) }
                    is Pulled -> { buffer.writeByte(21); PULLED.encode(buffer, payload) }
                    is Worn -> { buffer.writeByte(22); WORN.encode(buffer, payload) }
                    is Remains -> { buffer.writeByte(23); REMAINS.encode(buffer, payload) }
                }
            },
            { buffer ->
                when (val kind = buffer.readByte().toInt()) {
                    0 -> SHELF.decode(buffer)
                    1 -> READING.decode(buffer)
                    2 -> Shut
                    3 -> LEARNED.decode(buffer)
                    4 -> FOUND.decode(buffer)
                    5 -> RUNES.decode(buffer)
                    6 -> CHOSEN.decode(buffer)
                    7 -> CLUE.decode(buffer)
                    8 -> NOTICED.decode(buffer)
                    9 -> MISSING.decode(buffer)
                    10 -> USED.decode(buffer)
                    11 -> TRACE.decode(buffer)
                    12 -> TRACED.decode(buffer)
                    13 -> UNDONE.decode(buffer)
                    14 -> MAKING.decode(buffer)
                    15 -> MADE.decode(buffer)
                    16 -> ARTS.decode(buffer)
                    17 -> DRAWN.decode(buffer)
                    18 -> MIRROR.decode(buffer)
                    19 -> WEAPON.decode(buffer)
                    20 -> MASTERED.decode(buffer)
                    21 -> PULLED.decode(buffer)
                    22 -> WORN.decode(buffer)
                    23 -> REMAINS.decode(buffer)
                    else -> throw IllegalArgumentException("Unknown tower payload $kind")
                }
            },
        )
    }
}

/**
 * The gaze has held one fact of the open reading long enough: the reader wants to make use of it. With [piece] it is a piece of
 * the current being followed ([TowerPayload.Trace]) that the gaze has passed, or, [AVERTED], the eyes that have left it.
 */
data class TowerChoicePayload(val index: Int, val piece: Boolean = false) : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<TowerChoicePayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<TowerChoicePayload> = CustomPacketPayload.Type(modId("tower_choice"))
        val CODEC: StreamCodec<RegistryFriendlyByteBuf, TowerChoicePayload> = 
            StreamCodec.composite(ByteBufCodecs.VAR_INT, TowerChoicePayload::index, ByteBufCodecs.BOOL, TowerChoicePayload::piece, ::TowerChoicePayload).cast()
        const val AVERTED = -1
    }
}

/** From the book: hold [power] ready for imitation, or, if it is, no longer. */
data class TowerReadyPayload(val power: String) : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<TowerReadyPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<TowerReadyPayload> = CustomPacketPayload.Type(modId("tower_ready"))
        val CODEC: StreamCodec<RegistryFriendlyByteBuf, TowerReadyPayload> = ByteBufCodecs.stringUtf8(128).map(::TowerReadyPayload, TowerReadyPayload::power).cast()
    }
}
