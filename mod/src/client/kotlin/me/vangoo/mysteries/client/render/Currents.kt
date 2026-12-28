package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import me.vangoo.mysteries.client.render.Paint.Companion.WHITE
import me.vangoo.mysteries.client.render.Paint.Companion.deep
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.CameraType
import net.minecraft.client.Minecraft
import net.minecraft.client.model.EntityModel
import net.minecraft.client.model.HumanoidModel
import net.minecraft.client.model.geom.ModelPart
import net.minecraft.client.player.LocalPlayer
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.entity.LivingEntityRenderer
import net.minecraft.client.renderer.entity.RenderLayerParent
import net.minecraft.client.renderer.entity.layers.RenderLayer
import net.minecraft.client.renderer.entity.state.HumanoidRenderState
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.util.Mth
import net.minecraft.util.RandomSource
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.PlayerModelPart
import net.minecraft.world.phys.Vec3
import org.joml.Matrix4f
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * How spirituality runs through a body when a power is used, as the White Tower sees it (plan, §7.6): vessels of light from the
 * heart to wherever the power leaves the body ([Outlet]), over the skin and through whatever is worn. Nothing hangs beside the
 * body or over it. The course of it and its colour are the power's own ([Vessels]).
 *
 * | | |
 * |---|---|
 * | used | the body dims, the light starts from the heart and arrives where it leaves; pulses run along it |
 * | followed | it is drawn out of the body as the gaze passes along it: an empty channel is left ([Tracing], [Unwinding]) |
 * | torn | it bursts on the breast; the light spurts out and then drips from a dark rent, which everybody sees |
 * | made | the same current in one's own arms, wound into a clew between the palms ([Imitations]) |
 * | mastered | it runs down the arms once, evenly, and sets into brass behind itself |
 */
object Currents {

    class Flow(val power: String, var ticks: Int, val making: Boolean = false) {
        val colour = Outlet.colour(power)
        internal val outlet = if (making) Outlet.PALM else Outlet.of(power)
        internal val seed = power.hashCode()
        /** How long it takes to be made. */
        internal val wound = ticks
        var age = 0
        /** Of a pathway of which nothing is understood: it is seen less clearly. */
        var foreign = false

        /** How much of it the gaze has followed, 0 → 1; below nought nobody follows it. */
        var read = -1f
        internal var readWas = -1f
        internal var readSince = 0
        /** Whether the gaze is on it now, 0 → 1. */
        internal var lit = 1f
        internal var litWas = 1f
        var knots = 0
        /** Where in the world its knots and the end of what has been followed were drawn last. */
        internal var knotsAt = arrayOfNulls<Vec3>(8)
        internal var headAt: Vec3? = null

        /** The age it was torn at. */
        var torn = -1

        /** How unsteadily it runs, and whether it tangles at the last. */
        var rough = 0f
        var crooked = false
        /** Mastered: it runs over the brass it once left. */
        var brass = false
        /** It is being mastered now: nothing is wound, the brass sets. */
        var sealing = false
        /** It runs to an organ of one's own and is no business of anybody's hands or eyes. */
        var inward = false
        /** The brass of it falls apart, or is drawn back to the heart. */
        var breaks = false
        var withdrawn = false
        /** The body is opened over it, for it never comes out by itself. */
        var cut = false
        /** The age it left the palms at. */
        var released = -1

        /** The side of a beast its heart is on, chosen once. */
        internal var side = -1f

        fun follow(from: Float) { read = from; readWas = from; readSince = age }
        /** It fades away in [over] ticks. */
        fun fade(over: Int = 12) { ticks = minOf(ticks, age + over) }
    }

    internal class Shown(val flow: Flow, val age: Float, val partial: Float, val shade: Boolean = false)

    private val FLOW: RenderStateDataKey<List<Shown>> = RenderStateDataKey.create { "mysteries_above:current" }
    private val flows = HashMap<Int, Flow>()
    /** Apart from the rest: a rent stays while its owner uses power after power. */
    private val rents = HashMap<Int, Flow>()
    private val makings = HashMap<Int, Flow>()

    fun show(body: Int, flow: Flow) { (if (flow.making) makings else flows)[body] = flow }
    fun of(body: Int): Flow? = flows[body]
    fun rentOf(body: Int): Flow? = rents[body]
    internal fun makingOf(body: Int): Flow? = makings[body]

    /** What is being made by those who have no hands to make it in. */
    internal fun wild(act: (LivingEntity, Flow) -> Unit) = makings.forEach { (id, flow) ->
        (Minecraft.getInstance().level?.getEntity(id) as? LivingEntity)?.takeIf(Imitations::handless)?.let { act(it, flow) }
    }

    internal fun sealing(act: (Int, Flow) -> Unit) = makings.forEach { (id, flow) -> if (flow.sealing) act(id, flow) }

    /** What was wound has left the palms of [body]: the arms go dark within [over] ticks. */
    fun release(body: Int, over: Int = 10): Flow? = makings[body]?.also { it.released = it.age; it.ticks = it.age + over }

    /** The current of [power] in [body] bursts, and the rent stays for [ticks]. */
    fun tear(body: Int, power: String, ticks: Int) {
        val flow = flows.remove(body)?.takeIf { it.power == power } ?: Flow(power, 0).also { it.age = STARTED }
        flow.torn = flow.age
        flow.ticks = flow.age + ticks
        rents[body] = flow
    }

