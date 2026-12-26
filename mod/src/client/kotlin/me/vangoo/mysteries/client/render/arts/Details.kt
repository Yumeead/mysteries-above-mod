package me.vangoo.mysteries.client.render.arts

import me.vangoo.domain.spells.Bend
import me.vangoo.domain.spells.Facet
import me.vangoo.domain.spells.Joint
import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import me.vangoo.mysteries.client.render.Casts
import me.vangoo.mysteries.client.render.Mesh
import me.vangoo.mysteries.client.render.Plaster
import net.minecraft.client.renderer.OrderedSubmitNodeCollector
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.resources.Identifier
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/** The brass of the workshop (Mystic Arts design §1.2), a block across: rings, knees, cuts and the stand. Forms and essences are not things but what they do, and [Painter] shows them. */
internal object Details {

    private val SIDES = mapOf(Plaster.PLAIN to 64f)
    private const val HALF = 0.5f

    private fun dist(x: Int, y: Int) = sqrt((x + HALF) * (x + HALF) + (y + HALF) * (y + HALF))
    private fun dist(x: Int, y: Int, z: Int) = sqrt((x + HALF) * (x + HALF) + (y + HALF) * (y + HALF) + (z + HALF) * (z + HALF))

    private fun hoop(from: Float, to: Float, zs: IntRange, holds: (Int, Int, Float) -> Identifier?) = Mesh.voxels(-13..12, -13..12, zs, SIDES) { x, y, _ ->
        val turn = ((Math.toDegrees(kotlin.math.atan2(y + 0.5, x + 0.5)) + 360) % 360).toFloat()
        if (dist(x, y) in from..to) holds(x, y, turn) else null
    }

    private val THIN = hoop(9.4f, 10.7f, -1..0) { _, _, _ -> Plaster.BRASS }
    /** Two springs under a small plate: it hops. */
    private val SPRUNG = Mesh.voxels(-5..4, 9..14, -2..1, SIDES) { x, y, z -> when { y >= 13 -> Plaster.PLAIN; (x in -4..-2 || x in 1..3) && z in -1..0 && (y and 1) == 1 -> Plaster.BRASS; (x == -3 || x == 2) && z in -1..0 -> Plaster.BRASS; else -> null } }
    private val THIRDS = listOf(90f, 210f, 330f).map { mid -> hoop(9f, 11.2f, -1..0) { _, _, turn -> val off = abs((turn - mid + 540) % 360 - 180); if (off < 40) (if (off > 32) Plaster.PLAIN else Plaster.BRASS) else null } }
    /** Not quite closed, with a barbed end: it runs out and comes back. */
    private val HOOK = Mesh.voxels(-13..12, -13..12, -1..0, SIDES) { x, y, _ ->
        val turn = ((Math.toDegrees(kotlin.math.atan2(y + 0.5, x + 0.5)) + 360) % 360).toFloat()
        val far = dist(x, y)
        when { turn > 55 && far in 9.3f..10.9f -> Plaster.BRASS; turn in 55f..80f && abs(far - 10.1f) < (turn - 55) / 6f + 0.3f -> Plaster.PLAIN; else -> null }
    }
    /** Felt over brass, and no metal shows. */
    private val FELT = hoop(9f, 11.6f, -2..1) { x, y, turn -> if (turn.toInt() / 15 % 3 == 0) Plaster.BRASS.takeIf { dist(x, y) in 9.7f..10.9f } else Plaster.PLAIN }
    private val HALVES = hoop(9.2f, 11f, -1..0) { _, _, turn -> if (turn < 180) Plaster.PLAIN else Plaster.BRASS }

    // ── The knee ────────────────────────────────────────────────────────────

    private val BARREL = Mesh.voxels(-3..2, -3..2, -4..3, SIDES) { x, y, z -> if (dist(x, y) < 3f) (if (z == -4 || z == 3 || dist(x, y) < 1.4f) Plaster.PLAIN else Plaster.BRASS) else null }
    private val ARM = Mesh.voxels(-11..-1, -2..1, -2..1, SIDES) { x, y, z -> if (x <= -9) (if (abs(y + HALF) < 2 && abs(z + HALF) < 2) Plaster.PLAIN else null) else if (y in -1..0 || z in -1..0) Plaster.BRASS else null }
    /** What makes it open: a hammer, an hourglass, thorns, a lever. */
    private val MARKS = Joint.entries.associateWith { joint ->
        Mesh.voxels(-5..4, 2..12, -3..2, SIDES) { x, y, z ->
            val thin = x in -1..0 && z in -1..0
            when (joint) {
                Joint.STRUCK -> if (y in 8..11 && x in -5..3 && z in -2..1) (if (x <= -4) Plaster.BRASS else Plaster.PLAIN) else if (y < 8 && thin) Plaster.BRASS else null
                Joint.LATER -> { val w = abs(y - 7.5f) * 0.8f + 0.7f; if (y == 3 || y == 12) Plaster.BRASS.takeIf { dist(x, z) < 4.2f } else if (y in 4..11 && dist(x, z) < w.coerceAtMost(3.2f)) Plaster.PLAIN else if (y == 2 && thin) Plaster.BRASS else null }
                Joint.HURT -> if (y < 5) Plaster.BRASS.takeIf { dist(x, z) < 3.2f } else listOf(-4 to 0, 0 to 0, 3 to 0, 0 to -3, 0 to 2).firstOrNull { (a, b) -> x in a - 1 + (y - 5) / 4..a && z in b - 1 + (y - 5) / 4..b }?.let { Plaster.PLAIN }
                Joint.CLICK -> { val at = (y - 2) / 2; if (y >= 10 && x - at in -2..1 && z in -2..1) Plaster.PLAIN else if (y < 10 && x - at in -1..0 && z in -1..0) Plaster.BRASS else null }
            }
        }
    }

