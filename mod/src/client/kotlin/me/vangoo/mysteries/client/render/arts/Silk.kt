package me.vangoo.mysteries.client.render.arts

import com.mojang.blaze3d.platform.NativeImage
import me.vangoo.domain.spells.Essence
import me.vangoo.mysteries.client.render.smooth
import me.vangoo.mysteries.modId
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.resources.Identifier
import net.minecraft.util.ARGB
import net.minecraft.util.RandomSource
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * What makes a spell flow. An essence on the move is woven of **ribbons**: strips of torn pixel stuff that turn their flat to
 * the eye, wave, and have their texture run along them, so there is no moment at which any of it stands still. A ribbon wears
 * out along its length and with its age: the same strip has eight states, from whole to a few last shreds ([Wisps]), and
 * that is the only way anything of an essence goes: it is never switched off and never merely gets smaller.
 *
 * The smallest living thing is a [tongue]: it comes up, sways, lets go of its root and is torn to nothing, and another comes
 * up in another place. Everything is worked out of the age alone, as in the rest of [Painter].
 */
internal class Silk(
    /** How many strands go round one another, how wide each is, how far apart they go. */
    val strands: Int, val wide: Float, val spread: Float,
    /** Turns to a block, blocks a tick (less than nothing: towards the hand), how eagerly its torn bits rise. */
    val twist: Float, val run: Float, val lift: Float,
    /** 0: solid; else how much of it is there to see. */
    val clear: Float = 0f,
    /** It is its own light. */
    val lit: Boolean = true,
) {
    companion object {
        fun of(e: Essence?): Silk = when (e) {
            null -> Silk(5, 0.36f, 0.34f, 0.8f, 0.7f, 0.1f)
            Essence.FIRE -> Silk(7, 0.52f, 0.62f, 0.42f, 0.9f, 1f)
            Essence.FROST -> Silk(5, 0.46f, 0.5f, 0.5f, 0.85f, -0.35f, 0.7f)
            Essence.WIND -> Silk(6, 0.24f, 0.5f, 1.5f, 1.1f, 0.15f, 0.62f)
            Essence.LIGHT -> Silk(3, 0.12f, 0.2f, 1.2f, 0.9f, 0.2f)
            Essence.STONE -> Silk(3, 0.4f, 0.32f, 0.6f, 0.6f, -0.3f, 0.6f, false)
            Essence.LIGHTNING -> Silk(2, 0.14f, 0.18f, 1.6f, 1.4f, 0f)
            Essence.LIFE -> Silk(3, 0.14f, 0.22f, 1.3f, 0.45f, 0.4f)
            Essence.SMOULDER -> Silk(5, 0.4f, 0.36f, 0.7f, 0.45f, 1f, lit = false)
            Essence.THIRST -> Silk(5, 0.3f, 0.4f, 0.9f, 0.6f, 0.3f, 0.75f, false)
            Essence.PULL -> Silk(6, 0.18f, 0.55f, 1.9f, -0.95f, 0f)
            Essence.DARK -> Silk(6, 0.46f, 0.34f, 0.8f, 0.5f, 0.3f)
            Essence.LIFT -> Silk(4, 0.2f, 0.45f, 1.1f, 0.4f, 0.8f, 0.7f)
            Essence.HUSH -> Silk(4, 0.22f, 0.3f, 0.5f, 0.35f, -0.4f, 0.65f)
            Essence.WITHER -> Silk(5, 0.2f, 0.3f, 1.6f, -0.5f, 0.1f)
            Essence.STEAM -> Silk(5, 0.5f, 0.5f, 0.6f, 0.6f, 0.9f, 0.6f, false)
            Essence.WHIRL -> Silk(7, 0.36f, 0.62f, 1.7f, 1.05f, 0.9f)
            Essence.EMBER -> Silk(5, 0.32f, 0.26f, 0.7f, 0.6f, 0.4f)
            Essence.BLIZZARD -> Silk(6, 0.4f, 0.6f, 1.1f, 1.15f, -0.1f, 0.72f)
            Essence.CRYSTAL -> Silk(3, 0.12f, 0.2f, 1.4f, 0.8f, 0.1f)
            Essence.STORM -> Silk(6, 0.46f, 0.5f, 1.0f, 0.6f, 0.5f)
            Essence.ROOTS -> Silk(2, 0.22f, 0.25f, 0.8f, 0.35f, -0.4f, 0.6f, false)
            Essence.DAWN -> Silk(4, 0.18f, 0.3f, 1.1f, 0.55f, 0.6f)
        }
    }
}

