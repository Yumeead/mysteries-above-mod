package me.vangoo.mysteries.pathways.fool

import me.vangoo.domain.entities.Beyonder
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.mysteries.ability.context.Fizzle
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.entity.MarionetteEntity
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.MarionetteOrderPayload
import me.vangoo.mysteries.net.payload.MarionetteStatePayload
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.util.StringUtil
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.projectile.ProjectileUtil
import net.minecraft.world.phys.EntityHitResult
import net.minecraft.world.phys.Vec3
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * The Marionettist's side of the threads: orders come off the wire here ([handle]), and the row of puppets the
 * HUD and the wheel show goes back ([pushState]).
 */
object MarionettistHands {

    /** When each Marionettist may swap places again, in mod ticks. */
    private val swapReady = ConcurrentHashMap<UUID, Long>()

    /**
     * One order off the wire.
     *
     * The aiming happens here rather than on the client: while the Marionettist stands in the
     * world their look and their sneak are server-side truth already, so the four verbs come out
     * of one ray — a creature under the crosshair is *attack*, a block is *go there*, empty air is
     * *follow*, and sneaking is *stand still*, whatever the crosshair says.
     */
    fun handle(owner: ServerPlayer, payload: MarionetteOrderPayload) {
        when (payload.action) {
            MarionetteOrderPayload.Action.CYCLE -> {
                Marionettes.cycle(owner.uuid, payload.delta)
                pushState(owner)
            }
            MarionetteOrderPayload.Action.CUT -> {
                val puppet = payload.puppet?.let { id -> Marionettes.of(owner.uuid).firstOrNull { it.uuid == id } } ?: Marionettes.selected(owner.uuid) ?: return
                // A string snapping where it was tied; the row loses the puppet on the same beat.
                puppet.level().playSound(null, puppet.x, puppet.y + 1.0, puppet.z, SoundEvents.TRIPWIRE_DETACH, SoundSource.PLAYERS, 1.0f, 1.4f)
                Marionettes.release(puppet)
                pushState(owner)
            }
            MarionetteOrderPayload.Action.ORDER -> order(owner)
            MarionetteOrderPayload.Action.SELECT -> {
                payload.puppet?.let { Marionettes.select(owner.uuid, it) }
                pushState(owner)
            }
            else -> act(owner, payload)
        }
    }

    /**
     * The wheel's verbs, each for the puppet it names. The thread has to reach it; the one the
     * Marionettist is standing inside takes no orders but Possession's own (stepping back out).
     */
    private fun act(owner: ServerPlayer, payload: MarionetteOrderPayload) {
        val puppet = payload.puppet?.let { id -> Marionettes.of(owner.uuid).firstOrNull { it.uuid == id } } ?: return
        val beyonder = AbilityServices.beyonders.of(owner.uuid) ?: return
        val messaging = AbilityServices.messaging
        if (WornPuppets.wornBy(owner.uuid) === puppet && payload.action != MarionetteOrderPayload.Action.POSSESS) {
            messaging.hint(owner, Component.literal("Спершу вийдіть із неї"), Fizzle.NONE)
            return
        }
        val range = Marionettes.controlRange(beyonder)
        if (puppet.level() !== owner.level() || owner.distanceToSqr(puppet) > range * range) {
            messaging.hint(owner, Component.literal("Нитка не дістає до ${Marionettes.nameOf(puppet)}"), Fizzle.NONE)
            return
        }
        val level = owner.level()
        val done = when (payload.action) {
            MarionetteOrderPayload.Action.COME -> {
                PuppetErrands.command(puppet, MarionetteEntity.Order.GoTo(WornPuppets.vesselOf(owner.uuid)?.position() ?: owner.position()))
                true
            }
            MarionetteOrderPayload.Action.FOLLOW -> true.also { PuppetErrands.command(puppet, MarionetteEntity.Order.Follow) }
            MarionetteOrderPayload.Action.STAND -> true.also { PuppetErrands.command(puppet, MarionetteEntity.Order.Stand) }
            MarionetteOrderPayload.Action.GUARD -> true.also { PuppetErrands.command(puppet, MarionetteEntity.Order.Guard) }
            MarionetteOrderPayload.Action.ATTACK -> true.also { PuppetErrands.command(puppet, MarionetteEntity.Order.Assist) }
            MarionetteOrderPayload.Action.USE -> {
                val pos = payload.block
                if (pos == null || !level.isLoaded(pos) || !PuppetErrands.pressable(level.getBlockState(pos).block) ||
                    owner.distanceToSqr(Vec3.atCenterOf(pos)) > ORDER_REACH * ORDER_REACH
                ) {
                    messaging.hint(owner, Component.literal("Подивіться на важіль, кнопку чи двері й тоді відкрийте колесо"), Fizzle.NONE)
                    false
                } else true.also { PuppetErrands.command(puppet, MarionetteEntity.Order.Use(pos)) }
            }
            MarionetteOrderPayload.Action.POSSESS -> {
                Marionettes.select(owner.uuid, puppet.uuid)
                AbilityRequests.cast(owner, POSSESSION)
                pushState(owner)
                return
            }
            MarionetteOrderPayload.Action.SWAP -> swap(owner, puppet, beyonder)
            MarionetteOrderPayload.Action.SPEAK -> speak(owner, puppet, payload.say)
            else -> false
        }
        if (!done) return
        level.playSound(null, owner.x, owner.y, owner.z, SoundEvents.TRIPWIRE_ATTACH, SoundSource.PLAYERS, 0.5f, 1.6f)
        pushState(owner)
    }

