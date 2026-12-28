package me.vangoo.mysteries.pathways.tyrant.abilities

import me.vangoo.domain.services.SequenceScaler
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityContext
import me.vangoo.mysteries.ability.Fear
import me.vangoo.mysteries.ability.PermanentPassiveAbility
import me.vangoo.mysteries.ability.Ticking
import me.vangoo.mysteries.ability.context.on
import me.vangoo.mysteries.ability.grantAttribute
import me.vangoo.mysteries.ability.modifierId
import me.vangoo.mysteries.ability.revokeAttribute
import me.vangoo.mysteries.effect.EyeGlow
import me.vangoo.mysteries.effect.Eyes
import me.vangoo.mysteries.event.IncomingDamage
import me.vangoo.mysteries.event.MobTargeting
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.pathways.tyrant.Soaked
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentSyncPredicate
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.minecraft.core.Holder
import net.minecraft.network.chat.Component
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.server.level.ServerPlayer
import net.minecraft.tags.EntityTypeTags
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.ai.attributes.Attribute
import net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation
import net.minecraft.world.entity.ai.attributes.Attributes
import java.util.Locale

/**
 * Tyrant, from Seq. 9 (Sailor) up: **the Sailor's body**. One trait that grows with every Sequence, in place of a row of
 * potion icons: everything that is a number is an attribute, and how fast one swims or a boat goes is up to the client that
 * moves them (`Seafaring`), which is told of the body by [SEA].
 */
class SailorBody : PermanentPassiveAbility(AbilityIdentity.of("tyrant_physique")), Ticking {

    override val tickPeriodTicks: Int = PERIOD

    override val displayName: Component = Component.literal("Тіло моряка")

    override fun description(sequence: Sequence): Component = Component.literal(
        buildList {
            add("Море прийняло вас за свого: ви пливете, мов риба, і твердо стоїте в будь-який шторм.")
            add("▪ Здоров'я: +${short(health(sequence) / 2.0)} ❤")
            add("▪ Опір відкиданню: ${if (sequence.level <= 6) 50 else 25}%")
            add(when { sequence.level <= 5 -> "▪ Дихаєте водою"; sequence.level <= 7 -> "▪ Повітря під водою на пів години"; else -> "▪ Повітря під водою на 10 хвилин" })
            add("▪ Страх, Темрява й Нудота минають удвічі швидше")
            if (sequence.level <= 8) add("▪ Швидкість: +20%, шкода ударів: +${short(strength(sequence))}")
            if (sequence.level <= 7) add("▪ Під водою копаєте, як на суші, а човен із вами на борту йде в півтора раза швидше")
            if (sequence.level <= 6) add("▪ Бачите в темряві, падіння не ранить")
            if (sequence.level <= 5) add("▪ У воді ваші удари сильніші на 40%, а морські істоти не нападають першими")
        }.joinToString("\n"),
    )

    override fun onActivate(context: AbilityContext) {
        val player = context.caster
        val owner = player.uuid
        for ((attribute, amount) in numbers(context.sequence)) {
            player.grantAttribute(attribute, idOf(attribute), amount, if (attribute == Attributes.MOVEMENT_SPEED) Operation.ADD_MULTIPLIED_TOTAL else Operation.ADD_VALUE)
        }
        player.setAttached(SEA, context.sequence.level)
        Fear.steady += owner
        if (context.sequence.level > 5) return

        context.events.on<IncomingDamage> { damage ->
            val attacker = damage.attacker ?: return@on
            if (attacker.uuid == owner && attacker.isInWater) damage.scale(DEEP_BLOWS)
        }
        context.events.on<MobTargeting> { event ->
            if (event.target.uuid != owner || event.mob.lastHurtByMob?.uuid == owner) return@on
            if (event.mob.typeHolder().`is`(EntityTypeTags.AQUATIC) || event.mob.type == EntityTypes.DROWNED) event.deny()
        }
    }

