package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.vertex.PoseStack
import me.vangoo.domain.PathwayBranding
import me.vangoo.mysteries.pathways.whitetower.abilities.Imitation
import net.minecraft.client.model.geom.ModelPart
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.util.LightCoordsUtil.FULL_BRIGHT
import net.minecraft.util.RandomSource
import org.joml.Matrix4f
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

/** Where a power leaves the body, and so where its current runs to. */
enum class Outlet {
    PALM, EYES, THROAT, CHEST, FEET,

    /** Anything not built like a person: it winds round the largest part of it. */
    WILD;

    companion object {
        /** Whatever is not named here leaves by the hand. */
        val NAMED: Map<String, Outlet> = mapOf(
            EYES to "death_eye_of_death death_spirit_vision sun_night_vision visionary_scan_gaze visionary_intent_reader visionary_awe visionary_battle_hypnotism " +
                "visionary_surge_of_insanity visionary_telepathy visionary_guidance visionary_alteration visionary_good_memory justiciar_psychic_piercing " +
                "error_thought_misdirection error_mental_disruption error_theft_of_heavenly_secrets error_decryption door_decrypt_patterns tyrant_eavesdrop tyrant_sea_memory " +
                "death_death_sight death_spirit_perception death_spirit_world_knowledge sun_evil_detection justiciar_arbiters_gaze error_observation visionary_sharp_vision fool_thread_sight",
            THROAT to "sun_singing sun_holy_oath sun_notarization tyrant_singing tyrant_sea_tongue tyrant_thunder_voice justiciar_authority justiciar_verdict " +
                "justiciar_power_prohibition death_language_of_the_dead death_voice_of_the_dead death_spirit_channeling error_eloquence error_swindler_charm visionary_appeasement fool_aquatic_breath",
            CHEST to "sun_halo sun_blessing sun_sunshine sun_daytime death_resurrection death_internal_underworld death_corpse_guise tyrant_wrath tyrant_water_film " +
                "fool_damage_transfer fool_paper_substitution visionary_psychological_invisibility visionary_dream_traversal justiciar_area_of_jurisdiction " +
                "tyrant_storm_heart tyrant_illusory_scales tyrant_abyssal_dominion visionary_dragon_scale death_cadaveric_resilience death_gloomy_presence sun_resistance_to_horror " +
                "error_mental_fortitude fool_danger_intuition door_spiritual_intuition justiciar_intuition",
            FEET to "door_blink door_escape_trick fool_flame_jump tyrant_sea_lunge tyrant_wind_sprint tyrant_wind_flight tyrant_slick_water death_gatekeeper_step fool_agility tyrant_stance",
        ).flatMap { (outlet, powers) -> powers.split(" ").map { it to outlet } }.toMap()

        fun of(power: String): Outlet = NAMED[power] ?: PALM

        private val colours = HashMap<String, Int>()

        /** The colour of the pathway [power] is of, as a light has it: full, and nothing grey in it. */
        fun colour(power: String): Int = colours.getOrPut(power) {
            val pathway = Imitation.pathwayOf(power)?.name
            // The Sun's own is a lemon; its light is gold.
            if (pathway == "Sun") return@getOrPut 0xFFB52E
            val rgb = PathwayBranding.liquidOf(pathway).packed
            val top = maxOf(rgb shr 16 and 255, rgb shr 8 and 255, rgb and 255).coerceAtLeast(1).toFloat()
            fun full(c: Int) = (255 * (c / top).pow(1.8f)).toInt()
            full(rgb shr 16 and 255) shl 16 or (full(rgb shr 8 and 255) shl 8) or full(rgb and 255)
        }
    }
}

/** The course of a power through a body: the vessels its light runs in, each power its own. */
internal class Vessels private constructor(val all: List<Vessel>, val trunk: List<Pair<String, Point>>) {

    /** A place on a part's sides unrolled from the front edge at the body's right, in pixels; [s] is how far from the heart, 0 → 1. */
    class Point(val u: Float, val v: Float, val s: Float, val wide: Float)

    /** A vessel on one part of the body; [twig]: it leads nowhere and only pales. */
    class Vessel(val part: String, val points: List<Point>, val twig: Boolean)

    /** The place of the trunk [s] of the way along. */
    fun at(s: Float): Pair<String, Point> = trunk.minBy { abs(it.second.s - s) }

    private class Grower(seed: Int, val scale: Float = 1f) {
        val r: RandomSource = RandomSource.create(seed * 7919L).also { it.nextFloat() }
        val out = ArrayList<Vessel>()

