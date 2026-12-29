package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.pipeline.BlendFunction
import com.mojang.blaze3d.pipeline.ColorTargetState
import com.mojang.blaze3d.pipeline.DepthStencilState
import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.platform.CompareOp
import com.mojang.blaze3d.platform.NativeImage
import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import me.vangoo.mysteries.client.render.arts.chance
import me.vangoo.mysteries.modId
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.BindGroupLayouts
import net.minecraft.client.renderer.OrderedSubmitNodeCollector
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.renderer.rendertype.RenderSetup
import net.minecraft.client.renderer.rendertype.RenderType
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.core.BlockPos
import net.minecraft.resources.Identifier
import net.minecraft.util.ARGB
import net.minecraft.util.LightCoordsUtil
import net.minecraft.util.RandomSource
import net.minecraft.world.phys.Vec3
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The Tyrant's water: one unbroken body with depth to it, built anew every frame ([BodyMesh]). Where it is thick it is dark
 * as a stormy sea, where it is drawn thin it lets the light through; foam lies on it in torn pixels, and there is more of it
 * or less, never a layer switched on. Its stuff runs along it, so no part of it stands still.
 *
 * [camera] is where the eye is; everything is kept relative to [origin], which is where [submit] puts it.
 */
internal class Waters(private val origin: Vec3, camera: Vec3) {

    private val body = BodyMesh()
    private val foam = BodyMesh()
    private val drops = Mesh()
    private val eye = Vector3f((camera.x - origin.x).toFloat(), (camera.y - origin.y).toFloat(), (camera.z - origin.z).toFloat())

    /** A sheet or a tube of water. [thin]: 0 the deep, 1 light shines through; [froth]: how much foam lies there. */
    private class Skin(rows: Int, cols: Int) {
        val water = BodyMesh.Grid(rows, cols)
        val froth = FloatArray(rows * cols)

        fun set(i: Int, j: Int, x: Double, y: Double, z: Double, u: Double, v: Double, thin: Double, foam: Double) {
            val k = i * water.cols + j
            water.p[k * 3] = x.toFloat(); water.p[k * 3 + 1] = y.toFloat(); water.p[k * 3 + 2] = z.toFloat()
            water.uv[k * 2] = u.toFloat(); water.uv[k * 2 + 1] = v.toFloat()
            water.at[k] = thin.toFloat().coerceIn(0f, 1f)
            froth[k] = foam.toFloat().coerceIn(0f, 1f)
        }
    }

    private fun add(skin: Skin, closed: Boolean, bare: Boolean = false) {
        if (!bare) body.add(skin.water, closed)
        if (skin.froth.all { it < 0.03f }) return
        // The foam lies a hair nearer to the eye than the water under it, whichever side of the sheet is looked at.
        val g = skin.water
        val over = BodyMesh.Grid(g.rows, g.cols)
        val way = Vector3f()
        for (k in g.at.indices) {
            way.set(eye).sub(g.p[k * 3], g.p[k * 3 + 1], g.p[k * 3 + 2])
            val near = LIFT / way.length().coerceAtLeast(0.1f)
            over.p[k * 3] = g.p[k * 3] + way.x * near; over.p[k * 3 + 1] = g.p[k * 3 + 1] + way.y * near; over.p[k * 3 + 2] = g.p[k * 3 + 2] + way.z * near
            over.uv[k * 2] = g.uv[k * 2] * 2; over.uv[k * 2 + 1] = g.uv[k * 2 + 1] * 1.4f
            over.at[k] = skin.froth[k]
        }
        foam.add(over, closed)
    }

    // ── Shapes ──────────────────────────────────────────────────────────────

