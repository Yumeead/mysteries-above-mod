package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The body of the Mental Dragon ([MindDragon]), built anew every frame as one unbroken skin rather than bent out of
 * boxes: a tube drawn from the tip of the tail through the pelvis and the chest up to the skull, legs that grow out of it and
 * stand where the ground is, wings of cloth hung between their fingers. Nothing here has a joint to come apart at.
 *
 * Blocks, in the dragon's own frame: x to its left, y up from the ground under it, z the way it faces. The skin is
 * painted by `tools/visionary/mind_dragon.py`; [Skin] are the same rectangles as its REGIONS.
 *
 * Every vertex carries **when** it appears (0 the head, 1 the tips of tail and wings): [write] turns that and how far the
 * dragon has formed into the alpha the dissolve material reads, so it comes and goes scale by scale.
 */
class DragonBody {

    /** How it stands this frame. */
    class Stance(
        /** 0 crouched low, 1 at its full height. */
        val height: Float,
        /** Radians the forequarters are reared up by, about the pelvis. */
        val rear: Float,
        /** 0 forefeet planted, 1 drawn up under the chest. */
        val pawing: Float,
        /** 0 wings folded along the back, 1 wide open; the hand trails the arm. */
        val spread: Float,
        val hand: Float,
        /** Radians the wings are raised by, over how they hang open. */
        val raise: Float,
        val head: Vec3,
        /** Unit: where the snout points. */
        val gaze: Vec3,
        val jaw: Float,
        /** How far the chest is filled. */
        val breath: Float,
        val time: Float,
        /** Ground under each foot: fore left, fore right, hind left, hind right. */
        val ground: FloatArray,
    )

    private enum class Skin(val x: Int, val y: Int, val w: Int, val h: Int) {
        BODY(0, 0, 128, 512), HEAD(128, 0, 128, 128), LEG(128, 128, 128, 128), HORN(128, 256, 64, 64),
        CLAW(192, 256, 32, 32), TOOTH(224, 256, 32, 32), ARM(128, 320, 128, 128), MEMBRANE(256, 0, 256, 256),
        JAW(256, 256, 128, 128), EYE(384, 256, 32, 32),
    }

    /** A point of a tube: its middle, half-width, height above and below, where along the skin it is, and when it appears. */
    private class Node(val p: Vec3, val w: Double, val top: Double, val low: Double, val v: Double, val at: Double)

    /** A ring as built: what grows out of a tube is set on these. */
    private class Ring(val p: Vec3, val along: Vec3, val up: Vec3, val node: Node)

    private val hide = Mesh()
    private val eyeballs = Mesh()

    /** In the dragon's frame, for what comes off it: the eyes, the middle of the open mouth, points all over it, the forefeet. */
    var eyes: List<Vec3> = emptyList()
        private set
    var mouth: Vec3 = Vec3.ZERO
        private set
    var places: List<Vec3> = emptyList()
        private set

    fun build(s: Stance) {
        hide.clear()
        eyeballs.clear()
        val pelvis = Vec3(0.12 * sin(s.time * 0.05), HIP - CROUCH * (1 - s.height), -2.6)
        val c = cos(s.rear.toDouble())
        val n = sin(s.rear.toDouble())
        fun turned(x: Double, y: Double, z: Double) = Vec3(x, y * c + z * n, z * c - y * n)
        /** A point given as the body stands at rest, carried by how it stands now. */
        fun body(x: Double, y: Double, z: Double) = pelvis + turned(x, y - HIP, z + 2.6)

        val forward = s.gaze
        val headSide = UP.cross(forward).let { if (it.lengthSqr() < 1e-4) X else it.normalize() }
        spine(s, pelvis, ::body, forward, headSide)
        head(s, forward, headSide)
        for (side in SIDES) {
            foreleg(s, side, ::body)
            hindleg(s, side, pelvis)
            wing(s, side, ::body, ::turned)
        }
    }

    // ── the trunk ──────────────────────────────────────────────────────────

