package me.vangoo.mysteries.pathways.visionary

import com.mojang.serialization.Codec
import com.mojang.serialization.codecs.RecordCodecBuilder
import me.vangoo.mysteries.ability.Disguise
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.RecollectionsPayload
import me.vangoo.mysteries.pathways.common.Faces
import me.vangoo.mysteries.pathways.visionary.Whereabouts.Fear
import me.vangoo.mysteries.pathways.visionary.Whereabouts.Place
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.minecraft.core.BlockPos
import net.minecraft.core.UUIDUtil
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import java.util.Optional
import java.util.UUID

/**
 * The Visionary's Memory (Visionary plan, §8.10): a card for everyone Good Memory kept, filled from inside by what
 * Telepathy read at the bottom of their dream. The book's «Пам'ять» shows it; the places in it are drawn as map
 * fragments ([MemoryMaps]).
 *
 * Kept on the Visionary (an attachment), so it outlives leaving the game. What a Sheriff **tracks** in their files, the
 * Visionary **remembers** of a mind: where it sleeps, where it died, what it holds dear, what it fears, where it went.
 */
object Recollections {

    /** What Telepathy brought up from the bottom of a dream; each part absent when the dream did not show it. */
    data class Dream(
        val home: Place?,
        val grave: Place?,
        val treasure: String?,
        /** The target's pathway, if a Beyonder; and whether they stand above (1), level with (0) or below (−1) the reader. */
        val pathway: String?,
        val stronger: Int,
        val fear: Fear?,
        val trail: List<Place>,
        val at: Long,
    )

    data class Recollection(
        val id: UUID,
        val name: String,
        val kind: String,
        val player: Boolean,
        val keptAt: Long,
        val dead: Boolean,
        val dream: Dream?,
    )

    val PLACE: Codec<Place> = RecordCodecBuilder.create { row ->
        row.group(
            BlockPos.CODEC.fieldOf("pos").forGetter(Place::pos),
            Codec.STRING.fieldOf("dimension").forGetter(Place::dimension),
        ).apply(row, ::Place)
    }

    private val FEAR: Codec<Fear> = RecordCodecBuilder.create { row ->
        row.group(
            UUIDUtil.CODEC.fieldOf("id").forGetter(Fear::id),
            Codec.STRING.fieldOf("name").forGetter(Fear::name),
            Codec.BOOL.fieldOf("player").forGetter(Fear::player),
            Codec.STRING.fieldOf("kind").forGetter(Fear::kind),
        ).apply(row, ::Fear)
    }

    private val DREAM: Codec<Dream> = RecordCodecBuilder.create { row ->
        row.group(
            PLACE.optionalFieldOf("home").forGetter { Optional.ofNullable(it.home) },
            PLACE.optionalFieldOf("grave").forGetter { Optional.ofNullable(it.grave) },
            Codec.STRING.optionalFieldOf("treasure").forGetter { Optional.ofNullable(it.treasure) },
            Codec.STRING.optionalFieldOf("pathway").forGetter { Optional.ofNullable(it.pathway) },
            Codec.INT.fieldOf("stronger").forGetter(Dream::stronger),
            FEAR.optionalFieldOf("fear").forGetter { Optional.ofNullable(it.fear) },
            PLACE.listOf().fieldOf("trail").forGetter(Dream::trail),
            Codec.LONG.fieldOf("at").forGetter(Dream::at),
        ).apply(row) { home, grave, treasure, pathway, stronger, fear, trail, at ->
            Dream(home.orElse(null), grave.orElse(null), treasure.orElse(null), pathway.orElse(null), stronger, fear.orElse(null), trail, at)
        }
    }

