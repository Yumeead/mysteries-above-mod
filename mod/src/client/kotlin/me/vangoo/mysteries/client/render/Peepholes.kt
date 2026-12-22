package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import me.vangoo.domain.valueobjects.RgbColor
import me.vangoo.mysteries.client.render.Doors.u
import me.vangoo.mysteries.client.render.Doors.v
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Peephole
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Peephole.Kind
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.client.renderer.texture.TextureAtlasSprite
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.util.LightCoordsUtil
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The doors the size of a palm (`pathways/door/abilities/Peepholes.kt`): the peephole, and what gives way in a lock or a shackle.
 *
 * All of it stands on the sixteenths of a block, like the big ones ([Doors]): a round six pixels across is cut, a leaf of the
 * wall's own face turns in it, and at the end a scar goes out.
 *
 * | whose eyes | what is there |
 * |---|---|
 * | the one looking ([Kind.MINE]) | a **plate**: the face of the block in front of them with the round cut out of it. The server has told this client alone that the block is air, so through the round there is the real room |
 * | whoever stands by ([Kind.SEEN], [Kind.LATCH]) | the same leaf, opened outwards, and a glow in the round |
 * | whoever is on the far side ([Kind.SPECK]) | a speck of light in their wall |
 */
object Peepholes {

    private class Hole(payload: Peephole) {
        val at: Vec3 = payload.at
        val into: Vec3 = payload.into
        /** The viewer's right and up on the surface, looking in. */
        val across: Vec3 = if (abs(into.y) > 0.9) Vec3(1.0, 0.0, 0.0) else into.cross(Vec3(0.0, 1.0, 0.0)).normalize()
        val up: Vec3 = across.cross(into)
        val kind = payload.kind
        val color = RgbColor(payload.color and 0xFFFFFF)
        val palette = color.shades(4, 0.4).map { it.packed }.toIntArray()
        val tip = color.shade(0.7).packed
        var age = 0
        var shutAt = Peephole.CUT_TICKS + Peephole.SWING_TICKS + payload.holdTicks
        val over get() = age > shutAt + Peephole.SHUT_TICKS + Peephole.SCAR_TICKS
        var looked = false
        var face: Face? = null
        /** The block it was cut in, and as it was then: a latch goes with the door it has opened. */
        var pos: BlockPos? = null
        var was: BlockState? = null
        /** In a shackle there is no wall to be cut: the round is smaller than on one. */
        val scale get() = if (kind == Kind.LATCH && face == null) 0.55 else 1.0

        fun cut(t: Float) = (t / Peephole.CUT_TICKS).coerceIn(0f, 1f)

        fun swing(t: Float): Float {
            val shut = (t - shutAt) / Peephole.SHUT_TICKS
            if (shut > 0f) return 1 - shut.coerceAtMost(1f).let { it * it }
            return 1 - (1 - ((t - Peephole.CUT_TICKS) / Peephole.SWING_TICKS).coerceIn(0f, 1f)).let { it * it * it }
        }

        fun scar(t: Float) = ((t - shutAt - Peephole.SHUT_TICKS) / Peephole.SCAR_TICKS).coerceIn(0f, 1f)
    }

    /** The block's face the hole is in: its texture, how the world lights it, and which of its pixels the hole's middle is at. */
    private class Face(val sprite: TextureAtlasSprite, val light: Int, val shade: Int, val cx: Int, val cy: Int)

    private val holes = mutableListOf<Hole>()

    val bending: Boolean get() = holes.any { it.kind != Kind.SPECK }

    fun accept(payload: Peephole) {
        if (payload.kind != Kind.SHUT) {
            holes += Hole(payload)
            return
        }
        for (hole in holes) if (hole.at.distanceToSqr(payload.at) < 1e-4) hole.shutAt = minOf(hole.shutAt, hole.age)
    }

    fun tick() {
        val level = Minecraft.getInstance().level
        holes.removeAll {
            it.age++
            it.over || (it.kind == Kind.LATCH && it.pos != null && level?.getBlockState(it.pos!!) != it.was)
        }
    }

    fun clear() = holes.clear()

