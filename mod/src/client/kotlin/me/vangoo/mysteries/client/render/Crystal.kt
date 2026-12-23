package me.vangoo.mysteries.client.render

import me.vangoo.mysteries.net.payload.WorldEffectPayload
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Ball
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Omen
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.renderer.entity.state.EntityRenderState
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.network.chat.Component
import net.minecraft.util.LightCoordsUtil
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.decoration.Mannequin
import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The Astrologer's crystal ball (`pathways/door/abilities/DivinationArts.kt`): a piece of the night sky held in glass.
 *
 * | ticks | what is seen |
 * |---|---|
 * | 0 → [Ball.GATHER] | darkness gathers over the palms, pixel by pixel, and stars light in it |
 * | → [Ball.GLASS] | glass closes over it: a rim, a highlight, the air bent at its edge |
 * | then | the dust of stars turns slowly; the one looked at comes nearer and has a face |
 * | on [Omen.Kind.CHOSEN] | the rest go out, motes gather, and the place stands there ([DreamMiniature]) |
 * | on [Omen.Kind.CRACK] | cracks run over the glass and it falls apart |
 *
 * Three layers, back to front, all of them flat pixels turned to the eye ([Panes]): the dark behind, the stars at their own
 * depths inside, the glass in front. Whatever is inside stands between the first and the last.
 */
object Crystal {

    private class Shown(val payload: Ball) {
        var age = 0
        val focus = FloatArray(payload.marks.size)
        val lastFocus = FloatArray(payload.marks.size)
        var gazed = -1
        var dwelt = 0

        var chosen = -1
        var chosenAt = NEVER
        var fogAt = NEVER
        var firstAt = NEVER
        var secondAt = NEVER
        var verdictAt = NEVER
        var same = false
        var crackAt = NEVER
        var second: Likeness? = null

        fun since(at: Int, partial: Float): Float = if (at == NEVER) -1f else age - at + partial
    }

    /** A body as it looked when it was studied, and where it stood; [born] of a star, it grows out of it. */
    private class Likeness(val state: EntityRenderState, val from: Vec3, val born: Boolean = false)

    private val shown = ArrayList<Shown>()

    /** The first of two likenesses: it outlives the ball, and the next one begins with it. */
    private var kept: Likeness? = null

    /** The air is bent round a ball: the frame's colour must be copied for it. */
    val bending: Boolean get() = shown.isNotEmpty()

    fun accept(payload: Ball) {
        shown.removeAll { it.payload.owner == payload.owner }
        shown += Shown(payload)
    }

    fun accept(payload: Omen) {
        val ball = shown.firstOrNull { it.payload.owner == payload.owner } ?: return
        val now = ball.age
        when (payload.kind) {
            Omen.Kind.CHOSEN -> { ball.chosen = payload.value; ball.chosenAt = now }
            Omen.Kind.FOG -> ball.fogAt = now
            Omen.Kind.FIRST -> { kept = catch(payload.value); ball.firstAt = now }
            // Its first moments are over: it does not fall in again, it is there.
            Omen.Kind.KEPT -> ball.firstAt = now - FALL_TICKS
            Omen.Kind.SECOND -> { ball.second = catch(payload.value); ball.secondAt = now }
            Omen.Kind.GUESS -> { ball.second = remembered(ball, payload.value); ball.secondAt = now }
            Omen.Kind.SAME, Omen.Kind.OTHERS -> { ball.verdictAt = now; ball.same = payload.kind == Omen.Kind.SAME }
            Omen.Kind.CRACK -> {
                ball.crackAt = now
                // What stood in the ball does not outlast it.
                if (ball.chosenAt != NEVER) DreamMiniature.close()
            }
        }
    }

    private fun catch(id: Int): Likeness? {
        val mc = Minecraft.getInstance()
        val body = mc.level?.getEntity(id) ?: return null
        return Likeness(mc.entityRenderDispatcher.extractEntity(body, 1f), body.position())
    }

