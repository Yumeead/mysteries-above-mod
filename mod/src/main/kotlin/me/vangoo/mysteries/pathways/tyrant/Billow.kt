package me.vangoo.mysteries.pathways.tyrant

import me.vangoo.mysteries.net.payload.TyrantShape.Wave
import me.vangoo.mysteries.pathways.common.mayBreak
import me.vangoo.mysteries.pathways.common.quench
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.material.FlowingFluid
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.ceil

/**
 * A wall of water that rolls by itself (the Seafarer's Wave). Its front is many [Lane]s side by side, each on its own ground: so
 * it goes over relief unevenly, parts round a pillar, and there is a dry place behind one ([Wave.SHELTER]) for whoever ducks there. It
 * breaks once most of its front has come against a wall.
 */
internal class Billow(private val wave: Wave, private val swell: Swell) {

    private class Lane(val off: Double, var y: Double) {
        /** Blocks still to go before the water closes again behind what it has parted round. */
        var parted = 0.0
        var lost = false
        val wet: Boolean get() = parted <= 0 && !lost
    }

    enum class End { ROLLS, WALL, SPENT }

    private val side = Vec3(-wave.way.z, 0.0, wave.way.x)
    private val wide = Wave.wide(wave.full)
    private val high = Wave.high(wave.full)
    private val lanes = ceil(wide / Wave.LANE).toInt().let { n -> List(n) { Lane(wide * ((it + 0.5) / n - 0.5), wave.from.y) } }
    private var gone = 0.0
    private var tick = 0

    private fun at(lane: Lane) = Vec3(wave.from.x, lane.y, wave.from.z).add(wave.way.scale(gone)).add(side.scale(lane.off))

    /** One tick of its way; the [caster] is only whose it is. */
    fun roll(caster: ServerPlayer): End {
        val level = caster.level()
        val pace = Wave.pace(tick++, gone, wave.full)
        gone += pace
        var walls = 0
        for (lane in lanes) {
            if (lane.lost) continue
            val at = at(lane)
            // What it does not go over it goes round; a low roof does not stop it.
            if (Wave.parts(level, at)) {
                lane.parted = Wave.SHELTER
                walls++
                continue
            }
            lane.parted -= pace
            lane.y = Swell.floor(level, caster, at, Wave.STEP, FALLS) ?: run { lane.lost = true; lane.y }
            if (lane.wet) wash(level, caster, at(lane))
        }
        val velocity = wave.way.scale(pace)
        val middle = lanes.filter { it.wet }.minByOrNull { abs(it.off) }?.let(::at)
        if (walls > lanes.size * MOST) {
            swell.dashAll(caster)
            return End.WALL
        }
        if (middle == null || lanes.count { it.lost } > lanes.size * MOST) {
            swell.letGo(velocity)
            return End.SPENT
        }
        // Two waters meet, and neither goes on.
        val from = middle.add(0.0, 0.6, 0.0)
        Curtain.meets(level, from.subtract(velocity), from.add(wave.way.scale(0.5)), caster.uuid)?.let {
            it.splash(3f)
            swell.letGo(wave.way.scale(-0.1))
            return End.WALL
        }
        val box = AABB.ofSize(middle.add(0.0, high / 2, 0.0), wide + 3, high + 4, wide + 3)
        swell.take(caster, box, ::covers)
        swell.carry(caster, velocity, middle.add(0.0, 0.35, 0.0), box, ::covers)
        if (gone < Wave.reach(wave.full)) return End.ROLLS
        fall()
        return End.SPENT
    }

    /** Every place its front is over now. */
    fun under(): List<Vec3> = lanes.filter { it.wet }.flatMap { lane -> listOf(0.0, -0.5).map { at(lane).add(wave.way.scale(it)) } }

    /** The crest goes over and throws them on. */
    fun fall() = swell.letGo(wave.way.scale(0.45).add(0.0, 0.3, 0.0))

    /** Whether [place] is under the front of it now. */
    private fun covers(place: Vec3): Boolean {
        val from = place.subtract(wave.from)
        val ahead = from.dot(wave.way) - gone
        val off = from.dot(side)
        if (ahead !in -THICK..THICK || abs(off) > wide / 2 + 0.3) return false
        val lane = lanes.minBy { abs(it.off - off) }
        return lane.wet && place.y in lane.y - 1.0..lane.y + high * 0.8
    }

    /** Puts out fire in its way, and takes with it what any stream would, where its caster may build. */
    private fun wash(level: ServerLevel, caster: ServerPlayer, at: Vec3) {
        val foot = BlockPos.containing(at.x, at.y + 0.05, at.z)
        for (up in 0..(high * 0.8).toInt()) {
            val pos = foot.above(up)
            val state = level.getBlockState(pos)
            if (state.isAir || quench(level, pos)) continue
            if (!state.fluidState.isEmpty || state.hasProperty(net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED) || !FlowingFluid.canHoldAnyFluid(state)) continue
            if (!caster.mayBreak(pos, state)) continue
            Block.dropResources(state, level, pos, level.getBlockEntity(pos))
            level.removeBlock(pos, false)
        }
    }

    private companion object {
        const val FALLS = 4.0
        const val MOST = 0.6
        /** Half of the way through it, along where it goes. */
        const val THICK = 1.3
    }
}
