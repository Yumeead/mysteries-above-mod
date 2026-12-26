package me.vangoo.mysteries.client.render

import net.minecraft.client.renderer.rendertype.RenderTypes
import com.mojang.blaze3d.vertex.PoseStack
import net.minecraft.client.renderer.OrderedSubmitNodeCollector
import net.minecraft.client.renderer.rendertype.RenderType
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.util.ARGB
import org.joml.Vector3f

/**
 * A small solid thing in its own space, built once and submitted wherever the pose stack stands: at a lectern, in a hand,
 * on a stage the size of a palm. A box takes its texture a texel to a pixel of a block, so nothing on it is finer than the
 * world round it.
 */
internal class Mesh {

    private class Quad(val p: Array<Vector3f>, val uv: FloatArray, val n: Vector3f, val rgb: Int)

    private val quads = ArrayList<Quad>()
    val isEmpty: Boolean get() = quads.isEmpty()

    fun quad(a: Vector3f, b: Vector3f, c: Vector3f, d: Vector3f, uv: FloatArray, rgb: Int = 0xFFFFFF, n: Vector3f = Vector3f(b).sub(a).cross(Vector3f(c).sub(a)).normalize()) {
        quads += Quad(arrayOf(a, b, c, d), uv, n, rgb)
    }

    /** A box between two corners; [side] is the texture's side in texels, [grain] how many of them go to one unit. */
    fun box(x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float, side: Float, rgb: Int = 0xFFFFFF, grain: Float = 16f): Mesh {
        // Every box starts at another place of the texture, or all of them would wear one stain.
        val seed = ((x0 * 71 + y0 * 37 + z0 * 53) * 16).toInt()
        val u = ((seed * 7) and 63) / side
        val v = ((seed * 13) and 63) / side
        val (w, h, d) = Triple((x1 - x0) * grain / side, (y1 - y0) * grain / side, (z1 - z0) * grain / side)
        fun p(x: Float, y: Float, z: Float) = Vector3f(x, y, z)
        fun face(a: Vector3f, b: Vector3f, c: Vector3f, e: Vector3f, du: Float, dv: Float, nx: Float, ny: Float, nz: Float) =
            quad(a, b, c, e, floatArrayOf(u, v + dv, u + du, v + dv, u + du, v, u, v), rgb, Vector3f(nx, ny, nz))
        face(p(x0, y0, z1), p(x1, y0, z1), p(x1, y1, z1), p(x0, y1, z1), w, h, 0f, 0f, 1f)
        face(p(x1, y0, z0), p(x0, y0, z0), p(x0, y1, z0), p(x1, y1, z0), w, h, 0f, 0f, -1f)
        face(p(x1, y0, z1), p(x1, y0, z0), p(x1, y1, z0), p(x1, y1, z1), d, h, 1f, 0f, 0f)
        face(p(x0, y0, z0), p(x0, y0, z1), p(x0, y1, z1), p(x0, y1, z0), d, h, -1f, 0f, 0f)
        face(p(x0, y1, z1), p(x1, y1, z1), p(x1, y1, z0), p(x0, y1, z0), w, d, 0f, 1f, 0f)
        face(p(x0, y0, z0), p(x1, y0, z0), p(x1, y0, z1), p(x0, y0, z1), w, d, 0f, -1f, 0f)
        return this
    }

