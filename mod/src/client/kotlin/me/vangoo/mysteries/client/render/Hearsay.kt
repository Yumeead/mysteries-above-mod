package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.PrimitiveTopology
import com.mojang.blaze3d.pipeline.BlendFunction
import com.mojang.blaze3d.pipeline.ColorTargetState
import com.mojang.blaze3d.pipeline.DepthStencilState
import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.platform.CompareOp
import com.mojang.blaze3d.vertex.DefaultVertexFormat
import kotlin.math.cos
import kotlin.math.sin
import me.vangoo.mysteries.client.render.Waters.Companion.ease
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.payload.TyrantShape
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.BindGroupLayouts
import net.minecraft.client.renderer.rendertype.RenderSetup
import net.minecraft.client.renderer.rendertype.RenderType
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.world.phys.Vec3

/**
 * What the wind brings to one who listens to a far place (Tyrant, Seq. 6), and to no one else's eyes: each sound there is a ring
 * of bent air that runs out from where it was made, through whatever wall there is between; and a gust that comes from the
 * place to the ear now and then, to tell that it still listens.
 */
object Hearsay {

    private class Ripple(val at: Vec3, val loud: Float) { var age = 0 }

    private val ripples = ArrayList<Ripple>()
    private var place: Vec3? = null
    private var since = 0

    val bending: Boolean get() = ripples.isNotEmpty()

    fun accept(payload: TyrantShape.Ripple) {
        // Steps come one on the heels of another: the ring before is let run on, but no more than a few at one place.
        if (ripples.count { it.at.distanceToSqr(payload.at) < 0.25 && it.age < 3 } == 0) ripples += Ripple(payload.at, payload.loud)
    }

    fun accept(payload: TyrantShape.Listen) {
        place = payload.at
        since = 0
    }

    fun clear() {
        ripples.clear()
        place = null
    }

    fun tick() {
        since++
        ripples.removeIf { ++it.age > SPAN }
    }

    fun submit(context: LevelRenderContext) {
        val client = Minecraft.getInstance()
        val level = client.level ?: return
        val body = client.player ?: return
        val camera = context.levelState().cameraRenderState.pos
        val partial = client.deltaTracker.getGameTimeDeltaPartialTick(false)
        place?.let { at ->
            val age = (since % EVERY) + partial
            val t = age / RUNS
            if (t < 1 && at.distanceTo(camera) > 3) {
                val ear = body.getEyePosition(partial).add(body.getViewVector(partial).cross(Vec3(0.0, 1.0, 0.0)).let { if (it.lengthSqr() < 1e-4) Vec3.ZERO else it.normalize() }.scale(0.55)).add(body.getViewVector(partial).scale(1.1))
                val winds = Winds(context, level, Waters.lit(level, ear, ear.add(0.0, 0.5, 0.0)))
                val long = (5 / at.distanceTo(ear)).coerceAtMost(0.5)
                // It comes winding in: end on to the eye, straight strands of it would be a heap of sticks.
                val way = ear.subtract(at).normalize()
                val side = way.cross(Vec3(0.0, 1.0, 0.0)).let { if (it.lengthSqr() < 1e-4) Vec3(1.0, 0.0, 0.0) else it.normalize() }
                val over = side.cross(way)
                for (k in 0..2) winds.streaks({ q ->
                    val s = (ease(t.toDouble()) * (1 + long) - long * (1 - q)).coerceIn(0.0, 1.0)
                    val a = k * 2.1 + q * 4.2 + age * 0.25
                    val r = (0.12 + 0.09 * at.distanceTo(ear) * (1 - s)).coerceAtMost(1.5) * (0.7 + 0.2 * k)
                    at.lerp(ear, s).add(side.scale(cos(a) * r)).add(over.scale(sin(a) * r))
                }, 1, 0.0, 0.13f, age, sin(Math.PI * t).toFloat() * if (since < EVERY) 1f else 0.6f, since / EVERY + k, points = 36)
                winds.submit()
            }
        }
        if (ripples.isEmpty()) return
        val drawn = ripples.map { r ->
            val t = (r.age + partial) / SPAN
            // The further off, the greater: it has to be seen from where one stands.
            val size = (0.5 + 0.045 * r.at.distanceTo(camera)) * (0.6 + 0.9 * r.loud)
            Triple(r, t, size)
        }
        if (Refraction.ready && !ShaderPacks.inUse) context.submitNodeCollector().submitCustomGeometry(context.poseStack(), Refraction.THROUGH) { pose, buffer ->
            for ((r, t, size) in drawn) Refraction.disc(pose, buffer, camera, r.at, size * 1.25, Refraction.Kind.WAVE, (1 - t) * 0.95f, PALE, front = ease(t.toDouble() * 1.05).toFloat() * 0.85f)
        }
        // On an even wall the bending is not to be seen: its crest catches a little light, in pixels.
        crests(context, camera, drawn)
    }

    private fun crests(context: LevelRenderContext, camera: Vec3, drawn: List<Triple<Ripple, Float, Double>>) {
        context.submitNodeCollector().submitCustomGeometry(context.poseStack(), if (ShaderPacks.inUse) GLOW else RenderTypes.textBackgroundSeeThrough()) { pose, buffer ->
            for ((r, t, size) in drawn) for (ring in 0..1) {
                val q = t * 1.05 - ring * 0.2
                if (q <= 0) continue
                Refraction.rim(pose, buffer, camera, r.at, size * 1.06 * ease(q), size * 0.09 * (1 - 0.6 * t), argbOf(PALE, (if (ShaderPacks.inUse) 1.15f * (1 - t * t * t) else 1 - t) * (0.85f - 0.4f * ring) * (0.5f + 0.5f * r.loud)))
            }
        }
    }

    /** Under a shader pack a see-through background is a shadow on the wall. This is light, whatever stands before it. */
    internal val GLOW: RenderType = RenderType.create("mysteries_above_ripple_glow", RenderSetup.builder(
        RenderPipeline.builder()
            .withLocation(modId("pipeline/ripple_glow"))
            .withBindGroupLayout(BindGroupLayouts.MATRICES_PROJECTION)
            .withVertexShader("core/position_color")
            .withFragmentShader("core/position_color")
            .withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
            .withPrimitiveTopology(PrimitiveTopology.QUADS)
            .withCull(false)
            .withDepthStencilState(DepthStencilState(CompareOp.ALWAYS_PASS, false))
            .withColorTargetState(ColorTargetState(BlendFunction.LIGHTNING))
            .build()
            .let { ShaderPacks.assign(it, "BASIC") },
    ).createRenderSetup())

    private const val SPAN = 15
    private const val EVERY = 60
    private const val RUNS = 18f
    private const val PALE = 0xDDF1F2
}
