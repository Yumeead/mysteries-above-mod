package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import me.vangoo.mysteries.client.render.Waters.Companion.ease
import me.vangoo.mysteries.client.render.arts.chance
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.util.ARGB
import net.minecraft.util.LightCoordsUtil
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.CollisionContext
import kotlin.math.floor
import kotlin.math.sin

/**
 * Ground the sea has been over: all of it, not a puddle here and there. A film of water runs off first, then the ground stays
 * dark and damp and dries from the edges in, pixel by pixel. It lies on the tops of blocks, runs down the sides of steps, and
 * climbs a wall that a wave broke upon.
 *
 * Kept as squares a quarter of a block wide, each inside one face of one block, so no relief tears it.
 */
internal object Damp {

    private data class Key(val x: Int, val y: Int, val z: Int, val side: Direction)

    /** [corner]: the lower left one as it is looked at; [across] and [along]: its two edges; [strength]: the less, the sooner it is dry. */
    private class Square(val corner: Vec3, val across: Vec3, val along: Vec3, val side: Direction, val u: Float, val v: Float, val light: Int, var strength: Float, val born: Int) {
        var wet = born

        /** Till when a film without any friction lies on it ([Slick]). */
        var slick = Int.MIN_VALUE

        /** Ticks: some of the ground holds water longer. Without it the sheet, which comes round every few blocks, would dry in one pattern over and over. */
        val late = (13 * sin(corner.x * 0.9 + corner.z * 1.3) + 11 * sin(corner.z * 2.1 - corner.x * 1.7 + corner.y)).toFloat()
    }

    private val squares = HashMap<Key, Square>()
    private var now = 0

    fun tick() {
        now++
        squares.values.removeIf { left(it, now.toFloat()) <= 0f && now > it.wet }
    }

    fun clear() = squares.clear()

    /** Water is over the ground at ([x], [z]), which is somewhere about the height [near]. Water that only lies there and soaks in has no [flows]: it wets what was dry, and holds nothing back from drying. */
    fun touch(level: ClientLevel, x: Double, z: Double, near: Double, strength: Float, flows: Boolean, slick: Boolean = false) {
        val (i, k) = floor(x / SIZE).toInt() to floor(z / SIZE).toInt()
        // One floor of a house at a time is enough: the height is no part of the key.
        val known = squares[Key(i, 0, k, Direction.UP)]
        if (known != null) {
            if (flows) known.wet = now
            known.strength = maxOf(known.strength, strength)
            if (slick) known.slick = now + SLICK
            return
        }
        if (squares.size > MOST) return
        val height = ground(level, i, k, near) ?: return
        put(level, Key(i, 0, k, Direction.UP), Vec3(i * SIZE, height, (k + 1) * SIZE), strength, now)
        if (slick) squares[Key(i, 0, k, Direction.UP)]?.slick = now + SLICK
        for (side in Direction.Plane.HORIZONTAL) {
            val below = ground(level, i + side.stepX, k + side.stepZ, near) ?: (height - RUNS)
            var top = height
            // It runs down in trickles, some longer than others.
            val far = RUNS * (0.45 + 0.55 * chance(i * 3 + side.stepX, k * 3 + side.stepZ, 5))
            while (top - below > 0.05 && height - top < far) {
                val low = maxOf(below, top - SIZE)
                trickle(level, i, k, side, low, top - low, strength * (1 - 0.6 * (height - top) / RUNS).toFloat())
                top = low
            }
        }
    }

    private fun trickle(level: ClientLevel, i: Int, k: Int, side: Direction, low: Double, tall: Double, strength: Float) {
        val right = across(side)
        // From the middle of the square out to its face, then to the left end of it.
        val at = Vec3((i + 0.5) * SIZE, low, (k + 0.5) * SIZE).add(side.unitVec3.scale(SIZE / 2)).add(right.scale(-SIZE / 2))
        put(level, Key(i, floor(low * 16).toInt(), k, side), at, strength, now + 2, tall)
    }

    /** A wave broke upon what stands before [from] on its [way]: it is wet as high as the water was thrown. */
    fun wall(level: ClientLevel, from: Vec3, way: Vec3, floor: Double, half: Double = 1.6, thrown: Double = THROWN) {
        val aside = Vec3(-way.z, 0.0, way.x)
        val many = (half / SIZE / 0.9).toInt()
        for (a in -many..many) {
            val off = a * SIZE * 0.9
            val high = thrown * (1 - 0.56 * (off / half) * (off / half)) * (0.6 + 0.4 * chance(a, from.x.toInt(), 3))
            var y = floor + SIZE / 2
            while (y - floor < high) {
                val share = ((y - floor) / high).toFloat()
                face(level, Vec3(from.x, y, from.z).add(aside.scale(off)).add(way.scale(-0.8)), way, 1f - 0.6f * share * share, now + ((y - floor) * 2.5).toInt())
                y += SIZE
            }
        }
    }