    /**
     * The Marionettist and the puppet trade places in one jerk of the threads — Klein's way out of
     * more than one corner. Bought with spirituality and a breath between swaps: a puppet left at the
     * edge of the thread's reach would otherwise be a free door across two hundred blocks.
     */
    private fun swap(owner: ServerPlayer, puppet: LivingEntity, beyonder: Beyonder): Boolean {
        val messaging = AbilityServices.messaging
        val now = AbilityServices.scheduling.tick
        if (now < (swapReady[owner.uuid] ?: 0L)) {
            messaging.hint(owner, Component.literal("Нитки ще не натяглись знову"), Fizzle.NONE)
            return false
        }
        if (!beyonder.payUpkeep(SWAP_COST)) {
            messaging.hint(owner, Component.literal("Бракує духовності: потрібно $SWAP_COST"), Fizzle.EMPTY)
            return false
        }
        swapReady[owner.uuid] = now + SWAP_COOLDOWN_TICKS
        val level = owner.level()
        val mine = owner.position()
        val theirs = puppet.position()
        owner.teleportTo(level, theirs.x, theirs.y, theirs.z, emptySet(), owner.yRot, owner.xRot, false)
        puppet.teleportTo(mine.x, mine.y, mine.z)
        pull(level, puppet, owner)
        return true
    }

    /** A line said in the puppet's name, as if it spoke — the same chat line a possession says. */
    private fun speak(owner: ServerPlayer, puppet: LivingEntity, say: String): Boolean {
        val line = StringUtil.filterText(say).trim().take(MarionetteOrderPayload.MAX_SAY)
        if (line.isEmpty()) return false
        owner.level().server.playerList.broadcastSystemMessage(
            Component.translatable("chat.type.text", Component.literal(Marionettes.nameOf(puppet)), Component.literal(line)),
            false,
        )
        return true
    }

    private fun order(owner: ServerPlayer) {
        // Pointing at one of your own puppets picks it. The wheel walks the row; this reaches
        // straight for the one you can see, and it costs a single raycast — the free half of the
        // "choose it in the world" answer, sitting on top of the HUD row rather than replacing it.
        lookingAtOwn(owner)?.let { seen ->
            Marionettes.select(owner.uuid, seen.uuid)
            // The row shows which; the click comes from the puppet picked, for its owner alone.
            privateSound(owner, seen.position(), SoundEvents.TRIPWIRE_CLICK_ON, 0.6f, 1.8f)
            pushState(owner)
            return
        }

        val puppet = Marionettes.selected(owner.uuid) ?: return
        val beyonder = AbilityServices.beyonders.of(owner.uuid) ?: return
        if (owner.distanceToSqr(puppet) > Marionettes.controlRange(beyonder) * Marionettes.controlRange(beyonder)) {
            AbilityServices.messaging.hint(owner, Component.literal("Нитка не дістає до ${Marionettes.nameOf(puppet)}"), Fizzle.NONE)
            return
        }

        val order = when {
            owner.isShiftKeyDown -> MarionetteEntity.Order.Stand
            else -> aim(owner)
        }
        PuppetErrands.command(puppet, order)
        owner.level().playSound(
            null, owner.x, owner.y, owner.z, SoundEvents.TRIPWIRE_ATTACH, SoundSource.PLAYERS, 0.5f, 1.6f,
        )
        pushState(owner)
    }

