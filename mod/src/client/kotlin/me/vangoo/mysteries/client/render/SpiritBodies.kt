package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.vertex.PoseStack
import me.vangoo.mysteries.entity.SpiritDweller
import me.vangoo.mysteries.entity.SpiritDweller.Kind
import me.vangoo.mysteries.modId
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.entity.EntityRenderer
import net.minecraft.client.renderer.entity.EntityRendererProvider
import net.minecraft.client.renderer.entity.state.EntityRenderState
import net.minecraft.client.renderer.rendertype.RenderType
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.util.LightCoordsUtil
import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The bodies of those who live in the Spirit World ([SpiritDweller]). The two that swim are each one skin with no boxes in it
 * ([BodyMesh]); the lady, who stands on blocks, is a model of cubes ([SpiritLady]).
 *
 * | who | made of |
 * |---|---|
 * | Eye | a ball of glass with an iris in it and a bundle of nerves trailing behind; the pupil opens at the one it has noticed |
 * | jellyfish | a bell that beats, folds hanging under it, and tentacles thinning to a hair, with lights running down them; one reaches out and winds round its prey, the rest close in and sting |
 *
 * They are transparent the way a film is: clear where one looks straight through, dense at the edge. As one of
 * them takes notice its edge catches light, which is the warning.
 */
class SpiritBodies(context: EntityRendererProvider.Context) : EntityRenderer<SpiritDweller, SpiritBodies.State>(context) {

    private enum class Skin(override val x: Int, override val y: Int, override val w: Int, override val h: Int) : BodyMesh.Patch {
        EYE(0, 0, 192, 128), CORD(192, 0, 64, 128), BELL(0, 128, 128, 128),
    }

    class State : EntityRenderState() {
        var kind = Kind.EYE
        var shown = 0f
        var interest = 0f
        /** Ticks since it came for its prey; below zero it has not. */
        var hunt = -1f
        /** Relative to the body: the feet of its prey, or of the one it has noticed. */
        var prey: Vec3? = null
        var facing: Vec3 = Vec3(0.0, 0.0, 1.0)
        var drift: Vec3 = Vec3.ZERO
        var seed = 0
    }

    // The submitted writers run later in the frame, so every body needs meshes of its own until then.
    private val glass = HashMap<Int, BodyMesh>()
    private val lights = HashMap<Int, BodyMesh>()
    private val lady = SpiritLady(context)

    override fun createRenderState(): State = State()

    override fun affectedByCulling(entity: SpiritDweller): Boolean = false

    override fun extractRenderState(entity: SpiritDweller, state: State, partial: Float) {
        super.extractRenderState(entity, state, partial)
        state.kind = entity.kind
        val come = if (entity.kind == Kind.LADY) 1f else ease((entity.tickCount + partial) / SpiritDweller.APPEAR_TICKS)
        state.shown = come * (1 - ease((if (entity.leaving) entity.leaveAge + partial else 0f) / SpiritDweller.LEAVE_TICKS))
        state.interest = entity.interest
        state.hunt = if (entity.hunting) entity.huntAge + partial else -1f
        state.prey = entity.watcher?.getPosition(partial)?.subtract(state.x, state.y, state.z)
        state.facing = entity.facing(partial)
        state.drift = entity.drift
        state.seed = entity.id
        if (entity.isRemoved) forget(entity.id)
    }

    private fun forget(id: Int) {
        glass.remove(id)
        lights.remove(id)
    }