    override fun onDeactivate(context: AbilityContext) {
        val player = context.caster
        for (attribute in TOUCHED) player.revokeAttribute(attribute, idOf(attribute))
        player.removeAttached(SEA)
        Fear.steady -= player.uuid
        if (player.getEffect(MobEffects.NIGHT_VISION)?.isInfiniteDuration == true) player.removeEffect(MobEffects.NIGHT_VISION)
        if (player.getAttached(Eyes.GLOW) == EyeGlow.SEA) Eyes.dim(player)
        if (player.health > player.maxHealth) player.health = player.maxHealth
    }

    override fun tick(context: AbilityContext) {
        val player = context.caster
        val level = context.sequence.level
        // As much again as the period itself: they run out twice as fast.
        for (dread in DREADS) Fear.hurry(player, dread, PERIOD)
        Soaked.nature(player)
        if (level <= 7) look(player)
        // The one thing here vanilla has no attribute for. Put back if milk took it.
        if (level <= 6 && !player.hasEffect(MobEffects.NIGHT_VISION)) player.addEffect(MobEffectInstance(MobEffects.NIGHT_VISION, -1, 0, true, false, false))
        if (level <= 5) player.airSupply = player.maxAirSupply
    }

    /** In dark water the eyes shine faintly; whoever else has lit them has the right of way. */
    private fun look(player: ServerPlayer) {
        val dark = player.isUnderWater && player.level().getMaxLocalRawBrightness(player.blockPosition()) < DARK
        val lit = player.getAttached(Eyes.GLOW)
        if (dark && lit == null) Eyes.light(player, EyeGlow.SEA) else if (!dark && lit == EyeGlow.SEA) Eyes.dim(player)
    }

    private fun numbers(sequence: Sequence): Map<Holder<Attribute>, Double> = buildMap {
        val level = sequence.level
        put(Attributes.MAX_HEALTH, health(sequence).toDouble())
        put(Attributes.KNOCKBACK_RESISTANCE, if (level <= 6) 0.5 else 0.25)
        // A breath is spent once in (1 + this) ticks: fifteen seconds become ten minutes, then half an hour.
        put(Attributes.OXYGEN_BONUS, if (level <= 7) 119.0 else 39.0)
        if (level <= 8) {
            put(Attributes.MOVEMENT_SPEED, 0.2)
            put(Attributes.ATTACK_DAMAGE, strength(sequence))
        }
        if (level <= 7) put(Attributes.SUBMERGED_MINING_SPEED, 0.8)
        // Until the wind underfoot comes to carry this (plan, 6.9).
        if (level <= 6) put(Attributes.FALL_DAMAGE_MULTIPLIER, -1.0)
    }

    private fun health(sequence: Sequence): Int = scale((12 - sequence.level.coerceAtLeast(5)) * 2, sequence, SequenceScaler.ScalingStrategy.MODERATE)

    private fun strength(sequence: Sequence): Double = 1 + 0.5 * (8 - sequence.level.coerceIn(5, 8))

    private fun short(value: Double) = "%.1f".format(Locale.ROOT, value).removeSuffix(".0")

    private fun idOf(attribute: Holder<Attribute>) = modifierId(identity.id, attribute.unwrapKey().orElseThrow().identifier().path)

    companion object {
        /** The Sequence of a body the sea knows. Synced to everybody: the wake behind it is for all to see. */
        val SEA: AttachmentType<Int> by lazy {
            AttachmentRegistry.create(modId("sea_body")) { it.syncWith(ByteBufCodecs.VAR_INT, AttachmentSyncPredicate.all()) }
        }

        /** The Sequence of [body]'s Sailor, or `null`. */
        fun of(body: Entity): Int? = body.getAttached(SEA)

        private const val PERIOD = 10
        private const val DARK = 8
        private const val DEEP_BLOWS = 1.4
        private val DREADS by lazy { listOf(MobEffects.DARKNESS, MobEffects.NAUSEA) }
        private val TOUCHED by lazy {
            listOf(
                Attributes.MAX_HEALTH, Attributes.KNOCKBACK_RESISTANCE, Attributes.OXYGEN_BONUS, Attributes.MOVEMENT_SPEED, Attributes.ATTACK_DAMAGE,
                Attributes.SUBMERGED_MINING_SPEED, Attributes.FALL_DAMAGE_MULTIPLIER,
            )
        }
    }
}
