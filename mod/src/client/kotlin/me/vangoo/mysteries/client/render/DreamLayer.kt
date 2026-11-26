package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Bubble
import me.vangoo.mysteries.world.MindWorld
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.util.Mth
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin

/**
 * What the Mind World shows above its Sea (Visionary plan, §4.1, §6.14): the dream bubbles the server names for this
 * viewer, and the slow curtains of the Sky of Spirituality, which no packet names — they are the world's own.
 *
 * A bubble is the one exception the plan makes to the pixel rule, like the beam and bent air: a soap film has no edge to
 * put on a grid. It is a translucent sphere, nearly clear where one looks straight through it and dense at the rim, its
 * colour sliding through the oily rainbow with the angle — blended, not added: the Mind World's sky is pale, and added
 * light on it is white on white; inside it the real blocks of the dream stand (the
 * server carves them in). A dream far stronger than the viewer is darker and flickers as one comes near.
 *
 * The curtains are columns of flat colour a block wide with stepped tops, so they read as pixels from below, swaying
 * slowly; they hang over the dream layer on a grid of their own, so flying under them they pass by.
 */
object DreamLayer {

    private class Shown(var at: Vec3, var radius: Float, var ticks: Int, var flags: Int) {
        var age = 0
        var popAge = -1
    }

    /** A dream is its place and its size: a dream within a dream hangs over the same spot, smaller. */
    private data class Key(val x: Int, val z: Int, val size: Int)

    private val bubbles = HashMap<Key, Shown>()
    private var clock = 0

    fun accept(payload: Bubble) {
        val key = Key(Mth.floor(payload.at.x), Mth.floor(payload.at.z), Mth.floor(payload.radius * 4))
        val shown = bubbles[key]
        if (payload.flags and Bubble.POP != 0) {
            shown?.popAge = 0
            return
        }
        if (shown == null || shown.popAge >= 0) {
            bubbles[key] = Shown(payload.at, payload.radius, payload.ticks, payload.flags)
        } else {
            // Resent while it lasts: extended, not started over.
            shown.ticks = shown.age + payload.ticks
            shown.flags = payload.flags
            shown.at = payload.at
            shown.radius = payload.radius
        }
    }

    fun tick() {
        clock++
        val level = Minecraft.getInstance().level
        if (level == null || level.dimension() != MindWorld.LEVEL) {
            bubbles.clear()
            return
        }
        bubbles.values.removeIf { b ->
            b.age++
            if (b.popAge >= 0) b.popAge++
            b.popAge > POP_TICKS || b.age > b.ticks + FADE_TICKS
        }
    }

    fun submit(context: LevelRenderContext) {
        val mc = Minecraft.getInstance()
        if (mc.level?.dimension() != MindWorld.LEVEL) return
        val camera = context.levelState().cameraRenderState.pos
        val time = clock + mc.deltaTracker.getGameTimeDeltaPartialTick(false)
        val live = bubbles.values.toList()
        context.submitNodeCollector().submitCustomGeometry(context.poseStack(), RenderTypes.textBackground()) { pose, buffer ->
            curtains(pose, buffer, camera, time)
            for (b in live) bubble(pose, buffer, camera, b, time)
        }
    }

