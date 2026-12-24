package me.vangoo.mysteries.client.render.arts

import com.mojang.blaze3d.vertex.PoseStack
import me.vangoo.mysteries.client.render.Mesh
import me.vangoo.mysteries.client.render.Plaster
import me.vangoo.mysteries.client.render.blend
import me.vangoo.mysteries.client.render.smooth
import me.vangoo.mysteries.pathways.whitetower.arts.Core
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.OrderedSubmitNodeCollector
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.texture.TextureAtlas
import net.minecraft.client.renderer.texture.TextureAtlasSprite
import net.minecraft.client.resources.model.sprite.SpriteId
import net.minecraft.resources.Identifier
import net.minecraft.util.LightCoordsUtil
import net.minecraft.util.RandomSource
import org.joml.Vector3f
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * How spells look (Mystic Arts design §2): a function of what a spell is made of, where it goes and how old it is, in blocks
 * from wherever the pose stack stands. The fight and the theatre on the page call the same code and differ in nothing but the
 * scale of that stack, so the theatre cannot promise what the fight does not keep. It draws solid matter only: the game's own
 * particles and lights would not shrink with the page.
 *
 * Every essence has a shape of its own before it has a colour. Fire is torn, broad and rises; frost is straight, thin and
 * pointed. A frame of either form with nothing in it carries plaster dust.
 */
internal class Painter(private val poses: PoseStack, private val collector: OrderedSubmitNodeCollector, private val light: Int) {

    private val hot = Mesh()
    private val cold = Mesh()
    private val dust = Mesh()
    private val flames = Mesh()
    private val burnt = Mesh()

    /** Everything painted so far goes to the frame. */
    fun submit() {
        burnt.submit(poses, collector, RenderTypes.entityCutout(Plaster.GRAIN), light)
        cold.submit(poses, collector, RenderTypes.entityCutout(Plaster.FROST), LightCoordsUtil.max(light, DIM))
        dust.submit(poses, collector, RenderTypes.entityCutout(Plaster.PLAIN), light)
        hot.submit(poses, collector, RenderTypes.entityCutout(Plaster.GRAIN), LightCoordsUtil.FULL_BRIGHT)
        flames.submit(poses, collector, RenderTypes.entityCutout(TextureAtlas.LOCATION_BLOCKS), LightCoordsUtil.FULL_BRIGHT)
    }

    // ── Forms ───────────────────────────────────────────────────────────────

