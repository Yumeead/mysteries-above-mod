package me.vangoo.mysteries.client.render.arts

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import me.vangoo.mysteries.client.render.Casts
import me.vangoo.mysteries.client.render.Mesh
import me.vangoo.mysteries.client.render.Plaster
import me.vangoo.mysteries.pathways.whitetower.arts.Form
import net.minecraft.client.renderer.OrderedSubmitNodeCollector
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.resources.Identifier
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/** The things the workshop is made of (Mystic Arts design §1.2), a block across, of ivory and matt brass: told apart by shape alone. */
internal object Details {

    private val SIDES = mapOf(Plaster.PLAIN to 64f)
    private const val HALF = 0.5f

    private fun dist(x: Int, y: Int) = sqrt((x + HALF) * (x + HALF) + (y + HALF) * (y + HALF))
    private fun dist(x: Int, y: Int, z: Int) = sqrt((x + HALF) * (x + HALF) + (y + HALF) * (y + HALF) + (z + HALF) * (z + HALF))

    /** A round cage: eight ribs, a brass hoop at the waist and a knob at each pole. The upper half lifts. */
    private fun cage(x: Int, y: Int, z: Int): Identifier? {
        val r = dist(x, y, z)
        if (abs(y + HALF) > 6.6f && dist(x, z) < 2.2f && r < 8.6f) return Plaster.BRASS
        if (r < 5.8f || r >= 7.3f) return null
        if (y in -1..0) return Plaster.BRASS
        val rib = x in -1..0 || z in -1..0 || x == z || x + z == -1
        return if (rib) Plaster.PLAIN else null
    }

    private val CAGE_TOP = Mesh.voxels(-8..7, 1..8, -8..7, SIDES, ::cage)
    private val CAGE_FOOT = Mesh.voxels(-8..7, -9..0, -8..7, SIDES, ::cage)

    /** A long tube with windows in its middle, a brass collar at each joint and a narrow muzzle. */
    private fun tube(x: Int, y: Int, z: Int): Identifier? {
        val r = dist(y, z)
        val collar = x == -12 || x == -11 || x in -6..-5 || x in 4..5 || x == 12
        val out = if (x > 6) 2.9f else 4.1f
        if (r < out - 1.15f) return null
        if (r >= out + if (collar) 0.9f else 0f) return null
        // The windows: the core is seen, and may put its tongue out.
        if (x in -4..3 && (y >= 1 || abs(y + HALF) < 1.6f)) return null
        return if (collar) Plaster.BRASS else Plaster.PLAIN
    }

    private val TUBE = listOf(-13..-6, -5..4, 5..13).map { Mesh.voxels(it, -6..5, -6..5, SIDES, ::tube) }

    /** The stand: a foot on the book, a rod, and a fork open to the top where a frame sits. */
    private val STAND = Mesh.voxels(-12..11, -27..0, -2..1, SIDES) { x, y, z ->
        val r = dist(x, y)
        when {
            y > -3 && r in 8.8f..11.2f && z in -1..0 -> Plaster.BRASS
            y == -2 && r in 8.3f..11.6f -> Plaster.PLAIN
            y <= -1 && r in 9.2f..10.6f && z in -1..0 -> Plaster.BRASS
            y in -13..-10 && x in -2..1 -> Plaster.PLAIN
            y in -25..-11 && x in -1..0 && z in -1..0 -> Plaster.BRASS
            y == -19 && x in -2..1 -> Plaster.PLAIN
            y <= -26 && abs(x + HALF) < 4f -> if (y == -27) Plaster.PLAIN else Plaster.BRASS
            else -> null
        }
    }

    /** Where something could be and is not: a hoop with nothing in it. */
    private val SOCKET = Mesh.voxels(-5..4, -5..4, -1..0, SIDES) { x, y, z ->
        val r = dist(x, y)
        when { r in 3.4f..4.6f -> Plaster.BRASS; r < 3.4f && z == -1 && (x + y) % 2 == 0 && r > 2.2f -> Plaster.PLAIN; else -> null }
    }

    /** The cup a core stands in while it is on its own. */
    private val CUP = Mesh.voxels(-4..3, -7..-3, -4..3, SIDES) { x, y, z ->
        val r = dist(x, z)
        when { y == -3 && r in 2.8f..4.2f -> Plaster.BRASS; y == -4 && r < 3.6f -> Plaster.PLAIN; y == -5 && r < 2.2f -> Plaster.PLAIN; y <= -6 && r < 3f -> Plaster.BRASS; else -> null }
    }

    private val HAT = Mesh.voxels(-7..6, 0..13, -7..6, SIDES) { x, y, z ->
        val out = when (y) { 0 -> 6.8f; 1, 2 -> 4.4f; in 3..5 -> 3.7f; in 6..8 -> 2.7f; in 9..11 -> 1.8f; else -> 1f }
        val lean = if (y > 8) (y - 7) / 3 else 0
        if (dist(x + lean, z) < out) (if (y == 1) Plaster.BRASS else Plaster.PLAIN) else null
    }

    private fun draw(poses: PoseStack, collector: OrderedSubmitNodeCollector, thing: Map<Identifier, Mesh>, light: Int, there: Float, white: Float) {
        for ((skin, mesh) in thing) {
            val type = if (there >= 1f) RenderTypes.entityCutout(skin) else RenderTypes.entityCutoutDissolve(skin, Casts.SHARDS)
            mesh.submit(poses, collector, type, light, alpha = there, white = white)
        }
    }

    /** [open] 0 → 1 lifts the lid or draws the tube out; [there] is how much of it has come out of the dust. */
    fun form(poses: PoseStack, collector: OrderedSubmitNodeCollector, form: Form, light: Int, open: Float, there: Float = 1f, white: Float = 0f) {
        when (form) {
            Form.BALL -> {
                draw(poses, collector, CAGE_FOOT, light, there, white)
                poses.pushPose()
                poses.translate(0f, open * 0.3f, 0f)
                poses.mulPose(Axis.YP.rotationDegrees(open * 45))
                draw(poses, collector, CAGE_TOP, light, there, white)
                poses.popPose()
            }
            Form.RAY -> for ((i, part) in TUBE.withIndex()) {
                poses.pushPose()
                poses.translate((i - 1) * open * 0.2f, 0f, 0f)
                poses.mulPose(Axis.XP.rotationDegrees((i - 1) * open * 45))
                draw(poses, collector, part, light, there, white)
                poses.popPose()
            }
        }
    }

    fun stand(poses: PoseStack, collector: OrderedSubmitNodeCollector, light: Int, there: Float, white: Float) = draw(poses, collector, STAND, light, there, white)
    fun socket(poses: PoseStack, collector: OrderedSubmitNodeCollector, light: Int, there: Float) = draw(poses, collector, SOCKET, light, there, 0f)
    fun cup(poses: PoseStack, collector: OrderedSubmitNodeCollector, light: Int, there: Float, white: Float) = draw(poses, collector, CUP, light, there, white)
    fun hat(poses: PoseStack, collector: OrderedSubmitNodeCollector, light: Int, there: Float) = draw(poses, collector, HAT, light, there, 0f)

    fun wobble(age: Float, seed: Int): Float = sin(age * 0.06f + seed * 1.9f)
}
