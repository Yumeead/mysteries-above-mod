package me.vangoo.mysteries.client.render

import com.mojang.math.Axis
import me.vangoo.mysteries.client.render.Dismantle.Parted
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.entity.state.EntityRenderState
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.core.BlockPos
import net.minecraft.util.LightCoordsUtil
import net.minecraft.util.RandomSource
import net.minecraft.world.entity.Entity
import net.minecraft.world.phys.Vec3
import org.joml.Vector3f
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Phase 0 of the White Tower plan (`docs/pathways/whitetower-rework-plan.md`, §9): plaster casts, things taken apart and the
 * living body in a mirror, stood in the world for the eye to judge. Throwaway: goes once the phases have the real figures.
 */
object TowerSpike {

    private class Cast(val state: EntityRenderState, val at: Vec3, val tall: Float, val known: Boolean, val ticks: Int) { var age = 0 }
    private class Part(val thing: Parted, val at: Vec3, val size: Float, val hang: Float, val yaw: Float?) { var age = 0 }
    private class Mirror(val body: Entity, val pull: Vec3?) { var age = 0 }

    private val casts = ArrayList<Cast>()
    private val parts = ArrayList<Part>()
    private var mirror: Mirror? = null

    @JvmStatic
    fun cast(state: EntityRenderState, at: Vec3, tall: Float, known: Boolean, ticks: Int) { casts += Cast(state, at, tall, known, ticks) }

    @JvmStatic
    fun item(stack: net.minecraft.world.item.ItemStack, at: Vec3, hang: Float) { Dismantle.item(stack)?.let { parts += Part(it, at, 0.7f, hang, null) } }

    @JvmStatic
    fun block(state: net.minecraft.world.level.block.state.BlockState, at: Vec3, hang: Float) { Dismantle.block(state)?.let { parts += Part(it, at, 0.7f, hang, 25f) } }

    @JvmStatic
    fun sign(power: String, at: Vec3, hang: Float) { parts += Part(Dismantle.sign(power), at, 0.7f, hang, null) }

    /** [pull]: where and how far the body in the mirror is pinched, in its own blocks. */
    @JvmStatic
    fun mirror(body: Entity?, pull: Vec3?) { mirror = body?.let { Mirror(it, pull) } }

    fun tick() {
        casts.removeAll { ++it.age > it.ticks + FALL }
        parts.removeAll { ++it.age > it.hang + 40 }
        mirror?.let { it.age++ }
    }

    fun clear() {
        casts.clear()
        parts.clear()
        mirror = null
    }

    fun submit(context: LevelRenderContext) {
        if (casts.isEmpty() && parts.isEmpty() && mirror == null) return
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val partial = mc.deltaTracker.getGameTimeDeltaPartialTick(false)
        val view = context.levelState().cameraRenderState
        val poses = context.poseStack()
        val collector = context.submitNodeCollector()
        for (cast in casts) {
            val age = cast.age + partial
            val light = LightCoordsUtil.getLightCoords(level, BlockPos.containing(cast.at.add(0.0, 0.5, 0.0)))
            cast.state.lightCoords = light
            val grown = smooth((age - 8) / 18f) * (1 - smooth((age - cast.ticks) / FALL))
            val known = if (cast.known) smooth((age - 30) / 14f) else 0f
            Casts.draw(poses, collector, view, cast.state, cast.at, Casts.Look(grown, known, cast.tall))
            dust(context, cast.at, cast.tall, age, age - cast.ticks, light)
        }
        for (part in parts) {
            val to = view.pos.subtract(part.at)
            poses.pushPose()
            poses.translate(-to.x, -to.y, -to.z)
            poses.mulPose(Axis.YP.rotation(atan2(to.x, to.z).toFloat()))
            part.yaw?.let { poses.mulPose(Axis.XP.rotationDegrees(18f)); poses.mulPose(Axis.YP.rotationDegrees(it)) }
            poses.scale(part.size, part.size, part.size)
            val near = if (part.age in 40..60) 2 else -1
            Dismantle.draw(poses, collector, part.thing, LightCoordsUtil.getLightCoords(level, BlockPos.containing(part.at)), part.age + partial, part.hang) { if (it == near) 1f else 0f }
            poses.popPose()
        }
        mirror?.let { draw(context, it, partial) }
    }

