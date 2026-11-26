package me.vangoo.mysteries.world

import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.pathways.visionary.Psyche
import me.vangoo.mysteries.pathways.visionary.Slumber
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.npc.villager.Villager
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3

/**
 * The **Mind World** (Visionary plan, §4): the world of the mind, formed of the Sky of Spirituality, the Sea of the
 * Collective Subconscious and the islands of consciousness. The third world beyond, after the Spirit World and the
 * Underworld, and like them it is data (`data/mysteries_above/dimension*`, `worldgen/.../mind_world.json`): a grey sea up
 * to y 64 over a thin floor. What lives above the sea is drawn by the client: dream bubbles and the sky's curtains.
 *
 * | layer | height | what is there |
 * |---|---|---|
 * | the Sky of Spirituality | above [SKY] | no blocks; a ceiling that pushes back |
 * | the dream layer | [DREAM_FLOOR]–[DREAM_TOP] | a bubble over each X/Z where someone sleeps in the real world |
 * | the Sea | below [DREAM_FLOOR] | sanity drains and the depths pull down |
 *
 * `coordinate_scale: 1.0`: a dream hangs right over its sleeper. The depths, the ruins and the islands are only
 * ranges of height for now (Seq. 4+): a rule about a mechanic that does not exist yet is a rule about nothing.
 */
object MindWorld {

    val LEVEL: ResourceKey<Level> = ResourceKey.create(Registries.DIMENSION, modId("mind_world"))

    const val DREAM_Y = 130.0
    const val DREAM_FLOOR = 110.0
    const val DREAM_TOP = 150.0
    const val SKY = 180.0
    const val ARRIVAL_Y = DREAM_TOP + 6

    /** A dream bubble's radius; the scene inside is carved a little smaller, so the film is never inside a block. */
    const val BUBBLE_RADIUS = 7.0

    fun of(server: MinecraftServer): ServerLevel? = server.getLevel(LEVEL)

    fun holds(player: ServerPlayer): Boolean = player.level().dimension() == LEVEL

    /**
     * Who dreams (§4.2): a player in bed, a villager in bed (the dreams of intelligent beings), and anyone in a hypnotic
     * sleep ([Slumber]). Animals and monsters do not dream.
     */
    fun dreams(body: LivingEntity): Boolean =
        body.isAlive && body.isSleeping && (body is Player || body is Villager || Slumber.isBedless(body.uuid))

    /**
     * Everyone dreaming in [level] within [radius] blocks of [x]/[z], nearest first. Only loaded chunks are asked: a
     * dream in an unloaded place does not exist — Minecraft's honest limit, which sits well with the lore's 500.
     */
    fun dreamersNear(level: ServerLevel, x: Double, z: Double, radius: Double): List<LivingEntity> {
        val box = AABB(x - radius, level.minY.toDouble(), z - radius, x + radius, level.maxY.toDouble(), z + radius)
        return level.getEntitiesOfClass(LivingEntity::class.java, box, ::dreams)
            .filter { flat(it.x, it.z, x, z) <= radius }
            .sortedBy { flat(it.x, it.z, x, z) }
    }

    /** Where [dreamer]'s bubble hangs: right over them, at a height of its own so neighbours' dreams do not merge. */
    fun bubbleOf(dreamer: LivingEntity): Vec3 =
        Vec3(dreamer.x, DREAM_Y + Math.floorMod(dreamer.uuid.hashCode(), BUBBLE_SPREAD) - BUBBLE_SPREAD / 2, dreamer.z)

    fun flat(ax: Double, az: Double, bx: Double, bz: Double): Double = Math.hypot(ax - bx, az - bz)

    /**
     * Over the dream layer above where [player] stands, flying: a body here is bodiless. Just over the bubbles rather
     * than among them, so a Dreamwalker who set off beside a sleeper does not arrive inside their dream.
     */
    fun enter(player: ServerPlayer, mind: ServerLevel) {
        Otherworlds.enter(player, mind, Vec3(player.x, ARRIVAL_Y, player.z), weightless = true)
        player.abilities.flying = true
        player.onUpdateAbilities()
    }

    /** The world's own rules for whoever is in it (§4.3): the Sea drains a mind, the Sky pushes back. */
    fun install() {
        Otherworlds.register(LEVEL)
        ServerTickEvents.END_SERVER_TICK.register { server ->
            if (server.tickCount % RULE_PERIOD != 0) return@register
            val mind = of(server) ?: return@register
            for (player in mind.players()) rule(player, server.tickCount % TICKS_PER_DRAIN == 0)
        }
    }

    private fun rule(player: ServerPlayer, drainNow: Boolean) {
        if (player.isSpectator || player.isCreative) return
        val beyonder = AbilityServices.beyonders.of(player.uuid)
        val dreamwalker = beyonder != null && beyonder.pathway.name == "Visionary" && beyonder.sequence.level <= DREAMWALKER
        val inSea = player.y < DREAM_FLOOR
        if (inSea) push(player, -SEA_PULL)
        if (player.y > SKY) push(player, -SKY_PUSH)
        // A stranger is pressed by the loneliness everywhere here; a Dreamwalker only once fallen into the Sea.
        if (!drainNow || beyonder == null || (dreamwalker && !inSea)) return
        val drain = if (Psyche.has(player, Psyche.Mark.CLARITY)) SEA_DRAIN / 2 else SEA_DRAIN
        beyonder.increaseSanityLoss(drain)
        AbilityServices.statePump.markDirty(player.uuid)
    }

    private fun push(player: ServerPlayer, dy: Double) {
        player.deltaMovement = player.deltaMovement.add(0.0, dy, 0.0)
        player.hurtMarked = true
    }

    private const val DREAMWALKER = 5
    private const val BUBBLE_SPREAD = 24
    private const val RULE_PERIOD = 5
    private const val TICKS_PER_DRAIN = 20
    private const val SEA_DRAIN = 2
    private const val SEA_PULL = 0.15
    private const val SKY_PUSH = 0.4
}
