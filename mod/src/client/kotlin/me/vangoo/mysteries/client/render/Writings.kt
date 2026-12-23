package me.vangoo.mysteries.client.render

import me.vangoo.mysteries.net.payload.WorldEffectPayload.Page
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Pattern
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.util.LightCoordsUtil
import net.minecraft.world.entity.Entity
import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * The Scribe's sight and the Scribe's paper (Door, Seq. 6; `pathways/door/abilities/Record.kt`).
 *
 * | what | ticks | seen |
 * |---|---|---|
 * | a pattern, by the Scribe alone | 0 → [Pattern.GATHER] | the sign of a power is drawn stroke by stroke over whoever used it |
 * | | then | it stands, brighter under the gaze; a stronger owner's swims |
 * | | the last [Pattern.CRUMBLE] | it crumbles, pixel by pixel |
 * | writing | 0 → [Page.LAID] | a sheet opens like a door, and the pattern comes to it in strips |
 * | | → [Page.LINES] | they lie down as lines, and the words run by |
 * | | [Page.FOLD] → | the sheet bends over and is folded in two |
 * | | [Page.STOW] → | it is put away into the bosom |
 * | a blot | [Page.LAID] → | the lines run down the paper, and it falls to pieces |
 * | using | 0 → [Page.TORN] | the page opens out of a slit in the air |
 * | | → [Page.RELEASE] | it burns from the edges in, the letters fly up and make the sign |
 * | | then | the sign goes forth with the power, and is gone |
 *
 * Everything is flat pixels ([Panes]) at a place the holder's own look gives, so that one figure serves both their eyes and
 * everyone else's.
 */
object Writings {

    private class Sign(val shown: Pattern) {
        var age = 0
        val sign = PowerSign.of(shown.power)
        /** Where the body was last: it may die or leave before its pattern crumbles. */
        var feet: Vec3? = null
        var tall = 1.8
        var focus = 0f
        var lastFocus = 0f

        fun spot(eye: Vec3, partial: Float): Vec3? {
            Minecraft.getInstance().level?.getEntity(shown.entity)?.let {
                feet = it.getPosition(partial)
                tall = it.bbHeight.toDouble()
            }
            return feet?.let { Pattern.spot(it, tall, eye) }
        }
    }

    private class Leaf(val shown: Page, val from: Origin?) {
        var age = 0
        val sign = PowerSign.of(shown.power)
        /** The fire goes back: the figure runs the other way. */
        var back = false
        var last: Hold? = null
    }

    /** Where the pattern hung when it was taken down. */
    private class Origin(val at: Vec3, val facing: Facing, val cell: Double)

    /** Where the sheet is held: its middle, its plane, how large it is and where the holder looks. */
    private class Hold(val at: Vec3, val plane: Facing, val scale: Double, val look: Vec3)

    private val signs = ArrayList<Sign>()
    private val leaves = ArrayList<Leaf>()

    fun accept(payload: Pattern) {
        signs += Sign(payload)
    }

    fun accept(payload: Page) {
        if (payload.kind == Page.Kind.RETURN) {
            leaves.lastOrNull { it.shown.entity == payload.entity && it.shown.kind == Page.Kind.CAST }?.let {
                it.back = true
                it.age = it.age.coerceAtMost(Page.RELEASE)
            }
            return
        }
        leaves.removeAll { it.shown.entity == payload.entity }
        val eye = Minecraft.getInstance().gameRenderer.mainCamera().position()
        val taken = signs.firstOrNull { it.shown.id == payload.pattern }
        val origin = taken?.spot(eye, 1f)?.let { Origin(it, Facing(it, eye), Pattern.size(it.distanceTo(eye)) / PowerSign.SIDE) }
        signs.remove(taken)
        leaves += Leaf(payload, origin)
    }

