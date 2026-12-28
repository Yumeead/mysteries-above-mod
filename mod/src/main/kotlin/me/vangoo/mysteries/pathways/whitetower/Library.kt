package me.vangoo.mysteries.pathways.whitetower

import com.mojang.serialization.Codec
import com.mojang.serialization.codecs.RecordCodecBuilder
import me.vangoo.domain.abilities.AbilitySpec
import me.vangoo.domain.abilities.AbilityType
import me.vangoo.domain.services.MasteryProgressionCalculator
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.item.TreatiseData
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.TowerPayload
import me.vangoo.mysteries.pathways.common.Notebook
import me.vangoo.mysteries.pathways.whitetower.abilities.Imitation
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.item.component.ResolvableProfile
import java.util.Optional

/**
 * The White Tower's Library (plan, §4): which powers of the world its owner knows, and how well. The later Sequences fight
 * with what stands here; the book shows it as a bookcase.
 *
 * Kept on the player (an attachment), so it outlives leaving the game and death. What was **read** once, of any sort, is
 * kept beside it: the first reading of a new thing feeds the thirst for knowledge ([quench]).
 */
object Library {

    /** How well a power is known; each next one holds the ones before it. */
    enum class Degree { SEEN, UNDERSTOOD, MASTERED }

    /** Whom a power was taken from: they stand in the eyes of whoever imitates it. */
    data class Source(val type: EntityType<*>, val face: Optional<ResolvableProfile>)

    /**
     * [pieces]: which pieces of a power's sign Analysis has set so far, as bits. [practice]: how much its imitations have
     * taught, to [MASTERY]. [ready]: the powers held ready for imitation. [sources]: whom each was taken from. [worn]: the
     * passive powers put into one's own body: any number of mastered ones, and one that is not.
     */
    private data class Shelf(
        val powers: Map<String, Degree> = emptyMap(), val read: Set<String> = emptySet(), val pieces: Map<String, Int> = emptyMap(),
        val practice: Map<String, Int> = emptyMap(), val ready: List<String> = emptyList(), val sources: Map<String, Source> = emptyMap(),
        val worn: List<String> = emptyList(),
    )

    private val DEGREE: Codec<Degree> = Codec.STRING.xmap({ name -> Degree.entries.firstOrNull { it.name.equals(name, true) } ?: Degree.SEEN }, { it.name.lowercase() })

    private val SOURCE: Codec<Source> = RecordCodecBuilder.create { row ->
        row.group(
            BuiltInRegistries.ENTITY_TYPE.byNameCodec().fieldOf("type").forGetter(Source::type),
            ResolvableProfile.CODEC.optionalFieldOf("face").forGetter(Source::face),
        ).apply(row, ::Source)
    }

    private val CODEC: Codec<Shelf> = RecordCodecBuilder.create { row ->
        fun <T> named(of: Codec<T>) = Codec.unboundedMap(Codec.STRING, of)
        row.group(
            named(DEGREE).fieldOf("powers").forGetter(Shelf::powers),
            Codec.STRING.listOf().fieldOf("read").forGetter { it.read.toList() },
            named(Codec.INT).optionalFieldOf("pieces", emptyMap()).forGetter(Shelf::pieces),
            named(Codec.INT).optionalFieldOf("practice", emptyMap()).forGetter(Shelf::practice),
            Codec.STRING.listOf().optionalFieldOf("ready", emptyList()).forGetter(Shelf::ready),
            named(SOURCE).optionalFieldOf("sources", emptyMap()).forGetter(Shelf::sources),
            Codec.STRING.listOf().optionalFieldOf("worn", emptyList()).forGetter(Shelf::worn),
        ).apply(row) { powers, read, pieces, practice, ready, sources, worn -> Shelf(powers, read.toSet(), pieces, practice, ready, sources, worn) }
    }

    /** Lazy, and touched in [install]: Fabric registers attachments through a mixin, unit tests have none. */
    private val SHELF: AttachmentType<Shelf> by lazy {
        AttachmentRegistry.create(modId("library")) { it.persistent(CODEC).copyOnDeath() }
    }

    fun install() {
        SHELF
        ModChannels.TOWER_READY.receiveOnServer { payload, context -> hold(context.player(), payload.power) }
        ServerPlayConnectionEvents.JOIN.register { handler, _, _ -> if (belongsTo(handler.player)) sync(handler.player) }
    }

    /** What is worth a place on the shelf: a power that is used, not a strength of the body that merely is. */
    fun shelved(power: AbilitySpec): Boolean = power.type != AbilityType.PERMANENT_PASSIVE && !Notebook.isArt(power.identity.id)

    fun belongsTo(player: ServerPlayer): Boolean = AbilityServices.beyonders.of(player.uuid)?.pathway?.name == WhiteTower.NAME

