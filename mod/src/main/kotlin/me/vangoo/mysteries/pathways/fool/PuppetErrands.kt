package me.vangoo.mysteries.pathways.fool

import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.creature.Creatures
import me.vangoo.mysteries.entity.MarionetteEntity
import net.fabricmc.fabric.api.entity.FakePlayer
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.minecraft.core.Direction
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.monster.Enemy
import net.minecraft.world.level.block.ButtonBlock
import net.minecraft.world.level.block.DoorBlock
import net.minecraft.world.level.block.FenceGateBlock
import net.minecraft.world.level.block.LeverBlock
import net.minecraft.world.level.block.TrapDoorBlock
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.Vec3
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * What each puppet on the threads has been told, and what that comes to this moment.
 *
 * Walking, standing and striking are plain moves the body makes by itself ([MarionetteEntity], or [PuppetGoal] for a
 * seized mob). Guarding, assisting and pressing a block are errands: they are worked out here a few times a second.
 */
object PuppetErrands {

    /** A seized mob's standing order. [MarionetteEntity] keeps its own: it steers itself every tick. */
    private val mobOrders = ConcurrentHashMap<UUID, MarionetteEntity.Order>()

    /** What a seized mob's order means this moment, for its [PuppetGoal]; see [refresh]. */
    private val mobSteps = ConcurrentHashMap<UUID, MarionetteEntity.Order>()

    /** Whom a guarding or assisting puppet is set on, by the puppet: see [mark]. */
    private val marks = ConcurrentHashMap<UUID, UUID>()

    fun orderOf(puppet: LivingEntity): MarionetteEntity.Order = when (puppet) {
        is MarionetteEntity -> puppet.order
        else -> mobOrders[puppet.uuid] ?: MarionetteEntity.Order.Stand
    }

    /** A body new to the threads, or gone from them: it has been told nothing. */
    internal fun forget(puppetId: UUID) {
        mobOrders.remove(puppetId)
        mobSteps.remove(puppetId)
        marks.remove(puppetId)
    }

    fun command(puppet: LivingEntity, order: MarionetteEntity.Order) {
        marks.remove(puppet.uuid)
        when (puppet) {
            is MarionetteEntity -> {
                puppet.order = order
                puppet.step = null
            }
            else -> mobOrders[puppet.uuid] = order
        }
        refresh(Marionettes.ownerOf(puppet)?.let(AbilityServices::playerOf), puppet)
    }

    /** What a seized mob does this moment: the plain verb its order comes to. */
    internal fun stepOf(mob: Mob): MarionetteEntity.Order = mobSteps[mob.uuid] ?: orderOf(mob)

    /** The enemy an attack names, while it is still there to be fought. */
    internal fun victimOf(puppet: LivingEntity, step: MarionetteEntity.Order.Attack): LivingEntity? =
        ((puppet.level() as? ServerLevel)?.getEntityInAnyDimension(step.victimId) as? LivingEntity)
            ?.takeIf { it.isAlive && it.level() === puppet.level() }

    /** The puppet's Marionettist, if they are in its world. */
    internal fun ownerBeside(puppet: LivingEntity): ServerPlayer? =
        Marionettes.ownerOf(puppet)?.let(AbilityServices::playerOf)?.takeIf { it.level() === puppet.level() }

    /**
     * Whom a puppet's techniques may land on in passing: never its Marionettist, nor another puppet
     * on the same threads; its enemy of the moment, and monsters.
     */
    fun isFoe(puppet: LivingEntity, ownerId: UUID, other: LivingEntity): Boolean {
        if (other.uuid == ownerId || Marionettes.ownerOf(other) == ownerId) return false
        val now = when (puppet) {
            is MarionetteEntity -> if (puppet.order.isErrand()) puppet.step else puppet.order
            is Mob -> stepOf(puppet)
            else -> null
        }
        return other.uuid == (now as? MarionetteEntity.Order.Attack)?.victimId || other is Enemy
    }

    private fun MarionetteEntity.Order.isErrand(): Boolean =
        this is MarionetteEntity.Order.Guard || this is MarionetteEntity.Order.Assist || this is MarionetteEntity.Order.Use

    // ── The longer errands ──────────────────────────────────────────────────────

    /**
     * Guarding, assisting and pressing a block are errands, not single moves: a few times a second
     * each one is turned into the plain move it means right now (follow, walk there, strike that)
     * and handed to the body. A player-made puppet takes it as its [MarionetteEntity.step], a seized
     * mob through its [PuppetGoal], so both kinds run the same errands.
     */
    internal fun drive() {
        Marionettes.eachRow { ownerId, puppets ->
            val owner = AbilityServices.playerOf(ownerId)
            puppets.forEach { puppet ->
                if (puppet.isAlive && WornPuppets.wornBy(ownerId) !== puppet) refresh(owner, puppet)
            }
        }
    }