    private fun spine(s: Stance, pelvis: Vec3, body: (Double, Double, Double) -> Vec3, gaze: Vec3, headSide: Vec3) {
        val nodes = ArrayList<Node>()
        // The tail: down from the pelvis to the ground, then along it in a sweep to one side, its tip lifted and restless.
        val tail = ArrayList<Vec3>()
        var at = pelvis + Vec3(0.0, -0.05, -1.0)
        var heading = 0.0
        for (i in 0 until TAIL) {
            val k = i / (TAIL - 1.0)
            tail += at
            heading = 1.75 * k * k + 0.16 * sin(s.time * 0.09 - i * 0.55) * (0.3 + k)
            val lie = tailRadius(k) + 0.04 + 0.9 * max(0.0, k - 0.78) * (3 + 2 * sin(s.time * 0.13))
            val fall = smooth(k / 0.42)
            val y = (pelvis.y - 0.15) * (1 - fall) + lie * fall
            at = Vec3(at.x + sin(heading) * TAIL_STEP, y, at.z - cos(heading) * TAIL_STEP)
        }
        for (i in TAIL - 1 downTo 0) {
            val k = i / (TAIL - 1.0)
            val r = tailRadius(k)
            nodes += Node(tail[i], r * 0.94, r, r * 0.94, 0.53 + 0.47 * k, 0.5 + 0.5 * k)
        }
        val lung = 1 + 0.05 * s.breath
        nodes += Node(body(0.0, 3.90, -2.3), 1.20, 1.18, 1.10, 0.50, 0.48)
        nodes += Node(body(0.0, 3.98, -0.9), 1.12, 1.12, 1.18, 0.45, 0.44)
        nodes += Node(body(0.0, 4.12, 0.6), 1.30 * lung, 1.26, 1.48 * lung, 0.39, 0.38)
        nodes += Node(body(0.0, 4.34, 2.0), 1.42 * lung, 1.45, 1.66 * lung, 0.33, 0.32)
        val shoulder = body(0.0, 4.85, 3.2)
        nodes += Node(shoulder, 1.12, 1.18, 1.34, 0.28, 0.26)

        // The neck: a swan's curve from the shoulders to the back of the skull, longer in the bow than in the reach.
        val rise = (body(0.0, 5.65, 3.95) - shoulder).normalize()
        val bow = 0.42 * shoulder.distanceTo(s.head) + 0.7
        val p1 = shoulder + rise * bow * 1.05
        val p2 = s.head - gaze * (bow * 0.72) + Vec3(0.0, 0.55, 0.0)
        for (i in 1..NECK) {
            val t = i / NECK.toDouble()
            val u = 1 - t
            val p = shoulder * (u * u * u) + p1 * (3 * u * u * t) + p2 * (3 * u * t * t) + s.head * (t * t * t)
            val r = 0.98 * (1 - smooth(t * 1.25)) + 0.54
            nodes += Node(p, r * 0.92, r, r * 1.02, 0.27 * (1 - t), 0.26 * (1 - t) + 0.02)
        }

        val neckFrom = 1 - (NECK + 1.0) / nodes.size
        val rings = tube(hide, nodes, Skin.BODY, half = 12, per = 3) { t, along ->
            // Level across the back; up the neck it turns from the shoulders' line to the head's.
            if (t < neckFrom) UP.cross(along) else X.lerp(headSide, smooth((t - neckFrom) / (1 - neckFrom)))
        }
        crest(rings)
        places = rings.filterIndexed { i, _ -> i % 4 == 0 }.map { it.p }
    }

    private fun tailRadius(k: Double) = 0.05 + 1.02 * Math.pow(1 - k, 1.25)

    /** The ridge of the back: horn blades leaning towards the tail, tallest over the shoulders. */
    private fun crest(rings: List<Ring>) {
        var since = 0.0
        for (i in 1 until rings.size - 2) {
            val ring = rings[i]
            since += ring.p.distanceTo(rings[i - 1].p)
            val tall = (0.16 + 0.62 * min(1.0, ring.node.top)) * if (ring.node.v < 0.27) 0.85 else 1.0
            if (since < 0.36 + tall * 0.42 || tall < 0.22) continue
            since = 0.0
            val base = ring.p + ring.up * (ring.node.top - 0.08)
            spike(base, base + ring.up * tall - ring.along * (tall * 0.75), 0.13 + tall * 0.20, 0.07, ring.along, Skin.HORN, ring.node.at)
        }
        // The tail ends in a blade.
        val tip = rings.first()
        val across = tip.along.cross(tip.up).normalize()
        for (side in SIDES) spike(rings[4].p, rings[1].p + across * (0.75 * side), 0.16, 0.06, tip.along, Skin.HORN, 0.98)
        spike(rings[3].p, tip.p - tip.along * 0.9, 0.16, 0.06, across, Skin.HORN, 0.99)
    }