    fun clear() = all.forEach { it.clear() }
    fun tick() = all.forEach { map -> map.values.removeIf { step(it); it.age > it.ticks } }
    private val all get() = listOf(flows, rents, makings)

    internal fun step(flow: Flow) {
        flow.age++
        flow.readWas = flow.read
        flow.litWas = flow.lit
    }

    @JvmStatic
    fun extract(entity: LivingEntity, state: LivingEntityRenderState, partial: Float) {
        val here = all.mapNotNull { it[entity.id] }
        state.setData(FLOW, if (here.isEmpty()) null else here.map { Shown(it, it.age + partial, partial) })
        val making = makings[entity.id]
        Unwinding.hold(entity, state, partial)
        Imitations.hold(state, making?.let { held(it, it.age + partial) } ?: 0f, (making?.age ?: 0) + partial)
    }

    /** Hung on a body that is in no world: [shade], one of whom only this is left to see. */
    internal fun put(state: LivingEntityRenderState, flow: Flow, age: Float, partial: Float = 0f, shade: Boolean = false) = state.setData(FLOW, listOf(Shown(flow, age, partial, shade)))

    /** How far the arms are up to wind it. */
    private fun held(flow: Flow, age: Float) = smooth(age / 8f) * if (flow.sealing) 1 - smooth((age - flow.ticks + 9) / 9f) else if (flow.released < 0) 1f else 1 - smooth((age - flow.released) / 7f)

    // ── On the skin ─────────────────────────────────────────────────────────