    /** A ray from [from] to [to], [age] ticks old, that lasts [ticks]. */
    fun ray(core: Core?, from: Vector3f, to: Vector3f, age: Float, ticks: Float) {
        if (age <= 0f) return
        val way = Vector3f(to).sub(from)
        val long = way.length()
        if (long < 0.1f) return
        way.div(long)
        val side = Vector3f(way).cross(if (kotlin.math.abs(way.y) < 0.95f) UP else Vector3f(1f, 0f, 0f)).normalize()
        val rise = Vector3f(side).cross(way)
        val front = long * smooth(age / 6f)
        val r = RandomSource.create(7)
        fun at(s: Float, x: Float, y: Float) = Vector3f(from).fma(s, way).fma(x, side).fma(y, rise)
        when (core) {
            // A jet: narrow and white in the palm, torn and red at the far end, and what is torn off goes up.
            Core.FIRE -> {
                val spent = (age - ticks) / 8f
                val n = (long * 42).toInt().coerceIn(90, 640)
                for (i in 0 until n) {
                    val (phase, a, wide) = Triple(r.nextFloat(), r.nextFloat() * 6.283f, r.nextFloat())
                    val size = 0.07f + 0.1f * r.nextFloat()
                    val flicker = (r.nextFloat() - 0.5f) * 0.2f
                    // It leaves the hand thick and is drawn out thin on the way.
                    val s = Math.pow(((phase + age * JET / long) % 1f).toDouble(), 1.7).toFloat() * long
                    val k = s / long
                    // It stops at the hand first and the last of it flies on.
                    if (s > front || (spent > 0f && k < spent)) continue
                    val open = 0.02f + (0.05f + 0.42f * smooth(s / 6f)) * wide
                    val turn = a + s * 1.1f + age * 0.25f
                    val p = at(s, cos(turn) * open, sin(turn) * open)
                    p.y += 0.35f * wide * wide * smooth(s / 5f)
                    val heat = (1.02f - smooth(s / 7f) * 0.5f - wide * 0.55f + flicker).coerceIn(0f, 1f)
                    hot.speck(p.x, p.y, p.z, size * (0.28f + 0.95f * smooth(s / 5f)) * (1.15f - 0.6f * wide), fire(heat), glow = true)
                }
                val m = (long / 0.5f).toInt().coerceIn(3, 40)
                for (i in 1..m) {
                    val s = long * ((i + age * 0.35f) % m) / m
                    if (s > front || s < 0.6f || (spent > 0f && s / long < spent)) continue
                    flame(at(s, 0f, -0.08f), 0.22f + 0.5f * smooth(s / 5f), i * 40f + age * 6, Vector3f(way).add(0f, 0.35f + 0.5f * smooth(s / 6f), 0f))
                }
                if (front >= long * 0.98f && spent < 1f) for (i in 0 until 5) {
                    val a = i * 1.257f + age * 0.21f
                    flame(Vector3f(to).fma(0.28f * cos(a), side).fma(0.28f * sin(a), rise).fma(-0.1f, way), 0.5f + 0.15f * sin(age + i), i * 70f, UP)
                }
            }
            // The air itself freezes along a line: a crooked spear of ice, thorns out of it, and then it breaks and falls.
            Core.FROST -> {
                val over = age - ticks
                val n = (long / 0.42f).toInt().coerceAtLeast(2)
                for (i in 0 until n) {
                    val s = i * long / n
                    val (x, y) = (r.nextFloat() - 0.5f) * 0.05f to (r.nextFloat() - 0.5f) * 0.05f
                    val (turn, fat, thorns) = Triple(r.nextFloat() * 1.5f, 0.05f + 0.045f * r.nextFloat(), r.nextInt(3))
                    val born = smooth((front - s) / 0.8f)
                    val seeds = FloatArray(thorns * 4) { r.nextFloat() }
                    val late = r.nextFloat() * 5
                    if (born <= 0f) continue
                    val fall = (over - late).coerceAtLeast(0f)
                    val gone = 1 - smooth((fall - 4) / 9f)
                    if (gone <= 0f) continue
                    val sink = -0.018f * fall * fall
                    val a = at(s - 0.12f, x, y).add(0f, sink, 0f)
                    val b = at(s + long / n * 1.35f * born, x * 0.3f, y * 0.3f).add(0f, sink * (0.7f + late * 0.1f), 0f)
                    cold.spike(a, b, fat * 1.5f * born * gone, turn = turn, shoulder = 0.9f)
                    for (t in 0 until thorns) {
                        val out = seeds[t * 4] * 6.283f
                        val grown = smooth((front - s - 0.5f) / 2.2f) * gone
                        val reach = (0.14f + 0.26f * seeds[t * 4 + 1]) * grown
                        val root = at(s + seeds[t * 4 + 2] * 0.3f, 0f, 0f).add(0f, sink, 0f)
                        cold.spike(root, Vector3f(root).fma(cos(out) * reach, side).fma(sin(out) * reach, rise).fma(reach * 0.7f, way), 0.045f * grown, turn = out)
                    }
                }
                if (front >= long * 0.98f) crust(to, 0.5f, age - 6, over, 9, Vector3f(way).negate())
            }
            null -> puff(from, way, long, front, age, ticks, side, rise)
        }
    }