    /** What stands in the way of a jet from [start] going [way] is wet where it strikes. */
    private fun face(level: ClientLevel, start: Vec3, way: Vec3, strength: Float, born: Int) {
        val hit = level.clip(ClipContext(start, start.add(way.scale(2.4)), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()))
        val side = hit.direction
        if (hit.type == HitResult.Type.MISS || hit.isInside || !side.axis.isHorizontal) return
        val on = hit.location
        fun low(v: Double) = floor(v / SIZE) * SIZE
        val right = across(side)
        // The grid runs along the face; its own plane is where the ray has met it.
        val corner = if (side.axis == Direction.Axis.X) Vec3(on.x, low(on.y), low(on.z) + if (right.z < 0) SIZE else 0.0)
        else Vec3(low(on.x) + if (right.x < 0) SIZE else 0.0, low(on.y), on.z)
        put(level, Key(floor(on.x * 16 + side.stepX * 0.1).toInt(), floor(on.y / SIZE).toInt() * 4, floor(on.z / SIZE).toInt() * 4, side), corner, strength, born)
    }

    /** Water spreads over a surface at [at] that faces [side], out to [radius], a block in [slow] ticks. */
    fun spread(level: ClientLevel, at: Vec3, side: Vec3, radius: Double, slow: Double) {
        val flat = kotlin.math.abs(side.y) > 0.5
        val aside = if (flat) Vec3(1.0, 0.0, 0.0) else Vec3(-side.z, 0.0, side.x)
        val up = if (flat) Vec3(0.0, 0.0, 1.0) else Vec3(0.0, 1.0, 0.0)
        val many = (radius / STEP).toInt()
        for (a in -many..many) for (b in -many..many) {
            val far = kotlin.math.hypot(a * STEP, b * STEP)
            if (far > radius * (0.86 + 0.14 * chance(a, b, 7))) continue
            val on = at.add(aside.scale(a * STEP)).add(up.scale(b * STEP))
            val strength = (1 - 0.5 * (far / radius) * (far / radius)).toFloat()
            if (flat) touch(level, on.x, on.z, at.y, strength, flows = true) else face(level, on.add(side.scale(0.8)), side.scale(-1.0), strength, now + (far * slow).toInt())
        }
    }

    private const val STEP = 0.2

    private fun across(side: Direction): Vec3 = if (side == Direction.UP) Vec3(1.0, 0.0, 0.0) else Vec3(0.0, 1.0, 0.0).cross(side.unitVec3)

    private fun put(level: ClientLevel, key: Key, corner: Vec3, strength: Float, born: Int, tall: Double = SIZE) {
        if (key in squares) return
        val right = across(key.side)
        val along = if (key.side == Direction.UP) Vec3(0.0, 0.0, -1.0) else Vec3(0.0, 1.0, 0.0)
        // Where on the sheet it is follows from where in the world it is, so neighbours make one picture.
        fun wrap(v: Double) = ((v / TILE) - floor(v / TILE)).toFloat()
        val light = LightCoordsUtil.getLightCoords(level, BlockPos.containing(corner.add(right.scale(SIZE / 2)).add(along.scale(tall / 2)).add(key.side.unitVec3.scale(0.2))))
        squares[key] = Square(corner.add(key.side.unitVec3.scale(OVER)), right.scale(SIZE), along.scale(tall), key.side, wrap(corner.dot(right)), wrap(-corner.dot(along)), light, strength, born)
    }

    /** The top of the ground in a square; `null`: there is none near, or it is water already. */
    private fun ground(level: ClientLevel, i: Int, k: Int, near: Double): Double? {
        val (x, z) = (i + 0.5) * SIZE to (k + 0.5) * SIZE
        val hit = level.clip(ClipContext(Vec3(x, near + 1.2, z), Vec3(x, near - 5, z), ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, CollisionContext.empty()))
        if (hit.type == HitResult.Type.MISS || hit.isInside || !level.getFluidState(hit.blockPos).isEmpty) return null
        return hit.location.y
    }

    // ── Drawing ─────────────────────────────────────────────────────────────

    /** How wet it still is: 1 and more, all of it; 0, dry. */
    private fun left(square: Square, time: Float): Float = square.strength * 1.6f - ((time - square.wet - HOLDS - square.late) / DRIES).coerceAtLeast(0f)