    /** The current on one [part] of a body, the poses at the part's joint. [thick]: how much wider than drawn, for it is to be seen from afar. */
    private fun vessels(paint: Paint, part: String, skin: Skin, course: Vessels, shown: Shown, thick: Float) {
        val flow = shown.flow
        val age = shown.age
        val torn = if (flow.torn >= 0) age - flow.torn else -1f
        val left = (1 - smooth((age - flow.ticks + 12) / 12f)) * if (flow.released < 0 || torn >= 0) 1f else 1 - smooth((age - flow.released) / 9f)
        val grown = (if (flow.sealing) smooth((age - 5) / 20f) else smooth(age / 18f)) * 1.3f
        /** How far along it is brass. */
        val set = if (flow.sealing) smooth((age - 14) / (SET - 14f)) * 1.3f else 0f
        val pale = blend(flow.colour, 0x7088B8, 0.7f)
        val deep = blend(flow.colour, deep(flow.colour), 0.5f)
        val read = flow.readWas + (flow.read - flow.readWas) * shown.partial
        val lit = flow.litWas + (flow.lit - flow.litWas) * shown.partial
        val clear = if (flow.foreign) 0.6f else 1f
        val paled = if (flow.read >= 0) smooth((age - flow.readSince) / 14f) else 0f
        /** How far the current is gone from there already. */
        fun gone(s: Float) = if (flow.read < 0) 0f else smooth((read - s) * 12 + 0.5f) * paled
        fun known(s: Float) = clear * (1 - 0.25f * paled) * (1 - gone(s))
        if (flow.cut && (part == "body" || part == "wild")) opened(paint, skin, if (part == "wild") course.trunk.first().second.u else skin.w / 2, course.trunk.first().second.v, age, left)
        if (torn < 26) for (vessel in course.all) {
            if (vessel.part != part) continue
            fun metal(s: Float): Int {
                val glint = maxOf(0f, 1 - abs(((s * 0.8f - age * 0.03f) % 1f + 1) % 1f - 0.5f) * 8)
                return blend(blend(0xA8702C, MasteryFrame.BRASS, 0.5f + 0.5f * sin(s * 31)), 0xFFF6D8, glint)
            }
            if (flow.brass) {
                val going = smooth((age - 12) / (flow.ticks - 20f).coerceAtLeast(1f))
                paint.thread(vessel.points.mapIndexed { i, c ->
                    val spot = skin.spot(c.u, c.v, -0.1f)
                    val whole = when {
                        // Bit by bit, and nobody knows which goes next.
                        flow.breaks -> smooth((((vessel.points.size * 7 + i / 2 * 37) % 41) / 41f - going * 1.2f) * 8 + 1)
                        flow.withdrawn -> smooth((1 - going * 1.15f - c.s) * 8)
                        else -> 1f
                    }
                    Bead(spot.at, spot.out, c.wide * thick * 1.7f * left * smooth(age / 6f) * whole, metal(c.s), 0f, MasteryFrame.BRASS)
                }, 1.5f * thick)
                // What is worn is seen by its brass; one beat of light goes through it as it wakes.
                if (flow.inward) {
                    if (!flow.breaks && !flow.withdrawn) paint.thread(vessel.points.map { c ->
                        val spot = skin.spot(c.u, c.v)
                        val beat = smooth(1 - abs(age / 22f - 0.2f - c.s) * 6) * left
                        Bead(spot.at, spot.out, c.wide * thick * 0.8f * beat, blend(flow.colour, WHITE, 0.6f), beat, flow.colour)
                    }, 1.5f * thick)
                    continue
                }
            }
            paint.thread(vessel.points.map { c ->
                // It comes thin and swells; torn, it runs dry from the rent outwards.
                var life = smooth((grown - c.s) * 5) * left
                if (torn >= 0) life *= 1 - smooth((torn - 1 - abs(c.s - Vessels.TEAR) * 22) / 9f)
                val wave = ((c.s * 2.4f - age * 0.05f) % 1f + 1) % 1f
                // A pulse has a steep head and a long tail.
                var heat = if (wave > 0.75f) smooth((1 - wave) * 4) else smooth((wave - 0.25f) * 2)
                val known = known(c.s)
                if (flow.read >= 0) heat = maxOf(heat * known, (1 - abs(read - c.s) * 14) * paled)
                if (vessel.twig) heat *= 0.5f
                // In unpractised arms it wavers.
                val waver = flow.rough * 0.42f
                val spot = skin.spot(c.u + if (waver > 0) waver * sin(c.v * 2.3f + age * 0.9f) else 0f, c.v + if (waver > 0) waver * 0.6f * sin(c.v * 3.1f - age * 1.3f) else 0f)
                val own = blend(pale, blend(deep, flow.colour, 0.4f + 0.6f * heat), known)
                val empty = gone(c.s) * (1 - heat)
                val wide = c.wide * thick * life * (0.55f + 0.2f * known + 0.45f * heat) * (1 - 0.3f * empty)
                val core = blend(blend(own, WHITE, 0.15f * known + 0.8f * heat * heat), HOLLOW, empty)
                val glow = life * (0.25f + 0.25f * known + 0.5f * heat) * (if (vessel.twig) 0.6f else 1f) * (1 - empty)
                val hard = smooth((set - c.s) * 6)
                if (hard <= 0f) Bead(spot.at, spot.out, wide, core, glow, own)
                // White hot where it is just setting.
                else Bead(spot.at, spot.out, Mth.lerp(hard, wide, c.wide * thick * left * 1.35f), blend(blend(core, WHITE, 1 - abs(hard * 2 - 1)), metal(c.s), smooth(hard * 2 - 1)), glow * (1 - 0.8f * hard), blend(own, MasteryFrame.BRASS, hard))
            }, 1.5f * thick)
        }
        if (flow.read >= 0 && torn < 0) for (i in 0 until flow.knots) {
            val (where, k) = course.at(knot(i, flow.knots))
            if (where != part || k.s > grown) continue
            val passed = read - k.s
            val flare = if (passed > -0.005f) 1 - smooth(passed * 7) else 0f
            val spot = skin.spot(k.u, k.v, 0.12f)
            val r = (if (passed > -0.005f) 0.42f + 0.7f * flare else 0.5f + 0.06f * sin(age * 0.3f + k.s * 9)) * left * thick * paled
            paint.disc(spot, r, if (passed > -0.005f) blend(HOLLOW, WHITE, flare) else 0x22304A, if (passed > -0.005f) blend(HOLLOW, flow.colour, 0.25f + 0.75f * flare) else blend(pale, 0xFFFFFF, 0.5f))
            paint.shine(spot, (if (passed > -0.005f) 6f * flare else 1.6f) * left * thick, if (passed > -0.005f) flow.colour else pale, (if (passed > -0.005f) flare else 0.6f) * paled)
        }
        // The light that is followed. Where nobody looks at it it beats, larger: that is where to look.
        if (flow.read >= 0 && torn < 0 && flow.knots > 0 && read < Vessels.END - 0.004f) course.at(read.coerceAtLeast(0f)).let { (where, at) ->
            if (where != part) return@let
            val spot = skin.spot(at.u, at.v, 0.2f)
            val call = (1 - lit) * (0.5f + 0.5f * sin(age * 0.5f))
            val much = left * paled * thick
            paint.disc(spot, (1f + 0.5f * call) * much, WHITE, blend(flow.colour, WHITE, 0.4f))
            paint.shine(spot, (4.5f + 5f * call) * much, flow.colour, 0.9f)
        }
        if ((part == "body" || part == "wild") && !(flow.brass && flow.inward)) heart(paint, skin, course, flow, age, thick, left * (if (torn >= 0) 1 - smooth(torn / 14f) else 1f) * (1 - 0.85f * gone(0.06f)))
        if (torn < 0 && !(flow.brass && flow.inward)) outlet(paint, part, skin, flow, age, left * smooth((grown - Vessels.END) * 5) * known(0.96f) * (1 - smooth((set - Vessels.END) * 5)))
        if (flow.crooked && flow.released < 0 && part.endsWith("arm")) sparks(paint, skin, flow, age)
        if (torn >= 0) course.at(Vessels.TEAR).let { (where, at) -> if (where == part) rent(paint, skin.spot(at.u, at.v + 0.6f, 0.14f), flow, torn, left, thick) }
    }

    /** How far along the [i]-th of [n] knots is. */
    internal fun knot(i: Int, n: Int) = Vessels.END * (i + 1) / n