    /**
     * A breaking wave, its front [wide] blocks across at [at], going [way], [high] at its best. [life] is the whole of it: 0 still
     * ground, 0.35 a steep hill, 0.6 the lip hangs over, 0.72 it falls, 1 a film. [ground]: how high the ground is at a place.
     * [run]: how far its stuff has gone back over it. A swell that travels passes *through* the water: carried along with it, the water would make it a thing
     * that is dragged. [roll] 0 → 1: its lip keeps lapping over along the front, and it throws water to its sides.
     * [deep]: how long it is from back to front for its height; a wall of water is steeper than a swell.
     * [there]: how much of it there is at a place across it, for one that parts round what it does not go over.
     * [touch]: told of every place it is over, and how near the middle of it that is, 0 → 1.
     */
    fun wave(at: Vec3, way: Vec3, wide: Double, high: Double, life: Double, age: Double, seed: Int, ground: (Double, Double) -> Double, run: Double = -age * 0.075, roll: Double = 0.0, deep: Double = high * 0.82, there: (Double) -> Double = { 1.0 }, touch: ((Double, Double, Double) -> Unit)? = null) {
        val side = Vec3(-way.z, 0.0, way.x)
        val cols = (wide / CELL).toInt().coerceAtLeast(6) + 1
        val rows = (WAVE_POINTS - 1) * PER + 1
        val skin = Skin(rows, cols)
        val z = DoubleArray(WAVE_POINTS); val y = DoubleArray(WAVE_POINTS); val f = DoubleArray(WAVE_POINTS)
        for (j in 0 until cols) {
            val x = wide * (j / (cols - 1.0) - 0.5)
            val edge = 1 - abs(2 * x / wide)
            val rise = ease(edge * 2.6)
            // No two places along the front are at the same moment of it, and the ends lag behind.
            val ripple = 0.5 * sin(x * 1.3 + seed) + 0.3 * sin(x * 2.9 + age * 0.09 + seed * 2)
            val lap = roll * (0.075 * sin(x * 1.7 - age * 0.42 + seed) + 0.03 * sin(x * 3.7 + age * 0.61))
            val own = (life + 0.035 * ripple * ease(life * 4) + lap - 0.07 * (1 - rise)).coerceIn(0.0, 1.0)
            profile(own, z, y, f)
            val open = there(x)
            val tall = high * rise * open * (1 + 0.1 * ripple + 0.07 * roll * sin(age * 0.37 - x * 1.1))
            var far = 0.0
            var last = Vec3.ZERO
            for (i in 0 until rows) {
                val s = i / PER.toDouble()
                // The ends are drawn in to the middle of it, unevenly: water has no corners.
                val round = (0.12 + 0.88 * sqrt(rise)) * (1 + 0.1 * sin(x * 2.1 + seed) + 0.05 * sin(x * 5.7))
                val pz = (spline(z, s) - 0.1) * round * deep - (1 - rise) * 0.36 * deep
                val py = spline(y, s).coerceAtLeast(0.0)
                val gx = at.x + side.x * x + way.x * pz
                val gz = at.z + side.z * x + way.z * pz
                touch?.invoke(gx, gz, rise * ease((minOf(i, rows - 1 - i) + 2) / 6.0))
                // Over the edge of a step it falls outside of the block: cut across the corner it would come out of the wall in fangs.
                val floor = maxOf(ground(gx, gz), maxOf(ground(gx + LEDGE, gz), ground(gx - LEDGE, gz)), maxOf(ground(gx, gz + LEDGE), ground(gx, gz - LEDGE)))
                // What is high up does not know of every step below it.
                val even = (ground(gx + way.x * 0.6, gz + way.z * 0.6) + ground(gx - way.x * 0.6, gz - way.z * 0.6) + ground(gx + side.x * 0.5, gz + side.z * 0.5) + ground(gx - side.x * 0.5, gz - side.z * 0.5)) / 4
                val lift = ease(py * 2.2)
                val p = Vec3(gx - origin.x, floor + (even - floor) * lift + 0.02 + tall * py + 0.03 * lift * sin(x * 4.1 + s * 1.7 - age * 0.35) + 0.075 * roll * ease(py * 4) * sin((far + run) * 3.4 + x * 1.3) - origin.y, gz - origin.z)
                if (i > 0) far += p.distanceTo(last)
                last = p
                val froth = spline(f, s) * (0.35 + 0.65 * rise) * (0.86 + 0.24 * sin(x * 2.3 + s + seed)) + (if (rise < 0.6 && own in 0.05..0.97) 0.4 * (0.6 - rise) else 0.0) + 0.9 * (1 - open) * ease(open * 5)
                val thin = 0.16 + 0.75 * ease((py - 0.62) * 2.4) + 0.5 * ease((own - 0.8) * 5)
                skin.set(i, j, p.x, p.y, p.z, x / TILE, (far + run) / TILE, thin, froth + roll * 0.4 * ease(py * 3) * (sin((far + run) * 2.3 + x * 2.6) - 0.35).coerceAtLeast(0.0))
            }
        }
        add(skin, closed = false)
        spray(at, way, side, wide, high, life, age, seed, ground)
        if (roll > 0) wash(at, way, side, wide, high, roll, age, seed, ground)
    }

    /** What a swell on its way throws out to both sides from under its front; the wave goes on, and the drops are left behind. */
    private fun wash(at: Vec3, way: Vec3, side: Vec3, wide: Double, high: Double, roll: Double, age: Double, seed: Int, ground: (Double, Double) -> Double) {
        for (i in 0 until (wide * 20).toInt()) {
            val beat = age / (8.0 + 5 * chance(i, 11, seed)) + chance(i, 12, seed)
            val n = floor(beat).toInt()
            val t = beat - n
            if (chance(i, n, 13) > roll) continue
            val hand = if (i % 2 == 0) 1.0 else -1.0
            val p = at.add(side.scale(hand * (wide * (0.3 + 0.14 * chance(i, n, 14)) + 0.75 * t))).add(way.scale(0.35 * high - 0.9 * chance(i, n, 15) - 2.4 * t))
            drop(Vec3(p.x, ground(p.x, p.z) + 0.05 + (0.35 + 0.5 * chance(i, n, 16)) * high * (2.6 * t - 2.9 * t * t).coerceAtLeast(0.0), p.z), (if (chance(i, n, 17) > 0.75f) 2 else 1) * (1 - 0.5 * t) / 16)
        }
    }

    /** What the lip throws off as it falls: pixels of foam, each on its own arc. */
    private fun spray(at: Vec3, way: Vec3, side: Vec3, wide: Double, high: Double, life: Double, age: Double, seed: Int, ground: (Double, Double) -> Double) {
        val much = ease((life - 0.3) * 4) * (1 - ease((life - 0.78) * 6))
        if (much <= 0.0) return
        val crash = ease((life - 0.62) * 9)
        for (i in 0 until (wide * 16).toInt()) {
            val span = 7.0 + 7 * chance(i, 1, seed)
            val beat = age / span + chance(i, 2, seed)
            val n = floor(beat).toInt()
            val t = beat - n
            if (chance(i, n, 3) > much) continue
            val x = wide * 0.9 * (chance(i, n, 4) - 0.5)
            val out = 0.5 * crash + 0.35 + (0.5 + crash) * chance(i, n, 5) * t
            val up = high * (1.0 - 0.7 * crash) + (0.5 + 1.1 * crash) * chance(i, n, 6) * high * (t * 1.9 - 2.6 * t * t)
            val p = at.add(side.scale(x)).add(way.scale(out * high * 0.8))
            drop(Vec3(p.x, maxOf(ground(p.x, p.z) + 0.04, ground(at.x, at.z) + up), p.z), (if (chance(i, n, 7) > 0.7f) 2 else 1) * (1 - 0.4 * t) / 16)
        }
    }