    fun tick() {
        val mc = Minecraft.getInstance()
        val player = mc.player
        signs.removeAll { sign ->
            sign.age++
            sign.lastFocus = sign.focus
            val eye = player?.eyePosition
            val on = eye != null && sign.spot(eye, 1f)?.let { Pattern.gazed(it, eye, player.lookAngle) } == true
            sign.focus += ((if (on) 1f else 0f) - sign.focus) * 0.4f
            sign.age >= Pattern.TICKS
        }
        leaves.removeAll { leaf ->
            leaf.age += if (leaf.back) -1 else 1
            leaf.age < 0 || leaf.age > when (leaf.shown.kind) {
                Page.Kind.WRITE -> STOWED
                Page.Kind.SMUDGE -> Page.LINES + FALL_TICKS + 8
                else -> Page.RELEASE + FORTH_TICKS
            }
        }
    }

    fun clear() {
        signs.clear()
        leaves.clear()
        PowerSign.forget()
    }

    fun submit(context: LevelRenderContext) {
        if (signs.isEmpty() && leaves.isEmpty()) return
        val camera = context.levelState().cameraRenderState.pos
        val partial = Minecraft.getInstance().deltaTracker.getGameTimeDeltaPartialTick(false)
        val out = Panes(camera)
        for (sign in signs) pattern(out, camera, sign, partial)
        for (leaf in leaves) page(context, out, camera, leaf, partial)
        out.submit(context)
    }

    // ── The pattern ────────────────────────────────────────────────────────────

    private fun pattern(out: Panes, camera: Vec3, sign: Sign, partial: Float) {
        val at = sign.spot(camera, partial) ?: return
        val age = sign.age + partial
        val facing = Facing(at, camera)
        val near = sign.lastFocus + (sign.focus - sign.lastFocus) * partial
        val px = Pattern.size(at.distanceTo(camera)) / PowerSign.SIDE * (1 + 0.14 * near)
        val loose = 1 - sign.shown.clear
        for (cell in sign.sign.cells) {
            val since = age - cell.order * (Pattern.GATHER - 2)
            if (since <= 0f) continue
            val noise = Doors.roll(cell.x + 5, cell.y + 91)
            val fall = span(age, Pattern.TICKS - Pattern.CRUMBLE + noise * 6f, Pattern.TICKS - 1f)
            if (fall >= 1f) continue
            // A line that does not hold: whole rows of it drift, and pixels leave their places.
            val swim = loose * 1.5 * sin(age * 0.16 + cell.y * 0.9) + loose * 0.9 * sin(age * 0.23 + cell.x * 1.7 + noise * 6)
            val x = (cell.x - 7.5 + swim) * px + fall * (noise - 0.5) * px * 5
            val y = (7.5 - cell.y + loose * 0.8 * sin(age * 0.19 + cell.x * 1.1)) * px - fall * fall * px * (7 + 6 * noise)
            val spot = at.add(facing.right.scale(x)).add(facing.up.scale(y))
            val seen = smooth(since / 2f) * (1 - fall)
            // Darkness under each pixel, so that the sign reads on the sky too.
            out.cell(spot.subtract(facing.toward.scale(0.01)).add(facing.right.scale(px * 0.3)).subtract(facing.up.scale(px * 0.3)), facing.right, facing.up, px, argbOf(SHADE, 0.55f * seen))
            // The pen's point is white, and cools into the colour of the power.
            val rgb = blend(cell.rgb, 0xFFFFFF, maxOf(1 - since / 4f, 0.32f * near))
            out.cell(spot, facing.right, facing.up, px * SEAM, argbOf(rgb, (0.8f + 0.2f * near) * seen))
        }
    }

    // ── The page ───────────────────────────────────────────────────────────────

    private fun hold(entity: Entity, partial: Float): Hold {
        val eye = entity.getEyePosition(partial)
        val look = entity.getViewVector(partial)
        val side = look.cross(Vec3(0.0, 1.0, 0.0)).let { if (it.lengthSqr() < 1e-6) Vec3(1.0, 0.0, 0.0) else it.normalize() }
        val up = side.cross(look)
        val own = Whips.firstPerson(entity)
        // In one's own eyes it is small and aside: what the power is aimed at must stay in view.
        val at = if (own) eye.add(look.scale(0.85)).add(side.scale(0.3)).subtract(up.scale(0.1))
        else eye.add(look.scale(0.7)).add(side.scale(0.22)).subtract(up.scale(0.22))
        return Hold(at, Facing(at, eye), if (own) 0.62 else 1.0, look)
    }