    override fun submit(state: State, poses: PoseStack, collector: SubmitNodeCollector, camera: CameraRenderState) {
        if (state.shown <= 0f) return
        if (state.kind == Kind.LADY) return lady.submit(state, poses, collector)
        if (glass.size > MOST_MESHES) { glass.clear(); lights.clear() }
        val film = glass.getOrPut(state.seed, ::BodyMesh).also(BodyMesh::clear)
        val glow = lights.getOrPut(state.seed, ::BodyMesh).also(BodyMesh::clear)
        val eye = camera.pos.subtract(state.x, state.y, state.z)
        if (state.kind == Kind.EYE) eye(state, film) else jellyfish(state, film, glow)

        poses.pushPose()
        nearer(poses, eye)
        val shown = state.shown
        val clear = if (state.kind == Kind.EYE) EYE_CLEAR else BELL_CLEAR
        // Later than everything of the usual order: a shader pack's sky is a painted sheet ([SpiritSea.submit]), and what is
        // clear must lie over it, or its depth cuts a black hole in it.
        val after = collector.order(1)
        after.submitCustomGeometry(poses, film()) { pose, buffer ->
            film.shade(pose, buffer, LightCoordsUtil.FULL_BRIGHT) { x, y, z, nx, ny, nz, dense ->
                val edge = edge(eye, x, y, z, nx, ny, nz)
                alpha(shown * near(eye, x, y, z) * max(abs(dense), clear + (EDGE_DENSE - clear) * edge * edge))
            }
        }
        // The edge flares as a warning, and is spent once the thing has come: up close it would only blind.
        val warning = state.interest * if (state.hunt < 0) 1f else 1 - 0.8f * ease(state.hunt / 20f)
        val lit = shown * (EDGE_IDLE + (EDGE_WARNS - EDGE_IDLE) * warning)
        after.submitCustomGeometry(poses, light()) { pose, buffer ->
            film.shade(pose, buffer, LightCoordsUtil.FULL_BRIGHT) { x, y, z, nx, ny, nz, dense ->
                // What lies behind the eye (its nerves) would shine right through the pupil.
                if (dense < 0) 0 else alpha(lit * near(eye, x, y, z) * edge(eye, x, y, z, nx, ny, nz).pow(3f - warning)) and 0xFF000000.toInt() or if (state.kind == Kind.EYE) EYE_LIGHT else BELL_LIGHT
            }
        }
        // What shines of itself is brightest where one looks straight at it, and has no edge at all. It goes
        // last: under a pack it writes depth even where it is dark, and would cut the film behind it.
        if (glow.size > 0) collector.order(2).submitCustomGeometry(poses, light()) { pose, buffer ->
            glow.shade(pose, buffer, LightCoordsUtil.FULL_BRIGHT) { x, y, z, nx, ny, nz, bright ->
                val core = 1 - edge(eye, x, y, z, nx, ny, nz)
                alpha(shown * near(eye, x, y, z, clear = 4.5) * bright * core * core) and 0xFF000000.toInt() or if (bright > HOT) STING_LIGHT else RUNNING_LIGHT
            }
        }
        poses.popPose()
    }

    /**
     * Nothing shows past the sheet a pack's sky is painted on ([SpiritSea.submit]), and these notice one from further than that.
     * So one far off is shrunk towards the eye: on the screen it stays where it was, and as large.
     */
    private fun nearer(poses: PoseStack, eye: Vec3) {
        if (!ShaderPacks.inUse) return
        val share = Minecraft.getInstance().options.effectiveRenderDistance * 16 * 0.3 / eye.length()
        if (share >= 1) return
        poses.translate(eye.x * (1 - share), eye.y * (1 - share), eye.z * (1 - share))
        poses.scale(share.toFloat(), share.toFloat(), share.toFloat())
    }

    /** 0 where the surface faces the eye, 1 where it turns away: how much of the film the sight passes through. */
    private fun edge(eye: Vec3, x: Float, y: Float, z: Float, nx: Float, ny: Float, nz: Float): Float {
        val (dx, dy, dz) = Triple(eye.x.toFloat() - x, eye.y.toFloat() - y, eye.z.toFloat() - z)
        return 1 - abs(dx * nx + dy * ny + dz * nz) / max(1e-4f, sqrt(dx * dx + dy * dy + dz * dz))
    }

    /** What is wound round one's own waist must not fill one's own screen. */
    private fun near(eye: Vec3, x: Float, y: Float, z: Float, clear: Double = 2.1): Float = ease(((eye.distanceTo(Vec3(x.toDouble(), y.toDouble(), z.toDouble())) - 0.5) / (clear - 0.5)).toFloat())

    // ── the Eye ─────────────────────────────────────────────────────────────

