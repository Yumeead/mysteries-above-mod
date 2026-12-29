package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import me.vangoo.mysteries.client.render.arts.chance
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.util.LightCoordsUtil
import net.minecraft.world.phys.Vec3
import java.util.Random
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * The Tyrant's lightning, told as it truly goes: a thin leader feels its way down in jerks, a thread rises to meet it from
 * the head of whoever it has chosen, they touch and the whole channel burns white, and it burns again twice, weaker. Then
 * snakes of it run out over the ground.
 *
 * The channel is solid white in a halo, not light alone: by day light adds nothing to a bright sky.
 */
internal class Bolts {

    /** One limb of the channel: where it leaves the trunk as a share of the way down, and its own points. */
    private class Limb(val from: Double, val points: List<Vec3>, val thick: Double)

    /** [age] in ticks from the first jerk; it strikes at [STRIKE]. */
    fun strike(sky: Vec3, head: Vec3, seed: Long, age: Double) {
        if (age < 0 || age > GONE) return
        val limbs = tree(sky, head, seed)
        if (age < STRIKE) {
            // It goes in jerks: a run, a stop, a run.
            val steps = 7
            val t = age / STRIKE * steps
            val front = (floor(t) + Waters.ease((t - floor(t)) * 2.2)) / steps
            for (limb in limbs) run(limb, 0.0, front, 0.5f + 0.2f * chance(age.toInt(), 1, 1), 0.35, tip = true)
            // And from below something answers.
            val rise = Waters.ease((age - STRIKE * 0.45) / (STRIKE * 0.55))
            if (rise > 0) {
                val top = limbs[0].points.let { it[(it.size * 0.86).toInt()] }
                run(Limb(0.0, jagged(head, head.lerp(top, rise), 0.22, Random(seed + age.toLong())), 1.0), 0.0, 1.0, 0.85f, 0.3, tip = true)
            }
            return
        }
        val since = age - STRIKE
        // Three times: whole, and twice again along the same way.
        val burn = maxOf(flare(since, 0.0, 2.6), 0.75 * flare(since, 4.0, 2.0), 0.55 * flare(since, 7.0, 3.4))
        if (burn > 0.02) for ((i, limb) in limbs.withIndex()) if (i == 0 || since < 3.2) run(limb, 0.0, 1.0, burn.toFloat(), if (i == 0) 1.0 + 0.7 * burn else 0.6 * burn, tip = false)
    }

    /** Snakes running over the ground from [at], [reach] blocks at most. */
    fun snakes(at: Vec3, reach: Double, many: Int, seed: Int, age: Double, ground: (Double, Double) -> Double) {
        val gone = 1 - Waters.ease((age - 9) / 9)
        if (age < 0 || gone <= 0) return
        for (i in 0 until many) {
            val beat = (age / 1.6).toInt()
            var a = 2 * PI * (i + 0.6 * chance(i, seed, 1)) / many
            val long = reach * (0.45 + 0.55 * chance(i, seed, 2)) * Waters.ease(age / 6)
            val tail = long * Waters.ease((age - 5) / 10)
            var p = at
            var far = 0.0
            var k = 0
            val seen = ArrayList<Vec3>()
            while (far < long && k < 40) {
                a += 1.5 * (chance(i, k + seed * 7, 3) - 0.5) + 0.5 * (chance(i, k, beat) - 0.5)
                val step = 0.22 + 0.2 * chance(i, k, 4)
                val x = p.x + cos(a) * step; val z = p.z + sin(a) * step
                val q = Vec3(x, ground(x, z) + 0.05 + 0.10 * chance(i, k, beat + 5), z)
                if (far >= tail) seen += q
                p = q; far += step; k++
            }
            if (seen.size > 1) strips += Strip(seen, DoubleArray(seen.size) { j -> 0.75 * gone * (1 - 0.7 * j / seen.size) }, gone.toFloat())
        }
    }

    /** One thread from [a] to [b], broken anew with every [beat]; [wide] 1 is a whole channel. [fine]: how short its pieces are. */
    fun spark(a: Vec3, b: Vec3, beat: Long, how: Float, wide: Double, stray: Double = 0.14, fine: Double = 0.2) {
        if (how <= 0.03f) return
        val points = jagged(a, b, a.distanceTo(b) * stray, Random(beat * 7919L + 13), fine)
        strips += Strip(points, DoubleArray(points.size) { i -> wide * (0.55 + 0.45 * sin(PI * i / (points.size - 1))) }, how)
    }