private val UP = Vector3f(0f, 1f, 0f)
private const val TURN = (2 * PI).toFloat()

/** The same number for the same three: chance that does not flicker from frame to frame. */
internal fun chance(i: Int, n: Int, k: Int): Float {
    var h = i * 374761393 + n * 668265263 + k * 1274126177
    h = (h xor (h ushr 13)) * 1103515245
    return ((h xor (h ushr 16)) and 0xFFFF) / 65536f
}

/** Two ways square to [way] and to one another. */
internal fun across(way: Vector3f): Pair<Vector3f, Vector3f> {
    val side = Vector3f(way).cross(if (kotlin.math.abs(way.y) < 0.95f) UP else Vector3f(1f, 0f, 0f)).normalize()
    return side to Vector3f(side).cross(way)
}

/**
 * A strip of [e] along [path]. [wide] and [worn] (0 whole → 1 gone) are asked at every point by its share of the length;
 * [slide] is how many blocks its stuff has run along it by now. [flat]: which way its breadth lies, or, `null`, across the sight.
 * [sky]: where up is, for one that is drawn in the space of a limb: it takes the light of the sky then, not that of its side.
 */
internal fun Painter.ribbon(e: Essence?, path: List<Vector3f>, slide: Float, grain: Float, flat: Vector3f? = null, sky: Vector3f? = null, wide: (Float) -> Float, worn: (Float) -> Float) {
    val last = path.size - 1
    if (last < 1) return
    val mesh = silk(e)
    val eye = eye()
    val left = arrayOfNulls<Vector3f>(last + 1)
    val right = arrayOfNulls<Vector3f>(last + 1)
    val far = FloatArray(last + 1)
    val side = Vector3f()
    for (k in 0..last) {
        val p = path[k]
        if (k > 0) far[k] = far[k - 1] + p.distance(path[k - 1])
        val way = Vector3f(path[minOf(k + 1, last)]).sub(path[maxOf(k - 1, 0)])
        val toEye = Vector3f(eye).sub(p)
        val next = if (flat != null) Vector3f(flat) else way.cross(toEye)
        if (next.lengthSquared() > 1e-9f) side.set(next.normalize())
        // What leaves one's own hand passes right by the eye: as broad as it is far off, it would hide where it goes.
        val half = wide(k / last.toFloat()).coerceAtLeast(0f) / 2 * ((toEye.length() - 0.3f) / 2.5f).coerceIn(0f, 1f)
        left[k] = Vector3f(p).fma(-half, side)
        right[k] = Vector3f(p).fma(half, side)
    }
    for (k in 0 until last) {
        val state = floor(worn((k + 0.5f) / last).coerceIn(0f, 0.999f) * Wisps.STATES).toInt()
        if (left[k]!!.distanceSquared(right[k]!!) < 1e-7f && left[k + 1]!!.distanceSquared(right[k + 1]!!) < 1e-7f) continue
        val (u0, u1) = (state + 0.02f) / Wisps.STATES to (state + 0.98f) / Wisps.STATES
        // So many pixels to its breadth, and the same along it.
        val (v0, v1) = (far[k] - slide) / (grain * Wisps.LONG) to (far[k + 1] - slide) / (grain * Wisps.LONG)
// A band that lies its own way has a back, and what is seen from the back is lit as if it were turned over: then it is wound the other way.
        val back = flat != null && Vector3f(right[k]!!).sub(left[k]!!).cross(Vector3f(path[k + 1]).sub(path[k])).dot(Vector3f(eye).sub(path[k])) < 0
        val (a, b) = if (back) right to left else left to right
        val (ua, ub) = if (back) u1 to u0 else u0 to u1
        mesh.quad(a[k]!!, b[k]!!, b[k + 1]!!, a[k + 1]!!, floatArrayOf(ua, v0, ub, v0, ub, v1, ua, v1), 0xFFFFFF, sky ?: if (Silk.of(e).lit) UP else Vector3f(eye).sub(path[k]).normalize())
    }
}

