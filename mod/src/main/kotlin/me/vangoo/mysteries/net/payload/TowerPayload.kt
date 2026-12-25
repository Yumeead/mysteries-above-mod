package me.vangoo.mysteries.net.payload

import me.vangoo.mysteries.modId
import me.vangoo.mysteries.pathways.whitetower.Library.Degree
import me.vangoo.mysteries.pathways.whitetower.Weakness
import net.minecraft.core.BlockPos
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.ComponentSerialization
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.world.item.ItemStack
import net.minecraft.world.phys.Vec3

/** Server → client: what a mind of the White Tower sees and nobody beside it does (plan, §4 and §7). */
sealed interface TowerPayload : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<TowerPayload> = TYPE

    /** The whole Library: which powers are known and how well. */
    data class Shelf(val powers: Map<String, Degree>) : TowerPayload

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

    companion object {
        val TYPE: CustomPacketPayload.Type<TowerPayload> = CustomPacketPayload.Type(modId("tower"))

        private const val MAX_FACTS = 16
        const val MAX_FOUND = 64

        private fun <E : Enum<E>> of(entries: List<E>): StreamCodec<io.netty.buffer.ByteBuf, E> =
            ByteBufCodecs.VAR_INT.map({ entries[it.coerceIn(0, entries.size - 1)] }, { it.ordinal })

        private val SHELF: StreamCodec<RegistryFriendlyByteBuf, Shelf> = ByteBufCodecs.map(::HashMap, ByteBufCodecs.STRING_UTF8, of(Degree.entries), 1024)
            .map({ Shelf(it) }, { HashMap(it.powers) }).cast()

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
                    else -> throw IllegalArgumentException("Unknown tower payload $kind")
                }
            },
        )
    }
}

/** The gaze has held one fact of the open reading long enough: the reader wants to make use of it. */
data class TowerChoicePayload(val index: Int) : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<TowerChoicePayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<TowerChoicePayload> = CustomPacketPayload.Type(modId("tower_choice"))
        val CODEC: StreamCodec<RegistryFriendlyByteBuf, TowerChoicePayload> = ByteBufCodecs.VAR_INT.map(::TowerChoicePayload, TowerChoicePayload::index).cast()
    }
}