    /** A crystal from [a] to its point at [b], [wide] across, square in section and turned by [turn]. */
    fun spike(a: Vector3f, b: Vector3f, wide: Float, rgb: Int = 0xFFFFFF, turn: Float = 0f, shoulder: Float = 0.72f, glow: Boolean = false): Mesh {
        val from = quads.size
        val way = Vector3f(b).sub(a)
        val long = way.length()
        if (long < 1e-4f || inEye(a, b, long)) return this
        way.div(long)
        val aside = (if (kotlin.math.abs(way.y) < 0.9f) Vector3f(0f, 1f, 0f) else Vector3f(1f, 0f, 0f)).cross(way).normalize()
        val across = Vector3f(way).cross(aside)
        fun rim(at: Float, half: Float) = Array(4) { k ->
            val t = turn + k * 1.5708f
            Vector3f(a).fma(at, way).fma(half * kotlin.math.cos(t), aside).fma(half * kotlin.math.sin(t), across)
        }
        val foot = rim(0f, wide * 0.6f)
        val neck = rim(long * shoulder, wide * 0.5f)
        val seed = ((a.x + b.z * 3 + turn) * 5).toInt() and 15
        val u = seed / 16f
        val h = (long * shoulder).coerceIn(0.125f, 1f)
        for (k in 0..3) {
            val n = (k + 1) % 4
            quad(foot[k], foot[n], neck[n], neck[k], floatArrayOf(u, h, u + 0.125f, h, u + 0.125f, 0f, u, 0f), rgb)
            quad(neck[k], neck[n], b, b, floatArrayOf(u, 0.25f, u + 0.125f, 0.25f, u + 0.06f, 0f, u + 0.06f, 0f), rgb, Vector3f(neck[n]).sub(neck[k]).cross(Vector3f(b).sub(neck[k])).normalize())
        }
        if (glow) for (i in from until quads.size) quads[i].n.set(0f, 1f, 0f)
        return this
    }

    /** A cube about a point; [glow]: it is its own light, so no side of it is in shade. */
    fun speck(x: Float, y: Float, z: Float, size: Float, rgb: Int, side: Float = 16f, glow: Boolean = false): Mesh {
        if (eye != null && Vector3f(x, y, z).let { inEye(it, it, size) }) return this
        val from = quads.size
        box(x - size / 2, y - size / 2, z - size / 2, x + size / 2, y + size / 2, z + size / 2, side, rgb)
        if (glow) for (i in from until quads.size) quads[i].n.set(0f, 1f, 0f)
        return this
    }

    /** Whose eye it is, if needles and specks that would fly into it are to be left out: whole, or one looks into them. */
    var eye: Vector3f? = null

    private fun inEye(a: Vector3f, b: Vector3f, long: Float) = eye?.let { minOf(a.distance(it), b.distance(it)) * 0.45f < long } == true

    /** Lets go of the faces longer than [share] of their way from [eye]: a needle flying into one's face is a needle, not a beam across the screen. */
    fun clearOf(eye: Vector3f, share: Float) {
        quads.removeIf { q -> q.p.minOf { it.distanceSquared(eye) } * share * share < maxOf(q.p[0].distanceSquared(q.p[2]), q.p[1].distanceSquared(q.p[3])) }
    }

    fun scaled(by: Float): Mesh = Mesh().also { out -> quads.mapTo(out.quads) { q -> Quad(Array(4) { Vector3f(q.p[it]).mul(by) }, q.uv, q.n, q.rgb) } }

    /** Its lowest and its highest corner. */
    fun height(): Pair<Float, Float> = quads.minOf { q -> q.p.minOf { it.y } } to quads.maxOf { q -> q.p.maxOf { it.y } }

    /** [only]: the faces whose first corner it says yes to. [white] 0 → 1 washes it out; [tint] colours it; [alpha] is for materials that read it, the dissolving ones too. */
    fun submit(poses: PoseStack, collector: OrderedSubmitNodeCollector, type: RenderType, light: Int, tint: Int = 0xFFFFFF, alpha: Float = 1f, white: Float = 0f, only: ((Vector3f) -> Boolean)? = null) {
        if (quads.isEmpty() || alpha <= 0.004f) return
        val overlay = if (white <= 0f) OverlayTexture.NO_OVERLAY else OverlayTexture.pack(OverlayTexture.u(white), OverlayTexture.v(false))
        val a = (alpha.coerceIn(0f, 1f) * 255).toInt()
        collector.submitCustomGeometry(poses, type) { pose, buffer ->
            val p = Vector3f()
            val n = Vector3f()
            for (quad in quads) {
                if (only != null && !only(quad.p[0])) continue
                val color = ARGB.color(a, ARGB.multiply(quad.rgb or OPAQUE, tint or OPAQUE))
                pose.transformNormal(quad.n, n).normalize()
                for (k in 0..3) {
                    pose.pose().transformPosition(quad.p[k], p)
                    buffer.addVertex(p.x, p.y, p.z, color, quad.uv[k * 2], quad.uv[k * 2 + 1], overlay, light, n.x, n.y, n.z)
                }
            }
        }
    }