    // ── the head ───────────────────────────────────────────────────────────

    private fun head(s: Stance, gaze: Vec3, side: Vec3) {
        val up = gaze.cross(side).normalize()
        fun h(x: Double, y: Double, z: Double) = s.head + side * (x * SKULL) + up * (y * SKULL) + gaze * (z * SKULL)
        val across: (Double, Vec3) -> Vec3 = { _, _ -> side }

        val skull = tube(hide, SKULL_NODES.map { (z, w, top, low) -> Node(h(0.0, 0.0, z), w * SKULL, top * SKULL, low * SKULL, ((z + 0.35) / 2.97), 0.02) }, Skin.HEAD, half = 10, per = 3, side = across)

        // Where the front of the skull is at so far across and so high, a hair above the hide.
        fun surface(x: Double, y: Double, lift: Double = 0.02): Vec3 {
            fun z(i: Int) = (skull[i].p - s.head).dot(gaze) / SKULL
            fun reach(i: Int) = skull[i].node.let { (x * SKULL / it.w).let { a -> a * a } + (y * SKULL / it.top).let { b -> b * b } }
            val i = (skull.size - 2 downTo 1).firstOrNull { reach(it) <= 1 } ?: return h(x, y, 1.0 + lift)
            val (inside, outside) = reach(i) to reach(i + 1)
            return h(x, y, z(i) + (z(i + 1) - z(i)) * (1 - inside) / (outside - inside) + lift)
        }

        // The jaw turns about its hinge under the back of the skull.
        val open = s.jaw.toDouble()
        fun j(x: Double, y: Double, z: Double) = h(x, -0.24 + y * cos(open) - z * sin(open), 0.45 + z * cos(open) + y * sin(open))
        val jawUp = up * cos(open) + gaze * sin(open)
        tube(hide, JAW_NODES.map { (z, w, top, low) -> Node(j(0.0, -0.13, z), w * SKULL, top * SKULL, low * SKULL, (z + 0.1) / 2.16, 0.02) }, Skin.JAW, half = 8, per = 3, side = across)
        mouth = j(0.0, 0.1, 1.5)

        for (i in 0 until TEETH) {
            val k = i / (TEETH - 1.0)
            val z = 1.50 + 0.94 * k
            // Two long fangs near the front, the rest graded behind them.
            val fang = if (i == TEETH - 2) 0.30 else if (i == TEETH - 4) 0.20 else 0.10 + 0.05 * ((i * 7) % 3) / 2.0
            for (x in SIDES) {
                val w = widthAt(SKULL_NODES, z) * 0.95
                spike(h(x * w, -0.10, z), h(x * w * 0.96, -0.13 - fang, z - 0.02), 0.060, 0.055, gaze, Skin.TOOTH, 0.02, round = true)
                val jz = 0.80 + 1.10 * k
                val jw = widthAt(JAW_NODES, jz) * 0.80
                val low = if (i == TEETH - 1) 0.26 else 0.07 + 0.05 * ((i * 5) % 3) / 2.0
                spike(j(x * jw, -0.14, jz), j(x * jw * 1.02, low, jz + 0.02), 0.05, 0.045, gaze, Skin.TOOTH, 0.02, round = true)
            }
        }

        for (x in SIDES) {
            // The brow: a ridge grown out of the skull, lying along the top of the eye and cutting it off, so that it glowers.
            horn(listOf(h(x * 0.88, 0.70, 0.40), surface(x * 0.58, 0.46), surface(x * 0.44, 0.41), surface(x * 0.28, 0.33), surface(x * 0.16, 0.25, -0.02)), listOf(0.02, 0.11, 0.11, 0.09, 0.03), Skin.HEAD, side, 0.02, v0 = 0.02, v1 = 0.27)
            // The great horns, swept back and up; a lesser pair below; three thorns behind the jaw.
            horn(listOf(h(x * 0.42, 0.50, 0.35), h(x * 0.60, 0.98, -0.30), h(x * 0.95, 1.35, -1.15), h(x * 1.22, 1.95, -1.95), h(x * 1.12, 2.75, -2.40)), listOf(0.27, 0.24, 0.18, 0.11, 0.01), Skin.HORN, side, 0.04)
            horn(listOf(h(x * 0.60, 0.22, 0.25), h(x * 0.88, 0.26, -0.35), h(x * 1.12, 0.34, -1.05), h(x * 1.30, 0.50, -1.75)), listOf(0.14, 0.12, 0.08, 0.01), Skin.HORN, side, 0.04)
            for (k in 0..2) {
                val low = -0.12 - 0.17 * k
                spike(h(x * 0.66, low, 0.45 - 0.05 * k), h(x * (1.18 - 0.10 * k), low - 0.12 - 0.08 * k, -0.42 + 0.12 * k), 0.10, 0.07, gaze, Skin.HORN, 0.04)
            }
            spike(h(x * 0.18, 0.22, 2.30), h(x * 0.25, 0.42, 2.06), 0.08, 0.06, gaze, Skin.HORN, 0.02)
            spike(j(x * 0.24, -0.34, 1.65), j(x * 0.27, -0.72, 1.42), 0.08, 0.05, gaze, Skin.HORN, 0.02)
        }
        for (k in 0..3) spike(h(0.0, 0.70 - 0.05 * k, 0.15 + 0.30 * k), h(0.0, 1.12 - 0.14 * k, -0.25 + 0.30 * k), 0.13, 0.05, gaze, Skin.HORN, 0.02)

        eyes = SIDES.map { x ->
            eye(x) { across, high -> surface(across, high) }
            surface(x * EYE_X, EYE_Y, 0.1)
        }
    }

