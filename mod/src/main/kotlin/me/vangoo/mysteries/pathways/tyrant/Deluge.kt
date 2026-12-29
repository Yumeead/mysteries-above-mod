package me.vangoo.mysteries.pathways.tyrant

import me.vangoo.mysteries.net.payload.TyrantShape
import me.vangoo.mysteries.pathways.common.quench
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.CollisionContext

/**
 * A corrosive downpour (Tyrant, Seq. 5) out of a cloud of its own over one place. It is a real rain: whatever is under a roof, a
 * crown of leaves or a ledge stays dry, and one may walk out of it. Whoever does not is wet, hurt every second, and what they
 * wear is eaten away.
 */
internal class Deluge(private val told: TyrantShape.Deluge, private val harm: Float) {

    /** Once a second while it falls. */
    fun pour(caster: ServerPlayer) {
        val level = caster.level()
        val at = told.at
        val r = TyrantShape.Deluge.RADIUS
        for (body in level.getEntitiesOfClass(LivingEntity::class.java, AABB(at.x - r, at.y - 5, at.z - r, at.x + r, at.y + told.high, at.z + r)) { it !== caster && it.isAlive && !it.isSpectator }) {
            val (dx, dz) = body.x - at.x to body.z - at.z
            if (dx * dx + dz * dz > r * r || !open(level, body.eyePosition)) continue
            Soaked.soak(body)
            body.hurtServer(level, level.damageSources().indirectMagic(caster, caster), harm)
            if (body is Player && body.abilities.invulnerable) continue
            for (slot in WORN) body.getItemBySlot(slot).let { if (it.isDamageableItem) it.hurtAndBreak(EATS, body, slot) }
        }
        // Fire goes out wherever the rain comes to it.
        for (x in -r.toInt()..r.toInt()) for (z in -r.toInt()..r.toInt()) {
            if (x * x + z * z > r * r) continue
            val from = Vec3(at.x + x, at.y + told.high - 0.5, at.z + z)
            val hit = level.clip(ClipContext(from, from.add(0.0, -told.high - 5.0, 0.0), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()))
            val foot = if (hit.type == HitResult.Type.MISS) continue else BlockPos.containing(hit.location.add(0.0, -0.05, 0.0))
            quench(level, foot)
            quench(level, foot.above())
        }
    }

    /** Whether there is nothing between [place] and the cloud. */
    private fun open(level: ServerLevel, place: Vec3): Boolean =
        level.clip(ClipContext(place, Vec3(place.x, told.at.y + told.high, place.z), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty())).type == HitResult.Type.MISS

    companion object {
        /** How high the cloud stands where nothing is in its way, and the least it needs. */
        const val HIGH = 10.0
        const val LEAST = 4.0
        private const val EATS = 4
        private val WORN = listOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)
    }
}
