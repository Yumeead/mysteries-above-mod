package me.vangoo.mysteries.client.render

import me.vangoo.mysteries.client.render.Waters.Companion.ease
import me.vangoo.mysteries.client.render.arts.Painter
import me.vangoo.mysteries.client.render.arts.chance
import me.vangoo.mysteries.net.payload.TyrantShape
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.util.Mth
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.CollisionContext
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The corrosive downpour of an Ocean Songster: a cloud, a ball of water that swells under it with its shade growing on the ground,
 * the moment it bursts, and a rain that falls on the first thing in its way, so a roof is a roof.
 */
object Deluges {

    /** What the rain would meet first under each half a block. */
    private class Tops(private val level: ClientLevel, val from: Double, private val deep: Double) {
        private val known = HashMap<Long, Double>()
        fun forget() = known.clear()
        fun at(x: Double, z: Double): Double {
            val (i, k) = Mth.floor(x * 2) to Mth.floor(z * 2)
            return known.getOrPut(i.toLong() shl 32 or (k.toLong() and 0xFFFFFFFFL)) {
                val p = Vec3((i + 0.5) / 2, from, (k + 0.5) / 2)
                val hit = level.clip(ClipContext(p, p.add(0.0, -deep, 0.0), ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, CollisionContext.empty()))
                if (hit.type == HitResult.Type.MISS) from - deep else hit.location.y
            }
        }
    }

    private class Cloud(val told: TyrantShape.Deluge, level: ClientLevel) {
        var age = 0
        var gone = -1
        val tops = Tops(level, told.at.y + told.high - 0.4, told.high + 6.0)
        val floor = Tides.Ground(level, told.at.y)
        val ball: Vec3 get() = told.at.add(0.0, told.high - 1.0 - size(TyrantShape.Deluge.HANGS.toDouble()), 0.0)
        /** How big the ball is by then. */
        fun size(at: Double) = minOf(2.1, told.high * 0.26) * ease((at - 5) / (TyrantShape.Deluge.HANGS - 7))
    }

    private val clouds = ArrayList<Cloud>()

    fun accept(payload: TyrantShape.Deluge) { clouds += Cloud(payload, Minecraft.getInstance().level ?: return) }

    fun accept(payload: TyrantShape.Break) = clouds.filter { it.told.id == payload.body && it.gone < 0 }.forEach { it.gone = it.age }

    fun clear() = clouds.clear()

    fun tick() {
        val level = Minecraft.getInstance().level ?: return clear()
        val r = level.random
        for (cloud in clouds) {
            cloud.age++
            if (cloud.age % 20 == 0) cloud.tops.forget()
            if (cloud.gone < 0 && cloud.age > TyrantShape.Deluge.HANGS + TyrantShape.Deluge.RAINS) cloud.gone = cloud.age
            if (cloud.age == TyrantShape.Deluge.HANGS && cloud.gone < 0) burst(cloud, r)
            if (cloud.age > TyrantShape.Deluge.HANGS + 4 && cloud.gone < 0) repeat(26) {
                val a = r.nextDouble() * 2 * PI
                val far = TyrantShape.Deluge.RADIUS * sqrt(r.nextDouble())
                val (x, z) = cloud.told.at.x + cos(a) * far to cloud.told.at.z + sin(a) * far
                val y = cloud.tops.at(x, z)
                Damp.touch(level, x, z, y, 0.8f, false)
                // It leaps back off what it falls on.
                if (r.nextInt(3) == 0) Tides.fling(Vec3(x, y + 0.05, z), Vec3((r.nextDouble() - 0.5) * 0.1, 0.09 + 0.09 * r.nextDouble(), (r.nextDouble() - 0.5) * 0.1), y, 0.05 + 0.03 * r.nextDouble())
            }
        }
        clouds.removeIf { it.gone >= 0 && it.age - it.gone > EBB }
    }

    private fun burst(cloud: Cloud, r: net.minecraft.util.RandomSource) {
        val size = cloud.size(TyrantShape.Deluge.HANGS.toDouble())
        repeat(320) {
            val a = r.nextDouble() * 2 * PI
            val up = r.nextDouble() * 2 - 1
            val out = Vec3(cos(a) * sqrt(1 - up * up), up, sin(a) * sqrt(1 - up * up))
            val at = cloud.ball.add(out.scale(size * (0.5 + 0.5 * r.nextDouble())))
            Tides.fling(at, out.multiply(0.42, 0.2, 0.42).scale(0.5 + 0.8 * r.nextDouble()).add(0.0, -0.05, 0.0), cloud.tops.at(at.x + out.x * 2, at.z + out.z * 2), 0.07 + 0.09 * r.nextDouble())
        }
    }

