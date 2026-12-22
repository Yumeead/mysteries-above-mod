package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import me.vangoo.mysteries.modId
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.fog.FogData
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.util.Mth
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin

/**
 * Phase 0 of the Door plan (`docs/pathways/door-rework-plan.md`, §8): throwaway drawings the spike test sets by hand.
 * A sheet of cloth, a fog one can stand in and a star in one player's sky.
 */
object DoorSpike {

    /** The middle of the cloth's hem line on the ground, and its age in ticks; it hangs across x. */
    @JvmField var cloth: Vec3? = null
    @JvmField var clothAge = 0f
    @JvmField var fist: Vec3 = Vec3.ZERO

    @JvmField var fog: Vec3? = null
    @JvmField var fogGrown = 1f

    /** Which way the star stands. */
    @JvmField var star: Vec3? = null
    private var starSeen = 0f

    private var clock = 0

    fun tick() {
        clock++
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        star?.let { way ->
            // Drawn close, so neither fog nor cloud covers it; whether a hill does is asked of the world itself.
            val eye = mc.gameRenderer.mainCamera().position()
            val hit = level.clip(ClipContext(eye, eye.add(way.normalize().scale(192.0)), ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, mc.player!!))
            starSeen += ((if (hit.type == HitResult.Type.MISS) 1f else 0f) - starSeen) * 0.35f
        }
    }

    @JvmStatic
    fun closeIn(data: FogData, eye: Vec3) {
        val at = fog ?: return
        val inside = ((FOG_RADIUS + 1 - eye.distanceTo(at)) / 2.5).coerceIn(0.0, 1.0).toFloat() * fogGrown
        if (inside <= 0f) return
        val k = Mth.sqrt(inside)
        data.environmentalStart = Mth.lerp(k, data.environmentalStart, 0.2f)
        data.environmentalEnd = Mth.lerp(k, minOf(data.environmentalEnd, 96f), 4.5f)
        data.skyEnd = Mth.lerp(k, minOf(data.skyEnd, 96f), 4.5f)
        data.cloudEnd = Mth.lerp(k, minOf(data.cloudEnd, 96f), 4.5f)
        val day = max(data.color.x, max(data.color.y, data.color.z))
        data.color.lerp(org.joml.Vector4f(day * 0.80f, day * 0.81f, day * 0.84f, 1f), k)
    }

    fun submit(context: LevelRenderContext) {
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val camera = context.levelState().cameraRenderState.pos
        val time = clock + mc.deltaTracker.getGameTimeDeltaPartialTick(false)
        val out = context.submitNodeCollector()
        cloth?.let { at ->
            val light = net.minecraft.util.LightCoordsUtil.getLightCoords(level, net.minecraft.core.BlockPos.containing(at.add(0.0, 1.0, 0.0)))
            out.submitCustomGeometry(context.poseStack(), RenderTypes.entityCutout(CLOTH)) { pose, buffer -> drape(pose, buffer, camera, at, light, clothAge) }
        }
        fog?.let { at ->
            val light = net.minecraft.util.LightCoordsUtil.getLightCoords(level, net.minecraft.core.BlockPos.containing(at.add(0.0, 1.0, 0.0)))
            out.submitCustomGeometry(context.poseStack(), RenderTypes.entityTranslucent(PUFF)) { pose, buffer -> billows(pose, buffer, camera, at, light, time) }
        }
        // A pack does its own fog and never asks the game: thin shells round the eye add up to the same blindness.
        fog?.takeIf { ShaderPacks.inUse }?.let { at ->
            val inside = ((FOG_RADIUS + 1 - camera.distanceTo(at)) / 2.5).coerceIn(0.0, 1.0).toFloat() * fogGrown
            if (inside > 0f) out.submitCustomGeometry(context.poseStack(), RenderTypes.textBackground()) { pose, buffer -> shells(pose, buffer, inside) }
        }
        val way = star
        if (way != null && starSeen > 0.02f) {
            out.submitCustomGeometry(context.poseStack(), RenderTypes.textBackground()) { pose, buffer -> star(pose, buffer, way.normalize(), starSeen, time) }
        }
    }

    // --- the cloth ---