    /** One of this Marionettist's own puppets under the crosshair, or `null`. */
    private fun lookingAtOwn(owner: ServerPlayer): LivingEntity? {
        val mine = Marionettes.of(owner.uuid)
        if (mine.isEmpty()) return null
        val hit = ProjectileUtil.getHitResultOnViewVector(
            owner,
            { candidate -> mine.any { it === candidate } },
            ORDER_REACH,
        )
        return (hit as? EntityHitResult)?.entity as? LivingEntity
    }

    /** What the Marionettist is pointing at, turned into a verb. */
    private fun aim(owner: ServerPlayer): MarionetteEntity.Order {
        val creature = ProjectileUtil.getHitResultOnViewVector(
            owner,
            { it !== owner && it is LivingEntity && it.isAlive && !Marionettes.isPuppet(it) },
            ORDER_REACH,
        )
        (creature as? EntityHitResult)?.entity?.let { return MarionetteEntity.Order.Attack(it.uuid) }

        val block = owner.pick(ORDER_REACH, 0f, false)
        if (block.type == net.minecraft.world.phys.HitResult.Type.BLOCK) {
            return MarionetteEntity.Order.GoTo(block.location)
        }
        return MarionetteEntity.Order.Follow
    }

    // ── What the client sees ────────────────────────────────────────────────────

    fun pushState(owner: ServerPlayer) {
        ModChannels.MARIONETTE_STATE.sendTo(owner, snapshot(owner))
    }

    private fun snapshot(owner: ServerPlayer): MarionetteStatePayload {
        val puppets = Marionettes.of(owner.uuid)
        if (puppets.isEmpty()) return MarionetteStatePayload.EMPTY

        val beyonder = AbilityServices.beyonders.of(owner.uuid)
        return MarionetteStatePayload(
            entries = puppets.map { puppet ->
                MarionetteStatePayload.Entry(
                    id = puppet.uuid,
                    name = Marionettes.nameOf(puppet),
                    health = puppet.health,
                    maxHealth = puppet.maxHealth,
                    order = when (PuppetErrands.orderOf(puppet)) {
                        is MarionetteEntity.Order.Stand -> MarionetteStatePayload.Order.STAND
                        is MarionetteEntity.Order.GoTo -> MarionetteStatePayload.Order.GOING
                        is MarionetteEntity.Order.Follow -> MarionetteStatePayload.Order.FOLLOWING
                        is MarionetteEntity.Order.Attack -> MarionetteStatePayload.Order.ATTACKING
                        is MarionetteEntity.Order.Guard -> MarionetteStatePayload.Order.GUARDING
                        is MarionetteEntity.Order.Assist -> MarionetteStatePayload.Order.ASSISTING
                        is MarionetteEntity.Order.Use -> MarionetteStatePayload.Order.USING
                    },
                    strandSeconds = Marionettes.strandSeconds(puppet),
                    distance = if (owner.level() === puppet.level()) owner.distanceTo(puppet).toInt() else -1,
                    entity = puppet.id,
                    type = BuiltInRegistries.ENTITY_TYPE.getKey(puppet.type).toString(),
                    face = (puppet as? MarionetteEntity)?.profile,
                    pathway = (puppet as? MarionetteEntity)?.capture?.pathway,
                    sequence = (puppet as? MarionetteEntity)?.capture?.sequence ?: -1,
                    equipment = SHOWN_SLOTS.map { puppet.getItemBySlot(it).copy() },
                    at = puppet.position(),
                )
            },
            selected = Marionettes.selected(owner.uuid)?.uuid,
            possessing = WornPuppets.wornBy(owner.uuid)?.uuid,
            limit = beyonder?.let(Marionettes::limitFor) ?: 0,
        )
    }

    internal fun reset() = swapReady.clear()

    /** How far an order can be pointed. Further than a hand reaches, and rightly: it is a gesture. */
    private const val ORDER_REACH = 64.0

    private val POSSESSION = AbilityIdentity.of("fool_marionette_possession")

    /** What the wheel draws a puppet holding and wearing — the order of [MarionetteStatePayload.Entry.equipment]. */
    private val SHOWN_SLOTS = listOf(
        EquipmentSlot.MAINHAND, EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET,
    )

    /** Swapping places: its price and the breath between two swaps. */
    private const val SWAP_COST = 40
    private const val SWAP_COOLDOWN_TICKS = 10L * TICKS_PER_SECOND
}
