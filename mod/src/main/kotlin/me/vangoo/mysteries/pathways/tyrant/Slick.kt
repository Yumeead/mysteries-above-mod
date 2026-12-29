package me.vangoo.mysteries.pathways.tyrant

import me.vangoo.mysteries.ability.grantAttribute
import me.vangoo.mysteries.ability.modifierId
import me.vangoo.mysteries.ability.revokeAttribute
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.net.payload.TyrantShape
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ai.attributes.AttributeModifier
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.UUID

/**
 * What the wave of an Ocean Songster leaves behind it: a fluid that takes away all friction. Nobody but its maker keeps their feet
 * on it: they slide as on blue ice, by the game's own rule and on their own client.
 */
internal object Slick {

    private class Patch(val level: ServerLevel, val owner: UUID) {
        /** Each place of it, and the tick it dries on. */
        val places = HashMap<BlockPos, Long>()
        var box: AABB? = null
    }

    private val patches = ArrayList<Patch>()
    private val sliding = HashMap<UUID, LivingEntity>()

    /** The wave [of] whose it is has gone over [places]. */
    fun lay(level: ServerLevel, owner: UUID, places: List<Vec3>) {
        if (places.isEmpty()) return
        val patch = patches.lastOrNull { it.level === level && it.owner == owner } ?: Patch(level, owner).also { patches += it }
        val until = now() + LASTS
        for (at in places) {
            val pos = BlockPos.containing(at.x, at.y + 0.1, at.z)
            patch.places[pos] = until
            patch.box = AABB(pos).let { patch.box?.minmax(it) ?: it }
        }
    }

    fun tick() {
        if (patches.isEmpty() && sliding.isEmpty()) return
        val on = HashMap<UUID, LivingEntity>()
        patches.removeIf { patch ->
            patch.places.values.removeIf { now() >= it }
            val box = patch.box
            if (box != null) for (body in patch.level.getEntitiesOfClass(LivingEntity::class.java, box) { it.uuid != patch.owner && it.onGround() }) if (BlockPos.containing(body.x, body.y + 0.1, body.z) in patch.places) on[body.uuid] = body
            patch.places.isEmpty()
        }
        for ((id, body) in on) if (sliding.put(id, body) !== body) body.grantAttribute(Attributes.FRICTION_MODIFIER, ID, -0.95, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL)
        // In the air it changes nothing, and who has only hopped is on it again a moment later.
        sliding.values.removeIf { body -> (body.uuid !in on && (body.onGround() || body.isRemoved)).also { if (it) body.revokeAttribute(Attributes.FRICTION_MODIFIER, ID) } }
    }

    fun reset() {
        patches.clear()
        sliding.clear()
    }

    private fun now(): Long = AbilityServices.scheduling.tick

    const val LASTS = TyrantShape.Wave.SLICK
    private val ID = modifierId("tyrant_water_control", "slick")
}