    /** Whoever star [index] stands for, with their own face, whatever they wear now. */
    private fun remembered(ball: Shown, index: Int): Likeness? {
        val mc = Minecraft.getInstance()
        val face = ball.payload.marks.getOrNull(index)?.face ?: return null
        val body = Mannequin.create(EntityTypes.MANNEQUIN, mc.level ?: return null) ?: return null
        val from = Ball.spot(ball.payload.at, mc.gameRenderer.mainCamera().position(), index, ball.payload.marks.size, ball.age.toFloat(), ball.payload.ring)
        return Likeness(Rents.figure(body, from, face), from, born = true)
    }

    fun tick() {
        if (shown.isEmpty()) return
        val mc = Minecraft.getInstance()
        val eye = mc.gameRenderer.mainCamera().position()
        val look = mc.player?.lookAngle ?: return
        shown.removeAll { ball ->
            ball.age++
            val marks = ball.payload.marks
            val lit = if (ball.payload.ring) ball.firstAt != NEVER && ball.secondAt == NEVER else ball.chosen < 0 && ball.age >= Ball.GLASS
            val on = if (lit && marks.isNotEmpty()) Ball.gazed(ball.payload.at, eye, look, marks.size, ball.age.toFloat(), ball.payload.ring) else -1
            ball.dwelt = if (on >= 0 && on == ball.gazed) ball.dwelt + 1 else 0
            ball.gazed = on
            for (i in marks.indices) {
                ball.lastFocus[i] = ball.focus[i]
                val goal = if (i == on || i == ball.chosen && ball.age - ball.chosenAt < CHOSEN_HOLD) 1f else 0f
                ball.focus[i] += (goal - ball.focus[i]) * 0.3f
            }
            ball.age > ball.payload.ticks || ball.crackAt != NEVER && ball.age - ball.crackAt > CRACK_TICKS
        }
    }

    fun clear() {
        shown.clear()
        kept = null
    }

    fun submit(context: LevelRenderContext) {
        if (shown.isEmpty()) return
        val camera = context.levelState().cameraRenderState.pos
        val partial = Minecraft.getInstance().deltaTracker.getGameTimeDeltaPartialTick(false)
        for (ball in shown.toList()) draw(context, camera, ball, partial)
    }

    private fun draw(context: LevelRenderContext, camera: Vec3, ball: Shown, partial: Float) {
        val at = ball.payload.at
        val age = ball.age + partial
        val facing = Facing(at, camera)
        val crack = ball.since(ball.crackAt, partial)
        val burst = span(crack, CRACK_RUNS, CRACK_TICKS.toFloat())
        val glass = smooth(span(age, Ball.GATHER.toFloat(), Ball.GLASS.toFloat())) * (1 - burst)
        val fog = smooth(span(ball.since(ball.fogAt, partial), 0f, 14f))

        if (glass > 0f && Refraction.ready && !ShaderPacks.inUse) {
            // Behind the dark and a little wider than it: only the bent edge is left to be seen.
            val behind = at.subtract(facing.toward.scale(Ball.RADIUS * 0.8))
            context.submitNodeCollector().submitCustomGeometry(context.poseStack(), Refraction.TYPE) { pose, buffer ->
                Refraction.disc(pose, buffer, camera, behind, Ball.RADIUS * 1.25, Refraction.Kind.LENS, 0.55f * glass, 0)
            }
        }

        val back = Panes(camera)
        night(back, facing, camera, at, age, burst, fog)
        dust(back, facing, at, age, (1 - burst) * (1 - 0.6f * fog), ball)
        back.submit(context)

        val inside = Panes(camera)
        marks(context, inside, facing, camera, ball, age, partial, 1 - burst)
        if (ball.chosenAt != NEVER && ball.fogAt == NEVER) motes(inside, facing, at, ball.since(ball.chosenAt, partial), ball.payload.marks[ball.chosen].color, 1 - burst)
        likenesses(context, inside, facing, camera, ball, partial, (1 - burst) * (1 - fog))
        inside.submit(context)

        val front = Panes(camera)
        if (fog > 0f) mist(front, facing, camera, at, age, fog * (1 - burst))
        glass(front, facing, camera, at, glass, burst, crack, if (ball.firstAt == NEVER) 1f else 0.35f)
        front.submit(context)
    }

