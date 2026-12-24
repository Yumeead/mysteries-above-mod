package me.vangoo.mysteries.pathways.door.abilities

import me.vangoo.mysteries.effect.sound
import me.vangoo.mysteries.effect.later
import me.vangoo.mysteries.effect.lasting
import me.vangoo.mysteries.effect.trick
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.context.Scheduling
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Trick
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.AreaEffectCloud
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.projectile.arrow.AbstractArrow
import net.minecraft.world.entity.vehicle.VehicleEntity
import net.minecraft.world.level.block.ButtonBlock
import net.minecraft.world.level.block.LeverBlock
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.sin

/**
 * Door, Seq. 8 (Trickmaster): **Sleight of Hand**, and from Seq. 5 (Traveller) the **Invisible Hand** ([far]).
 *
 * Fingers nobody sees, five blocks long. They pull what lies about towards the Trickmaster, or push it away when the
 * Trickmaster crouches; they throw a lever, press a button, and they can take a whole cloud of poison or dragon's breath
 * by the edge and hurl it where the Trickmaster looks.
 *
 * A Traveller's reach a long way, and close on what is alive and on what flies. A body no bigger than a sheep comes to the
 * hand; a bigger one stays where it is, and it is the Traveller who is drawn to it. An arrow stops in the air between the
 * fingers and drops into the Traveller's own, or, if they crouch, flies where they look.
 *
 * They do not reach into anybody's hands or pockets: that is another pathway's trade.
 */
class SleightOfHand(private val far: Boolean = false) : ActiveAbility(AbilityIdentity.of("door_invisible_hand")) {

    private val reach = if (far) FAR_REACH else REACH

    override val displayName: Component = Component.literal(if (far) "Невидима рука" else "Спритні руки")

    override val spiritualityCost: Int = if (far) 20 else 10

    override fun cooldownSeconds(sequence: Sequence): Int = COOLDOWN_SECONDS

    override fun description(sequence: Sequence): Component = Component.literal(
        (if (far) "Невидима рука, що хапає за ${reach.toInt()} бл.\n" else "Невидимі пальці, що дістають на ${reach.toInt()} бл.\n") +
            (if (far) "▪ Стріла в польоті спиниться й упаде вам до рук, а якщо присісти, полетить туди, куди дивитесь\n" +
                "▪ Істота, не більша за вівцю, прилетить до вас. До більшої притягне вас самих\n" else "") +
            "▪ Предмет, вагонетка чи човен рушать до вас, а якщо присісти, то від вас\n" +
            "▪ Важіль і кнопка спрацюють здалеку\n" +
            "▪ Хмару зілля чи драконового подиху можна жбурнути туди, куди дивитесь, до ${HURL.toInt()} бл.\n" +
            "▪ З рук і кишень нічого не ${if (far) "візьме" else "візьмуть"}\n" +
            "▪ Відкат ${COOLDOWN_SECONDS} с",
    )

    override fun cast(context: CastContext): AbilityOutcome {
        if (far) arrow(context)?.let { return snatch(context, it) }
        val hit = context.caster.pick(reach, 1f, false) as? BlockHitResult
        val seized = seize(context)
        if (seized is ItemEntity) return drag(context, seized, ITEM_PULL)
        if (seized == null || seized !is LivingEntity) {
            if (hit != null && hit.type == HitResult.Type.BLOCK) press(context, hit)?.let { return it }
        }
        return when (seized) {
            is LivingEntity -> if (maxOf(seized.bbWidth, seized.bbHeight) <= SHEEP) drag(context, seized, VEHICLE_PULL) else swing(context, seized)
            is VehicleEntity -> drag(context, seized, VEHICLE_PULL)
            is AreaEffectCloud -> hurl(context, seized)
            else -> AbilityOutcome.failed("Пальцям немає за що взятись")
        }
    }