    /**
     * A sheet as it bends: [turn] on its left edge like a door (0 — full face, 1 — edge on), and [fold]ed in two.
     *
     * It folds as paper does, not as two boards on a hinge: the lower corner is lifted first, the bend is a wide arc that
     * tightens as the right half comes over, and only [press]ing makes a crease of it. Then it is put away ([stow]).
     * Gives a place in the world for a place on the paper, both from 0 to 1.
     */
    private class Bent(val hold: Hold, turn: Float, private val fold: Float = 0f, private val press: Float = 0f, stow: Float = 0f) {
        private val cosT = cos(turn * PI / 2)
        private val sinT = sin(turn * PI / 2)

        private val right: Vec3
        private val up: Vec3
        private val middle: Vec3

        init {
            // Down out of one's own sight; for others, to the breast.
            val plane = hold.plane
            val own = hold.scale < 1
            val lean = STOW_LEAN * stow
            right = plane.right.scale(cos(lean)).add(plane.up.scale(sin(lean)))
            up = plane.up.scale(cos(lean)).subtract(plane.right.scale(sin(lean)))
            middle = hold.at.add(plane.up.scale(stow * if (own) -0.74 else -0.52)).add(plane.toward.scale(stow * if (own) 0.08 else 0.74))
        }

        /** How far row [v] has come over, 0 → 1: the bottom leads. */
        fun over(v: Double): Float = smooth(fold * (1 + CORNER_LEAD) - CORNER_LEAD * (1 - v).toFloat())

        private fun arc(over: Float): Double = ARC_WIDE + (ARC_SHUT - ARC_WIDE) * over + (ARC_CREASE - ARC_SHUT) * press

        /** The angle the paper has turned by at ([u], [v]): 0 — as it lay, PI — face down. */
        fun angle(u: Double, v: Double): Double {
            val over = over(v)
            val arc = arc(over)
            return PI * over * ((u - 0.5) / arc + 0.5).coerceIn(0.0, 1.0)
        }

        /** How lit the paper is at ([u], [v]): turned from the eye it darkens, the half beneath lies in the other's shadow. */
        fun shade(u: Double, v: Double): Float {
            if (fold <= 0f) return 1f
            val beneath = if (u < 0.5) 0.3 * over(v) * u * 2 else 0.0
            val crease = 0.18 * press * (1 - abs(u - 0.5) * COLS / 1.5).coerceAtLeast(0.0)
            return (0.62 + 0.38 * abs(cos(angle(u, v))) - beneath - crease).toFloat()
        }

        fun at(u: Double, v: Double, lift: Double = 0.0): Vec3 {
            val wide = WIDE * hold.scale
            var x = u * wide
            var z = 0.0
            var a = 0.0
            val full = PI * over(v)
            if (full > 0.01) {
                val arc = arc(over(v))
                val from = 0.5 - arc / 2
                if (u > from) {
                    a = angle(u, v)
                    val radius = arc * wide / full
                    val rest = (u - from - arc).coerceAtLeast(0.0) * wide
                    x = from * wide + radius * sin(a) + rest * cos(a)
                    z = radius * (1 - cos(a)) + rest * sin(a)
                }
            }
            x -= lift * sin(a)
            z += lift * cos(a)
            val px = x * cosT + z * sinT - wide / 2
            val pz = -x * sinT + z * cosT
            return middle.add(right.scale(px)).add(up.scale((0.5 - v) * TALL * hold.scale)).add(hold.plane.toward.scale(pz))
        }
    }