/** One tongue at [t] of its life (0 → 1), [size] long at its best: out of [at], along [out], and up as far as the essence rises. */
internal fun Painter.lick(e: Essence?, at: Vector3f, out: Vector3f, size: Float, t: Float, i: Int, age: Float, broad: Float = 0.58f) {
    if (size < 0.015f || t !in 0f..1f) return
    val how = Silk.of(e)
    val long = size * smooth(t / 0.4f)
    val free = smooth((t - 0.42f) / 0.58f)
    val (side, rise) = across(Vector3f(out).normalize())
    val roll = i * 1.7f
    val path = ArrayList<Vector3f>(7)
    val p = Vector3f(at).fma(size * 0.5f * free, out).add(0f, size * 0.6f * free * how.lift, 0f)
    for (k in 0..6) {
        val q = k / 6f
        val sway = size * 0.17f * q * sin(age * 0.33f - q * 3.1f + roll)
        path += Vector3f(p).fma(long * q, out).add(0f, long * 0.55f * q * q * how.lift, 0f).fma(sway, side).fma(sway * 0.6f * cos(roll), rise)
    }
    // Broad at the root, drawn to a point; once it is loose the root is the first of it to tear.
    ribbon(e, path, age * 0.055f * size.coerceAtLeast(0.3f), size * broad / Wisps.WIDE, wide = { q -> size * broad * (0.95f + 0.75f * q) * (1 - q * sqrt(q)) * (1 - 0.3f * free) * smooth(t / 0.16f) }, worn = { q -> 0.04f + 0.34f * q + 0.75f * free + 0.5f * free * (1 - q) * (1 - q) })
}

/** Tongues for as long as it lasts: number [i] is always at some other point of its life than its neighbours. */
internal fun Painter.tongue(e: Essence?, at: Vector3f, out: Vector3f, size: Float, age: Float, i: Int, life: Float = 15f, broad: Float = 0.58f) {
    val beat = age / life + chance(i, 0, 1)
    val n = floor(beat).toInt()
    val lean = Vector3f(out).add(0.3f * (chance(i, n, 2) - 0.5f), 0f, 0.3f * (chance(i, n, 3) - 0.5f)).normalize()
    lick(e, at, lean, size * (0.78f + 0.44f * chance(i, n, 4)), beat - n, i + n, age, broad)
}

/** A field of tongues over the ground round [at]: [from]: the tick the wave of them comes to so far a place; none begins after [until]. */
internal fun Painter.field(e: Essence?, at: Vector3f, wide: Float, many: Int, size: Float, age: Float, until: Float, from: (Float) -> Float) {
    for (i in 0 until many) {
        val life = 11f + 7 * chance(i, 1, 9)
        val beat = age / life + chance(i, 0, 1)
        val n = floor(beat).toInt()
        val born = (n - chance(i, 0, 1)) * life
        // Each comes up in another place than the one before it, so the fire wanders.
        val a = TURN * chance(i, n, 5)
        val far = wide * sqrt(chance(i, n, 6))
        if (born < from(far) || born > until - far) continue
        val old = smooth((born - from(far)) / until.coerceAtLeast(1f))
        val out = Vector3f(cos(a) * 0.28f, 1f, sin(a) * 0.28f).normalize()
        val tall = size * (1.2f - 0.75f * far / wide) * (1 - 0.5f * old) * (0.75f + 0.5f * chance(i, n, 7))
        // Never one alone: a tuft of them out of one root, the lesser ones to its sides and a little behind it in time.
        for (m in 0..2) {
            val b = a + 1.6f + m * 3.1f
            val off = if (m == 0) 0f else tall * (0.2f + 0.12f * chance(i, n, 8 + m))
            lick(e, Vector3f(at.x + cos(a) * far + cos(b) * off, at.y - 0.03f, at.z + sin(a) * far + sin(b) * off), Vector3f(out).add(cos(b) * off * 0.8f, 0f, sin(b) * off * 0.8f).normalize(), tall * (if (m == 0) 1f else 0.66f - 0.12f * m), (beat - n - m * 0.09f).coerceAtLeast(0f), i + n * 3 + m, age)
        }
    }
}

/**
 * [e] running from the hand: strands that go round one another along [line] (a place for every distance), between [tail] and
 * [front], with shreds coming off them. [size]: the scale of all of it across.
 */