    /**
     * A wall of water standing in an arc: [at] says where its foot is, so far from the middle of it. It comes up from its middle
     * outwards in [rises] ticks, and its water runs down both its faces for as long as it stands. [sinks] 0 → 1: it goes down
     * again; [over] 0 → 1: it leans [way] as it does, as a wave about to break. [dent]: how far it is pressed [way] at a place so
     * far along it and so high, and how much foam there is about that.
     */
    fun curtain(at: (Double) -> Vec3, way: Vec3, wide: Double, high: Double, age: Double, rises: Int, sinks: Double, over: Double, seed: Int, ground: (Double, Double) -> Double, dent: (Double, Double) -> Pair<Double, Double> = { _, _ -> 0.0 to 0.0 }) {
        val cols = (wide / CELL).toInt() + 1
        val half = 15
        val rows = half * 2 + 1
        val skin = Skin(rows, cols)
        for (j in 0 until cols) {
            // From the right to the left, or its faces would look inwards.
            val x = wide * (0.5 - j / (cols - 1.0))
            val edge = 1 - abs(2 * x / wide)
            val up = ease((age - 5 * (1 - edge)) / rises) * (1 - sinks)
            // It leaps a little over its height, and settles.
            val leap = 1 + 0.16 * sin(PI * ((age - rises * 0.7) / 8).coerceIn(0.0, 1.0))
            val tall = high * up * leap * (0.55 + 0.45 * ease(edge * 4)) * (1 + 0.045 * sin(x * 2.3 + age * 0.21 + seed) + 0.03 * sin(x * 5.1 - age * 0.34))
            val foot = at(x)
            val floor = maxOf(ground(foot.x, foot.z), foot.y - 1)
            for (i in 0 until rows) {
                // Up its front, over the lip and down its back.
                val s = i / half.toDouble() - 1
                val h = 1 - abs(s)
                val face = if (s < 0) 1.0 else -1.0
                val body = (0.17 + 0.2 * ease((0.16 - h) / 0.16) + 0.05 * sin(h * 6 - age * 0.3 + x * 1.4)) * ease((1 - h) * 9) * ease(edge * 7)
                val lean = over * h * h * high * 0.75 + 0.07 * sin(h * 3.1 + age * 0.17 + x * 0.8) * h
                val y = floor + 0.02 + tall * h * (1 - 0.35 * over * h)
                val (pressed, foams) = dent(x, y)
                val p = foot.add(way.scale(face * body + lean + pressed))
                val froth = 0.95 * ease((h - 0.86) * 9) + 0.85 * ease((0.13 - h) * 11) + 0.55 * ease((0.1 - edge) * 12) + 0.5 * over * h + 0.42 * (sin(x * 3.7 + 0.8 * sin(h * 5 + age * 0.12) + seed) - 0.62).coerceAtLeast(0.0) * 2 + 0.6 * (1 - ease(age / (rises + 5))) + foams
                skin.set(i, j, p.x - origin.x, y - origin.y, p.z - origin.z, x / TILE, (tall * h + age * 0.11) / TILE, 0.5 + 0.35 * h + 0.25 * sin(x * 2.9 + seed), froth)
            }
        }
        add(skin, closed = false)
    }

    /** One pixel of foam, or of water by its [rgb], turned to the eye. */
    fun drop(at: Vec3, size: Double, rgb: Int = 0xFFFFFF) {
        val p = Vector3f((at.x - origin.x).toFloat(), (at.y - origin.y).toFloat(), (at.z - origin.z).toFloat())
        val toward = Vector3f(eye).sub(p)
        // Right at the eye a pixel is a wall.
        if (toward.length() < 1.4f) return
        toward.normalize()
        val right = Vector3f(0f, 1f, 0f).cross(toward).normalize((size / 2).toFloat())
        val up = Vector3f(toward).cross(right).normalize((size / 2).toFloat())
        // Lit from above whichever way it is turned: a drop in shade is a crumb of stone.
        drops.quad(Vector3f(p).sub(right).sub(up), Vector3f(p).add(right).sub(up), Vector3f(p).add(right).add(up), Vector3f(p).sub(right).add(up), floatArrayOf(0f, 0.06f, 0.06f, 0.06f, 0.06f, 0f, 0f, 0f), rgb, n = Vector3f(0f, 1f, 0f))
    }