        /** A smooth line through [stops], from [wide] to [thin] pixels across. */
        fun vessel(part: String, stops: List<Pair<Float, Float>>, from: Float, to: Float, wide: Float, thin: Float, twig: Boolean = false): List<Point> {
            val points = ArrayList<Point>()
            fun at(i: Int) = stops[i.coerceIn(0, stops.lastIndex)]
            for (i in 0 until stops.lastIndex) {
                val n = (hypot(at(i + 1).first - at(i).first, at(i + 1).second - at(i).second) * 3 / scale).toInt().coerceIn(3, 24)
                for (k in (if (i == 0) 0 else 1)..n) {
                    val t = k / n.toFloat()
                    fun c(f: (Pair<Float, Float>) -> Float): Float {
                        val (a, b, d, e) = listOf(f(at(i - 1)), f(at(i)), f(at(i + 1)), f(at(i + 2)))
                        return 0.5f * (2 * b + (d - a) * t + (2 * a - 5 * b + 4 * d - e) * t * t + (3 * b - a - 3 * d + e) * t * t * t)
                    }
                    val all = (i + t) / stops.lastIndex
                    points += Point(c { it.first }, c { it.second }, from + (to - from) * all, wide + (thin - wide) * all)
                }
            }
            out += Vessel(part, points, twig)
            return points
        }

        /** Branches off [along], each leaving it at a sharp angle the way it runs, and branching once more. */
        fun branches(part: String, along: List<Point>, count: Int, long: Float, deep: Int = 1) {
            for (i in 0 until count) {
                val n = ((i + 0.6f) / count * (along.size - 2)).toInt() + 1
                val (p, q) = along[n - 1] to along[n]
                val side = if ((i + deep) % 2 == 0) 1f else -1f
                var way = atan2(q.v - p.v, q.u - p.u) + side * (0.55f + 0.5f * r.nextFloat())
                val step = long * scale * (0.7f + 0.6f * r.nextFloat()) / 3
                var at = q.u to q.v
                val stops = arrayListOf(at)
                repeat(3) { at = at.first + cos(way) * step to at.second + sin(way) * step; stops += at; way += side * (r.nextFloat() - 0.35f) * 0.9f }
                val twig = vessel(part, stops, q.s, q.s + 0.13f, q.wide * 0.6f, 0.08f, true)
                if (deep > 0) branches(part, twig, 1, long * 0.5f, deep - 1)
            }
        }

        /** [stops], those between the ends a little out of their places: no two powers run alike. */
        fun own(stops: List<Pair<Float, Float>>, by: Float = 1f) = stops.mapIndexed { i, it -> if (i == 0 || i == stops.lastIndex) it else it.first + (r.nextFloat() - 0.5f) * by to it.second + (r.nextFloat() - 0.5f) * by }

        fun grown(vararg trunk: Pair<String, List<Point>>) = Vessels(out, trunk.flatMap { (part, points) -> points.map { part to it } })
    }

