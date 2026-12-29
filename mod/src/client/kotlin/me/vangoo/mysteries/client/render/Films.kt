package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.vertex.PoseStack
import me.vangoo.mysteries.client.render.Waters.Companion.ease
import me.vangoo.mysteries.client.render.arts.chance
import me.vangoo.mysteries.net.payload.TyrantShape.Clot
import me.vangoo.mysteries.pathways.tyrant.Film
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.model.EntityModel
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.entity.LivingEntityRenderer
import net.minecraft.client.renderer.entity.RenderLayerParent
import net.minecraft.client.renderer.entity.layers.RenderLayer
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.core.BlockPos
import net.minecraft.util.LightCoordsUtil
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.Vec3
import org.joml.Matrix4f
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin

/**
 * The film of water over a head ([Film]). It flies there as a clot, closes from below, and takes the shape of the very head it is
 * on, whosever that is: the head says itself how big it is. Bubbles come out of the mouth inside it. Whoever wears it sees none of
 * this, but the world through the water ([FilmLens]).
 */
object Films {

    private class Flight(val told: Clot, val from: Vec3) { var age = 0; val path = ArrayList<Vec3>() }

    /** [much]: how far it has closed, 0 → 1. */
    private class Worn { var much = 0f; var was = 0f; var age = 0; var falls = false }

    private val flights = ArrayList<Flight>()
    private val worn = HashMap<Int, Worn>()

    fun accept(payload: Clot) {
        val body = Minecraft.getInstance().level?.getEntity(payload.body) ?: return
        flights += Flight(payload, Billows.gathering(body, 1f))
    }

    fun clear() {
        flights.clear()
        worn.clear()
    }

    /** How deep in it the player themselves is. */
    internal fun own(partial: Float): Float = Minecraft.getInstance().player?.let { worn[it.id] }?.let { it.was + (it.much - it.was) * partial } ?: 0f

    fun tick() {
        val level = Minecraft.getInstance().level ?: return clear()
        flights.removeIf {
            it.path += place(it, 0f) ?: return@removeIf true
            ++it.age > Clot.FLIGHT + 1
        }
        for (body in level.entitiesForRendering()) if (body is LivingEntity && Film.covers(body)) worn.getOrPut(body.id, ::Worn)
        worn.entries.removeIf { (id, film) ->
            val body = level.getEntity(id)
            val on = body != null && Film.covers(body)
            film.age++
            film.was = film.much
            film.much = (film.much + if (on) 0.15f else -0.14f).coerceIn(0f, 1f)
            if (!on && !film.falls && body != null) {
                film.falls = true
                val r = level.random
                if (!Whips.firstPerson(body)) repeat(26) { Tides.fling(Vec3(body.x, body.eyeY, body.z).add((r.nextDouble() - 0.5) * 0.7, (r.nextDouble() - 0.3) * 0.6, (r.nextDouble() - 0.5) * 0.7), Vec3((r.nextDouble() - 0.5) * 0.12, 0.05 * r.nextDouble(), (r.nextDouble() - 0.5) * 0.12), body.y - 0.5, 0.06 + 0.06 * r.nextDouble()) }
            }
            if (on) film.falls = false
            body == null || !on && film.much <= 0f
        }
    }

    private fun place(flight: Flight, partial: Float): Vec3? {
        val prey = Minecraft.getInstance().level?.getEntity(flight.told.prey) ?: return null
        val q = ((flight.age + partial) / Clot.FLIGHT).toDouble().coerceIn(0.0, 1.0)
        val to = prey.getEyePosition(partial)
        return flight.from.lerp(to, q * q * (1.6 - 0.6 * q)).add(0.0, 0.35 * sin(PI * q), 0.0)
    }

    fun submit(context: LevelRenderContext) {
        if (flights.isEmpty()) return
        val client = Minecraft.getInstance()
        val level = client.level ?: return
        val camera = context.levelState().cameraRenderState.pos
        val partial = client.deltaTracker.getGameTimeDeltaPartialTick(false)
        for (flight in flights) {
            val at = place(flight, partial) ?: continue
            val age = (flight.age + partial).toDouble()
            // Into one's own eyes it comes until it would be a wall before them.
            if (at.distanceTo(camera) < 0.7) continue
            val left = 1 - ease((age - Clot.FLIGHT) / 1.5)
            Waters(at, camera).apply {
                globe(at, 0.25 * left, age * 3, tall = 0.9, thin = 0.4)
                val tail = flight.path.takeLast(5) + at
                if (tail.size > 2) strand(tail, age, run = 0.4, froth = { 0.55 }) { q -> 0.16 * left * q * q + 0.02 }
            }.submit(context.poseStack(), context.submitNodeCollector(), camera, LightCoordsUtil.getLightCoords(level, BlockPos.containing(at)))
        }
    }