    fun submit(context: LevelRenderContext) {
        if (holes.isEmpty()) return
        val minecraft = Minecraft.getInstance()
        val level = minecraft.level ?: return
        val camera = context.levelState().cameraRenderState.pos
        val partial = minecraft.deltaTracker.getGameTimeDeltaPartialTick(false)
        val all = holes.toList()
        for (hole in all) if (!hole.looked) {
            hole.looked = true
            hole.face = face(level, hole)
        }
        val out = context.submitNodeCollector()
        val poses = context.poseStack()

        val faced = all.filter { it.face != null && it.kind != Kind.SPECK }
        if (faced.isNotEmpty()) {
            // The block's own material: at rest the plate and the leaf cannot be told from the wall they are cut from. Under a
            // pack it is the entities': Iris widens the block vertex with elements only its own mesher fills, and the game
            // falls with "Missing elements in vertex".
            val packed = ShaderPacks.inUse
            val matter = if (packed) RenderTypes.entityCutout(faced.first().face!!.sprite.atlasLocation()) else RenderTypes.cutoutMovingBlock()
            out.submitCustomGeometry(poses, matter) { pose, buffer ->
                for (hole in faced) {
                    val pen = Pen(pose, buffer, camera, hole, hole.age + partial, packed)
                    if (hole.kind == Kind.MINE) plate(pen)
                    leaf(pen)
                }
            }
            out.submitCustomGeometry(poses, RenderTypes.entityCutout(faced.first().face!!.sprite.atlasLocation())) { pose, buffer ->
                for (hole in faced) dust(Pen(pose, buffer, camera, hole, hole.age + partial))
            }
        }
        val glowing = all.filter { it.kind != Kind.MINE }
        if (glowing.isNotEmpty()) {
            out.submitCustomGeometry(poses, RenderTypes.textBackground()) { pose, buffer ->
                for (hole in glowing) {
                    val pen = Pen(pose, buffer, camera, hole, hole.age + partial)
                    if (hole.kind == Kind.SPECK) speck(pen) else glow(pen)
                }
            }
        }
        val rimmed = all.filter { it.kind != Kind.SPECK }
        if (rimmed.isEmpty()) return
        out.submitCustomGeometry(poses, RenderTypes.textBackground()) { pose, buffer ->
            for (hole in rimmed) rim(Pen(pose, buffer, camera, hole, hole.age + partial))
        }
        if (!ShaderPacks.inUse && Refraction.ready) {
            out.submitCustomGeometry(poses, Refraction.TYPE) { pose, buffer ->
                for (hole in rimmed) if (hole.scale == 1.0) {
                    val t = hole.age + partial
                    val strength = (0.3f * hole.cut(t) + 0.7f * hole.swing(t)) * (1 - hole.scar(t))
                    Refraction.mouth(pose, buffer, camera, hole.at.subtract(hole.into.scale(AIR_LIFT)), hole.across, hole.up, Refraction.Kind.HOLE, strength, hole.tip, t / 60f)
                }
            }
        }
    }

    private class Pen(val pose: PoseStack.Pose, val buffer: VertexConsumer, val camera: Vec3, val hole: Hole, val t: Float, val packed: Boolean = false) {
        /** A place on the hole's surface, in pixels across and up from its middle, and [out] blocks out of it. */
        fun place(x: Double, y: Double, out: Double): Vec3 =
            hole.at.subtract(camera).add(hole.across.scale(x * hole.scale / 16)).add(hole.up.scale(y * hole.scale / 16)).subtract(hole.into.scale(out))
    }

    // ── What is cut out of the wall ─────────────────────────────────────────────────

    private fun face(level: ClientLevel, hole: Hole): Face? {
        val pos = BlockPos.containing(hole.at.add(hole.into.scale(0.1)))
        val state = level.getBlockState(pos)
        if (state.isAir) return null
        hole.pos = pos
        hole.was = state
        val face = Direction.getApproximateNearest(hole.into.reverse())
        val h = hole.at.dot(hole.across)
        val v = hole.at.dot(hole.up)
        return Face(
            Doors.faceSprite(state, face),
            LightCoordsUtil.getLightCoords(level, pos.relative(face)),
            (level.cardinalLighting().byFace(face) * 255).toInt(),
            ((h - floor(h)) * 16).roundToInt(), ((v - floor(v)) * 16).roundToInt(),
        )
    }

    /** A vertex of the wall's own matter at the texel corner ([px], [py]) of the block's face, [dark] of its light. */
    private fun Pen.wall(face: Face, at: Vec3, px: Double, py: Double, dark: Double = 1.0) {
        // The pack shades by the normal itself; the world's own shade on top would be a second one.
        val c = ((if (packed) 255 else face.shade) * dark).toInt().coerceIn(0, 255)
        buffer.addVertex(pose, at.x.toFloat(), at.y.toFloat(), at.z.toFloat())
            .setColor(0xFF shl 24 or (c shl 16) or (c shl 8) or c)
            .setUv(face.sprite.u((px / 16).toFloat()), face.sprite.v((1 - py / 16).toFloat()))
            .setLight(face.light)
        if (packed) {
            val out = hole.into.reverse()
            buffer.setOverlay(OverlayTexture.NO_OVERLAY).setNormal(pose, out.x.toFloat(), out.y.toFloat(), out.z.toFloat())
        }
    }