internal fun Painter.stream(e: Essence?, line: (Float) -> Vector3f, way: Vector3f, tail: Float, front: Float, age: Float, size: Float = 1f, much: Float = 1f) {
    val long = front - tail
    if (long < 0.08f || much <= 0.02f) return
    val how = Silk.of(e)
    val (side, rise) = across(way)
    val n = (long / (0.3f * size)).toInt().coerceIn(5, 76)
    for (k in 0 until how.strands) {
        // The first is the heart of it and keeps to the middle.
        val heart = k == 0
        val own = k * TURN / (how.strands - 1).coerceAtLeast(1) + chance(k, 3, 3)
        fun wave(s: Float) = sin(s * 1.25f / size - age * how.run * 1.1f + k * 2.3f)
        fun s(q: Float) = tail + long * q
        val path = List(n + 1) { j ->
            val s = s(j / n.toFloat())
            val open = how.spread * size * (0.12f + 0.88f * smooth(s / (6.5f * size))) * if (heart) 0.16f else 0.62f + 0.38f * wave(s)
            val a = own + s * how.twist / size - age * 0.17f * how.run + 0.9f * sin(s * 0.7f / size - age * 0.31f + k * 1.7f)
            line(s).fma(cos(a) * open, side).fma(sin(a) * open, rise)
        }
        val w = how.wide * size * if (heart) 1.25f else 1f
        ribbon(e, path, age * how.run * (0.9f + 0.12f * k), w / Wisps.WIDE,
            wide = { q -> s(q).let { s -> w * much * (0.34f + 0.76f * smooth(s / (3.6f * size))) * (0.8f + 0.28f * wave(s + 1.1f)) * smooth((front - s) / (0.9f * size)) * if (tail > 0.05f) smooth((s - tail) / (1.4f * size)) else 1f } },
            worn = { q -> s(q).let { s -> (if (heart) 0f else 0.14f) + 0.36f * smooth(s / (9f * size)) + 0.22f * (1 - wave(s)) * 0.5f + 0.4f * (1 - much) + 0.3f * smooth(1 - (front - s) / (1.1f * size)) } })
    }
    // What the way tears off it.
    for (i in 0 until (long * 2.6f / size).toInt().coerceIn(3, 34)) {
        val life = 8f + 6 * chance(i, 2, 8)
        val beat = age / life + chance(i, 0, 1)
        val c = floor(beat).toInt()
        val t = beat - c
        val s = tail + long * chance(i, c, 1) + how.run * life * 0.7f * t
        if (s > front || s < tail + 0.2f) continue
        val a = TURN * chance(i, c, 2)
        val off = how.spread * size * smooth(s / (5f * size)) * (0.7f + 0.9f * t)
        val out = Vector3f(side).mul(cos(a)).fma(sin(a), rise)
        val at = line(s).fma(off, out).add(0f, 0.55f * size * how.lift * t * t, 0f)
        val bit = size * (0.34f + 0.3f * chance(i, c, 3)) * much
        val bent = Vector3f(way).mul(if (how.run < 0) -1f else 1f).fma(0.5f, out).add(0f, 0.7f * how.lift * t, 0f).normalize()
        val curl = Vector3f(out).mul(0.3f * bit * sin(age * 0.4f + i))
        ribbon(e, listOf(at, Vector3f(at).fma(bit * 0.35f, bent).add(curl), Vector3f(at).fma(bit * 0.7f, bent), Vector3f(at).fma(bit, bent).sub(curl)), age * 0.05f, how.wide * size * 0.6f / Wisps.WIDE,
            wide = { q -> how.wide * size * 0.72f * smooth(t / 0.2f) * (4 * q * (1 - q)).coerceAtLeast(0.12f) * much }, worn = { 0.2f + 0.8f * t })
    }
}

/** Where it breaks upon something: tongues thrown aside and back, one after another. */
internal fun Painter.splash(e: Essence?, at: Vector3f, way: Vector3f, size: Float, age: Float) {
    if (size < 0.03f) return
    val (side, rise) = across(way)
    for (i in 0 until 9) {
        val beat = age / 8f + i / 9f
        val n = floor(beat).toInt()
        val a = TURN * chance(i, n, 1)
        val out = Vector3f(side).mul(cos(a)).fma(sin(a), rise).fma(-0.45f, way).normalize()
        lick(e, Vector3f(at).fma(-0.05f, way), out, size * (0.7f + 0.5f * chance(i, n, 2)), beat - n, i + n, age)
    }
}