    // ── On the head ─────────────────────────────────────────────────────────

    private class Look(val much: Float, val age: Float, val falls: Boolean, val seed: Int)

    private val LOOK: RenderStateDataKey<Look> = RenderStateDataKey.create { "mysteries_above:water_film" }

    @JvmStatic
    fun extract(entity: LivingEntity, state: LivingEntityRenderState, partial: Float) =
        state.setData(LOOK, worn[entity.id]?.let { Look(it.was + (it.much - it.was) * partial, it.age + partial, it.falls, entity.id) })

    class Layer<S : LivingEntityRenderState, M : EntityModel<in S>>(renderer: LivingEntityRenderer<*, S, M>) :
        @Suppress("UNCHECKED_CAST") RenderLayer<S, M>(renderer as RenderLayerParent<S, M>) {

        override fun submit(pose: PoseStack, collector: SubmitNodeCollector, light: Int, state: S, yRot: Float, xRot: Float) {
            val look = state.getData(LOOK) ?: return
            if (look.much <= 0f || state.isInvisible || ShaderPacks.shadowPass) return
            val head = head(pose) ?: return
            val age = look.age.toDouble()
            val radius = max(head.wide, head.long)
            val poses = PoseStack()
            poses.last().set(head.pose)
            poses.translate(head.middle.x, head.middle.y, head.middle.z)
            // A model hangs head down: turned over, the water closes over it from below as it should.
            poses.mulPose(com.mojang.math.Axis.XP.rotationDegrees(180f))
            poses.scale(head.wide / radius, 1f, head.long / radius)
            val eye = Matrix4f(poses.last().pose()).invert().transformPosition(Vector3f())
            val waters = Waters(Vec3.ZERO, Vec3(eye.x.toDouble(), eye.y.toDouble(), eye.z.toDouble()))
            val filled = if (look.falls) 1.0 else ease(look.much.toDouble())
            waters.globe(Vec3.ZERO, radius.toDouble(), age * 1.4, filled, head.tall / radius.toDouble(), thin = 0.95, square = SQUARE)
            if (filled > 0.8) for (i in 0 until BUBBLES) {
                // One after another, never all at once: a row of them would be teeth.
                val beat = age / 26 + (i + 0.6 * chance(i, 2, look.seed)) / BUBBLES
                val n = floor(beat).toInt()
                val t = beat - n
                // From the mouth up over the face to the crown, where they burst.
                val x = (0.2 * (chance(i, n, 3) - 0.5) + (0.28 * sin(t * 7 + i * 2.4) + 0.5 * (chance(i, n, 5) - 0.5)) * t) * radius * 2
                val y = (-0.45 + 1.4 * t) * head.tall
                waters.drop(Vec3(x, y, radius * (1.04 - 0.25 * ease((t - 0.7) / 0.3))), (0.03 + 0.045 * chance(i, n, 4)) * ease(t * 6) * (1 - ease((t - 0.85) / 0.15)), BUBBLE)
            }
            waters.submit(poses, collector, Vec3.ZERO, light, if (look.falls) look.much else 1f)
        }

        /** Where the head is now, and how big: the half of it each way, with the water over it. */
        private inner class Head(val pose: PoseStack.Pose, val middle: Vector3f, val wide: Float, val tall: Float, val long: Float)

        private fun head(pose: PoseStack): Head? {
            for (name in HEADS) {
                var at: PoseStack.Pose? = null
                val low = Vector3f(Float.MAX_VALUE)
                val high = Vector3f(-Float.MAX_VALUE)
                parentModel.root().visit(pose) { here, path, _, cube ->
                    if (!path.endsWith("/$name")) return@visit
                    if (at == null) at = here.copy()
                    low.min(Vector3f(cube.minX, cube.minY, cube.minZ))
                    high.max(Vector3f(cube.maxX, cube.maxY, cube.maxZ))
                }
                val found = at ?: continue
                fun half(a: Float, b: Float) = (b - a) / 32f + OVER
                return Head(found, Vector3f(low).add(high).div(32f), half(low.x, high.x), half(low.y, high.y), half(low.z, high.z))
            }
            return null
        }
    }

    /** What a head is called in the models of the game; the soft ones have none, and are all head. */
    private val HEADS = listOf("head", "cube", "body")
    /** How far off the skin the water stands: over a hat and hair. */
    private const val OVER = 0.085f
    /** 1 would be a ball. */
    private const val SQUARE = 0.5
    private const val BUBBLES = 6
    private const val BUBBLE = 0xE6FBFF
}