    /** Everything on the shelf, one's own powers among it: those are mastered. */
    fun of(player: ServerPlayer): Map<String, Degree> {
        val own = AbilityServices.beyonders.of(player.uuid)?.takeIf { it.pathway.name == WhiteTower.NAME }?.abilities.orEmpty()
        // What one only imitates is off the pathway, and is known no better for being held ready.
        return shelf(player).powers +
            own.filter { shelved(it) && !Notebook.isImitation(it.identity.id) }.associate { Notebook.source(it.identity.id) to Degree.MASTERED }
    }

    fun holds(player: ServerPlayer, book: TreatiseData): Boolean {
        val shelf = of(player)
        return book.degrees.all { (power, degree) -> (shelf[power] ?: return false) >= degree }
    }

    /** Puts [powers] on [player]'s shelf, never lower than they stand. Gives those that are new or better known now. */
    fun learn(player: ServerPlayer, powers: Map<String, Degree>): List<String> {
        if (!belongsTo(player)) return emptyList()
        val shelf = of(player)
        val better = powers.filter { (power, degree) -> shelf[power]?.let { it < degree } ?: true }
        if (better.isEmpty()) return emptyList()
        val understood = better.filterValues { it >= Degree.UNDERSTOOD }.keys
        change(player) { old ->
            // The first ones understood are held ready by themselves: an empty ring would teach nobody what it is for.
            val ready = old.ready + understood.filter { it !in old.ready && Imitation.copyable(it) }
            old.copy(powers = old.powers + better, ready = ready.take(READY), pieces = old.pieces - understood)
        }
        // So is a passive one, while there is none to learn yet; which is worn after that, is the owner's to say.
        if (worn(player).all { of(player)[it] == Degree.MASTERED }) better.keys.firstOrNull { it in understood && it !in worn(player) && Imitation.wearable(it) }?.let { wear(player, it) }
        quench(player, better.keys.map { "power/$it" })
        sync(player)
        if (understood.isNotEmpty()) Imitation.refresh(player)
        return better.keys.toList()
    }

    /**
     * The thirst for knowledge: every one of [things] read for the first time gives back a little spirituality and digests
     * the potion as a power of that price would. A reward and nothing else: nobody is punished for not reading.
     */
    fun quench(player: ServerPlayer, things: Collection<String>): Boolean {
        val fresh = things.toSet() - shelf(player).read
        if (fresh.isEmpty()) return false
        val beyonder = AbilityServices.beyonders.of(player.uuid)?.takeIf { it.pathway.name == WhiteTower.NAME } ?: return false
        change(player) { it.copy(read = it.read + fresh) }
        beyonder.setSpirituality(beyonder.spirituality.increment(SIP * fresh.size))
        beyonder.setMastery(beyonder.mastery.add(MasteryProgressionCalculator.calculateMasteryGain(SIP * fresh.size, beyonder.sequence)))
        AbilityServices.statePump.markDirty(player.uuid)
        privateSound(player, player.eyePosition, ModSounds.PAGE_RUSTLE, 0.5f, 1.15f)
        return true
    }

    /** Whether [player] has ever read a creature such as [body]. */
    fun hasRead(player: ServerPlayer, body: Entity): Boolean = nameOf(body) in shelf(player).read

    /** What a kind of creature is called among the things read. */
    fun nameOf(body: Entity): String = "entity/" + BuiltInRegistries.ENTITY_TYPE.getKey(body.type)

    // ── What Analysis and Imitation keep here ───────────────────────────────

    private fun shelf(player: ServerPlayer): Shelf = player.getAttached(SHELF) ?: Shelf()
    private fun change(player: ServerPlayer, how: (Shelf) -> Shelf) { player.setAttached(SHELF, how(shelf(player))) }

    /** The pieces of [power]'s sign already in their places. */
    fun pieces(player: ServerPlayer, power: String): Int = shelf(player).pieces[power] ?: 0
    fun keep(player: ServerPlayer, power: String, pieces: Int) = change(player) { it.copy(pieces = if (pieces == 0) it.pieces - power else it.pieces + (power to pieces)) }

    fun sourceOf(player: ServerPlayer, power: String): Source? = shelf(player).sources[power]
    fun takenFrom(player: ServerPlayer, power: String, source: Source) = change(player) { it.copy(sources = it.sources + (power to source)) }

    /** Whom [body] was, for the eyes of whoever imitates what was taken from it. */
    fun sourceFrom(body: LivingEntity) = Source(body.type, Optional.ofNullable((body as? ServerPlayer)?.let { ResolvableProfile.createResolved(it.gameProfile) }))

    fun ready(player: ServerPlayer): List<String> = shelf(player).ready

    /** The passive powers put into one's own body. */
    fun worn(player: ServerPlayer): List<String> = shelf(player).worn