    /** The whole face of the block with the round left out, row by row, and the wall's thickness inside the round. */
    private fun plate(pen: Pen) = with(pen) {
        val face = hole.face ?: return
        fun strip(from: Int, to: Int, row: Int) {
            if (to <= from) return
            for ((a, b) in WINDING) {
                val x = (if (a == 0) from else to).toDouble()
                val y = (row + b).toDouble()
                wall(face, place(x - face.cx, y - face.cy, PLATE_LIFT), x, y)
            }
        }
        for (row in 0 until 16) {
            val j = row - face.cy
            val half = if (j in -RADIUS until RADIUS) HALF_WIDTH[j + RADIUS] else 0
            if (half == 0) strip(0, 16, row) else {
                strip(0, face.cx - half, row)
                strip(face.cx + half, 16, row)
            }
        }
        for ((i, j) in ROUND) for ((di, dj) in SIDES) {
            if (inside(i + di, j + dj)) continue
            // The edge between this pixel of the round and the wall beside it, running in.
            val ax = i + (if (di > 0) 1 else 0) + 0.0
            val ay = j + (if (dj > 0) 1 else 0) + 0.0
            val bx = if (di != 0) ax else ax + 1
            val by = if (dj != 0) ay else ay + 1
            val dark = if (dj > 0) 0.35 else if (dj < 0) 0.75 else 0.5
            val quad = listOf(Triple(ax, ay, 0.0), Triple(bx, by, 0.0), Triple(bx, by, DEPTH), Triple(ax, ay, DEPTH))
            // Seen from inside the round only, whichever way round that is: written both ways.
            for (order in listOf(quad, quad.reversed())) for ((x, y, deep) in order) {
                wall(face, place(x, y, PLATE_LIFT - deep / 16), x + face.cx + di * 0.5, y + face.cy + dj * 0.5, dark * (1 - 0.12 * deep))
            }
        }
    }

    /**
     * The round itself, on a hinge at its left: for the one looking it turns away from them, into the wall that is not there for
     * them; for everyone else there is a wall behind it, and it opens outwards.
     */
    private fun leaf(pen: Pen) = with(pen) {
        val face = hole.face ?: return
        val swing = hole.swing(t)
        val scar = hole.scar(t)
        if (hole.kind != Kind.MINE && (swing <= 0f || scar > 0f)) return
        val angle = swing * MAX_SWING
        val way = if (hole.kind == Kind.MINE) -1 else 1
        for ((i, j) in ROUND) {
            val corners = WINDING.map { (a, b) ->
                val reach = (i + a + RADIUS).toDouble()
                val x = -RADIUS + reach * cos(angle)
                Triple(place(x, (j + b).toDouble(), LEAF_LIFT + way * reach * sin(angle) / 16), (i + a + face.cx).toDouble(), (j + b + face.cy).toDouble())
            }
            for (order in listOf(corners, corners.reversed())) for ((p, px, py) in order) wall(face, p, px, py, 1 - 0.35 * swing)
        }
    }

    /** The wall's own grains drawn to the hole. */
    private fun dust(pen: Pen) = with(pen) {
        val face = hole.face ?: return
        val opens = Peephole.CUT_TICKS.toFloat()
        for (i in 0 until GRAINS) {
            val period = 12f + 10f * Doors.roll(i, 20)
            val since = t - opens - Doors.roll(i, 21) * period
            if (since < 0f) continue
            val turn = floor(since / period).toInt()
            if (opens + (Doors.roll(i, 21) + turn + 1) * period > hole.shutAt + 1) continue
            val k = since / period - turn
            val seed = i + turn * GRAINS
            val angle = Doors.roll(seed, 22) * 2 * PI
            val far = 6.0 + 7 * Doors.roll(seed, 23)
            val near = 1.0 - k * k * k
            val p = hole.at.add(hole.across.scale(cos(angle) * far * near / 16)).add(hole.up.scale(sin(angle) * far * near / 16))
                .subtract(hole.into.scale(0.02 + 0.10 * Doors.roll(seed, 24) * near))
            Doors.speck(pose, buffer, camera, p, (0.6f / 16) * (k * 6).coerceAtMost(1f), face.sprite, Doors.roll(seed, 25), Doors.roll(seed, 26), face.light)
        }
    }

    // ── Light ───────────────────────────────────────────────────────────────────────

