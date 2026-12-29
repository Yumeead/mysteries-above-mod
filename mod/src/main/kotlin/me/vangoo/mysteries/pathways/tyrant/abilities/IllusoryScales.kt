package me.vangoo.mysteries.pathways.tyrant.abilities

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityContext
import me.vangoo.mysteries.ability.PermanentPassiveAbility
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.Ticking
import me.vangoo.mysteries.ability.context.on
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.event.IncomingDamage
import me.vangoo.mysteries.net.payload.TyrantShape
import me.vangoo.mysteries.pathways.tyrant.tell
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundSource
import net.minecraft.tags.DamageTypeTags
import net.minecraft.world.damagesource.CombatRules
import net.minecraft.world.damagesource.DamageTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.projectile.FishingHook
import net.minecraft.world.phys.Vec3
import kotlin.math.roundToInt

/**
 * Tyrant, from Seq. 9 (Sailor) up: **Illusory Scales** under the skin, harder with every Sequence and at their best in water.
 *
 * They come up only where a blow lands, and only for that moment. A Sailor is as hard to get hold of as a fish: bonds one
 * could open ([Restraints.slippery]) keep them half as long, and a fishing hook slides off. At Seq. 5 the scales take one
 * crushing blow upon themselves and crack; how long they grow back is the cooldown of this trait.
 */
class IllusoryScales : PermanentPassiveAbility(AbilityIdentity.of("tyrant_illusory_scales")), Ticking {

    override val tickPeriodTicks: Int = 4

    override val displayName: Component = Component.literal("Ілюзорна луска")

    override fun description(sequence: Sequence): Component = Component.literal(
        "Під шкірою ховається риб'яча луска й підіймається назустріч удару.\n" +
            "▪ Шкода від ударів: -${percent(onLand(sequence))}%, у воді -${percent(inWater(sequence))}%\n" +
            "▪ Пута й ланцюги тримають удвічі менше, рибальський гачок зісковзує" +
            if (sequence.level <= 5) "\n▪ Удар, що забрав би третину здоров'я, луска ділить навпіл і тріскає. Наростає ${REGROW_SECONDS} с" else "",
    )

    override fun onActivate(context: AbilityContext) {
        val owner = context.caster.uuid
        val sequence = context.sequence
        val cooldowns = context.cooldowns
        Restraints.slippery += owner

        context.events.on<IncomingDamage> { damage ->
            val victim = damage.victim as? ServerPlayer ?: return@on
            if (victim.uuid != owner || damage.isCancelled || damage.amount <= 0f || fromWithin(damage)) return@on
            damage.scale(1 - share(victim, sequence))
            val cracks = sequence.level <= 5 && !cooldowns.isOnCooldown(owner, identity) && felt(victim, damage) > victim.maxHealth * CRUSHING
            if (cracks) {
                damage.scale(0.5)
                cooldowns.set(owner, identity, REGROW_SECONDS)
            }
            // Vanilla is about to throw this blow away: there is nothing for the scales to answer.
            if (!cracks && victim.invulnerableTime > 10) return@on
            rise(victim, damage, cracks)
        }
    }

    override fun onDeactivate(context: AbilityContext) {
        Restraints.slippery -= context.caster.uuid
    }

    override fun tick(context: AbilityContext) {
        val player = context.caster
        for (hook in context.level.getEntitiesOfClass(FishingHook::class.java, player.boundingBox.inflate(1.0)) { it.hookedIn === player }) {
            hook.discard()
            context.level.playSound(null, player.x, player.y + 1, player.z, ModSounds.SCALES, SoundSource.PLAYERS, 0.5f, 1.3f)
        }
    }

    /** What of it would come through the armour. */
    private fun felt(victim: LivingEntity, damage: IncomingDamage): Float =
        if (damage.source.`is`(DamageTypeTags.BYPASSES_ARMOR)) damage.amount
        else CombatRules.getDamageAfterAbsorb(victim, damage.amount, damage.source, victim.armorValue.toFloat(), victim.getAttributeValue(Attributes.ARMOR_TOUGHNESS).toFloat())

    private fun percent(share: Double): Int = (share * 100).roundToInt()

    internal companion object {
        /** At Seq. 9 and at Seq. 5. */
        private val LAND = 0.08 to 0.20
        private val WATER = 0.20 to 0.45
        private const val CRUSHING = 1 / 3f
        private const val REGROW_SECONDS = 45

        /** The scales come up on [victim] where [damage] struck; [cracks]: and fly apart. */
        fun rise(victim: LivingEntity, damage: IncomingDamage, cracks: Boolean) {
            tell(victim, TyrantShape.Scales(victim.id, place(victim, damage), cracks))
            victim.level().playSound(null, victim.x, victim.y + 1, victim.z, if (cracks) ModSounds.SCALES_CRACK else ModSounds.SCALES, SoundSource.PLAYERS, if (cracks) 1.2f else 0.6f, 0.9f + victim.random.nextFloat() * 0.2f)
        }

        /** The share of a blow they take from a body of [sequence]. */
        fun share(body: LivingEntity, sequence: Sequence): Double = if (body.isInWater) inWater(sequence) else onLand(sequence)

        /** What strikes from inside, or is no blow at all, finds no scales in its way. */
        fun fromWithin(damage: IncomingDamage): Boolean {
            val source = damage.source
            return source.`is`(DamageTypeTags.BYPASSES_INVULNERABILITY) || source.`is`(DamageTypes.STARVE) || source.`is`(DamageTypes.DROWN) || source.`is`(DamageTypes.WITHER) ||
                source.`is`(DamageTypes.MAGIC) && damage.attacker == null
        }

        /** Where on the body it struck, from between the feet: where the line of the blow enters it. */
        private fun place(victim: LivingEntity, damage: IncomingDamage): Vec3 {
            val box = victim.boundingBox
            val direct = damage.directCause
            val from = when {
                direct is LivingEntity -> direct.eyePosition
                direct != null -> direct.position().subtract(direct.deltaMovement.scale(2.0))
                else -> damage.source.sourcePosition ?: return Vec3(0.0, victim.bbHeight * 0.65, 0.2)
            }
            // One looks at the head and strikes at the breast; an arrow goes where it flies.
            val aim = if (direct is LivingEntity) from.add(direct.lookAngle.scale(5.0)) else direct?.let { from.add(it.deltaMovement.scale(4.0)) } ?: box.center
            val spot = box.clip(from, aim).or { box.clip(from, Vec3(victim.x, victim.y + victim.bbHeight * 0.7, victim.z)) }.orElse(box.center)
            val place = spot.subtract(victim.position())
            return if (direct is LivingEntity) Vec3(place.x, place.y.coerceAtMost(victim.bbHeight * 0.72), place.z) else place
        }

        private fun onLand(sequence: Sequence): Double = LAND.first + (LAND.second - LAND.first) * growth(sequence)
        private fun inWater(sequence: Sequence): Double = WATER.first + (WATER.second - WATER.first) * growth(sequence)
        private fun growth(sequence: Sequence): Double = (9 - sequence.level.coerceAtLeast(5)) / 4.0
    }
}
