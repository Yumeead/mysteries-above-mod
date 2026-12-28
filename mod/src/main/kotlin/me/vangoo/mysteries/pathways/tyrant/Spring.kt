package me.vangoo.mysteries.pathways.tyrant

import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerPlayer
import net.minecraft.tags.FluidTags
import net.minecraft.world.phys.Vec3

/** Where a Tyrant takes their water from: [at] is a pool, the sea about them, or the rain overhead; without any it comes out of the palms, and there is less of it. */
internal class Spring(val at: Vec3?) {

    val full: Boolean get() = at != null

    companion object {
        const val REACH = 6

        fun near(caster: ServerPlayer): Spring {
            val level = caster.level()
            if (caster.isInWater) return Spring(caster.position().add(0.0, 0.4, 0.0))
            val here = caster.blockPosition()
            if (level.isRainingAt(BlockPos.containing(caster.eyePosition).above())) return Spring(caster.eyePosition.add(0.0, 4.0, 0.0))
            // The face of the water: what lies under other water or under stone gives nothing to draw from.
            return Spring(
                BlockPos.betweenClosedStream(here.offset(-REACH, -REACH, -REACH), here.offset(REACH, REACH, REACH))
                    .filter { it.distSqr(here) <= REACH * REACH && level.getFluidState(it).`is`(FluidTags.WATER) && level.getBlockState(it.above()).isAir }
                    .map { it.immutable() }.min(compareBy { it.distSqr(here) }).orElse(null)?.let { Vec3.atCenterOf(it).add(0.0, 0.35, 0.0) },
            )
        }
    }
}