    /** Puts [power] into the body. The mastered ones there make room; one that is still being learnt gives up its place. */
    private fun wear(player: ServerPlayer, power: String) {
        val known = of(player)
        change(player) { it.copy(worn = (it.worn - power).filter { other -> known[power] == Degree.MASTERED || known[other] == Degree.MASTERED } + power) }
        Imitation.putIn(player)
    }

    /** Puts [power] among those held ready, or away from them. Of a full row nothing is pushed out: which to give up is the owner's to say. */
    fun hold(player: ServerPlayer, power: String) {
        if (!belongsTo(player)) return
        val ready = ready(player)
        if (Imitation.wearable(power)) {
            if ((of(player)[power] ?: return) < Degree.UNDERSTOOD) return
            if (power in worn(player)) change(player) { it.copy(worn = it.worn - power) } else wear(player, power)
        } else if (power in ready) change(player) { it.copy(ready = ready - power) }
        else if (ready.size < READY && (of(player)[power] ?: return) >= Degree.UNDERSTOOD && Imitation.copyable(power)) change(player) { it.copy(ready = ready + power) }
        else return
        sync(player)
        Imitation.refresh(player)
    }

    /** How far the imitations of [power] have come towards mastering it, 0 to 1. */
    fun practice(player: ServerPlayer, power: String): Double =
        if (of(player)[power] == Degree.MASTERED) 1.0 else ((shelf(player).practice[power] ?: 0) / tries(power).toDouble()).coerceAtMost(1.0)

    /**
     * [power] has been used once more, and that has taught [much]. Alone with oneself ([lesson] is `false`) one learns no more
     * than the first quarter; nobody gets past the third without having seen the real thing again ([behold]). `true`: it is
     * mastered by it.
     */
    fun practise(player: ServerPlayer, power: String, much: Int, lesson: Boolean = true): Boolean {
        if (of(player)[power] != Degree.UNDERSTOOD) return false
        val (was, all, gate) = Triple(shelf(player).practice[power] ?: 0, tries(power), gate(power))
        val now = (was + much).coerceAtMost(if (!lesson) all / 4 else if (was <= gate) gate else all)
        if (now <= was) return false
        change(player) { it.copy(practice = it.practice + (power to now)) }
        if (now >= all) return learn(player, mapOf(power to Degree.MASTERED)).isNotEmpty()
        sync(player)
        return false
    }

    private fun gate(power: String) = tries(power) * 3 / 4

    /** Whether practice alone teaches [player] no more of [power]: it is to be taken apart once again. */
    private fun awaits(player: ServerPlayer, power: String): Boolean = of(player)[power] == Degree.UNDERSTOOD && shelf(player).practice[power] == gate(power)

    /** Whether there is anything in [power] for [player] to find by taking it apart. */
    fun seeks(player: ServerPlayer, power: String): Boolean = (of(player)[power] ?: Degree.SEEN) < Degree.UNDERSTOOD || awaits(player, power)

    /** [player] has taken [power] apart where it is at home: if that was what they lacked, the way on is open. */
    fun behold(player: ServerPlayer, power: String) {
        if (!awaits(player, power)) return
        change(player) { it.copy(practice = it.practice + (power to gate(power) + LESSON)) }
        sync(player)
    }

    /** For the operator's command: [power] is mastered by so many [percent], whatever it was before. One's own is left alone. */
    fun set(player: ServerPlayer, power: String, percent: Int) {
        change(player) {
            it.copy(
                powers = it.powers + (power to if (percent >= 100) Degree.MASTERED else Degree.UNDERSTOOD), pieces = it.pieces - power,
                practice = it.practice + (power to tries(power) * percent / 100), ready = if (Imitation.wearable(power)) it.ready else (it.ready + power).distinct().take(READY),
            )
        }
        if (Imitation.wearable(power)) wear(player, power)
        sync(player)
        Imitation.refresh(player)
    }

    /** How much is to be learnt to make a master of [power], a [LESSON] at a time; those of the middle Sequences take twice as much. */
    fun tries(power: String): Int = if (Notebook.isHigh(Notebook.levelOf(AbilityIdentity.of(power)))) MASTERY * 2 else MASTERY

    fun sync(player: ServerPlayer) = ModChannels.TOWER.sendTo(
        listOf(player), TowerPayload.Shelf(of(player), ready(player), shelf(player).practice.mapValues { (power, _) -> (practice(player, power) * 100).toInt() }, worn(player)),
    )

    /** How many powers are held ready at once. */
    const val READY = 8
    /** What real work with a power teaches; an exercise is worth 1. */
    const val LESSON = 4
    private const val MASTERY = 30 * LESSON

    /** What one new thing is worth, in spirituality; a little over the price of reading it. */
    private const val SIP = 12
}
