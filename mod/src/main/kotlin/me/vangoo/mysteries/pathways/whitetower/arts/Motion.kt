package me.vangoo.mysteries.pathways.whitetower.arts

import me.vangoo.mysteries.pathways.tyrant.Curtain
import me.vangoo.domain.spells.Bend
import me.vangoo.domain.spells.Essence
import me.vangoo.domain.spells.Limits
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.Level
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import kotlin.math.abs

/** How a spell moves, for both sides: the server looks for what it meets there, the client draws it there. */
object Motion {

    /** One straight piece of a ray; [open]: it ends in the air and not on a block. */
    class Reach(val from: Vec3, val to: Vec3, val hit: BlockPos?)

    /** A ray from [from] along [way]: three of them if it is split, and three out of every one that has gone into a crystal. */
    fun rays(level: Level, from: Vec3, way: Vec3, bend: Bend?, caster: Entity?, reach: Double = Limits.RAY_REACH, water: Boolean = false): List<Reach> {
        val out = ArrayList<Reach>()
        fun shoot(at: Vec3, along: Vec3, left: Double, broken: Boolean) {
            val hit = clip(level, at, at.add(along.scale(left)), caster, water)
            val block = hit.blockPos.takeIf { hit.type != HitResult.Type.MISS }
            val water = if (level.isClientSide) seen(at, hit.location, caster) else Curtain.meets(level, at, hit.location, caster?.uuid)?.at
            if (water != null) { out += Reach(at, water, null); return }
            out += Reach(at, hit.location, block)
            if (broken || block == null || Conjured.at(level, block)?.essence != Essence.CRYSTAL) return
            var through = hit.location.add(along.scale(0.05))
            var steps = 0
            while (steps++ < 40 && Conjured.at(level, BlockPos.containing(through)) != null) through = through.add(along.scale(0.15))
            for (turn in FAN) shoot(through, along.yRot(turn * 1.4f), left * 0.7, true)
        }
        for (turn in if (bend == Bend.SPLIT) FAN else ONE) shoot(from, way.yRot(turn), reach, false)
        return out
    }

    /** Where a client sees a curtain of water on the way from one place to another: it knows of them by itself. */
    var seen: (Vec3, Vec3, Entity?) -> Vec3? = { _, _, _ -> null }

    fun clip(level: Level, from: Vec3, to: Vec3, caster: Entity?, water: Boolean) =
        level.clip(ClipContext(from, to, ClipContext.Block.COLLIDER, if (water) ClipContext.Fluid.ANY else ClipContext.Fluid.NONE, caster?.let { net.minecraft.world.phys.shapes.CollisionContext.of(it) } ?: net.minecraft.world.phys.shapes.CollisionContext.empty()))

    /** The ways a ball goes when thrown along [way]. */
    fun throws(way: Vec3, bend: Bend?): List<Vec3> = if (bend == Bend.SPLIT) FAN.map { way.yRot(it) } else listOf(way)

    /** The ball, [age] ticks out of the hand at [from] thrown along [way]; the length of [way] is how hard. */
    fun ball(from: Vec3, way: Vec3, age: Double): Vec3 = from.add(way.scale(SPEED * age)).add(0.0, -FALL * age * age, 0.0)

    /** Where a wall stands that is put up at [at] across [way]: a row [wide] long or, [round], a ring about the place. Columns from the ground up. */
    fun wall(level: Level, at: Vec3, way: Vec3, wide: Int, tall: Int, round: Boolean, bend: Bend?): List<List<BlockPos>> {
        val face = Direction.getApproximateNearest(way.x, 0.0, way.z)
        val side = face.clockWise
        val foot = BlockPos.containing(at.x, at.y + 0.1, at.z)
        val feet = when {
            round -> RING.map { (x, z) -> foot.offset(x, 0, z) }
            // Three short ones with a way between.
            bend == Bend.SPLIT -> (-3..3).filter { abs(it) != 1 }.map { foot.relative(side, it).relative(face, if (it == 0) 1 else 0) }
            else -> (-(wide / 2)..wide / 2).map { foot.relative(side, it) }
        }
        return feet.mapNotNull { start -> ground(level, start)?.let { base -> (0 until tall).map { base.above(it) } } }
    }

    /** The lowest free block over the ground near [at], two up or three down. */
    fun ground(level: Level, at: BlockPos): BlockPos? = (2 downTo -3).map { at.above(it) }.firstOrNull { pos ->
        val state = level.getBlockState(pos)
        state.getCollisionShape(level, pos).isEmpty && !level.getBlockState(pos.below()).getCollisionShape(level, pos.below()).isEmpty
    }

    /** [t] from 0 to 1 along a line of points. */
    fun along(path: List<Vec3>, t: Double): Vec3 {
        val at = (t.coerceIn(0.0, 1.0) * (path.size - 1))
        val i = at.toInt().coerceAtMost(path.size - 2).coerceAtLeast(0)
        return if (path.size == 1) path[0] else path[i].lerp(path[i + 1], at - i)
    }

    private val ONE = listOf(0f)
    private val FAN = listOf(-0.24f, 0f, 0.24f)
    private val RING = listOf(-2 to -1, -2 to 0, -2 to 1, 2 to -1, 2 to 0, 2 to 1, -1 to -2, 0 to -2, 1 to -2, -1 to 2, 0 to 2, 1 to 2)
    const val SPEED = 0.95
    private const val FALL = 0.016
}