    private fun widthAt(nodes: List<DoubleArray>, z: Double): Double {
        val i = nodes.indexOfLast { it[0] <= z }.coerceIn(0, nodes.size - 2)
        val (a, b) = nodes[i] to nodes[i + 1]
        return a[1] + (b[1] - a[1]) * ((z - a[0]) / (b[0] - a[0])).coerceIn(0.0, 1.0)
    }

    /**
     * An eye lying in the hide itself, narrow and pointed at both corners, the outer one higher: every point of it is taken
     * from [surface], so nothing stands out of the skull from any side. [x] is the flank.
     */
    private fun eye(x: Int, surface: (Double, Double) -> Vec3) {
        val rows = 5
        val cols = 17
        val grid = Grid(rows, cols)
        for (i in 0 until rows) for (j in 0 until cols) {
            val r = i / (rows - 1.0)
            val a = 2 * PI * j / (cols - 1)
            val u = r * cos(a)
            val v = r * sin(a) * abs(sin(a))
            val (dx, dy) = u * EYE_LONG to v * EYE_HIGH
            grid.set(i, j, surface(x * EYE_X + dx * cos(EYE_SLANT) - x * dy * sin(EYE_SLANT), EYE_Y + x * dx * sin(EYE_SLANT) + dy * cos(EYE_SLANT)), Skin.EYE, 0.5 + 0.5 * u, 0.5 - 0.5 * v, 0.0)
        }
        eyeballs.add(grid, closed = true)
    }

    // ── the legs ───────────────────────────────────────────────────────────

    private fun foreleg(s: Stance, side: Int, body: (Double, Double, Double) -> Vec3) {
        val ground = s.ground[if (side > 0) 0 else 1].toDouble()
        val planted = Vec3(side * 1.95, ground, 3.5)
        val foot = planted.lerp(body(side * 1.25, 2.35, 4.6), s.pawing.toDouble())
        val hang = s.pawing * 0.9
        val shoulder = body(side * 0.98, 4.05, 2.35)
        val wrist = foot + Vec3(0.0, 0.62, -0.22)
        val elbow = bend(shoulder, wrist, 1.95, 1.75, Vec3(side * 0.45, 0.0, -1.0))
        limb(body(side * 0.62, 4.75, 2.1), shoulder, elbow, wrist, foot + Vec3(0.0, 0.24, 0.02), doubleArrayOf(0.55, 0.88, 0.50, 0.33, 0.36))
        paw(foot, hang, 1.0, 0.58)
        // A thorn at the elbow.
        spike(elbow, elbow + Vec3(side * 0.25, 0.25, -0.85), 0.16, 0.10, Vec3(0.0, 1.0, 0.0), Skin.HORN, 0.45)
    }