    // ── The ball ───────────────────────────────────────────────────────────────

    /** Runs over the pixels of a disc the size of the ball, [depth] of its radius nearer the eye: where each is, and how far out. */
    private inline fun disc(facing: Facing, camera: Vec3, at: Vec3, depth: Double, each: (Int, Int, Float, Vec3) -> Unit) {
        val shift = Ball.RADIUS * depth
        val far = camera.distanceTo(at)
        // Nearer or farther, it must cover the same part of the view: the ball has one outline.
        val scale = (far - shift) / far
        val middle = at.add(facing.toward.scale(shift))
        for (j in -HALF until HALF) for (i in -HALF until HALF) {
            val r = sqrt((i + 0.5) * (i + 0.5) + (j + 0.5) * (j + 0.5)).toFloat() / HALF
            if (r > 1f) continue
            val x = (i + 0.5) * CELL * scale
            val y = (j + 0.5) * CELL * scale
            each(i, j, r, middle.add(facing.right.scale(x)).add(facing.up.scale(y)))
        }
    }

    private fun size(camera: Vec3, at: Vec3, depth: Double): Double = CELL * camera.distanceTo(at).let { (it - Ball.RADIUS * depth) / it }

    /** The dark: it gathers from all round, each pixel in its own time, and flies apart when the glass breaks. */
    private fun night(out: Panes, facing: Facing, camera: Vec3, at: Vec3, age: Float, burst: Float, fog: Float) {
        val size = size(camera, at, BACK)
        disc(facing, camera, at, BACK) { i, j, r, p ->
            val noise = Doors.roll(i + 64, j + 64)
            val come = smooth(span(age, noise * 4f, noise * 4f + Ball.GATHER - 2f))
            if (come <= 0f || burst >= 1f) return@disc
            val out_ = facing.right.scale((i + 0.5) * CELL).add(facing.up.scale((j + 0.5) * CELL))
            val away = (1 - come) * (0.5 + noise)
            var spot = p.add(out_.scale(away)).subtract(0.0, away * 0.25, 0.0)
            if (burst > 0f) spot = spot.add(out_.scale(burst * (0.3 + noise * 0.9))).subtract(0.0, burst * burst * (0.2 + noise * 0.3), 0.0)
            // Deep in the middle, a little of dusk towards the edge, and a band of the Milky Way across it.
            val band = 1 - abs((i * 0.45f + j) / HALF + 0.12f * sin(i * 0.5f)) * 2.6f
            var rgb = blend(0x070A1C, 0x18285A, r * r)
            if (band > 0f) rgb = blend(rgb, 0x4A4E8C, band * (0.35f + 0.35f * noise))
            if (fog > 0f) rgb = blend(rgb, 0x5C6674, fog * 0.8f)
            out.cell(spot, facing.right, facing.up, size * SEAM, argbOf(rgb, come * (1 - burst) * 0.96f))
        }
    }