/** A clew of it, turning in itself: strands wound about a middle, each on its own axis, chasing its own tail. */
internal fun Painter.clew(e: Essence?, at: Vector3f, size: Float, age: Float, much: Float = 1f) {
    val how = Silk.of(e)
    for (k in 0 until 7) {
        val tip = k * 2.4f + age * 0.045f
        val axis = Vector3f(cos(tip) * 0.9f, 0.35f + 0.6f * sin(k * 1.3f), sin(tip) * 0.9f).normalize()
        val (a, b) = across(axis)
        val turn = age * (0.42f + 0.03f * k) * (if (how.run < 0) -1 else 1) + k * 1.9f
        val r = size * (0.2f + 0.05f * sin(age * 0.23f + k * 1.4f)) * (if (k < 2) 0.6f else 1f)
        val path = List(9) { j -> val t = turn - j * 0.42f; Vector3f(at).fma(cos(t) * r, a).fma(sin(t) * r, b).fma(0.05f * size * sin(j * 0.8f + k), axis) }
        ribbon(e, path, -age * 0.04f, size * 0.2f / Wisps.WIDE, wide = { q -> size * 0.21f * much * smooth(q * 6 + 0.25f) * (1 - 0.65f * q) }, worn = { q -> 0.12f + 0.62f * q + 0.4f * (1 - much) })
    }
}

/** What a flying thing draws after it. [was]: where it was so many ticks ago. */
internal fun Painter.wake(e: Essence?, was: (Float) -> Vector3f, size: Float, age: Float) {
    val how = Silk.of(e)
    val way = was(0f).sub(was(1.2f))
    if (way.lengthSquared() < 1e-5f) return
    val (side, rise) = across(way.normalize())
    val back = minOf(age, 7.5f)
    for (k in 0 until 5) {
        val path = List(13) { j ->
            val ago = back * j / 12f
            val q = ago / 7.5f
            val a = k * TURN / 5 + ago * 0.75f - age * 0.4f
            val r = size * (if (k == 0) 0f else 0.17f + 0.1f * q) * (0.7f + 0.3f * sin(ago * 1.3f + k * 2 - age * 0.3f))
            was(ago).fma(cos(a) * r, side).fma(sin(a) * r, rise).add(0f, 0.3f * size * how.lift * q * q, 0f)
        }
        ribbon(e, path, -age * 0.12f, size * 0.32f / Wisps.WIDE, wide = { q -> size * (if (k == 0) 0.4f else 0.27f) * (1 - q) * (0.85f + 0.2f * sin(q * 9 - age * 0.7f + k)) }, worn = { q -> 0.08f + 0.8f * q * (0.5f + 0.5f * back / 7.5f) })
    }
    for (i in 0 until 9) {
        val beat = age / 9f + chance(i, 0, 1)
        val n = floor(beat).toInt()
        val t = beat - n
        if (t * 9 > age) continue
        val a = TURN * chance(i, n, 2)
        val at = was(t * 9).fma(size * (0.12f + 0.25f * t) * cos(a), side).fma(size * (0.12f + 0.25f * t) * sin(a), rise)
        lick(e, at, Vector3f(way).negate().add(0f, 0.5f * how.lift, 0f).normalize(), size * 0.4f, 0.3f + 0.7f * t, i + n, age)
    }
}

/** A blow: strands thrown out of one place in arcs that wear out as they fall, and a low wave of it that runs along the ground. */
internal fun Painter.crown(e: Essence?, at: Vector3f, wide: Float, age: Float) {
    if (age > 18) return
    val how = Silk.of(e)
    for (i in 0 until 16) {
        val a = i * 2.4f + chance(i, 1, 1) * 0.6f
        val (far, up) = wide * (0.55f + 0.6f * chance(i, 2, 2)) to 0.4f + 1.25f * chance(i, 3, 3)
        val life = 11f + 6 * chance(i, 4, 4)
        if (age > life) continue
        // It goes out fast, slows, and comes down.
        fun head(t: Float): Vector3f { val q = (t / life).coerceIn(0f, 1f); val out = far * (1 - (1 - q) * (1 - q) * (1 - q)); return Vector3f(at.x + cos(a) * out, at.y + 0.08f + wide * 0.62f * up * (q * (1.5f - 1.25f * q)) , at.z + sin(a) * out) }
        val t = age / life
        ribbon(e, List(8) { j -> head(age - j * 0.6f * (1 + t)) }, age * 0.05f, how.wide * 0.8f / Wisps.WIDE,
            wide = { q -> (0.16f + how.wide * 0.75f) * wide / 2.4f * smooth(age / 1.5f) * smooth(q * 5 + 0.3f) * (1 - 0.7f * q) * (1 - 0.4f * t) }, worn = { q -> 0.05f + 0.3f * q + 0.75f * t * t })
    }
    val q = age / 13f
    if (q >= 1f) return
    val r = wide * 1.12f * (1 - (1 - q) * (1 - q))
    val high = 0.62f * wide / 2.4f * (1 - 0.55f * q) * smooth(age / 2)
    ribbon(e, List(33) { j -> val a = j * TURN / 32; Vector3f(at.x + cos(a) * r, at.y + high * (0.42f + 0.12f * sin(a * 5 + age * 0.4f)), at.z + sin(a) * r) }, age * 0.12f, 0.06f, UP, wide = { high }, worn = { 0.12f + 0.88f * smooth(q * 1.25f) })
}