    private fun page(context: LevelRenderContext, out: Panes, camera: Vec3, leaf: Leaf, partial: Float) {
        val level = Minecraft.getInstance().level ?: return
        val body = level.getEntity(leaf.shown.entity)
        val age = leaf.age + if (leaf.back) -partial else partial
        // The power has gone out of it: from here on the sign goes its own way.
        val held = if (leaf.shown.kind == Page.Kind.CAST && age > Page.RELEASE) leaf.last else null
        val hold = held ?: body?.let { hold(it, partial) } ?: leaf.last ?: return
        leaf.last = hold
        val light = 0.5f + 0.5f * level.getMaxLocalRawBrightness(BlockPos.containing(hold.at)) / 15f
        when (leaf.shown.kind) {
            Page.Kind.WRITE -> {
                val away = span(age, Page.STOW.toFloat(), STOWED - 1f)
                val bent = Bent(
                    hold, 1 - smooth(span(age, 0f, OPEN_TICKS)),
                    fold = span(age, Page.FOLD.toFloat(), Page.STOW - 3f), press = smooth(span(age, Page.STOW - 4f, Page.STOW.toFloat())),
                    // Slowly off its place, then quickly down.
                    stow = away * away * (1.6f - 0.6f * away),
                )
                sheet(out, bent, light) { _, _ -> 1f }
                letters(out, bent, leaf, age, hold, 0f)
                edge(out, bent, 1 - span(age, 0f, OPEN_TICKS))
                words(context, camera, hold, age)
            }
            Page.Kind.SMUDGE -> {
                val bent = Bent(hold, 1 - smooth(span(age, 0f, OPEN_TICKS)))
                val wet = smooth(span(age, Page.LAID.toFloat(), Page.LINES.toFloat()))
                crumbling(out, bent, light * (1 - 0.25f * wet), age - Page.LINES, wet)
                letters(out, bent, leaf, age, hold, wet)
                edge(out, bent, 1 - span(age, 0f, OPEN_TICKS))
            }
            else -> burning(out, leaf, hold, age, light)
        }
    }

    /** Parchment, cell by cell, each a shade of its own; [left] says how much of a cell is there. */
    private inline fun sheet(out: Panes, bent: Bent, light: Float, left: (Int, Int) -> Float) {
        for (j in 0 until ROWS) for (i in 0 until COLS) {
            val seen = left(i, j)
            if (seen <= 0f) continue
            out.quad(
                bent.at(i / COLS.toDouble(), (j + 1) / ROWS.toDouble()), bent.at((i + 1) / COLS.toDouble(), (j + 1) / ROWS.toDouble()),
                bent.at((i + 1) / COLS.toDouble(), j / ROWS.toDouble()), bent.at(i / COLS.toDouble(), j / ROWS.toDouble()),
                argbOf(blend(0x000000, parchment(i, j), light * bent.shade((i + 0.5) / COLS, (j + 0.5) / ROWS)), seen),
            )
        }
    }

    private fun parchment(i: Int, j: Int): Int {
        val rim = i == 0 || j == 0 || i == COLS - 1 || j == ROWS - 1
        val base = if (rim) 0xC9B78C else 0xEADFBF
        return blend(base, 0xB79F6E, Doors.roll(i + 31, j + 17) * 0.28f)
    }

    /** The slit the sheet comes out of: a line of the Door's light along its hinge. */
    private fun edge(out: Panes, bent: Bent, seen: Float) {
        if (seen <= 0f) return
        val plane = bent.hold.plane
        val tall = TALL * bent.hold.scale * (0.35 + 0.75 * seen)
        out.cell(bent.at(0.0, 0.5, 0.004), plane.right, plane.up, 0.03 * bent.hold.scale, argbOf(DOOR, 0.45f * seen), tall = tall)
        out.cell(bent.at(0.0, 0.5, 0.006), plane.right, plane.up, 0.011 * bent.hold.scale, argbOf(0xF2FFFF, seen), tall = tall)
    }

    /** Where a pixel of the sign lies once it is only writing: two rows of the sign make a line. */
    private fun line(cell: PowerSign.Cell): Pair<Double, Double> =
        ((2.2 + cell.x * 0.72 + (cell.y % 2) * 0.36) / COLS) to ((2.5 + (cell.y / 2) * 2.1) / ROWS)

