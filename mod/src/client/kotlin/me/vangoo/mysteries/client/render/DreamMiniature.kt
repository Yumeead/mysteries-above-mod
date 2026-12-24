package me.vangoo.mysteries.client.render

import me.vangoo.mysteries.net.payload.MiniaturePayload
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.Sheets
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.util.LightCoordsUtil
import net.minecraft.util.RandomSource
import net.minecraft.world.level.block.Block
import net.minecraft.world.phys.Vec3
import com.mojang.math.Axis

/**
 * A home seen at the bottom of a dream (Telepathy, Visionary plan §8.10): the real blocks round the dreamer's bed, a
 * few dozen of them, small inside the dream's bubble over their head ([DreamLayer], `WAKE`), roofless like a dollhouse
 * and tipped towards the one looking, turning slowly like a snow globe. Only the reader receives it.
 *
 * The blocks are real models (`submitBlockModel`, as `Jurisdictions` stands its bars), lit as in a dream — full bright,
 * no day or night inside a memory. The Astrologer's crystal ball shows its far places the same way ([Crystal]).
 * A block closed in on all six sides is never seen and is not drawn.
 */
object DreamMiniature {

    private class Cell(val x: Int, val y: Int, val z: Int, val parts: List<BlockStateModelPart>)

    private class Shown(val at: Vec3, val width: Int, val height: Int, val cells: List<Cell>, val ticks: Int, val span: Float) {
        var age = 0
    }

    private var shown: Shown? = null
    private var clock = 0

    fun accept(payload: MiniaturePayload) {
        val (w, h, states) = Triple(payload.width, payload.height, payload.states)
        fun at(x: Int, y: Int, z: Int): Int = if (x !in 0 until w || z !in 0 until w || y !in 0 until h) 0 else states[(y * w + z) * w + x]
        val models = Minecraft.getInstance().modelManager.blockStateModelSet
        val cells = ArrayList<Cell>()
        for (y in 0 until h) for (z in 0 until w) for (x in 0 until w) {
            val state = Block.stateById(at(x, y, z))
            if (state.isAir) continue
            val closed = listOf(at(x + 1, y, z), at(x - 1, y, z), at(x, y + 1, z), at(x, y - 1, z), at(x, y, z + 1), at(x, y, z - 1))
                .all { Block.stateById(it).canOcclude() }
            if (closed) continue
            val parts = ArrayList<BlockStateModelPart>()
            models.get(state).collectParts(RandomSource.create(0), parts)
            if (parts.isNotEmpty()) cells += Cell(x, y, z, parts)
        }
        shown = Shown(payload.at, w, h, cells, payload.ticks, payload.span)
    }

    fun tick() {
        clock++
        val s = shown ?: return
        if (Minecraft.getInstance().level == null || ++s.age > s.ticks + SHRINK_TICKS) shown = null
    }

    /** It goes now, the way it always goes. */
    fun close() {
        shown?.let { it.age = maxOf(it.age, it.ticks) }
    }

    fun clear() {
        shown = null
    }

    fun submit(context: LevelRenderContext) {
        val s = shown ?: return
        val partial = Minecraft.getInstance().deltaTracker.getGameTimeDeltaPartialTick(false)
        val age = s.age + partial
        val grow = (age / GROW_TICKS).coerceIn(0f, 1f) * ((s.ticks + SHRINK_TICKS - age) / SHRINK_TICKS).coerceIn(0f, 1f)
        if (grow <= 0f) return
        val camera = context.levelState().cameraRenderState.pos
        val poses = context.poseStack()
        val collector = context.submitNodeCollector()
        val scale = s.span / s.width * ease(grow)
        poses.pushPose()
        poses.translate(s.at.x - camera.x, s.at.y - camera.y + BOB * s.span * kotlin.math.sin((clock + partial) * 0.08f), s.at.z - camera.z)
        // Its top leans towards the one looking, so the room is seen from above, and it turns slowly on itself.
        poses.mulPose(Axis.YP.rotation(kotlin.math.atan2(s.at.x - camera.x, s.at.z - camera.z).toFloat()))
        poses.mulPose(Axis.XP.rotationDegrees(TILT))
        poses.mulPose(Axis.YP.rotationDegrees((clock + partial) * TURN))
        poses.scale(scale, scale, scale)
        poses.translate(-s.width / 2f, -s.height / 2f, -s.width / 2f)
        for (cell in s.cells) {
            poses.pushPose()
            poses.translate(cell.x.toFloat(), cell.y.toFloat(), cell.z.toFloat())
            collector.submitBlockModel(poses, Sheets.cutoutBlockItemSheet(), cell.parts, TINTS, LightCoordsUtil.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, 0)
            poses.popPose()
        }
        poses.popPose()
    }

    private fun ease(t: Float): Float = 1 - (1 - t) * (1 - t) * (1 - t)

    private const val GROW_TICKS = 12f
    private const val SHRINK_TICKS = 10f
    private const val TURN = 0.9f
    private const val BOB = 0.037f
    private const val TILT = -40f

    /** Grass and leaves take their tint from the biome; in a memory they are simply green. */
    private val TINTS = intArrayOf(0xFF7CBD6B.toInt())
}
