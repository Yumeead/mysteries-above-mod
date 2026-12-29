package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.PrimitiveTopology
import com.mojang.blaze3d.pipeline.BlendFunction
import com.mojang.blaze3d.pipeline.ColorTargetState
import com.mojang.blaze3d.pipeline.DepthStencilState
import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.platform.CompareOp
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.textures.FilterMode
import com.mojang.blaze3d.vertex.DefaultVertexFormat
import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import me.vangoo.mysteries.modId
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.BindGroupLayouts
import net.minecraft.client.renderer.rendertype.RenderSetup
import net.minecraft.client.renderer.rendertype.RenderType
import net.minecraft.util.LightCoordsUtil
import net.minecraft.world.phys.Vec3
import kotlin.math.abs

/**
 * Bent air: a disc that shows the frame behind it displaced — the material of anything made of air
 * squeezed hard enough to bend light. The Fool's air bullet first; the Tyrant's wind blades and the
 * Door's opening are to take the same discs.
 *
 * ## Why the frame is copied
 *
 * A pass may not read the target it draws into, so the colour of the frame is copied ([captureColor])
 * once the solid entities are in it and before the translucent ones are drawn — which is when these
 * discs are. The shader reads the copy a little off from its own pixel; where the disc thins out it
 * lets the real frame through, so its edge never shows.
 *
 * ## Three shapes
 *
 * A [Kind.LENS] is the round itself: the scene behind it swells from its centre, as through a drop of
 * water, and a thin pale rim catches the light at its edge — what still shows where the scene behind
 * is even (open sky, a smooth wall). A [Kind.WAVE] is a ring of bent air running outwards — the shot
 * leaving the finger, the burst where it strikes: the disc's own [front] says how far out the ring is.
 * A [Kind.HAZE] is space itself uneasy: a patch with no edge where the scene wavers and pale veins wander, the
 * veins on the pixel grid; its [front] is where it stands in its loop, so it must come round to 0 smoothly.
 *
 * An [Kind.ARCH] and a [Kind.HOLE] are the air round a door's opening, dragged into it: not discs but flat patches on
 * the opening's own plane ([mouth]), a few pixels wide, their [front] the same looping clock. A [Kind.BLADE] is a sickle of
 * air on a plane of its own ([blade]): hard at its cutting edge, drawn out to nothing behind it and at its horns. A [Kind.GUST]
 * is a whole ring of it, standing on the ground ([gust]). A [Kind.SLASH] is one side of a blade that has two ([slash]).
 *
 * Smooth, not pixel-snapped — the one exception to the mod's pixel rule besides the light shaft: bent
 * air has no edge to put on the grid. Under a shader pack this shader is never run ([ShaderPacks]);
 * a caller draws the rim alone there instead.
 */
object Refraction {

