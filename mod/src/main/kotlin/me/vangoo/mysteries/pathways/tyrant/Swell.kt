package me.vangoo.mysteries.pathways.tyrant

import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.TyrantShape
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.damagesource.DamageType
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.block.BaseFireBlock
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.UUID

/**
 * Water on the move and whom it has taken along: it strikes each of them once with [contact], carries them as it goes, and
 * dashes them with [slam] against what it runs into. Everyone it touches is wet, and fire in its way is put out.
 *
 * [kind]: what sort of harm it does, if it is not the plain blow of a player. It comes on the heels of such a blow then, and is
 * not lost in the moment of safety that one gives. [key]: what the client knows this water by, if it goes by itself and not under
 * the feet of its caster.
 */
internal class Swell(private val contact: Float, private val slam: Float, private val kind: ResourceKey<DamageType>? = null, private val key: Int? = null) {

    private val met = HashSet<UUID>()
    private val carried = ArrayList<LivingEntity>()

    /** Takes whoever is in [box] into the water; [within]: whether there is water at that place of it. */
    fun take(caster: ServerPlayer, box: AABB, within: (Vec3) -> Boolean = { true }) {
        val level = caster.level()
        for (body in level.getEntitiesOfClass(LivingEntity::class.java, box) { it !== caster && it.isAlive && !it.isSpectator && within(it.position()) }) {
            if (!met.add(body.uuid)) continue
            Soaked.soak(body)
            if (kind != null) body.invulnerableTime = 0
            body.hurtServer(level, harm(caster), contact)
            // Too big for the water, rooted, held down or sitting on something: it breaks round them.
            if (body.bbWidth <= WIDEST && !body.isPassenger && !Restraints.isRestrained(body) && body.getAttributeValue(Attributes.KNOCKBACK_RESISTANCE) < 1.0) {
                carried += body
                if (kind == null) ModChannels.WORLD_EFFECT.sendTo(PlayerLookup.tracking(caster) + caster, TyrantShape.Caught(key ?: caster.id, body.id))
            }
        }
        if (key == null) for (pos in BlockPos.betweenClosed(box)) if (level.getBlockState(pos).block is BaseFireBlock) level.removeBlock(pos, false)
    }

    /**
     * One tick of carrying at [velocity], everybody drawn towards [heart]. `true`: somebody was dashed against a wall, and
     * the water has spent itself on it.
     */
    fun carry(caster: ServerPlayer, velocity: Vec3, heart: Vec3, things: AABB = AABB.ofSize(heart, 2.4, 2.0, 2.4), within: (Vec3) -> Boolean = { true }): Boolean {
        val level = caster.level()
        var dashed = false
        carried.removeIf { body ->
            if (!body.isAlive || body.isRemoved || body.level() !== level) return@removeIf true
            if (blocked(level, body, velocity)) {
                dash(caster, body)
                dashed = true
                return@removeIf true
            }
            val off = heart.subtract(body.position())
            // Side to side they stay as they were caught, or a crowd would be pressed into one point.
            val along = velocity.normalize()
            val pull = along.scale(off.dot(along)).add(0.0, off.y - along.y * off.dot(along), 0.0).scale(PULL)
            push(body, velocity.add(pull))
            false
        }
        for (item in level.getEntitiesOfClass(ItemEntity::class.java, things)) if (within(item.position())) item.deltaMovement = velocity
        return dashed
    }

    /** Everybody still in it goes into the wall. */
    fun dashAll(caster: ServerPlayer) {
        carried.forEach { if (it.isAlive) dash(caster, it) }
        carried.clear()
    }

    /** The crest falls over and throws them on. */
    fun letGo(velocity: Vec3) {
        carried.forEach { if (it.isAlive) push(it, velocity) }
        carried.clear()
    }

    private fun dash(caster: ServerPlayer, body: LivingEntity) {
        // The touch of the water a moment ago must not shield them from the wall.
        body.invulnerableTime = 0
        body.hurtServer(caster.level(), harm(caster), slam)
        push(body, Vec3(0.0, 0.15, 0.0))
    }

    private fun harm(caster: ServerPlayer): DamageSource =
        if (kind == null) caster.damageSources().playerAttack(caster) else DamageSource(caster.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(kind), caster)

    companion object {
        private const val WIDEST = 1.6
        private const val PULL = 0.3

        fun push(body: Entity, velocity: Vec3) {
            body.deltaMovement = velocity
            body.hurtMarked = true
            body.resetFallDistance()
        }

        /** Whether [body] going at [velocity] comes against something it would not step over. */
        fun blocked(level: ServerLevel, body: Entity, velocity: Vec3, over: Double = 0.6): Boolean =
            !level.noCollision(body, body.boundingBox.setMinY(body.boundingBox.minY + over.coerceAtMost(body.bbHeight - 0.2)).deflate(0.06).move(velocity.normalize().scale(velocity.length().coerceAtLeast(0.5))))

        /** How high the ground or the water is under [at], no lower than [deep]; `null`: there is nothing. */
        fun floor(level: ServerLevel, body: Entity, at: Vec3, up: Double, deep: Double): Double? =
            level.clip(ClipContext(at.add(0.0, up, 0.0), at.add(0.0, -deep, 0.0), ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, body))
                .takeIf { it.type != HitResult.Type.MISS }?.location?.y
    }
}