    private fun eye(s: State, film: BodyMesh) {
        val time = s.ageInTicks
        val (right, up) = frame(s.facing)
        val wide = 1.0 + 0.03 * sin(time * 0.11)
        val r = EYE_RADIUS * wide
        // The pupil widens as it takes notice and narrows to a point once it is here to stare.
        val opened = 0.84 + 0.2 * s.interest - if (s.hunt >= 0) 0.36 * ease(s.hunt / 20f) else 0.0
        val rows = 26
        val cols = 33
        val ball = BodyMesh.Grid(rows, cols)
        for (i in 0 until rows) for (j in 0 until cols) {
            val t = i / (rows - 1.0)
            val a = 2 * PI * j / (cols - 1)
            // The front bulges, as a cornea does.
            val bulge = 1 + 0.10 * (1 - t / 0.3).coerceIn(0.0, 1.0).pow(2)
            val out = right.scale(cos(a) * sin(t * PI)).add(up.scale(sin(a) * sin(t * PI))).add(s.facing.scale(cos(t * PI) * bulge))
            val v = t.pow(opened)
            ball.set(i, j, out.scale(r), Skin.EYE, j / (cols - 1.0), v, if (v < 0.34) 1.0 else 0.5 - 0.3 * t)
        }
        film.add(ball, closed = true)

        val back = s.facing.scale(-1.0)
        val trail = lag(s, 5.0)
        for (n in 0 until NERVES) {
            val a = 2 * PI * n / NERVES + s.seed
            val root = back.scale(r * 0.94).add(right.scale(cos(a) * 0.28)).add(up.scale(sin(a) * 0.28))
            val length = 4.2 + 1.6 * sin(a * 2.3 + s.seed)
            val nodes = (0..8).map { k ->
                val t = k / 8.0
                val spread = 0.25 + 0.9 * t
                val sway = sin(time * 0.07 + t * 5 + n * 1.7) * 0.55 * t
                BodyMesh.Node(
                    root.add(back.scale(length * t)).add(right.scale((cos(a) * spread + sway) * t)).add(up.scale((sin(a) * spread) * t + sway * 0.6 - 0.7 * t * t)).add(trail.scale(t * t)),
                    0.17 * (1 - 0.85 * t), 0.17 * (1 - 0.85 * t), 0.17 * (1 - 0.85 * t), t, -0.75 * (1 - t * t) - 0.01,
                )
            }
            film.tube(nodes, Skin.CORD, 4, 3) { _, _ -> up }
        }
    }

    // ── the jellyfish ───────────────────────────────────────────────────────