    /**
     * Works out what the order means now and hands it to the body. A seized mob's own fighting is
     * woken for exactly the enemy that comes out of it, and put to sleep again after.
     */
    private fun refresh(owner: ServerPlayer?, puppet: LivingEntity) {
        val step = stepFor(owner, puppet)
        when (puppet) {
            is MarionetteEntity -> puppet.step = step
            is Mob -> {
                mobSteps[puppet.uuid] = step
                val victim = (step as? MarionetteEntity.Order.Attack)?.let { victimOf(puppet, it) }
                if (puppet.target !== victim) Creatures.aim(puppet, victim)
            }
        }
    }

    private fun stepFor(owner: ServerPlayer?, puppet: LivingEntity): MarionetteEntity.Order =
        when (val order = orderOf(puppet)) {
            is MarionetteEntity.Order.Guard, is MarionetteEntity.Order.Assist -> escortStep(owner, puppet)
            is MarionetteEntity.Order.Use -> useStep(puppet, order) ?: MarionetteEntity.Order.Stand
            is MarionetteEntity.Order.Attack -> if (victimOf(puppet, order) != null) order else {
                command(puppet, MarionetteEntity.Order.Stand)
                MarionetteEntity.Order.Stand
            }
            else -> order
        }

    /**
     * Guarding and assisting: at the Marionettist's side, and on whoever the threads last named, for
     * as long as that one is alive and near the Marionettist. Then back to their side.
     */
    private fun escortStep(owner: ServerPlayer?, puppet: LivingEntity): MarionetteEntity.Order {
        if (owner == null || owner.level() !== puppet.level()) return MarionetteEntity.Order.Stand
        val victim = marks[puppet.uuid]?.let { victimOf(puppet, MarionetteEntity.Order.Attack(it)) }
        if (victim != null && victim.distanceToSqr(owner) < ESCORT_LEASH * ESCORT_LEASH) {
            return MarionetteEntity.Order.Attack(victim.uuid)
        }
        marks.remove(puppet.uuid)
        return MarionetteEntity.Order.Follow
    }

    /**
     * Whom the escorts go for. A blow the Marionettist lands names the enemy of the puppets told to
     * strike their target; a blow on the Marionettist names the enemy of their guards. The source's
     * entity is whoever is behind the blow: the archer, not the arrow, the caster, not the spell.
     */
    private fun mark(struck: LivingEntity, source: DamageSource) {
        val attacker = source.entity as? LivingEntity ?: return
        if (attacker === struck) return
        markFor(attacker.uuid, struck, MarionetteEntity.Order.Assist)
        markFor(struck.uuid, attacker, MarionetteEntity.Order.Guard)
    }

    private fun markFor(ownerId: UUID, enemy: LivingEntity, errand: MarionetteEntity.Order) {
        if (enemy.uuid == ownerId || Marionettes.ownerOf(enemy) == ownerId) return
        Marionettes.of(ownerId).filter { orderOf(it) == errand }.forEach { puppet ->
            marks[puppet.uuid] = enemy.uuid
            refresh(AbilityServices.playerOf(ownerId), puppet)
        }
    }

    /** Walks up to the block and presses it once, then waits. */
    private fun useStep(puppet: LivingEntity, order: MarionetteEntity.Order.Use): MarionetteEntity.Order? {
        val center = Vec3.atCenterOf(order.pos)
        if (puppet.eyePosition.distanceToSqr(center) > USE_REACH * USE_REACH) return MarionetteEntity.Order.GoTo(center)
        val level = puppet.level() as? ServerLevel ?: return null
        val state = level.getBlockState(order.pos)
        if (pressable(state.block)) {
            puppet.swing(InteractionHand.MAIN_HAND)
            state.useWithoutItem(level, FakePlayer.get(level), BlockHitResult(center, Direction.UP, order.pos, false))
        }
        command(puppet, MarionetteEntity.Order.Stand)
        return null
    }

    /** What a puppet will press: the things a hand opens or flips, not a bed or a chest. */
    internal fun pressable(block: net.minecraft.world.level.block.Block): Boolean =
        block is ButtonBlock || block is LeverBlock || block is DoorBlock || block is TrapDoorBlock || block is FenceGateBlock

    internal fun install() {
        // The escorts: what the Marionettist strikes, and whoever strikes them.
        ServerLivingEntityEvents.AFTER_DAMAGE.register { entity, source, _, _, _ -> mark(entity, source) }
    }

    internal fun reset() {
        mobOrders.clear()
        mobSteps.clear()
        marks.clear()
    }

    /** An escort lets an enemy go once it is this far from the Marionettist. */
    private const val ESCORT_LEASH = 32.0

    /** A hand reaches a block this far from the eye. */
    private const val USE_REACH = 2.5
}
