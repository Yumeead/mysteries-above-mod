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
 * What is left of it is the star in one player's sky, for phase 3; the cloth and the fog are [Cloth] and [TrickFog] now.
 */
object DoorSpike {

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

    fun submit(context: LevelRenderContext) {
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val camera = context.levelState().cameraRenderState.pos
        val time = clock + mc.deltaTracker.getGameTimeDeltaPartialTick(false)
        val out = context.submitNodeCollector()
        val way = star
        if (way != null && starSeen > 0.02f) {
            out.submitCustomGeometry(context.poseStack(), RenderTypes.textBackground()) { pose, buffer -> star(pose, buffer, way.normalize(), starSeen, time) }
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

    private const val STAR_AT = 24.0
}