    /** Three little cut stones for the wheel: a dart, a fan, a drop. */
    private val CUTS = Facet.entries.associateWith { facet ->
        Mesh.voxels(-5..4, -6..5, -2..1, SIDES) { x, y, z ->
            val (a, edge) = abs(x + HALF) to (z == -2 || z == 1)
            val held = when (facet) {
                Facet.SWIFT -> a < (6 - y) * 0.42f && !(y < -2 && a < 1.5f)
                Facet.WIDE -> dist(x, y + 6) < 10f && a < (y + 7) * 0.62f
                Facet.QUIET -> if (y < 0) dist(x, y + 1) < 4.6f else a < (6 - y) * 0.7f
            }
            if (!held || edge && a > 2.4f) null else if (edge) Plaster.PLAIN else Plaster.BRASS
        }
    }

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

    private inline fun at(poses: PoseStack, x: Float, y: Float, z: Float, turn: org.joml.Quaternionf, draw: () -> Unit) {
        poses.pushPose()
        poses.translate(x, y, z)
        poses.mulPose(turn)
        draw()
        poses.popPose()
    }

    /** A ring moves the way it acts, whatever [age] it is; [lively] 0 → 1: how much. */
    fun ring(poses: PoseStack, collector: OrderedSubmitNodeCollector, bend: Bend, light: Int, age: Float, there: Float = 1f, white: Float = 0f, lively: Float = 1f) {
        fun one(mesh: Map<Identifier, Mesh>, glare: Float = 0f) = draw(poses, collector, mesh, light, there, maxOf(white, glare))
        poses.pushPose()
        when (bend) {
            // The second shakes after the first, half as much.
            Bend.ECHO -> for (k in 0..1) {
                val t = (age - k * 9) % 44
                val shake = if (t in 0f..12f) sin(t * 1.5f) * (1 - t / 12) / (k + 1) * lively else 0f
                at(poses, shake * 0.07f, 0f, if (k == 0) 0.1f else -0.12f, Axis.ZP.rotationDegrees(shake * 7)) {
                    if (k == 1) poses.scale(0.88f, 0.88f, 1f)
                    one(THIN)
                }
            }
            Bend.LEAP -> {
                val t = (age % 30) / 30f
                val hop = if (t < 0.5f) sin(t * 6.283f) * lively else 0f
                poses.translate(0f, hop * 0.16f, 0f)
                one(THIN)
                poses.translate(0f, hop * 0.1f, 0f)
                one(SPRUNG)
            }
            Bend.SPLIT -> {
                val open = (0.5f - 0.5f * kotlin.math.cos(age * 0.13f)) * lively
                for ((k, part) in THIRDS.withIndex()) { val a = Math.toRadians(90.0 + k * 120).toFloat(); at(poses, kotlin.math.cos(a) * open * 0.17f, sin(a) * open * 0.17f, 0f, org.joml.Quaternionf()) { one(part) } }
            }
            Bend.RETURN -> { poses.mulPose(Axis.ZP.rotationDegrees(150 * sin(age * 0.07f) * lively)); one(HOOK) }
            // It does nothing at all, and that is what it does.
            Bend.QUIET -> one(FELT)
            Bend.INVERT -> { val t = (age % 50) / 50f; poses.mulPose(Axis.XP.rotationDegrees(180 * me.vangoo.mysteries.client.render.smooth(t * 2.4f) * lively)); one(HALVES) }
        }
        poses.popPose()
    }

    /** The brass knee; [open] 0 → 1 bends it. */
    fun knee(poses: PoseStack, collector: OrderedSubmitNodeCollector, joint: Joint, light: Int, open: Float, there: Float = 1f, white: Float = 0f) {
        draw(poses, collector, BARREL, light, there, white)
        for (side in 0..1) at(poses, 0f, 0f, 0f, Axis.YP.rotationDegrees(side * 180f).mul(Axis.ZP.rotationDegrees(open * 62))) { draw(poses, collector, ARM, light, there, white) }
        at(poses, 0f, 0f, 0f, Axis.ZP.rotationDegrees(if (joint == Joint.CLICK || joint == Joint.STRUCK) -open * 55 else 0f)) { draw(poses, collector, MARKS.getValue(joint), light, there, white) }
    }

    fun facet(poses: PoseStack, collector: OrderedSubmitNodeCollector, facet: Facet, light: Int, there: Float = 1f, white: Float = 0f) = draw(poses, collector, CUTS.getValue(facet), light, there, white)

    fun stand(poses: PoseStack, collector: OrderedSubmitNodeCollector, light: Int, there: Float, white: Float) = draw(poses, collector, STAND, light, there, white)
    fun socket(poses: PoseStack, collector: OrderedSubmitNodeCollector, light: Int, there: Float) = draw(poses, collector, SOCKET, light, there, 0f)
    fun hat(poses: PoseStack, collector: OrderedSubmitNodeCollector, light: Int, there: Float) = draw(poses, collector, HAT, light, there, 0f)

    fun wobble(age: Float, seed: Int): Float = sin(age * 0.06f + seed * 1.9f)
}