    /**
     * Water running in a strand through [path]; [thick] is asked at every share of its length, [froth] too. It wavers across,
     * never quite round, and its stuff goes [run] blocks a tick.
     */
    fun strand(path: List<Vec3>, age: Double, run: Double = 0.16, froth: (Double) -> Double = { 0.0 }, thick: (Double) -> Double) {
        if (path.size < 3) return
        val cols = 9
        val rows = (path.size - 1) * 3 + 1
        val skin = Skin(rows, cols)
        var far = 0.0
        var last = path[0]
        var side = Vec3(1.0, 0.0, 0.0)
        for (i in 0 until rows) {
            val s = i / 3.0
            val p = along(path, s)
            val way = along(path, s + 0.2).subtract(along(path, s - 0.2)).let { if (it.lengthSqr() < 1e-9) Vec3(0.0, 1.0, 0.0) else it.normalize() }
            // The frame is carried along, not taken from the sky, or it would flip where the strand stands upright.
            side = side.subtract(way.scale(side.dot(way))).let { if (it.lengthSqr() < 1e-6) way.cross(Vec3(0.0, 0.0, 1.0)) else it }.normalize()
            val rise = way.cross(side)
            far += p.distanceTo(last)
            last = p
            val q = i / (rows - 1.0)
            val r = thick(q)
            for (j in 0 until cols) {
                val a = 2 * PI * j / (cols - 1)
                val lump = r * (1 + 0.18 * sin(a * 2 + far * 3.1 - age * 0.5) + (0.2 * sin(far * 5.3 - age * 0.8) + 0.12 * sin(far * 11.7 - age * 1.3)) * ease(far * 2))
                val o = p.add(side.scale(cos(a) * lump)).add(rise.scale(sin(a) * lump)).subtract(origin)
                // Light lies along its upper side in a broken streak.
                val shine = 0.42 * ease((o.y + origin.y - p.y) / r.coerceAtLeast(1e-4) * 3 - 1.9)
                skin.set(i, j, o.x, o.y, o.z, j / (cols - 1.0) * 0.5, (far * 0.6 - age * run) / TILE, 0.95 - 1.6 * r, froth(q) + shine)
            }
        }
        add(skin, closed = true)
    }

    /** Foam alone, in a strip of [count] places on the face of other water: [at] its middle, [half] half its width, [much] how thick it lies. */
    fun froth(count: Int, at: (Int) -> Vec3, half: (Int) -> Vec3, much: (Int) -> Double) {
        val skin = Skin(count, 3)
        for (i in 0 until count) for (j in 0..2) {
            val p = at(i).add(half(i).scale(j - 1.0)).subtract(origin)
            skin.set(i, j, p.x, p.y, p.z, (at(i).x + half(i).x * j) / TILE, (at(i).z + half(i).z * j) / TILE, 1.0, much(i) * if (j == 1) 1.0 else 0.45)
        }
        add(skin, closed = false, bare = true)
    }

    /** Water lying on the ground round [at], its rim ragged and foaming; [grown] 0 → 1 it spreads, and it goes as it came. */
    fun pool(at: Vec3, radius: Double, age: Double, grown: Double, seed: Int, ground: (Double, Double) -> Double) {
        if (grown <= 0.02) return
        val (rows, cols) = 9 to 29
        val skin = Skin(rows, cols)
        for (i in 0 until rows) for (j in 0 until cols) {
            val a = 2 * PI * j / (cols - 1)
            val q = i / (rows - 1.0)
            val r = radius * grown * q * (1 + 0.16 * sin(a * 3 + seed) + 0.1 * sin(a * 5 - seed * 2.0) + 0.02 * sin(a * 7 + age * 0.2))
            val (x, z) = at.x + cos(a) * r to at.z + sin(a) * r
            val y = maxOf(ground(x, z), maxOf(ground(x + LEDGE, z), ground(x - LEDGE, z)), maxOf(ground(x, z + LEDGE), ground(x, z - LEDGE)))
            skin.set(i, j, x - origin.x, y + 0.025 + 0.02 * (1 - q) * sin(q * 14 - age * 0.5) - origin.y, z - origin.z, (x - at.x) / TILE, (z - at.z) / TILE - age * 0.01, 0.75, 0.55 * ease((q - 0.75) * 4))
        }
        add(skin, closed = true)
    }

    /**
     * Surf running round [at] at about [radius]: three crests chase one another, each steep before and long behind, [high] at
     * the top, leaning outwards as they go.
     */
    fun surf(at: Vec3, radius: Double, high: Double, age: Double, seed: Int, ground: (Double, Double) -> Double) {
        val (rows, cols) = SURF.size to 73
        val skin = Skin(rows, cols)
        for (j in 0 until cols) {
            val a = 2 * PI * j / (cols - 1)
            // 0 → 1 over one crest: up in the first fifth of it, down over the rest.
            val s = (a * 3 / (2 * PI) + age * 0.045 + seed * 0.37).let { it - floor(it) }
            val rise = ease(s / 0.22) * (1 - ease((s - 0.22) / 0.78))
            val y = high * (0.07 + 0.93 * rise) * (1 + 0.12 * sin(a * 2 + age * 0.21))
            // Its edges are ragged, and what lies between two crests is a thin wash.
            val ragged = 1 + 0.18 * sin(a * 5 + age * 0.17 + seed) + 0.12 * sin(a * 11 - age * 0.23)
            var v = 0.0
            var (wasFar, wasUp) = 0.0 to 0.0
            val r = radius * (1 + 0.07 * sin(a * 2 - age * 0.13 + seed) + 0.1 * rise)
            for (i in 0 until rows) {
                val (out, up, froth) = SURF[i]
                val far = r + out * (0.14 + 0.12 * rise + 0.25 * high) * (if (i == 0 || i == rows - 1) ragged else 1.0) + 0.5 * high * rise * up * up
                if (i > 0) v += hypot(far - wasFar, y * up - wasUp)
                wasFar = far
                wasUp = y * up
                val (x, z) = at.x + cos(a) * far to at.z + sin(a) * far
                skin.set(i, j, x - origin.x, maxOf(ground(x, z), at.y - 0.6) + 0.015 + y * up - origin.y, z - origin.z, a * radius * 1.25 / TILE - age * 0.02, v / TILE, 0.95 - 0.6 * rise + 0.4 * up * rise, froth * (0.3 + 0.75 * rise))
            }
        }
        add(skin, closed = true)
    }

