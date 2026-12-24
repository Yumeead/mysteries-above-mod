package me.vangoo.mysteries.event

import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.phys.Vec3
import net.minecraft.world.level.gameevent.GameEvent as VanillaEvent
import net.minecraft.core.Holder
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.PositionMoveRotation
import net.minecraft.world.entity.Relative
import java.util.UUID

/**
 * The single place where the game turns into a [GameEvent].
 *
 * ## The hook search order
 *
 * This is the main rule of phase 06, and it is not about convenience but about who will pay for
 * the next Minecraft update:
 *
 * 1. **a ready Fabric API hook** — its breakage is dealt with by the Fabric maintainers, and
 *    they do it before the mod even sees the new version;
 * 2. **a `Block` or `Item` of our own** — vanilla overrides instead of intercepting other
 *    people's code;
 * 3. **the `PassiveTicker` tick** — movement and sneaking are polling dressed up as an event;
 * 4. **and only then a mixin.**
 *
 * Of the plugin's 99 handlers, ~11 fall to the fourth step, and this file holds two of them:
 * the damage number ([beforeDamage]) and a creature acquiring a target ([beforeTarget]).
 *
 * ## Why damage reached the mixin after all
 *
 * `ServerLivingEntityEvents.ALLOW_DAMAGE` exists and can **cancel** damage: its callback returns
 * a `boolean`. But sixteen of the plugin's files do not cancel damage, they **edit** it
 * (`event.setDamage(...)`) — the scales cut off a quarter, the fury adds a half. A `boolean`
 * carries no number, and there is no other hook on 26.2: vanilla has no general
 * damage-reduction attribute either (only `armor`, `armor_toughness` and
 * `explosion_knockback_resistance`).
 *
 * So one event is assembled from two sources:
 *
 * | half | from where | what it can do |
 * |---|---|---|
 * | the number | the mixin, `@ModifyVariable` on the `hurtServer` argument | change [IncomingDamage.amount] |
 * | cancellation | `ALLOW_DAMAGE`, a ready hook | stop the damage going further |
 *
 * ## Why this is not a race
 *
 * The order is guaranteed not by the mixin but by **the execution order of one method**: our
 * hook stands at `HEAD`, while Fabric fixes its `ALLOW_DAMAGE` on the `isSleeping()` call
 * already inside `hurtServer`. That is, [beforeDamage] always runs first, and [pending] is read
 * by the same call of the same method on the same thread.
 *
 * If vanilla leaves the method between those two points, a cancelled event would stay in
 * [pending] — and that is exactly why [beforeDamage] clears the field on its **first line**,
 * while `ALLOW_DAMAGE` reads it with removal. A stale value never survives into someone else's
 * damage.
 */
object GameEventBridge {

    /**
     * Where to put the events. `null` — the mod has not come up yet: the mixin is already in the
     * game because the class loader put it there, so a silent exit here is mandatory.
     *
     * This field **outlives** a server shutdown, just as the scheduler itself does: the seam is
     * placed once per process, not once per world. Clearing it on `SERVER_STOPPED` would mean
     * the second world of a single-player game is left with no damage.
     */
    private var sink: ((GameEvent) -> Unit)? = null

    /** Cancelled damage waiting for its `ALLOW_DAMAGE`. Lives a fraction of one call. */
    private var pending: IncomingDamage? = null

    /** Where a player stood when they began to change worlds: by the time the change is announced they are elsewhere. */
    private val leaving = HashMap<UUID, Vec3>()

    fun install(sink: (GameEvent) -> Unit) {
        check(this.sink == null) { "Шов подій уже встановлено" }
        this.sink = sink

        ServerLivingEntityEvents.ALLOW_DAMAGE.register { entity, _, _ ->
            val parked = pending
            pending = null
            parked == null || parked.victim !== entity || !parked.isCancelled
        }

        // A fresh projectile, not one coming back with its chunk: those have ticked before they were saved.
        ServerEntityEvents.ENTITY_LOAD.register { entity, _ ->
            if (entity is Projectile && entity.tickCount == 0 && entity.deltaMovement.lengthSqr() > 0.0) sink(ProjectileLaunched(entity))
        }

        ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register { player, from, to ->
            leaving.remove(player.uuid)?.let { sink(Teleported(player, from, it, to, player.position())) }
        }
    }

