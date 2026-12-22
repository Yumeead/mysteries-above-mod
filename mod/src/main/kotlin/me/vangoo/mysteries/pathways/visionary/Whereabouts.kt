package me.vangoo.mysteries.pathways.visionary

import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.npc.villager.Villager
import java.util.UUID

/**
 * What a mind carries without knowing it, for Telepathy to read (Visionary plan, §8.10): where a player has been in the
 * last half hour, and who last hurt someone — the face they are afraid of.
 *
 * Kept in memory only: a day's steps and a fresh fear are things of this session, and a restart is a night's sleep.
 */
object Whereabouts {

    /** One place, as the book names it: a block in a dimension. */
    data class Place(val pos: BlockPos, val dimension: String)

    /** Who hurt them last: a player's own name (never a worn face), or a creature's kind. */
    data class Fear(val id: UUID, val name: String, val player: Boolean, val kind: String)

    private val trails = HashMap<UUID, ArrayDeque<Place>>()
    private val fears = HashMap<UUID, Fear>()

    fun install() {
        ServerTickEvents.END_SERVER_TICK.register { server -> if (server.tickCount % SAMPLE_TICKS == 0) sample(server) }
        ServerPlayConnectionEvents.DISCONNECT.register { handler, _ -> trails.remove(handler.player.uuid) }
        ServerLivingEntityEvents.AFTER_DAMAGE.register { entity, source, _, _, _ ->
            val by = source.entity as? LivingEntity ?: return@register
            if (by === entity || (entity !is ServerPlayer && entity !is Villager)) return@register
            fears[entity.uuid] = Fear(
                by.uuid,
                if (by is ServerPlayer) by.gameProfile.name else by.name.string,
                by is ServerPlayer,
                BuiltInRegistries.ENTITY_TYPE.getKey(by.type).toString(),
            )
        }
        ServerLivingEntityEvents.AFTER_DEATH.register { entity, _ -> if (entity !is ServerPlayer) fears.remove(entity.uuid) }
    }

    /** Where [id] has been, oldest first; empty for anyone but a player. */
    fun trailOf(id: UUID): List<Place> = trails[id]?.toList().orEmpty()

    fun fearOf(id: UUID): Fear? = fears[id]

    /** One step of every player's trail; once a minute on its own, and by the game tests at will. */
    fun sample(server: MinecraftServer) {
        for (player in server.playerList.players) {
            val here = Place(player.blockPosition(), player.level().dimension().identifier().toString())
            val trail = trails.getOrPut(player.uuid, ::ArrayDeque)
            val last = trail.lastOrNull()
            // Standing still is not a step: the trail keeps places, not minutes.
            if (last != null && last.dimension == here.dimension && last.pos.closerThan(here.pos, STEP)) continue
            trail.addLast(here)
            while (trail.size > KEPT) trail.removeFirst()
        }
    }

    private const val SAMPLE_TICKS = 60 * TICKS_PER_SECOND
    private const val KEPT = 30
    private const val STEP = 8.0
}