    /** Where the point ([u], [v]) of the cloth is at [t]: thrown out of the fist, hanging and waving, or falling. */
    private fun point(at: Vec3, u: Double, v: Double, t: Float): Vec3 {
        val wave = sin(u * 8.0 + t * 0.22 + v * 2.2) * 0.16 * (0.25 + v) + sin(u * 21.0 - t * 0.09) * 0.10 * (0.5 + 0.5 * v) + sin(v * 7.0 - t * 0.3) * 0.05 * v
        val sag = 0.18 * (1 - (2 * u - 1) * (2 * u - 1))
        val hang = Vec3(at.x + (u - 0.5) * WIDE, at.y + TALL * (1 - v) - sag * (1 - v), at.z + wave)
        if (t < OPEN) {
            // The far corner leaves the fist last: the cloth pours out of it along an arc.
            val from = Vec3(u - 0.5, v * 0.6, 0.0).length()
            val k = smooth(t / OPEN * 1.7 - from * 0.8)
            val arc = sin(k * Math.PI) * 0.7
            val ripple = sin(from * 14 - t * 1.1) * 0.22 * (1 - k) * k * 4
            return fist.lerp(hang, k).add(0.0, arc, ripple)
        }
        val fall = t - FALL_AT
        if (fall <= 0) return hang
        val late = (fall - 2.2 * (1 + sin(u * 7.0 + 0.6)) * (1 - v * 0.4)).coerceAtLeast(0.0)
        val drop = 0.045 * late * late
        val floor = at.y + 0.03 + 0.05 * (1 + sin(u * 19.0 + v * 11.0))
        val y = hang.y - drop
        val spread = ((floor - y) / TALL).coerceIn(0.0, 1.0)
        return Vec3(hang.x, max(y, floor), hang.z + spread * (0.9 - v) * 1.3)
    }