    /** The breast is cut from the neck down, and the lips of the cut are drawn apart on brass pins: dark inside, and the ribs across it. */
    private fun opened(paint: Paint, skin: Skin, middle: Float, heart: Float, age: Float, left: Float) {
        val (top, foot) = (heart - skin.h * 0.24f).coerceAtLeast(0.4f) to (heart + skin.h * 0.52f).coerceAtMost(skin.h - 0.4f)
        val wide = skin.w * 0.24f * smooth((age - 9) / 11f) * left
        /** The knife goes down first, and only then is it opened. */
        val down = smooth(age / 9f)
        if (down <= 0.02f || left <= 0.02f) return
        val n = 12
        fun lip(i: Int, side: Float, more: Float = 0f, out: Float = -0.1f): Vector3f {
            val t = i / n.toFloat()
            val open = (sin(t * PI.toFloat()).coerceAtLeast(0f).pow(0.6f)) * wide + 0.07f * left + more
            return skin.spot(middle + side * open, top + (foot - top) * down * t, out).at
        }
        val dark = Paint.argb(0x160A0C, 1f)
        for (i in 0 until n) paint.quad(false, lip(i, -1f), dark, lip(i, 1f), dark, lip(i + 1, 1f), dark, lip(i + 1, -1f), dark)
        val bone = Paint.argb(0xCFC3A8, 1f)
        val shade = Paint.argb(0x7E7462, 1f)
        if (wide > 0.3f) for (i in listOf(3, 5, 7, 9)) for (side in Paint.SIDES) {
            // They stop short of the middle, where the light has to be seen.
            fun rib(k: Float, low: Float) = lip(i, side * k, 0f, -0.06f).add(0f, low * 0.6f + 0.5f * k, 0f)
            paint.quad(false, rib(1f, 0f), shade, rib(0.42f, 0f), bone, rib(0.42f, 1f), bone, rib(1f, 1f), shade)
        }
        val plaster = Paint.argb(0xE9E1CF, 1f)
        for (i in 0 until n) for (side in Paint.SIDES) paint.quad(false, lip(i, side, 0f, 0.06f), plaster, lip(i, side, 0.32f, 0.06f), plaster, lip(i + 1, side, 0.32f, 0.06f), plaster, lip(i + 1, side, 0f, 0.06f), plaster)
        val brass = Paint.argb(MasteryFrame.BRASS, 1f)
        val worn = Paint.argb(0x8A5C24, 1f)
        if (age > 14) for (i in listOf(3, 6, 9)) for (side in Paint.SIDES) {
            val pin = smooth((age - 14 - i) / 5f) * 1.5f
            fun at(by: Float, v: Float) = lip(i, side, by, 0.14f).add(0f, v, 0f)
            paint.quad(false, at(-0.15f, -0.24f), brass, at(pin, -0.24f), brass, at(pin, 0.24f), worn, at(-0.15f, 0.24f), worn)
        }
    }

    /** Two beats and a rest, as a heart has it. */
    private fun heart(paint: Paint, skin: Skin, course: Vessels, flow: Flow, age: Float, thick: Float, left: Float) {
        val beat = (age % 22f).let { t -> maxOf(1 - abs(t - 2) / 2.5f, (1 - abs(t - 7) / 2.5f) * 0.6f, 0f) }
        val much = left * smooth(age / 5f)
        if (much <= 0.02f) return
        val at = course.trunk.first().second
        val spot = skin.spot(at.u, at.v, 0.1f)
        paint.disc(spot, (0.72f + 0.22f * beat) * much * thick, WHITE, blend(flow.colour, WHITE, 0.3f + 0.4f * beat))
        paint.shine(spot, (3.4f + 1.6f * beat) * much * thick, flow.colour, 0.65f + 0.35f * beat)
    }

    /** Where the power leaves: it swells there with every pulse that comes. */
    private fun outlet(paint: Paint, part: String, skin: Skin, flow: Flow, age: Float, much: Float) {
        if (much <= 0.03f) return
        val wave = ((0.95f * 2.4f - age * 0.05f) % 1f + 1) % 1f
        val pulse = if (wave > 0.75f) smooth((1 - wave) * 4) else smooth((wave - 0.25f) * 2)
        fun light(u: Float, v: Float, r: Float, core: Float) {
            val spot = skin.spot(u, v, 0.1f)
            if (core > 0) paint.disc(spot, core * much * (0.8f + 0.35f * pulse), WHITE, blend(flow.colour, WHITE, 0.4f + 0.5f * pulse))
            paint.shine(spot, r * (0.7f + 0.5f * pulse), flow.colour, much * (0.45f + 0.5f * pulse))
        }
        when (flow.outlet) {
            Outlet.PALM -> if (part.endsWith("arm") && (flow.making || part == "right_arm")) light(skin.w / 2, 11f, 3.4f, 0f)
            // They are at the front of a head, whichever side it is seen from.
            Outlet.EYES -> if (part == "head" && !skin.behind) for (u in listOf(2f, 6f)) light(u, 4.5f, 3.2f, 0.8f)
            Outlet.THROAT -> if (part == "body") light(4f, 0.8f, 5f, 0f) else if (part == "head" && !skin.behind) light(4f, 6.6f, 3f, 0.6f)
            Outlet.CHEST -> if (part == "body") light(4f, 5f, 8f, 0f)
            Outlet.FEET -> if (part.endsWith("leg")) light(2f, 11.2f, 3.6f, 0f)
            Outlet.WILD -> Unit
        }
    }