    /** The dust of stars, at depths of its own and turning slowly: it says only that this is a sky. */
    private fun dust(out: Panes, facing: Facing, at: Vec3, age: Float, seen: Float, ball: Shown) {
        val turn = age * 0.006f
        // While a place stands in the ball the sky is behind it and must not get in its way.
        val calm = 1 - 0.55f * smooth(span(ball.since(ball.chosenAt, 0f), 0f, 12f))
        for (n in 0 until DUST) {
            val a = Doors.roll(n, 3) * 2 * PI + turn * (0.6 + Doors.roll(n, 5))
            val h = Doors.roll(n, 7) * 1.7 - 0.85
            val wide = sqrt(1 - h * h) * (0.35 + 0.6 * Doors.roll(n, 11))
            // Only the far half: the near one belongs to what is being asked.
            val z = -abs(sin(a)) * wide * 0.6
            val p = at.add(facing.right.scale(cos(a) * wide * Ball.RADIUS * 0.92)).add(facing.up.scale(h * Ball.RADIUS * 0.92)).add(facing.toward.scale(z * Ball.RADIUS))
            val lit = span(age, 3f + n % 9, 7f + n % 9)
            val twinkle = 0.55f + 0.45f * sin(age * (0.05f + 0.08f * Doors.roll(n, 13)) + n * 2.1f)
            val big = n % 7 == 0
            out.cell(p, facing.right, facing.up, if (big) 0.02 else 0.012, argbOf(DUSTS[n % DUSTS.size], lit * twinkle * seen * calm))
            if (big) {
                out.cell(p, facing.right, facing.up, 0.05, argbOf(DUSTS[n % DUSTS.size], lit * twinkle * seen * calm * 0.3f), tall = 0.012)
                out.cell(p, facing.right, facing.up, 0.012, argbOf(DUSTS[n % DUSTS.size], lit * twinkle * seen * calm * 0.3f), tall = 0.05)
            }
        }
    }

    /** The glass: a rim lit from above, a highlight, a faint light from below; and, at the end, the cracks and the shards. */
    private fun glass(out: Panes, facing: Facing, camera: Vec3, at: Vec3, seen: Float, burst: Float, crack: Float, shine: Float) {
        val size = size(camera, at, FRONT)
        val broken = crack >= 0f
        disc(facing, camera, at, FRONT) { i, j, r, p ->
            val x = (i + 0.5f) / HALF
            val y = (j + 0.5f) / HALF
            val noise = Doors.roll(i + 200, j + 200)
            var rgb = RIM
            var alpha = 0f
            if (r > 0.90f) alpha = 0.30f + 0.45f * span(y - x * 0.6f, -0.9f, 1.2f)
            else if (r > 0.80f) alpha = 0.07f + 0.10f * span(y - x * 0.6f, -0.2f, 1.2f)
            // Where a window would be mirrored: a short bent stroke up on the left, and an answering glint low on the right.
            // Over a likeness it is only a hint, or it would hide the very face.
            val hx = x + 0.48f
            val hy = y - 0.54f
            if (hx + hy in -0.12f..0.12f && abs(hx - hy) < 0.34f && r < 0.86f) { rgb = 0xFFFFFF; alpha = maxOf(alpha, (0.58f - abs(hx - hy)) * shine) }
            if (r in 0.68f..0.80f && x > 0.3f && y < -0.36f) { rgb = 0xBFE9FF; alpha = maxOf(alpha, 0.20f) }
            if (broken && cracked(x, y, span(crack, 0f, CRACK_RUNS))) { rgb = 0xEAFBFF; alpha = 0.9f }
            alpha *= if (broken) 1 - burst else seen
            if (alpha <= 0.02f) return@disc
            var spot = p
            if (burst > 0f) {
                val away = facing.right.scale(x * Ball.RADIUS).add(facing.up.scale(y * Ball.RADIUS))
                spot = p.add(away.scale(burst * (0.5 + noise))).subtract(0.0, burst * burst * (0.35 + noise * 0.4), 0.0)
            }
            out.cell(spot, facing.right, facing.up, size * SEAM, argbOf(rgb, alpha))
        }
    }

    /** Whether the pixel at ([x], [y]) is on one of the cracks, run out by [run] from the one point that gave. */
    private fun cracked(x: Float, y: Float, run: Float): Boolean {
        val dx = x - 0.12f
        val dy = y - 0.08f
        val far = sqrt(dx * dx + dy * dy)
        if (far > run * 1.5f) return false
        for (n in CRACKS.indices) {
            val bend = CRACKS[n] + 0.22f * sin(far * 9f + n * 1.7f)
            val across = abs(-dx * sin(bend) + dy * cos(bend))
            if (across < 0.042f && dx * cos(bend) + dy * sin(bend) > 0) return true
        }
        return false
    }

