package me.vangoo.mysteries.pathways.tyrant.abilities

import me.vangoo.domain.services.SequenceScaler
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.event.EvidenceLog
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.TyrantShape
import me.vangoo.mysteries.pathways.common.quench
import me.vangoo.mysteries.pathways.tyrant.Anger
import me.vangoo.mysteries.pathways.tyrant.Soaked
import me.vangoo.mysteries.pathways.whitetower.Scenes
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundSource
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3

/**
 * Tyrant, from Seq. 7 (Seafarer) up: **Living water**. It climbs a body from the feet to the head and runs off, and takes with
 * it fire, poison and one more ill of the body; what is left mends for a while. On a wet body it holds half as long again.
 *
 * Whoever is well and looks at the ground or a wall close by washes *that*: fire goes out, and so do the traces of what was done
 * there. A Detective will find the place wet, and nothing more ([Scenes.wash], [EvidenceLog.wash]).
 */
class RestorativeWater : ActiveAbility(AbilityIdentity.of("tyrant_restorative_water")) {

    override val displayName: Component = Component.literal("Жива вода")

    override val spiritualityCost: Int = 35

    override fun cooldownSeconds(sequence: Sequence): Int = COOLDOWN_SECONDS

    override fun description(sequence: Sequence): Component = Component.literal(
        "Вода здіймається тілом від ніг до голови й загоює: союзника, на якого дивитесь, або вас.\n" +
            "▪ Відновлює здоров'я ${ticks(sequence) / TICKS_PER_SECOND} с, на мокрому тілі в півтора раза довше\n" +
            "▪ Збиває вогонь, змиває отруту й ще один тілесний шкідливий ефект\n" +
            "▪ Ви здорові й дивитесь на землю чи стіну до ${WASHES.toInt()} бл.: змиває довкола вогонь і сліди, Детектив побачить лише мокре\n" +
            "▪ Дальність ${RANGE.toInt()} бл., відкат $COOLDOWN_SECONDS с",
    )

    override fun cast(context: CastContext): AbilityOutcome {
        Anger.unsteady(context.caster)?.let { return it }
        val caster = context.caster
        val ally = context.targeting.playerLookingAt(RANGE)
        if (ally == null && !needs(caster)) {
            val eye = caster.eyePosition
            val hit = context.level.clip(ClipContext(eye, eye.add(context.look.scale(WASHES)), ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, caster))
            if (hit.type != HitResult.Type.MISS) return wash(context, hit)
        }
        return heal(context, ally ?: caster)
    }

    private fun needs(body: LivingEntity): Boolean = body.health < body.maxHealth || body.isOnFire || body.hasEffect(MobEffects.POISON) || ILLS.any(body::hasEffect)

    private fun heal(context: CastContext, body: LivingEntity): AbilityOutcome {
        val ticks = ticks(context.sequence).let { if (Soaked.isWet(body)) it * 3 / 2 else it }
        body.clearFire()
        ModChannels.WORLD_EFFECT.sendTo(PlayerLookup.tracking(body) + context.caster + listOfNotNull(body as? net.minecraft.server.level.ServerPlayer), TyrantShape.Stream(body.id, ticks))
        body.level().playSound(null, body.x, body.y + 1, body.z, ModSounds.LIVING_WATER, SoundSource.PLAYERS, 1f, 1f)
        // It does its work when it has come up to the head.
        context.scheduling.after(TyrantShape.Stream.CLIMB) {
            if (!body.isAlive || body.isRemoved) return@after
            Soaked.soak(body)
            body.removeEffect(MobEffects.POISON)
            ILLS.firstOrNull(body::hasEffect)?.let(body::removeEffect)
            body.addEffect(MobEffectInstance(MobEffects.REGENERATION, ticks, 1, false, false, true))
        }
        return AbilityOutcome.Done()
    }

    private fun wash(context: CastContext, hit: BlockHitResult): AbilityOutcome {
        val level = context.level
        val at = hit.location
        val reach = TyrantShape.Wash.RADIUS
        ModChannels.WORLD_EFFECT.sendTo(PlayerLookup.tracking(context.caster) + context.caster, TyrantShape.Wash(at, hit.direction.unitVec3, old = false))
        level.playSound(null, at.x, at.y, at.z, ModSounds.LIVING_WATER, SoundSource.PLAYERS, 1f, 0.8f)
        context.scheduling.after(SPREADS) {
            for (pos in BlockPos.betweenClosed(BlockPos.containing(at.add(-reach, -reach, -reach)), BlockPos.containing(at.add(reach, reach, reach))))
                if (Vec3.atCenterOf(pos).distanceToSqr(at) <= reach * reach) quench(level, pos)
            EvidenceLog.wash(BlockPos.containing(at), reach)
            Scenes.wash(level, at, reach)
        }
        return AbilityOutcome.Done()
    }

    private fun ticks(sequence: Sequence): Int = scale(80, sequence, SequenceScaler.ScalingStrategy.MODERATE)

    private companion object {
        const val RANGE = 20.0
        const val WASHES = 4.0
        const val COOLDOWN_SECONDS = 20
        const val SPREADS = 8

        /** The ills of the body that water carries off, the worst of them first; those of the mind are not for it. */
        val ILLS by lazy { listOf(MobEffects.WITHER, MobEffects.BLINDNESS, MobEffects.WEAKNESS, MobEffects.SLOWNESS, MobEffects.MINING_FATIGUE, MobEffects.NAUSEA, MobEffects.HUNGER) }
    }
}
