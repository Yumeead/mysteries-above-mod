package me.vangoo.mysteries.client.render.arts

import com.mojang.blaze3d.vertex.PoseStack
import me.vangoo.domain.spells.Essence
import me.vangoo.domain.spells.Form
import me.vangoo.mysteries.client.render.LightShaft
import me.vangoo.mysteries.client.render.Mesh
import me.vangoo.mysteries.client.render.Plaster
import me.vangoo.mysteries.client.render.ShaderPacks
import me.vangoo.mysteries.client.render.blend
import me.vangoo.mysteries.client.render.smooth
import com.mojang.blaze3d.platform.NativeImage
import me.vangoo.mysteries.modId
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.OrderedSubmitNodeCollector
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.client.renderer.texture.TextureAtlas
import net.minecraft.client.renderer.texture.TextureAtlasSprite
import net.minecraft.resources.Identifier
import net.minecraft.util.ARGB
import net.minecraft.util.LightCoordsUtil
import net.minecraft.util.RandomSource
import net.minecraft.world.phys.Vec3
import org.joml.Matrix4f
import org.joml.Vector3f
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * How spells look (Mystic Arts design §2): a function of what a spell is made of, where it goes and how old it is, in blocks
 * from wherever the pose stack stands. The fight and the theatre on the page call the same code and differ in nothing but the
 * scale of that stack, so the theatre cannot promise what the fight does not keep. It draws solid matter only: the game's own
 * particles and lights would not shrink with the page.
 *
 * Every essence has a **tuft**, the smallest piece of it that can be told by shape alone: a torn tongue of fire, a needle of
 * ice, a shoot with leaves, a lump of the very ground. A form is an arrangement of tufts and the way they move, so any essence
 * goes into any form; fire and frost, the two everybody begins with, have rays and bursts written for them.
 *
 * [tint]: the dye of whoever made the spell. [ground]: what the place is made of. [quiet]: only a shiver of it is seen.
 */