    /**
     * What the gaze rests on, forgivingly: things that lie about are small, and far off they are smaller still. An item before
     * a body, a body before a cart, a cart before a cloud.
     */
    private fun seize(context: CastContext): Entity? {
        val eye = context.eye
        val look = context.look
        if (far) context.targeting.lookingAt(reach)?.let { return it }
        return context.level.getEntitiesOfClass(Entity::class.java, AABB(eye, eye.add(look.scale(reach))).inflate(3.0)) {
            it is ItemEntity || (it is VehicleEntity && it !== context.caster.vehicle) || it is AreaEffectCloud
        }.filter { thing ->
            val off = thing.boundingBox.center.subtract(eye)
            val along = off.dot(look)
            val aside = off.subtract(look.scale(along)).length()
            val wide = maxOf(CLUMSY + along * CLUMSY_FAR, thing.bbWidth / 2.0)
            along > 0 && off.length() <= reach + wide && aside <= wide && context.caster.hasLineOfSight(thing)
        }.minWithOrNull(compareBy({ if (it is ItemEntity) 0 else if (it is VehicleEntity) 1 else 2 }, { it.distanceToSqr(eye) }))
    }

    // ── What flies ─────────────────────────────────────────────────────────────

    /** The nearest arrow in the air anywhere before the eyes: there is no time to aim at one. Not the Traveller's own. */
    private fun arrow(context: CastContext): AbstractArrow? {
        val eye = context.eye
        val look = context.look
        return context.level.getEntitiesOfClass(AbstractArrow::class.java, context.caster.boundingBox.inflate(reach)) {
            it.owner !== context.caster && it.deltaMovement.length() > IN_FLIGHT
        }.filter { arrow ->
            val off = arrow.position().subtract(eye)
            off.length() <= reach && (off.length() < POINT_BLANK || off.normalize().dot(look) >= BEFORE_THE_EYES) && context.caster.hasLineOfSight(arrow)
        }.minByOrNull { it.distanceToSqr(eye) }
    }

    /** The arrow stops dead and hangs in the fingers, and then it is the Traveller's to have or to send. */
    private fun snatch(context: CastContext, arrow: AbstractArrow): AbilityOutcome {
        val caster = context.caster
        val level = context.level
        val away = caster.isShiftKeyDown
        hang(context.scheduling, level, caster, arrow, if (away) context.look else context.eye.subtract(arrow.position())) {
            if (away) {
                send(level, caster, arrow, caster.lookAngle)
            } else if (arrow.pickup == AbstractArrow.Pickup.ALLOWED) {
                val item = ItemEntity(level, arrow.x, arrow.y, arrow.z, arrow.pickupItem, 0.0, 0.0, 0.0)
                item.setNoPickUpDelay()
                arrow.discard()
                level.addFreshEntity(item)
                reel(context, item, caster, NEAR_ENOUGH)
            }
        }
        return AbilityOutcome.Done()
    }

    /** The unseen fingers of [caster] close on [arrow] in the air and hold it a moment, about to go [way]; then [let] says where it goes. */
    internal fun hang(scheduling: Scheduling, level: ServerLevel, caster: LivingEntity, arrow: AbstractArrow, way: Vec3, let: () -> Unit) {
        fun still() {
            arrow.deltaMovement = Vec3.ZERO
            arrow.isNoGravity = true
            arrow.needsSync = true
        }
        still()
        grip(level, caster, arrow, arrow.position(), way, HANG_TICKS + 6)
        sound(level, arrow.position(), SoundEvents.ARROW_HIT_PLAYER, 0.5f, 0.6f)
        lasting(scheduling, HANG_TICKS, period = 1, end = {
            if (!arrow.isRemoved) {
                arrow.isNoGravity = false
                let()
            }
        }) {
            still()
            !arrow.isRemoved
        }
    }

    /** [arrow] flies again along [way], and it is [caster]'s now. */
    internal fun send(level: ServerLevel, caster: LivingEntity, arrow: AbstractArrow, way: Vec3) {
        arrow.owner = caster
        arrow.shoot(way.x, way.y, way.z, SENT_BACK, 0.4f)
        sound(level, arrow.position(), SoundEvents.ARROW_SHOOT, 0.8f, 1.2f)
    }

