package me.vangoo.mysteries.pathways.tyrant

import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.lasting
import me.vangoo.mysteries.effect.sound
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.TyrantShape
import me.vangoo.mysteries.pathways.common.quench
import me.vangoo.mysteries.pathways.door.Veils
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.tags.BlockTags
import net.minecraft.world.entity.AreaEffectCloud
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.ExperienceOrb
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.entity.projectile.arrow.AbstractArrow
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.block.AbstractCandleBlock
import net.minecraft.world.level.block.CampfireBlock
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.UUID

/** Air drawn in and let go (the Wind-Blessed's Squall), and the wind that brings a thing to the hand (the Call). */
internal object Squall {

    /**
     * First whatever is light is drawn to [caster]; then the air goes out of them in a ring ([TyrantShape.Squall.front]) and throws
     * back whoever it reaches, unless a wall stands between. Arrows in it turn round and are their caster's from then on.
     */
    fun breathe(caster: ServerPlayer, harm: Float) {
        val level = caster.level()
        val owner = caster.uuid
        ModChannels.WORLD_EFFECT.sendTo(PlayerLookup.tracking(caster) + caster, TyrantShape.Squall(caster.id))
        sound(level, caster.position(), ModSounds.WIND_BREATH, 1f, 1f)
        var heart = Vec3.ZERO
        var was = 0.0
        val met = HashSet<UUID>()
        var flames = emptyList<BlockPos>()
        lasting(AbilityServices.scheduling, TyrantShape.Squall.IN + TyrantShape.Squall.OUT, 1) { age ->
            val by = AbilityServices.playerOf(owner)?.takeIf { it.level() === level && it.isAlive } ?: return@lasting false
            if (age < TyrantShape.Squall.IN) {
                for (thing in level.getEntitiesOfClass(Entity::class.java, by.boundingBox.inflate(DRAWS)) { it is ItemEntity || it is ExperienceOrb || it is LivingEntity && it !== by && it.bbWidth < SMALL && !it.isSpectator }) {
                    val toward = by.position().add(0.0, 0.6, 0.0).subtract(thing.position())
                    if (toward.length() < 1.2) continue
                    thing.deltaMovement = thing.deltaMovement.scale(0.7).add(toward.normalize().scale(0.09)).add(0.0, if (thing.onGround()) 0.05 else 0.03, 0.0)
                    thing.hurtMarked = true
                }
                return@lasting true
            }
            if (age == TyrantShape.Squall.IN) {
                heart = by.position().add(0.0, 1.0, 0.0)
                sound(level, heart, ModSounds.SQUALL, 1.3f, 1f)
                Veils.scatterRound(level, heart, TyrantShape.Squall.REACH)
                val foot = BlockPos.containing(heart)
                val far = TyrantShape.Squall.REACH.toInt()
                flames = BlockPos.betweenClosedStream(foot.offset(-far, -3, -far), foot.offset(far, 4, far)).filter { pos -> level.getBlockState(pos).let { it.`is`(BlockTags.FIRE) || it.block is AbstractCandleBlock || it.block is CampfireBlock } }.map { it.immutable() }.toList()
            }
            val front = TyrantShape.Squall.front(age - TyrantShape.Squall.IN + 1.0)
            for (body in level.getEntities(by, AABB.ofSize(heart, front * 2 + 1, HIGH * 2, front * 2 + 1)) { !it.isSpectator && it.isAlive && it.boundingBox.center.distanceTo(heart) <= front + 0.5 }) meet(level, by, body, heart, met, harm)
            for (pos in flames) if (Vec3.atCenterOf(pos).distanceTo(heart).let { it > was && it <= front }) quench(level, pos)
            was = front
            true
        }
    }

    private fun meet(level: ServerLevel, by: ServerPlayer, body: Entity, heart: Vec3, met: MutableSet<UUID>, harm: Float) {
        val at = body.boundingBox.center
        val out = at.subtract(heart).let { if (it.lengthSqr() < 1e-4) by.lookAngle else it.normalize() }
        if (body is Projectile) {
            // Every one that comes in while the ring is there, not only once: and one that already goes away is only hurried.
            if (body is AbstractArrow && body.deltaMovement.lengthSqr() < 0.01 || !met.add(body.uuid)) return
            val speed = body.deltaMovement.length().coerceAtLeast(0.6)
            body.owner = by
            body.deltaMovement = if (body.deltaMovement.dot(out) < 0) body.deltaMovement.scale(-0.9) else out.scale(speed)
            body.hurtMarked = true
            body.needsSync = true
            level.sendParticles(ParticleTypes.SMALL_GUST, at.x, at.y, at.z, 1, 0.0, 0.0, 0.0, 0.0)
            sound(level, at.add(0.0, -1.0, 0.0), ModSounds.WIND_BLADE, 0.6f, 1.4f)
            return
        }
        if (!met.add(body.uuid) || !open(level, by, heart, at)) return
        if (body is AreaEffectCloud) {
            level.sendParticles(ParticleTypes.GUST, body.x, body.y + 0.4, body.z, 1, 0.0, 0.0, 0.0, 0.0)
            return body.discard()
        }
        if (Restraints.isRestrained(body)) return
        if (body is LivingEntity) body.hurtServer(level, level.damageSources().windCharge(by, by), harm)
        val near = 1 - at.distanceTo(heart) / TyrantShape.Squall.REACH
        val stands = (body as? LivingEntity)?.getAttributeValue(Attributes.KNOCKBACK_RESISTANCE) ?: 0.0
        val force = (0.75 + 0.75 * near.coerceAtLeast(0.0)) * (if (Soaked.isWet(body)) WET else 1.0) * (1 - 0.8 * stands)
        Swell.push(body, Vec3(out.x * force, (0.28 + 0.2 * near) * (1 - 0.8 * stands), out.z * force))
    }