    /** The ball itself at [at], flying along [way]. */
    fun ball(core: Core?, at: Vector3f, way: Vector3f, age: Float) {
        when (core) {
            Core.FIRE -> {
                for ((i, c) in SHELL.withIndex()) {
                    // Dark crust and light cracks crawl over it.
                    val heat = 0.5f + 0.5f * sin(c.x * 3.1f + age * 0.5f + i) * sin(c.y * 2.7f - age * 0.37f + i * 0.7f)
                    val far = 0.07f * (0.94f + 0.1f * sin(age * 0.9f + i))
                    hot.speck(at.x + c.x * far, at.y + c.y * far, at.z + c.z * far, 0.082f, fire(0.18f + 0.75f * heat), glow = true)
                }
                val back = Vector3f(way).normalize().negate()
                for (i in 0 until 4) flame(Vector3f(at).fma(0.1f + 0.2f * i, back).add(0f, -0.2f + 0.02f * i, 0f), 0.62f - 0.12f * i, i * 47f + age * 11, Vector3f(back).add(0f, 0.9f, 0f))
                val r = RandomSource.create(5)
                for (i in 0 until 16) {
                    val t = ((r.nextFloat() + age * 0.09f) % 1f)
                    val p = Vector3f(at).fma(t * 1.5f, back).add((r.nextFloat() - 0.5f) * 0.4f, (r.nextFloat() - 0.4f) * 0.4f + t * 0.3f, (r.nextFloat() - 0.5f) * 0.4f)
                    hot.speck(p.x, p.y, p.z, 0.09f * (1 - t), fire(0.8f - 0.7f * t), glow = true)
                }
            }
            Core.FROST -> {
                val r = RandomSource.create(9)
                val spin = age * 0.24f
                for (i in 0 until 18) {
                    val d = around(r)
                    val turned = Vector3f(d.x * cos(spin) - d.z * sin(spin), d.y, d.x * sin(spin) + d.z * cos(spin))
                    cold.spike(at, Vector3f(at).fma(0.24f + 0.2f * r.nextFloat(), turned), 0.13f, turn = r.nextFloat())
                }
            }
            null -> for (c in SHELL) if ((c.x + c.y + c.z).toInt() % 2 == 0) dust.speck(at.x + c.x * 0.06f, at.y + c.y * 0.06f, at.z + c.z * 0.06f, 0.05f, 0xFFFFFF, 64f)
        }
    }