    fun submit(context: LevelRenderContext) {
        if (clouds.isEmpty()) return
        val client = Minecraft.getInstance()
        val level = client.level ?: return
        val partial = client.deltaTracker.getGameTimeDeltaPartialTick(false).toDouble()
        for (cloud in clouds) draw(context, level, cloud, cloud.age + partial)
    }

    private fun draw(context: LevelRenderContext, level: ClientLevel, cloud: Cloud, age: Double) {
        val told = cloud.told
        val camera = context.levelState().cameraRenderState.pos
        val left = if (cloud.gone < 0) 1.0 else 1 - ease((age - cloud.gone) / EBB)
        val since = age - TyrantShape.Deluge.HANGS
        Thunders.cloud(context, told.at.add(0.0, told.high.toDouble(), 0.0), TyrantShape.Deluge.RADIUS + 0.4, ease(age / 16) * left, age, told.id, 0.0)
        val size = cloud.size(age)
        if (since < 0 && size > 0.05 && cloud.gone < 0) {
            // It sags before it goes, and shakes as more runs into it.
            val sag = 1 + 0.35 * ease((since + 7) / 7)
            val at = cloud.ball.add(0.05 * sin(age * 0.9), -0.4 * ease((since + 7) / 9), 0.05 * cos(age * 1.1))
            Waters(at, camera).apply {
                globe(at, size, age * 1.5, tall = sag, thin = 0.3)
                for (k in 0 until 5) {
                    val a = k * 2 * PI / 5 + age * 0.09
                    val top = told.at.add(cos(a) * 2.4, told.high.toDouble(), sin(a) * 2.4)
                    val to = at.add(cos(a + 0.9) * size * 0.5, size * 0.75, sin(a + 0.9) * size * 0.5)
                    strand(List(9) { i -> val q = i / 8.0; top.lerp(to, q).add(cos(a + 1.6) * 0.5 * sin(PI * q), 0.0, sin(a + 1.6) * 0.5 * sin(PI * q)) }, age + k * 5, run = 0.3) { q -> (0.05 + 0.12 * q) * ease((age - 6) / 6) }
                }
            }.submit(context.poseStack(), context.submitNodeCollector(), camera, Waters.lit(level, at, at.add(0.0, -size - 0.5, 0.0)))
        }
        if (since in 0.0..SPLASH && cloud.gone < 0) torn(context, level, cloud, since)
        // Under it the ground darkens, sharper the nearer it is to falling.
        val near = ease(age / TyrantShape.Deluge.HANGS)
        val radius = 1.0 + 1.9 * near
        Thunders.stain(context, level, told.at, TyrantShape.Deluge.RADIUS, 0x040A10, cloud.floor) { q, _, _ ->
            val d = q * TyrantShape.Deluge.RADIUS
            val shade = 0.26 * ease(age / 18) * left * (1 - ease((q - 0.6) * 2.5))
            val spot = if (since > 6) 0.0 else 0.5 * near * (1 - ease((d - radius * 0.6) / (radius * 0.7))) * (1 - ease(since / 6))
            maxOf(shade, spot).toFloat()
        }
        if (since > -1) rain(context, level, cloud, since + 1, left)
    }

    /** The ball flies apart in tongues of water, and what falls runs out over the ground. */
    private fun torn(context: LevelRenderContext, level: ClientLevel, cloud: Cloud, since: Double) {
        val camera = context.levelState().cameraRenderState.pos
        val size = cloud.size(TyrantShape.Deluge.HANGS.toDouble())
        val seed = cloud.told.id
        // How long the middle of it is on its way down.
        val falls = sqrt((cloud.ball.y - cloud.told.at.y) / PULL)
        Waters(cloud.ball, camera).apply {
            for (k in 0 until TONGUES) {
                val a = k * 2.39996
                val up = 1 - 2 * (k + 0.5) / TONGUES
                val out = Vec3(cos(a) * sqrt(1 - up * up), up, sin(a) * sqrt(1 - up * up))
                val rush = 0.16 + 0.2 * chance(k, seed, 11)
                fun at(t: Double) = cloud.ball.add(out.multiply(1.0, 1.25, 1.0).scale(size * (0.55 + 0.3 * chance(k, seed, 12)))).add(out.multiply(rush, rush * 0.5, rush).scale(t)).add(0.0, -PULL * t * t, 0.0)
                val floor = cloud.tops.at(at(since).x, at(since).z)
                val points = List(8) { i -> at((since - TRAIL * (1 - i / 7.0)).coerceAtLeast(-0.35 * (1 - i / 7.0))) }
                if (points.first().y <= floor) continue
                val thick = (0.34 + 0.3 * chance(k, seed, 13)) * (1 - 0.6 * ease(since / 12))
                strand(points.map { Vec3(it.x, maxOf(it.y, floor), it.z) }, since + k * 3, run = 0.5, froth = { q -> 0.25 + 0.6 * q }) { q -> thick * sin(PI * (0.1 + 0.85 * q)).coerceAtLeast(0.0) }
            }
            val t = since - falls
            if (t > 0) ripple(cloud.told.at, 0.6 + 0.55 * t, 0.6 * (1 - ease(t / (SPLASH - falls))), 1.6, since, seed, 0.6, cloud.floor::at)
        }.submit(context.poseStack(), context.submitNodeCollector(), camera, Waters.lit(level, cloud.told.at.add(0.0, 1.0, 0.0), cloud.ball), (1 - ease((since - SPLASH + 5) / 5)).toFloat(), film = since > falls)
    }