    private fun hindleg(s: Stance, side: Int, pelvis: Vec3) {
        val ground = s.ground[if (side > 0) 2 else 3].toDouble()
        val foot = Vec3(side * 2.05, ground, -1.75)
        val hip = pelvis + Vec3(side * 0.92, -0.05, 0.05)
        val hock = foot + Vec3(0.0, 1.30, -1.00)
        val knee = bend(hip, hock, 1.85, 1.75, Vec3(side * 0.42, 0.15, 1.0))
        limb(pelvis + Vec3(side * 0.55, 0.45, -0.1), hip, knee, hock, foot + Vec3(0.0, 0.26, -0.05), doubleArrayOf(0.70, 1.08, 0.66, 0.34, 0.40))
        paw(foot, 0.0, 1.12, 0.62)
        spike(hock, hock + Vec3(0.0, 0.35, -0.75), 0.15, 0.09, Vec3(0.0, 1.0, 0.0), Skin.HORN, 0.6)
    }

    private fun limb(root: Vec3, joint: Vec3, mid: Vec3, low: Vec3, foot: Vec3, r: DoubleArray) {
        val points = listOf(root, joint, mid, low, foot)
        tube(hide, points.mapIndexed { i, p -> Node(p, r[i] * 0.88, r[i], r[i] * 1.05, i / 4.0, 0.40 + 0.05 * i) }, Skin.LEG, half = 8, per = 5) { _, _ -> X }
    }

    /** Toes splayed on the ground, each ending in a hooked claw; [hang] radians they droop by when the foot is off it. */
    private fun paw(foot: Vec3, hang: Double, size: Double, at: Double) {
        for (angle in TOES) {
            val dir = Vec3(sin(angle), 0.0, cos(angle))
            val long = size * if (angle == TOES.last()) 0.62 else 1.0
            fun p(reach: Double, y: Double) = foot + dir * (reach * long * cos(hang)) + Vec3(0.0, y * size - reach * long * sin(hang), 0.0)
            val across = UP.cross(dir)
            tube(hide, listOf(Node(p(-0.05, 0.30), 0.27 * size, 0.27 * size, 0.24 * size, 0.60, at), Node(p(0.50, 0.27), 0.21 * size, 0.23 * size, 0.20 * size, 0.76, at), Node(p(0.88, 0.17), 0.17 * size, 0.17 * size, 0.15 * size, 0.88, at), Node(p(1.06, 0.12), 0.05, 0.05, 0.05, 0.96, at)), Skin.LEG, half = 5, per = 2) { _, _ -> across }
            horn(listOf(p(0.86, 0.22), p(1.16, 0.25), p(1.42, 0.12), p(1.54, -0.03)), listOf(0.13, 0.11, 0.07, 0.01).map { it * size }, Skin.CLAW, across, at)
        }
    }

    /** The joint between two bones of lengths [l1] and [l2] from [a] to [c], bent towards [way]. */
    private fun bend(a: Vec3, c: Vec3, l1: Double, l2: Double, way: Vec3): Vec3 {
        val line = c - a
        val d = line.length().coerceIn(0.05, (l1 + l2) * 0.999)
        val dir = line.normalize()
        val x = (l1 * l1 - l2 * l2 + d * d) / (2 * d)
        val h = sqrt(max(0.0, l1 * l1 - x * x))
        return a + dir * x + (way - dir * way.dot(dir)).normalize() * h
    }

    // ── the wings ──────────────────────────────────────────────────────────