    /** The strips come off the pattern one after another, top first, and lie down as lines; [run]: the ink will not stay. */
    private fun letters(out: Panes, bent: Bent, leaf: Leaf, age: Float, hold: Hold, run: Float) {
        val from = leaf.from
        val ink = WIDE * hold.scale / COLS * 0.8
        for (cell in leaf.sign.cells) {
            val strip = cell.y / 2
            val noise = Doors.roll(cell.x + 13, cell.y + 7)
            val (u, v) = line(cell)
            val start = strip * 0.55f + cell.x * 0.09f
            val way = if (from != null) smooth(span(age, start, start + 5.5f)) else 1f
            // To those who do not see the pattern, the lines write themselves.
            val seen = if (from != null) 1f else span(age, 2f + strip * 1.6f + cell.x * 0.1f, 3f + strip * 1.6f + cell.x * 0.1f)
            if (seen <= 0f) continue
            val slip = run * (0.05 + 0.22 * noise * noise)
            val lost = if (leaf.shown.kind == Page.Kind.SMUDGE) span(age, Page.LINES.toFloat(), Page.LINES + 9f) else 0f
            val gone = lost >= 1f || bent.angle(u, v) > PI / 2 || u < 0.5 && bent.over(v) > 0.96f
            // Face down, or under the other half: paper is not glass.
            if (gone) continue
            val down = bent.at(u, (v + slip).coerceAtMost(0.97), 0.003)
            if (way >= 1f) {
                val grown = ink * (1 + run * (0.6 + noise))
                val plane = hold.plane
                val dry = blend(cell.rgb, INK, span(age, start + 5f, start + 12f) * 0.86f)
                // On a turning sheet a pixel turns with it.
                val half = grown / (WIDE * hold.scale) / 2
                val high = (grown + run * noise * ink * 4) / (TALL * hold.scale) / 2
                if (run == 0f) out.quad(bent.at(u - half, v + high, 0.003), bent.at(u + half, v + high, 0.003), bent.at(u + half, v - high, 0.003), bent.at(u - half, v - high, 0.003), argbOf(dry, 0.95f * seen))
                else out.cell(down.add(0.0, -lost * lost * 0.35, 0.0), plane.right, plane.up, grown, argbOf(blend(dry, INK, run), (0.95f - 0.35f * run) * (1 - lost)), tall = grown + run * noise * ink * 4)
                continue
            }
            val origin = from ?: continue
            val there = origin.at.add(origin.facing.right.scale((cell.x - 7.5) * origin.cell)).add(origin.facing.up.scale((7.5 - cell.y) * origin.cell))
            // A ribbon in the wind: it bows on its way, and a wave runs along it.
            val bow = sin(way * PI)
            val spot = there.lerp(down, way.toDouble())
                .add(origin.facing.up.scale(bow * (0.18 * (strip - 3.5) / 3.5 + 0.09 * sin(cell.x * 0.55 + age * 0.9))))
            val size = origin.cell + (ink - origin.cell) * way
            val plane = Facing(spot, Minecraft.getInstance().gameRenderer.mainCamera().position())
            out.cell(spot, plane.right, plane.up, size * SEAM, argbOf(blend(cell.rgb, 0xFFFFFF, 0.3f * bow.toFloat()), 0.95f))
        }
    }

    /** Wet through, the sheet gives way: its pieces drop one by one. */
    private fun crumbling(out: Panes, bent: Bent, light: Float, since: Float, wet: Float) {
        if (since <= 0f) {
            sheet(out, bent, light) { _, _ -> 1f }
            return
        }
        val plane = bent.hold.plane
        val size = WIDE * bent.hold.scale / COLS
        for (j in 0 until ROWS) for (i in 0 until COLS) {
            // It tears in clumps, not in single pixels.
            val clump = Doors.roll(i / 3 + 3, j / 3 + 44)
            val noise = Doors.roll(i + 71, j + 23)
            val fall = span(since, clump * 6f + noise * 1.5f, clump * 6f + noise * 1.5f + FALL_TICKS - 7f)
            if (fall >= 1f) continue
            val at = bent.at((i + 0.5) / COLS, (j + 0.5) / ROWS)
                .add(plane.right.scale(fall * (clump - 0.5) * 0.3)).add(0.0, -fall * fall * (0.4 + 0.3 * clump), 0.0)
            out.cell(at, plane.right, plane.up, size * SEAM, argbOf(blend(0x000000, blend(parchment(i, j), INK, 0.35f * wet), light), 1 - fall * fall), tall = TALL * bent.hold.scale / ROWS * SEAM)
        }
    }

