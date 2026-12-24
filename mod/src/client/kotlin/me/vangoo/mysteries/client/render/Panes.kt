package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.util.LightCoordsUtil
import net.minecraft.world.phys.Vec3

/**
 * Flat pixels in the air, gathered over a frame and drawn as one batch with plain translucency: dark stays dark by day and
 * nothing turns white under a shader pack. They are lit by themselves. What is added later is drawn over what was added before.
 */
internal class Panes(private val camera: Vec3) {

    private val corners = ArrayList<Vec3>()
    private val colors = ArrayList<Int>()

    /** Four corners in order; seen from both sides. */
    fun quad(a: Vec3, b: Vec3, c: Vec3, d: Vec3, argb: Int) {
        if (argb ushr 24 <= 2) return
        corners += a; corners += b; corners += c; corners += d
        colors += argb
    }

    /** A square [size] across with its middle at [at], along [right] and [up]. */
    fun cell(at: Vec3, right: Vec3, up: Vec3, size: Double, argb: Int, tall: Double = size) {
        val x = right.scale(size / 2)
        val y = up.scale(tall / 2)
        quad(at.subtract(x).subtract(y), at.add(x).subtract(y), at.add(x).add(y), at.subtract(x).add(y), argb)
    }

    fun submit(context: LevelRenderContext) {
        if (colors.isEmpty()) return
        context.submitNodeCollector().submitCustomGeometry(context.poseStack(), RenderTypes.textBackground()) { pose, buffer ->
            for (i in colors.indices) {
                for (k in 0..3) put(pose, buffer, corners[i * 4 + k], colors[i])
                for (k in 3 downTo 0) put(pose, buffer, corners[i * 4 + k], colors[i])
            }
        }
    }

    private fun put(pose: PoseStack.Pose, buffer: VertexConsumer, at: Vec3, argb: Int) {
        buffer.addVertex(pose, (at.x - camera.x).toFloat(), (at.y - camera.y).toFloat(), (at.z - camera.z).toFloat())
            .setColor(argb).setLight(LightCoordsUtil.FULL_BRIGHT)
    }
}

/** A plane at a point turned to an eye: which way is right and up in it, and towards the eye. */
internal class Facing(at: Vec3, eye: Vec3) {
    val toward: Vec3 = eye.subtract(at).normalize()
    val right: Vec3 = Vec3(toward.z, 0.0, -toward.x).let { if (it.lengthSqr() < 1e-6) Vec3(1.0, 0.0, 0.0) else it.normalize() }
    val up: Vec3 = toward.cross(right)
}

/** [a] turned into [b] by [k] (0 → 1), channel by channel. */
internal fun blend(a: Int, b: Int, k: Float): Int {
    val t = k.coerceIn(0f, 1f)
    fun channel(shift: Int) = ((a shr shift and 255) + ((b shr shift and 255) - (a shr shift and 255)) * t).toInt() shl shift
    return channel(16) or channel(8) or channel(0)
}

/** 0 → 1 while [t] runs from [from] to [to]; still outside. */
internal fun span(t: Float, from: Float, to: Float): Float = ((t - from) / (to - from)).coerceIn(0f, 1f)

internal fun smooth(t: Float): Float = t.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