    private fun open(level: ServerLevel, by: Entity, from: Vec3, to: Vec3): Boolean = level.clip(ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, by)).type == HitResult.Type.MISS

    // ── The call ─────────────────────────────────────────────────────────────

    /** What the wind may bring to [caster]: the thing they look at, or, looking at none, all there is about. */
    fun things(caster: ServerPlayer): List<Entity> {
        val level = caster.level()
        val eye = caster.eyePosition
        val look = caster.lookAngle
        fun near(reach: Double) = level.getEntitiesOfClass(Entity::class.java, caster.boundingBox.inflate(reach)) {
            (it is ItemEntity || it is ExperienceOrb || it is AbstractArrow && it.pickup == AbstractArrow.Pickup.ALLOWED && it.deltaMovement.lengthSqr() < 0.01) &&
                it.distanceTo(caster) <= reach && open(level, caster, eye, it.boundingBox.center.add(0.0, 0.15, 0.0))
        }
        val looked = near(LOOKS).filter { thing ->
            val off = thing.boundingBox.center.subtract(eye)
            val along = off.dot(look)
            along > 0 && off.subtract(look.scale(along)).length() < 0.35 + 0.035 * along
        }.minByOrNull { val off = it.boundingBox.center.subtract(eye); -off.normalize().dot(look) }
        return if (looked != null) listOf(looked) else near(ROUND).sortedBy { it.distanceToSqr(caster) }.take(MOST)
    }

    /** They stir, roll over the ground with a hop or two, and only then fly up into the palm of [caster]. */
    fun call(caster: ServerPlayer, things: List<Entity>) {
        val level = caster.level()
        val owner = caster.uuid
        // An arrow that sticks cannot roll: the wind pulls it out first.
        val coming = things.mapNotNull { thing ->
            if (thing !is AbstractArrow) return@mapNotNull thing
            val item = ItemEntity(level, thing.x, thing.y + 0.1, thing.z, thing.pickupItemStackOrigin.copy())
            thing.discard()
            item.takeIf { level.addFreshEntity(it) }
        }.toMutableList()
        ModChannels.WORLD_EFFECT.sendTo(PlayerLookup.tracking(caster) + caster, TyrantShape.Call(caster.id, coming.map { it.id }))
        sound(level, caster.position(), ModSounds.WIND_CALLS, 0.9f, 1f)
        lasting(AbilityServices.scheduling, TyrantShape.Call.TICKS, 1) { age ->
            val by = AbilityServices.playerOf(owner)?.takeIf { it.level() === level && it.isAlive } ?: return@lasting false
            val palm = by.eyePosition.add(by.lookAngle.scale(0.4)).add(0.0, -0.45, 0.0)
            coming.removeIf { thing ->
                if (thing.isRemoved) return@removeIf true
                val toward = palm.subtract(thing.position())
                val far = toward.length()
                if (far < NEAR) {
                    (thing as? ItemEntity)?.setNoPickUpDelay()
                    thing.playerTouch(by)
                    // Full hands: it falls at the feet.
                    return@removeIf true
                }
                val flat = toward.multiply(1.0, 0.0, 1.0).let { if (it.lengthSqr() < 1e-4) Vec3.ZERO else it.normalize() }
                val rolls = TyrantShape.Call.ROLLS + (thing.id % 4)
                thing.deltaMovement = if (age < rolls) flat.scale(0.05 + 0.02 * age).add(0.0, if (thing.onGround() && age % 4 == 1) 0.17 else thing.deltaMovement.y - 0.02, 0.0)
                else toward.normalize().scale(minOf(0.25 + 0.08 * (age - rolls), 0.95, far * 0.6)).add(0.0, if (age - rolls < 6) 0.16 else 0.03, 0.0)
                thing.hurtMarked = true
                thing.resetFallDistance()
                false
            }
            coming.isNotEmpty()
        }
    }

    private const val DRAWS = 6.0
    private const val SMALL = 0.65f
    private const val HIGH = 5.0
    private const val WET = 1.5
    private const val LOOKS = 20.0
    private const val ROUND = 8.0
    private const val MOST = 64
    private const val NEAR = 1.3
}