    /** Fog in place of an answer: it rolls, and nothing stands in it. */
    private fun mist(out: Panes, facing: Facing, camera: Vec3, at: Vec3, age: Float, seen: Float) {
        val size = size(camera, at, FRONT - 0.1)
        disc(facing, camera, at, FRONT - 0.1) { i, j, r, p ->
            val x = i * 0.24f + age * 0.035f
            val y = j * 0.30f + sin(age * 0.02f + i * 0.1f)
            val thick = 0.5f + 0.27f * sin(x + 1.7f * sin(y * 0.8f)) + 0.23f * sin(y * 1.6f - age * 0.045f + 1.3f * sin(x * 0.7f))
            // Four steps of it, not a gradient: it is made of pixels like everything else.
            val step = floor(thick.coerceIn(0f, 0.999f) * 4) / 3f
            out.cell(p, facing.right, facing.up, size * SEAM, argbOf(blend(0x5E6877, 0xC4CCD8, step), seen * (0.45f + 0.4f * step) * (1 - 0.3f * r)))
        }
    }

    // ── What the stars stand for ───────────────────────────────────────────────

    private fun marks(context: LevelRenderContext, out: Panes, facing: Facing, camera: Vec3, ball: Shown, age: Float, partial: Float, seen: Float) {
        val marks = ball.payload.marks
        val taken = ball.since(ball.chosenAt, partial)
        for (i in marks.indices) {
            val mark = marks[i]
            // In a ring, they light once there is a likeness to hold them against.
            val since = if (!ball.payload.ring) age - Ball.GATHER else if (ball.firstAt == NEVER) -1f else ball.since(ball.firstAt, partial) - FALL_TICKS
            val lit = smooth(span(since, i * 0.7f, Ball.GLASS - Ball.GATHER + i * 0.7f)) * seen
            // The rest go out one by one once one of them is chosen.
            val left = if (ball.payload.ring) 1 - span(ball.since(ball.secondAt, partial), (i % 5) * 1f, 5f + (i % 5) * 1f)
            else if (ball.chosen >= 0 && i != ball.chosen) 1 - span(taken, (i % 5) * 1.5f, 6f + (i % 5) * 1.5f) else 1f
            if (lit * left <= 0f) continue
            val near = ball.lastFocus[i] + (ball.focus[i] - ball.lastFocus[i]) * partial
            var p = Ball.spot(ball.payload.at, camera, i, marks.size, age, ball.payload.ring)
            val settle = if (i == ball.chosen) smooth(span(taken, CHOSEN_HOLD - 4f, CHOSEN_HOLD + 14f)) else 0f
            // Chosen, it goes to stand over the place it stood for.
            if (settle > 0f) p = p.lerp(ball.payload.at.add(0.0, 0.13, 0.0).add(facing.toward.scale(0.1)), settle.toDouble())
            // From the ring a face leans out before the glass, or its rim would cut it, and aside, off the likeness it is held against.
            p = if (ball.payload.ring) p.add(p.subtract(ball.payload.at).scale(near * 0.3)).let { it.add(camera.subtract(it).normalize().scale(near * 0.4)) }
            else p.add(facing.toward.scale(near * 0.22))
            val beat = 0.85f + 0.15f * sin(age * 0.12f + i * 1.9f)
            val gone = if (ball.fogAt != NEVER) 1 - span(ball.since(ball.fogAt, partial), 0f, 10f) else 1f
            star(out, facing, p, 0.0115 * (1 + 0.35 * near), mark.color, lit * left * gone * beat * (1 - 0.75f * near * (1 - settle)))
            if (near > 0.05f && settle < 1f) {
                val shown = near * (1 - settle) * gone * seen
                portrait(context, out, facing, camera, p, mark, shown, if (ball.chosen >= 0) 1f else (ball.dwelt + partial) / Ball.DWELL)
            }
        }
    }