    /** Discharges running over something [wide] across and [tall], its foot at [at]: [many] short arcs, each somewhere else with every beat. */
    fun crawl(at: Vec3, wide: Double, tall: Double, many: Double, seed: Int, age: Double, how: Float, thick: Double = 0.3) {
        for (i in 0 until ceil(many).toInt()) {
            val clock = age / 2.2 + chance(i, seed, 1)
            val beat = clock.toInt()
            if (chance(i, beat, seed) > many / ceil(many) * 0.8) continue
            val a = 2 * PI * chance(i, beat, 2)
            val h = tall * chance(i, beat, 3)
            val b = a + (0.7 + 0.9 * chance(i, beat, 4)) * if (i % 2 == 0) 1 else -1
            val k = (h + tall * 0.5 * (chance(i, beat, 5) - 0.5)).coerceIn(0.0, tall)
            fun on(q: Double, high: Double, out: Double) = at.add(cos(q) * wide * out, high, sin(q) * wide * out)
            val fade = how * (1 - 0.7 * (clock - beat)).toFloat()
            val top = on((a + b) / 2, (h + k) / 2 + 0.04 * tall, 0.72)
            spark(on(a, h, 0.52), top, beat * 31L + i, fade, thick, fine = wide * 0.2)
            spark(top, on(b, k, 0.52), beat * 37L + i, fade, thick, fine = wide * 0.2)
        }
    }

    /** A line of lightning from [a] to [b], [age] ticks old: straight at first, and it strays as it goes out. */
    fun line(a: Vec3, b: Vec3, seed: Int, age: Double, how: Float, wide: Double) {
        val way = b.subtract(a)
        val n = (way.length() / 0.5).toInt().coerceIn(2, 140)
        val loose = 0.03 + 0.05 * age
        strips += Strip(List(n + 1) { i -> a.add(way.scale(i / n.toDouble())).add((chance(i, seed, 1) - 0.5) * loose, (chance(i, seed, 2) - 0.5) * loose, (chance(i, seed, 3) - 0.5) * loose) }, DoubleArray(n + 1) { i -> wide * (0.7 + 0.6 * chance(i, seed + age.toInt(), 4)) }, how)
    }

    private fun flare(t: Double, from: Double, long: Double): Double = if (t < from) 0.0 else (1 - (t - from) / long).coerceIn(0.0, 1.0).let { it * (2 - it) }

    private fun tree(sky: Vec3, head: Vec3, seed: Long): List<Limb> {
        val r = Random(seed)
        val trunk = jagged(sky, head, sky.distanceTo(head) * 0.085, r)
        val down = head.subtract(sky)
        val out = arrayListOf(Limb(0.0, trunk, 1.0))
        repeat(9) {
            val q = 0.08 + 0.72 * r.nextDouble()
            val from = trunk[(q * (trunk.size - 1)).toInt()]
            val a = r.nextDouble() * 2 * PI
            val long = down.length() * (0.1 + 0.2 * r.nextDouble())
            val tip = from.add(down.normalize().scale(long * 0.75)).add(cos(a) * long * 0.7, 0.0, sin(a) * long * 0.7)
            val limb = jagged(from, tip, long * 0.09, r)
            out += Limb(q, limb, 0.6)
            if (r.nextBoolean()) { val m = limb[limb.size / 2]; out += Limb(q + 0.08, jagged(m, m.add(down.normalize().scale(long * 0.35)).add(sin(a) * long * 0.3, 0.0, cos(a) * long * 0.3), long * 0.05, r), 0.35) }
        }
        return out
    }

    /** Halved over and over, each middle thrown aside by less than the one before. */
    private fun jagged(a: Vec3, b: Vec3, throwBy: Double, r: Random, fine: Double = 0.35): List<Vec3> {
        var points = listOf(a, b)
        var by = throwBy
        while (points.size < 48 && points[0].distanceTo(points[1]) > fine) {
            points = points.zipWithNext().flatMap { (p, q) -> listOf(p, p.lerp(q, 0.4 + 0.2 * r.nextDouble()).add((r.nextDouble() - 0.5) * 2 * by, (r.nextDouble() - 0.5) * by, (r.nextDouble() - 0.5) * 2 * by)) } + points.last()
            by *= 0.6
        }
        return points
    }

    /** The part of [limb] the front has come to; [front] is a share of the whole way down, from the sky. */
    private fun run(limb: Limb, tail: Double, front: Double, how: Float, wide: Double, tip: Boolean) {
        val n = limb.points.size - 1
        val seen = (((front - limb.from) / (1 - limb.from).coerceAtLeast(0.3) * if (limb.from > 0) 1.8 else 1.0).coerceIn(0.0, 1.0) * n).toInt()
        val first = (tail * n).toInt()
        if (seen - first < 1) return
        strips += Strip(limb.points.subList(first, seen + 1), DoubleArray(seen + 1 - first) { i ->
            val k = first + i
            wide * limb.thick * (if (tip && limb.from == 0.0) 1 + 1.4 * (1 - (seen - k) / 6.0).coerceAtLeast(0.0) else 1.0) * (1 - 0.75 * if (limb.from > 0) k / n.toDouble() else 0.0)
        }, how)
    }