    companion object {
        /** The knots lie on the way so far; beyond is only what the light spills out by. */
        const val END = 0.86f
        /** How far from the heart it is torn. */
        const val TEAR = 0.12f
        private val HEART = 5.4f to 3.6f

        private val known = HashMap<List<Int>, Vessels>()

        /** [arm]: how wide an arm is, for there are slim ones. */
        fun of(seed: Int, outlet: Outlet, arm: Int): Vessels = known.getOrPut(listOf(seed, outlet.ordinal, arm)) {
            val g = Grower(seed)
            when (outlet) {
                Outlet.EYES -> eyes(g)
                Outlet.THROAT -> throat(g)
                Outlet.CHEST -> chest(g)
                Outlet.FEET -> feet(g)
                else -> palm(g, arm)
            }
        }

        /** What the heart sends elsewhere dies away. */
        private fun Grower.lost(vararg ways: List<Pair<Float, Float>>) {
            for (way in ways) branches("body", vessel("body", own(listOf(HEART) + way), 0f, 0.36f, 0.5f, 0.1f, true), 2, 2.2f, 0)
        }

        private val UP = listOf(5f to 2f, 4.2f to 1f, 4.1f to 0f)
        private val DOWN = listOf(6.1f to 5.2f, 5.4f to 7.2f, 6f to 9f, 5.6f to 11.4f)
        private val ACROSS = listOf(4.2f to 5.2f, 3.1f to 6.8f, 3f to 9f)
        private val LEFT = listOf(6.8f to 3f, 8.2f to 1.8f, 10f to 2.4f)
        private val RIGHT = listOf(4.1f to 2.5f, 2.4f to 2.7f, 1f to 1.9f, -1.6f to 2.4f)

        private fun palm(g: Grower, arm: Int): Vessels {
            val chest = g.vessel("body", g.own(listOf(HEART, 4.1f to 2.5f, 2.4f to 2.7f, 1f to 1.7f, 0f to 1.5f)), 0f, 0.3f, 0.7f, 0.62f)
            g.branches("body", chest, 3, 3.2f)
            // One strand winds down the front of the arm, another goes once round it, and they meet at the wrist.
            val round = (arm + 4) * 2f
            val front = arm / 2f
            val strands = listOf(
                g.vessel("right_arm", g.own(listOf(arm - 0.1f to 1.5f, front + 0.4f to 2.3f, front - 0.9f to 4f, front + 0.7f to 5.8f, front - 0.6f to 7.6f, front to 9.3f), 0.7f), 0.3f, END, 0.62f, 0.52f),
                g.vessel("right_arm", (0..7).map { i -> val t = i / 7f; (arm + (front - arm + round) * t) to 1.5f + 7.8f * t }, 0.3f, END, 0.5f, 0.45f),
            )
            for (strand in strands) g.branches("right_arm", strand, 4, 2.4f)
            for (i in 0 until 6) {
                val u = front + (i - 2.5f) * round / 6
                g.vessel("right_arm", listOf(front + (i - 2.5f) * 0.7f to 9.2f, u * 0.6f + front * 0.4f to 10f, u to 11f, u to 12f), 0.84f, 0.98f, 0.42f, 0.3f)
            }
            g.lost(UP, DOWN, ACROSS, LEFT)
            return g.grown("body" to chest, "right_arm" to strands[0])
        }

        private fun eyes(g: Grower): Vessels {
            val neck = g.vessel("body", g.own(listOf(HEART, 4.4f to 5f, 2.9f to 4f, 3.2f to 2f, 4f to 1f, 4f to 0f)), 0f, 0.46f, 0.7f, 0.6f)
            g.branches("body", neck, 4, 3f)
            // Up past the corners of the mouth, never across the face: there it would be a grin.
            val sides = listOf(1f, -1f).map { side ->
                fun x(from: Float) = 4 - side * from
                val up = g.vessel("head", listOf(x(1f) to 8f, x(3.2f) to 7.3f, x(3.7f) to 6f, x(3.1f) to 5f, x(2f) to 4.5f), 0.46f, END, 0.5f, 0.42f)
                for ((far, high) in listOf(4.6f to 3.6f, 3.6f to 1.6f, 1.7f to 1.4f)) g.vessel("head", g.own(listOf(x(2.2f) to 4f, x((2.2f + far) / 2 + 0.3f) to (4f + high) / 2, x(far) to high, x(far + 0.6f) to high - 1.4f), 0.5f), 0.84f, 0.98f, 0.3f, 0.06f, true)
                up
            }
            g.lost(DOWN, ACROSS, LEFT, RIGHT)
            return g.grown("body" to neck, "head" to sides[0])
        }

        private fun throat(g: Grower): Vessels {
            val way = g.vessel("body", g.own(listOf(HEART, 4.9f to 5.6f, 3.2f to 6.2f, 3.5f to 4.6f, 2.3f to 3.5f, 3.7f to 2.4f, 3.2f to 1.2f, 4f to 0f), 0.6f), 0f, END, 0.72f, 0.66f)
            g.branches("body", way, 5, 2.8f)
            // From both shoulders and the nape it is all drawn up into the neck, and goes on to the lips.
            for (from in listOf(0.3f to 3.4f, 1.3f to 1.9f, 6.9f to 2.2f, 8.4f to 3.2f, 14f to 3f, 16.5f to 2.2f, 19f to 3.2f)) {
                val neck = if (from.first < 10) 4 + (from.first - 4) * 0.22f else 16 + (from.first - 16) * 0.3f
                g.vessel("body", g.own(listOf(from, (from.first * 2 + neck) / 3 to from.second * 0.8f, (from.first + neck * 2) / 3 to from.second * 0.35f, neck to 0f), 0.5f), 0.74f, 0.96f, 0.1f, 0.5f).let { g.branches("body", it, 2, 1.4f, 0) }
            }
            for (x in listOf(3.2f, 4.8f)) g.vessel("head", listOf(x to 8f, 4 + (x - 4) * 0.6f to 7.4f, 4 + (x - 4) * 0.4f to 6.7f), 0.88f, 0.98f, 0.36f, 0.2f)
            g.lost(DOWN, LEFT, RIGHT)
            return g.grown("body" to way)
        }

        private fun chest(g: Grower): Vessels {
            // This way and that down the breast, and from there over the whole of the body.
            val way = g.vessel("body", g.own(listOf(HEART, 3.7f to 2.5f, 1.7f to 3.4f, 2.3f to 5.2f, 4.5f to 5.5f, 6.5f to 6.9f, 5.3f to 8.5f, 3f to 8.1f, 1.9f to 9.8f), 1f), 0f, END, 0.75f, 0.6f)
            g.branches("body", way, 9, 3f)
            g.lost(UP, LEFT, RIGHT, listOf(7f to 4.6f, 8.4f to 6.4f, 7.6f to 9f, 8.6f to 11f), listOf(8.6f to 3f, 12.6f to 2.6f, 15f to 4.4f, 17f to 7f))
            for (i in 0 until 6) g.vessel("body", g.own(listOf(1.9f to 9.6f, 1.9f + (i - 1.5f) * 1.6f to 10.2f, 1.4f + (i - 1f) * 2.4f to 11.2f, 1.6f + (i - 1f) * 2.6f to 12f)), 0.84f, 0.98f, 0.4f, 0.2f)
            for (part in listOf("right_arm", "left_arm")) g.vessel(part, g.own(listOf(2f to 0f, 2.6f to 2f, 1.4f to 4f, 2f to 6.6f)), 0.8f, 0.98f, 0.5f, 0.06f).let { g.branches(part, it, 3, 2f) }
            for (part in listOf("right_leg", "left_leg")) g.vessel(part, g.own(listOf(2f to 0f, 1.4f to 2f, 2.6f to 4f, 2f to 6f)), 0.86f, 0.99f, 0.45f, 0.06f).let { g.branches(part, it, 2, 2f) }
            return g.grown("body" to way)
        }

        private fun feet(g: Grower): Vessels {
            val belly = g.vessel("body", g.own(listOf(HEART, 4.4f to 5.4f, 3.4f to 7.6f, 2.6f to 9.6f, 2.2f to 12f)), 0f, 0.4f, 0.72f, 0.62f)
            val other = g.vessel("body", g.own(listOf(HEART, 5.2f to 6.4f, 6f to 9f, 5.8f to 12f)), 0f, 0.4f, 0.62f, 0.55f)
            g.branches("body", belly, 4, 2.6f)
            g.branches("body", other, 3, 2.4f)
            val legs = listOf("right_leg", "left_leg").map { part ->
                val down = g.vessel(part, g.own(listOf(2f to 0f, 2.8f to 2.6f, 1.3f to 5.2f, 2.7f to 7.6f, 2f to 9.8f)), 0.4f, END, 0.62f, 0.52f)
                g.branches(part, down, 5, 2.2f)
                for (i in 0 until 6) { val u = 2 + (i - 2.5f) * 16 / 6; g.vessel(part, listOf(2 + (i - 2.5f) * 0.6f to 9.7f, u * 0.6f + 0.8f to 10.6f, u to 11.4f, u to 12f), 0.84f, 0.98f, 0.42f, 0.3f) }
                down
            }
            g.lost(UP, LEFT, RIGHT)
            return g.grown("body" to belly, "right_leg" to legs[0])
        }

        /** Round a box of [w] by [h] by [d] pixels, the heart on the side that [side] is the middle of. */
        fun wild(seed: Int, w: Float, h: Float, d: Float, side: Float): Vessels = known.getOrPut(listOf(seed, -1, w.toInt(), h.toInt(), d.toInt(), side.toInt())) {
            val scale = (minOf(w, h, d) / 6).coerceIn(0.5f, 5f)
            val g = Grower(seed, scale)
            val round = 2 * (w + d)
            fun way(turns: Float, from: Float, to: Float) = g.own((0..8).map { i -> val t = i / 8f; side + round * turns * t to h * (0.4f + (from - 0.4f) * smooth(t * 3) + (to - from) * t + 0.12f * sin(t * 9f)) }, scale)
            val trunk = g.vessel("wild", way(0.42f, 0.35f, 0.7f), 0f, END, 0.8f, 0.6f)
            g.branches("wild", trunk, 7, 3f)
            for ((turns, to) in listOf(-0.45f to 0.3f, 0.4f to 0.1f, -0.4f to 0.9f)) g.branches("wild", g.vessel("wild", way(turns, 0.5f, to), 0f, 0.98f, 0.62f, 0.15f), 5, 2.8f)
            g.grown("wild" to trunk)
        }
    }
}