    /**
     * Server shutdown. Only what belongs to the world is cleaned up — an unread cancellation;
     * `EventHub` clears the subscriptions itself, and the hooks stay in place until the process ends.
     */
    fun reset() {
        pending = null
        leaving.clear()
    }

    /**
     * The mixin's landing point — the **only** one, and only the mixin calls it.
     *
     * All the logic lives here rather than in the mixin, deliberately: the injection body is one
     * call, so its breakage on a new game version costs five lines of Java rather than rewriting
     * the handlers.
     *
     * @return how much damage to let through; with no subscribers at all — exactly [amount]
     */
    @JvmStatic
    fun beforeDamage(
        victim: LivingEntity,
        level: ServerLevel,
        source: DamageSource,
        amount: Float,
    ): Float {
        pending = null

        val sink = sink ?: return amount
        if (amount <= 0f) return amount
        // Invulnerability (creative, `/damage` on an invulnerable entity, immunity to a damage
        // type) is filtered out by vanilla itself — but only after our HEAD. Abilities are
        // better off not knowing about such "damage": it goes nowhere and would skew hit counters.
        if (victim.isInvulnerableTo(level, source)) return amount

        val event = IncomingDamage(victim, source, amount * me.vangoo.mysteries.ability.Potency.reaching(victim).toFloat())
        sink(event)
        if (event.isCancelled) pending = event
        return event.amount
    }

    /**
     * The second mixin landing point: a creature is about to acquire a target.
     *
     * The same discipline as [beforeDamage] — the injection body is one call, all the thinking
     * is here. `setTarget(null)` is not published at all: clearing aggro is not an acquisition,
     * and a "denied" clear would pin the mob onto its current victim for good.
     *
     * @return `true` — the acquisition must not happen
     */
    @JvmStatic
    fun beforeTarget(mob: Mob, target: LivingEntity?): Boolean {
        val sink = sink ?: return false
        if (target == null || mob.level().isClientSide) return false
        if (mob.target === target) return false

        val event = MobTargeting(mob, target)
        sink(event)
        return event.isCancelled
    }

    /** Called by `ServerGameEventMixin` for every vanilla game event; only the loud ones and the passages go on. */
    @JvmStatic
    fun onGameEvent(level: ServerLevel, event: Holder<VanillaEvent>, at: Vec3, source: Entity?) {
        if (LOUD.any(event::`is`)) sink?.invoke(Commotion(level, at))
        // A player's own passage comes by [onTeleport], whatever carried them.
        if (source != null && source !is ServerPlayer && event.`is`(VanillaEvent.TELEPORT.key())) {
            sink?.invoke(Teleported(source, level, at, level, source.position()))
        }
    }

    /** Called by `PlayerTeleportMixin` at the one gate every teleport of a player goes through, before they are moved. */
    @JvmStatic
    fun onTeleport(player: ServerPlayer, to: PositionMoveRotation, relatives: Set<Relative>) {
        val sink = sink ?: return
        val from = player.position()
        if (player.isChangingDimension) {
            leaving[player.uuid] = from
            return
        }
        val at = PositionMoveRotation.calculateAbsolute(PositionMoveRotation.of(player), to, relatives).position()
        // The server putting a player back where they already are is no passage.
        if (at.distanceTo(from) >= SHORTEST_PASSAGE) sink(Teleported(player, player.level(), from, player.level(), at))
    }

    private const val SHORTEST_PASSAGE = 1.5

    private val LOUD = listOf(VanillaEvent.EXPLODE, VanillaEvent.LIGHTNING_STRIKE, VanillaEvent.INSTRUMENT_PLAY).map { it.key() }
}