    /** A star of pixels: a hot core, a cross in its colour, a halo. */
    private fun star(out: Panes, facing: Facing, at: Vec3, px: Double, rgb: Int, alpha: Float) {
        fun box(wide: Double, tall: Double, color: Int, a: Float, lift: Double) =
            out.cell(at.add(facing.toward.scale(lift)), facing.right, facing.up, wide * px, argbOf(color, a * alpha), tall = tall * px)
        box(5.0, 5.0, rgb, 0.28f, 0.0)
        box(7.0, 1.0, rgb, 0.75f, 0.001)
        box(1.0, 7.0, rgb, 0.75f, 0.002)
        box(3.0, 3.0, blend(rgb, 0xFFFFFF, 0.35f), 0.9f, 0.003)
        box(1.0, 1.0, 0xFFFFFF, 1f, 0.004)
    }

    /**
     * What the star turns into when it is looked at: a face and a name, or the sign of a grave or a bed. A thread of light
     * closes round it while the look is held: once it is whole, the ball has understood.
     */
    private fun portrait(context: LevelRenderContext, out: Panes, facing: Facing, camera: Vec3, star: Vec3, mark: Ball.Mark, alpha: Float, held: Float) {
        val at = star.add(facing.toward.scale(0.03))
        val px = FACE / 8
        val face = mark.face
        if (face != null) {
            val skin = PuppetSkins.of(face.partialProfile()).body().texturePath()
            context.submitNodeCollector().submitCustomGeometry(context.poseStack(), RenderTypes.text(skin)) { pose, buffer ->
                for ((u, lift, grow) in arrayOf(Triple(8f, 0.0, 1.0), Triple(40f, 0.004, 1.08))) {
                    val x = facing.right.scale(FACE / 2 * grow)
                    val y = facing.up.scale(FACE / 2 * grow)
                    val o = at.add(facing.toward.scale(lift)).subtract(camera)
                    val corners = listOf(o.subtract(x).add(y) to (0f to 0f), o.subtract(x).subtract(y) to (0f to 8f), o.add(x).subtract(y) to (8f to 8f), o.add(x).add(y) to (8f to 0f))
                    for ((c, uv) in corners) {
                        buffer.addVertex(pose, c.x.toFloat(), c.y.toFloat(), c.z.toFloat()).setColor(argbOf(0xFFFFFF, alpha))
                            .setUv((u + uv.first) / 64f, (8f + uv.second) / 64f).setLight(LightCoordsUtil.FULL_BRIGHT)
                    }
                }
            }
            name(context, facing, camera, at.subtract(facing.up.scale(FACE * 0.62)), face.partialProfile().name, alpha)
        } else {
            val sign = if (mark.kind == Ball.Mark.Kind.BED) BED else GRAVE
            sign.forEachIndexed { row, line ->
                line.forEachIndexed { col, c ->
                    val rgb = when (c) { '#' -> mark.color; 'o' -> blend(mark.color, 0xFFFFFF, 0.6f); 'x' -> blend(mark.color, 0x000000, 0.55f); else -> return@forEachIndexed }
                    out.cell(at.add(facing.right.scale((col - 3.5) * px)).add(facing.up.scale((3.5 - row) * px)), facing.right, facing.up, px * SEAM, argbOf(rgb, alpha))
                }
            }
        }
        // Ten pixels to a side, from the top, the way a clock goes.
        val whole = 36
        for (n in 0 until (held.coerceIn(0f, 1f) * whole).toInt()) {
            val (cx, cy) = when {
                n < 9 -> n to 0
                n < 18 -> 9 to n - 9
                n < 27 -> 27 - n to 9
                else -> 0 to 36 - n
            }
            out.cell(at.add(facing.right.scale((cx - 4.5) * px)).add(facing.up.scale((4.5 - cy) * px)), facing.right, facing.up, px * SEAM, argbOf(blend(mark.color, 0xFFFFFF, 0.45f), alpha))
        }
    }