    /**
     * A ring of water that runs out over the ground round [at], [radius] from it now: [high] in its front, [wide] and thin behind.
     * [torn]: 0 a smooth swell, 1 ragged, and broken through in places.
     */
    fun ripple(at: Vec3, radius: Double, high: Double, wide: Double, age: Double, seed: Int, torn: Double, ground: (Double, Double) -> Double) {
        if (radius < 0.25 || high <= 0.012) return
        val (rows, cols) = 9 to (radius * 14).toInt().coerceIn(33, 181)
        val skin = Skin(rows, cols)
        for (j in 0 until cols) {
            val a = 2 * PI * j / (cols - 1)
            val rag = torn * (0.5 * sin(a * 7 + seed + age * 0.5) + 0.35 * sin(a * 13 - age * 0.8 + seed) + 0.3 * sin(a * 23 + age * 1.1))
            val r = radius * (1 + 0.012 * sin(a * 3 + seed)) + 0.55 * rag
            val h = high * (1 + 0.14 * sin(a * 4 + seed - age * 0.1) + 0.9 * rag).coerceAtLeast(0.05)
            for (i in 0 until rows) {
                val q = i / (rows - 1.0)
                val far = (r + (q - 0.72) * wide).coerceAtLeast(0.05)
                val up = sin(PI * q.pow(1.9)).coerceAtLeast(0.0)
                val (x, z) = at.x + cos(a) * far to at.z + sin(a) * far
                skin.set(i, j, x - origin.x, maxOf(ground(x, z), at.y - 0.6) + 0.02 + h * up - origin.y, z - origin.z, a * radius / TILE, (q * wide - age * 0.05) / TILE, 0.95 - 0.35 * up, (0.25 + 0.6 * torn) * ease((q - 0.5) * 3) * (0.55 + 0.45 * sin(a * 17 + seed + age * 0.2)))
            }
        }
        add(skin, closed = true)
    }

    /**
     * A breaking crest with nothing under it, torn off and flying [way]: an arc of [spread] to both sides at [radius] from a
     * point behind it, through [at]; [tall] in its middle and drawn out to nothing at its horns. [fall] 0 → 1: it flattens and is all foam.
     */
    fun crest(at: Vec3, way: Vec3, side: Vec3, radius: Double, spread: Double, tall: Double, fall: Double, age: Double, seed: Int) {
        val rise = side.cross(way)
        val (rows, cols) = 33 to (CREST.size - 1) * 2 + 1
        val skin = Skin(rows, cols)
        val centre = at.subtract(way.scale(radius)).subtract(origin)
        val z = DoubleArray(CREST.size) { CREST[it][0] }
        val y = DoubleArray(CREST.size) { CREST[it][1] }
        val f = DoubleArray(CREST.size) { CREST[it][2] }
        // Laid by the true length of the bend, or the foam is drawn out into stripes.
        val laid = DoubleArray(cols)
        for (j in 1 until cols) laid[j] = laid[j - 1] + tall * hypot(spline(z, j / 2.0) - spline(z, (j - 1) / 2.0), spline(y, j / 2.0) - spline(y, (j - 1) / 2.0))
        for (i in 0 until rows) {
            // From the right to the left: the other way about its faces look inwards, and are lit from there.
            val q = 1 - 2.0 * i / (rows - 1)
            val a = q * spread
            val ripple = 0.1 * sin(q * 7 + seed) + 0.07 * sin(q * 13 - age * 0.9)
            val h = tall * ease((1 - abs(q)) * 1.7).pow(0.7) * (1 + ripple)
            val out = way.scale(cos(a)).add(side.scale(sin(a)))
            for (j in 0 until cols) {
                val s = j / 2.0
                val (dz, dy) = spline(z, s) * (1 + 0.8 * fall) to spline(y, s)
                val p = centre.add(out.scale(radius + dz * h + 0.05 * sin(s * 2.1 + q * 9 - age))).add(rise.scale(dy * h))
                skin.set(i, j, p.x, p.y, p.z, a * radius / TILE, (laid[j] - age * 0.28) / TILE, 0.2 + 0.5 * ease(-dz) + 0.4 * ease(abs(q) * 3 - 2) + 0.3 * fall, spline(f, s) * (0.8 + 2 * ripple) + 0.5 * fall)
            }
        }
        add(skin, closed = true)
    }