    /** The page is used: it opens, burns from its edges in, and what was written on it rises and is the pattern again. */
    private fun burning(out: Panes, leaf: Leaf, hold: Hold, age: Float, light: Float) {
        val bent = Bent(hold, 1 - smooth(span(age, 0f, Page.TORN.toFloat())))
        val fire = span(age, Page.TORN - 1f, Page.RELEASE - 1f) * 1.45f
        fun left(u: Double, v: Double): Float {
            val rim = (minOf(u, 1 - u, v * 1.25, (1 - v) * 1.25) * 2).toFloat()
            val noise = Doors.roll((u * COLS).toInt() + 9, (v * ROWS).toInt() + 57)
            return rim * 0.95f + noise * 0.3f - fire + 0.06f
        }
        if (fire < 1.4f) for (j in 0 until ROWS) for (i in 0 until COLS) {
            val rest = left((i + 0.5) / COLS, (j + 0.5) / ROWS)
            if (rest <= 0f && fire > 0f) continue
            val lit = fire > 0f && rest < 0.16f
            val rgb = when {
                lit -> blend(0xFFF1B0, 0xFF7A1E, rest / 0.1f)
                fire > 0f && rest < 0.3f -> blend(0x2A1A10, blend(0x000000, parchment(i, j), light), (rest - 0.16f) / 0.14f)
                else -> blend(0x000000, parchment(i, j), light)
            }
            out.quad(
                bent.at(i / COLS.toDouble(), (j + 1) / ROWS.toDouble()), bent.at((i + 1) / COLS.toDouble(), (j + 1) / ROWS.toDouble()),
                bent.at((i + 1) / COLS.toDouble(), j / ROWS.toDouble()), bent.at(i / COLS.toDouble(), j / ROWS.toDouble()), argbOf(rgb, 1f),
            )
        }
        edge(out, bent, 1 - span(age, Page.TORN - 1f, Page.TORN + 2f))
        embers(out, hold, age)

        val forth = span(age, Page.RELEASE.toFloat(), (Page.RELEASE + FORTH_TICKS).toFloat())
        val go = 1 - (1 - forth) * (1 - forth)
        val px = SIGN * hold.scale / PowerSign.SIDE * (1 + 1.1 * go)
        val middle = hold.at.add(hold.plane.up.scale(0.1 * hold.scale)).add(hold.look.scale(go * 1.6))
        val ink = WIDE * hold.scale / COLS * 0.8
        for (cell in leaf.sign.cells) {
            val (u, v) = line(cell)
            val noise = Doors.roll(cell.x + 3, cell.y + 29)
            val rim = (minOf(u, 1 - u, v * 1.25, (1 - v) * 1.25) * 2).toFloat()
            // A letter leaves as the fire comes to it, and all are in their places when the power is let out.
            val leave = Page.TORN - 0.5f + rim * 3.2f + noise * 0.8f
            val way = smooth(span(age, leave, minOf(leave + 5f, Page.RELEASE - 0.5f)))
            val written = bent.at(u, v, 0.004)
            val there = middle.add(hold.plane.right.scale((cell.x - 7.5) * px)).add(hold.plane.up.scale((7.5 - cell.y) * px))
            val spot = written.lerp(there, way.toDouble()).add(hold.plane.up.scale(sin(way * PI) * (0.08 + 0.1 * noise) * hold.scale))
            val rgb = blend(blend(INK, 0xFFC25A, smooth(way * 2.5f)), cell.rgb, span(way, 0.45f, 1f))
            val flash = span(age, Page.RELEASE - 1.5f, Page.RELEASE.toFloat()) * (1 - span(age, Page.RELEASE + 0.5f, Page.RELEASE + 4f))
            val seen = 1 - span(forth, 0.15f + 0.4f * noise, 0.6f + 0.4f * noise)
            if (way <= 0f && bent.hold.scale * age < 0.5) continue
            out.cell(spot, hold.plane.right, hold.plane.up, (ink + (px - ink) * way) * SEAM, argbOf(blend(rgb, 0xFFFFFF, flash * 0.8f), seen))
        }
    }