    private fun jellyfish(s: State, film: BodyMesh, glow: BodyMesh) {
        val time = s.ageInTicks + s.seed * 13
        val beat = (0.5 + 0.5 * sin(time * 0.085)).pow(2)
        val trail = lag(s, 7.0)
        fun rim(a: Double, t: Double): Vec3 {
            val turn = t * PI * 0.57
            val flutter = 0.35 * sin(a * 9 + time * 0.09) * t.pow(7)
            val r = BELL * sin(turn) * (1 - 0.17 * beat * t) + flutter
            return Vec3(cos(a) * r, BELL * 0.74 * cos(turn) * (1 + 0.12 * beat) + flutter * 0.5, sin(a) * r).add(trail.scale(0.10 * t))
        }
        // The bell, and a second film inside it.
        for ((size, dense) in listOf(1.0 to 0.0, 0.82 to 0.12)) {
            val rows = 15
            val cols = 41
            val dome = BodyMesh.Grid(rows, cols)
            for (i in 0 until rows) for (j in 0 until cols) {
                val t = i / (rows - 1.0)
                dome.set(i, j, rim(2 * PI * j / (cols - 1), t).scale(size), Skin.BELL, j / (cols - 1.0), t, dense + 0.5 * t.pow(10))
            }
            film.add(dome, closed = true)
        }
        // The folds of its mouth.
        for (n in 0 until 4) {
            val a = PI / 2 * n + 0.6
            val nodes = (0..9).map { k ->
                val t = k / 9.0
                val frill = 0.35 + 0.22 * sin(t * 21 + time * 0.08 + n)
                val sway = sin(time * 0.05 + t * 4 + n * 2) * t
                BodyMesh.Node(
                    Vec3(cos(a) * (0.9 + 0.5 * t) + sway * 0.8, BELL * 0.5 - 9.5 * t, sin(a) * (0.9 + 0.5 * t) + sway * 0.6).add(trail.scale(t * t * 0.8)),
                    frill * (1.25 - t), 0.14, 0.14, t, 0.10,
                )
            }
            film.tube(nodes, Skin.BELL, 4, 3) { t, _ -> Vec3(cos(a + t * 5), 0.0, sin(a + t * 5)) }
        }

        val prey = s.prey?.takeIf { s.hunt >= 0 }
        val chosen = prey?.let { p -> (0 until TENTACLES).maxBy { n -> val a = 2 * PI * n / TENTACLES; cos(a) * p.x + sin(a) * p.z } }
        val reach = ease(s.hunt / REACH_TICKS).toDouble()
        // Close enough, the others turn on the prey as well.
        val closing = if (prey == null) 0.0 else ease(((CLOSING - prey.length()) / 6).toFloat()).toDouble()
        for (n in 0 until TENTACLES) {
            val a = 2 * PI * n / TENTACLES
            val root = rim(a, 0.97)
            val length = 12.0 + 4.5 * sin(n * 2.4 + s.seed)
            fun hang(t: Double): Vec3 = Vec3(root.x * (1 - 0.3 * t), root.y - length * t, root.z * (1 - 0.3 * t))
                .add(sin(time * 0.045 + t * 5 + n) * 1.5 * t, 0.0, cos(time * 0.038 + t * 4.4 + n * 1.6) * 1.5 * t).add(trail.scale(t * t))

            val grasps = n == chosen
            val snaps = prey != null && !grasps && closing > 0
            // A lunge now and then, each in its own time.
            val lunge = if (snaps) max(0.0, sin(time * 0.29 + n * 2.1)).pow(3) else 0.0
            val steps = if (grasps) 24 else 16
            val nodes = (0..steps).map { k ->
                val t = k / steps.toDouble()
                var at = hang(t)
                if (grasps) at = at.lerp(winding(root, prey, t), reach)
                if (snaps) {
                    val mouth = prey.add(cos(a * 2 + 1) * (2.6 - 1.2 * lunge), 1.3 + 0.9 * sin(a * 3), sin(a * 2 + 1) * (2.6 - 1.2 * lunge))
                    val bow = root.lerp(mouth, t).add(0.0, 2.6 * sin(t * PI), 0.0)
                    at = at.lerp(bow, closing)
                }
                val w = if (grasps) 0.24 * (1 - t).pow(0.8) + 0.045 else 0.30 * (1 - t).pow(0.8) + 0.015
                BodyMesh.Node(at, w, w, w, t, if (grasps) 0.18 + 0.14 * reach else 0.18)
            }
            film.tube(nodes, Skin.CORD, 4, 2) { _, along -> if (abs(along.y) > 0.9) Vec3(1.0, 0.0, 0.0) else Vec3(0.0, 1.0, 0.0) }

            // Lights run down it, sooner and brighter the more it has taken notice; when it stings, one runs to the prey.
            // It gets there on the very tick of the pain, and the tentacle is a while in going dark after it.
            val stings = prey != null && prey.length() <= SpiritDweller.BITE_REACH + 1
            val turn = (s.hunt % SpiritDweller.BITE_TICKS) / SpiritDweller.BITE_TICKS
            val sting = (turn - STRIKES) / (1 - STRIKES)
            fun light(t: Double): Double {
                val run = ((t * 1.6 - time * (0.010 + 0.022 * s.interest) + n * 0.37) % 1.0 + 1.0) % 1.0
                val calm = (0.30 + 0.55 * s.interest) * exp(-abs(run - 0.5) * 22) * min(1.0, t * 5)
                return when {
                    !stings -> calm
                    sting >= 0 -> max(calm, exp(-(t - sting) * if (t > sting) 30 else -5))
                    else -> max(calm, exp(-turn * 7.0 - (1 - t) * 1.5))
                }
            }
            // Always a little outside the film, which hides what is within it.
            val lit = nodes.map { val b = light(it.v); val w = it.w * 1.08 + 0.02 + 0.22 * b; BodyMesh.Node(it.p, w, w, w, it.v, b) }
            glow.tube(lit, Skin.CORD, 4, 2) { _, along -> if (abs(along.y) > 0.9) Vec3(1.0, 0.0, 0.0) else Vec3(0.0, 1.0, 0.0) }
            // The drop of light it ends in.
            val tip = 0.07 + 0.08 * s.interest * (0.7 + 0.3 * sin(time * 0.2 + n))
            ball(glow, nodes.last().p, UP, tip, tip * 1.3, tip, 0.45 + 0.35 * s.interest)
        }
    }