    private fun bubble(pose: PoseStack.Pose, buffer: VertexConsumer, camera: Vec3, b: Shown, time: Float) {
        val age = b.age.toFloat()
        var life = (age / FADE_TICKS).coerceIn(0f, 1f) * ((b.ticks + FADE_TICKS - age) / FADE_TICKS).coerceIn(0f, 1f)
        var radius = b.radius * (1f + BREATH * sin(age * 0.08f))
        if (b.popAge >= 0) {
            // Bursting: the film swells and is gone.
            val p = b.popAge / POP_TICKS.toFloat()
            radius *= 1f + 0.35f * p
            life *= 1f - p
        }
        val dark = b.flags and Bubble.DARK != 0
        if (b.flags and Bubble.FAR != 0) return beacon(pose, buffer, camera, b, life, dark, time)
        if (dark) {
            val near = b.at.distanceTo(camera) < DARK_NEAR
            life *= if (near && sin(time * 0.9f) > 0.3f) 0.25f else 0.6f
        }
        if (life <= 0f) return

        for (i in 0 until RINGS) {
            val t0 = Math.PI * i / RINGS
            val t1 = Math.PI * (i + 1) / RINGS
            for (j in 0 until SLICES) {
                val p0 = Math.PI * 2 * j / SLICES
                val p1 = Math.PI * 2 * (j + 1) / SLICES
                for ((t, p) in arrayOf(t0 to p0, t1 to p0, t1 to p1, t0 to p1)) {
                    val n = Vec3(sin(t) * cos(p), cos(t), sin(t) * sin(p))
                    val at = b.at.add(n.scale(radius.toDouble()))
                    val toEye = camera.subtract(at).normalize()
                    val f = 1f - abs(n.dot(toEye)).toFloat()
                    val alpha = (FILM_ALPHA + RIM_ALPHA * f.pow(2.5f)) * life
                    val hue = 0.5f + 0.9f * f + 0.25f * n.y.toFloat() + 0.1f * sin(time * 0.03f + n.x.toFloat() * 3f)
                    var rgb = Mth.hsvToRgb(hue - floor(hue), if (dark) 0.25f else 0.6f, 1f)
                    if (dark) rgb = scale(rgb, 0.4f)
                    vertex(pose, buffer, camera, at, rgb, alpha)
                }
            }
        }
    }

    /**
     * A dream out of sight but within reach: a small pixel diamond of the bubble's rainbow on the horizon, in its
     * direction and at its height, drawn at a fixed distance so it keeps its size and the fog does not swallow it — the client ends fog at the
     * render distance, which may be only a few chunks.
     */
    private fun beacon(pose: PoseStack.Pose, buffer: VertexConsumer, camera: Vec3, b: Shown, life: Float, dark: Boolean, time: Float) {
        val to = b.at.subtract(camera)
        if (to.lengthSqr() < 1e-6) return
        val dir = to.normalize()
        val centre = camera.add(dir.scale(minOf(to.length(), BEACON_DISTANCE)))
        val right = dir.cross(Vec3(0.0, 1.0, 0.0)).let { if (it.lengthSqr() < 1e-6) Vec3(1.0, 0.0, 0.0) else it.normalize() }
        val up = right.cross(dir)
        val pulse = 0.75f + 0.25f * sin(time * 0.12f + b.at.x.toFloat())
        // Saturated, unlike the film: on the pale sky of the Mind World a pale light is no light at all.
        val hue = time * 0.01f + b.at.z.toFloat() * 0.1f
        for ((size, alpha) in listOf(BEACON_HALO to 0.4f, BEACON_CORE to 0.95f)) {
            val h = hue + if (size == BEACON_HALO) 0.33f else 0f
            val rgb = Mth.hsvToRgb(h - floor(h), if (dark) 0.3f else 0.8f, if (dark) 0.4f else 0.9f)
            val s = size * pulse
            val a = alpha * life
            // A diamond: the corners on the up and right axes. Both windings, the type culls the back face.
            val corners = listOf(up.scale(s), right.scale(s), up.scale(-s), right.scale(-s)).map(centre::add)
            for (c in corners) vertex(pose, buffer, camera, c, rgb, a)
            for (c in corners.reversed()) vertex(pose, buffer, camera, c, rgb, a)
        }
    }

    /** The Sky of Spirituality: a few curtains per sky tile round the camera, swaying, a block wide per column. */
    private fun curtains(pose: PoseStack.Pose, buffer: VertexConsumer, camera: Vec3, time: Float) {
        val tx = floor(camera.x / TILE).toInt()
        val tz = floor(camera.z / TILE).toInt()
        for (ix in tx - 1..tx + 1) for (iz in tz - 1..tz + 1) {
            val seed = ix * 73856093 xor iz * 19349663
            for (c in 0 until CURTAINS_PER_TILE) {
                val s = seed * 31 + c * 977
                val phase = Math.floorMod(s, 628) / 100f
                val ox = ix * TILE + Math.floorMod(s, TILE)
                val oz = iz * TILE + Math.floorMod(s / 7, TILE)
                val angle = Math.floorMod(s / 13, 314) / 100.0
                curtain(pose, buffer, camera, Vec3(ox.toDouble(), 0.0, oz.toDouble()), angle, phase, time)
            }
        }
    }