    /** A clinging round of water about [at]. [square]: 1 a ball, less: it takes the shape of the block it clings to. [filled]: 0 → 1, it closes from below. */
    fun globe(at: Vec3, radius: Double, age: Double, filled: Double = 1.0, tall: Double = 1.0, thin: Double = 0.7, square: Double = 1.0, turn: Double = 0.0) {
        val (rows, cols) = 13 to 17
        val skin = Skin(rows, cols)
        val open = PI * filled.coerceIn(0.02, 1.0)
        for (i in 0 until rows) for (j in 0 until cols) {
            val a = open * i / (rows - 1)
            val b = 2 * PI * j / (cols - 1)
            val r = radius * (1 + 0.05 * sin(b * 3 + age * 0.23) * sin(a) + 0.045 * sin(a * 4 - age * 0.31))
            fun full(v: Double) = v.sign * abs(v).pow(square)
            val (x, z) = full(cos(b)) * full(sin(a)) * r to full(sin(b)) * full(sin(a)) * r
            val o = at.add(x * cos(turn) - z * sin(turn), -full(cos(a)) * r * tall, x * sin(turn) + z * cos(turn)).subtract(origin)
            val rim = if (filled < 1) ease((i / (rows - 1.0) - 0.8) * 5) * 0.7 else 0.0
            skin.set(i, j, o.x, o.y, o.z, b / (2 * PI) * 0.5, a * radius / TILE - age * 0.012, thin, rim + 0.3 * ease(-cos(a) * 1.6 - 0.5 + 0.5 * sin(b * 2 + age * 0.1)))
        }
        add(skin, closed = true)
    }

    /**
     * [there]: how much of it is left, 0 → 1; it goes by growing clear and tearing, not by shrinking. [film]: it is thin and runs over
     * ponds as well: the game draws its own water later, and behind anything that has left its depth there would be a hole in the pond.
     */
    fun submit(poses: PoseStack, collector: OrderedSubmitNodeCollector, camera: Vec3, light: Int, there: Float = 1f, film: Boolean = false) {
        if (there <= 0.01f) return
        poses.pushPose()
        poses.translate(origin.x - camera.x, origin.y - camera.y, origin.z - camera.z)
        if (foam.size > 0) for (state in 0 until FROTHS) {
            if (!foam.any(state, there)) continue
            collector.submitCustomGeometry(poses, RenderTypes.entityCutout(Stuff.foam[state])) { pose, buffer -> foam.froth(pose, buffer, light, state, there) }
        }
        drops.submit(poses, collector, RenderTypes.entityCutout(Stuff.foam[FROTHS - 1]), light)
        collector.submitCustomGeometry(poses, if (film) Stuff.film(Stuff.water) else RenderTypes.entityTranslucent(Stuff.water)) { pose, buffer ->
            body.write(pose, buffer, light) { thin -> ARGB.color(((DEEP_ALPHA + (THIN_ALPHA - DEEP_ALPHA) * thin) * there * 255).toInt(), blend(DEEP, THIN, thin)) }
        }
        poses.popPose()
    }

    /** What it is made of: two sheets of sixteen pixels to a block that run for ever, and the mask by which foam tears. */
    object Stuff {
        /** The game's `entityTranslucent` that leaves no depth behind, for what lies on ponds as well. A pack knows only the game's own. */
        internal fun film(texture: Identifier): RenderType =
            if (ShaderPacks.inUse) RenderTypes.entityTranslucent(texture)
            else films.getOrPut(texture) { RenderType.create("mysteries_above_film", RenderSetup.builder(FILM).withTexture("Sampler0", texture).useLightmap().useOverlay().sortOnUpload().createRenderSetup()) }

        private val films = HashMap<Identifier, RenderType>()
        private val FILM: RenderPipeline by lazy {
            RenderPipeline.builder(RenderPipelines.ENTITY_SNIPPET)
                .withLocation(modId("pipeline/film"))
                .withShaderDefine("ALPHA_CUTOUT", 0.02f)
                .withShaderDefine("PER_FACE_LIGHTING")
                .withBindGroupLayout(BindGroupLayouts.SAMPLER1)
                .withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT))
                .withDepthStencilState(DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
                .withCull(false)
                .build()
        }

        val water: Identifier by lazy {
            // Light nets on the sea, drawn out along the flow; few shades, so it is a texture and not a blur.
            sheet("water", 64) { n, fine -> val v = (0.68f * n + 0.32f * fine); val net = 1 - abs(v - 0.5f) * 9; SEA[if (net > 0.45f) 4 else (v * 1.25f * 4 - 0.4f).toInt().coerceIn(0, 3)] }
        }
        /**
         * Foam in so many states, from a few last flecks to thick, cut from one pattern: the next holds all of the one before it,
         * so a quad of one meets a quad of another without a seam. The dissolving material would do it finer, but a shader pack
         * knows nothing of its mask and paints the whole sheet solid.
         */
        val foam: List<Identifier> by lazy {
            List(FROTHS) { state ->
                sheet("foam$state", 32) { n, fine ->
                    val over = (state + 0.6f) / FROTHS * MOST - (0.3f * n + 0.7f * fine - 0.15f) / 0.7f
                    if (over <= 0) 0 else FROTH[(over * 9).toInt().coerceIn(0, FROTH.size - 1)]
                }
            }
        }

        /** Damp in so many states, from its last dark pixels to all of it, each holding the one before. Its colour comes with the corners. */
        val damp: List<Identifier> by lazy {
            List(DAMPS) { state ->
                sheet("damp$state", 64) { n, fine -> if (state < DAMPS - 1 && 0.45f * n + 0.55f * fine > 0.18f + 0.64f * (state + 1) / DAMPS) 0 else SEA[(fine * 4).toInt().coerceIn(1, 4)] }
            }
        }