    private fun wing(s: Stance, side: Int, body: (Double, Double, Double) -> Vec3, turned: (Double, Double, Double) -> Vec3) {
        val open = s.spread.toDouble()
        val hand = s.hand.toDouble()
        /** A direction between folded and open, raised about the spine, mirrored to its side. */
        fun way(folded: Vec3, wide: Vec3, k: Double, raise: Double): Vec3 {
            val d = folded.lerp(wide, k).normalize()
            val (c, n) = cos(raise) to sin(raise)
            return turned(side * (d.x * c - d.y * n), d.x * n + d.y * c, d.z)
        }
        val raise = s.raise.toDouble()
        val root = body(side * 0.80, 5.15, 1.75)
        val elbow = root + way(Vec3(0.34, 0.38, -0.86), Vec3(0.74, 0.64, -0.24), open, raise * 0.7) * 4.6
        val wrist = elbow + way(Vec3(0.02, 0.50, 0.86), Vec3(0.86, 0.46, 0.16), open, raise) * 5.0
        val ruffle = 0.05 * sin(s.time * 0.16)
        val fingers = FINGERS.mapIndexed { k, finger ->
            val d = way(finger.folded, finger.wide, hand, raise * 1.1 + ruffle * (k - 1))
            // Each droops towards its tip, as something long and thin does.
            val droop = turned(-0.25 * side, -0.75, -0.45) * (0.10 * finger.length)
            (0..FINGER_STEPS).map { i -> (i / FINGER_STEPS.toDouble()).let { t -> wrist + d * (finger.length * t) + droop * (t * t) } }
        }

        // Bone: the arm, then the fingers.
        val armSide = turned(0.0, 0.3, 1.0).normalize()
        tube(hide, listOf(Node(body(side * 0.4, 4.7, 1.8), 0.50, 0.50, 0.50, 0.0, 0.42), Node(root, 0.52, 0.50, 0.50, 0.1, 0.46), Node(root.lerp(elbow, 0.5), 0.40, 0.42, 0.36, 0.3, 0.50), Node(elbow, 0.36, 0.38, 0.34, 0.5, 0.55), Node(elbow.lerp(wrist, 0.5), 0.29, 0.31, 0.27, 0.75, 0.60), Node(wrist, 0.32, 0.33, 0.30, 1.0, 0.65)), Skin.ARM, half = 6, per = 3) { _, _ -> armSide }
        fingers.forEach { points ->
            tube(hide, points.mapIndexed { i, p -> (i / FINGER_STEPS.toDouble()).let { t -> (0.24 * (1 - t) + 0.045).let { r -> Node(p, r, r, r, t, 0.65 + 0.32 * t) } } }, Skin.ARM, half = 4, per = 2) { _, _ -> armSide }
        }
        horn(listOf(wrist, wrist + turned(side * 0.05, 0.55, 0.35), wrist + turned(side * 0.02, 0.95, 0.85), wrist + turned(0.0, 0.95, 1.30)), listOf(0.22, 0.18, 0.10, 0.01), Skin.CLAW, X, 0.66)

        // Cloth: between each two fingers, from the last one back to the flank, and the web before the elbow.
        val belly = turned(0.0, 0.10, -1.0) * (0.75 * open)
        for (k in 0 until fingers.size - 1) {
            cloth(belly * 0.8, 0.68, 0.97) { t, reach -> along(fingers[k], reach).lerp(along(fingers[k + 1], reach), t) }
        }
        val hip = body(side * 1.0, 4.3, -2.2)
        cloth(belly, 0.55, 0.95) { t, reach ->
            val top = if (t < 0.5) wrist.lerp(elbow, t * 2) else elbow.lerp(root, t * 2 - 1)
            top.lerp(fingers.last().last().lerp(hip, t), reach)
        }
        cloth(belly * -0.2, 0.55, 0.62, scallop = 0.0) { t, reach ->
            val bone = if (t < 0.5) wrist.lerp(elbow, t * 2) else elbow.lerp(root, t * 2 - 1)
            bone.lerp(wrist.lerp(root, t), reach * 0.55)
        }
    }

    private fun along(points: List<Vec3>, t: Double): Vec3 {
        val f = t.coerceIn(0.0, 1.0) * (points.size - 1)
        val i = f.toInt().coerceAtMost(points.size - 2)
        return points[i].lerp(points[i + 1], f - i)
    }

