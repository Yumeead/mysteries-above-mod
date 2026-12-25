package me.vangoo.mysteries.pathways.whitetower

import com.mojang.serialization.Codec
import com.mojang.serialization.codecs.RecordCodecBuilder
import me.vangoo.domain.abilities.AbilitySpec
import me.vangoo.domain.abilities.AbilityType
import me.vangoo.domain.services.MasteryProgressionCalculator
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.item.TreatiseData
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.TowerPayload
import me.vangoo.mysteries.pathways.common.Notebook
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity

/**
 * The White Tower's Library (plan, §4): which powers of the world its owner knows, and how well. The later Sequences fight
 * with what stands here; the book shows it as a bookcase, without a single number.
 *
 * Kept on the player (an attachment), so it outlives leaving the game and death. What was **read** once, of any sort, is
 * kept beside it: the first reading of a new thing feeds the thirst for knowledge ([quench]).
 */
object Library {

    /** How well a power is known; each next one holds the ones before it. */
    enum class Degree { SEEN, UNDERSTOOD, MASTERED }

    private class Shelf(val powers: Map<String, Degree>, val read: Set<String>)

    private val DEGREE: Codec<Degree> = Codec.STRING.xmap({ name -> Degree.entries.firstOrNull { it.name.equals(name, true) } ?: Degree.SEEN }, { it.name.lowercase() })

    private val CODEC: Codec<Shelf> = RecordCodecBuilder.create { row ->
        row.group(
            Codec.unboundedMap(Codec.STRING, DEGREE).fieldOf("powers").forGetter(Shelf::powers),
            Codec.STRING.listOf().fieldOf("read").forGetter { it.read.toList() },
        ).apply(row) { powers, read -> Shelf(powers, read.toSet()) }
    }

    /** Lazy, and touched in [install]: Fabric registers attachments through a mixin, unit tests have none. */
    private val SHELF: AttachmentType<Shelf> by lazy {
        AttachmentRegistry.create(modId("library")) { it.persistent(CODEC).copyOnDeath() }
    }

    fun install() {
        SHELF
        ServerPlayConnectionEvents.JOIN.register { handler, _, _ -> if (belongsTo(handler.player)) sync(handler.player) }
    }

    /** What is worth a place on the shelf: a power that is used, not a strength of the body that merely is. */
    fun shelved(power: AbilitySpec): Boolean = power.type != AbilityType.PERMANENT_PASSIVE

    fun belongsTo(player: ServerPlayer): Boolean = AbilityServices.beyonders.of(player.uuid)?.pathway?.name == WhiteTower.NAME

    /** Everything on the shelf, one's own powers among it: those are mastered. */
    fun of(player: ServerPlayer): Map<String, Degree> {
        val own = AbilityServices.beyonders.of(player.uuid)?.takeIf { it.pathway.name == WhiteTower.NAME }?.abilities.orEmpty()
        return player.getAttached(SHELF)?.powers.orEmpty() +
            own.filter(::shelved).associate { Notebook.source(it.identity.id) to Degree.MASTERED }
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
        val old = player.getAttached(SHELF)
        player.setAttached(SHELF, Shelf(old?.powers.orEmpty() + better, old?.read.orEmpty()))
        quench(player, better.keys.map { "power/$it" })
        sync(player)
        return better.keys.toList()
    }

    /**
     * The thirst for knowledge: every one of [things] read for the first time gives back a little spirituality and digests
     * the potion as a power of that price would. A reward and nothing else: nobody is punished for not reading.
     */
    fun quench(player: ServerPlayer, things: Collection<String>): Boolean {
        val old = player.getAttached(SHELF)
        val fresh = things.toSet() - old?.read.orEmpty()
        if (fresh.isEmpty()) return false
        val beyonder = AbilityServices.beyonders.of(player.uuid)?.takeIf { it.pathway.name == WhiteTower.NAME } ?: return false
        player.setAttached(SHELF, Shelf(old?.powers.orEmpty(), old?.read.orEmpty() + fresh))
        beyonder.setSpirituality(beyonder.spirituality.increment(SIP * fresh.size))
        beyonder.setMastery(beyonder.mastery.add(MasteryProgressionCalculator.calculateMasteryGain(SIP * fresh.size, beyonder.sequence)))
        AbilityServices.statePump.markDirty(player.uuid)
        privateSound(player, player.eyePosition, ModSounds.PAGE_RUSTLE, 0.5f, 1.15f)
        return true
    }

    /** Whether [player] has ever read a creature such as [body]. */
    fun hasRead(player: ServerPlayer, body: Entity): Boolean = nameOf(body) in player.getAttached(SHELF)?.read.orEmpty()

    /** What a kind of creature is called among the things read. */
    fun nameOf(body: Entity): String = "entity/" + BuiltInRegistries.ENTITY_TYPE.getKey(body.type)

    fun sync(player: ServerPlayer) = ModChannels.TOWER.sendTo(listOf(player), TowerPayload.Shelf(of(player)))

    /** What one new thing is worth, in spirituality; a little over the price of reading it. */
    private const val SIP = 12
}
