package me.vangoo.mysteries.pathways.visionary

import com.mojang.serialization.Codec
import com.mojang.serialization.codecs.RecordCodecBuilder
import kotlin.math.roundToInt
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.mindLens
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Mind
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.fabric.api.event.player.UseEntityCallback
import net.minecraft.core.GlobalPos
import net.minecraft.core.UUIDUtil
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ai.gossip.GossipType
import net.minecraft.world.entity.npc.villager.Villager
import java.util.Optional
import java.util.UUID

/**
 * What a Dreamwalker changed in someone's dream (Visionary plan, §6.15): it settles in the subconscious and lasts a game
 * day after the sleeper wakes, with nothing to show for it. Unlike [Psyche], which lives as long as the server, this lies
 * on the body itself in a persistent attachment: a quit and a join do not shake it off, nor does a restart.
 *
 * | kind | what the body does |
 * |---|---|
 * | [Kind.AFFECTION] | a player cannot hurt the Dreamwalker; a villager holds them in the best of gossip, so trades come cheaper |
 * | [Kind.DREAD] | near the marked place everything feels wrong: the colours drain, the heart pounds on the way in, sanity goes |
 * | [Kind.HABIT] | its own blow slips from a trembling hand, a blow taken buckles the legs, up to [HABIT_CHARGES] times |
 *
 * Time is the overworld's game time, which the world saves, so a day is a day of the world and not of the server's run.
 * Appeasement and Guidance take it all out ([clear]); Body Language reads that something is hidden.
 */
object Alterations {

    enum class Kind { AFFECTION, DREAD, HABIT }

    /** One change, by [by], until game time [until]; [place] for a dread, [charges] left for a habit. */
    data class Planted(val kind: Kind, val by: UUID, val until: Long, val place: GlobalPos?, val charges: Int) {
        companion object {
            val CODEC: Codec<Planted> = RecordCodecBuilder.create { row ->
                row.group(
                    Codec.STRING.xmap({ Kind.valueOf(it) }, Kind::name).fieldOf("kind").forGetter(Planted::kind),
                    UUIDUtil.CODEC.fieldOf("by").forGetter(Planted::by),
                    Codec.LONG.fieldOf("until").forGetter(Planted::until),
                    GlobalPos.CODEC.optionalFieldOf("place").forGetter { Optional.ofNullable(it.place) },
                    Codec.INT.optionalFieldOf("charges", 0).forGetter(Planted::charges),
                ).apply(row) { kind, by, until, place, charges -> Planted(kind, by, until, place.orElse(null), charges) }
            }
        }
    }

    /** One change of each kind at most: a new one of the same kind takes the old one's place. */
    val PLANTED: AttachmentType<List<Planted>> by lazy {
        AttachmentRegistry.create(modId("dream_alterations")) { it.persistent(Planted.CODEC.listOf()) }
    }

    const val DAY_TICKS = 24_000L
    const val HABIT_CHARGES = 5
    const val DREAD_RADIUS = 8.0

    /** Who stood in their marked place a second ago: the heart pounds on the way in, not every second. */
    private val dreading = HashSet<UUID>()
    /** When each habit last fired: a flurry of blows is one tremble, not five. */
    private val lastFired = HashMap<UUID, Long>()

    /** The next server counts its ticks from nought: a habit that fired late in the last one would never fire there. */
    fun reset() {
        dreading.clear()
        lastFired.clear()
    }

    fun install() {
        PLANTED
        ServerTickEvents.END_SERVER_TICK.register { server -> if (server.tickCount % SWEEP_PERIOD == 0) sweep(server) }
        ServerLivingEntityEvents.ALLOW_DAMAGE.register { victim, source, _ -> allow(victim, source.entity as? LivingEntity) }
        // A villager's love outlasting its day is undone where it would show: at the next trade.
        UseEntityCallback.EVENT.register { _, _, _, entity, _ ->
            if (entity is Villager && !entity.level().isClientSide) forgetAffection(entity)
            InteractionResult.PASS
        }
    }

    fun now(server: MinecraftServer): Long = server.overworld().levelData.gameTime

    /** Plants [kind] into [body] by [by] for a [share] of a game day, a habit with as large a share of its charges; a villager's affection is a real gossip about [by]. */
    fun plant(body: LivingEntity, kind: Kind, by: UUID, place: GlobalPos? = null, share: Double = 1.0) {
        val server = body.level().server ?: return
        val planted = Planted(kind, by, now(server) + (DAY_TICKS * share).toLong(), place, if (kind == Kind.HABIT) (HABIT_CHARGES * share).roundToInt() else 0)
        body.setAttached(PLANTED, of(body).filter { it.kind != kind } + planted)
        if (kind == Kind.AFFECTION && body is Villager) body.gossips.add(by, GossipType.MAJOR_POSITIVE, AFFECTION_GOSSIP)
    }