    /**
     * A sheet of membrane: [at] gives its point [t] of the way across and a share of the way down; the edge between two
     * fingers is bowed in by [scallop], and the middle filled out by [belly] as if air lay in it.
     */
    private fun cloth(belly: Vec3, from: Double, to: Double, scallop: Double = 0.24, at: (Double, Double) -> Vec3) {
        val grid = Grid(CLOTH, CLOTH)
        for (i in 0 until CLOTH) for (j in 0 until CLOTH) {
            val down = i / (CLOTH - 1.0)
            val t = j / (CLOTH - 1.0)
            val arch = sin(PI * t)
            val p = at(t, down * (1 - scallop * arch)) + belly * (arch * sin(PI * 0.62 * down))
            grid.set(i, j, p, Skin.MEMBRANE, t, down, from + (to - from) * down)
        }
        hide.add(grid, closed = false)
    }

    // ── shapes ─────────────────────────────────────────────────────────────

    /** A tapering horn through [points]. */
    private fun horn(points: List<Vec3>, radii: List<Double>, skin: Skin, side: Vec3, at: Double, v0: Double = 0.0, v1: Double = 1.0) {
        tube(hide, points.mapIndexed { i, p -> Node(p, radii[i], radii[i], radii[i], v0 + (v1 - v0) * i / (points.size - 1), at) }, skin, half = 4, per = 3) { _, _ -> side }
    }

    /** A blade or a cone from [base] to [tip]: [long] half its length along [grain], [thin] half its thickness across it. */
    private fun spike(base: Vec3, tip: Vec3, long: Double, thin: Double, grain: Vec3, skin: Skin, at: Double, round: Boolean = false) {
        val mid = base.lerp(tip, 0.5)
        val (l, w) = if (round) 0.62 to 0.62 else 0.55 to 0.7
        tube(hide, listOf(Node(base, thin, long, long, 0.0, at), Node(mid, thin * w, long * l, long * l, 0.5, at), Node(tip, 0.004, 0.004, 0.004, 1.0, at)), skin, half = 3, per = 1) { _, along ->
            grain.cross(along).let { if (it.lengthSqr() < 1e-4) X else it }
        }
    }

    /**
     * A tube through [nodes], smoothed to [per] rings between each two, [half] faces from belly to back on either flank.
     * [side] is the way across it at a share of its length, given the way along; it is squared to the line here.
     */
    private fun tube(into: Mesh, nodes: List<Node>, skin: Skin, half: Int, per: Int, side: (Double, Vec3) -> Vec3): List<Ring> {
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
        into.add(grid, closed = true)
        return rings
    }

    /** A sheet of points, each with its place on the skin and when it appears. */
    private class Grid(val rows: Int, val cols: Int) {
        val p = FloatArray(rows * cols * 3)
        val uv = FloatArray(rows * cols * 2)
        val at = FloatArray(rows * cols)

        fun set(i: Int, j: Int, v: Vec3, skin: Skin, u: Double, down: Double, at: Double) = set(i, j, v.x, v.y, v.z, skin, u, down, at)

        fun set(i: Int, j: Int, x: Double, y: Double, z: Double, skin: Skin, u: Double, down: Double, at: Double) {
            val k = i * cols + j
            p[k * 3] = x.toFloat(); p[k * 3 + 1] = y.toFloat(); p[k * 3 + 2] = z.toFloat()
            // Half a pixel in from the edge of its region, or a neighbour's colour bleeds in along the seam.
            uv[k * 2] = ((skin.x + 0.5 + u.coerceIn(0.0, 1.0) * (skin.w - 1)) / SHEET).toFloat()
            uv[k * 2 + 1] = ((skin.y + 0.5 + down.coerceIn(0.0, 1.0) * (skin.h - 1)) / SHEET).toFloat()
            this.at[k] = at.toFloat()
        }
    }

    /** Quads as they will be drawn: place, skin, normal and when, [STRIDE] floats a corner. */
    private class Mesh {
        var data = FloatArray(1 shl 16)
        var size = 0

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
    }

    /** Writes the hide: each corner as opaque as [formed] (0 nothing, 1 whole) has reached it, times [alpha]. */
    fun write(pose: PoseStack.Pose, buffer: VertexConsumer, rgb: Int, light: Int, formed: Float, alpha: Float = 1f) =
        write(hide, pose, buffer, rgb, light) { at -> ((formed * (1 + FRONT) - at) / FRONT).coerceIn(0f, 1f) * alpha }

    fun writeEyes(pose: PoseStack.Pose, buffer: VertexConsumer, light: Int, alpha: Float) = write(eyeballs, pose, buffer, 0xFFFFFF, light) { alpha }