    /** It does not run where it should: short forks of light leap off the arms. */
    private fun sparks(paint: Paint, skin: Skin, flow: Flow, age: Float) {
        val much = smooth((age / flow.wound - 0.6f) * 6)
        if (much <= 0f) return
        val beat = (age / 2).toInt()
        val r = RandomSource.create(beat * 31L + flow.seed + (if (skin.box.minX < -2) 7 else 0)).also { it.nextFloat() }
        repeat(3) {
            val at = skin.spot(r.nextFloat() * 16, 2 + r.nextFloat() * 9)
            val way = Vector3f(at.out).fma(r.nextFloat() - 0.5f, at.right).fma(r.nextFloat() - 0.5f, at.down)
            val from = Vector3f(at.at)
            paint.thread((0..4).map { i ->
                if (i > 0) from.fma(0.9f, way).fma((r.nextFloat() - 0.5f) * 1.5f, at.right).fma((r.nextFloat() - 0.5f) * 1.5f, at.down)
                Bead(Vector3f(from), Vector3f(at.right), 0.34f * much * (1 - i / 5f), 0xFFFFFF, 0.8f * much, blend(flow.colour, 0xFFFFFF, 0.4f))
            }, 1.2f)
        }
    }

    /** Where it burst: the light spurts, and then drips from a dark rent, which draws together as its time runs out. */
    private fun rent(paint: Paint, spot: Spot, flow: Flow, since: Float, left: Float, size: Float) {
        val r = RandomSource.create(flow.seed.toLong()).also { it.nextFloat() }
        fun place(x: Float, y: Float, z: Float = 0f) = Vector3f(spot.at).fma(x, spot.right).fma(y, spot.down).fma(z, spot.out)
        val spent = (since / (flow.ticks - flow.torn).coerceAtLeast(1)).coerceIn(0f, 1f)
        val open = smooth(since / 4f) * (1 - smooth((since - 5) / 14f) * 0.35f) * (1 - 0.45f * spent) * left * size
        // A split with sharp ends, light on its lips and dark inside.
        val breath = 0.5f + 0.5f * sin(since * 0.16f)
        val n = 12
        val lips = Paint.SIDES.map { side ->
            (0..n).map { i ->
                val t = i / n.toFloat()
                val wide = sin(t * PI.toFloat()) * open * (0.75f + (if (i % 2 == 0) 0.3f else -0.2f) * r.nextFloat())
                val bend = 0.5f * sin(t * 7f) * open
                place((t - 0.5f) * 5.2f * open + 0.55f * side * wide, (0.5f - t) * 4.4f * open + bend + 0.83f * side * wide)
            }
        }
        val dark = Paint.argb(0x140806, 1f)
        for (i in 0 until n) paint.quad(false, lips[0][i], dark, lips[1][i], dark, lips[1][i + 1], dark, lips[0][i + 1], dark)
        for (lip in lips) paint.thread(lip.mapIndexed { i, at -> Bead(Vector3f(at).fma(0.06f, spot.out), spot.out, 0.24f * open * minOf(1f, minOf(i, n - i) / 2f), blend(flow.colour, WHITE, 0.5f * breath), 0.45f + 0.4f * breath, flow.colour) }, 1.6f * size)
        val spurt = 1 - smooth((since - 4) / 9f)
        if (spurt > 0) {
            paint.shine(spot, 9f * size * spurt * smooth(since / 2f), flow.colour, 1f)
            // Jets, each its own way out of the breast, thinning to a point.
            repeat(9) { k ->
                val a = k * 0.7f + r.nextFloat() * 0.5f
                val way = Vector3f(spot.out).mul(0.55f).fma(cos(a), spot.right).fma(sin(a) * 0.8f, spot.down).normalize()
                val long = (5 + 8 * r.nextFloat()) * size * smooth(since / 4f)
                val start = long * smooth((since - 4) / 8f)
                paint.thread((0..5).map { i -> val t = i / 5f; Bead(Vector3f(spot.at).fma(start + (long - start) * t, way), spot.out, 0.7f * size * spurt * (1 - t), blend(WHITE, flow.colour, t), spurt * (1 - t), flow.colour) }, 1.8f * size)
            }
        }
        // Drops: some thrown out at once, and afterwards one now and then that runs down and falls.
        if (since < 24) repeat(20) {
            val way = Vector3f(spot.out).mul(0.4f + 0.7f * r.nextFloat()).fma((r.nextFloat() - 0.5f) * 1.7f, spot.right).fma(-r.nextFloat() * 0.8f, spot.down)
            val t = since - r.nextFloat() * 3
            if (t > 0 && t < 20) paint.drop(Vector3f(spot.at).fma(t * 0.7f * size, way).fma(0.045f * t * t, spot.down), Vector3f(way).mul(0.7f).fma(0.09f * t, spot.down).normalize(), spot.out, 0.3f * size * (1 - t / 20), flow.colour)
        }
        if (since > 12) repeat(3) { k ->
            val t = (since + k * 13f) % 39f
            if (t < 26) paint.drop(place((-1.4f + k * 1.2f) * size, 0.9f + 0.03f * t + 0.013f * t * t, 0.1f), spot.down, spot.out, 0.3f * size * smooth(t / 5f) * left * (1 - smooth((t - 18) / 8f)), flow.colour)
        }
    }

    // ── What is wound of it ─────────────────────────────────────────────────