    /**
     * The vanilla layouts of a fogged world pass plus one sampler for the frame's colour, a shader of
     * our own, plain translucency, both faces, depth tested but not written — reversed, as on all 26.x.
     */
    private fun pipeline(name: String, depth: CompareOp): RenderPipeline = RenderPipeline.builder()
        .withLocation(modId("pipeline/$name"))
        .withBindGroupLayout(BindGroupLayouts.GLOBALS)
        .withBindGroupLayout(BindGroupLayouts.MATRICES_PROJECTION)
        .withBindGroupLayout(BindGroupLayouts.FOG)
        .withBindGroupLayout(BindGroupLayouts.SAMPLER0)
        .withVertexShader(modId("core/refraction"))
        .withFragmentShader(modId("core/refraction"))
        .withVertexBinding(0, DefaultVertexFormat.ENTITY)
        .withPrimitiveTopology(PrimitiveTopology.QUADS)
        .withCull(false)
        .withDepthStencilState(DepthStencilState(depth, false))
        .withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT))
        .build()

    private val COLOR = modId("refraction_scene")

    /** `RenderType.create` is package-private; the access widener opens it. */
    private fun type(name: String, depth: CompareOp): RenderType = RenderType.create(
        "mysteries_above_$name",
        RenderSetup.builder(pipeline(name, depth))
            .withTexture("Sampler0", COLOR) { RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST) }
            .sortOnUpload()
            .createRenderSetup(),
    )

    val TYPE: RenderType = type("refraction", CompareOp.GREATER_THAN_OR_EQUAL)

    /** The same, through whatever stands before it. */
    val THROUGH: RenderType = type("refraction_through", CompareOp.ALWAYS_PASS)

    private val SceneColor = FrameCopy(COLOR, "Refraction scene") { Minecraft.getInstance().gameRenderer.mainRenderTarget().colorTexture }

    /** Whether a colour copy exists: before the first one the texture has no view, and binding it would throw. */
    val ready: Boolean get() = SceneColor.ready

    /** Copies the frame's colour as it stands — after the solid entities, before the discs are drawn. */
    fun captureColor() = SceneColor.capture()

    enum class Kind { LENS, WAVE, HAZE, ARCH, HOLE, BLADE, GUST, SLASH }

    /**
     * Writes one disc of bent air [radius] blocks across at [center], turned to the camera, bent with
     * [strength] (0 → 1) and rimmed in [rim]. For a [Kind.WAVE], [front] is how far out its ring has run,
     * as a share of [radius]; [tall] stretches the disc upwards. Positions go in relative to [camera].
     */
    fun disc(
        pose: PoseStack.Pose,
        buffer: VertexConsumer,
        camera: Vec3,
        center: Vec3,
        radius: Double,
        kind: Kind,
        strength: Float,
        rim: Int,
        front: Float = 1f,
        tall: Double = 1.0,
    ) {
        if (strength <= 0f || radius <= 0.0) return
        val (side, up) = facing(center, camera, radius)
        val at = center.subtract(camera)
        val color = (strength.coerceIn(0f, 1f) * 255).toInt() shl 24 or (rim and 0xFFFFFF)
        val shape = (front.coerceIn(0f, 1f) * FRONT_STEPS).toInt()
        for ((u, v) in CORNERS) {
            val p = at.add(side.scale(u.toDouble())).add(up.scale(v * tall))
            buffer.addVertex(pose, p.x.toFloat(), p.y.toFloat(), p.z.toFloat())
                .setColor(color)
                .setUv(u, v)
                .setUv1(kind.ordinal, shape)
                .setUv2(0, 0)
                .setNormal(0f, 0f, 1f)
        }
    }

    /**
     * The bent air round an opening: an arch with the middle of its threshold at [at], or a round hole with its middle
     * there; [across] and [up] are unit vectors along its plane. [phase] is the clock, 0 → 1 and round again.
     */
    fun mouth(pose: PoseStack.Pose, buffer: VertexConsumer, camera: Vec3, at: Vec3, across: Vec3, up: Vec3, kind: Kind, strength: Float, rim: Int, phase: Float) {
        if (strength <= 0f) return
        val o = at.subtract(camera)
        val color = (strength.coerceIn(0f, 1f) * 255).toInt() shl 24 or (rim and 0xFFFFFF)
        val clock = (phase.mod(1f) * FRONT_STEPS).toInt()
        for ((u, v) in if (kind == Kind.ARCH) ARCH_PATCH else HOLE_PATCH) {
            val p = o.add(across.scale(u.toDouble())).add(up.scale(v.toDouble()))
            buffer.addVertex(pose, p.x.toFloat(), p.y.toFloat(), p.z.toFloat())
                .setColor(color).setUv(u, v).setUv1(kind.ordinal, clock).setUv2(0, 0).setNormal(0f, 0f, 1f)
        }
    }

    /** A sickle of bent air with its middle at [at]: [across] and [up] are half of its patch each, and it cuts towards [up]. */
    fun blade(pose: PoseStack.Pose, buffer: VertexConsumer, camera: Vec3, at: Vec3, across: Vec3, up: Vec3, strength: Float, rim: Int, phase: Float) {
        if (strength <= 0f) return
        val o = at.subtract(camera)
        val color = (strength.coerceIn(0f, 1f) * 255).toInt() shl 24 or (rim and 0xFFFFFF)
        for ((u, v) in CORNERS) {
            val p = o.add(across.scale(u.toDouble())).add(up.scale(v.toDouble()))
            buffer.addVertex(pose, p.x.toFloat(), p.y.toFloat(), p.z.toFloat())
                .setColor(color).setUv(u, v).setUv1(Kind.BLADE.ordinal, (phase.mod(1f) * FRONT_STEPS).toInt()).setUv2(0, 0).setNormal(0f, 0f, 1f)
        }
    }

    /**
     * One side of a blade of air, wherever [at] says it lies: for a share of its length (-1 → 1, horn to horn) and of its depth (0 at
     * the cutting edge → 1 where it is torn off).
     */
    fun slash(pose: PoseStack.Pose, buffer: VertexConsumer, camera: Vec3, strength: Float, rim: Int, phase: Float, at: (Double, Double) -> Vec3) {
        if (strength <= 0f) return
        val color = (strength.coerceIn(0f, 1f) * 255).toInt() shl 24 or (rim and 0xFFFFFF)
        val clock = (phase.mod(1f) * FRONT_STEPS).toInt()
        fun put(i: Int, j: Int) {
            val (u, k) = i * 2.0 / SLASH_LONG - 1 to j / SLASH_DEEP.toDouble()
            val p = at(u, k).subtract(camera)
            buffer.addVertex(pose, p.x.toFloat(), p.y.toFloat(), p.z.toFloat())
                .setColor(color).setUv(u.toFloat(), k.toFloat()).setUv1(Kind.SLASH.ordinal, clock).setUv2(0, 0).setNormal(0f, 0f, 1f)
        }
        for (i in 0 until SLASH_LONG) for (j in 0 until SLASH_DEEP) { put(i, j); put(i + 1, j); put(i + 1, j + 1); put(i, j + 1) }
    }

    /** A wall of bent air in a ring round [at], [high] and leaning outwards, its foot [radius] from there. */
    fun gust(pose: PoseStack.Pose, buffer: VertexConsumer, camera: Vec3, at: Vec3, radius: Double, high: Double, strength: Float, rim: Int, phase: Float) {
        if (strength <= 0f) return
        val o = at.subtract(camera)
        val color = (strength.coerceIn(0f, 1f) * 255).toInt() shl 24 or (rim and 0xFFFFFF)
        fun put(i: Int, up: Float) {
            val a = i * 2 * Math.PI / GUST_STEPS
            val r = radius + up * high * 0.45
            buffer.addVertex(pose, (o.x + Math.cos(a) * r).toFloat(), (o.y + up * high).toFloat(), (o.z + Math.sin(a) * r).toFloat())
                .setColor(color).setUv(a.toFloat(), up).setUv1(Kind.GUST.ordinal, (phase.mod(1f) * FRONT_STEPS).toInt()).setUv2(0, 0).setNormal(0f, 0f, 1f)
        }
        for (i in 0 until GUST_STEPS) { put(i, 0f); put(i + 1, 0f); put(i + 1, 1f); put(i, 1f) }
    }

    /**
     * The rim of a disc alone, a hairline ring of light — what is left of the bent air where this shader
     * cannot run. For [net.minecraft.client.renderer.rendertype.RenderTypes.lightning].
     */
    fun rimOnly(pose: PoseStack.Pose, buffer: VertexConsumer, camera: Vec3, center: Vec3, radius: Double, argb: Int) {
        val (side, up) = facing(center, camera, radius)
        val steps = RIM_STEPS
        var last = center.add(up)
        for (i in 1..steps) {
            val angle = i * 2 * Math.PI / steps
            val next = center.add(side.scale(Math.sin(angle))).add(up.scale(Math.cos(angle)))
            pixelLine(pose, buffer, camera, last, next, argb)
            last = next
        }
    }

    /** A ring of light [wide] blocks across its band, its outer edge [radius] from [center], turned to the camera. */
    internal fun rim(pose: PoseStack.Pose, buffer: VertexConsumer, camera: Vec3, center: Vec3, radius: Double, wide: Double, argb: Int) {
        val (side, up) = facing(center, camera, 1.0)
        val at = center.subtract(camera)
        fun put(a: Double, r: Double) = at.add(side.scale(Math.sin(a) * r)).add(up.scale(Math.cos(a) * r)).let { buffer.addVertex(pose, it.x.toFloat(), it.y.toFloat(), it.z.toFloat()).setColor(argb).setLight(LightCoordsUtil.FULL_BRIGHT) }
        for (i in 0 until RIM_STEPS) {
            val (a, b) = i * 2 * Math.PI / RIM_STEPS to (i + 1) * 2 * Math.PI / RIM_STEPS
            put(a, radius); put(a, radius - wide); put(b, radius - wide); put(b, radius)
        }
    }

    /** Two axes of a disc [radius] blocks across at [center], square to the line from the camera. */
    private fun facing(center: Vec3, camera: Vec3, radius: Double): Pair<Vec3, Vec3> {
        val view = center.subtract(camera)
        var side = view.cross(UP)
        if (side.lengthSqr() < 1e-8) side = view.cross(if (abs(view.normalize().x) < 0.9) Vec3(1.0, 0.0, 0.0) else Vec3(0.0, 0.0, 1.0))
        side = side.normalize()
        val up = side.cross(view).normalize()
        return side.scale(radius) to up.scale(radius)
    }

    private val UP = Vec3(0.0, 1.0, 0.0)
    private val CORNERS = listOf(-1f to -1f, 1f to -1f, 1f to 1f, -1f to 1f)
    private val ARCH_PATCH = listOf(-0.8f to 0f, 0.8f to 0f, 0.8f to 2.3f, -0.8f to 2.3f)
    private val HOLE_PATCH = CORNERS.map { (u, v) -> u * 0.4f to v * 0.4f }

    /** How finely a wave's front is sent: the shader divides by the same number. */
    private const val FRONT_STEPS = 1024
    private const val RIM_STEPS = 24
    private const val GUST_STEPS = 56
    private const val SLASH_LONG = 16
    private const val SLASH_DEEP = 4
}