    private inline fun write(mesh: Mesh, pose: PoseStack.Pose, buffer: VertexConsumer, rgb: Int, light: Int, alpha: (Float) -> Float) {
        val d = mesh.data
        for (i in 0 until mesh.size step STRIDE) {
            buffer.addVertex(pose, d[i], d[i + 1], d[i + 2])
                .setColor((alpha(d[i + 8]) * 255).toInt() shl 24 or rgb)
                .setUv(d[i + 3], d[i + 4]).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light)
                .setNormal(pose, d[i + 5], d[i + 6], d[i + 7])
        }
    }

    private class Finger(val folded: Vec3, val wide: Vec3, val length: Double)

    companion object {
        /** Where the skull sits on its length and how far apart the feet are: what [MindDragon] reckons a stance by. */
        const val SKULL = 1.18
        const val HIP = 3.9
        const val EYE_Y = 0.27
        val FEET = listOf(1.95 to 3.5, -1.95 to 3.5, 2.05 to -1.75, -2.05 to -1.75)

        private const val EYE_X = 0.45
        private const val EYE_LONG = 0.18
        private const val EYE_HIGH = 0.085
        private const val EYE_SLANT = 0.38
        private const val CROUCH = 1.7
        private const val TAIL = 13
        private const val TAIL_STEP = 1.05
        private const val NECK = 8
        private const val TEETH = 8
        private const val CLOTH = 9
        private const val FINGER_STEPS = 6
        private const val SHEET = 512.0
        private const val STRIDE = 9

        /** How broad the edge of the forming is, as a share of the whole body. */
        private const val FRONT = 0.22f

        private val UP = Vec3(0.0, 1.0, 0.0)
        private val X = Vec3(1.0, 0.0, 0.0)
        private val SIDES = listOf(1, -1)
        private val TOES = listOf(-0.52, 0.0, 0.52, 2.75)

        /** z, half-width, height above and below the axis: from inside the neck to the snout. */
        private val SKULL_NODES = listOf(
            doubleArrayOf(-0.35, 0.44, 0.44, 0.46), doubleArrayOf(0.05, 0.58, 0.56, 0.54), doubleArrayOf(0.50, 0.76, 0.68, 0.46),
            doubleArrayOf(1.00, 0.76, 0.68, 0.32), doubleArrayOf(1.34, 0.60, 0.44, 0.24), doubleArrayOf(1.62, 0.42, 0.25, 0.20),
            doubleArrayOf(2.00, 0.35, 0.20, 0.18), doubleArrayOf(2.34, 0.33, 0.24, 0.18), doubleArrayOf(2.54, 0.22, 0.16, 0.13), doubleArrayOf(2.62, 0.02, 0.02, 0.02),
        )
        private val JAW_NODES = listOf(
            doubleArrayOf(-0.10, 0.40, 0.14, 0.18), doubleArrayOf(0.40, 0.56, 0.13, 0.26), doubleArrayOf(0.90, 0.43, 0.10, 0.21),
            doubleArrayOf(1.40, 0.31, 0.09, 0.19), doubleArrayOf(1.80, 0.26, 0.09, 0.18), doubleArrayOf(2.00, 0.16, 0.07, 0.11), doubleArrayOf(2.06, 0.02, 0.02, 0.02),
        )
        private val FINGERS = listOf(
            Finger(Vec3(0.10, -0.38, -0.92), Vec3(0.94, 0.26, -0.20), 8.2), Finger(Vec3(0.13, -0.48, -0.86), Vec3(0.80, -0.38, -0.46), 7.8),
            Finger(Vec3(0.15, -0.58, -0.80), Vec3(0.46, -0.74, -0.50), 6.6), Finger(Vec3(0.16, -0.68, -0.71), Vec3(0.08, -0.86, -0.50), 5.4),
        )

        private operator fun Vec3.plus(o: Vec3): Vec3 = add(o)
        private operator fun Vec3.minus(o: Vec3): Vec3 = subtract(o)
        private operator fun Vec3.times(k: Double): Vec3 = scale(k)

        private fun smooth(t: Double): Double = t.coerceIn(0.0, 1.0).let { it * it * (3 - 2 * it) }
    }
}