    private fun rain(context: LevelRenderContext, level: ClientLevel, cloud: Cloud, since: Double, left: Double) {
        val told = cloud.told
        val camera = context.levelState().cameraRenderState.pos
        val much = ease(since / 7) * left
        val streaks = Mesh()
        val high = told.at.y + told.high - 0.5
        val span = (told.high + 3) / FALLS
        for (i in 0 until STREAKS) {
            val beat = since / span + chance(i, told.id, 1)
            val n = beat.toInt()
            if (chance(i, n, 2) > much) continue
            val a = 2 * PI * chance(i, n, 3)
            val far = TyrantShape.Deluge.RADIUS * sqrt(chance(i, n, 4).toDouble())
            val (x, z) = told.at.x + cos(a) * far to told.at.z + sin(a) * far
            val top = high - (beat - n) * (told.high + 3)
            val floor = cloud.tops.at(x, z)
            val long = 0.55 + 0.45 * chance(i, n, 5)
            if (top <= floor || top - long > high) continue
            val (hi, lo) = minOf(top, high) to maxOf(top - long, floor)
            val off = Vec3(x, (hi + lo) / 2, z).subtract(camera)
            if (off.x * off.x + off.z * off.z < 0.8) continue
            val side = Vec3(-off.z, 0.0, off.x).normalize().scale(0.5 / 16 + 0.0012 * off.length())
            fun v(y: Double, s: Int) = Vector3f((off.x + side.x * s).toFloat(), (y - camera.y).toFloat(), (off.z + side.z * s).toFloat())
            streaks.quad(v(lo, -1), v(lo, 1), v(hi, 1), v(hi, -1), floatArrayOf(0f, 1f, 1f, 1f, 1f, 0f, 0f, 0f), TINTS[i % TINTS.size], Vector3f(0f, 1f, 0f))
        }
        val light = Waters.lit(level, told.at.add(0.0, 1.0, 0.0), told.at.add(0.0, told.high * 0.5, 0.0))
        streaks.submit(context.poseStack(), context.submitNodeCollector(), RenderTypes.entityTranslucent(Plaster.PLAIN), light, 0xFFFFFF, 0.72f)
        // It eats what it falls on: a thin reek goes up.
        val painter = Painter(context.poseStack(), context.submitNodeCollector(), light)
        for (i in 0 until 16) {
            val beat = since / 34 + chance(i, told.id, 6)
            val n = beat.toInt()
            val t = beat - n
            val a = 2 * PI * chance(i, n, 7)
            val far = TyrantShape.Deluge.RADIUS * 0.95 * sqrt(chance(i, n, 8).toDouble())
            val (x, z) = told.at.x + cos(a) * far to told.at.z + sin(a) * far
            val p = Vec3(x + 0.2 * sin(t * 5 + i), cloud.tops.at(x, z) + 0.12 + 0.9 * t, z).subtract(camera)
            if (p.lengthSqr() > 2.5) painter.billow(Vector3f(p.x.toFloat(), p.y.toFloat(), p.z.toFloat()), (0.2 + 0.3 * t).toFloat(), 0xA9B98A, i, (0.3 * sin(PI * t) * much).toFloat())
        }
        painter.submit()
    }

    private const val STREAKS = 520
    private const val FALLS = 0.95
    private const val EBB = 26.0
    private const val SPLASH = 20.0
    private const val TONGUES = 44
    private const val TRAIL = 3.2
    private const val PULL = 0.055

    /** Sea water that has gone bad. */
    private val TINTS = intArrayOf(0x8FC3B4, 0xA9CE9E, 0x6FAFB2, 0xC2DDB0)
}
