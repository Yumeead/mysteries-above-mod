package me.vangoo.mysteries.client.render

import me.vangoo.mysteries.net.payload.WorldEffectPayload.Star
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The star an Astrologer has put up in their own sky (`DivinationArts`), over whoever they looked for. Nobody else sees it.
 *
 * It is drawn close to the eye, so neither fog nor cloud covers it; whether a hill does is asked of the world itself. It
 * comes out of the ball, runs up the sky and stands there; at the end it falls, as stars do. By day a white star on a pale
 * sky is nothing at all, so it brings a scrap of its own night with it.
 */
object Stars {

    private class Up(var goal: Vec3, val color: Int, val from: Vec3, val sinks: Boolean) {
        var way = goal
        var lastWay = goal
        var age = 0
        var fell = -1
        var seen = 1f
        var lastSeen = 1f
    }

    private val up = ArrayList<Up>()

    fun accept(payload: Star) {
        when (payload.kind) {
            Star.Kind.RISE, Star.Kind.SINK -> {
                up.forEach { if (it.fell < 0) it.fell = 0 }
                up += Up(payload.way, payload.color, payload.from, payload.kind == Star.Kind.SINK)
            }
            // The first of them may be missed (a client that joined late is owed the star all the same).
            Star.Kind.STAND -> standing()?.let { it.goal = payload.way } ?: run { up += Up(payload.way, payload.color, Vec3.ZERO, false).also { it.age = RISE_TICKS } }
            Star.Kind.FALL -> standing()?.let { it.fell = 0 }
        }
    }

    private fun standing() = up.firstOrNull { it.fell < 0 && !it.sinks }

    fun tick() {
        if (up.isEmpty()) return
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val player = mc.player ?: return
        val eye = mc.gameRenderer.mainCamera().position()
        up.removeAll { star ->
            star.age++
            if (star.fell >= 0) star.fell++
            star.lastWay = star.way
            star.way = star.way.lerp(star.goal, 0.12).normalize()
            star.lastSeen = star.seen
            val hit = level.clip(ClipContext(eye, eye.add(star.way.scale(SIGHT)), ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, player))
            // Behind a hill, or behind the roof one stands under, it is only guessed at: never lost altogether at once.
            star.seen += ((if (hit.type == HitResult.Type.MISS) 1f else 0f) - star.seen) * 0.35f
            star.fell > FALL_TICKS || star.sinks && star.age > SINK_TICKS
        }
    }

    fun clear() = up.clear()

    fun submit(context: LevelRenderContext) {
        if (up.isEmpty()) return
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val camera = context.levelState().cameraRenderState.pos
        val partial = mc.deltaTracker.getGameTimeDeltaPartialTick(false)
        val night = level.skyDarken / 11f
        val out = Panes(camera)
        for (star in up) {
            val age = star.age + partial
            if (star.sinks) {
                sink(out, camera, star, age)
                continue
            }
            val way = star.lastWay.lerp(star.way, partial.toDouble()).normalize()
            val sky = camera.add(way.scale(AT))
            val rise = span(age, 0f, RISE_TICKS.toFloat())
            val fell = if (star.fell < 0) 0f else (star.fell + partial) / FALL_TICKS
            val sheen = 0.85f + 0.15f * night
            if (rise < 1f) {
                // It climbs slowly out of the ball and is flung up; the trail is where it has just been.
                for (n in TRAIL downTo 0) {
                    val t = rise - n * 0.022f
                    if (t < 0f) continue
                    val p = star.from.lerp(sky, (t * t * t).toDouble())
                    draw(out, camera, p, star.color, (1 - n / (TRAIL + 1f)) * (if (n == 0) 1f else 0.5f), age, n > 0, 0.35 + 0.65 * t, 1 - night)
                }
                continue
            }
            val seen = star.lastSeen + (star.seen - star.lastSeen) * partial
            // A star that falls runs down and aside, and is gone before it reaches the ground.
            val side = Vec3(-way.z, 0.0, way.x)
            for (n in (if (fell > 0f) TRAIL else 0) downTo 0) {
                val t = (fell - n * 0.03f).coerceAtLeast(0f)
                val p = sky.subtract(0.0, AT * 0.5 * t * t, 0.0).add(side.scale(AT * 0.35 * t * t))
                draw(out, camera, p, star.color, seen * sheen * (1 - fell) * (if (n == 0) 1f else 0.4f * (1 - n / (TRAIL + 1f))), age, n > 0, 1.0, 1 - night)
            }
        }
        out.submit(context)
    }

    /** What was sought is in another world: the star goes down through the ground, and there is nothing to follow. */
    private fun sink(out: Panes, camera: Vec3, star: Up, age: Float) {
        val t = span(age, 0f, SINK_TICKS.toFloat())
        for (n in TRAIL downTo 0) {
            val late = (t - n * 0.025f).coerceAtLeast(0f)
            draw(out, camera, star.from.subtract(0.0, 2.2 * late * late, 0.0), star.color, (1 - span(t, 0.6f, 1f)) * (if (n == 0) 1f else 0.4f), age, n > 0, 0.6)
        }
    }

    /** One star at [at], as large in the view wherever it is ([size] of its full size); a [tail] piece is a single pixel. */
    private fun draw(out: Panes, camera: Vec3, at: Vec3, rgb: Int, alpha: Float, age: Float, tail: Boolean, size: Double, day: Float = 0f) {
        val facing = Facing(at, camera)
        val px = at.distanceTo(camera) * PIXEL_SHARE * size
        fun box(wide: Double, tall: Double, color: Int, a: Float, layer: Int) =
            out.cell(at.add(facing.toward.scale(px * 0.4 * layer)), facing.right, facing.up, wide * px, argbOf(color, a * alpha), tall = tall * px)
        // By day its own colour is too near the sky's.
        val ray = blend(rgb, 0xFFFFFF, 0.65f * day)
        if (tail) return box(2.0, 2.0, ray, 0.8f, 0)
        if (day > 0f) for (j in -PATCH..PATCH) for (i in -PATCH..PATCH) {
            val r = sqrt((i * i + j * j).toFloat()) / (PATCH + 0.5f)
            if (r > 1f) continue
            // In steps, and ragged at the rim: a hole in the daylight, not a spot of ink.
            val deep = floor((1 - r + 0.18f * (Doors.roll(i + 90, j + 90) - 0.5f)).coerceIn(0f, 0.99f) * 5) / 4f
            out.cell(at.add(facing.right.scale(i * px)).add(facing.up.scale(j * px)), facing.right, facing.up, px, argbOf(0x0B1238, 0.88f * deep * day * alpha))
        }
        val beat = 0.8f + 0.2f * sin(age * 0.15f)
        val arm = if (beat > 0.86f) 13.0 else 11.0
        box(7.0, 7.0, rgb, 0.16f * beat, 0)
        box(5.0, 5.0, rgb, 0.35f * beat, 1)
        box(1.0, arm, ray, 0.8f * beat, 2)
        box(arm, 1.0, ray, 0.8f * beat, 3)
        box(3.0, 3.0, blend(rgb, 0xFFFFFF, 0.75f), 1f, 4)
    }

    private const val AT = 24.0
    private const val SIGHT = 192.0
    private const val PIXEL_SHARE = 0.0065
    /** How far the scrap of night reaches round the star, in its pixels. */
    private const val PATCH = 9
    private const val RISE_TICKS = 26
    private const val FALL_TICKS = 26
    private const val SINK_TICKS = 30
    private const val TRAIL = 9
}
