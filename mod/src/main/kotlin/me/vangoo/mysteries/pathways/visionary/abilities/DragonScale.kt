package me.vangoo.mysteries.pathways.visionary.abilities

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityContext
import me.vangoo.mysteries.ability.PermanentPassiveAbility
import me.vangoo.mysteries.ability.context.on
import me.vangoo.mysteries.effect.mindScales
import me.vangoo.mysteries.event.IncomingDamage
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Mind
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.tags.DamageTypeTags
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Visionary, Seq. 6 (Hypnotist): **Dragon Scale** — a trait, no button (Visionary plan, §6.13).
 *
 * The Hypnotist's skin takes on the scale of the Mental Dragon, grey-white with intricate glyphs, and a blow of the body
 * glances off it: a physical blow (not magic, not fire, not a fall) does a third less, for a little spirituality each.
 * With none left, the scale does not come. Where the blow struck, a patch of scale spreads over four ticks and slides back
 * within a second, for everyone to see: it is the body, not a head.
 */
class DragonScale : PermanentPassiveAbility(AbilityIdentity.of("visionary_dragon_scale")) {

    override val displayName: Component = Component.literal("Луска дракона")

    override fun description(sequence: Sequence): Component = Component.literal(
        "Від удару шкіра вкривається сіро-білою лускою Ментального дракона, і удар слабшає.\n" +
            "▪ Фізична шкода менша на ${(ABSORBED * 100).roundToInt()} %; магія, вогонь і падіння проходять\n" +
            "▪ Кожен поглинутий удар коштує $COST духовності; без неї луска не з'являється",
    )

    override fun onActivate(context: AbilityContext) {
        val ownerId = context.caster.uuid
        val beyonders = context.beyonders
        context.events.on<IncomingDamage> { damage ->
            val victim = damage.victim
            if (victim.uuid != ownerId || !physical(damage)) return@on
            if (beyonders.of(ownerId)?.payUpkeep(COST) != true) return@on
            damage.scale(1.0 - ABSORBED)
            val from = damage.directCause?.position() ?: damage.attacker?.position() ?: return@on
            mindScales(victim.level() as? ServerLevel ?: return@on, victim, sideOf(victim, from))
        }
    }

    /** A blow of the body: what armour stops, and neither fire nor a blast of it. */
    private fun physical(damage: IncomingDamage): Boolean =
        !damage.source.`is`(DamageTypeTags.BYPASSES_ARMOR) && !damage.source.`is`(DamageTypeTags.IS_FIRE)

    /** Which side of [body] faces [from]. */
    private fun sideOf(body: LivingEntity, from: Vec3): Mind.Side {
        val toward = from.subtract(body.position())
        val facing = Vec3.directionFromRotation(0f, body.yBodyRot)
        val ahead = toward.x * facing.x + toward.z * facing.z
        // The body's left, as it faces: vanilla's yaw turns clockwise seen from above.
        val left = toward.x * facing.z - toward.z * facing.x
        return when {
            abs(ahead) >= abs(left) -> if (ahead >= 0) Mind.Side.FRONT else Mind.Side.BACK
            else -> if (left >= 0) Mind.Side.LEFT else Mind.Side.RIGHT
        }
    }

    private companion object {
        const val ABSORBED = 0.3
        const val COST = 2
    }
}