    private fun drape(pose: PoseStack.Pose, buffer: VertexConsumer, camera: Vec3, at: Vec3, light: Int, t: Float) {
        val grid = Array(COLS + 1) { i -> Array(ROWS + 1) { j -> point(at, i / COLS.toDouble(), j / ROWS.toDouble(), t).subtract(camera) } }
        fun normal(i: Int, j: Int): Vec3 {
            val across = grid[minOf(i + 1, COLS)][j].subtract(grid[maxOf(i - 1, 0)][j])
            val down = grid[i][minOf(j + 1, ROWS)].subtract(grid[i][maxOf(j - 1, 0)])
            val n = across.cross(down)
            return if (n.lengthSqr() < 1e-9) Vec3(0.0, 0.0, 1.0) else n.normalize()
        }
        for (i in 0 until COLS) for (j in 0 until ROWS) for ((a, b) in QUAD) {
            val p = grid[i + a][j + b]
            val n = normal(i + a, j + b)
            // Own shading, along the folds: the lamp of the game lights a black cloth evenly and it reads as a hole.
            val shade = (0.85 + 0.95 * n.x * (if (n.z < 0) -1 else 1) + 0.18 * n.y).coerceIn(0.3, 1.27)
            val c = (200 * shade).toInt().coerceAtMost(255)
            buffer.addVertex(pose, p.x.toFloat(), p.y.toFloat(), p.z.toFloat())
                .setColor(0xFF shl 24 or (c shl 16) or (c shl 8) or c)
                .setUv((i + a) / COLS.toFloat(), (j + b) / ROWS.toFloat())
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, n.x.toFloat(), n.y.toFloat(), n.z.toFloat())
        }
    }

    // --- the fog ---

    private fun billows(pose: PoseStack.Pose, buffer: VertexConsumer, camera: Vec3, at: Vec3, light: Int, time: Float) {
        val puffs = (0 until PUFFS).map { i ->
            // Even over the floor, a dome over it: lower towards the rim, denser near the ground.
            val r = FOG_RADIUS * kotlin.math.sqrt((i + 0.5) / PUFFS) * fogGrown
            val a = i * 2.39996323 + time * 0.0025 * (if (i % 2 == 0) 1 else -1)
            val roof = 4.2 * kotlin.math.sqrt((1 - (r / (FOG_RADIUS + 1)).let { it * it }).coerceAtLeast(0.0))
            val h = (i * 0.7548777 % 1.0).let { it * it * (0.4 + 0.6 * it) } * roof
            Vec3(at.x + r * kotlin.math.cos(a), at.y + 0.5 + h + 0.12 * sin(time * 0.03 + i), at.z + r * sin(a)) to i
        }.sortedByDescending { it.first.distanceToSqr(camera) }
        for ((p, i) in puffs) {
            val to = p.subtract(camera)
            val near = ((to.length() - 1.2) / 2.5).coerceIn(0.0, 1.0)
            if (near <= 0.0) continue
            val size = (1.5 + 0.7 * (i * 0.37 % 1.0)) * (0.4 + 0.6 * fogGrown)
            val side = to.cross(Vec3(0.0, 1.0, 0.0)).normalize().scale(size)
            val up = side.cross(to).normalize().scale(size)
            val turn = i % 4
            val alpha = (0.8 * near * fogGrown * 255).toInt()
            val tone = ((if (ShaderPacks.inUse) 200 else 150) + 55 * (if (ShaderPacks.inUse) 1.0 else 1.7) * ((p.y - at.y) / 4.5).coerceIn(0.0, 1.0) + 12 * sin(i * 1.7)).toInt().coerceIn(0, 255)
            for (k in 0..3) {
                val (a, b) = QUAD[k]
                val c = to.add(side.scale(a * 2.0 - 1)).add(up.scale(1 - b * 2.0))
                val (u, v) = QUAD[(k + turn) % 4]
                buffer.addVertex(pose, c.x.toFloat(), c.y.toFloat(), c.z.toFloat()).setColor(alpha shl 24 or (tone shl 16) or (tone shl 8) or minOf(255, tone + 5))
                    .setUv(u.toFloat(), v.toFloat()).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, 0f, 1f, 0f)
            }
        }
    }

    private fun shells(pose: PoseStack.Pose, buffer: VertexConsumer, inside: Float) {
        // Farthest first: they blend in the order they are written.
        for (k in SHELLS - 1 downTo 0) {
            val radius = 1.6 + k * 0.45
            val argb = (SHELL_ALPHA * inside * 255).toInt() shl 24 or 0xC4C6CC
            for (i in 0 until 12) for (j in 0 until 20) for ((a, b) in QUAD.reversed()) {
                val t = Math.PI * (i + a) / 12
                val p = Math.PI * 2 * (j + b) / 20
                buffer.addVertex(pose, (radius * sin(t) * kotlin.math.cos(p)).toFloat(), (radius * kotlin.math.cos(t)).toFloat(), (radius * sin(t) * sin(p)).toFloat())
                    .setColor(argb).setLight(0xF000F0)
            }
        }
    }

    // --- the star ---

    private fun star(pose: PoseStack.Pose, buffer: VertexConsumer, way: Vec3, seen: Float, time: Float) {
        val side = way.cross(if (abs(way.y) > 0.98) Vec3(0.0, 0.0, 1.0) else Vec3(0.0, 1.0, 0.0)).normalize()
        val up = side.cross(way)
        val at = way.scale(STAR_AT)
        val px = STAR_AT * 0.0065
        var layer = 0
        fun box(x0: Double, y0: Double, x1: Double, y1: Double, rgb: Int, alpha: Float) {
            val near = 1 - 0.004 * layer++
            val corners = listOf(x0 to y0, x1 to y0, x1 to y1, x0 to y1).map { (x, y) -> at.add(side.scale(x * px)).add(up.scale(y * px)).scale(near) }
            for (c in corners + corners.reversed()) buffer.addVertex(pose, c.x.toFloat(), c.y.toFloat(), c.z.toFloat())
                .setColor((alpha * seen * 255).toInt().coerceIn(0, 255) shl 24 or rgb).setLight(0xF000F0)
        }
        val beat = 0.8f + 0.2f * sin(time * 0.15f)
        val arm = if (beat > 0.86f) 6.5 else 5.5
        box(-2.5, -2.5, 2.5, 2.5, 0x6AE6F7, 0.35f * beat)
        box(-0.5, -arm, 0.5, arm, 0x6AE6F7, 0.75f * beat)
        box(-arm, -0.5, arm, 0.5, 0x6AE6F7, 0.75f * beat)
        box(-1.5, -1.5, 1.5, 1.5, 0xE8FCFF, 1f)
    }

    private fun smooth(t: Double): Double = t.coerceIn(0.0, 1.0).let { it * it * (3 - 2 * it) }

    private val CLOTH = modId("textures/spike/cloth.png")
    private val PUFF = modId("textures/spike/puff.png")
    private val QUAD = listOf(0 to 0, 0 to 1, 1 to 1, 1 to 0)
    private const val WIDE = 5.0
    private const val TALL = 3.0
    private const val COLS = 30
    private const val ROWS = 18
    private const val OPEN = 12f
    private const val FALL_AT = 60f
    private const val FOG_RADIUS = 8.0
    private const val PUFFS = 150
    private const val SHELLS = 9
    private const val SHELL_ALPHA = 0.34f
    private const val STAR_AT = 24.0
}