        private fun sheet(name: String, side: Int, shade: (Float, Float) -> Int): Identifier {
            val image = NativeImage(side, side, false)
            val r = RandomSource.create(name.first().code * 911L)
            val coarse = Lattice(side / 6, side / 12, r)
            val fine = Lattice(side / 2, side / 4, r)
            for (y in 0 until side) for (x in 0 until side) image.setPixel(x, y, shade(coarse.at((x + 0.5f) / side, (y + 0.5f) / side), fine.at((x + 0.5f) / side, (y + 0.5f) / side)))
            return modId("waters/$name").also { id -> Minecraft.getInstance().textureManager.register(id, DynamicTexture({ id.toString() }, image)) }
        }

        /** Smooth chance that comes round upon itself both ways. */
        private class Lattice(private val w: Int, private val h: Int, r: RandomSource) {
            private val knots = FloatArray(w * h) { r.nextFloat() }
            fun at(u: Float, v: Float): Float {
                val (x, y) = u * w to v * h
                val (i, j) = floor(x).toInt() to floor(y).toInt()
                val (a, b) = smooth(x - i) to smooth(y - j)
                fun k(p: Int, q: Int) = knots[(q % h) * w + p % w]
                return (k(i, j) * (1 - a) + k(i + 1, j) * a) * (1 - b) + (k(i, j + 1) * (1 - a) + k(i + 1, j + 1) * a) * b
            }
        }

