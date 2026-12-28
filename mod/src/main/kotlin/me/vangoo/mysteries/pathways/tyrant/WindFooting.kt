package me.vangoo.mysteries.pathways.tyrant

import net.minecraft.tags.FluidTags
import net.minecraft.world.entity.LivingEntity
import net.minecraft.core.BlockPos
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.shapes.CollisionContext
import net.minecraft.world.phys.shapes.EntityCollisionContext
import net.minecraft.world.phys.shapes.Shapes
import net.minecraft.world.phys.shapes.VoxelShape
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Who the wind carries over water, as over ground, while they run. Asked on both sides: a player's own client moves them. */
object WindFooting {
    val carried: MutableSet<UUID> = ConcurrentHashMap.newKeySet()

    @JvmStatic
    fun surface(water: BlockState, at: BlockPos, context: CollisionContext): VoxelShape? {
        if (carried.isEmpty() || !water.fluidState.`is`(FluidTags.WATER)) return null
        val body = (context as? EntityCollisionContext)?.entity as? LivingEntity ?: return null
        if (body.uuid !in carried || !body.isSprinting || body.isShiftKeyDown || body.isInWater) return null
        // ponytail: running water is lower than this and weeds have a block of their own; both let the runner through.
        return SKIN.takeIf { context.isAbove(it, at, true) }
    }

    /** A hair over the water's own face, or the feet would be in it, and in water one swims. */
    private val SKIN = Shapes.box(0.0, 0.0, 0.0, 1.0, 0.9, 1.0)
}