    /** The ball come down on [at], [age] ticks ago, over [wide] blocks each way; what it leaves is there for [stays]. */
    fun burst(core: Core?, at: Vector3f, wide: Float, age: Float, stays: Float) {
        if (age < 0f) return
        val r = RandomSource.create(13)
        when (core) {
            Core.FIRE -> {
                stain(at, wide * 0.8f, smooth(age / 8f) * (1 - smooth((age - stays - 14) / 12f)), 0x2A211B, 0x4A3527)
                for (i in 0 until 26) {
                    val (a, far, up) = Triple(r.nextFloat() * 6.283f, (0.35f + 0.65f * r.nextFloat()) * wide * 1.15f, 0.12f + 0.2f * r.nextFloat())
                    val t = age / (9f + 5 * r.nextFloat())
                    if (t >= 1f) continue
                    val d = far * (1 - (1 - t) * (1 - t))
                    hot.speck(at.x + cos(a) * d, at.y + up * age - 0.017f * age * age + 0.1f, at.z + sin(a) * d, 0.2f * (1 - t * 0.7f), fire(1 - t * 0.9f), glow = true)
                }
                // It runs out over the ground and burns lower towards the rim.
                for (i in 0 until 20) {
                    val a = i * 2.4f
                    val far = wide * 0.92f * kotlin.math.sqrt(i / 20f)
                    val own = smooth((age - far * 2.2f) / 4f) * (1 - smooth((age - stays + far * 3) / 9f))
                    if (own > 0.05f) flame(Vector3f(at.x + cos(a) * far, at.y - 0.02f, at.z + sin(a) * far), (1.15f - 0.5f * far / wide) * own * (0.9f + 0.12f * sin(age * 0.7f + i)), i * 53f, UP)
                }
            }
            Core.FROST -> {
                stain(at, wide * 0.95f, smooth(age / 9f) * (1 - smooth((age - stays - 8) / 14f)), 0xE9EDEC, 0xCBD2D2)
                for (i in 0 until 34) {
                    val a = i * 2.4f + r.nextFloat() * 0.5f
                    val far = wide * 0.9f * kotlin.math.sqrt((i + 0.5f) / 34f)
                    val tall = (1.05f - 0.75f * far / wide) * (0.6f + 0.7f * r.nextFloat())
                    val grown = spring((age - far * 2.4f) / 5f)
                    val end = age - stays - r.nextFloat() * 8
                    val left = 1 - smooth(end / 6f)
                    if (grown <= 0f || left <= 0f) continue
                    val foot = Vector3f(at.x + cos(a) * far, at.y - 0.05f, at.z + sin(a) * far)
                    val lean = 0.25f + 0.5f * far / wide
                    cold.spike(foot, Vector3f(foot).add(cos(a) * lean * tall * grown, tall * grown * left, sin(a) * lean * tall * grown), (0.13f + 0.1f * tall) * left, turn = r.nextFloat() * 1.5f)
                    if (end > 0f) for (k in 0..1) cold.speck(foot.x + cos(a + k) * end * 0.05f, at.y + (tall * 0.6f - 0.02f * end * end).coerceAtLeast(0.03f), foot.z + sin(a + k) * end * 0.05f, 0.09f, 0xFFFFFF)
                }
            }
            null -> for (i in 0 until 30) {
                val (a, far) = r.nextFloat() * 6.283f to r.nextFloat() * wide * 0.6f
                val t = age / 14f
                if (t < 1f) dust.speck(at.x + cos(a) * far * smooth(t * 1.5f), at.y + 0.1f + 0.5f * sin(t * 3.14f) * r.nextFloat(), at.z + sin(a) * far * smooth(t * 1.5f), 0.08f * (1 - t), 0xFFFFFF, 64f)
            }
        }
    }

    // ── What is left on a body ──────────────────────────────────────────────

    /** A body [tall] and [wide], its feet at [at], met by [core] [age] ticks ago; it is over it after [stays]. */
    fun body(core: Core?, at: Vector3f, wide: Float, tall: Float, age: Float, stays: Float) {
        if (age < 0f || core == null) return
        val held = smooth(age / 5f) * (1 - smooth((age - stays) / 8f))
        if (held <= 0.02f) return
        val r = RandomSource.create(17)
        when (core) {
            Core.FIRE -> for (i in 0 until 9) {
                val a = i * 2.4f + 0.3f
                val up = tall * 0.8f * (i / 9f)
                flame(Vector3f(at.x + cos(a) * wide * 0.52f, at.y + up, at.z + sin(a) * wide * 0.52f), wide * (1.15f - 0.4f * i / 9f) * held * (0.9f + 0.15f * sin(age * 0.8f + i * 2)), i * 61f + 20, UP)
            }
            // Ice climbs from the feet to the chest and holds.
            Core.FROST -> for (i in 0 until 16) {
                val a = i * 2.4f
                val level = (i / 16f) * 0.62f
                val grown = spring((age - level * 14) / 5f) * (1 - smooth((age - stays) / 8f))
                if (grown <= 0f) continue
                val foot = Vector3f(at.x + cos(a) * wide * 0.42f, at.y + tall * level - 0.05f, at.z + sin(a) * wide * 0.42f)
                val reach = tall * (0.2f + 0.16f * r.nextFloat()) * grown
                cold.spike(foot, Vector3f(foot).add(cos(a) * reach * 0.45f, reach, sin(a) * reach * 0.45f), wide * 0.34f * grown, turn = r.nextFloat())
            }
        }
    }