    fun submit(context: LevelRenderContext) {
        if (squares.isEmpty()) return
        val camera = context.levelState().cameraRenderState.pos
        val time = now + Minecraft.getInstance().deltaTracker.getGameTimeDeltaPartialTick(false)
        val states = squares.values.filter { time >= it.born }.groupBy { square ->
            (left(square, time) * ease(((time - square.born + 1) / 4).toDouble()).toFloat() * Waters.DAMPS).toInt().coerceAtMost(Waters.DAMPS) - 1
        }
        // Under the water that is still there: a wave one can see through stands on wet ground.
        val collector = context.submitNodeCollector().order(-1)
        val pack = ShaderPacks.inUse
        for ((state, lot) in states) {
            if (state < 0) continue
            collector.submitCustomGeometry(context.poseStack(), RenderTypes.entityTranslucent(Waters.Stuff.damp[state])) { pose, buffer ->
                for (square in lot) {
                    val film = 1 - ease(((time - square.wet) / FILM).toDouble()).toFloat()
                    val thick = if (pack) 0.62f + 0.08f * film else 0.5f + 0.14f * film
                    write(square, camera, pose, buffer, ARGB.color((thick * 255).toInt(), blend(SOIL, SEA, film)))
                }
            }
        }
        // What is slick shines, and the shine glides over it: nothing holds on there.
        val shining = squares.values.filter { time < it.slick }
        if (shining.isNotEmpty()) context.submitNodeCollector().submitCustomGeometry(context.poseStack(), RenderTypes.entityTranslucent(Waters.Stuff.water)) { pose, buffer ->
            for (square in shining) {
                val there = ease(((square.slick - time) / 14).toDouble()) * ease(((time - square.wet - 3) / 8).toDouble())
                write(square, camera, pose, buffer, ARGB.color((there * 105).toInt(), 0x9FD8DC), 0.004, 1f, time * 0.006f)
                val glint = kotlin.math.sin(square.corner.x * 1.1 + square.corner.z * 1.7 + 2.2 * kotlin.math.sin(square.corner.x * 0.35 - square.corner.z * 0.5) - time * 0.13)
                if (glint > 0.72) write(square, camera, pose, buffer, ARGB.color((there * 420 * (glint - 0.72)).toInt().coerceAtMost(130), 0xF4FFFF), 0.007, 0.5f, time * 0.02f)
            }
        }
        // The last of its foam, drawn after it over the ground as it runs off.
        val foamy = squares.values.filter { time >= it.born && time - it.wet < FROTHS }
        for ((state, lot) in foamy.groupBy { ((1 - (time - it.wet) / FROTHS) * 3).toInt().coerceIn(0, 2) }) {
            context.submitNodeCollector().submitCustomGeometry(context.poseStack(), RenderTypes.entityCutout(Waters.Stuff.foam[state])) { pose, buffer ->
                for (square in lot) write(square, camera, pose, buffer, -1, 0.006, 2f)
            }
        }
    }

    private fun write(square: Square, camera: Vec3, pose: PoseStack.Pose, buffer: VertexConsumer, colour: Int, over: Double = 0.0, fine: Float = 1f, glide: Float = 0f) {
        val n = square.side.unitVec3
        val at = square.corner.subtract(camera).add(n.scale(over))
        val (w, h) = (SIZE / TILE).toFloat() to (square.along.length() / TILE).toFloat()
        fun corner(p: Int, q: Int) {
            buffer.addVertex(pose, (at.x + square.across.x * p + square.along.x * q).toFloat(), (at.y + square.across.y * p + square.along.y * q).toFloat(), (at.z + square.across.z * p + square.along.z * q).toFloat())
                .setColor(colour).setUv((square.u + w * p) * fine + glide, (square.v - h * q) * fine).setOverlay(OverlayTexture.NO_OVERLAY).setLight(square.light).setNormal(pose, n.x.toFloat(), n.y.toFloat(), n.z.toFloat())
        }
        corner(0, 0); corner(1, 0); corner(1, 1); corner(0, 1)
    }

    /** Ticks: a wave is over a place for a few before it is behind it. */
    private const val SLICK = me.vangoo.mysteries.net.payload.TyrantShape.Wave.SLICK
    private const val SIZE = 0.25
    /** Blocks to one round of the sheet: sixteen pixels to a block. */
    private const val TILE = 4.0
    private const val OVER = 0.008
    private const val MOST = 6000
    /** How far down the side of a step it runs, and how high up a wall it is thrown. */
    private const val RUNS = 1.6
    private const val THROWN = 2.3

    /** Ticks: the film is gone, the foam is gone, the ground stays wet all over, and then dries; in all about as long as a wet body does (`Soaked`). */
    private const val FILM = 52f
    private const val FROTHS = 16f
    private const val HOLDS = 60f
    private const val DRIES = 85f

    private const val SOIL = 0x0E2B36
    private const val SEA = 0x3C8792
}