    private fun name(context: LevelRenderContext, facing: Facing, camera: Vec3, at: Vec3, name: String, alpha: Float) {
        if (alpha < 0.1f) return
        val font = Minecraft.getInstance().font
        val line = Component.literal(name).visualOrderText
        val poses = context.poseStack()
        val o = at.add(facing.toward.scale(0.01)).subtract(camera)
        poses.pushPose()
        poses.translate(o.x, o.y, o.z)
        poses.mulPose(context.levelState().cameraRenderState.orientation)
        poses.scale(NAME_SCALE, -NAME_SCALE, NAME_SCALE)
        context.submitNodeCollector().submitText(
            poses, -font.width(line) / 2f, 0f, line, true, Font.DisplayMode.NORMAL, LightCoordsUtil.FULL_BRIGHT, argbOf(0xF2F6FF, alpha), 0, 0,
        )
        poses.popPose()
    }

    /** The place gathers out of motes: they come in from the glass, settle where it will stand, and go on till it does. */
    private fun motes(out: Panes, facing: Facing, at: Vec3, since: Float, rgb: Int, seen: Float) {
        val begun = span(since, 4f, 12f)
        val done = 1 - span(since, MOTES_FROM + 14f, MOTES_FROM + 34f)
        if (begun * done <= 0f) return
        for (n in 0 until MOTES) {
            val t = ((since + n * 1.37f) / MOTE_LIFE).mod(1f)
            val a = Doors.roll(n, 21) * 2 * PI + t * 1.6
            val r = (0.42 * (1 - smooth(t)) + 0.05)
            val y = (Doors.roll(n, 23) - 0.5) * 0.5 * (1 - t) - 0.1 * t
            val p = at.add(facing.right.scale(cos(a) * r)).add(facing.up.scale(y)).add(facing.toward.scale(sin(a) * r * 0.8))
            out.cell(p, facing.right, facing.up, 0.014, argbOf(blend(rgb, 0xFFFFFF, 0.3f + 0.5f * t), sin(t * PI).toFloat() * begun * done * seen))
        }
    }

    // ── Two faces ──────────────────────────────────────────────────────────────

    private fun likenesses(context: LevelRenderContext, out: Panes, facing: Facing, camera: Vec3, ball: Shown, partial: Float, seen: Float) {
        val verdict = ball.since(ball.verdictAt, partial)
        val close = smooth(span(verdict, 0f, 14f))
        val apart = if (ball.same) SIDE * (1 - close) else SIDE + 0.09 * close
        val first = kept
        // Alone it stands in the middle of the ring, and makes room when another comes.
        val aside = smooth(span(ball.since(ball.secondAt, partial), 0f, 10f)) * apart
        if (ball.firstAt != NEVER && first != null) likeness(context, facing, camera, ball, first, ball.since(ball.firstAt, partial), -aside, verdict, seen, 0)
        ball.second?.let { likeness(context, facing, camera, ball, it, ball.since(ball.secondAt, partial), apart, verdict, seen, 1) }
        if (verdict < 0f) return
        val at = ball.payload.at.add(facing.toward.scale(0.2))
        if (ball.same) {
            // One light where there were two.
            val flare = span(verdict, 10f, 16f) * (1 - span(verdict, 16f, 40f))
            for (n in 0 until 18) {
                val a = n * 2 * PI / 18
                val r = 0.1 + 0.3 * smooth(span(verdict, 11f, 34f)) * (0.7 + 0.3 * Doors.roll(n, 31))
                out.cell(at.add(facing.right.scale(cos(a) * r)).add(facing.up.scale(sin(a) * r)), facing.right, facing.up, 0.02, argbOf(0xFFF3C4, flare))
            }
        } else {
            // A rift between the two that no light crosses.
            val run = span(verdict, 2f, 12f)
            for (n in -9..9) {
                if (abs(n) > run * 9) continue
                val x = (Doors.roll(n + 40, 33) - 0.5) * 0.05
                out.cell(at.add(facing.right.scale(x)).add(facing.up.scale(n * 0.04)), facing.right, facing.up, 0.022, argbOf(0xFF6A5C, 0.9f * seen), tall = 0.042)
            }
        }
    }

