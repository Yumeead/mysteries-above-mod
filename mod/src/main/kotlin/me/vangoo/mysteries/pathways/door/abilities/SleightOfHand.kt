package me.vangoo.mysteries.pathways.door.abilities

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Trick
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.AreaEffectCloud
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.item.ItemEntity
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
 * Door, Seq. 8 (Trickmaster): **Sleight of Hand**.
 *
 * Fingers nobody sees, five blocks long. They pull what lies about towards the Trickmaster, or push it away when the
 * Trickmaster crouches; they throw a lever, press a button, and they can take a whole cloud of poison or dragon's breath
 * by the edge and hurl it where the Trickmaster looks.
 *
 * They do not reach into anybody's hands or pockets: that is another pathway's trade.
 */
class SleightOfHand : ActiveAbility(AbilityIdentity.of("door_invisible_hand")) {

    override val displayName: Component = Component.literal("Спритні руки")

    override val spiritualityCost: Int = 10

    override fun cooldownSeconds(sequence: Sequence): Int = COOLDOWN_SECONDS

    override fun description(sequence: Sequence): Component = Component.literal(
        "Невидимі пальці, що дістають на ${REACH.toInt()} бл.\n" +
            "▪ Предмет, вагонетка чи човен рушать до вас, а якщо присісти, то від вас\n" +
            "▪ Важіль і кнопка спрацюють здалеку\n" +
            "▪ Хмару зілля чи драконового подиху можна жбурнути туди, куди дивитесь, до ${HURL.toInt()} бл.\n" +
            "▪ З рук і кишень нічого не візьмуть\n" +
            "▪ Відкат ${COOLDOWN_SECONDS} с",
    )

    override fun cast(context: CastContext): AbilityOutcome {
        val hit = context.caster.pick(REACH, 1f, false) as? BlockHitResult
        val seized = seize(context)
        if (seized is ItemEntity) return drag(context, seized, ITEM_PULL)
        if (hit != null && hit.type == HitResult.Type.BLOCK) press(context, hit)?.let { return it }
        return when (seized) {
            is VehicleEntity -> drag(context, seized, VEHICLE_PULL)
            is AreaEffectCloud -> hurl(context, seized)
            else -> AbilityOutcome.failed("Пальцям немає за що взятись")
        }
    }

    /** What the gaze rests on, forgivingly: things that lie about are small. An item before a cart, a cart before a cloud. */
    private fun seize(context: CastContext): Entity? {
        val eye = context.eye
        val look = context.look
        return context.level.getEntitiesOfClass(Entity::class.java, AABB(eye, eye.add(look.scale(REACH))).inflate(3.0)) {
            it is ItemEntity || (it is VehicleEntity && it !== context.caster.vehicle) || it is AreaEffectCloud
        }.filter { thing ->
            val off = thing.boundingBox.center.subtract(eye)
            val along = off.dot(look)
            val aside = off.subtract(look.scale(along)).length()
            val wide = maxOf(CLUMSY, thing.bbWidth / 2.0)
            along > 0 && off.length() <= REACH + wide && aside <= wide && context.caster.hasLineOfSight(thing)
        }.minWithOrNull(compareBy({ if (it is ItemEntity) 0 else if (it is VehicleEntity) 1 else 2 }, { it.distanceToSqr(eye) }))
    }

    private fun drag(context: CastContext, thing: Entity, strength: Double): AbilityOutcome {
        val away = context.caster.isShiftKeyDown
        val way = context.origin.add(0.0, 0.6, 0.0).subtract(thing.position()).scale(if (away) -1.0 else 1.0)
        grip(context, thing, thing.boundingBox.center, way)
        later(context.scheduling, CLOSE_TICKS) {
            if (thing.isRemoved) return@later
            val flat = horizontal(way).scale(strength * if (away) 0.55 else (way.horizontalDistance() / REACH).coerceIn(0.25, 1.0))
            thing.deltaMovement = Vec3(flat.x, if (thing is ItemEntity) ITEM_LIFT + way.y.coerceAtLeast(0.0) * 0.12 else thing.deltaMovement.y, flat.z)
            thing.hurtMarked = true
            thing.needsSync = true
            if (thing is ItemEntity) thing.setNoPickUpDelay()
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

    private fun grip(context: CastContext, thing: Entity?, at: Vec3, way: Vec3) {
        trick(context.level, Trick(Trick.Kind.HAND, at, way.normalize(), thing?.id ?: -1, GRIP_TICKS))
        context.level.playSound(null, at.x, at.y, at.z, SoundEvents.ARMOR_EQUIP_LEATHER.value(), SoundSource.PLAYERS, 0.5f, 1.5f)
    }

    companion object {
        private const val COOLDOWN_SECONDS = 2
        private const val REACH = 5.0
        private const val HURL = 15.0
        /** How far off the gaze a thing may lie and still be meant. */
        private const val CLUMSY = 0.6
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