    // ── What moves, and who ────────────────────────────────────────────────────

    /** [body] is too big for the hand to bring: holding on to it, the hand brings its owner. Crouched, it pushes them off. */
    private fun swing(context: CastContext, body: LivingEntity): AbilityOutcome {
        val caster = context.caster
        val away = caster.isShiftKeyDown
        val way = body.position().subtract(caster.position())
        grip(context, body, body.boundingBox.center, way.scale(-1.0), if (away) GRIP_TICKS else CLOSE_TICKS + REEL_TICKS)
        later(context.scheduling, CLOSE_TICKS) {
            if (!caster.isAlive || caster.isRemoved || caster.level() !== context.level) return@later
            caster.stopRiding()
            if (!away) return@later reel(context, caster, body, body.bbWidth / 2.0 + ARMS_LENGTH)
            val off = horizontal(way).scale(-VEHICLE_PULL)
            caster.deltaMovement = Vec3(off.x, PUSHED_UP, off.z)
            caster.hurtMarked = true
        }
        return AbilityOutcome.Done()
    }

    /** Brings [moved] through the air to within [stop] blocks of [anchor], slowing as it comes. */
    private fun reel(context: CastContext, moved: Entity, anchor: Entity, stop: Double) {
        lasting(context.scheduling, REEL_TICKS, period = 1) {
            if (moved.isRemoved || anchor.isRemoved || moved.level() !== anchor.level()) return@lasting false
            if (moved is LivingEntity && Restraints.isRestrained(moved)) return@lasting false
            val goal = anchor.position().add(0.0, if (moved is ItemEntity) anchor.bbHeight * 0.4 else 0.1, 0.0)
            val way = goal.subtract(moved.position())
            val left = way.length() - stop
            // A player's own client moves them and hears of it late: they are stopped, not slowed.
            moved.deltaMovement = if (left <= 0) (if (moved is ServerPlayer) Vec3.ZERO else moved.deltaMovement.scale(0.3)) else way.normalize().scale((left * SLOWING).coerceIn(0.25, REEL_SPEED))
            moved.hurtMarked = true
            moved.needsSync = true
            moved.resetFallDistance()
            left > 0
        }
    }

    private fun drag(context: CastContext, thing: Entity, strength: Double): AbilityOutcome {
        val away = context.caster.isShiftKeyDown
        val way = context.origin.add(0.0, 0.6, 0.0).subtract(thing.position()).scale(if (away) -1.0 else 1.0)
        // Too far for one tug: the hand keeps hold and brings it.
        val brought = !away && far && way.length() > REACH
        grip(context, thing, thing.boundingBox.center, way, if (brought) CLOSE_TICKS + REEL_TICKS else GRIP_TICKS)
        later(context.scheduling, CLOSE_TICKS) {
            if (thing.isRemoved) return@later
            if (thing is ItemEntity) thing.setNoPickUpDelay()
            if (brought) return@later reel(context, thing, context.caster, NEAR_ENOUGH)
            val flat = horizontal(way).scale(strength * if (away) 0.55 else (way.horizontalDistance() / REACH).coerceIn(0.25, 1.0))
            thing.deltaMovement = Vec3(flat.x, if (thing is ItemEntity) ITEM_LIFT + way.y.coerceAtLeast(0.0) * 0.12 else thing.deltaMovement.y, flat.z)
            thing.hurtMarked = true
            thing.needsSync = true
        }
        return AbilityOutcome.Done()
    }