    // ── Matter ──────────────────────────────────────────────────────────────

    /** The living bit of the substance that is a core: a tongue over embers, a crystal that grows and draws back. */
    fun essence(core: Core, at: Vector3f, size: Float, age: Float, lit: Float) {
        when (core) {
            Core.FIRE -> {
                val r = RandomSource.create(3)
                for (i in 0 until 12) {
                    val a = i * 2.4f
                    val far = 0.2f * size * kotlin.math.sqrt(i / 12f)
                    hot.speck(at.x + cos(a) * far, at.y - 0.18f * size + 0.05f * size * r.nextFloat(), at.z + sin(a) * far, 0.13f * size, fire(0.25f + 0.4f * lit * (0.5f + 0.5f * sin(age * 0.2f + i))), glow = true)
                }
                flame(Vector3f(at.x, at.y - 0.18f * size, at.z), size * (0.55f + 0.35f * lit) * (1 + 0.06f * sin(age * 0.6f)), 20f, UP)
                flame(Vector3f(at.x, at.y - 0.18f * size, at.z), size * (0.4f + 0.3f * lit) * (1 + 0.08f * sin(age * 0.8f + 1)), 65f, UP)
                val t = (age * 0.05f) % 1f
                hot.speck(at.x + 0.12f * size * sin(age * 0.2f), at.y + size * (0.3f + 0.5f * t), at.z, 0.06f * size * (1 - t), fire(0.8f - t * 0.5f), glow = true)
            }
            Core.FROST -> {
                val r = RandomSource.create(23)
                for (i in 0 until 11) {
                    val d = around(r)
                    // Each needle breathes in its own time, so it is always growing somewhere.
                    val reach = size * (0.24f + 0.16f * r.nextFloat() + (0.05f + 0.07f * lit) * sin(age * 0.07f + i * 1.7f))
                    cold.spike(at, Vector3f(at).fma(reach, d.mul(1f, 1.25f, 1f)), 0.13f * size, turn = r.nextFloat())
                }
                val t = (age * 0.02f) % 1f
                cold.speck(at.x + 0.2f * size * sin(age * 0.1f), at.y - size * (0.2f + 0.4f * t), at.z + 0.1f * size, 0.05f * size * (1 - t), 0xFFFFFF)
            }
        }
    }

    /** Vanilla's own fire, standing at [at] and leaning along [up], as two crossed planes. */
    private fun flame(at: Vector3f, size: Float, yaw: Float, up: Vector3f) {
        val sprite = sprite()
        val top = Vector3f(up).normalize(size * 1.25f)
        for (k in 0..1) {
            val a = Math.toRadians((yaw + k * 90).toDouble()).toFloat()
            val x = Vector3f(cos(a), 0f, sin(a)).mul(size / 2)
            // Along a level ray the planes stand across it, not along the ground.
            if (kotlin.math.abs(top.y) < size * 0.4f) x.set(Vector3f(top).cross(if (k == 0) UP else Vector3f(top).cross(UP)).normalize(size / 2))
            flames.quad(
                Vector3f(at).sub(x), Vector3f(at).add(x), Vector3f(at).add(x).add(top), Vector3f(at).sub(x).add(top),
                floatArrayOf(sprite.u0, sprite.v1, sprite.u1, sprite.v1, sprite.u1, sprite.v0, sprite.u0, sprite.v0), n = Vector3f(0f, 1f, 0f),
            )
        }
    }