    private fun Pen.pixel(x: Double, y: Double, size: Double, out: Double, rgb: Int, alpha: Float) {
        val argb = (alpha.coerceIn(0f, 1f) * 255).toInt() shl 24 or (rgb and 0xFFFFFF)
        for ((a, b) in WINDING) {
            val p = place(x + a * size, y + b * size, out)
            buffer.addVertex(pose, p.x.toFloat(), p.y.toFloat(), p.z.toFloat()).setColor(argb).setLight(LightCoordsUtil.FULL_BRIGHT)
        }
    }

    /** The crack runs round, stays as the edge of the little door, and goes out the way it came. */
    private fun rim(pen: Pen) = with(pen) {
        val last = (hole.cut(t) * RING.size).toInt()
        val first = (hole.scar(t) * RING.size).toInt()
        val alpha = if (t > hole.shutAt + Peephole.SHUT_TICKS) 0.55f else 0.95f
        for (n in first until last) {
            val (i, j) = RING[n]
            val wave = 1.5 + 1.5 * sin(n * 0.7 - t * 0.12)
            val rgb = if (last < RING.size && n >= last - 2) hole.tip else hole.palette[wave.toInt().coerceIn(0, 3)]
            pixel(i.toDouble(), j.toDouble(), 1.0, RIM_LIFT, rgb, alpha)
        }
    }

    /** What the others see in the round: the dark of a way in, a little lighter towards its depth, and sparks adrift in it. */
    private fun glow(pen: Pen) = with(pen) {
        val swing = hole.swing(t)
        if (swing <= 0f || hole.scar(t) > 0f) return
        for ((i, j) in ROUND) {
            // Open as far as the leaf has turned from it.
            if ((i + RADIUS + 0.5) / (2 * RADIUS) < 1 - swing) continue
            val r = sqrt((i + 0.5) * (i + 0.5) + (j + 0.5) * (j + 0.5)) / RADIUS
            val spark = Doors.roll((i + RADIUS) * 16 + j + RADIUS + (t / 5 + Doors.roll(i * 7 + j, 30)).toInt() * 512, 31) > 0.9f
            val rgb = if (spark) hole.tip else hole.color.shade(if (r < 0.4) -0.62 else if (r < 0.8) -0.76 else -0.88).packed
            pixel(i.toDouble(), j.toDouble(), 1.0, GLOW_LIFT, rgb, 1f)
        }
    }

    /** The far side: two pixels by two that glimmer, and a hint of a cross about them. Small, but there for whoever looks. */
    private fun speck(pen: Pen) = with(pen) {
        val swing = hole.swing(t) * (1 - hole.scar(t))
        if (swing <= 0.02f) return
        val beat = 0.8f + 0.2f * sin(t * 0.23f) * sin(t * 0.071f + 1)
        val half = 1.0 * swing
        for (arm in listOf(-2.0 to -0.5, 1.0 to -0.5, -0.5 to -2.0, -0.5 to 1.0)) pixel(arm.first, arm.second, 1.0, GLOW_LIFT, hole.color.packed, 0.55f * beat * swing)
        pixel(-half, -half, 2 * half, RIM_LIFT, hole.tip, beat)
    }

    // ── The round, in pixels ────────────────────────────────────────────────────────

    private const val RADIUS = 3

    private fun inside(i: Int, j: Int) = (i + 0.5) * (i + 0.5) + (j + 0.5) * (j + 0.5) < RADIUS * RADIUS

    private val ROUND = (-RADIUS until RADIUS).flatMap { i -> (-RADIUS until RADIUS).filter { inside(i, it) }.map { i to it } }

    /** How far the round reaches to either side in each of its rows. */
    private val HALF_WIDTH = IntArray(2 * RADIUS) { j -> (0 until RADIUS).count { inside(it, j - RADIUS) } }

    /** The pixels just outside it, in order from the bottom round to the bottom. */
    private val RING = (-RADIUS - 1..RADIUS).flatMap { i -> (-RADIUS - 1..RADIUS).map { i to it } }
        .filter { (i, j) -> !inside(i, j) && ((-1..1).any { a -> inside(i + a, j) } || (-1..1).any { b -> inside(i, j + b) }) }
        .sortedBy { (i, j) -> (atan2(i + 0.5, -(j + 0.5)) + 2 * PI) % (2 * PI) }

    private val WINDING = arrayOf(0 to 0, 1 to 0, 1 to 1, 0 to 1)
    private val SIDES = arrayOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)
    private const val GRAINS = 12

    /** Pixels of the wall's thickness shown inside the round. */
    private const val DEPTH = 2.0
    private const val PLATE_LIFT = 0.002
    private const val AIR_LIFT = 0.003
    private const val GLOW_LIFT = 0.004
    private const val LEAF_LIFT = 0.005
    private const val RIM_LIFT = 0.006
    private const val MAX_SWING = 80 * PI / 180
}