    /**
     * The current wound up like yarn, [r] pixels large, its middle at [middle], as [eye] sees it. [loose], 0 → 1, is how far it
     * has come undone, and [lumpy] how unevenly it was wound. [gloom]: how a dark one glows; it has no white in it.
     */
    internal fun clew(paint: Paint, middle: Vector3f, eye: Vector3f, colour: Int, r: Float, age: Float, loose: Float = 0f, lumpy: Float = 0f, gloom: Int? = null) {
        if (r <= 0.05f || loose >= 1f) return
        val turn = age * 0.13f
        // Whatever is laid on as light a pack makes white.
        val dim = if (gloom != null && ShaderPacks.inUse) 0.15f else 1f
        // A closed winding: it goes round one way eight times while it goes round the other way three.
        paint.thread((0..220).map { i ->
            val t = i / 220f * 2 * PI.toFloat()
            val (a, b) = t * 8 + turn to t * 3 + turn * 0.6f
            val from = Vector3f(cos(a) * sin(b), cos(b), sin(a) * sin(b))
            val heat = maxOf(0f, 1 - abs(((i / 220f * 3 - age * 0.05f) % 1f + 1) % 1f - 0.5f) * 4)
            val far = r * (1 + loose * (0.8f + 0.5f * sin(i * 0.37f)) + lumpy * 0.45f * sin(b * 5 + age * 0.8f) * sin(a * 0.5f))
            Bead(Vector3f(middle).fma(far, from), from, 0.12f * r * (1 - loose), blend(blend(colour, deep(colour), 0.4f), gloom ?: WHITE, if (gloom == null) 0.2f + 0.8f * heat else 0.7f * heat), (0.35f + 0.4f * heat) * (1 - loose) * dim, gloom ?: colour)
        }, 0.32f * r, gloom == null)
        val right = Vector3f(0f, 1f, 0f).cross(eye).normalize()
        paint.shine(Spot(Vector3f(middle).fma(r, eye), right, Vector3f(right).cross(eye), eye), 3.2f * r, gloom ?: colour, 0.7f * (1 - loose) * dim)
    }

    /** The clew between two palms, and the threads it is wound from. */
    internal fun winding(paint: Paint, flow: Flow, age: Float, palms: List<Vector3f>, middle: Vector3f, eye: Vector3f, size: Float) {
        if (flow.released >= 0 || flow.torn >= 0 || flow.sealing) return
        val much = smooth((age - 8) / (flow.wound * 0.72f - 8).coerceAtLeast(8f))
        if (much <= 0.02f) return
        val tangled = if (flow.crooked) smooth((age / flow.wound - 0.6f) * 6) else 0f
        clew(paint, middle, eye, flow.colour, 2.5f * size * much, age, 0f, maxOf(flow.rough * 0.35f, tangled))
        for ((side, palm) in palms.withIndex()) for (n in -1..1) paint.thread((0..12).map { i ->
            val t = i / 12f
            val at = Vector3f(palm).add(0f, n * 0.7f * size, 0f).lerp(middle, t).add(0f, sin(t * PI.toFloat()) * (n * 0.9f - 0.5f + 0.3f * sin(age * 0.3f + n + side)) * size, 0f)
            val heat = maxOf(0f, 1 - abs(((t - age * 0.09f + n * 0.3f) % 1f + 1) % 1f - 0.5f) * 4)
            Bead(at, eye, 0.34f * size * smooth((much * 1.6f - t) * 4), blend(flow.colour, WHITE, heat), 0.5f + 0.4f * heat, flow.colour)
        }, size)
    }

    // ── Whoever carries it ──────────────────────────────────────────────────

