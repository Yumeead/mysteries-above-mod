package me.vangoo.mysteries.pathways.door.abilities

import me.vangoo.mysteries.effect.sound
import me.vangoo.domain.valueobjects.RgbColor
import me.vangoo.mysteries.ability.SessionScope
import me.vangoo.mysteries.ability.context.Scheduling
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Peephole
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.fabricmc.fabric.api.event.player.AttackBlockCallback
import net.fabricmc.fabric.api.event.player.AttackEntityCallback
import net.fabricmc.fabric.api.event.player.UseBlockCallback
import net.fabricmc.fabric.api.event.player.UseEntityCallback
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.Vec3
import java.util.UUID
import kotlin.math.floor

/**
 * The peephole (Door plan §6.1): a door the size of a palm at eye level, and through it the **real** room behind the wall.
 *
 * ## A private window
 *
 * Nothing in the world changes. The caster's own client is told that a few blocks of the wall are air, and so draws
 * what truly stands behind them: the room, its light, whoever walks there now. The first of those blocks is hidden
 * again by a plate with the wall's own face and a hole in it (`client/render/Peepholes`); the layers behind it are
 * opened wider than the first, so that a thick wall does not shut the view down to a pinprick. When the leaf has
 * turned back, the server tells the truth again.
 *
 * ## What it is not
 *
 * - **Not a way for a hand to reach in.** The caster's client aims straight through the hole, and vanilla asks only for the
 *   distance, not for a clear line; so while they look, every blow and every use is refused here, and shuts the hole.
 * - **Not X-ray for ore.** It opens only where there is a hollow behind the wall, and shows nothing but that wall and the hollow.
 * - **Not unseen.** A speck of light stands in the far wall; a block put against it ends the looking.
 */
internal object Peepholes {

    /** Who is looking now, and whether a hand has been put to the hole. */
    private val looking = HashMap<UUID, Boolean>()

    fun install() {
        AttackEntityCallback.EVENT.register { player, _, _, _, _ -> refuse(player) }
        UseEntityCallback.EVENT.register { player, _, _, _, _ -> refuse(player) }
        AttackBlockCallback.EVENT.register { player, _, _, _, _ -> refuse(player) }
        UseBlockCallback.EVENT.register { player, _, _, _ -> refuse(player) }
    }

    private fun refuse(player: Player): InteractionResult {
        if (player !is ServerPlayer || player.uuid !in looking) return InteractionResult.PASS
        looking[player.uuid] = true
        return InteractionResult.FAIL
    }

    /** A place for a peephole: its middle [at] on the near face, [through] the wall, [thickness] blocks to the [hollow]. */
    class Spot(val at: Vec3, val through: Direction, val front: BlockPos, val thickness: Int) {
        val hollow: BlockPos get() = front.relative(through, thickness)
        val far: Vec3 get() = at.add(through.unitVec3.scale(thickness.toDouble()))

        /**
         * What the caster's client is told is air: one block at the front, and three by three in the layers behind it. Only
         * plain solid blocks: a chest or a furnace taken away and given back would come back empty-handed.
         */
        fun window(level: ServerLevel): List<BlockPos> = buildList {
            val side = through.clockWise
            for (layer in 0 until thickness) {
                val wide = if (layer == 0) 0 else 1
                for (i in -wide..wide) for (j in -wide..wide) {
                    val cell = front.relative(through, layer).relative(side, i).above(j)
                    val state = level.getBlockState(cell)
                    if (state.isSolid && !state.hasBlockEntity()) add(cell)
                }
            }
        }
    }

    /**
     * Where a hole at the height of [caster]'s eyes would stand in the wall whose [face] they look at, or `null`: no wall
     * there, one thicker than [maxThickness], or no hollow behind it. [plane] is any point of that face.
     */
    fun spot(caster: ServerPlayer, plane: Vec3, face: Direction, maxThickness: Int): Spot? {
        val level = caster.level()
        val through = face.opposite
        val eye = caster.eyePosition
        val reach = plane.subtract(eye).dot(through.unitVec3)
        // Straight ahead of the eye, square to the wall; then on the wall's own pixels, whole within one block.
        val straight = eye.add(through.unitVec3.scale(reach))
        val front = BlockPos.containing(straight.add(through.unitVec3.scale(0.1)))
        fun onPixels(value: Double, block: Int) = block + (floor((value - block) * 16 + 0.5).coerceIn(MARGIN, 16 - MARGIN)) / 16
        val at = Vec3(
            if (through.axis == Direction.Axis.X) straight.x else onPixels(straight.x, front.x),
            onPixels(straight.y, front.y),
            if (through.axis == Direction.Axis.Z) straight.z else onPixels(straight.z, front.z),
        )
        val state = level.getBlockState(front)
        if (!state.isCollisionShapeFullBlock(level, front) || state.hasBlockEntity()) return null
        for (thickness in 1..maxThickness) {
            val cell = front.relative(through, thickness)
            val behind = level.getBlockState(cell)
            if (hollow(level, cell)) return Spot(at, through, front, thickness)
            // A chest in the way is a chest: nothing is seen through it.
            if (!behind.isSolid || behind.hasBlockEntity()) return null
        }
        return null
    }