    /** What still holds in [body]'s mind. */
    fun of(body: Entity): List<Planted> {
        val server = body.level().server ?: return emptyList()
        val now = now(server)
        return body.getAttached(PLANTED).orEmpty().filter { it.until > now && (it.kind != Kind.HABIT || it.charges > 0) }
    }

    fun has(body: Entity, kind: Kind): Boolean = of(body).any { it.kind == kind }

    /** Takes every change out of [body]; `true` if there was any. */
    fun clear(body: Entity): Boolean {
        val had = of(body).isNotEmpty()
        if (body is Villager) forgetAffection(body, all = true)
        body.removeAttached(PLANTED)
        return had
    }

    private fun allow(victim: LivingEntity, attacker: LivingEntity?): Boolean {
        if (attacker == null || attacker === victim) {
            buckle(victim)
            return true
        }
        val minds = of(attacker)
        if (minds.any { it.kind == Kind.AFFECTION && it.by == victim.uuid }) return false
        if (minds.any { it.kind == Kind.HABIT } && fire(attacker)) {
            attacker.level().playSound(null, attacker.x, attacker.y, attacker.z, SoundEvents.ITEM_BREAK.value(), SoundSource.PLAYERS, 0.4f, 1.6f)
            (attacker as? ServerPlayer)?.let { mindLens(it, Mind.Lens.FRENZY, TREMBLE_TICKS) }
            return false
        }
        buckle(victim)
        return true
    }

    /** A blow taken under a habit: the legs give way for a moment. */
    private fun buckle(victim: LivingEntity) {
        if (!has(victim, Kind.HABIT) || !fire(victim)) return
        Restraints.hold(victim, BUCKLE_TICKS)
        (victim as? ServerPlayer)?.let { mindLens(it, Mind.Lens.DREAM, BUCKLE_TICKS) }
    }

    /** Spends one charge of [body]'s habit; `false` while the last one still trembles. */
    private fun fire(body: LivingEntity): Boolean {
        val server = body.level().server ?: return false
        val now = server.tickCount.toLong()
        if (now - (lastFired[body.uuid] ?: Long.MIN_VALUE / 2) < HABIT_GUARD_TICKS) return false
        lastFired[body.uuid] = now
        body.setAttached(PLANTED, of(body).map { if (it.kind == Kind.HABIT) it.copy(charges = it.charges - 1) else it })
        return true
    }

    private fun sweep(server: MinecraftServer) {
        for (player in server.playerList.players) {
            val all = player.getAttached(PLANTED) ?: continue
            val live = of(player)
            if (live.isEmpty()) {
                player.removeAttached(PLANTED)
                dreading -= player.uuid
                continue
            }
            if (live.size != all.size) player.setAttached(PLANTED, live)
            val place = live.firstOrNull { it.kind == Kind.DREAD }?.place
            val there = place != null && place.dimension() == player.level().dimension() &&
                player.position().distanceTo(net.minecraft.world.phys.Vec3.atCenterOf(place.pos())) <= DREAD_RADIUS
            if (!there) {
                dreading -= player.uuid
                continue
            }
            mindLens(player, Mind.Lens.DREAM, SWEEP_PERIOD + DREAD_HOLD)
            if (dreading.add(player.uuid)) {
                privateSound(player, player.eyePosition, ModSounds.HEARTBEAT, 1f, 1.1f)
                AbilityServices.beyonders.of(player.uuid)?.let {
                    it.increaseSanityLoss(DREAD_SANITY)
                    AbilityServices.statePump.markDirty(player.uuid)
                }
            }
        }
    }

    private fun forgetAffection(villager: Villager, all: Boolean = false) {
        val gone = villager.getAttached(PLANTED).orEmpty().filter { it.kind == Kind.AFFECTION && (all || it !in of(villager)) }
        if (gone.isEmpty()) return
        gone.forEach { villager.gossips.remove(it.by, GossipType.MAJOR_POSITIVE) }
        if (!all) villager.setAttached(PLANTED, of(villager))
    }

    private const val SWEEP_PERIOD = 20
    private const val DREAD_HOLD = 10
    private const val DREAD_SANITY = 3
    private const val TREMBLE_TICKS = 12
    private const val BUCKLE_TICKS = 15
    private const val HABIT_GUARD_TICKS = 60L
    private const val AFFECTION_GOSSIP = 20
}