    class Layer<S : LivingEntityRenderState, M : EntityModel<in S>>(private val renderer: LivingEntityRenderer<*, S, M>) :
        RenderLayer<S, M>(renderer as RenderLayerParent<S, M>) {

        override fun submit(pose: PoseStack, collector: SubmitNodeCollector, light: Int, state: S, yRot: Float, xRot: Float) {
            val all = state.getData(FLOW) ?: return
            if (ShaderPacks.shadowPass) return
            if (state.isInvisible && all.none { it.shade }) return
            val model = parentModel as? HumanoidModel<*>
            val away = pose.last().pose().transformPosition(Vector3f()).length()
            val thick = (1 + (away - 5) * 0.07f).coerceIn(1f, 2.6f)
            if (model == null) return beast(pose, collector, all, thick)
            // The body goes dim, as if one looked through it.
            val dim = DIM * all.maxOf {
                (if (it.flow.torn >= 0) 1 - smooth((it.age - it.flow.torn - 8) / 16f) else 1f) * smooth(it.age / 8f) *
                    (1 - smooth((it.age - it.flow.ticks + 12) / 12f)) * if (it.flow.released < 0 || it.flow.torn >= 0) 1f else 1 - smooth((it.age - it.flow.released) / 9f)
            }
            if (dim > 0.02f) BodyPaint.texture(renderer.getTextureLocation(state), false, BodyPaint.Look.SHAPE)?.let {
                collector.order(1).submitModel(parentModel, state, pose, RenderTypes.entityTranslucent(it), light, OverlayTexture.NO_OVERLAY, (dim * 255).toInt() shl 24 or 0x070B1C, null, 0, null)
            }
            val worn = state as? HumanoidRenderState
            val plate = worn?.chestEquipment?.isEmpty == false
            val greaves = worn?.let { !it.legsEquipment.isEmpty || !it.feetEquipment.isEmpty } == true
            val arm = box(model.rightArm).let { (it.maxX - it.minX).toInt() }
            // Seen from behind, it runs down the back.
            val behind = at(pose, model.body) { p -> p.transformDirection(Vector3f(0f, 0f, -1f)).dot(p.transformPosition(Vector3f(0f, 0.4f, 0f))) > 0 }
            for (shown in all) {
                val flow = shown.flow
                val course = Vessels.of(flow.seed, flow.outlet, arm)
                for ((name, part) in listOf("head" to model.head, "body" to model.body, "right_arm" to model.rightArm, "left_arm" to model.leftArm, "right_leg" to model.rightLeg, "left_leg" to model.leftLeg)) {
                    val paint = Paint()
                    val skin = Skin(box(part), when (name) {
                        "head" -> 0.65f
                        "right_leg", "left_leg" -> if (greaves) 1.15f else 0.4f
                        else -> if (plate) 1.2f else 0.42f
                    }, behind)
                    if (name == "left_arm" && flow.making) mirrored(paint, skin, course, shown, thick) else vessels(paint, name, skin, course, shown, thick)
                    pose.pushPose()
                    part.translateAndRotate(pose)
                    paint.submit(pose, collector)
                    mark(flow, course, name, skin, pose.last().pose())
                    pose.popPose()
                }
                if (flow.making) Paint().let { winding(it, flow, shown.age, listOf(Vector3f(-4.4f, 6.6f, -9.4f), Vector3f(4.4f, 6.6f, -9.4f)), Vector3f(0f, 6.2f, -11.5f), Vector3f(0f, 0f, -1f), 1f); it.submit(pose, collector) }
            }
        }

        /** Whatever has neither breast nor arms carries it round the largest part of it. */
        private fun beast(pose: PoseStack, collector: SubmitNodeCollector, all: List<Shown>, thick: Float) {
            var largest = 0f
            var found: Pair<ModelPart.Cube, Matrix4f>? = null
            parentModel.root().visit(pose) { at, path, _, cube ->
                // A creeper's head is larger than the rest of it.
                val size = (if ("body" in path) 4 else 1) * (cube.maxX - cube.minX) * (cube.maxY - cube.minY) * (cube.maxZ - cube.minZ)
                if (size > largest) { largest = size; found = cube to Matrix4f(at.pose()) }
            }
            val (cube, where) = found ?: return
            val skin = Skin(cube, 0.6f)
            if (minOf(skin.w, skin.h, skin.d) < 1f) return
            val own = PoseStack()
            own.last().pose().set(where)
            for (shown in all) {
                if (shown.flow.side < 0) shown.flow.side = facing(skin, where)
                val course = Vessels.wild(shown.flow.seed, skin.w, skin.h, skin.d, shown.flow.side)
                val paint = Paint()
                vessels(paint, "wild", skin, course, shown, thick * (minOf(skin.w, skin.h, skin.d) / 7).coerceIn(0.7f, 4f))
                paint.submit(own, collector)
                mark(shown.flow, course, "wild", skin, where)
            }
        }
    }

    /** The middle, along the unrolled sides, of whichever side of [skin] is towards the eye. */
    private fun facing(skin: Skin, pose: Matrix4f): Float = listOf(skin.w / 2, skin.w + skin.d / 2, skin.w * 1.5f + skin.d, skin.w * 2 + skin.d * 1.5f).minBy { u ->
        val spot = skin.spot(u, skin.h / 2)
        pose.transformDirection(Vector3f(spot.out)).normalize().dot(pose.transformPosition(Vector3f(spot.at).div(16f)).normalize())
    }

    /** Keeps where the knots and the head of what is followed are, for the gaze to be told by. */
    private fun mark(flow: Flow, course: Vessels, part: String, skin: Skin, pose: Matrix4f) {
        if (flow.knots == 0) return
        val camera = Minecraft.getInstance().gameRenderer.mainCamera().position()
        fun world(at: Vessels.Point) = pose.transformPosition(skin.spot(at.u, at.v).at.div(16f)).let { camera.add(it.x.toDouble(), it.y.toDouble(), it.z.toDouble()) }
        course.at(flow.read.coerceAtLeast(0f)).let { (where, at) -> if (where == part) flow.headAt = world(at) }
        for (i in 0 until flow.knots) course.at(knot(i, flow.knots)).let { (where, at) -> if (where == part) flow.knotsAt[i] = world(at) }
    }

    private inline fun <T> at(pose: PoseStack, part: ModelPart, act: (Matrix4f) -> T): T {
        pose.pushPose()
        part.translateAndRotate(pose)
        return act(pose.last().pose()).also { pose.popPose() }
    }

    /** The left arm carries what the right one does, the other way about. */
    private fun mirrored(paint: Paint, skin: Skin, course: Vessels, shown: Shown, thick: Float) {
        val own = Paint()
        vessels(own, "right_arm", skin, course, shown, thick)
        paint.add(own, Matrix4f().translate((skin.box.minX + skin.box.maxX) / 16, 0f, 0f).scale(-1f, 1f, 1f))
    }

    private fun box(part: ModelPart) = part.getRandomCube(RandomSource.create(0))

    // ── One's own eyes ──────────────────────────────────────────────────────