    val RECOLLECTION: Codec<Recollection> = RecordCodecBuilder.create { row ->
        row.group(
            UUIDUtil.CODEC.fieldOf("id").forGetter(Recollection::id),
            Codec.STRING.fieldOf("name").forGetter(Recollection::name),
            Codec.STRING.fieldOf("kind").forGetter(Recollection::kind),
            Codec.BOOL.fieldOf("player").forGetter(Recollection::player),
            Codec.LONG.fieldOf("kept_at").forGetter(Recollection::keptAt),
            Codec.BOOL.fieldOf("dead").forGetter(Recollection::dead),
            DREAM.optionalFieldOf("dream").forGetter { Optional.ofNullable(it.dream) },
        ).apply(row) { id, name, kind, player, keptAt, dead, dream -> Recollection(id, name, kind, player, keptAt, dead, dream.orElse(null)) }
    }

    /** Lazy, and touched in [install]: Fabric registers attachments through a mixin, unit tests have none. */
    private val CARDS: AttachmentType<List<Recollection>> by lazy {
        AttachmentRegistry.create(modId("recollections")) { it.persistent(RECOLLECTION.listOf()) }
    }

    fun install() {
        CARDS
        ServerPlayConnectionEvents.JOIN.register { handler, _, _ -> sync(handler.player) }
        ServerLivingEntityEvents.AFTER_DEATH.register { entity, _ -> if (entity !is Player) died(entity) }
    }

    fun of(viewer: ServerPlayer): List<Recollection> = viewer.getAttached(CARDS).orEmpty()

    /** [body] is kept by [viewer]: a card, or the old one brought first; the oldest past [CAPACITY] is forgotten. */
    fun keep(viewer: ServerPlayer, body: LivingEntity) {
        val old = of(viewer).firstOrNull { it.id == body.uuid }
        put(viewer, Recollection(
            id = body.uuid,
            name = if (body is ServerPlayer) body.gameProfile.name else body.name.string,
            kind = BuiltInRegistries.ENTITY_TYPE.getKey(body.type).toString(),
            player = body is Player,
            keptAt = old?.keptAt ?: System.currentTimeMillis(),
            dead = false,
            dream = old?.dream,
        ))
    }

    /**
     * What [viewer] read in [body]'s dream: kept on their card (one is made if there was none), its places drawn;
     * [atHome] runs once the home's land has loaded.
     */
    fun dreamt(viewer: ServerPlayer, body: LivingEntity, dream: Dream, atHome: ((ServerPlayer, ServerLevel) -> Unit)? = null) {
        keep(viewer, body)
        val card = of(viewer).first { it.id == body.uuid }
        put(viewer, card.copy(dream = dream))
        dream.home?.let { MemoryMaps.survey(viewer, MemoryMaps.key(body.uuid, HOME), it, atHome) }
        dream.grave?.let { MemoryMaps.survey(viewer, MemoryMaps.key(body.uuid, GRAVE), it) }
    }

    private fun put(viewer: ServerPlayer, card: Recollection) {
        val cards = listOf(card) + of(viewer).filter { it.id != card.id }
        cards.drop(CAPACITY).forEach { MemoryMaps.forget(viewer, it.id) }
        viewer.setAttached(CARDS, cards.take(CAPACITY))
        sync(viewer)
    }

    private fun died(entity: LivingEntity) {
        val server = entity.level().server ?: return
        for (viewer in server.playerList.players) {
            val cards = viewer.getAttached(CARDS) ?: continue
            if (cards.none { it.id == entity.uuid }) continue
            viewer.setAttached(CARDS, cards.map { if (it.id == entity.uuid) it.copy(dead = true) else it })
            sync(viewer)
        }
    }

    /** The cards, to [viewer]'s own client; players carry the face they truly have, and so does the one feared. */
    fun sync(viewer: ServerPlayer) {
        val server = viewer.level().server
        fun face(id: UUID, player: Boolean) = if (player) Faces.known(server, id)?.let(Disguise::profileOf) else null
        val entries = of(viewer).map { card ->
            RecollectionsPayload.Entry(card, face(card.id, card.player), card.dream?.fear?.let { face(it.id, it.player) })
        }
        ModChannels.RECOLLECTIONS.sendTo(viewer, RecollectionsPayload(entries))
    }

    const val HOME = "home"
    const val GRAVE = "grave"

    /** More faces than Good Memory keeps at once: a card outlives being pushed out of the replay. */
    private const val CAPACITY = 24
}