    /** An unbroken strip turned to the eye. Its halo fades outwards from the core: laid on as bands it falls to rectangles. */
    private class Strip(val points: List<Vec3>, val wide: DoubleArray, val how: Float)
    private val strips = ArrayList<Strip>()

    fun submit(context: LevelRenderContext) {
        val camera = context.levelState().cameraRenderState.pos
        // What passes right by the eye would be a wall before it: the nearer, the thinner.
        for (s in strips) for (k in s.points.indices) if (s.wide[k] > 0.15) s.wide[k] *= (s.points[k].distanceTo(camera) / 4).coerceIn(0.12, 1.0)
        submit(context.poseStack(), context.submitNodeCollector(), camera)
    }

    /** [poses] has its origin in the eye, which is at [camera] where the strips are told. */
    fun submit(poses: PoseStack, collector: SubmitNodeCollector, camera: Vec3) {
        if (strips.isEmpty()) return
        val drawn = strips.toList()
        // Where each point's breadth lies: across the sight, and across the mean of the two pieces that meet there.
        fun side(points: List<Vec3>, reach: Int) = List(points.size) { k ->
            val way = points[minOf(k + reach, points.size - 1)].subtract(points[maxOf(k - reach, 0)])
            way.cross(points[k].subtract(camera)).let { if (it.lengthSqr() < 1e-9) Vec3(0.0, 1.0, 0.0) else it.normalize() }
        }
        val sides = drawn.map { side(it.points, 1) }
        // The halo does not follow every kink: at so broad a strip each would stand out in a spike.
        val halos = drawn.map { s ->
            Strip(List(s.points.size) { k -> (-2..2).map { s.points[(k + it).coerceIn(0, s.points.size - 1)] }.reduce(Vec3::add).scale(1 / 5.0) }, DoubleArray(s.points.size) { k -> (-3..3).sumOf { s.wide[(k + it).coerceIn(0, s.points.size - 1)] } / 7 * minOf(1.0, 0.15 + minOf(k, s.points.size - 1 - k) / 4.0) }, s.how).let { it to side(it.points, 3) }
        }
        fun band(pose: PoseStack.Pose, buffer: VertexConsumer, s: Strip, side: List<Vec3>, near: Double, to: Double, inner: Int, outer: Int, light: Int?) {
            for (k in 0 until s.points.size - 1) for (hand in intArrayOf(-1, 1)) {
                val corners = listOf(Triple(k, 0.0, inner), Triple(k + 1, 0.0, inner), Triple(k + 1, to, outer), Triple(k, to, outer))
                for ((i, far, argb) in if (hand > 0) corners else corners.reversed()) {
                    val p = s.points[i].add(side[i].scale(hand * far * PIXEL * s.wide[i])).subtract(camera).scale(near)
                    buffer.addVertex(pose, p.x.toFloat(), p.y.toFloat(), p.z.toFloat()).setColor(argb).also { if (light != null) it.setLight(light) }
                }
            }
        }
        collector.submitCustomGeometry(poses, RenderTypes.lightning()) { pose, buffer ->
            for ((s, side) in halos) band(pose, buffer, s, side, HALO_BACK, 13.0, argbOf(BLUE, 0.5f * s.how), argbOf(BLUE, 0f), null)
        }
        // A pack shades painted white to clay; there light itself is strong enough to be seen by day.
        if (ShaderPacks.inUse) collector.submitCustomGeometry(poses, RenderTypes.lightning()) { pose, buffer ->
            for ((s, side) in drawn.zip(sides)) {
                band(pose, buffer, s, side, 1.0, 3.2, argbOf(SILVER, s.how), argbOf(SILVER, 0f), null)
                band(pose, buffer, s, side, 0.996, 1.5, argbOf(0xFFFFFF, s.how), argbOf(0xFFFFFF, 0.8f * s.how), null)
            }
        } else collector.submitCustomGeometry(poses, RenderTypes.textBackground()) { pose, buffer ->
            for ((s, side) in drawn.zip(sides)) {
                band(pose, buffer, s, side, 1.0, 2.6, argbOf(SILVER, 0.9f * s.how), argbOf(SILVER, 0.55f * s.how), LightCoordsUtil.FULL_BRIGHT)
                band(pose, buffer, s, side, 0.996, 1.3, argbOf(0xFFFFFF, s.how), argbOf(0xFFFFFF, s.how), LightCoordsUtil.FULL_BRIGHT)
            }
        }
    }

    companion object {
        const val STRIKE = 7.0
        const val GONE = STRIKE + 11
        private const val BLUE = 0x7FB2FF
        /** Vanilla's light writes depth: a halo level with its core hides it, so it stands a little further off. */
        private const val HALO_BACK = 1.05
        private const val SILVER = 0xCFE4FF
    }
}