/** A place on the skin, and which ways the skin lies there. */
internal class Spot(val at: Vector3f, val right: Vector3f, val down: Vector3f, val out: Vector3f)

/** One part of a body as vessels are laid on it: [off] pixels over the skin, and [behind], the front of it painted on the back. */
internal class Skin(val box: ModelPart.Cube, val off: Float, val behind: Boolean = false) {
    val w = box.maxX - box.minX
    val h = box.maxY - box.minY
    val d = box.maxZ - box.minZ

    fun spot(u0: Float, v: Float, more: Float = 0f): Spot {
        val off = off + more
        val round = 2 * (w + d)
        val u = (((if (behind) 2 * w + d - u0 else u0) % round) + round) % round
        val y = (box.minY + v).coerceIn(box.minY - off, box.maxY + off)
        val down = Vector3f(0f, 1f, 0f)
        return when {
            u < w -> Spot(Vector3f(box.minX + u, y, box.minZ - off), Vector3f(1f, 0f, 0f), down, Vector3f(0f, 0f, -1f))
            u < w + d -> Spot(Vector3f(box.maxX + off, y, box.minZ + u - w), Vector3f(0f, 0f, 1f), down, Vector3f(1f, 0f, 0f))
            u < 2 * w + d -> Spot(Vector3f(box.maxX - (u - w - d), y, box.maxZ + off), Vector3f(-1f, 0f, 0f), down, Vector3f(0f, 0f, 1f))
            else -> Spot(Vector3f(box.minX - off, y, box.maxZ - (u - 2 * w - d)), Vector3f(0f, 0f, -1f), down, Vector3f(-1f, 0f, 0f))
        }
    }
}