    private fun hollow(level: ServerLevel, cell: BlockPos) = level.getBlockState(cell).let { it.isAir || it.`is`(Blocks.LIGHT) }

    /** Opens [spot] for the session's owner and keeps it open while they stand by it, up to [HOLD_TICKS]. */
    suspend fun SessionScope.look(level: ServerLevel, spot: Spot, color: RgbColor, scheduling: Scheduling) {
        val id = ownerId
        val window = spot.window(level)
        send(level, spot, id, Peephole.Kind.MINE, Peephole.Kind.SEEN, Peephole.Kind.SPECK, color)
        sound(level, spot.at.subtract(0.0, 1.0, 0.0), SoundEvents.AMETHYST_BLOCK_CHIME, 0.25f, 1.7f)
        looking[id] = false
        try {
            waitTicks(Peephole.CUT_TICKS)
            owner?.takeIf { it.level() === level }?.let { viewer ->
                for (cell in window) viewer.connection.send(ClientboundBlockUpdatePacket(cell, Blocks.AIR.defaultBlockState()))
            }
            val until = ticksAlive + HOLD_TICKS
            while (ticksAlive < until) {
                val viewer = owner ?: return
                if (viewer.level() !== level || viewer.eyePosition.distanceTo(spot.at) > STAY_RANGE) return
                // A hand put to it, the wall broken, or the far side blocked up: there is nothing to look through.
                if (looking[id] == true || !level.getBlockState(spot.front).isSolid || !hollow(level, spot.hollow)) return
                waitTicks(1)
            }
        } finally {
            looking.remove(id)
            send(level, spot, id, Peephole.Kind.SHUT, Peephole.Kind.SHUT, Peephole.Kind.SHUT, color)
            sound(level, spot.at.subtract(0.0, 1.0, 0.0), SoundEvents.STONE_BUTTON_CLICK_OFF, 0.4f, 1.1f)
            sound(level, spot.far.subtract(0.0, 1.0, 0.0), SoundEvents.STONE_BUTTON_CLICK_OFF, 0.25f, 1.3f)
            // The leaf turns back first; the wall is whole behind it before the plate goes.
            scheduling.after(Peephole.SHUT_TICKS) {
                val viewer = level.server.playerList.getPlayer(id)?.takeIf { it.level() === level } ?: return@after
                for (cell in window) viewer.connection.send(ClientboundBlockUpdatePacket(level, cell))
            }
        }
    }

    private fun send(level: ServerLevel, spot: Spot, viewer: UUID, mine: Peephole.Kind, near: Peephole.Kind, far: Peephole.Kind, color: RgbColor) {
        val into = spot.through.unitVec3
        for (player in PlayerLookup.around(level, spot.at, AUDIENCE)) {
            if (player.uuid == viewer) {
                ModChannels.WORLD_EFFECT.sendTo(listOf(player), Peephole(spot.at, into, mine, HOLD_TICKS, color.packed))
            } else {
                ModChannels.WORLD_EFFECT.sendTo(listOf(player), Peephole(spot.at, into, near, HOLD_TICKS, color.packed))
                ModChannels.WORLD_EFFECT.sendTo(listOf(player), Peephole(spot.far, into.reverse(), far, HOLD_TICKS, color.packed))
            }
        }
    }

    const val HOLD_TICKS = 10 * TICKS_PER_SECOND
    private const val AUDIENCE = 48.0
    /** How far the eye may draw back from the hole. */
    private const val STAY_RANGE = 2.2
    /** The hole keeps this many pixels off its block's edges, so that it is cut in one block only. */
    private const val MARGIN = 4.0
}
