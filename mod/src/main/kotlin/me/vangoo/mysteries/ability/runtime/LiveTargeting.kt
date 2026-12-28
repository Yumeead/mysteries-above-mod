package me.vangoo.mysteries.ability.runtime

import me.vangoo.mysteries.ability.SelectiveVisibility
import me.vangoo.mysteries.ability.context.Targeting
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Pose
import net.minecraft.world.entity.projectile.ProjectileUtil
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.EntityHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import kotlin.math.cos
import kotlin.math.sin

/** Picking targets around a specific caster. */
internal class LiveTargeting(private val caster: ServerPlayer) : Targeting {

    override fun livingNear(radius: Double): List<LivingEntity> =
        caster.level()
            .getEntitiesOfClass(LivingEntity::class.java, caster.boundingBox.inflate(radius), ::isViableTarget)
            .sortedBy { it.distanceToSqr(caster) }

    override fun playersNear(radius: Double): List<ServerPlayer> =
        livingNear(radius).filterIsInstance<ServerPlayer>()

    override fun lookingAt(maxRange: Double): LivingEntity? {
        val hit = ProjectileUtil.getHitResultOnViewVector(caster, ::isViableTarget, maxRange)
        return sleeperBefore(hit.location) ?: (hit as? EntityHitResult)?.entity as? LivingEntity
    }

    /**
     * The sleeper the gaze meets before [end]. To vanilla whoever sleeps is a box of a fifth of a block at the pillow, which
     * no gaze finds; here it is the whole of the body as it is drawn, in a bed or on the bare ground.
     */
    private fun sleeperBefore(end: Vec3): LivingEntity? {
        val eye = caster.eyePosition
        return caster.level().getEntitiesOfClass(LivingEntity::class.java, AABB(eye, end).inflate(LONG)) { it.isSleeping && isViableTarget(it) }
            .mapNotNull { body -> lying(body).mapNotNull { if (it.contains(eye)) 0.0 else it.clip(eye, end).orElse(null)?.distanceToSqr(eye) }.minOrNull()?.let { body to it } }
            .minByOrNull { it.second }?.first
    }

    /** From the feet to the head of a lying [body]. In a bed it is the head that is where the body is, without one the feet. */
    private fun lying(body: LivingEntity): List<AABB> {
        val tall = body.getDimensions(Pose.STANDING).height().toDouble()
        val yaw = Math.toRadians(body.yBodyRot.toDouble())
        val bed = body.bedOrientation
        val along = bed?.unitVec3 ?: Vec3(-cos(yaw), 0.0, sin(yaw))
        val feet = if (bed == null) body.position() else body.position().subtract(along.scale(body.getEyeHeight(Pose.STANDING) - 0.1))
        return (0..PARTS).map { AABB.ofSize(feet.add(along.scale(tall * it / PARTS)).add(0.0, 0.2, 0.0), WIDE, 0.4, WIDE) }
    }

    override fun blockLookingAt(maxRange: Double): BlockPos? =
        (caster.pick(maxRange, 1.0f, false) as? BlockHitResult)?.takeIf { it.type == HitResult.Type.BLOCK }?.blockPos

    /** The caster is never their own target; spectators, corpses and those in the caster's blind spot are not either. */
    private fun isViableTarget(entity: Entity): Boolean =
        entity !== caster &&
            entity is LivingEntity &&
            entity.isAlive &&
            !(entity is ServerPlayer && entity.isSpectator) &&
            !SelectiveVisibility.inBlindSpot(entity, AbilityServices.beyonders.of(caster.uuid)?.sequence?.level ?: MORTAL)

    private companion object {
        const val MORTAL = 10
        const val PARTS = 4
        /** A little over the body: which way it lies on bare ground the client works out by itself, and not quite the same. */
        const val WIDE = 0.9
        /** Farther than this from where it is no part of a sleeper lies. */
        const val LONG = 3.0
    }
}