    /** As bare light added to what is behind: under a shader pack an entity is shaded whatever its light says, and what should burn turns into sticks. */
    fun shine(poses: PoseStack, collector: OrderedSubmitNodeCollector, tint: Int, alpha: Float) {
        if (quads.isEmpty() || alpha <= 0.004f) return
        val a = (alpha.coerceIn(0f, 1f) * 255).toInt()
        collector.submitCustomGeometry(poses, RenderTypes.lightning()) { pose, buffer ->
            val p = Vector3f()
            for (quad in quads) {
                val color = ARGB.color(a, ARGB.multiply(quad.rgb or OPAQUE, tint or OPAQUE))
                for (corner in quad.p) {
                    pose.pose().transformPosition(corner, p)
                    buffer.addVertex(p.x, p.y, p.z).setColor(color)
                }
            }
        }
    }

    companion object {
        /** Whole pixels, sixteen to a block, wherever [matter] says there is something; one mesh to a texture, hidden faces left out. */
        fun voxels(x: IntRange, y: IntRange, z: IntRange, sides: Map<net.minecraft.resources.Identifier, Float>, matter: (Int, Int, Int) -> net.minecraft.resources.Identifier?): Map<net.minecraft.resources.Identifier, Mesh> {
            val out = LinkedHashMap<net.minecraft.resources.Identifier, Mesh>()
            fun at(i: Int, j: Int, k: Int) = if (i in x && j in y && k in z) matter(i, j, k) else null
            for (i in x) for (j in y) for (k in z) {
                val skin = at(i, j, k) ?: continue
                val mesh = out.getOrPut(skin, ::Mesh)
                val side = sides[skin] ?: 16f
                fun face(dx: Int, dy: Int, dz: Int, s: Int, t: Int, corners: IntArray) {
                    if (at(i + dx, j + dy, k + dz) != null) return
                    val (u, v) = Math.floorMod(s, side.toInt()) / side to Math.floorMod(t, side.toInt()) / side
                    val p = Array(4) { c -> Vector3f((i + corners[c * 3]) / 16f, (j + corners[c * 3 + 1]) / 16f, (k + corners[c * 3 + 2]) / 16f) }
                    val e = 0.98f / side
                    mesh.quad(p[0], p[1], p[2], p[3], floatArrayOf(u, v + e, u + e, v + e, u + e, v, u, v), n = Vector3f(dx.toFloat(), dy.toFloat(), dz.toFloat()))
                }
                face(0, 0, 1, i, -j, intArrayOf(0, 0, 1, 1, 0, 1, 1, 1, 1, 0, 1, 1))
                face(0, 0, -1, i, -j, intArrayOf(1, 0, 0, 0, 0, 0, 0, 1, 0, 1, 1, 0))
                face(1, 0, 0, k, -j, intArrayOf(1, 0, 1, 1, 0, 0, 1, 1, 0, 1, 1, 1))
                face(-1, 0, 0, k, -j, intArrayOf(0, 0, 0, 0, 0, 1, 0, 1, 1, 0, 1, 0))
                face(0, 1, 0, i, k, intArrayOf(0, 1, 1, 1, 1, 1, 1, 1, 0, 0, 1, 0))
                face(0, -1, 0, i, k, intArrayOf(0, 0, 0, 1, 0, 0, 1, 0, 1, 0, 0, 1))
            }
            return out
        }

        private const val OPAQUE = 0xFF000000.toInt()
    }
}