    private fun press(context: CastContext, hit: BlockHitResult): AbilityOutcome? {
        val level = context.level
        val pos = hit.blockPos
        val block = level.getBlockState(pos).block
        if (block !is LeverBlock && block !is ButtonBlock) return null
        if (!level.mayInteract(context.caster, pos)) return AbilityOutcome.failed("Тут чужа рука не слухається")
        grip(context, null, level.getBlockState(pos).getShape(level, pos).bounds().center.add(Vec3.atLowerCornerOf(pos)), context.look)
        later(context.scheduling, CLOSE_TICKS) {
            val state = level.getBlockState(pos)
            when (val now = state.block) {
                is LeverBlock -> now.pull(state, level, pos, context.caster)
                is ButtonBlock -> if (!state.getValue(ButtonBlock.POWERED)) now.press(state, level, pos, context.caster)
            }
        }
        return AbilityOutcome.Done()
    }

    private fun hurl(context: CastContext, cloud: AreaEffectCloud): AbilityOutcome {
        val start = cloud.position()
        val end = context.caster.pick(HURL, 1f, false).location
        grip(context, cloud, start.add(0.0, 0.4, 0.0), end.subtract(start))
        later(context.scheduling, CLOSE_TICKS) {
            context.level.playSound(null, start.x, start.y, start.z, SoundEvents.BREEZE_WHIRL, SoundSource.PLAYERS, 0.8f, 0.7f)
            lasting(context.scheduling, HURL_TICKS, period = 1) { age ->
                val t = age.toDouble() / HURL_TICKS
                val at = start.lerp(end, t)
                cloud.setPos(at.x, at.y + sin(t * PI) * HURL_ARC, at.z)
                // Vanilla never tells clients that a cloud has moved: it does not expect one to.
                cloud.needsSync = true
                !cloud.isRemoved
            }
        }
        return AbilityOutcome.Done()
    }

    private fun grip(context: CastContext, thing: Entity?, at: Vec3, way: Vec3, ticks: Int = GRIP_TICKS) =
        grip(context.level, context.caster, thing, at, way, ticks)

    private fun grip(level: ServerLevel, caster: LivingEntity, thing: Entity?, at: Vec3, way: Vec3, ticks: Int) {
        if (far) trick(level, Trick(Trick.Kind.REACH, at, entity = caster.id, ticks = CLOSE_TICKS + 5))
        trick(level, Trick(Trick.Kind.HAND, at, way.normalize(), thing?.id ?: -1, ticks))
        level.playSound(null, at.x, at.y, at.z, SoundEvents.ARMOR_EQUIP_LEATHER.value(), SoundSource.PLAYERS, 0.5f, 1.5f)
        if (far) sound(level, caster.position(), SoundEvents.BREEZE_WHIRL, 0.25f, 1.8f)
    }

    companion object {
        private const val COOLDOWN_SECONDS = 2
        private const val REACH = 5.0
        private const val FAR_REACH = 24.0
        private const val HURL = 15.0
        /** How far off the gaze a thing may lie and still be meant. */
        private const val CLUMSY = 0.6
        private const val CLUMSY_FAR = 0.04

        /** The tallest and widest body the hand can bring: a sheep's own height. */
        private const val SHEEP = 1.3f

        /** An arrow slower than this lies or sticks; one nearer than this is caught wherever one looks; else within some 25° of the gaze. */
        private const val IN_FLIGHT = 0.3
        private const val POINT_BLANK = 4.0
        private const val BEFORE_THE_EYES = 0.9
        private const val HANG_TICKS = 10
        private const val SENT_BACK = 2.6f

        private const val REEL_TICKS = 34
        private const val REEL_SPEED = 1.1
        private const val SLOWING = 0.25
        private const val NEAR_ENOUGH = 1.4
        private const val ARMS_LENGTH = 2.0
        private const val PUSHED_UP = 0.42
        /** The fingers close first, and only then does it move. */
        private const val CLOSE_TICKS = 4
        private const val GRIP_TICKS = 16
        private const val ITEM_PULL = 0.62
        private const val ITEM_LIFT = 0.2
        private const val VEHICLE_PULL = 0.8
        private const val HURL_TICKS = 12
        private const val HURL_ARC = 1.2
    }
}