internal class Painter(
    private val poses: PoseStack, private val collector: OrderedSubmitNodeCollector, private val light: Int,
    private val tint: Int = NONE, private val ground: TextureAtlasSprite? = null, private val quiet: Boolean = false,
) {

    /** [clear]: 0 for solid matter, else how much of it is there to see. */
    private class Skin(val texture: Identifier, val lit: Int, val clear: Float, val tone: Int)

    private val meshes = LinkedHashMap<Skin, Mesh>()

    /** Light standing in the air, drawn by [LightShaft] and not as a thing. */
    private class Shaft(val a: Vector3f, val b: Vector3f, val wide: Float, val rgb: Int, val how: Float, val age: Float)
    private val shafts = ArrayList<Shaft>()

    /** A ball of smoke: vanilla's own, turned to the eye. Boxes, however many, never made a cloud. */
    private class Puff(val at: Vector3f, val size: Float, val rgb: Int, val clear: Float, val flip: Boolean)
    private val puffs = ArrayList<Puff>()
    private fun mesh(texture: Identifier, lit: Int, clear: Float = 0f, tone: Int = 0xFFFFFF) =
        meshes.entries.firstOrNull { (k, _) -> k.texture == texture && k.lit == lit && k.clear == clear && k.tone == tone }?.value ?: Mesh().also { it.eye = sight.takeIf { texture in FLYING } }.also { meshes[Skin(texture, lit, clear, tone)] = it }

    private val hot by lazy { mesh(Plaster.GRAIN, LightCoordsUtil.FULL_BRIGHT) }
    private val cold by lazy { mesh(Plaster.FROST, LightCoordsUtil.max(light, DIM), tone = if (tint == NONE) 0xFFFFFF else blend(tint, 0xFFFFFF, 0.35f)) }
    private val matter by lazy { mesh(Plaster.GRAIN, light) }
    private val dust by lazy { mesh(Plaster.PLAIN, light) }

    private val glow by lazy { mesh(Plaster.GRAIN, LightCoordsUtil.FULL_BRIGHT, 0.42f) }
    private val leaves by lazy { mesh(LEAVES, light) }
    private val clods by lazy { mesh(if (ground == null) STONE else TextureAtlas.LOCATION_BLOCKS, light) }
    private val bark by lazy { mesh(ROOTS, light) }
    private val magma by lazy { mesh(MAGMA, LightCoordsUtil.FULL_BRIGHT) }
    private val gem by lazy { mesh(AMETHYST, LightCoordsUtil.max(light, GLASS), tone = if (tint == NONE) 0xFFFFFF else blend(tint, 0xFFFFFF, 0.3f)) }
    private val turf by lazy { mesh(TURF, light) }
    private val plume by lazy { mesh(FEATHER, light) }

    /** Where the eye is in the space painted in, however small that is. */
    internal fun eye(): Vector3f = Vector3f(sight)

    private val sight by lazy { Matrix4f(poses.last().pose()).invert().transformPosition(Vector3f()) }

    private val silks = HashMap<Essence?, Mesh>()

    /** What ribbons of [e] are written into ([ribbon]). */
    internal fun silk(e: Essence?): Mesh = silks.getOrPut(e) {
        val how = Silk.of(e)
        val shades = when {
            e == null -> BARE
            e in FIERY && tint == NONE -> HEAT
            e == Essence.DARK && tint == NONE -> NIGHT
            e == Essence.SMOULDER && tint == NONE -> SOOT
            e == Essence.STEAM -> MIST
            else -> IntArray(6) { tone(e, 0.3f + 0.7f * it / 5) }
        }
        mesh(Wisps.of("${e?.id ?: "bare"}/${if (tint == NONE) "own" else Integer.toHexString(tint and 0xFFFFFF)}", shades), if (how.lit) LightCoordsUtil.FULL_BRIGHT else LightCoordsUtil.max(light, DIM), how.clear)
    }

    private fun smoke() {
        if (puffs.isEmpty()) return
        val eye = eye()
        val right = Vector3f()
        for (p in puffs.sortedByDescending { it.at.distanceSquared(eye) }) {
            val toward = Vector3f(eye).sub(p.at)
            if (toward.lengthSquared() < 1e-6f) continue
            right.set(UP).cross(toward)
            if (right.lengthSquared() < 1e-6f) right.set(1f, 0f, 0f)
            right.normalize(p.size / 2)
            val up = Vector3f(toward).cross(right).normalize(p.size / 2)
            val (u0, u1) = if (p.flip) 1f to 0f else 0f to 1f
            mesh(Greys.of(SMOKE), LightCoordsUtil.max(light, DIM), p.clear).quad(
                Vector3f(p.at).sub(right).sub(up), Vector3f(p.at).add(right).sub(up), Vector3f(p.at).add(right).add(up), Vector3f(p.at).sub(right).add(up),
                floatArrayOf(u0, 1f, u1, 1f, u1, 0f, u0, 0f), p.rgb, UP,
            )
        }
        puffs.clear()
    }

    /** Everything painted so far goes to the frame. */
    fun submit() {
        smoke()
        val pale = silks.filterKeys { it == null || it in PALE }.values.toSet()
        for ((skin, mesh) in meshes) {
            if (mesh.eye == null) mesh.clearOf(sight, 0.8f)
            // A pack shades pale stuff to grey cloth, all but this, which it lays upon what is behind: hence the lower tone, and never for what is dark or burns.
            if (ShaderPacks.inUse && !quiet && mesh in pale) {
                mesh.submit(poses, collector, RenderTypes.entityTranslucentEmissive(skin.texture), skin.lit, blend(skin.tone, 0, 0.28f), alpha = if (skin.clear > 0f) skin.clear else 1f)
                continue
            }
            if (ShaderPacks.inUse && !quiet && skin.texture == Plaster.GRAIN && skin.lit == LightCoordsUtil.FULL_BRIGHT) {
                mesh.shine(poses, collector, skin.tone, if (skin.clear > 0f) skin.clear else 1f)
                continue
            }
            val type = if (skin.clear > 0f || quiet) RenderTypes.entityTranslucent(skin.texture) else RenderTypes.entityCutout(skin.texture)
            mesh.submit(poses, collector, type, if (quiet) light else skin.lit, skin.tone, alpha = if (quiet) 0.16f else if (skin.clear > 0f) skin.clear else 1f)
        }
        meshes.clear()
        silks.clear()
        if (shafts.isEmpty() || quiet) return
        val lights = shafts.toList()
        shafts.clear()
        val plain = ShaderPacks.inUse
        if (!plain && !LightShaft.ready) return
        // The shaft turns its broad side to the eye, so it has to know where the eye is in this space, however small that is.
        val eye = eye()
        val camera = Vec3(eye.x.toDouble(), eye.y.toDouble(), eye.z.toDouble())
        poses.pushPose()
        poses.translate(eye.x, eye.y, eye.z)
        collector.submitCustomGeometry(poses, if (plain) LightShaft.PLAIN else LightShaft.TYPE) { pose, buffer ->
            for (s in lights) {
                val (a, b) = Vec3(s.a.x.toDouble(), s.a.y.toDouble(), s.a.z.toDouble()) to Vec3(s.b.x.toDouble(), s.b.y.toDouble(), s.b.z.toDouble())
                if (plain) LightShaft.drawPlain(pose, buffer, camera, a, b, s.wide * 0.8, s.wide * 1.2, s.rgb, s.how) else LightShaft.draw(pose, buffer, camera, a, b, s.wide * 0.8, s.wide * 1.2, s.rgb, s.how, s.age, 0.0)
            }
        }
        poses.popPose()
    }

    // ── Colour ──────────────────────────────────────────────────────────────

    /** The essence's own scale from its shade to its light, or the dye's. */
    private fun tone(e: Essence, t: Float): Int {
        if (e in FIERY && tint == NONE) return fire(t)
        val middle = if (tint == NONE) e.colour else tint
        return if (t < 0.5f) blend(blend(middle, 0x000000, 0.62f), middle, t * 2) else blend(middle, 0xFFFFFF, (t - 0.5f) * 1.5f)
    }

    private fun burning(t: Float): Int = tone(Essence.FIRE, t)

    // ── Tufts ───────────────────────────────────────────────────────────────

    /** One piece of [e] growing out of [at] along [out], [size] long; [i] tells it from its neighbours. */
    private fun tuft(e: Essence, at: Vector3f, out: Vector3f, size: Float, age: Float, i: Int) {
        if (size < 0.012f) return
        val tip = Vector3f(at).fma(size, out)
        val own = ((i * 7919) and 255) / 255f
        when (e) {
            Essence.FIRE -> tongue(e, at, Vector3f(out).mul(0.6f).add(0f, 0.7f, 0f).normalize(), size * 1.3f, age, i, broad = 0.56f)
            Essence.FROST -> cold.spike(at, tip, size * (0.24f + 0.1f * own), turn = own * 1.5f)
            Essence.WIND -> {
                twist(e, at, out, size, age, i)
                if (i % 3 == 0) leaf(Vector3f(at).fma(size * (0.3f + 0.4f * own), out), size * 0.34f, age * 14 + i * 60, age * 9 + i * 33, LEAF)
            }
            Essence.LIGHT -> {
                tongue(e, at, out, size * 1.15f, age, i, 19f, 0.2f)
                val t = (own + age * 0.03f) % 1f
                hot.speck(at.x + out.x * size * 1.3f * t, at.y + out.y * size * 1.3f * t, at.z + out.z * size * 1.3f * t, size * 0.12f * (1 - t), tone(e, 1f), glow = true)
            }
            Essence.STONE -> clod(Vector3f(at).fma(size * 0.4f, out), size * (0.5f + 0.25f * own), own * 360 + age * 5 * (own - 0.5f), own * 220)
            Essence.LIGHTNING -> crackle(at, tip, age + i * 2.3f, size * 0.055f, i)
            Essence.LIFE -> shoot(at, out, size, age, i, 0x5E8C36, 0x86B84A, true)
            Essence.SMOULDER -> {
                val t = (own + age * 0.022f) % 1f
                val p = Vector3f(at).fma(size * 0.3f, out)
                tongue(e, at, Vector3f(out).add(0f, 0.6f, 0f).normalize(), size * 1.2f, age, i, 22f)
                matter.speck(p.x, p.y, p.z, size * 0.42f, blend(0x1C1715, 0x3A2E2A, own))
                hot.speck(p.x + size * 0.12f, p.y + size * 0.1f, p.z + size * 0.13f, size * 0.24f * (0.7f + 0.3f * sin(age * 0.15f + i)), if (tint == NONE) 0x7A2414 else tone(e, 0.4f), glow = true)
                puff(Vector3f(p.x + 0.2f * size * sin(age * 0.05f + i), p.y + size * (0.2f + 1.5f * t), p.z), size * (0.3f + 0.5f * t) * (1 - t * t), 0x4A4340, i, 0.5f)
            }
            Essence.THIRST -> {
                // A curling flake of dried mud, and the last drop going up out of it.
                val lift = size * (0.2f + 0.12f * sin(age * 0.08f + i))
                plate(Vector3f(at).fma(lift, out), size * 0.62f, own * 360, 24f + 40 * own, blend(0xB08C58, 0xE0C48E, own))
                val t = (own + age * 0.035f) % 1f
                hot.speck(at.x + out.x * lift, at.y + size * (0.2f + 1.1f * t), at.z + out.z * lift, size * 0.17f * (1 - t), if (tint == NONE) 0x6FA8D8 else tone(e, 0.7f), glow = true)
            }
            Essence.PULL -> {
                val t = 1 - (own + age * 0.07f) % 1f
                val a = Vector3f(at).fma(size * 1.25f * t, out)
                val (side, _) = across(out)
                // It bends as it is drawn in.
                ribbon(e, List(6) { j -> val q = (t + 0.12f * j).coerceAtMost(1.2f); Vector3f(at).fma(size * 1.25f * q, out).fma(size * 0.35f * q * q * (if (i % 2 == 0) 1 else -1), side) }, age * 0.05f, size * 0.02f,
                    wide = { q -> size * 0.16f * (1 - q) * smooth((1 - t) * 4) }, worn = { q -> 0.1f + 0.7f * q * t })
                if (i % 4 == 0) clod(a, (size * 0.2f * t).coerceAtMost(0.24f), age * 20 + i * 40, i * 70f)
            }
            Essence.DARK -> {
                val p = Vector3f(at).fma(size * (0.3f + 0.06f * sin(age * 0.11f + i * 2)), out)
                // Nothing shines there: it is black whatever the hour, with a violet hem.
                puff(p, size * 0.72f, 0x0B0912, i, 0.9f, 0f)
                puff(Vector3f(p).fma(size * 0.3f, out), size * 0.34f, if (tint == NONE) 0x191230 else tone(e, 0.3f), i + 1, 0.5f, 0f)
                tongue(e, at, out, size * 1.25f, age, i, 24f, 0.5f)
            }
            Essence.LIFT -> {
                val t = (own + age * 0.012f) % 1f
                val p = Vector3f(at).fma(size * 0.3f, out).add(0.16f * size * sin(age * 0.06f + i), size * 1.1f * t, 0f)
                val whole = sin(t * 3.14f)
                if (i % 2 == 0) feather(p, size * 0.75f * whole, age * 2.2f + i * 50, 30 * sin(age * 0.07f + i)) else clod(p, size * 0.36f * whole, age * 2 + i * 40, age + i * 70)
            }
            Essence.HUSH -> {
                // A ring of a sound that stops, and lies down.
                val t = (own + age * 0.03f) % 1f
                val r = size * (0.95f - 0.75f * t)
                for (k in 0 until 9) {
                    val a = k * 0.698f + i
                    val stir = 0.12f * size * (1 - t) * (if (k % 2 == 0) 1 else -1) * sin(age * 0.9f)
                    dust.speck(at.x + cos(a) * r, at.y + out.y * size * 0.4f + stir, at.z + sin(a) * r, size * 0.13f, tone(e, 0.35f + 0.35f * t), 64f)
                }
            }
            Essence.WITHER -> {
                shoot(at, Vector3f(out).add(0f, -0.35f, 0f).normalize(), size, age * 0.3f, i, 0x2E2622, 0x57463A, false)
                val t = (own + age * 0.04f) % 1f
                hot.speck(at.x + out.x * size * t, at.y + out.y * size * t + 0.3f * size * t, at.z + out.z * size * t, size * 0.18f * (1 - t), if (tint == NONE) 0xB0223A else tone(e, 0.6f), glow = true)
            }
            Essence.STEAM -> {
                if (i % 2 == 0) tongue(e, at, out, size * 1.1f, age, i, 24f, 0.55f)
                val t = (own + age * 0.018f) % 1f
                puff(Vector3f(at).fma(size * 0.3f, out).add(0f, size * 0.8f * t, 0f), size * (0.55f + 0.6f * own) * sin(t * 3.14f), blend(0xD4D8D6, 0xFFFFFF, own), i)
            }
            Essence.WHIRL -> {
                val across = Vector3f(-out.z, 0.55f, out.x)
                tongue(e, at, across.normalize(), size * 1.35f, age, i, 11f, 0.5f)
                if (i % 2 == 0) twist(e, at, out, size, age, i)
            }
            Essence.EMBER -> {
                plate(at, size * 0.85f, own * 360, 14 * own, 0xFFFFFF, if (tint == NONE) magma else hot, if (tint == NONE) 0xFFFFFF else tone(e, 0.5f))
                val t = (own + age * 0.03f) % 1f
                hot.speck(at.x + 0.2f * size * sin(age * 0.2f + i), at.y + size * 1.1f * t, at.z + 0.2f * size * cos(age * 0.17f + i), size * 0.14f * (1 - t), burning(0.85f - 0.6f * t), glow = true)
            }
            Essence.BLIZZARD -> {
                for (k in 0..3) {
                    val a = age * 0.2f + own * 6.28f + k * 1.7f
                    val r = size * (0.35f + 0.2f * k)
                    cold.speck(at.x + cos(a) * r, at.y + size * (0.25f * k + 0.12f * sin(age * 0.13f + k + i)), at.z + sin(a) * r, size * (0.2f - 0.03f * k), 0xFFFFFF)
                }
                if (i % 3 == 0) puff(tip, size * 0.8f, 0xF4F7F8, i)
                if (i % 2 == 0) twist(e, at, out, size * 1.2f, age, i)
            }
            Essence.CRYSTAL -> {
                gem.spike(at, tip, size * (0.3f + 0.12f * own), 0xFFFFFF, turn = own, shoulder = 0.8f)
                // A glint runs up it.
                val t = (own + age * 0.035f) % 1f
                val p = Vector3f(at).lerp(tip, t)
                hot.speck(p.x, p.y, p.z, size * 0.16f * sin(t * 3.14f), RAINBOW[i % 3], glow = true)
            }
            Essence.STORM -> {
                puff(at, size * 0.9f, blend(0x3C4254, 0x687088, own), i)
                if (i % 2 == 0) tongue(e, at, out, size, age, i, 20f, 0.5f)
                if (i % 4 == 0) crackle(at, Vector3f(at).fma(size * 1.4f, Vector3f(out.x, -0.8f, out.z).normalize()), age + i * 3, size * 0.06f, i, 14f)
            }
            Essence.ROOTS -> {
                root(at, out, size, age, i)
                if (i % 3 == 0) clod(Vector3f(at).add(out.x * size * 0.2f, 0f, out.z * size * 0.2f), size * 0.3f, i * 50f, i * 20f)
            }
            Essence.DAWN -> {
                tongue(e, at, out, size * 1.1f, age, i, 24f, 0.2f)
                val t = (own + age * 0.014f) % 1f
                petal(Vector3f(at).add(size * 0.5f * sin(age * 0.05f + i * 2), size * (1.1f - t), size * 0.5f * cos(age * 0.045f + i)), size * 0.3f * sin(t * 3.14f), age * 6 + i * 40, i)
            }
        }
    }

    // ── What tufts are made of ──────────────────────────────────────────────

    private fun rod(mesh: Mesh, a: Vector3f, b: Vector3f, wide: Float, rgb: Int) { mesh.spike(a, b, wide, rgb, turn = 0.785f, shoulder = 0.97f, glow = mesh === hot || mesh === glow) }

    /** Light standing in the air, wide enough for its dust to be seen: a real shaft of it round a thin white heart. */
    private fun beam(a: Vector3f, b: Vector3f, wide: Float, rgb: Int, how: Float, age: Float) {
        shafts += Shaft(Vector3f(a), Vector3f(b), wide, rgb, how, age)
        rod(hot, a, b, wide * 0.16f * how, blend(rgb, 0xFFFFFF, 0.85f))
    }

    /** A broken line of light from [a] to [b]; the same [seed] breaks it the same way. */
    private fun bolt(a: Vector3f, b: Vector3f, seed: Long, wide: Float, forks: Boolean = true, stray: Float = 1f) {
        if (wide < 0.002f) return
        val r = RandomSource.create(seed * 48271L + 11).also { it.nextFloat() }
        val span = Vector3f(b).sub(a)
        val long = span.length()
        val n = (long / 0.3f).toInt().coerceIn(3, 80)
        // What leaves one's own hand passes right by the eye: as thick as it is far off, it would hide where it goes.
        val eye = eye()
        fun thick(at: Vector3f) = wide * (at.distance(eye) / 3f).coerceIn(0.14f, 1f)
        var last = Vector3f(a)
        for (k in 1..n) {
            val swing = if (k == n) 0f else (0.1f + long * 0.03f).coerceAtMost(minOf(long * 0.2f, 0.24f)) * stray * (0.2f + 0.8f * smooth(k * long / n / minOf(long, 3f)))
            val next = Vector3f(a).fma(k / n.toFloat(), span).add((r.nextFloat() - 0.5f) * 2 * swing, (r.nextFloat() - 0.5f) * 2 * swing, (r.nextFloat() - 0.5f) * 2 * swing)
            val w = thick(last)
            rod(hot, last, next, w * 0.7f, tone(Essence.LIGHTNING, 1f))
            rod(glow, last, next, w * 2.4f, tone(Essence.LIGHTNING, 0.62f))
            if (forks && k in 2 until n && r.nextFloat() < 0.28f) {
                val aside = Vector3f(next).add((r.nextFloat() - 0.5f) * swing * 5, (r.nextFloat() - 0.5f) * swing * 5, (r.nextFloat() - 0.5f) * swing * 5)
                rod(hot, next, aside, w * 0.45f, tone(Essence.LIGHTNING, 0.85f))
            }
            last = next
        }
    }

    /** A streak that goes round [out] and widens as it goes: what moving air drags with it. */
    private fun twist(e: Essence, at: Vector3f, out: Vector3f, size: Float, age: Float, i: Int) {
        val (side, rise) = across(Vector3f(out).normalize())
        val beat = age / 17f + chance(i, 0, 1)
        val t = beat - floor(beat)
        val turn = age * 0.34f + i * 2.1f
        ribbon(e, List(9) { k ->
            val a = turn - k * 0.34f
            val r = size * (0.22f + 0.32f * t + 0.02f * k)
            Vector3f(at).fma(cos(a) * r, side).fma(sin(a) * r, rise).fma(size * (1.1f * t - 0.03f * k), out)
        }, age * 0.05f, size * 0.03f, wide = { q -> size * 0.3f * smooth(q * 5 + 0.2f) * (1 - q) * sin(t * 3.14f).coerceAtLeast(0f) }, worn = { q -> 0.1f + 0.5f * q + 0.35f * t })
    }

    /** Lightning that does not blink: three strokes, each thinning out and straying while the next is already there. */
    private fun crackle(a: Vector3f, b: Vector3f, age: Float, wide: Float, seed: Int, every: Float = 6f, forks: Boolean = true) {
        for (k in 0..2) {
            val beat = age / every + k / 3f
            val n = floor(beat).toInt()
            val t = beat - n
            if (every > 9 && t > 0.5f) continue
            bolt(a, b, seed * 101L + n * 3L + k, wide * smooth(t / 0.12f) * (1 - t) * (1 - t) * 1.25f, forks && t < 0.6f, 0.75f + 0.8f * t)
        }
    }

    /** One billow of a cloud, [clear] of it to be seen. */
    fun billow(at: Vector3f, size: Float, rgb: Int, i: Int, clear: Float) = puff(at, size, rgb, i, clear, 0.05f)

    private fun puff(at: Vector3f, size: Float, rgb: Int, i: Int, clear: Float = 0.72f, sheen: Float = 0.12f) {
        if (size < 0.02f) return
        // The ball takes up two thirds of its picture.
        puffs += Puff(at, size * 2f, rgb, clear, i % 2 == 0)
        puffs += Puff(Vector3f(at.x + size * 0.5f * cos(i * 1.9f), at.y + size * 0.22f, at.z + size * 0.5f * sin(i * 1.9f)), size * 1.3f, blend(rgb, 0xFFFFFF, sheen), clear, i % 3 == 0)
    }

    /** A lump of the ground, turned any way. */
    private fun clod(at: Vector3f, size: Float, yaw: Float, pitch: Float) {
        if (size < 0.015f) return
        val (y, p) = Math.toRadians(yaw.toDouble()).toFloat() to Math.toRadians(pitch.toDouble()).toFloat()
        fun v(x: Float, yy: Float, z: Float) = Vector3f(x, yy, z).mul(size / 2).rotateX(p).rotateY(y).add(at)
        val px = (size * 16).coerceIn(3f, 16f) / 16f
        val from = ((yaw * 7).toInt() and 7) / 16f * (1 - px)
        fun s(t: Float) = if (ground == null) t else ground.getU(t)
        fun t(t: Float) = if (ground == null) t else ground.getV(t)
        val uv = floatArrayOf(s(from), t(from + px), s(from + px), t(from + px), s(from + px), t(from), s(from), t(from))
        fun face(a: Vector3f, b: Vector3f, c: Vector3f, d: Vector3f) = clods.quad(a, b, c, d, uv)
        face(v(-1f, -1f, 1f), v(1f, -1f, 1f), v(1f, 1f, 1f), v(-1f, 1f, 1f))
        face(v(1f, -1f, -1f), v(-1f, -1f, -1f), v(-1f, 1f, -1f), v(1f, 1f, -1f))
        face(v(1f, -1f, 1f), v(1f, -1f, -1f), v(1f, 1f, -1f), v(1f, 1f, 1f))
        face(v(-1f, -1f, -1f), v(-1f, -1f, 1f), v(-1f, 1f, 1f), v(-1f, 1f, -1f))
        face(v(-1f, 1f, 1f), v(1f, 1f, 1f), v(1f, 1f, -1f), v(-1f, 1f, -1f))
        face(v(-1f, -1f, -1f), v(1f, -1f, -1f), v(1f, -1f, 1f), v(-1f, -1f, 1f))
    }

    /** A flat thing with both its faces, turned by [yaw] and tilted by [pitch]. */
    private fun card(mesh: Mesh, at: Vector3f, wide: Float, tall: Float, yaw: Float, pitch: Float, uv: FloatArray, rgb: Int = 0xFFFFFF) {
        val (y, p) = Math.toRadians(yaw.toDouble()).toFloat() to Math.toRadians(pitch.toDouble()).toFloat()
        fun v(a: Float, b: Float) = Vector3f(a * wide / 2, b * tall / 2, 0f).rotateX(p).rotateY(y).add(at)
        mesh.quad(v(-1f, -1f), v(1f, -1f), v(1f, 1f), v(-1f, 1f), uv, rgb, Vector3f(0f, 1f, 0f))
    }

    private fun leaf(at: Vector3f, size: Float, yaw: Float, pitch: Float, rgb: Int) = card(leaves, at, size, size, yaw, pitch, patch(yaw, 0.3125f), rgb)
    private fun petal(at: Vector3f, size: Float, yaw: Float, i: Int) = card(dust, at, size, size, yaw, yaw * 0.7f, patch(i * 30f, 0.03f), if (tint == NONE) (if (i % 2 == 0) 0xF6B8CF else 0xFFE3EC) else tone(Essence.DAWN, 0.8f))
    private fun feather(at: Vector3f, size: Float, yaw: Float, pitch: Float) = card(plume, at, size, size, yaw, pitch, WHOLE, 0xFFFFFF)
    private fun patch(seed: Float, side: Float): FloatArray {
        val (u, v) = ((seed.toInt() * 5) and 10) / 16f to ((seed.toInt() * 3) and 10) / 16f
        return floatArrayOf(u, v + side, u + side, v + side, u + side, v, u, v)
    }

    /** A thin broken-off slab, its rim lifted. */
    private fun plate(at: Vector3f, size: Float, yaw: Float, tilt: Float, rgb: Int, mesh: Mesh = dust, tone: Int = rgb) {
        val (y, p) = Math.toRadians(yaw.toDouble()).toFloat() to Math.toRadians(tilt.toDouble()).toFloat()
        val h = size * 0.09f
        fun v(a: Float, b: Float, c: Float) = Vector3f(a * size / 2, b * h, c * size / 2).rotateX(p).rotateY(y).add(at)
        val k = (size * 14).coerceIn(4f, 15f) / (if (mesh === dust) 64f else 16f)
        val uv = floatArrayOf(0f, k, k, k, k, 0f, 0f, 0f)
        val edge = floatArrayOf(0f, 0.06f, k, 0.06f, k, 0f, 0f, 0f)
        mesh.quad(v(-1f, 1f, 1f), v(1f, 1f, 1f), v(1f, 1f, -1f), v(-1f, 1f, -1f), uv, tone)
        mesh.quad(v(-1f, -1f, -1f), v(1f, -1f, -1f), v(1f, -1f, 1f), v(-1f, -1f, 1f), uv, blend(tone, 0x000000, 0.3f))
        for ((a, b) in listOf(-1f to 1f, 1f to -1f)) {
            mesh.quad(v(a, -1f, a), v(b, -1f, a), v(b, 1f, a), v(a, 1f, a), edge, blend(tone, 0x000000, 0.18f))
            mesh.quad(v(a, -1f, b), v(a, -1f, a), v(a, 1f, a), v(a, 1f, b), edge, blend(tone, 0x000000, 0.18f))
        }
    }

    /** A green shoot, bent by its own weight, a leaf to each joint; the first few flower. */
    private fun shoot(at: Vector3f, out: Vector3f, size: Float, age: Float, i: Int, stem: Int, leaf: Int, alive: Boolean) {
        val side = Vector3f(out.z + 0.01f, 0f, -out.x).normalize()
        fun p(t: Float) = Vector3f(at).fma(size * t, out).fma(size * 0.24f * sin(t * 2.4f + i * 1.7f + age * 0.025f) * t, side).add(0f, size * 0.16f * sin(t * 3.14f), 0f)
        var last = p(0f)
        for (k in 1..5) {
            val next = p(k / 5f)
            rod(matter, last, next, size * 0.09f * (1.2f - k * 0.14f), blend(stem, leaf, k / 7f))
            if (k in 2..4) for (s in 0..1) {
                val j = i * 57f + k * 80 + s * 180
                leaf(Vector3f(next).add(0f, size * 0.03f, 0f), size * (if (alive) 0.36f else 0.2f), j, 58f + 10 * sin(age * 0.1f + k), if (alive) 0xC4EE7A else 0x8A6A4A)
            }
            last = next
        }
        if (alive && i % 3 == 0) {
            for (k in 0..3) petal(Vector3f(last).add(size * 0.09f * cos(k * 1.57f), 0f, size * 0.09f * sin(k * 1.57f)), size * 0.17f, k * 90f, i + k)
            hot.speck(last.x, last.y, last.z, size * 0.08f, 0xFFE08A, glow = true)
        }
    }

    /** A thick brown root that comes up, bends over and holds. */
    private fun root(at: Vector3f, out: Vector3f, size: Float, age: Float, i: Int) {
        val side = Vector3f(out.z + 0.01f, 0f, -out.x).normalize()
        fun p(t: Float) = Vector3f(at).fma(size * 0.55f * sin(t * 2.6f), Vector3f(out.x, 0f, out.z)).add(0f, size * (0.15f + abs(out.y)) * sin(t * 2.1f + 0.1f * sin(age * 0.05f + i)), 0f).fma(size * 0.12f * sin(t * 5 + i), side)
        var last = p(0f)
        for (k in 1..6) {
            val next = p(k / 6f)
            rod(bark, last, next, size * 0.2f * (1.15f - k * 0.14f), blend(0x9A7A50, 0xD8BE92, ((i * 13 + k) % 5) / 5f))
            if (k == 3 || k == 5) rod(bark, next, Vector3f(next).fma(size * 0.16f, side).add(0f, size * 0.1f, 0f), size * 0.07f, 0xB89A6C)
            last = next
        }
    }

    // ── Forms ───────────────────────────────────────────────────────────────

    /**
     * A ray from [from] to [to], [age] ticks old, that lasts [ticks]. [bow]: which way it was sent so many ticks ago; what is far
     * along it left the hand earlier, so a ray that is swung bends like water out of a hose.
     */
    fun ray(e: Essence?, from: Vector3f, to: Vector3f, age: Float, ticks: Float, bow: ((Float) -> Vector3f)? = null) {
        if (age <= 0f) return
        val way = Vector3f(to).sub(from)
        val long = way.length()
        if (long < 0.1f) return
        way.div(long)
        val (side, rise) = across(way)
        val front = long * (1 - (1 - (age / 7f).coerceAtMost(1f)).let { it * it * it })
        // It stops at the hand first, and the last of it flies on.
        val over = age - ticks
        val tail = if (over <= 0f) 0f else long * smooth(over / 10f) * 1.02f
        val left = 1 - smooth((over - 4) / 9f)
        if (left <= 0f || tail >= long) return
        fun line(s: Float): Vector3f = Vector3f(from).fma(s, bow?.invoke(s / REACHES) ?: way)
        fun at(s: Float, x: Float, y: Float) = line(s).fma(x, side).fma(y, rise)
        val scale = (long / 3f).coerceIn(0.35f, 1f)
        if (e !in WOODEN) stream(e, ::line, way, tail, front, age, scale, left)
        when (e) {
            Essence.LIGHT, Essence.DAWN -> {
                beam(line(tail), line(front), 0.3f * scale * left * (1 + 0.12f * sin(age * 0.5f)), tone(e!!, 0.72f), left, age)
                // Beats of it run down the beam.
                for (k in 0 until (long / 1.6f).toInt().coerceIn(2, 14)) {
                    val s = ((k * 1.6f + age * 0.95f) % (long + 1)).takeIf { it in tail..front } ?: continue
                    ribbon(e, List(5) { j -> line(s - 0.5f * scale + 0.25f * scale * j) }, 0f, 0.04f, wide = { q -> 0.34f * scale * left * 4 * q * (1 - q) }, worn = { 0.05f })
                }
            }
            Essence.LIGHTNING -> crackle(line(tail), line(front), age, 0.085f * left * scale, 3)
            Essence.FROST -> {
                // Needles fly in it, points first, and turn as they go.
                for (i in 0 until (long * 2.6f).toInt().coerceIn(5, 46)) {
                    val s = ((chance(i, 0, 1) + age * 0.85f / long) % 1f) * long
                    if (s !in tail..front) continue
                    val a = chance(i, 0, 2) * 6.283f + s * 0.8f
                    val open = (0.03f + 0.26f * smooth(s / 5f) * chance(i, 0, 3)) * scale
                    val p = at(s, cos(a) * open, sin(a) * open)
                    val size = (0.24f + 0.3f * chance(i, 0, 4)) * smooth(s / 0.8f) * left * scale
                    cold.spike(p, Vector3f(p).fma(size, way).fma(size * 0.22f * cos(a), side).fma(size * 0.22f * sin(a), rise), size * 0.24f, turn = a + age * 0.2f, shoulder = 0.5f)
                }
                if (front > long * 0.97f) rime(to, way, age - 5, over, scale)
            }
            Essence.STONE, Essence.EMBER, Essence.CRYSTAL, Essence.LIFT, Essence.THIRST, Essence.WIND, Essence.SMOULDER, Essence.STEAM, Essence.STORM, Essence.BLIZZARD, Essence.DARK, Essence.HUSH -> {
                // What it carries with it, tumbling.
                val load = LOADS.getOrDefault(e, 1.2f)
                for (i in 0 until (long * load / scale).toInt().coerceIn(3, 44)) {
                    val s = ((chance(i, 0, 1) + age * 0.62f / long) % 1f) * long
                    if (s !in tail..front) continue
                    val a = chance(i, 0, 2) * 6.283f + s * 0.9f + age * 0.05f
                    val open = (0.04f + 0.36f * smooth(s / 6f) * (0.3f + 0.7f * chance(i, 0, 3))) * scale
                    val p = at(s, cos(a) * open, sin(a) * open)
                    val size = (0.3f + 0.2f * chance(i, 0, 4)) * smooth(s / 0.7f) * smooth((front - s) / 0.5f + 0.2f) * left * scale
                    val out = Vector3f(side).mul(cos(a)).fma(sin(a), rise).fma(0.8f, way).normalize()
                    if (e == Essence.CRYSTAL) gem.spike(p, Vector3f(p).fma(size, out), size * 0.34f, 0xFFFFFF, turn = age * 0.2f + i, shoulder = 0.6f) else tuft(e, p, out, size, age, i * 2 + 1)
                }
            }
            Essence.LIFE, Essence.ROOTS, Essence.WITHER -> vine(e, ::at, long, front, tail, age, over, left, scale, side, rise, way)
            else -> {}
        }
        if (front > long * 0.97f && e != Essence.FROST) splash(e, to, way, (if (e == Essence.LIGHT || e == Essence.LIGHTNING) 0.5f else 0.72f) * scale * left * smooth((age - 5) / 5f), age)
    }

    /** Three stems plaited together, feeling their way forward; leaves open behind the heads, and it sways all the while. */
    private fun vine(e: Essence, at: (Float, Float, Float) -> Vector3f, long: Float, front: Float, tail: Float, age: Float, over: Float, left: Float, scale: Float, side: Vector3f, rise: Vector3f, way: Vector3f) {
        val step = 0.28f * scale
        for (k in 0..2) {
            fun p(s: Float): Vector3f {
                val a = s * 1.5f / scale + k * 2.094f
                val r = (0.1f + 0.05f * sin(s * 0.9f - age * 0.16f + k)) * scale * smooth(s / 0.6f)
                // The head looks about before it goes on.
                val seek = 0.3f * scale * smooth(1 - (front - s) / 2.2f) * if (front < long * 0.98f) 1f else 0.25f
                return at(s, cos(a) * r + seek * sin(age * 0.5f + k * 2), sin(a) * r + seek * cos(age * 0.43f + k)).add(0f, 0.05f * sin(s * 0.8f - age * 0.12f), 0f)
            }
            var last = p(tail)
            var s = tail + step
            while (s < front) {
                val next = p(s)
                val thick = scale * left * (0.45f + 0.55f * smooth((front - s) / 2.5f))
                if (e == Essence.ROOTS) rod(bark, last, next, 0.15f * thick, 0xC9AC7C) else rod(matter, last, next, 0.075f * thick, if (e == Essence.LIFE) blend(0x4E7A2C, 0x86B84A, k / 2f) else 0x3A2E28)
                last = next
                s += step
            }
        }
        for (i in 0 until (long * 1.9f / scale).toInt().coerceIn(4, 40)) {
            val s = (i + 0.5f) * long / (long * 1.9f / scale).toInt().coerceIn(4, 40)
            if (s < tail) continue
            val grown = spring((front - s) / (1.8f * scale)) * left
            if (grown <= 0.02f) continue
            val a = i * 2.4f + 0.14f * sin(age * 0.13f + i)
            val out = Vector3f(side).mul(cos(a)).fma(sin(a), rise).fma(0.5f, way).normalize()
            tuft(e, at(s, cos(a) * 0.08f * scale, sin(a) * 0.08f * scale), out, 0.5f * scale * grown, age, i)
        }
        // The life itself runs along it.
        stream(e, { s -> at(s, 0f, 0f) }, way, tail, front, age, scale, left * 0.9f)
    }

    /** Ice grown on whatever a ray of frost rests on; [over]: ticks since the ray was over. */
    private fun rime(to: Vector3f, way: Vector3f, age: Float, over: Float, scale: Float) {
        val r = RandomSource.create(7)
        for (i in 0 until 13) {
            val d = around(r).fma(-1.1f, way).normalize()
            val grown = spring((age - i * 1.1f) / 6f) * (1 - smooth((over - 4 - i * 0.4f) / 8f))
            val reach = 0.55f * (0.5f + 0.5f * r.nextFloat()) * scale
            val turn = r.nextFloat()
            if (grown > 0f) cold.spike(to, Vector3f(to).fma(reach * grown, d), 0.13f * grown * scale, turn = turn)
        }
        splash(Essence.FROST, to, way, 0.7f * scale * smooth(age / 5f) * (1 - smooth(over / 6f)), age)
    }

    /** The ball itself at [at], flying along [way]; [was]: where it was so many ticks ago, for what it draws after it. */
    fun ball(e: Essence?, at: Vector3f, way: Vector3f, age: Float, size: Float = 1f, was: ((Float) -> Vector3f)? = null) {
        val back = Vector3f(way).let { if (it.lengthSquared() < 1e-6f) Vector3f(0f, 1f, 0f) else it.normalize().negate() }
        // It fills out as it leaves the hand.
        val own = size * (0.45f + 0.55f * spring(age / 5f))
        wake(e, was ?: { ago -> Vector3f(at).fma(ago * 0.42f * size, back) }, own * 1.15f, age)
        orb(e, at, own * 1.4f, age)
    }

    /** What a ball is: a clew of the essence turning in itself, and in the midst of it what it is made of. */
    private fun orb(e: Essence?, at: Vector3f, size: Float, age: Float) {
        val heart = 0.17f * size * (1 + 0.1f * sin(age * 0.6f))
        when (e) {
            null -> hot.speck(at.x, at.y, at.z, heart, 0xFFF9E6, glow = true)
            Essence.FIRE, Essence.WHIRL -> hot.speck(at.x, at.y, at.z, heart * 1.2f, burning(0.95f), glow = true)
            Essence.EMBER -> for ((i, c) in SHELL.withIndex()) {
                // Dark crust and light cracks crawl over it.
                val heat = 0.5f + 0.5f * sin(c.x * 3.1f + age * 0.3f + i) * sin(c.y * 2.7f - age * 0.22f + i * 0.7f)
                hot.speck(at.x + c.x * 0.055f * size, at.y + c.y * 0.055f * size, at.z + c.z * 0.055f * size, 0.062f * size, burning(0.05f + 0.7f * heat * heat), glow = true)
            }
            Essence.STONE -> clod(at, 0.46f * size, age * 17, age * 11)
            Essence.ROOTS -> clod(at, 0.32f * size, age * 17, age * 11)
            Essence.LIGHT, Essence.DAWN -> hot.speck(at.x, at.y, at.z, 0.24f * size, tone(e, 1f), glow = true)
            Essence.LIGHTNING -> {
                hot.speck(at.x, at.y, at.z, 0.15f * size, 0xFFFFFF, glow = true)
                val r = RandomSource.create(9)
                for (i in 0 until 7) { val d = around(r); crackle(at, Vector3f(at).fma(0.52f * size, Vector3f(d.x * cos(age * 0.2f) - d.z * sin(age * 0.2f), d.y, d.x * sin(age * 0.2f) + d.z * cos(age * 0.2f))), age + i * 1.7f, 0.05f * size, i) }
            }
            else -> {}
        }
        clew(e, at, size * (if (e == Essence.STONE || e == Essence.ROOTS) 1.25f else 1f), age)
        val studs = STUDS[e] ?: return
        val r = RandomSource.create(9)
        val spin = age * 0.24f
        for (i in 0 until studs) {
            val d = around(r)
            val turned = Vector3f(d.x * cos(spin) - d.z * sin(spin), d.y, d.x * sin(spin) + d.z * cos(spin))
            val own = r.nextFloat()
            if (e == Essence.FROST) cold.spike(at, Vector3f(at).fma((0.22f + 0.2f * own + 0.03f * sin(age * 0.4f + i)) * size, turned), 0.12f * size, turn = own)
            else tuft(e!!, Vector3f(at).fma(0.09f * size, turned), turned, (0.32f + 0.12f * own) * size, age, i)
        }
    }

    /** The ball come down on [at], [age] ticks ago, over [wide] blocks each way; what it leaves is there for [stays]. */
    fun burst(e: Essence?, at: Vector3f, wide: Float, age: Float, stays: Float) {
        if (age < 0f) return
        val r = RandomSource.create(13)
        when (e) {
            Essence.FIRE -> {
                stain(at, wide * 0.8f, smooth(age / 8f) * (1 - smooth((age - stays - 14) / 12f)), 0x2A211B, 0x4A3527)
                crown(e, at, wide, age)
                spray(e, at, wide, age, r, 22)
                // It runs out over the ground, wanders there and burns down.
                field(e, at, wide * 0.92f, 38, 1.4f, age, stays) { far -> far * 2f }
            }
            Essence.FROST -> {
                stain(at, wide * 0.95f, smooth(age / 9f) * (1 - smooth((age - stays - 8) / 14f)), 0xE9EDEC, 0xCBD2D2)
                crown(e, at, wide, age)
                // Its breath lies between the needles till they go.
                field(e, at, wide * 0.9f, 16, 0.75f, age, stays) { far -> 3 + far * 2.4f }
                for (i in 0 until 34) {
                    val a = i * 2.4f + r.nextFloat() * 0.5f
                    val far = wide * 0.9f * sqrt((i + 0.5f) / 34f)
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
            null -> { crown(e, at, wide * 0.8f, age); field(e, at, wide * 0.6f, 18, 0.6f, age, stays.coerceAtMost(14f)) { far -> far * 2 } }
            else -> {
                STAINS[e]?.let { (inner, outer) -> stain(at, wide * 0.9f, smooth(age / 8f) * (1 - smooth((age - stays - 10) / 12f)), inner, outer) }
                crown(e, at, wide, age)
                spray(e, at, wide, age, r, 18)
                val short = e == Essence.LIGHTNING || e == Essence.WIND || e == Essence.LIGHT
                val lasts = if (short) 14f else stays
                if (e == Essence.LIGHTNING) for (k in 0 until 7) if (age < lasts) {
                    val a = k * 0.898f
                    val far = wide * smooth(age / 4f)
                    crackle(Vector3f(at).add(0f, 0.12f, 0f), Vector3f(at.x + cos(a) * far, at.y + 0.08f, at.z + sin(a) * far), age + k * 1.3f, 0.075f * (1 - age / lasts), k)
                }
                if (e == Essence.LIGHT || e == Essence.DAWN) { val k = smooth(age / 3f) * (1 - smooth((age - 5) / 10f)); if (k > 0.01f) beam(at, Vector3f(at).add(0f, 5.5f * smooth(age / 5f), 0f), 0.75f * k, tone(e, 0.7f), k, age) }
                for (i in 0 until 24) {
                    val a = i * 2.4f + r.nextFloat() * 0.4f
                    val far = wide * 0.92f * sqrt((i + 0.4f) / 24f)
                    val t = (age - far * 2f) / 5f
                    val own = spring(t) * (1 - smooth((age - lasts + far * 2) / 9f))
                    val (dx, dz) = cos(a) to sin(a)
                    // Wind and pull have no place of their own: a wave of them runs out, or in.
                    val run = when (e) { Essence.WIND -> smooth(age / 9f); Essence.PULL -> 1 - smooth(age / 14f); else -> 1f }
                    if (own <= 0.02f) continue
                    tuft(e, Vector3f(at.x + dx * far * run, at.y + if (e == Essence.WIND || e == Essence.HUSH) 0.2f + 0.3f * r.nextFloat() else 0.02f, at.z + dz * far * run), Vector3f(dx * 0.6f, 0.9f, dz * 0.6f).normalize(), TALL.getOrDefault(e, 0.72f) * (1.15f - 0.5f * far / wide) * own, age, i)
                }
            }
        }
    }

    /** What is thrown up by the blow itself, and falls. */
    private fun spray(e: Essence, at: Vector3f, wide: Float, age: Float, r: RandomSource, n: Int) {
        for (i in 0 until n) {
            val (a, far, up) = Triple(r.nextFloat() * 6.283f, (0.35f + 0.65f * r.nextFloat()) * wide * 1.15f, 0.12f + 0.2f * r.nextFloat())
            val t = age / (9f + 5 * r.nextFloat())
            if (t >= 1f) continue
            val d = far * (1 - (1 - t) * (1 - t))
            val p = Vector3f(at.x + cos(a) * d, at.y + up * age - 0.017f * age * age + 0.1f, at.z + sin(a) * d)
            when (e) {
                Essence.FIRE, Essence.EMBER, Essence.WHIRL -> hot.speck(p.x, p.y, p.z, 0.2f * (1 - t * 0.7f), burning(1 - t * 0.9f), glow = true)
                Essence.STONE, Essence.ROOTS, Essence.LIFT -> clod(p, 0.26f * (1 - t * 0.5f), i * 50f + age * 20, age * 14 + i)
                Essence.LIFE, Essence.WIND -> leaf(p, 0.24f * (1 - t * 0.4f), age * 21 + i * 40, age * 13, LEAF)
                Essence.CRYSTAL -> gem.spike(p, Vector3f(p).add(0.1f, 0.16f, 0.05f), 0.09f * (1 - t), 0xFFFFFF)
                Essence.STEAM, Essence.BLIZZARD, Essence.STORM -> puff(p, 0.3f * (1 - t), if (e == Essence.STORM) 0x596078 else 0xF2F4F4, i)
                else -> hot.speck(p.x, p.y, p.z, 0.12f * (1 - t), tone(e, 0.4f + 0.5f * (1 - t)), glow = true)
            }
        }
    }

    /** A wall [tall] high over the feet of its columns; blocks that stand are the world's, and this is what lives on them. */
    fun wall(e: Essence?, feet: List<Vector3f>, tall: Int, age: Float, stays: Float) {
        if (e == null || age < 0f) return
        val built = e in BUILT
        for ((c, foot) in feet.withIndex()) for (row in 0 until tall) {
            val own = spring((age - row * 3 - abs(c - feet.size / 2) * 1.2f) / 6f) * (1 - smooth((age - stays) / 8f))
            if (own <= 0.02f) continue
            for (k in 0..if (built) 1 else 2) {
                val i = c * 31 + row * 7 + k * 3
                val own2 = ((i * 7919) and 255) / 255f
                val a = own2 * 6.283f
                if (built) {
                    // On the faces and the crest, never inside.
                    if (e == Essence.STONE || k == 1 && row != tall - 1) continue
                    val top = k == 1
                    val p = if (top) Vector3f(foot).add((own2 - 0.5f) * 0.7f, row + 0.98f, (0.5f - own2) * 0.7f) else Vector3f(foot).add(cos(a) * 0.52f, row + 0.25f + 0.5f * own2, sin(a) * 0.52f)
                    tuft(e, p, if (top) Vector3f(cos(a) * 0.3f, 1f, sin(a) * 0.3f).normalize() else Vector3f(cos(a), 0.35f, sin(a)).normalize(), (if (top) 0.5f else 0.3f) * own, age, i)
                } else if (row == 0) {
                    val p = Vector3f(foot).add((k - 1) * 0.33f, row + 0.35f * own2, (own2 - 0.5f) * 0.3f)
                    tuft(e, p, Vector3f(cos(a) * 0.25f, 1f, sin(a) * 0.25f).normalize(), (if (row == tall - 1) 0.8f else 1.05f) * own, age, i)
                }
            }
        }
        if (!built) curtain(e, feet, tall, age, stays)
        if (e == Essence.LIGHTNING) for (row in 0..tall) feet.zipWithNext().forEachIndexed { c, (a, b) -> if (a.distance(b) < 2.3f) crackle(Vector3f(a).add(0f, row * 0.92f + 0.1f, 0f), Vector3f(b).add(0f, row * 0.92f + 0.1f, 0f), age + row * 1.7f + c, 0.07f * smooth(age / 8f) * (1 - smooth((age - stays) / 8f)), row * 9 + c, forks = false) }
        if (e == Essence.LIGHT || e == Essence.DAWN) for (foot in feet) { val k = smooth(age / 9f) * (1 - smooth((age - stays) / 8f)); if (k > 0.01f) beam(foot, Vector3f(foot).add(0f, tall * k + 0.4f, 0f), 0.48f * k, tone(e, 0.7f), 0.9f * k, age) }
    }

    /** A hanging of it over the feet of a wall: strands that stream up side by side, and one wave going through them all from end to end. */
    private fun curtain(e: Essence, feet: List<Vector3f>, tall: Int, age: Float, stays: Float) {
        val how = Silk.of(e)
        val left = 1 - smooth((age - stays) / 9f)
        for ((c, foot) in feet.withIndex()) for (k in 0 until 4) {
            val i = c * 4 + k
            val grown = smooth((age - abs(c - feet.size / 2) * 1.6f - k) / 9f)
            val high = (tall + 0.35f + 0.35f * sin(age * 0.17f + i * 1.9f)) * grown * (0.4f + 0.6f * left)
            if (high < 0.05f) continue
            val (dx, dz) = (chance(i, 1, 1) - 0.5f) * 1.0f to (chance(i, 2, 1) - 0.5f) * 0.42f
            val path = List(9) { j ->
                val q = j / 8f
                val stir = 0.2f * (0.3f + q) * sin(age * 0.21f - q * 3.4f + (foot.x + foot.z) * 1.2f + k)
                Vector3f(foot.x + dx + stir * 0.7f, foot.y + high * q, foot.z + dz + stir)
            }
            val w = (0.3f + how.wide * 0.9f)
            ribbon(e, path, age * 0.1f * (1 + how.lift.coerceAtLeast(0f)), w / Wisps.WIDE, wide = { q -> w * (0.75f + 0.8f * q) * (1 - q * q * q) }, worn = { q -> 0.06f + 0.42f * q * q + 0.6f * (1 - left) + 0.1f * sin(age * 0.2f + i + q * 5) })
        }
    }

    /** It clothes a body and is almost still, till a blow [stirs] it (0 → 1). */
    fun armour(e: Essence?, wide: Float, tall: Float, age: Float, left: Float, stirs: Float) {
        if (e == null) return
        // It goes round and up the body all the time; what is solid in it lies between the strands.
        climb(e, Vector3f(), wide * (0.62f + 0.2f * stirs), tall * 0.94f, 5, (0.2f + 0.22f * Silk.of(e).wide) * wide / 0.6f * (1 + 0.8f * stirs), age * (1 + 0.6f * stirs), left * smooth(age / 8f))
        for (i in 0 until if (e in LAID) 26 else 10) {
            val level = (i % 5) / 5f
            val a = i * 2.4f + if (e in LAID) 0f else age * 0.09f
            val own = spring((age - i * 0.7f) / 6f) * left
            if (own <= 0.02f) continue
            val far = wide * (0.5f - 0.1f * level) + 0.12f * stirs
            val p = Vector3f(cos(a) * far, tall * (0.12f + 0.74f * level), sin(a) * far)
            // It lies along the body and not out of it: plates and not quills.
            tuft(e, p, Vector3f(cos(a) * (0.35f + 0.8f * stirs), 0.9f, sin(a) * (0.35f + 0.8f * stirs)).normalize(), (ARMOUR.getOrDefault(e, 0.4f) + 0.3f * stirs) * own * (if (tall < 1f) tall else 1f), age, i)
        }
    }

    /** On the ground, waiting: a toothed ring drawn by a light that then keeps running round it, and the essence breathing low in the midst. */
    fun seal(e: Essence?, at: Vector3f, age: Float, left: Float) {
        val own = smooth(age / 8f) * left
        if (own <= 0.02f) return
        val lead = age * 0.16f
        for (i in 0 until 28) {
            val a = i * 0.2244f
            val tooth = if (i % 4 == 0) 0.5f else 0.43f
            if (i > 28 * smooth(age / 10f)) break
            val near = 1 - (((lead - a) % 6.283f + 6.283f) % 6.283f) / 6.283f
            val shine = near * near * near
            (if (shine > 0.35f) hot else matter).speck(at.x + cos(a) * tooth, at.y + 0.012f + 0.03f * shine, at.z + sin(a) * tooth, 0.07f * own * (1 + 0.35f * shine), if (e == null) blend(0xC6B488, 0xFFF9E6, shine) else tone(e, 0.4f + 0.5f * shine), glow = shine > 0.35f)
        }
        // A tail of it after the light, close to the ground.
        ribbon(e, List(9) { j -> val a = lead - j * 0.17f; Vector3f(at.x + cos(a) * 0.44f, at.y + 0.07f, at.z + sin(a) * 0.44f) }, age * 0.05f, 0.03f, UP, wide = { q -> 0.2f * own * (1 - q) }, worn = { q -> 0.1f + 0.7f * q })
        for (i in 0 until 6) {
            val a = i * 1.047f + 0.5f
            val far = if (i == 0) 0f else 0.25f
            val (foot, out) = Vector3f(at.x + cos(a) * far, at.y + 0.01f, at.z + sin(a) * far) to Vector3f(cos(a) * 0.3f, 1f, sin(a) * 0.3f).normalize()
            val high = (0.3f + 0.05f * sin(age * 0.06f + i)) * own
            if (e == null) tongue(null, foot, out, high, age * 0.6f, i) else tuft(e, foot, out, high, age * 0.6f, i)
        }
    }

    /** On a hand at [at]: thick and close, going round the fist. */
    fun hand(e: Essence?, at: Vector3f, age: Float, left: Float, size: Float = 1f) {
        val r = RandomSource.create(3)
        val own = smooth(age / 5f) * left * size
        if (own <= 0.02f) return
        clew(e, at, 0.62f * own, age, left)
        for (i in 0 until 9) {
            val d = around(r)
            val (foot, out) = Vector3f(at).fma(0.08f * size, d) to Vector3f(d).add(0f, 0.5f, 0f).normalize()
            if (e == null) tongue(null, foot, out, 0.24f * own, age, i) else tuft(e, foot, out, 0.2f * own * (0.9f + 0.15f * sin(age * 0.3f + i)), age, i)
        }
    }

    /** A body [tall] and [wide], its feet at [at], met by [e] [age] ticks ago; it is over it after [stays]. */
    fun body(e: Essence?, at: Vector3f, wide: Float, tall: Float, age: Float, stays: Float) {
        if (age < 0f || e == null) return
        val held = smooth(age / 5f) * (1 - smooth((age - stays) / 8f))
        if (held <= 0.02f) return
        val r = RandomSource.create(17)
        // It takes hold from the feet up and keeps going round.
        climb(e, at, wide * 0.68f, tall * (0.35f + 0.65f * smooth(age / 9f)), 4, 0.34f * wide.coerceIn(0.4f, 1.6f) * (0.6f + Silk.of(e).wide), age, held)
        when (e) {
            Essence.FIRE -> for (i in 0 until 15) {
                val a = i * 2.4f + 0.3f
                val up = tall * 0.8f * (i / 15f)
                tongue(e, Vector3f(at.x + cos(a) * wide * 0.5f, at.y + up, at.z + sin(a) * wide * 0.5f), Vector3f(cos(a) * 0.35f, 1f, sin(a) * 0.35f).normalize(), wide * (1.35f - 0.5f * i / 15f) * held, age, i)
            }
            // Ice climbs from the feet to the chest and holds.
            Essence.FROST -> for (i in 0 until 16) {
                val a = i * 2.4f
                val level = (i / 16f) * 0.62f
                val grown = spring((age - level * 14) / 5f) * (1 - smooth((age - stays) / 8f))
                if (grown <= 0f) continue
                val foot = Vector3f(at.x + cos(a) * wide * 0.42f, at.y + tall * level - 0.05f, at.z + sin(a) * wide * 0.42f)
                val reach = tall * (0.2f + 0.16f * r.nextFloat()) * grown
                cold.spike(foot, Vector3f(foot).add(cos(a) * reach * 0.45f, reach, sin(a) * reach * 0.45f), wide * 0.34f * grown, turn = r.nextFloat())
            }
            else -> {
                val low = e == Essence.STONE || e == Essence.ROOTS || e == Essence.EMBER
                if (e == Essence.LIGHTNING) for (k in 0..1) {
                    val a = k * 2.1f + age * 0.3f
                    crackle(Vector3f(at.x + cos(a) * wide * 0.5f, at.y + 0.1f, at.z + sin(a) * wide * 0.5f), Vector3f(at.x - cos(a) * wide * 0.5f, at.y + tall * 0.95f, at.z - sin(a) * wide * 0.5f), age + k * 2, 0.055f * held, k)
                }
                for (i in 0 until 13) {
                    val level = (i / 13f) * if (low) 0.45f else 0.85f
                    val own = spring((age - level * 9) / 5f) * (1 - smooth((age - stays) / 8f))
                    val a = i * 2.4f + if (e == Essence.WIND || e == Essence.WHIRL || e == Essence.BLIZZARD) age * 0.2f else 0f
                    tuft(e, Vector3f(at.x + cos(a) * wide * 0.52f, at.y + tall * level, at.z + sin(a) * wide * 0.52f), Vector3f(cos(a) * 0.55f, 0.8f, sin(a) * 0.55f).normalize(), (0.42f + 0.3f * wide) * own, age, i)
                }
            }
        }
    }

    /** What hangs in the air, or lies on the ground, [size] blocks each way, going on along [way]. */
    fun stay(e: Essence?, at: Vector3f, way: Vector3f, size: Float, age: Float, left: Float) {
        if (e == null) return
        val r = RandomSource.create(31)
        val own = smooth(age / 9f) * left
        if (own <= 0.02f) return
        when (e) {
            Essence.STEAM, Essence.DARK -> for (i in 0 until (size * size * 5).toInt().coerceIn(14, 56)) {
                val a = r.nextFloat() * 6.283f + age * 0.008f * (if (i % 2 == 0) 1 else -1)
                val far = size * 0.92f * sqrt(r.nextFloat())
                val up = (0.2f + 1.9f * r.nextFloat()) * (1 - 0.5f * far / size)
                val s = (0.65f + 0.75f * r.nextFloat()) * own * (0.9f + 0.1f * sin(age * 0.07f + i))
                val p = Vector3f(at.x + cos(a) * far * own, at.y + up, at.z + sin(a) * far * own)
                if (e == Essence.STEAM) puff(p, s, blend(0xCFD4D2, 0xFFFFFF, r.nextFloat()), i) else tuft(e, p, Vector3f(cos(a) * 0.7f, 0.7f, sin(a) * 0.7f).normalize(), s * 1.2f, age, i)
            }
            Essence.WHIRL -> {
                // A funnel of fire on one foot.
                for (i in 0 until 30) {
                    val t = (i + (age * 0.1f) % 1f) / 30f
                    val a = i * 0.85f + age * 0.42f
                    val far = size * (0.16f + 0.62f * t * t + 0.1f * sin(age * 0.2f + t * 5))
                    val p = Vector3f(at.x + cos(a) * far, at.y + 2.7f * t, at.z + sin(a) * far)
                    if (i % 2 == 0) tongue(e, p, Vector3f(-sin(a), 0.7f, cos(a)).normalize(), (0.7f + 0.5f * t) * own, age, i, 11f)
                }
                // The funnel itself: strands that go up round it and open out.
                for (k in 0 until 7) ribbon(e, List(16) { j ->
                    val t = j / 15f
                    val a = k * 0.898f + t * 5.2f - age * 0.42f
                    val far = size * (0.14f + 0.66f * t * t + 0.08f * sin(age * 0.2f + t * 5)) * own
                    Vector3f(at.x + cos(a) * far, at.y + 2.9f * t * own, at.z + sin(a) * far)
                }, age * 0.12f, 0.05f, wide = { q -> (0.26f + 0.34f * q) * own }, worn = { q -> 0.06f + 0.6f * q * q + 0.4f * (1 - own) })
                spray(Essence.EMBER, at, size * 0.8f, age % 12, r, 8)
            }
            Essence.BLIZZARD -> {
                for (i in 0 until 90) {
                    val far = size * (0.25f + 0.75f * r.nextFloat())
                    val a = r.nextFloat() * 6.283f + age * (0.16f - 0.025f * far)
                    val up = ((r.nextFloat() * 2.6f - age * 0.02f) % 2.6f + 2.6f) % 2.6f
                    cold.speck(at.x + cos(a) * far, at.y + up, at.z + sin(a) * far, (0.06f + 0.07f * r.nextFloat()) * own, 0xFFFFFF)
                }
                for (i in 0 until 16) {
                    val a = i * 0.393f * 2.4f + age * 0.07f
                    val far = size * (0.45f + 0.4f * r.nextFloat())
                    puff(Vector3f(at.x + cos(a) * far, at.y + 0.3f + 1.7f * r.nextFloat(), at.z + sin(a) * far), 0.8f * own, 0xF6F9FA, i)
                }
            }
            Essence.STORM -> {
                for (i in 0 until 22) {
                    val a = i * 2.4f + age * 0.02f
                    val far = size * 0.85f * sqrt(i / 22f)
                    puff(Vector3f(at.x + cos(a) * far, at.y + 2.1f + 0.25f * sin(age * 0.05f + i), at.z + sin(a) * far), (1f - 0.35f * far / size) * own, blend(0x343A4C, 0x6C748C, r.nextFloat()), i)
                }
                // It mutters to itself, and what it is waiting for is somebody who moves.
                for (i in 0..1) { val a = i * 3.3f + floor(age / 14f + i / 2f) * 1.7f; val far = size * 0.6f * chance(i, floor(age / 14f + i / 2f).toInt(), 1); crackle(Vector3f(at.x + cos(a) * far, at.y + 2f, at.z + sin(a) * far), Vector3f(at.x + cos(a + 1) * far, at.y + if (i == 0) 0.05f else 1.4f, at.z + sin(a + 1) * far), age + i * 7, 0.07f * own, i, 14f) }
            }
            Essence.DAWN -> {
                for (i in 0 until 9) {
                    val a = i * 2.4f
                    val far = size * 0.85f * sqrt(i / 9f)
                    val foot = Vector3f(at.x + cos(a) * far, at.y, at.z + sin(a) * far)
                    beam(foot, Vector3f(foot).add(0.5f, 3f, -0.3f), 0.3f * own * (1 + 0.3f * sin(age * 0.09f + i)), tone(e, 0.62f), 0.7f * own, age)
                }
                for (i in 0 until 30) {
                    val a = r.nextFloat() * 6.283f
                    val far = size * sqrt(r.nextFloat())
                    val t = (r.nextFloat() + age * 0.012f) % 1f
                    petal(Vector3f(at.x + cos(a) * far + 0.3f * sin(age * 0.05f + i), at.y + 2.6f * (1 - t), at.z + sin(a) * far), 0.16f * own, age * 5 + i * 50, i)
                }
            }
            Essence.PULL -> {
                // All round it things go in by a spiral, the faster the nearer, and are wound up in the middle.
                val heart = Vector3f(at).add(0f, 0.8f, 0f)
                clew(e, heart, 1.1f * own, age * 1.6f)
                for (i in 0 until 30) {
                    val beat = age / 20f + chance(i, 0, 1)
                    val n = floor(beat).toInt()
                    val t = beat - n
                    val (from, high) = 6.283f * chance(i, n, 2) to 1.7f * chance(i, n, 3) - 0.75f
                    fun p(t: Float): Vector3f {
                        val q = t.coerceIn(0f, 1f).let { it * it }
                        val far = size * 1.05f * (1 - q)
                        val a = from + 1.1f * t + 3.4f * q
                        return Vector3f(heart.x + cos(a) * far, heart.y + high * (1 - q), heart.z + sin(a) * far)
                    }
                    ribbon(e, List(10) { j -> p(t - 0.32f * (1 - j / 9f) * smooth(t * 4)) }, age * 0.09f, 0.02f,
                        wide = { q -> 0.17f * own * q * smooth((1 - q) * 5 + 0.2f) * smooth(t * 5) }, worn = { q -> 0.08f + 0.6f * (1 - q) })
                    if (i % 5 == 0) clod(p(t + 0.03f), 0.24f * own * smooth(t * 5) * (1 - t * t), age * 20 + i * 40, i * 70f + age * 9)
                }
            }
            Essence.EMBER -> for (i in 0 until 22) {
                val (a, far) = r.nextFloat() * 6.283f to size * sqrt(r.nextFloat())
                val t = (r.nextFloat() + age * 0.022f) % 1f
                hot.speck(at.x + cos(a) * far, at.y + 1.3f * t, at.z + sin(a) * far, 0.07f * (1 - t) * own, burning(0.9f - 0.6f * t), glow = true)
            }
            else -> for (i in 0 until 16) {
                val a = i * 2.4f
                val far = size * 0.9f * sqrt(i / 16f)
                tuft(e, Vector3f(at.x + cos(a) * far, at.y, at.z + sin(a) * far), Vector3f(cos(a) * 0.4f, 1f, sin(a) * 0.4f).normalize(), 0.6f * own, age, i)
            }
        }
    }

    // ── Matter ──────────────────────────────────────────────────────────────

    /**
     * The essence by itself, [size] across: the matter and nothing round it, as anybody would draw it who had one picture to say
     * "fire" or "wind" with. [lit] 0 → 1: how far it has caught.
     */
    fun essence(e: Essence, at: Vector3f, size: Float, age: Float, lit: Float) {
        if (size <= 0.01f) return
        fun p(x: Float, y: Float, z: Float) = Vector3f(at.x + x * size, at.y + y * size, at.z + z * size)
        when (e) {
            Essence.FIRE -> {
                for (i in 0 until 9) {
                    val a = i * 2.4f
                    val far = 0.17f * sqrt(i / 9f)
                    tongue(e, p(cos(a) * far, -0.36f, sin(a) * far), Vector3f(cos(a) * 0.12f, 1f, sin(a) * 0.12f).normalize(), size * (0.78f - 1.7f * far + 0.2f * lit), age, i, 13f, 0.52f)
                }
                for (i in 0..2) { val t = (chance(i, 0, 2) + age * 0.04f) % 1f; val c = p(0.16f * sin(age * 0.15f + i * 2), -0.1f + 0.75f * t, 0.05f); hot.speck(c.x, c.y, c.z, 0.06f * size * (1 - t), burning(0.9f - t * 0.5f), glow = true) }
            }
            // A snowflake: there is no other thing with six such arms.
            Essence.FROST -> {
                val turn = age * 0.022f
                for (k in 0 until 6) {
                    val a = turn + k * 1.0472f
                    fun arm(r: Float, off: Float) = p(cos(a) * r - sin(a) * off, sin(a) * r + cos(a) * off, 0f)
                    val beat = 1 + 0.05f * sin(age * 0.08f + k)
                    rod(cold, arm(0.03f, 0f), arm(0.45f * beat, 0f), size * 0.075f, 0xFFFFFF)
                    for (side in listOf(-1f, 1f)) for ((from, to) in listOf(0.18f to 0.13f, 0.3f to 0.1f)) rod(cold, arm(from, 0f), arm((from + to * 0.8f) * beat, side * to), size * 0.055f, 0xFFFFFF)
                }
                for (i in 0 until 6) { val t = (chance(i, 0, 2) + age * 0.016f) % 1f; val c = p(0.42f * sin(i * 2.1f + age * 0.03f), 0.4f - 0.85f * t, 0.14f + 0.1f * cos(i * 1.7f)); cold.speck(c.x, c.y, c.z, 0.055f * size * sin(t * 3.14f), 0xFFFFFF) }
                if (lit > 0.3f) clew(e, at, size * 0.9f * lit, age * 0.6f, 0.7f)
            }
            // A small whirlwind on one foot, with leaves in it.
            Essence.WIND, Essence.WHIRL -> {
                for (k in 0 until 6) ribbon(e, List(13) { j ->
                    val t = j / 12f
                    val a = k * 1.047f + t * 5.6f - age * 0.24f
                    val far = 0.05f + 0.34f * t * t
                    p(cos(a) * far + 0.05f * sin(age * 0.09f + t * 4), -0.44f + 0.88f * t, sin(a) * far)
                }, age * 0.03f, size * 0.022f, wide = { q -> size * (0.1f + 0.13f * q) }, worn = { q -> 0.02f + 0.3f * q * q })
                if (e == Essence.WHIRL) for (i in 0 until 5) { val a = i * 1.3f - age * 0.24f; tongue(e, p(cos(a) * 0.3f, 0.18f, sin(a) * 0.3f), UP, 0.4f * size, age, i, 11f) }
                else for (i in 0 until 4) { val t = (i / 4f + age * 0.009f) % 1f; val a = i * 1.6f - age * 0.2f; val far = 0.12f + 0.34f * t * t; leaf(p(cos(a) * far, -0.36f + 0.78f * t, sin(a) * far), 0.16f * size * sin(t * 3.14f), age * 9 + i * 70, age * 7 + i * 30, LEAF) }
            }
            // A sun.
            Essence.LIGHT, Essence.DAWN -> {
                hot.speck(at.x, at.y, at.z, 0.26f * size, tone(e, 1f), glow = true)
                for (k in 0 until 10) {
                    val a = k * 0.6283f + age * 0.02f
                    val reach = (if (k % 2 == 0) 0.5f else 0.38f) + 0.04f * sin(age * 0.13f + k * 1.7f)
                    ribbon(e, List(4) { j -> val r = 0.17f + (reach - 0.17f) * j / 3f; p(cos(a) * r, sin(a) * r, 0f) }, age * 0.02f, size * 0.018f, wide = { q -> size * 0.12f * (1 - q) + size * 0.015f }, worn = { q -> 0.25f * q })
                }
                if (e == Essence.DAWN) for (i in 0 until 5) { val t = (chance(i, 0, 1) + age * 0.012f) % 1f; petal(p(0.4f * sin(i * 2f + age * 0.03f), 0.4f - 0.85f * t, 0.2f), 0.13f * size * sin(t * 3.14f), age * 5 + i * 50, i) }
            }
            // A boulder, and lesser ones about it.
            Essence.STONE -> {
                clod(p(0f, 0.03f * sin(age * 0.06f), 0f), 0.5f * size, 28f + age * 0.7f, 20f)
                for (i in 0 until 5) { val a = i * 1.257f + age * 0.03f; clod(p(cos(a) * 0.42f, -0.16f + 0.13f * sin(i * 2f + age * 0.05f), sin(a) * 0.42f), (0.1f + 0.05f * (i % 3)) * size, age * 2 + i * 60, i * 40f) }
            }
            // The zigzag every warning sign has, and it really strikes.
            Essence.LIGHTNING -> {
                val beat = 0.82f + 0.18f * sin(age * 0.45f)
                val zig = listOf(p(0.13f, 0.48f, 0f), p(-0.1f, 0.06f, 0f), p(0.1f, 0.05f, 0f), p(-0.12f, -0.48f, 0f))
                for ((k, pair) in zig.zipWithNext().withIndex()) {
                    val w = size * (if (k == 1) 0.12f else 0.15f)
                    rod(hot, pair.first, pair.second, w * 1.25f, tone(e, 0.5f))
                    rod(hot, Vector3f(pair.first).add(0f, 0f, w * 0.5f), Vector3f(pair.second).add(0f, 0f, w * 0.5f), w * 0.75f * beat, 0xFFFFFF)
                }
                for (i in 0..2) { val a = i * 2.1f + floor(age / 12f + i / 3f) * 1.3f; crackle(p(0f, 0.05f, 0f), p(cos(a) * 0.44f, 0.42f * sin(a), 0.1f), age + i * 4, 0.035f * size, i + 7, 12f) }
            }
            // A seedling in its clod of earth: two leaves, a stem and a flower that nods.
            Essence.LIFE -> {
                p(0f, -0.4f, 0f).let { c -> val h = 0.15f * size; turf.box(c.x - h, c.y - h * 0.6f, c.z - h, c.x + h, c.y + h * 0.8f, c.z + h, 16f) }
                fun stem(t: Float) = p(0.07f * sin(t * 3f + age * 0.04f) * t, -0.28f + 0.56f * t, 0f)
                for (k in 0 until 5) rod(matter, stem(k / 5f), stem((k + 1) / 5f), size * 0.055f, blend(0x5E8C36, 0x86B84A, k / 5f))
                for (side in listOf(-1f, 1f)) for ((t, w) in listOf(0.35f to 0.3f, 0.66f to 0.22f)) {
                    // A leaf is a broad short strip, bent over by its own weight.
                    val root = stem(t)
                    val dip = 0.03f * sin(age * 0.07f + t * 9 + side)
                    leafBlade(List(5) { j -> val q = j / 4f; Vector3f(root).add(side * w * size * q, size * (0.2f * q - 0.24f * q * q + dip * q), size * 0.05f * q) }, size * w * 0.55f, t)
                }
                val top = stem(1f)
                for (k in 0 until 6) { val a = k * 1.047f + 0.1f * sin(age * 0.05f); petal(Vector3f(top).add(size * 0.1f * cos(a), size * 0.1f * sin(a), size * 0.04f), size * 0.15f, 0f, k) }
                hot.speck(top.x, top.y, top.z + size * 0.05f, size * 0.1f, 0xFFE08A, glow = true)
            }
            else -> {
                val upright = e in STANDING
                val r = RandomSource.create(23)
                when (e) {
                    Essence.PULL -> hot.speck(at.x, at.y, at.z, 0.14f * size, 0x10142A, glow = true)
                    Essence.LIFT -> feather(p(0f, 0.06f * sin(age * 0.07f), 0f), 0.62f * size, 20 * sin(age * 0.03f), 14 * sin(age * 0.05f))
                    Essence.DARK, Essence.HUSH, Essence.STEAM, Essence.STORM -> clew(e, at, size * 1.1f, age * 0.5f)
                    else -> {}
                }
                for (i in 0 until 8) {
                    val d = around(r)
                    if (upright) d.set(d.x * 0.6f, 1f, d.z * 0.6f).normalize()
                    val foot = if (upright) p(d.x * 0.14f, -0.32f, d.z * 0.14f) else Vector3f(at).fma(0.07f * size, d)
                    tuft(e, foot, d, size * (0.46f + 0.1f * lit) * (0.9f + 0.12f * sin(age * 0.09f + i * 1.7f)), age, i)
                }
            }
        }
    }

    /** A flat leaf along [path], broad in its middle. */
    private fun leafBlade(path: List<Vector3f>, broad: Float, shade: Float) {
        val n = path.size - 1
        fun half(q: Float) = broad / 2 * sin((0.12f + 0.88f * q) * 3.14f).coerceAtLeast(0.02f)
        for (k in 0 until n) {
            val (w0, w1) = half(k / n.toFloat()) to half((k + 1f) / n)
            fun v(p: Vector3f, w: Float) = Vector3f(p).add(0f, w * 0.5f, w * 0.85f)
            fun u(p: Vector3f, w: Float) = Vector3f(p).add(0f, -w * 0.5f, -w * 0.85f)
            matter.quad(u(path[k], w0), v(path[k], w0), v(path[k + 1], w1), u(path[k + 1], w1), floatArrayOf(0f, k * 0.12f, 0.25f, k * 0.12f, 0.25f, k * 0.12f + 0.12f, 0f, k * 0.12f + 0.12f), blend(0x5E8C36, 0x9BD05A, 0.35f + 0.5f * shade - 0.06f * k), UP)
        }
    }

    // ── A form by itself ────────────────────────────────────────────────────

    /**
     * What a form **does**, a block across: a ray that shoots, a wall being built, a breastplate, a hand alight. Told by the
     * thing itself and not by a mechanism. [e] `null`: nobody has put anything into it, and it is all pale bare power. [near]
     * 0 → 1: it is looked at, and does it with more will. The workshop and the palm that casts show the same one.
     */
    fun figure(form: Form, e: Essence?, age: Float, there: Float, near: Float = 0f) {
        if (there <= 0.02f) return
        val glows = e == null || Silk.of(e).lit
        when (form) {
            Form.RAY -> {
                val (a, b) = Vector3f(-1.3f, -0.5f, 0.2f).mul(there) to Vector3f(1.15f, 0.5f, -0.2f).mul(there)
                poses.pushPose()
                poses.scale(0.44f, 0.44f, 0.44f)
                val far = Painter(poses, collector, light, tint, ground, quiet)
                // A fist held out, and what pours from it.
                val shake = 0.02f * sin(age * 1.7f)
                far.arm(a, b, there, shake)
                far.ray(e, Vector3f(a).lerp(b, 0.12f), b, 20 + age * (1 + 0.4f * near), 1e6f)
                far.submit()
                poses.popPose()
            }
            Form.BALL -> orb(e, Vector3f(0f, 0.05f * sin(age * 0.09f), 0f), 1.45f * there * (1 + 0.06f * near), age)
            Form.WALL -> {
                // Bricks that rise into their courses, each held up by the power behind it.
                for (row in 0..3) for (c in 0..3) {
                    val half = row % 2 == 1
                    if (half && c == 3) continue
                    val x = (c - 1.5f) * 0.25f + if (half) 0.125f else 0f
                    // A wave goes through the courses from the foot up.
                    val lift = sin(age * 0.11f - row * 0.8f - c * 0.45f).coerceAtLeast(0f).let { it * it * it } * (0.035f + 0.03f * near)
                    val up = there
                    if (up <= 0.02f) continue
                    val y = -0.4f + row * 0.19f + lift - 0.25f * (1 - up)
                    val rgb = if (e == null) 0xFFFFFF else blend(tone(e, 0.62f), 0xFFFFFF, 0.25f * chance(row, c, 1))
                    matter.box(x - 0.115f * up, y, -0.07f, x + 0.115f * up, y + 0.165f * up, 0.07f, 16f, rgb)
                }
                for (i in 0 until 9) tongue(e, Vector3f(((i % 4) - 1.5f) * 0.25f + 0.05f * (i % 3 - 1), -0.4f + 0.66f * there, 0.02f), UP, (0.32f + 0.1f * near) * there, age, i, 17f, 0.6f)
            }
            Form.ARMOUR -> {
                relief(CHEST, 0.052f * there, 2.6f, if (e == null) -1 else tone(e, 0.6f), sway = 14 * sin(age * 0.04f))
                climb(e, Vector3f(0f, -0.42f, 0f), 0.46f * there, 0.84f * there, 4, 0.15f * there * (1 + 0.4f * near), age, 0.95f)
            }
            Form.SEAL -> {
                // A piece of ground with the sign on it, tipped so that it can be looked down upon.
                poses.pushPose()
                poses.mulPose(com.mojang.math.Axis.XP.rotationDegrees(38f))
                poses.scale(there, there, there)
                val under = Painter(poses, collector, light, tint, ground, quiet)
                under.turf.box(-0.5f, -0.2f, -0.5f, 0.5f, -0.06f, 0.5f, 16f)
                under.seal(e, Vector3f(0f, -0.05f, 0f), 40 + age * (1 + 0.6f * near), 1f)
                under.submit()
                poses.popPose()
            }
            Form.TOUCH -> {
                relief(PALM, 0.05f * there, 2.4f, -1, sway = 16 * sin(age * 0.04f))
                // It burns at the tips of the fingers and about the palm.
                for ((i, tip) in FINGERS.withIndex()) if (e == null) tongue(null, Vector3f(tip).mul(there), UP, 0.26f * there, age, i, 13f, 0.6f) else tuft(e, Vector3f(tip).mul(there), UP, 0.2f * there, age, i)
                clew(e, Vector3f(0f, -0.14f * there, 0.12f), 0.85f * there * (1 + 0.2f * near), age)
            }
        }
        if (glows && near > 0.05f) for (i in 0 until 7) { val t = (chance(i, 0, 5) + age * 0.02f) % 1f; hot.speck(0.55f * sin(i * 2.4f), -0.4f + 0.9f * t, 0.5f * cos(i * 2.4f), 0.04f * near * sin(t * 3.14f), if (e == null) 0xFFF9E6 else tone(e, 0.9f), glow = true) }
    }

    /** The end of an arm held out from [a] towards [b]: a sleeve, a cuff and a fist. */
    private fun arm(a: Vector3f, b: Vector3f, size: Float, shake: Float) {
        val way = Vector3f(b).sub(a).normalize()
        for ((from, to, wide, rgb) in listOf(listOf(-0.62f, -0.12f, 0.52f, 0xC9BEA8), listOf(-0.16f, -0.02f, 0.62f, 0xB08A4A), listOf(-0.04f, 0.34f, 0.46f, 0xF4EBDA)))
            matter.spike(Vector3f(a).fma((from as Float + shake) * size, way), Vector3f(a).fma((to as Float + shake) * size, way), wide as Float * size * 1.2f, rgb as Int, turn = 0.785f, shoulder = 0.98f)
    }

    /** A flat picture given thickness, a pixel to a box: whoever has played the game knows these outlines. */
    private fun relief(rows: List<String>, px: Float, deep: Float, rgb: Int, sway: Float) {
        val (w, h) = rows[0].length to rows.size
        val turn = Math.toRadians(sway.toDouble()).toFloat()
        for ((j, row) in rows.withIndex()) for ((i, c) in row.withIndex()) {
            if (c == '.') continue
            val bump = if (c == '#') 0.7f else if (c == '-') -0.5f else 0f
            val ivory = when (c) { '#' -> 0xFFFFFF; '-' -> 0xB9AE98; else -> 0xE6DECB }
            val x = (i - w / 2f + 0.5f) * px
            val at = Vector3f(x * cos(turn), (h / 2f - j - 0.5f) * px, -x * sin(turn) + bump * px * 0.5f)
            val half = px * 0.505f
            matter.box(at.x - half, at.y - half, at.z - deep * px / 2, at.x + half, at.y + half, at.z + deep * px / 2, 16f, if (rgb < 0) ivory else blend(rgb, ivory, 0.55f))
        }
    }

    /** What the ground keeps, in whole pixels of an eighth of a block, ragged at the rim. */
    private fun stain(at: Vector3f, wide: Float, share: Float, inner: Int, outer: Int) {
        if (share <= 0.02f) return
        val n = (wide * 8).toInt()
        for (x in -n..n) for (z in -n..n) {
            val far = sqrt((x * x + z * z).toFloat()) / n
            val own = RandomSource.create((x * 341873L) xor (z * 132897L)).also { it.nextFloat() }.nextFloat()
            if (far + own * 0.45f > share) continue
            val (px, pz) = at.x + x / 8f to at.z + z / 8f
            val y = at.y + 0.015f
            matter.quad(
                Vector3f(px, y, pz), Vector3f(px, y, pz + 0.125f), Vector3f(px + 0.125f, y, pz + 0.125f), Vector3f(px + 0.125f, y, pz),
                floatArrayOf(own, own, own, own, own, own, own, own), blend(inner, outer, far + own * 0.3f), Vector3f(0f, 1f, 0f),
            )
        }
    }

    companion object {
        /** No dye: every essence in the colour it was born with. */
        const val NONE = -1
        private val UP = Vector3f(0f, 1f, 0f)
        private val WHOLE = floatArrayOf(0f, 1f, 1f, 1f, 1f, 0f, 0f, 0f)
        /** Blocks a tick: how fast what has left the hand gets on, and so how far a swung ray lags. */
        private const val REACHES = 3.4f
        private val DIM = LightCoordsUtil.pack(8, 0)
        private val GLASS = LightCoordsUtil.pack(12, 0)
        private fun block(name: String) = Identifier.withDefaultNamespace("textures/block/$name.png")
        private val LEAVES = block("azalea_leaves")
        private val TURF = block("moss_block")
        private val STONE = block("cobblestone")
        private val ROOTS = block("stripped_oak_log")
        private val MAGMA = block("magma")
        private val AMETHYST = block("amethyst_block")
        private val SMOKE = Identifier.withDefaultNamespace("textures/particle/big_smoke_4.png")
        private val FEATHER = Identifier.withDefaultNamespace("textures/item/feather.png")
        private const val LEAF = 0xC8D89A
        private val RAINBOW = intArrayOf(0xFF9AA8, 0xA8FFC4, 0xA8C8FF)
        private val FIERY = setOf(Essence.FIRE, Essence.WHIRL, Essence.EMBER)
        /** They do not run, they grow. */
        private val WOODEN = setOf(Essence.LIFE, Essence.ROOTS, Essence.WITHER)
        /** Of these an armour lies on the body and does not go round it. */
        private val LAID = setOf(Essence.FROST, Essence.STONE, Essence.CRYSTAL, Essence.LIFE, Essence.ROOTS, Essence.WITHER, Essence.THIRST, Essence.EMBER)
        /** How much a ray carries along with it, to a block. */
        private val LOADS = mapOf(Essence.STONE to 3f, Essence.EMBER to 1.6f, Essence.CRYSTAL to 2.6f, Essence.LIFT to 1.6f, Essence.THIRST to 2.2f, Essence.WIND to 0.8f, Essence.SMOULDER to 1.4f, Essence.STEAM to 1.6f, Essence.STORM to 1.2f, Essence.BLIZZARD to 2f, Essence.DARK to 1.4f, Essence.HUSH to 0.8f)
        /** And what sticks out of a ball of it. */
        private val STUDS = mapOf(Essence.FROST to 16, Essence.CRYSTAL to 14, Essence.LIFE to 9, Essence.ROOTS to 7, Essence.WITHER to 9, Essence.THIRST to 8, Essence.PULL to 9, Essence.LIFT to 5, Essence.STEAM to 6, Essence.STORM to 5, Essence.DARK to 6, Essence.BLIZZARD to 6, Essence.DAWN to 6, Essence.SMOULDER to 7, Essence.WIND to 4)

        /** `x` is matter, `#` stands out of it, `-` lies deeper. */
        private val CHEST = listOf(
            ".xxxx....xxxx.", "x####x..x####x", "x####xxxx####x", "x#####xx#####x", "xx##########xx", ".-x########x-.", "..x####x###x..", "..x###xx###x..", "..x###xx###x..", "..-########-..", "..x########x..", "..x########x..", "..-xxxxxxxx-..",
        )
        private val PALM = listOf(
            "...##.##......", "...##.##.##...", "##.##.##.##...", "##.##.##.##...", "##.##.##.##...", "xx-xx-xx-xx.##", "###########.##", "###########x##", "##xxx######x#.", ".#####xx####..", "..#########...", "...xxxxxxx....", "...xxxxxxx....",
        )
        private val FINGERS = listOf(Vector3f(-0.3f, 0.2f, 0f), Vector3f(-0.15f, 0.3f, 0f), Vector3f(0f, 0.3f, 0f), Vector3f(0.15f, 0.25f, 0f), Vector3f(0.31f, 0.06f, 0f))

        /** Of these a wall is built in blocks. */
        private val BUILT = setOf(Essence.FROST, Essence.STONE, Essence.CRYSTAL, Essence.EMBER, Essence.ROOTS, Essence.LIFE)
        /** These grow up out of something and not every way out of nothing. */
        private val STANDING = setOf(Essence.LIFE, Essence.WITHER, Essence.ROOTS, Essence.STEAM, Essence.SMOULDER, Essence.WHIRL, Essence.EMBER, Essence.THIRST, Essence.LIFT, Essence.CRYSTAL)
        private val TALL = mapOf(Essence.STONE to 0.95f, Essence.LIFE to 0.9f, Essence.ROOTS to 1.25f, Essence.CRYSTAL to 1.05f, Essence.WHIRL to 0.95f, Essence.EMBER to 0.7f, Essence.DARK to 0.9f, Essence.WIND to 1.05f, Essence.LIGHT to 1.2f)
        /** How much of an essence it takes to clothe somebody. */
        private val ARMOUR = mapOf(Essence.FIRE to 0.34f, Essence.STONE to 0.5f, Essence.WIND to 0.62f, Essence.LIGHT to 0.46f, Essence.EMBER to 0.36f, Essence.STEAM to 0.5f)
        private val STAINS = mapOf(
            Essence.LIGHTNING to (0x26221F to 0x4A423A), Essence.SMOULDER to (0x1B1614 to 0x443A34), Essence.THIRST to (0xC9A66C to 0xE2C893), Essence.EMBER to (0x3A1A10 to 0x5A3524), Essence.WHIRL to (0x2A211B to 0x4A3527),
            Essence.BLIZZARD to (0xF4F7F7 to 0xD8DEDF), Essence.LIFE to (0x6E9A3E to 0x8DB455), Essence.WITHER to (0x3A2F28 to 0x57463A), Essence.DARK to (0x07060C to 0x1A1428), Essence.DAWN to (0x9CC25E to 0xE8C27A), Essence.ROOTS to (0x5A4128 to 0x7A5C3A),
        )

        /** Power that is nothing yet. */
        private val BARE = intArrayOf(0x7E6237, 0xAF8C50, 0xD9BA76, 0xF3DFA6, 0xFFF8DF)
        private val PALE = setOf(Essence.FROST, Essence.WIND, Essence.LIGHT, Essence.LIGHTNING, Essence.BLIZZARD, Essence.LIFT, Essence.DAWN)
        /** What needles, gems and sparks are cut from. */
        private val FLYING by lazy { setOf(Plaster.GRAIN, Plaster.FROST, AMETHYST) }
        private val NIGHT = intArrayOf(0x4A3672, 0x2C2048, 0x171128, 0x0B0914, 0x07060C, 0x050409)
        private val SOOT = intArrayOf(0x8A2C18, 0x3A2E2A, 0x2A2220, 0x1C1715, 0x241C1A, 0x342A27)
        private val MIST = intArrayOf(0xB4BCBA, 0xCDD3D1, 0xDFE3E2, 0xEEF1F0, 0xFAFBFB)
        /** From soot to white heat. */
        private val HEAT = intArrayOf(0x6B1D10, 0xA8300F, 0xD9500F, 0xF4801A, 0xFFB030, 0xFFDC66, 0xFFF7C4)
        fun fire(heat: Float): Int = HEAT[floor(heat.coerceIn(0f, 0.999f) * HEAT.size).toInt()]

        /** The outside of a pixel ball four and a half across the middle. */
        private val SHELL: List<Vector3f> = (-4..4).flatMap { x -> (-4..4).flatMap { y -> (-4..4).map { z -> Vector3f(x.toFloat(), y.toFloat(), z.toFloat()) } } }.filter { it.length() in 3.0f..4.3f }

        private fun around(r: RandomSource): Vector3f {
            val y = r.nextFloat() * 2 - 1
            val a = r.nextFloat() * 6.283f
            val k = sqrt(1 - y * y)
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

/** A vanilla texture without its colour, so that a dye can give it another. */
private object Greys {
    private val made = HashMap<Identifier, Identifier>()

    fun of(texture: Identifier): Identifier = made.getOrPut(texture) {
        val image = Minecraft.getInstance().resourceManager.getResource(texture).orElse(null)?.open()?.use(NativeImage::read) ?: return texture
        // The lightest of it is white, so that a dye comes out as it is.
        val most = image.pixels.maxOf { if (ARGB.alpha(it) == 0) 1 else maxOf(ARGB.red(it), ARGB.green(it), ARGB.blue(it), 1) }
        for (y in 0 until image.height) for (x in 0 until image.width) {
            val p = image.getPixel(x, y)
            val v = maxOf(ARGB.red(p), ARGB.green(p), ARGB.blue(p)) * 255 / most
            image.setPixel(x, y, ARGB.color(ARGB.alpha(p), v, v, v))
        }
        modId("greys/${texture.namespace}/${texture.path}").also { id -> Minecraft.getInstance().textureManager.register(id, DynamicTexture({ id.toString() }, image)) }
    }
}