    /** What the ground keeps, in whole pixels of an eighth of a block, ragged at the rim. */
    private fun stain(at: Vector3f, wide: Float, share: Float, inner: Int, outer: Int) {
        if (share <= 0.02f) return
        val n = (wide * 8).toInt()
        for (x in -n..n) for (z in -n..n) {
            val far = kotlin.math.sqrt((x * x + z * z).toFloat()) / n
            val own = RandomSource.create((x * 341873L) xor (z * 132897L)).also { it.nextFloat() }.nextFloat()
            if (far + own * 0.45f > share) continue
            val (px, pz) = at.x + x / 8f to at.z + z / 8f
            val y = at.y + 0.015f
            val mesh = if (inner == 0x2A211B) burnt else cold
            mesh.quad(
                Vector3f(px, y, pz), Vector3f(px, y, pz + 0.125f), Vector3f(px + 0.125f, y, pz + 0.125f), Vector3f(px + 0.125f, y, pz),
                floatArrayOf(own, own, own, own, own, own, own, own), blend(inner, outer, far + own * 0.3f), Vector3f(0f, 1f, 0f),
            )
        }
    }

    /** Ice grown on whatever the ray rests on. */
    private fun crust(at: Vector3f, wide: Float, age: Float, over: Float, n: Int, out: Vector3f) {
        val r = RandomSource.create(29)
        for (i in 0 until n) {
            val d = around(r).fma(1.1f, out).normalize()
            val grown = spring((age - i * 0.8f) / 5f) * (1 - smooth((over - 6) / 8f))
            if (grown > 0f) cold.spike(at, Vector3f(at).fma(wide * (0.5f + 0.5f * r.nextFloat()) * grown, d), 0.12f * grown, turn = r.nextFloat())
        }
    }

    private fun puff(from: Vector3f, way: Vector3f, long: Float, front: Float, age: Float, ticks: Float, side: Vector3f, rise: Vector3f) {
        val r = RandomSource.create(41)
        for (i in 0 until 40) {
            val s = ((r.nextFloat() + age * 0.03f) % 1f) * long
            val (x, y) = (r.nextFloat() - 0.5f) * 0.3f to (r.nextFloat() - 0.5f) * 0.3f
            if (s > front || age > ticks) continue
            val p = Vector3f(from).fma(s, way).fma(x, side).fma(y - s * 0.03f, rise)
            dust.speck(p.x, p.y, p.z, 0.06f * (1 - s / long * 0.6f), 0xFFFFFF, 64f)
        }
    }

    companion object {
        private val UP = Vector3f(0f, 1f, 0f)
        private const val JET = 0.55f
        private val DIM = LightCoordsUtil.pack(8, 0)
        private val FIRE = SpriteId(TextureAtlas.LOCATION_BLOCKS, Identifier.withDefaultNamespace("block/fire_0"))

        private fun sprite(): TextureAtlasSprite = Minecraft.getInstance().atlasManager.get(FIRE)

        /** From soot to white heat. */
        private val HEAT = intArrayOf(0x6B1D10, 0xA8300F, 0xD9500F, 0xF4801A, 0xFFB030, 0xFFDC66, 0xFFF7C4)
        fun fire(heat: Float): Int = HEAT[floor(heat.coerceIn(0f, 0.999f) * HEAT.size).toInt()]

        /** The outside of a pixel ball four and a half across the middle. */
        private val SHELL: List<Vector3f> = (-4..4).flatMap { x -> (-4..4).flatMap { y -> (-4..4).map { z -> Vector3f(x.toFloat(), y.toFloat(), z.toFloat()) } } }.filter { it.length() in 3.0f..4.3f }

        private fun around(r: RandomSource): Vector3f {
            val y = r.nextFloat() * 2 - 1
            val a = r.nextFloat() * 6.283f
            val k = kotlin.math.sqrt(1 - y * y)
            return Vector3f(cos(a) * k, y, sin(a) * k)
        }

        /** 0 → 1 with a small overshoot. */
        fun spring(t: Float): Float {
            if (t <= 0f) return 0f
            val x = t.coerceAtMost(1f) - 1
            return 1 + 2.7f * x * x * x + 1.7f * x * x
        }
    }
}