    private fun curtain(pose: PoseStack.Pose, buffer: VertexConsumer, camera: Vec3, origin: Vec3, angle: Double, phase: Float, time: Float) {
        val along = Vec3(cos(angle), 0.0, sin(angle))
        val across = Vec3(-along.z, 0.0, along.x)
        for (k in 0 until CURTAIN_COLUMNS) {
            val s = k - CURTAIN_COLUMNS / 2
            // Stepped to whole blocks, so the curtain reads as pixels from below.
            val sway = floor(CURTAIN_SWAY * sin(s * 0.09f + time * 0.012f + phase))
            val bottom = MindWorld.SKY + 2 + floor(3 * sin(s * 0.13f + time * 0.02f + phase))
            val height = floor(CURTAIN_HEIGHT + 8 * sin(s * 0.05f + phase + time * 0.008f))
            val base = origin.add(along.scale(s.toDouble())).add(across.scale(sway.toDouble()))
            val next = base.add(along)
            val hue = 0.42f + 0.18f * sin(s * 0.04f + phase + time * 0.004f)
            val rgb = Mth.hsvToRgb(hue - floor(hue), 0.6f, 0.95f)
            val glow = CURTAIN_ALPHA * (0.6f + 0.4f * sin(s * 0.21f + time * 0.05f + phase))
            val b0 = Vec3(base.x, bottom.toDouble(), base.z)
            val b1 = Vec3(next.x, bottom.toDouble(), next.z)
            val t0 = b0.add(0.0, height.toDouble(), 0.0)
            val t1 = b1.add(0.0, height.toDouble(), 0.0)
            // Both faces: the type culls the back one, and a curtain is seen from either side.
            vertex(pose, buffer, camera, b0, rgb, glow)
            vertex(pose, buffer, camera, b1, rgb, glow)
            vertex(pose, buffer, camera, t1, rgb, 0f)
            vertex(pose, buffer, camera, t0, rgb, 0f)
            vertex(pose, buffer, camera, b1, rgb, glow)
            vertex(pose, buffer, camera, b0, rgb, glow)
            vertex(pose, buffer, camera, t0, rgb, 0f)
            vertex(pose, buffer, camera, t1, rgb, 0f)
        }
    }

    private fun vertex(pose: PoseStack.Pose, buffer: VertexConsumer, camera: Vec3, at: Vec3, rgb: Int, alpha: Float) {
        val a = (alpha.coerceIn(0f, 1f) * 255).toInt()
        buffer.addVertex(pose, (at.x - camera.x).toFloat(), (at.y - camera.y).toFloat(), (at.z - camera.z).toFloat())
            .setColor(a shl 24 or (rgb and 0xFFFFFF))
            .setLight(FULL_BRIGHT)
    }

    private fun scale(rgb: Int, k: Float): Int {
        val r = ((rgb shr 16 and 0xFF) * k).toInt()
        val g = ((rgb shr 8 and 0xFF) * k).toInt()
        val b = ((rgb and 0xFF) * k).toInt()
        return r shl 16 or (g shl 8) or b
    }

    private const val FULL_BRIGHT = 0xF000F0
    private const val FADE_TICKS = 10
    private const val POP_TICKS = 12
    private const val BREATH = 0.02f
    private const val RINGS = 14
    private const val SLICES = 24
    private const val FILM_ALPHA = 0.05f
    private const val RIM_ALPHA = 0.75f
    private const val DARK_NEAR = 24.0

    private const val BEACON_DISTANCE = 24.0
    private const val BEACON_HALO = 0.9
    private const val BEACON_CORE = 0.4

    private const val TILE = 96
    private const val CURTAINS_PER_TILE = 2
    private const val CURTAIN_COLUMNS = 90
    private const val CURTAIN_SWAY = 10f
    private const val CURTAIN_HEIGHT = 22f
    private const val CURTAIN_ALPHA = 0.7f
}