    /** Plaster dust: streams to where the feet will be, and comes off in crumbs when the cast falls. */
    private fun dust(context: LevelRenderContext, at: Vec3, tall: Float, age: Float, falling: Float, light: Int) {
        val mesh = Mesh()
        val r = RandomSource.create(at.hashCode().toLong())
        for (i in 0 until 46) {
            val (angle, far, start) = Triple(r.nextFloat() * 6.283f, 0.9f + r.nextFloat() * 1.3f, r.nextFloat() * 14)
            val size = (1 + r.nextInt(2)) / 32f
            val t = (age - start) / 12f
            if (t in 0f..1f) {
                val k = 1 - t * t
                val turn = angle + t * 1.4f
                val up = 0.03f + 0.25f * sin(t * 3.14f) * r.nextFloat() + t * t * tall * 0.35f * r.nextFloat()
                put(mesh, cos(turn) * (far * k + 0.18f), up, sin(turn) * (far * k + 0.18f), size)
            }
            val f = (falling - (i % 12)) / 12f
            if (f in 0f..1f) {
                val h = tall * (1 - (i % 12) / 12f) * r.nextFloat()
                val out = 0.2f + 0.35f * f
                put(mesh, cos(angle) * out, (h * (1 - f * f)).coerceAtLeast(0.02f), sin(angle) * out, size)
            }
        }
        if (mesh.isEmpty) return
        val camera = context.levelState().cameraRenderState.pos
        val poses = context.poseStack()
        poses.pushPose()
        poses.translate(at.x - camera.x, at.y - camera.y, at.z - camera.z)
        mesh.submit(poses, context.submitNodeCollector(), RenderTypes.entityCutout(Plaster.PLAIN), light)
        poses.popPose()
    }

    private fun put(mesh: Mesh, x: Float, y: Float, z: Float, size: Float) {
        mesh.box(x - size / 2, y - size / 2, z - size / 2, x + size / 2, y + size / 2, z + size / 2, 64f)
    }

    // ── The living body in a mirror ─────────────────────────────────────────

    private val frame = Mesh().apply {
        val (w, h, b, d) = listOf(W / 2, H / 2, 1.5f / 32, 1f / 32)
        fun bar(x0: Float, y0: Float, x1: Float, y1: Float, deep: Float = d) = box(x0, y0, -deep, x1, y1, deep, 16f, grain = 32f)
        bar(-w - b, -h - b, w + b, -h); bar(-w - b, h, w + b, h + b); bar(-w - b, -h, -w, h); bar(w, -h, w + b, h)
        for (x in listOf(-1, 1)) for (y in listOf(-1, 1)) bar(x * (w + b / 2) - b, y * (h + b / 2) - b, x * (w + b / 2) + b, y * (h + b / 2) + b, d * 1.6f)
        bar(-b, h + b, b, h + b * 3)
        bar(-b * 0.7f, -h - b - 0.2f, b * 0.7f, -h - b)
    }
    private val glass = Mesh().apply { box(-W / 2, -H / 2, -0.02f, W / 2, H / 2, -0.012f, 64f, rgb = 0x5C6468) }

    private fun draw(context: LevelRenderContext, shown: Mirror, partial: Float) {
        val mc = Minecraft.getInstance()
        val body = shown.body.takeIf { !it.isRemoved } ?: return
        val holder = mc.player ?: return
        val view = context.levelState().cameraRenderState
        val poses = context.poseStack()
        val collector = context.submitNodeCollector()
        val look = holder.getViewVector(partial)
        val side = look.cross(Vec3(0.0, 1.0, 0.0)).normalize()
        val rise = side.cross(look)
        val first = mc.options.cameraType.isFirstPerson
        val at = if (first) view.pos.add(look.scale(0.95)).subtract(side.scale(0.52)).subtract(rise.scale(0.16 + 0.8 * (1 - smooth((shown.age + partial) / 8f))))
            else holder.getPosition(partial).add(0.0, 1.35, 0.0).add(look.scale(0.55)).subtract(side.scale(0.35))
        val light = LightCoordsUtil.getLightCoords(holder.level(), BlockPos.containing(at))
        val back = holder.getEyePosition(partial).subtract(at)
        poses.pushPose()
        poses.translate(at.x - view.pos.x, at.y - view.pos.y, at.z - view.pos.z)
        poses.mulPose(Axis.YP.rotation(atan2(back.x, back.z).toFloat()))
        poses.mulPose(Axis.XP.rotation(-atan2(back.y, back.horizontalDistance()).toFloat()))
        frame.submit(poses, collector, RenderTypes.entityCutout(Plaster.BRASS), light)
        glass.submit(poses, collector, RenderTypes.entityCutout(Plaster.PLAIN), light)
        // What stands in the glass is the body as it is now, turned as it is turned to the holder, left for right, and thin as a print.
        val state = mc.entityRenderDispatcher.extractEntity(body, partial)
        state.shadowPieces.clear()
        val away = body.getPosition(partial).subtract(holder.getPosition(partial))
        val tall = body.bbHeight
        val fit = H * 0.86f / tall
        poses.translate(0f, -H * 0.43f, 0f)
        poses.scale(-fit, fit, fit * 0.05f)
        poses.mulPose(Axis.YP.rotation(-atan2(-away.x, -away.z).toFloat()))
        val pinch = shown.pull?.let { Casts.Pinch(Vector3f(0f, tall * 0.62f, 0f), Vector3f(it.x.toFloat(), it.y.toFloat(), it.z.toFloat()), tall * 0.34f) }
        Casts.put(poses, collector, view, state, Casts.Look(plaster = false, tall = tall, pinch = pinch))
        poses.popPose()
    }

    private const val FALL = 22f
    private const val W = 0.36f
    private const val H = 0.6f
}
