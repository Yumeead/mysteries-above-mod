package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A living body as one unbroken skin, built anew every frame: tubes drawn along curves and sheets of points, with normals
 * taken across neighbours so it is lit as a rounded surface. There are no boxes in it, so nothing comes apart at a joint.
 * [DragonBody] and the Spirit World's dwellers ([SpiritBodies]) are made of these.
 *
 * Quads are kept as they will be drawn: place, skin, normal and when it appears, [STRIDE] floats a corner. Skins are
 * [SHEET] pixels square.
 */
class BodyMesh {

    /** A rectangle of the skin, in pixels. */
    interface Patch {
        val x: Int
        val y: Int
        val w: Int
        val h: Int
    }

    /** A point of a tube: its middle, half-width, height above and below, where along the skin it is, and when it appears. */
    class Node(val p: Vec3, val w: Double, val top: Double, val low: Double, val v: Double, val at: Double)

    /** A ring as built: what grows out of a tube is set on these. */
    class Ring(val p: Vec3, val along: Vec3, val up: Vec3, val node: Node)

    var data = FloatArray(1 shl 12)
        private set
    var size = 0
        private set

    fun clear() { size = 0 }

    /** Adds [g] with normals taken across its neighbours, so it is lit as one rounded surface; [closed]: it meets itself. */
    fun add(g: Grid, closed: Boolean) {
        val n = FloatArray(g.rows * g.cols * 3)
        for (i in 0 until g.rows) for (j in 0 until g.cols) {
            val up = max(0, i - 1) * g.cols + j
            val down = min(g.rows - 1, i + 1) * g.cols + j
            val left = i * g.cols + if (j > 0) j - 1 else if (closed) g.cols - 2 else 0
            val right = i * g.cols + if (j < g.cols - 1) j + 1 else if (closed) 1 else j
            val (ax, ay, az) = Triple(g.p[right * 3] - g.p[left * 3], g.p[right * 3 + 1] - g.p[left * 3 + 1], g.p[right * 3 + 2] - g.p[left * 3 + 2])
            val (bx, by, bz) = Triple(g.p[down * 3] - g.p[up * 3], g.p[down * 3 + 1] - g.p[up * 3 + 1], g.p[down * 3 + 2] - g.p[up * 3 + 2])
            val x = ay * bz - az * by
            val y = az * bx - ax * bz
            val z = ax * by - ay * bx
            val length = sqrt(x * x + y * y + z * z)
            val k = (i * g.cols + j) * 3
            if (length > 1e-9f) { n[k] = x / length; n[k + 1] = y / length; n[k + 2] = z / length } else n[k + 1] = 1f
        }
        val need = size + (g.rows - 1) * (g.cols - 1) * 4 * STRIDE
        if (need > data.size) data = data.copyOf(max(need, data.size * 2))
        for (i in 0 until g.rows - 1) for (j in 0 until g.cols - 1) {
            val a = i * g.cols + j
            corner(g, n, a); corner(g, n, a + 1); corner(g, n, a + g.cols + 1); corner(g, n, a + g.cols)
        }
    }

    private fun corner(g: Grid, n: FloatArray, k: Int) {
        data[size++] = g.p[k * 3]; data[size++] = g.p[k * 3 + 1]; data[size++] = g.p[k * 3 + 2]
        data[size++] = g.uv[k * 2]; data[size++] = g.uv[k * 2 + 1]
        data[size++] = n[k * 3]; data[size++] = n[k * 3 + 1]; data[size++] = n[k * 3 + 2]
        data[size++] = g.at[k]
    }

    /** Every corner coloured by [argb], which is given when that corner appears. */
    inline fun write(pose: PoseStack.Pose, buffer: VertexConsumer, light: Int, argb: (Float) -> Int) =
        shade(pose, buffer, light) { _, _, _, _, _, _, at -> argb(at) }

