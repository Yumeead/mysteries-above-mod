package me.vangoo.mysteries.pathways.door.abilities

import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.TicketType
import net.minecraft.tags.FluidTags
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.LiquidBlock
import net.minecraft.world.level.block.state.BlockState

/** A far place taken down small enough to stand in a crystal ball. */
internal object Farsight {

    /** How far to every side of the middle it reaches; how far down and up. */
    private const val REACH = 6
    private const val BELOW = 2
    const val SIDE = REACH * 2 + 1
    const val TALL = 8

    /** Under a roof, the blocks from this height over the floor are left off: a room is seen from above. */
    private const val ROOFLESS = 2
    private const val CHUNKS = 1

    /** Asks for the land round [at] and says whether it is there already. */
    fun ready(level: ServerLevel, at: BlockPos): Boolean {
        val center = ChunkPos.containing(at)
        level.chunkSource.addTicketWithRadius(TicketType.ENDER_PEARL, center, CHUNKS)
        return (-CHUNKS..CHUNKS).all { dx -> (-CHUNKS..CHUNKS).all { dz -> level.chunkSource.getChunkNow(center.x() + dx, center.z() + dz) != null } }
    }

    /**
     * The block states round [middle] (where someone's feet are), as `MiniaturePayload` wants them: only what the air there
     * touches, so a room is a room and a cave a cave, not a lump of the stone they are cut in.
     */
    fun around(level: ServerLevel, middle: BlockPos): IntArray {
        val corner = middle.offset(-REACH, -BELOW, -REACH)
        val states = Array(SIDE * SIDE * TALL) { i -> solid(level.getBlockState(corner.offset(i % SIDE, i / (SIDE * SIDE), i / SIDE % SIDE))) }
        fun at(x: Int, y: Int, z: Int) = if (x in 0 until SIDE && z in 0 until SIDE && y in 0 until TALL) (y * SIDE + z) * SIDE + x else -1

        val reached = BooleanArray(states.size)
        val shown = BooleanArray(states.size)
        val queue = ArrayDeque<Triple<Int, Int, Int>>()
        fun touch(x: Int, y: Int, z: Int) {
            val i = at(x, y, z)
            if (i < 0 || shown[i]) return
            shown[i] = true
            if (!states[i].canOcclude()) {
                reached[i] = true
                queue += Triple(x, y, z)
            }
        }
        touch(REACH, BELOW, REACH)
        touch(REACH, BELOW + 1, REACH)
        while (queue.isNotEmpty()) {
            val (x, y, z) = queue.removeFirst()
            touch(x + 1, y, z); touch(x - 1, y, z)
            touch(x, y + 1, z); touch(x, y - 1, z)
            touch(x, y, z + 1); touch(x, y, z - 1)
        }
        val top = if (level.canSeeSky(middle.above())) TALL else BELOW + ROOFLESS
        return IntArray(states.size) { i -> if (shown[i] && i / (SIDE * SIDE) < top) Block.getId(states[i]) else 0 }
    }

    /** A liquid has no model of its own to stand in a miniature: something like it does. */
    private fun solid(state: BlockState): BlockState = when {
        state.block !is LiquidBlock -> state
        state.fluidState.`is`(FluidTags.LAVA) -> Blocks.MAGMA_BLOCK.defaultBlockState()
        else -> Blocks.CONCRETE_POWDER.blue().defaultBlockState()
    }
}