/** A stretch of a vessel: a bright thread with light fading away on both sides of it. */
internal class Bead(val at: Vector3f, val out: Vector3f, val wide: Float, val rgb: Int, val glow: Float, val glowing: Int)

/** Quads of plain colour, a colour to a corner, in pixels: solid ones keep it by day, those of light add theirs to what is behind. */
internal class Paint {
    private class Quad(val p: Array<Vector3f>, val argb: IntArray)

    private val solid = ArrayList<Quad>()
    private val light = ArrayList<Quad>()

    fun quad(lit: Boolean, a: Vector3f, ca: Int, b: Vector3f, cb: Int, c: Vector3f, cc: Int, d: Vector3f, cd: Int) {
        (if (lit) light else solid) += Quad(arrayOf(Vector3f(a).div(16f), Vector3f(b).div(16f), Vector3f(c).div(16f), Vector3f(d).div(16f)), intArrayOf(ca, cb, cc, cd))
    }

    fun add(other: Paint, by: Matrix4f) {
        fun moved(q: Quad) = Quad(Array(4) { by.transformPosition(Vector3f(q.p[it])) }, q.argb)
        other.solid.mapTo(solid, ::moved)
        other.light.mapTo(light, ::moved)
    }

    fun submit(poses: PoseStack, collector: SubmitNodeCollector) {
        // The program a pack has for GLOW gives every triangle one flat colour, and light that fades falls into splinters: lightning's does not.
        val glow = if (ShaderPacks.inUse) RenderTypes.lightning() else SpiritVisions.GLOW
        if (solid.isNotEmpty()) collector.order(2).submitCustomGeometry(poses, RenderTypes.textBackground()) { pose, buffer ->
            // Either side of it may be towards the eye.
            for (q in solid) for (turn in 0..1) for (k in 0..3) (if (turn == 0) k else 3 - k).let { i -> buffer.addVertex(pose, q.p[i].x, q.p[i].y, q.p[i].z).setColor(q.argb[i]).setLight(FULL_BRIGHT) }
        }
        if (light.isNotEmpty()) collector.order(3).submitCustomGeometry(poses, glow) { pose, buffer ->
            for (q in light) for (i in 0..3) buffer.addVertex(pose, q.p[i].x, q.p[i].y, q.p[i].z).setColor(q.argb[i])
        }
    }

