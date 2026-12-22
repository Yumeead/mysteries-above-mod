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
 * viewer. The sky over them is [SpiritSky]'s.
 *
 * A bubble is the one exception the plan makes to the pixel rule, like the beam and bent air: a soap film has no edge to
 * put on a grid. It is a translucent sphere, nearly clear where one looks straight through it and dense at the rim, its
 * colour sliding through the oily rainbow with the angle; inside it the real blocks of the dream stand (the server carves
 * them in). A dream far stronger than the viewer is darker and flickers as one comes near.
 *
 * The curtains are what is left of the northern lights under a shader pack, where [SpiritSky]'s shader never reaches the
 * screen: each one unbroken ribbon of soft light, folding and flickering, green at the hem and violet where it melts into
 * the sky.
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

    /** How long the Mind World's sky has been moving, for [SpiritSky]: stands still when the game is paused, as the dreams do. */
    fun seconds(): Float = (clock + Minecraft.getInstance().deltaTracker.getGameTimeDeltaPartialTick(false)) / 20f

    fun tick() {
        clock++
        val level = Minecraft.getInstance().level
        if (level == null) {
            bubbles.clear()
            return
        }
        // Out of the Mind World only a dream opened over a sleeper's head stays (Telepathy).
        if (level.dimension() != MindWorld.LEVEL) bubbles.values.removeIf { it.flags and Bubble.WAKE == 0 }
        bubbles.values.removeIf { b ->
            b.age++
            if (b.popAge >= 0) b.popAge++
            b.popAge > POP_TICKS || b.age > b.ticks + FADE_TICKS
        }
    }

    fun submit(context: LevelRenderContext) {
        val mc = Minecraft.getInstance()
        val dreaming = mc.level?.dimension() == MindWorld.LEVEL
        if (!dreaming && bubbles.isEmpty()) return
        val camera = context.levelState().cameraRenderState.pos
        val time = clock + mc.deltaTracker.getGameTimeDeltaPartialTick(false)
        val live = bubbles.values.toList()
        context.submitNodeCollector().submitCustomGeometry(context.poseStack(), RenderTypes.textBackground()) { pose, buffer ->
            if (dreaming && ShaderPacks.inUse) curtains(pose, buffer, camera, time)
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
        // Saturated, unlike the film: it has to stand out from the northern lights behind it.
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

    /** One column of a curtain: where it stands, and the height, colour and strength of each of its [BANDS] edges. */
    private class Column(val x: Double, val z: Double, val y: FloatArray, val rgb: IntArray, val alpha: FloatArray)

    /**
     * One curtain: a single ribbon folded along its length, every column sharing its edge with the next, so it has no
     * seam to see through. Bottom up: a soft fringe, the bright lower hem, the body, a veil melting into the sky; the
     * colour runs from green at the hem to violet at the top. Folds of two lengths travel along it, rays of light flicker
     * down it, and its ends thin away, so no edge of it is ever square.
     */
    private fun curtain(pose: PoseStack.Pose, buffer: VertexConsumer, camera: Vec3, origin: Vec3, angle: Double, phase: Float, time: Float) {
        val along = Vec3(cos(angle), 0.0, sin(angle))
        val across = Vec3(-along.z, 0.0, along.x)
        val half = CURTAIN_COLUMNS / 2f
        var last: Column? = null
        for (k in 0..CURTAIN_COLUMNS) {
            val s = k - half
            val sway = CURTAIN_SWAY * sin(s * 0.06f + time * 0.010f + phase) + FOLD * sin(s * 0.19f - time * 0.027f + phase * 2f)
            val bottom = (MindWorld.SKY + 2).toFloat() + 2.5f * sin(s * 0.11f + time * 0.017f + phase)
            val height = CURTAIN_HEIGHT + 8 * sin(s * 0.05f + phase + time * 0.008f)
            // Rays no narrower than a few columns: sharper, and each quad's two triangles show as shards.
            val rays = 0.6f + 0.25f * sin(s * 0.33f + time * 0.06f + phase) + 0.15f * sin(s * 0.12f - time * 0.04f)
            val taper = ((half - kotlin.math.abs(s)) / TAPER).coerceIn(0f, 1f)
            val breath = 0.75f + 0.25f * sin(time * 0.02f + phase)
            val glow = CURTAIN_ALPHA * rays * taper * taper * breath
            val hue = 0.40f + 0.08f * sin(s * 0.04f + phase + time * 0.004f)
            val base = origin.add(along.scale(s.toDouble())).add(across.scale(sway.toDouble()))
            val column = Column(
                base.x, base.z,
                floatArrayOf(bottom - FRINGE, bottom, bottom + height * 0.3f, bottom + height),
                IntArray(BANDS) { i -> val h = hue + HUE_RISE[i]; Mth.hsvToRgb(h - floor(h), 0.55f + 0.1f * i, 0.95f) },
                floatArrayOf(0f, glow, glow * 0.55f, 0f),
            )
            last?.let { band(pose, buffer, camera, it, column) }
            last = column
        }
    }

    /** The quads between two neighbouring columns, both faces: the type culls the back one. */
    private fun band(pose: PoseStack.Pose, buffer: VertexConsumer, camera: Vec3, a: Column, b: Column) {
        for (i in 0 until BANDS - 1) {
            val a0 = Vec3(a.x, a.y[i].toDouble(), a.z)
            val b0 = Vec3(b.x, b.y[i].toDouble(), b.z)
            val b1 = Vec3(b.x, b.y[i + 1].toDouble(), b.z)
            val a1 = Vec3(a.x, a.y[i + 1].toDouble(), a.z)
            vertex(pose, buffer, camera, a0, a.rgb[i], a.alpha[i])
            vertex(pose, buffer, camera, b0, b.rgb[i], b.alpha[i])
            vertex(pose, buffer, camera, b1, b.rgb[i + 1], b.alpha[i + 1])
            vertex(pose, buffer, camera, a1, a.rgb[i + 1], a.alpha[i + 1])
            vertex(pose, buffer, camera, b0, b.rgb[i], b.alpha[i])
            vertex(pose, buffer, camera, a0, a.rgb[i], a.alpha[i])
            vertex(pose, buffer, camera, a1, a.rgb[i + 1], a.alpha[i + 1])
            vertex(pose, buffer, camera, b1, b.rgb[i + 1], b.alpha[i + 1])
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
    private const val FOLD = 3f
    private const val CURTAIN_HEIGHT = 22f
    private const val CURTAIN_ALPHA = 0.6f
    private const val FRINGE = 1.5f
    private const val TAPER = 14f
    private const val BANDS = 4

    /** How far the hue has turned at each edge, hem to top: green, cyan, blue-violet. */
    private val HUE_RISE = floatArrayOf(0f, 0f, 0.12f, 0.33f)
}
