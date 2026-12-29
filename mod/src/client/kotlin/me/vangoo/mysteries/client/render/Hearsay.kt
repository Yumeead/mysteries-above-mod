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
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.BindGroupLayouts
import net.minecraft.client.renderer.rendertype.RenderSetup
import net.minecraft.client.renderer.rendertype.RenderType
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.resources.ResourceKey
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.level.Level
import net.minecraft.world.phys.Vec3

/**
 * What the wind left at a far place shows to its owner (Tyrant, Seq. 6), and to no one else's eyes. The whole
 * place blows there for a moment, and it stands as a small eddy, which whirls up at every sound. Whoever is heard behind a wall is seen for a moment, an outline of
 * air (drawn by [SoulLight.Layer]); what no body made is a ring of bent air through the walls. The first sound after a quiet
 * comes with a gust from that side ([Breeze.gust]).
 */
object Hearsay {

    private class Ripple(val at: Vec3, val loud: Float) { var age = 0 }

    /** A body heard: [age] since the last sound of it, [there] how much of it is seen. */
    class Heard { var age = 0; var there = 0f }

    /** The eddy standing at [foot]: [turn] is how far it has gone round, [stir] how much the last sound still drives it. */
    private class Eddy(val foot: Vec3, val world: ResourceKey<Level>) {
        var age = 0
        var turn = 0f
        var stir = 0f
        var gone = -1
    }

    private val ripples = ArrayList<Ripple>()
    private val heard = HashMap<Int, Heard>()
    private val eddies = ArrayList<Eddy>()

    val bending: Boolean get() = ripples.isNotEmpty()

    fun heard(entity: Entity): Heard? = heard[entity.id]

    fun accept(payload: TyrantShape.Ripple) {
        val client = Minecraft.getInstance()
        val eye = client.player?.eyePosition ?: return
        eddies.filter { it.gone < 0 }.forEach { it.stir = 1f }
        if (payload.calls) Breeze.gust(payload.at, eye)
        val body = client.level?.getEntity(payload.body)
        // One who is not to be seen is not to be drawn either: of them there is only the ring at the feet.
        if (body is LivingEntity && !body.isInvisible) { heard.getOrPut(body.id) { Heard() }.age = 0; return }
        if (payload.at.distanceTo(eye) > SEEN) return
        // Steps come one on the heels of another: the ring before is let run on, but no more than a few at one place.
        if (ripples.count { it.at.distanceToSqr(payload.at) < 0.25 && it.age < 3 } == 0) ripples += Ripple(payload.at, payload.loud)
    }

    fun accept(payload: TyrantShape.Listen) {
        eddies.filter { it.gone < 0 }.forEach { it.gone = 0 }
        val client = Minecraft.getInstance()
        val level = client.level ?: return
        val body = client.player ?: return
        val at = payload.at ?: return
        // The whole place blows there, as it will blow from there when somebody comes.
        Breeze.gust(body.position(), at)
        // Off the wall that was looked at, and down to the floor when there is one near.
        val off = at.subtract(body.lookAngle.multiply(1.0, 0.0, 1.0).scale(0.45))
        val foot = Guides.floor(level, off, off.y)?.takeIf { off.y - it < 3 }?.let { Vec3(off.x, it, off.z) } ?: off
        eddies += Eddy(foot, level.dimension())
    }

    fun clear() {
        ripples.clear()
        heard.clear()
        eddies.clear()
    }

    fun tick() {
        ripples.removeIf { ++it.age > SPAN }
        heard.values.removeIf {
            it.there = if (++it.age <= HOLDS) (it.there + 0.34f).coerceAtMost(1f) else it.there - 0.05f
            it.there <= 0f
        }
        eddies.removeIf {
            it.age++
            it.turn += 0.22f + 0.4f * it.stir
            it.stir *= 0.93f
            it.gone >= 0 && ++it.gone > GOES
        }
    }

    /** What stays of the wind there. */
    private fun eddy(context: LevelRenderContext, level: ClientLevel, e: Eddy, partial: Float) {
        val camera = context.levelState().cameraRenderState.pos
        val age = e.age + partial
        val winds = Winds(context, level, Waters.lit(level, e.foot.add(0.0, 0.5, 0.0), e.foot.add(0.0, 1.0, 0.0)))
        val gone = if (e.gone < 0) 0.0 else ((e.gone + partial) / GOES).toDouble().coerceAtMost(1.0)
        val there = ease((age - COMES) / 16.0) * (1 - gone)
        val away = e.foot.distanceTo(camera)
        if (there > 0.02 && away < SEEN) {
            val turn = e.turn + (0.22f + 0.4f * e.stir) * partial
            val high = (1.5 + 0.5 * e.stir) * (0.4 + 0.6 * there) + 0.6 * gone
            // Narrow at the foot and open at the top, and it sways; let go, it opens and is no more.
            fun round(q: Double, a: Double) = (0.1 + (0.42 + 0.16 * e.stir) * q + 0.8 * gone * q).let { r ->
                e.foot.add(cos(a) * r + 0.12 * q * sin(age * 0.07), 0.05 + high * q, sin(a) * r + 0.12 * q * cos(age * 0.055))
            }
            // From afar a thread of it would be lost.
            val wide = ((0.17 + 0.006 * away) * (1 + 0.3 * e.stir)).toFloat()
            for (k in 0 until BANDS) {
                // Bands wound one over another, the lower the faster, each climbing a little as it goes round.
                val q = (k + 0.5) / BANDS
                winds.band(List(22) { i -> (i / 21.0).let { s -> round((q + 0.16 * (s - 0.5)).coerceIn(0.0, 1.0), turn * (1.5 - 0.6 * q) + k * 2.4 + s * 4.2) } }, wide * (0.6f + 0.6f * q.toFloat()), turn * 2, (there * (0.7 + 0.3 * e.stir)).toFloat())
            }
            // What it has picked up goes round in it, up and up.
            for (k in 0 until SCRAPS) ((age * (0.008 + 0.002 * (k % 3)) + k * 0.618) % 1.0).let { q ->
                winds.leaf(round(q, turn * (1.3 - 0.5 * q) + k * 2.1), (0.17 * there * sin(Math.PI * q)).toFloat(), turn * 0.5f + k, k)
            }
        }
        winds.submit()
    }

    fun submit(context: LevelRenderContext) {
        val client = Minecraft.getInstance()
        val level = client.level ?: return
        val camera = context.levelState().cameraRenderState.pos
        val partial = client.deltaTracker.getGameTimeDeltaPartialTick(false)
        for (e in eddies) if (e.world == level.dimension()) eddy(context, level, e, partial)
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

    /** How long a body heard stays in full sight before it fades, how long its outline runs out from it, and how long an eddy let go. */
    private const val HOLDS = 7
    internal const val ECHO = 14f
    private const val GOES = 16
    private const val SEEN = 96.0
    /** The gust is on its way there first. */
    private const val COMES = 14
    private const val BANDS = 6
    private const val SCRAPS = 7
    internal const val PALE = 0xDDF1F2
}