/** Strands climbing round a body [tall], each a while and then another: [open]: how far from its middle. */
internal fun Painter.climb(e: Essence?, at: Vector3f, open: Float, tall: Float, many: Int, size: Float, age: Float, much: Float) {
    if (much <= 0.02f) return
    val how = Silk.of(e)
    for (k in 0 until many) {
        val life = 26f + 10 * chance(k, 1, 1)
        val beat = age / life + k / many.toFloat()
        val n = floor(beat).toInt()
        val t = beat - n
        val (own, hand) = TURN * chance(k, n, 2) to if (how.twist > 1.4f || k % 2 == 0) 1 else -1
        val (tail, front) = smooth((t - 0.3f) / 0.7f) to smooth(t / 0.7f)
        if (front - tail < 0.03f) continue
        fun p(q: Float): Vector3f { val a = own + hand * (q * 4.4f + age * 0.05f * how.twist); val r = open * (1 + 0.12f * sin(q * 7 - age * 0.3f + k)); return Vector3f(at.x + cos(a) * r, at.y + tall * (0.04f + 0.94f * q), at.z + sin(a) * r) }
        ribbon(e, List(15) { j -> p(tail + (front - tail) * j / 14f) }, age * 0.06f, size / Wisps.WIDE,
            wide = { q -> size * much * (0.4f + 1.2f * q * (1 - q) * 2) * smooth(q * 5) * smooth((1 - q) * 5) }, worn = { q -> 0.1f + 0.25f * (1 - q) + 0.35f * t + 0.45f * (1 - much) })
    }
}

/** The stuff ribbons are cut from: for every essence and dye a sheet of eight strips side by side, each more worn than the last, their ends meeting so that they can run for ever. */
internal object Wisps {
    const val STATES = 8
    /** A strip is so many pixels across and so many long. */
    const val WIDE = 8
    const val LONG = 64

    private val made = HashMap<String, Identifier>()

    fun of(key: String, shades: IntArray): Identifier = made.getOrPut(key) {
        val image = NativeImage(STATES * WIDE, LONG, false)
        val r = RandomSource.create(4711)
        // Grain drawn out along the strip, coarse and fine; it comes round upon itself.
        val coarse = FloatArray(5 * 8) { r.nextFloat() }
        val fine = FloatArray(9 * 16) { r.nextFloat() }
        fun grid(of: FloatArray, w: Int, h: Int, x: Float, y: Float): Float {
            val (i, j) = floor(x).toInt().coerceAtMost(w - 2) to floor(y).toInt()
            val (a, b) = smooth(x - i) to smooth(y - j)
            fun at(u: Int, v: Int) = of[(v % h) * w + u]
            return (at(i, j) * (1 - a) + at(i + 1, j) * a) * (1 - b) + (at(i, j + 1) * (1 - a) + at(i + 1, j + 1) * a) * b
        }
        for (y in 0 until LONG) for (x in 0 until WIDE) {
            val n = 0.62f * grid(coarse, 5, 8, x / 2f, y / 8f) + 0.38f * grid(fine, 9, 16, x.toFloat(), y / 4f)
            val u = (x + 0.5f) / WIDE * 2 - 1
            val thick = 0.92f * (1 - u * u) + 1.35f * (n - 0.5f)
            for (state in 0 until STATES) {
                val over = thick - (0.1f + 0.98f * state / (STATES - 1))
                image.setPixel(state * WIDE + x, y, if (over <= 0f) 0 else ARGB.opaque(shades[(over * 1.15f * shades.size).toInt().coerceIn(0, shades.size - 1)]))
            }
        }
        modId("silk/$key").also { id -> Minecraft.getInstance().textureManager.register(id, DynamicTexture({ id.toString() }, image)) }
    }
}