    /** Every corner coloured by [argb], which is given its place, its normal and when it appears. */
    inline fun shade(pose: PoseStack.Pose, buffer: VertexConsumer, light: Int, argb: (Float, Float, Float, Float, Float, Float, Float) -> Int) {
        val d = data
        for (i in 0 until size step STRIDE) {
            buffer.addVertex(pose, d[i], d[i + 1], d[i + 2])
                .setColor(argb(d[i], d[i + 1], d[i + 2], d[i + 5], d[i + 6], d[i + 7], d[i + 8]))
                .setUv(d[i + 3], d[i + 4]).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light)
                .setNormal(pose, d[i + 5], d[i + 6], d[i + 7])
        }
    }

    /**
     * A tube through [nodes], smoothed to [per] rings between each two, [half] faces from belly to back on either flank.
     * [side] is the way across it at a share of its length, given the way along; it is squared to the line here.
     */
    fun tube(nodes: List<Node>, skin: Patch, half: Int, per: Int, side: (Double, Vec3) -> Vec3): List<Ring> {
        val dense = ArrayList<Node>((nodes.size - 1) * per + 1)
        for (i in 0 until nodes.size - 1) {
            val (a, b) = nodes[max(0, i - 1)] to nodes[i]
            val (c, d) = nodes[i + 1] to nodes[min(nodes.size - 1, i + 2)]
            for (k in 0 until per) {
                val t = k / per.toDouble()
                fun mix(p: Double, q: Double, r: Double, z: Double) = 0.5 * (2 * q + (r - p) * t + (2 * p - 5 * q + 4 * r - z) * t * t + (3 * q - p - 3 * r + z) * t * t * t)
                dense += Node(
                    Vec3(mix(a.p.x, b.p.x, c.p.x, d.p.x), mix(a.p.y, b.p.y, c.p.y, d.p.y), mix(a.p.z, b.p.z, c.p.z, d.p.z)),
                    max(0.002, mix(a.w, b.w, c.w, d.w)), max(0.002, mix(a.top, b.top, c.top, d.top)), max(0.002, mix(a.low, b.low, c.low, d.low)),
                    b.v + (c.v - b.v) * t, b.at + (c.at - b.at) * t,
                )
            }
        }
        dense += nodes.last()

        val cols = half * 2 + 1
        val grid = Grid(dense.size, cols)
        val rings = ArrayList<Ring>(dense.size)
        for (i in dense.indices) {
            val node = dense[i]
            val along = (dense[min(dense.size - 1, i + 1)].p - dense[max(0, i - 1)].p).normalize()
            val raw = side(i / (dense.size - 1.0), along)
            val across = (raw - along * raw.dot(along)).normalize()
            val up = along.cross(across)
            rings += Ring(node.p, along, up, node)
            for (j in 0 until cols) {
                val a = PI * j / half
                val x = node.w * sin(a)
                val y = -cos(a) * if (cos(a) < 0) node.top else node.low
                val u = if (j <= half) j / half.toDouble() else 2 - j / half.toDouble()
                grid.set(i, j, node.p.x + across.x * x + up.x * y, node.p.y + across.y * x + up.y * y, node.p.z + across.z * x + up.z * y, skin, u, node.v, node.at)
            }
        }
        add(grid, closed = true)
        return rings
    }

    /** A sheet of points, each with its place on the skin and when it appears. */
    class Grid(val rows: Int, val cols: Int) {
        val p = FloatArray(rows * cols * 3)
        val uv = FloatArray(rows * cols * 2)
        val at = FloatArray(rows * cols)

        fun set(i: Int, j: Int, v: Vec3, skin: Patch, u: Double, down: Double, at: Double) = set(i, j, v.x, v.y, v.z, skin, u, down, at)

        fun set(i: Int, j: Int, x: Double, y: Double, z: Double, skin: Patch, u: Double, down: Double, at: Double) {
            val k = i * cols + j
            p[k * 3] = x.toFloat(); p[k * 3 + 1] = y.toFloat(); p[k * 3 + 2] = z.toFloat()
            // Half a pixel in from the edge of its region, or a neighbour's colour bleeds in along the seam.
            uv[k * 2] = ((skin.x + 0.5 + u.coerceIn(0.0, 1.0) * (skin.w - 1)) / SHEET).toFloat()
            uv[k * 2 + 1] = ((skin.y + 0.5 + down.coerceIn(0.0, 1.0) * (skin.h - 1)) / SHEET).toFloat()
            this.at[k] = at.toFloat()
        }
    }

    companion object {
        const val STRIDE = 9
        private const val SHEET = 512.0

        private operator fun Vec3.plus(o: Vec3): Vec3 = add(o)
        private operator fun Vec3.minus(o: Vec3): Vec3 = subtract(o)
        private operator fun Vec3.times(k: Double): Vec3 = scale(k)
    }
}