    /** [burns]: a pack shades what is solid, by day down to grey, so what is made of light is laid on it once more as light. */
    fun thread(beads: List<Bead>, spread: Float = 1.5f, burns: Boolean = false) {
        if (beads.none { it.wide > 0.02f }) return
        val sides = beads.indices.map { i ->
            val way = Vector3f(beads[minOf(i + 1, beads.lastIndex)].at).sub(beads[maxOf(i - 1, 0)].at)
            way.cross(beads[i].out).let { if (it.lengthSquared() < 1e-6f) it.set(1f, 0f, 0f) else it.normalize() }
        }
        fun edge(i: Int, by: Float, up: Float = 0f) = Vector3f(beads[i].at).fma(by, sides[i]).fma(up, beads[i].out)
        for (i in 0 until beads.lastIndex) {
            val (a, b) = beads[i] to beads[i + 1]
            if (a.wide <= 0.02f && b.wide <= 0.02f) continue
            quad(false, edge(i, -a.wide / 2), argb(a.rgb, 1f), edge(i, a.wide / 2), argb(a.rgb, 1f), edge(i + 1, b.wide / 2), argb(b.rgb, 1f), edge(i + 1, -b.wide / 2), argb(b.rgb, 1f))
            if (burns && ShaderPacks.inUse) quad(true, edge(i, -a.wide / 2, 0.04f), argb(a.rgb, 0.8f), edge(i, a.wide / 2, 0.04f), argb(a.rgb, 0.8f), edge(i + 1, b.wide / 2, 0.04f), argb(b.rgb, 0.8f), edge(i + 1, -b.wide / 2, 0.04f), argb(b.rgb, 0.8f))
            for (side in SIDES) for ((wide, much) in listOf(spread to 0.34f, spread * 0.45f to 0.5f)) {
                val (ra, rb) = side * (a.wide * 0.4f + wide * minOf(1f, a.wide * 2)) to side * (b.wide * 0.4f + wide * minOf(1f, b.wide * 2))
                quad(true, edge(i, 0f, 0.05f), argb(a.glowing, a.glow * much), edge(i, ra, 0.05f), argb(a.glowing, 0f), edge(i + 1, rb, 0.05f), argb(b.glowing, 0f), edge(i + 1, 0f, 0.05f), argb(b.glowing, b.glow * much))
            }
        }
    }

    /** A round light on the skin, [r] pixels from its middle to its end. */
    fun shine(s: Spot, r: Float, rgb: Int, much: Float) {
        if (r <= 0.05f || much <= 0.01f) return
        val n = 14
        fun rim(k: Int, far: Float) = (k * 2 * PI.toFloat() / n).let { Vector3f(s.at).fma(0.08f, s.out).fma(cos(it) * far, s.right).fma(sin(it) * far, s.down) }
        val middle = rim(0, 0f)
        for ((far, share) in listOf(1f to 0.4f, 0.45f to 0.6f)) for (k in 0 until n) quad(true, middle, argb(rgb, much * share), middle, argb(rgb, much * share), rim(k, r * far), argb(rgb, 0f), rim(k + 1, r * far), argb(rgb, 0f))
    }

    fun disc(s: Spot, r: Float, middle: Int, edge: Int) {
        val n = 12
        fun rim(k: Int) = (k * 2 * PI.toFloat() / n).let { Vector3f(s.at).fma(0.04f, s.out).fma(cos(it) * r, s.right).fma(sin(it) * r, s.down) }
        val at = Vector3f(s.at).fma(0.04f, s.out)
        for (k in 0 until n) quad(false, at, argb(middle, 1f), at, argb(middle, 1f), rim(k), argb(edge, 1f), rim(k + 1), argb(edge, 1f))
    }

    /** A drop of light [size] across, its tail behind it as it goes [way]. */
    fun drop(at: Vector3f, way: Vector3f, out: Vector3f, size: Float, rgb: Int) = thread((0..3).map { i -> val t = i / 3f; Bead(Vector3f(at).fma(-t * size * 9, way), out, size * (1 - t * t), blend(WHITE, rgb, t), 0.8f * (1 - t), rgb) }, 0.9f)

    companion object {
        const val WHITE = 0xFFFFF0
        val SIDES = listOf(-1f, 1f)
        fun argb(rgb: Int, alpha: Float) = (alpha.coerceIn(0f, 1f) * 255).toInt() shl 24 or (rgb and 0xFFFFFF)

        /** [rgb] where its light runs deep: darker, and more itself. */
        fun deep(rgb: Int): Int {
            fun d(c: Int) = c * c / 255
            return d(rgb shr 16 and 255) shl 16 or (d(rgb shr 8 and 255) shl 8) or d(rgb and 255)
        }
    }
}