    /** From the rim to the prey, then twice round their waist. */
    private fun winding(root: Vec3, prey: Vec3, t: Double): Vec3 {
        val start = Vec3(root.x - prey.x, 0.0, root.z - prey.z).normalize()
        fun round(u: Double): Vec3 {
            val turn = u * 2 * PI * 1.8
            val r = 0.52 + 0.10 * u
            return prey.add((start.x * cos(turn) - start.z * sin(turn)) * r, 0.55 + 0.45 * u, (start.z * cos(turn) + start.x * sin(turn)) * r)
        }
        if (t > TAUT) return round((t - TAUT) / (1 - TAUT))
        val k = t / TAUT
        return root.lerp(round(0.0), k).add(0.0, -1.4 * sin(k * PI), 0.0)
    }

    // ── shapes ──────────────────────────────────────────────────────────────

    /** A drop of light, as bright as [bright]. */
    private fun ball(into: BodyMesh, at: Vec3, facing: Vec3, rx: Double, ry: Double, rz: Double, bright: Double, rows: Int = 7, cols: Int = 13) {
        val (right, up) = frame(facing)
        val grid = BodyMesh.Grid(rows, cols)
        for (i in 0 until rows) for (j in 0 until cols) {
            val t = i / (rows - 1.0)
            val u = j / (cols - 1.0)
            val a = 2 * PI * (u - 0.5)
            val out = right.scale(sin(a) * sin(t * PI) * rx).add(facing.scale(cos(a) * sin(t * PI) * rz)).add(up.scale(cos(t * PI) * ry))
            grid.set(i, j, at.add(out), Skin.CORD, u, t, bright)
        }
        into.add(grid, closed = true)
    }

    /** What is to the right of one looking along [facing], and what is up. */
    private fun frame(facing: Vec3): Pair<Vec3, Vec3> {
        val right = facing.cross(UP).let { if (it.lengthSqr() < 1e-6) Vec3(1.0, 0.0, 0.0) else it.normalize() }
        return right to right.cross(facing)
    }

    /** What hangs behind a swimming body hangs further behind the faster it goes, and no further than [most]. */
    private fun lag(s: State, most: Double): Vec3 = s.drift.scale(-14.0).let { if (it.length() > most) it.normalize().scale(most) else it }

    private fun film(): RenderType = if (ShaderPacks.inUse) RenderTypes.entityTranslucent(SHEET) else RenderTypes.entityTranslucentEmissive(SHEET)

    /**
     * The program a pack has for [SpiritVisions.GLOW] gives every triangle one flat colour, and a light that fades along a
     * tentacle falls into splinters. Lightning's blends it; the depth it writes does no harm to what is drawn after the sky.
     */
    private fun light(): RenderType = if (ShaderPacks.inUse) RenderTypes.lightning() else SpiritVisions.GLOW

    private fun alpha(share: Float): Int = (share.coerceIn(0f, 1f) * 255).toInt() shl 24 or 0xFFFFFF

    private companion object {
        val SHEET = modId("textures/entity/spirit_dwellers.png")
        val UP = Vec3(0.0, 1.0, 0.0)

        const val MOST_MESHES = 12
        const val EYE_CLEAR = 0.16f
        const val BELL_CLEAR = 0.10f
        const val EDGE_DENSE = 0.85f
        const val EDGE_IDLE = 0.18f
        const val EDGE_WARNS = 0.75f
        const val EYE_LIGHT = 0xB89CFF
        const val BELL_LIGHT = 0xA8C4FF
        const val RUNNING_LIGHT = 0x9FE8FF
        const val STING_LIGHT = 0xFFF0FF
        /** Brighter than any light that only runs: that is a sting. */
        const val HOT = 0.86f
        /** The share of the time between two stings after which the next one sets out. */
        const val STRIKES = 0.6

        const val EYE_RADIUS = 1.5
        const val NERVES = 7
        const val BELL = 6.0
        const val TENTACLES = 9
        const val REACH_TICKS = 16f
        const val CLOSING = 15.0
        /** The share of the reaching tentacle that is on its way; the rest is wound round. */
        const val TAUT = 0.6

        fun ease(t: Float): Float = t.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
    }
}