        private val SEA = intArrayOf(0xFFB4B4B4.toInt(), 0xFFC6C6C6.toInt(), 0xFFD6D6D6.toInt(), 0xFFE4E4E4.toInt(), 0xFFFFFFFF.toInt())
        private val FROTH = intArrayOf(0xFFA9C9CC.toInt(), 0xFFCFE3E2.toInt(), 0xFFEAF5F3.toInt(), 0xFFFFFFFF.toInt())
    }

    /** The state of foam a face is in: how much of it lies at its corners, taken together. */
    private fun BodyMesh.state(i: Int, there: Float): Int {
        val s = BodyMesh.STRIDE
        return ((data[i + s - 1] + data[i + 2 * s - 1] + data[i + 3 * s - 1] + data[i + 4 * s - 1]) / 4 * there * FROTHS - 0.35f).let { if (it < 0) -1 else it.toInt().coerceAtMost(FROTHS - 1) }
    }

    private fun BodyMesh.any(state: Int, there: Float): Boolean = (0 until size step BodyMesh.STRIDE * 4).any { state(it, there) == state }

    private fun BodyMesh.froth(pose: PoseStack.Pose, buffer: VertexConsumer, light: Int, state: Int, there: Float) {
        for (i in 0 until size step BodyMesh.STRIDE * 4) {
            if (state(i, there) != state) continue
            for (c in 0..3) {
                val k = i + c * BodyMesh.STRIDE
                // It is light through and through: its shade is only half of what the water's is.
                val n = Vector3f(data[k + 5], data[k + 6], data[k + 7]).let { if (it.y < 0) it.negate() else it }.mul(0.45f).add(0f, 0.8f, 0f).normalize()
                buffer.addVertex(pose, data[k], data[k + 1], data[k + 2]).setColor(-1).setUv(data[k + 3], data[k + 4]).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, n.x, n.y, n.z)
            }
        }
    }

    companion object {
        /** The light on something big: of the brightest of the places [at], for one of them may well be inside a block, and there it is night. */
        internal fun lit(level: ClientLevel, vararg at: Vec3): Int =
            at.map { LightCoordsUtil.getLightCoords(level, BlockPos.containing(it)) }.reduce(LightCoordsUtil::max)

        private const val FROTHS = 8
        internal const val DAMPS = 8
        /** A block of the texture's own length: 64 pixels, sixteen to a block. */
        private const val TILE = 4.0
        private const val CELL = 0.25
        private const val LEDGE = 0.26
        /** Even where it is thickest foam is torn: whole, it is a sheet of paper. */
        private const val MOST = 0.8f
        private const val PER = 3
        private const val LIFT = 0.035f
        private const val DEEP = 0x1B5468
        private const val THIN = 0x6FC4C6
        private const val DEEP_ALPHA = 0.93f
        private const val THIN_ALPHA = 0.52f

        private const val WAVE_POINTS = 14

        /** A cross-cut of the surf, from inside to outside: how far out, how high, how foamy. */
        private val SURF = listOf(
            Triple(-1.0, 0.0, 0.3), Triple(-0.7, 0.16, 0.05), Triple(-0.42, 0.42, 0.0), Triple(-0.18, 0.74, 0.15), Triple(0.04, 0.96, 0.6), Triple(0.24, 1.0, 1.0),
            Triple(0.36, 0.84, 0.9), Triple(0.32, 0.55, 0.35), Triple(0.36, 0.28, 0.2), Triple(0.55, 0.09, 0.5), Triple(0.85, 0.0, 0.8),
        )

        /** A cross-cut of a crest that flies: from its tail up the back to the lip that hangs over, in under it, down the hollow and home along the belly. */
        private val CREST = listOf(
            d(-1.05, -0.5, 0.75), d(-0.72, -0.3, 0.3), d(-0.42, 0.02, 0.12), d(-0.18, 0.36, 0.22), d(0.12, 0.6, 0.6), d(0.46, 0.62, 1.0), d(0.74, 0.4, 1.0), d(0.72, 0.28, 0.9),
            d(0.42, 0.4, 0.5), d(0.16, 0.28, 0.15), d(0.02, 0.02, 0.05), d(0.06, -0.26, 0.15), d(0.32, -0.5, 0.8), d(-0.35, -0.56, 0.3), d(-1.05, -0.5, 0.75),
        )

        /** A cross-cut of the wave at one moment, from its back foot over the crest to its toe: how far on, how high, how foamy. */
        private class Moment(val life: Double, val z: DoubleArray, val y: DoubleArray, val foam: DoubleArray)
        private fun d(vararg v: Double) = v

        // Drawn, not reckoned: the shapes a real breaker goes through, and everything between is made of its neighbours.
        private val MOMENTS = listOf(
            Moment(0.0, d(-.7, -.6, -.5, -.4, -.3, -.2, -.1, 0.0, .1, .2, .3, .4, .5, .6), DoubleArray(14), DoubleArray(14)),
            Moment(0.17, d(-1.5, -1.2, -.9, -.62, -.36, -.14, .04, .2, .34, .46, .58, .7, .84, 1.0), d(0.0, .06, .16, .28, .39, .46, .49, .46, .4, .32, .23, .14, .06, 0.0), d(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, .05, .1, .05, 0.0, 0.0, 0.0, .2, .4)),
            Moment(0.36, d(-1.9, -1.5, -1.12, -.78, -.48, -.22, -.02, .12, .2, .25, .3, .37, .5, .7), d(0.0, .1, .26, .46, .68, .86, .97, 1.0, .92, .76, .56, .36, .16, 0.0), d(0.0, 0.0, 0.0, .05, .05, .15, .5, .7, .4, .15, .1, .1, .35, .6)),
            Moment(0.5, d(-2.0, -1.56, -1.14, -.78, -.46, -.16, .1, .34, .47, .37, .23, .21, .34, .6), d(0.0, .12, .28, .5, .72, .92, 1.04, 1.04, .9, .82, .66, .4, .16, 0.0), d(0.0, 0.0, .05, .1, .1, .25, .6, .9, .95, .4, .15, .15, .4, .7)),
            Moment(0.62, d(-2.0, -1.55, -1.12, -.74, -.38, -.02, .34, .7, .93, .73, .4, .22, .3, .6), d(0.0, .12, .3, .52, .74, .94, 1.02, .9, .58, .66, .7, .44, .16, 0.0), d(0.0, .05, .1, .1, .15, .3, .7, 1.0, 1.0, .6, .2, .2, .5, .8)),
            Moment(0.72, d(-1.9, -1.45, -1.0, -.6, -.2, .2, .6, .98, 1.3, 1.4, 1.5, 1.6, 1.7, 1.8), d(0.0, .1, .22, .36, .5, .6, .62, .5, .34, .3, .26, .2, .1, 0.0), d(0.0, .1, .15, .2, .3, .55, .9, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0)),
            Moment(0.85, d(-1.7, -1.3, -.9, -.45, 0.0, .45, .9, 1.3, 1.7, 1.9, 2.05, 2.2, 2.35, 2.5), d(0.0, .04, .08, .11, .14, .16, .16, .15, .13, .11, .09, .06, .03, 0.0), d(.1, .1, .15, .25, .35, .5, .55, .6, .6, .65, .7, .8, .9, 1.0)),
            Moment(1.0, d(-1.8, -1.35, -.9, -.45, 0.0, .5, 1.0, 1.4, 1.8, 2.0, 2.2, 2.4, 2.55, 2.7), DoubleArray(14) { if (it == 0 || it == 13) 0.0 else .012 }, d(.05, .1, .1, .15, .2, .2, .25, .25, .3, .3, .35, .4, .5, .7)),
        )

        private fun profile(life: Double, z: DoubleArray, y: DoubleArray, foam: DoubleArray) {
            val k = MOMENTS.indexOfLast { it.life <= life }.coerceIn(0, MOMENTS.size - 2)
            val (a, b) = MOMENTS[k] to MOMENTS[k + 1]
            val t = ((life - a.life) / (b.life - a.life)).coerceIn(0.0, 1.0)
            for (i in 0 until WAVE_POINTS) {
                z[i] = a.z[i] + (b.z[i] - a.z[i]) * t
                y[i] = a.y[i] + (b.y[i] - a.y[i]) * t
                foam[i] = a.foam[i] + (b.foam[i] - a.foam[i]) * t
            }
        }

        private fun mix(p: Double, q: Double, r: Double, z: Double, t: Double) = 0.5 * (2 * q + (r - p) * t + (2 * p - 5 * q + 4 * r - z) * t * t + (3 * q - p - 3 * r + z) * t * t * t)

        private fun spline(of: DoubleArray, s: Double): Double {
            val i = s.toInt().coerceIn(0, of.size - 2)
            return mix(of[(i - 1).coerceAtLeast(0)], of[i], of[i + 1], of[(i + 2).coerceAtMost(of.size - 1)], s - i)
        }

        private fun along(path: List<Vec3>, s: Double): Vec3 {
            val i = floor(s).toInt().coerceIn(0, path.size - 2)
            val (a, b, c, e) = listOf(path[(i - 1).coerceAtLeast(0)], path[i], path[i + 1], path[(i + 2).coerceAtMost(path.size - 1)])
            val t = (s - i).coerceIn(0.0, 1.0)
            return Vec3(mix(a.x, b.x, c.x, e.x, t), mix(a.y, b.y, c.y, e.y, t), mix(a.z, b.z, c.z, e.z, t))
        }

        internal fun ease(t: Double): Double = t.coerceIn(0.0, 1.0).let { it * it * (3 - 2 * it) }
    }
}