    /** Sparks off the burning edge, going up. */
    private fun embers(out: Panes, hold: Hold, age: Float) {
        for (n in 0 until EMBERS) {
            val born = Page.TORN + Doors.roll(n, 61) * (Page.RELEASE - Page.TORN)
            val t = (age - born) / 9f
            if (t !in 0f..1f) continue
            val x = (Doors.roll(n, 63) - 0.5) * WIDE * hold.scale + 0.03 * sin(age * 0.6 + n)
            val y = (Doors.roll(n, 67) - 0.5) * TALL * hold.scale + t * 0.32 * hold.scale
            out.cell(
                hold.at.add(hold.plane.right.scale(x)).add(hold.plane.up.scale(y)).add(hold.plane.toward.scale(0.02)), hold.plane.right, hold.plane.up,
                0.014 * hold.scale, argbOf(blend(0xFFE08A, 0xD9481C, t), 1 - t * t),
            )
        }
    }

    /** The Scribe's words, one after another in one place: under the sheet in one's own eyes, over it for others, off the Scribe's hands. */
    private fun words(context: LevelRenderContext, camera: Vec3, hold: Hold, age: Float) {
        val font = Minecraft.getInstance().font
        val poses = context.poseStack()
        val off = if (hold.scale < 1) -(TALL / 2 + 0.09) * hold.scale else TALL / 2 + 0.22
        val o = hold.at.add(hold.plane.up.scale(off)).add(hold.plane.toward.scale(0.02)).subtract(camera)
        WORDS.forEachIndexed { n, text ->
            val from = 3f + n * WORD_TICKS
            val last = n == WORDS.lastIndex
            val alpha = smooth(span(age, from, from + 2.5f)) * (1 - smooth(if (last) span(age, Page.STOW - 4f, Page.STOW + 1f) else span(age, from + WORD_TICKS - 1.5f, from + WORD_TICKS + 1f)))
            if (alpha < 0.06f) return@forEachIndexed
            val line = Component.literal(text).visualOrderText
            val scale = (WORD_SCALE * hold.scale).toFloat()
            poses.pushPose()
            poses.translate(o.x, o.y, o.z)
            poses.mulPose(context.levelState().cameraRenderState.orientation)
            poses.scale(scale, -scale, scale)
            // They run by: each comes in from the left and drifts on.
            val drift = (abs(1 - span(age, from, from + 4f)) * -8f) + (age - from) * 0.25f
            context.submitNodeCollector().submitText(
                poses, -font.width(line) / 2f + drift, 0f, line, true, Font.DisplayMode.NORMAL, LightCoordsUtil.FULL_BRIGHT, argbOf(0xEAFBFF, alpha), 0, 0,
            )
            poses.popPose()
        }
    }

    private val WORDS = listOf("Я прийшов,", "я побачив,", "я записав")
    private const val WORD_TICKS = 9f
    private const val WORD_SCALE = 0.0085

    /** The sheet, in blocks and in pixels. */
    private const val WIDE = 0.44
    private const val TALL = 0.55
    private const val COLS = 16
    private const val ROWS = 20

    private const val SIGN = 0.46
    private const val SEAM = 1.002
    private const val OPEN_TICKS = 5f
    private const val STOWED = 46

    /** The bend, in widths of the sheet: as it begins, as the halves meet, and pressed; how far the lower corner leads. */
    private const val ARC_WIDE = 0.9
    private const val ARC_SHUT = 0.14
    private const val ARC_CREASE = 0.03
    private const val CORNER_LEAD = 0.45f
    private const val STOW_LEAN = -0.5
    private const val FALL_TICKS = 16
    private const val FORTH_TICKS = 11
    private const val EMBERS = 22

    private const val INK = 0x2B2233
    private const val SHADE = 0x07101C
    private const val DOOR = 0x4FD8EC
}