    /** Both of one's own hands come up before the eyes and wind it, whatever they held. `false`: they do no such thing now. */
    @JvmStatic
    fun hands(partial: Float, poses: PoseStack, collector: SubmitNodeCollector, player: LocalPlayer, light: Int): Boolean {
        val flow = makings[player.id] ?: return false
        val age = flow.age + partial
        val much = held(flow, age)
        if (much <= 0.01f) return false
        val renderer = Minecraft.getInstance().entityRenderDispatcher.getPlayerRenderer(player)
        val model = renderer.model
        val texture = player.skin.body().texturePath()
        val shown = Shown(flow, age, partial)
        val back = Matrix4f(poses.last().pose()).invert()
        val palms = ArrayList<Vector3f>()
        for ((side, part) in listOf(1f to model.rightArm, -1f to model.leftArm)) {
            val busy = 0.012f * sin(age * 0.35f + side)
            poses.pushPose()
            poses.translate(side * 0.02f, 0.17f - 0.75f * (1 - much) + busy, -0.86f)
            // As vanilla holds a map up, only the palms nearer to each other.
            poses.mulPose(Axis.YP.rotationDegrees(182f))
            poses.mulPose(Axis.XP.rotationDegrees(45f))
            poses.mulPose(Axis.ZP.rotationDegrees(side * -41f))
            poses.translate(side * 0.3f, -1.1f, 0.45f)
            if (side > 0) renderer.renderRightHand(poses, collector, light, texture, player.isModelPartShown(PlayerModelPart.RIGHT_SLEEVE))
            else renderer.renderLeftHand(poses, collector, light, texture, player.isModelPartShown(PlayerModelPart.LEFT_SLEEVE))
            part.translateAndRotate(poses)
            val skin = Skin(box(part), 0.42f)
            val arm = skin.w.toInt()
            val paint = Paint()
            val course = Vessels.of(flow.seed, Outlet.PALM, arm)
            if (side > 0) vessels(paint, "right_arm", skin, course, shown, NEAR) else mirrored(paint, skin, course, shown, NEAR)
            paint.submit(poses, collector)
            palms += back.transformPosition(poses.last().pose().transformPosition(Vector3f((skin.box.minX + skin.box.maxX) / 32, skin.box.maxY / 16, 0f))).mul(16f)
            poses.popPose()
        }
        val middle = Vector3f(palms[0]).lerp(palms[1], 0.5f).add(0f, 1.2f, -1.5f)
        val paint = Paint()
        winding(paint, flow, age, palms, middle, Vector3f(middle).negate().normalize(), 0.55f)
        paint.submit(poses, collector)
        return true
    }

    /** One's own breast as one looks down on it: the light spurts up from under the eyes, and at the last drips again. One is told, not hindered. */
    fun submit(context: LevelRenderContext) {
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        if (mc.options.cameraType != CameraType.FIRST_PERSON) return
        val partial = mc.deltaTracker.getGameTimeDeltaPartialTick(false)
        flows[player.id]?.takeIf { it.knots == 0 && !it.inward }?.let { followed(context, it, it.age + partial) }
        val flow = (rents[player.id] ?: makings[player.id])?.takeIf { it.torn >= 0 } ?: return
        val age = flow.age + partial
        val there = maxOf(1 - smooth((age - flow.torn - 40) / 14f), smooth((age - flow.ticks + 46) / 12f) * (1 - smooth((age - flow.ticks + 10) / 10f)))
        if (there <= 0.02f) return
        val poses = context.poseStack()
        poses.pushPose()
        poses.mulPose(context.levelState().cameraRenderState.orientation)
        poses.translate(0f, -0.62f - 0.12f * (1 - there), -0.85f)
        val paint = Paint()
        rent(paint, Spot(Vector3f(), Vector3f(1f, 0f, 0f), Vector3f(0f, -0.5f, 0.86f), Vector3f(0f, 0.86f, 0.5f)), flow, age - flow.torn, there, 0.8f)
        paint.submit(poses, context.submitNodeCollector())
        poses.popPose()
    }

    /** Somebody follows one's own current with their eyes: it is drawn together under one's breast, tighter and tighter, till it is torn. */
    private fun followed(context: LevelRenderContext, flow: Flow, age: Float) {
        val there = smooth(age / 8f) * (1 - smooth((age - FOLLOWED) / 8f))
        if (there <= 0.02f) return
        val tight = (age / FOLLOWED).coerceAtMost(1f)
        val poses = context.poseStack()
        poses.pushPose()
        poses.mulPose(context.levelState().cameraRenderState.orientation)
        poses.translate(0f, -0.4f - 0.2f * (1 - there), -0.85f)
        val paint = Paint()
        winding(paint, flow, 8 + (flow.wound * 0.72f - 8) * tight * there + age * 0.001f, listOf(Vector3f(-7f, -5f, 0f), Vector3f(7f, -5f, 0f)), Vector3f(0.12f * tight * sin(age * 2.3f), 0f, 0f), Vector3f(0f, 0f, 1f), 0.5f)
        paint.submit(poses, context.submitNodeCollector())
        poses.popPose()
    }

    /** How long the hands are up while a power is being mastered, and when all of the brass is there. */
    internal const val SEALS = 80
    internal const val SET = 36
    /** As long as a creature takes over it. */
    private const val FOLLOWED = 40
    private const val DIM = 0.62f
    /** Where a current has been drawn out. */
    private const val HOLLOW = 0x080C16
    /** Right before the eyes a vessel is a hair. */
    private const val NEAR = 0.5f
    /** One nobody saw coming bursts at once, and so is on its way already. */
    private const val STARTED = 14
}