    /** One likeness: it falls into the ball from where the body stands, and then stands in its half of it. */
    private fun likeness(
        context: LevelRenderContext, facing: Facing, camera: Vec3, ball: Shown, who: Likeness, since: Float, x: Double, verdict: Float, seen: Float, side: Int,
    ) {
        val fall = smooth(span(since, 0f, FALL_TICKS.toFloat()))
        val tall = (who.state.boundingBoxHeight.toDouble()).coerceAtLeast(0.5)
        val size = (TALL / tall).coerceAtMost(TALL)
        val home = ball.payload.at.add(facing.right.scale(x)).subtract(0.0, TALL / 2, 0.0)
        val at = who.from.lerp(home, fall.toDouble())
        val scale = (if (who.born) size * (0.1 + 0.9 * fall) else 1 + (size - 1) * fall).toFloat()
        // Told apart they go cold and dim; found to be one they burn as one.
        val alpha = when {
            verdict < 0f -> 0.35f + 0.45f * fall
            ball.same -> if (side == 1) 0.8f * (1 - span(verdict, 10f, 16f)) else 0.8f + 0.2f * span(verdict, 10f, 16f)
            else -> 0.8f - 0.35f * span(verdict, 4f, 24f)
        }
        val tint = if (ball.same && side == 0) blend(PALE, 0xFFF3C4, span(verdict, 8f, 16f)) else PALE
        (who.state as? LivingEntityRenderState)?.let {
            it.bodyRot = Math.toDegrees(atan2(-(camera.x - at.x), camera.z - at.z)).toFloat()
            it.yRot = 0f
            it.xRot = 0f
        }
        val poses = context.poseStack()
        val o = at.subtract(camera)
        poses.pushPose()
        poses.translate(o.x, o.y, o.z)
        poses.scale(scale, scale, scale)
        poses.translate(-o.x, -o.y, -o.z)
        Echoes.tinted(alpha * seen, tint) { Lashes.double(context, who.state, at, camera) }
        poses.popPose()
    }

    private const val NEVER = Int.MIN_VALUE

    /** Half the ball in pixels, and one of them; [SEAM] keeps the grid from showing between two. */
    private const val HALF = 16
    private const val CELL = Ball.RADIUS / HALF
    private const val SEAM = 1.002
    private const val BACK = -0.75
    private const val FRONT = 0.75

    private const val DUST = 64
    private val DUSTS = intArrayOf(0xF2F6FF, 0xBFD8FF, 0xFFE9C4, 0xDCE6FF, 0x9FD9F0)
    private const val RIM = 0xA9E6F5
    private const val PALE = 0xBFD8FF

    private const val CRACK_RUNS = 5f
    private const val CRACK_TICKS = 20
    private val CRACKS = floatArrayOf(0.3f, 1.35f, 2.5f, 3.6f, 4.4f, 5.5f)

    /** How long the chosen face stays before it goes to its place, and when the place itself is there at the latest. */
    private const val CHOSEN_HOLD = 14
    private const val MOTES_FROM = 14f
    private const val MOTES = 46
    private const val MOTE_LIFE = 22f

    private const val FACE = 0.17
    private const val NAME_SCALE = 0.0052f

    private const val FALL_TICKS = 14
    private const val SIDE = 0.17
    private const val TALL = 0.6

    /** Eight by eight: a skull and a bed. */
    private val GRAVE = listOf(" oooooo ", "o######o", "########", "#xx##xx#", "#xx##xx#", "###xx###", " ###### ", " #x##x# ")
    private val BED = listOf("        ", "x       ", "x       ", "xoo#####", "xoo#####", "xxxxxxxx", "x      x", "x      x")
}
