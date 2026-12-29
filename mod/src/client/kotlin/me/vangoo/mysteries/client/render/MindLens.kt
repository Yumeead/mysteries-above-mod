package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.buffers.GpuBuffer
import com.mojang.blaze3d.buffers.Std140Builder
import com.mojang.blaze3d.pipeline.BindGroupLayout
import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.shaders.UniformType
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.textures.FilterMode
import me.vangoo.mysteries.client.ClientOptions
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.payload.VisionaryShape
import me.vangoo.mysteries.net.payload.WorldEffectPayload
import me.vangoo.mysteries.net.payload.VisionaryShape.Mind.Lens
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.resources.Identifier
import net.minecraft.world.phys.Vec3
import org.lwjgl.system.MemoryStack
import java.util.Optional
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * The Visionary's lens: the whole frame redrawn for one player, every knob live — what a power of the mind does to
 * the one whose mind it is. The focus stays in colour with an oily film; round it the world greys; rings breathe out
 * of the focus at the heart's rate; a displaced double of the frame may lie over it; the edges darken; the view can
 * curl towards the focus. One [Lens] is one preset of all that, eased in, held and eased out.
 *
 * Not the vanilla post-effect slot (`sanity_*` and `death_sight` hold it) and not a JSON chain with baked uniforms:
 * a pass of the mod's own, a uniform block rewritten every frame (spike 0(a)). The frame's colour is copied
 * ([FrameCopy]) at the end of the main pass and drawn back over it through `post/mind_lens`, so the hand in first
 * person, drawn later, is untouched. Under a shader pack the pass never reaches the screen, and [hud] draws the
 * double instead: a veil with a clear round, a vignette and a tint.
 *
 * One lens at a time: the newest replaces whatever was on.
 */
object MindLens {

    /** Everything the shader is given at full strength. [echoSway]: the double sways rather than standing off. */
    private class Preset(
        val radius: Float = 0f, val grey: Float = 0f, val heartHz: Float = 1f, val ripple: Float = 0f,
        val vignette: Float = 0f, val echoX: Float = 0f, val echoY: Float = 0f, val echoAlpha: Float = 0f,
        val echoSway: Boolean = false, val iris: Float = 0f, val tintR: Float = 1f, val tintG: Float = 1f,
        val tintB: Float = 1f, val spiral: Float = 0f,
    )

    private val PRESETS: Map<Lens, Preset> = mapOf(
        // The Spectator's look: the one looked at stays in colour, the rest goes grey.
        Lens.FOCUS to Preset(radius = 0.18f, grey = 0.85f, heartHz = 1.2f, ripple = 0.6f, vignette = 0.5f, iris = 0.6f),
        // The victim's frenzy: red and rainbow pulsing at 2 Hz, the world's double swaying off and back.
        Lens.FRENZY to Preset(grey = 0.2f, heartHz = 2f, ripple = 3f, vignette = 0.8f, echoX = 0.014f, echoY = 0.004f,
            echoAlpha = 0.45f, echoSway = true, iris = 1f, tintR = 1.25f, tintG = 0.78f, tintB = 0.82f),
        // Before the dragon: the heart nearly stops, the edges go dark, the caster alone stays clear.
        Lens.AWE to Preset(radius = 0.22f, grey = 0.7f, heartHz = 0.45f, ripple = 0.5f, vignette = 1f, iris = 0.3f,
            tintR = 0.88f, tintG = 0.88f, tintB = 0.95f),
        // Calm: the colours come back, the heart slows, only a breath of the film is left.
        Lens.CALM to Preset(grey = 0.1f, heartHz = 0.6f, ripple = 0.3f, vignette = 0.15f, iris = 0.25f,
            tintR = 1.0f, tintG = 1.03f, tintB = 1.06f),
        // The trance: the view curls slowly towards the watch.
        Lens.TRANCE to Preset(radius = 0.12f, grey = 0.5f, heartHz = 0.8f, ripple = 1f, vignette = 0.6f, iris = 0.5f, spiral = 0.06f),
        // The blind spot one hides in: a little grey, a little dark, the others' glances sliding by.
        Lens.BLINDSPOT to Preset(grey = 0.35f, heartHz = 0.9f, ripple = 0.2f, vignette = 0.45f, echoX = 0.006f, echoAlpha = 0.25f),
        // The bottom of a dream: almost no colour, a slow heart, the world dim and far.
        Lens.DREAM to Preset(grey = 0.95f, heartHz = 0.5f, ripple = 0.4f, vignette = 1f, tintR = 0.8f, tintG = 0.85f, tintB = 0.95f),
        // A Polymath drawing a power out of somebody: they alone keep their colours.
        Lens.UNWIND to Preset(radius = 0.3f, grey = 0.32f, heartHz = 0.7f, vignette = 0.35f),
        // Contemplation: the world steps back a little, so that the light round the living stands out.
        Lens.CONTEMPLATION to Preset(grey = 0.45f, heartHz = 0.4f, vignette = 0.55f, tintR = 0.72f, tintG = 0.75f, tintB = 0.84f),
        // One's own soul knocked aside: the world leaps out of its place and comes back.
        Lens.STRUCK to Preset(grey = 0.55f, heartHz = 1f, vignette = 0.6f, echoX = 0.055f, echoY = 0.012f, echoAlpha = 0.6f, tintR = 0.9f, tintG = 0.95f, tintB = 1.05f),
        // Battle hypnosis: the world doubled and laid out of order, a film of rainbow over all of it.
        Lens.MIRROR to Preset(grey = 0.15f, heartHz = 1.4f, ripple = 0.8f, vignette = 0.35f, echoX = 0.03f, echoY = 0.012f,
            echoAlpha = 0.5f, iris = 0.75f, tintR = 0.96f, tintG = 1.0f, tintB = 1.08f),
    )

    private class Active(val lens: Lens, val focus: Int, val ticks: Int) {
        var age = 0
    }

    private var active: Active? = null

    /** For client game tests: the HUD double even without a shader pack, so the two can be shot side by side. */
    @JvmStatic
    var forceHud = false

    fun accept(payload: VisionaryShape.Mind) {
        val lens = Lens.entries.getOrNull(payload.detail) ?: return
        active = Active(lens, payload.to, payload.ticks)
    }

    /** For what the client itself knows the length of: round [focus], if nothing worse is on, till it is let go. */
    internal fun look(lens: Lens, focus: Int, ticks: Int) { if (active == null || active?.lens == lens) active = Active(lens, focus, ticks) }

    /** [lens] over the whole frame, asked for every tick it is wanted, till it is let go. Gives way to any other. */
    internal fun keep(lens: Lens) { if (active == null || active?.let { it.lens == lens && it.age >= it.ticks } == true) active = Active(lens, WorldEffectPayload.NO_ANCHOR, Int.MAX_VALUE / 2) }
    internal fun release(lens: Lens) { active?.takeIf { it.lens == lens && it.age < it.ticks }?.let { it.age = it.ticks } }

    fun tick() {
        val lens = active ?: return
        if (++lens.age >= lens.ticks + FADE_TICKS) active = null
    }

    fun clear() {
        active = null
    }

    fun register() {
        LevelRenderEvents.END_MAIN.register { if (!ShaderPacks.inUse) draw() }
        HudElementRegistry.attachElementBefore(VanillaHudElements.CROSSHAIR, modId("mind_lens")) { graphics, _ ->
            if (ShaderPacks.inUse || forceHud) hud(graphics)
        }
    }

    /** The knobs this frame: the preset eased in over [RISE_TICKS], held, eased out over [FADE_TICKS]. */
    private class Knobs(
        val focusX: Float, val focusY: Float, val radius: Float, val grey: Float, val heartHz: Float, val ripple: Float,
        val vignette: Float, val echoX: Float, val echoY: Float, val echoAlpha: Float, val iris: Float,
        val tintR: Float, val tintG: Float, val tintB: Float, val spiral: Float,
    )

    private fun knobs(): Knobs? {
        val lens = active ?: return null
        val mc = Minecraft.getInstance()
        val age = lens.age + mc.deltaTracker.getGameTimeDeltaPartialTick(false)
        val s = ease(minOf(age / RISE_TICKS, (lens.ticks + FADE_TICKS - age) / FADE_TICKS))
        if (s <= 0f) return null
        val p = PRESETS.getValue(lens.lens)
        // A gentler world for those who asked for less motion: the ripples and the sway at half.
        val motion = if (ClientOptions.reducedMotion) 0.5f else 1f
        val sway = if (p.echoSway) sin(seconds() * 2 * PI.toFloat() * p.heartHz * 0.5f) else 1f
        val (fx, fy, onScreen) = focus(lens.focus)
        return Knobs(
            focusX = fx, focusY = fy, radius = if (onScreen) p.radius else 0f,
            grey = p.grey * s, heartHz = p.heartHz, ripple = p.ripple * s * motion, vignette = p.vignette * s,
            echoX = p.echoX * sway * motion, echoY = p.echoY * sway * motion, echoAlpha = p.echoAlpha * s,
            iris = p.iris * s, tintR = 1 + (p.tintR - 1) * s, tintG = 1 + (p.tintG - 1) * s, tintB = 1 + (p.tintB - 1) * s,
            spiral = p.spiral * s * motion,
        )
    }

    /**
     * Where [entity]'s head is on screen, as the shader's coordinates (0 → 1, y up); the middle of the screen if
     * there is no such body. Behind the camera it is not on screen at all, and the clear round closes.
     */
    private fun focus(entity: Int): Triple<Float, Float, Boolean> {
        if (entity == WorldEffectPayload.NO_ANCHOR) return Triple(0.5f, 0.5f, true)
        val mc = Minecraft.getInstance()
        val body = mc.level?.getEntity(entity) ?: return Triple(0.5f, 0.5f, true)
        val partial = mc.deltaTracker.getGameTimeDeltaPartialTick(false)
        val head = body.getPosition(partial).add(0.0, body.bbHeight * HEAD_SHARE, 0.0)
        val camera = mc.gameRenderer.mainCamera()
        val forward = camera.forwardVector()
        val toward = head.subtract(camera.position())
        if (toward.dot(Vec3(forward.x().toDouble(), forward.y().toDouble(), forward.z().toDouble())) <= 0.0) return Triple(0.5f, 0.5f, false)
        val ndc = mc.gameRenderer.projectPointToScreen(head)
        return Triple((ndc.x * 0.5 + 0.5).toFloat(), (ndc.y * 0.5 + 0.5).toFloat(), true)
    }

    private val LAYOUT: BindGroupLayout = BindGroupLayout.builder()
        .withSampler("InSampler")
        .withUniform("MindLensConfig", UniformType.UNIFORM_BUFFER)
        .build()

    private val PIPELINE: RenderPipeline = RenderPipeline.builder(RenderPipelines.POST_PROCESSING_SNIPPET)
        .withLocation(modId("pipeline/mind_lens"))
        .withVertexShader(Identifier.withDefaultNamespace("core/screenquad"))
        .withFragmentShader(modId("post/mind_lens"))
        .withBindGroupLayout(LAYOUT)
        .build()

    private val SceneColor = FrameCopy(modId("mind_lens_scene"), "Mind lens scene") { Minecraft.getInstance().gameRenderer.mainRenderTarget().colorTexture }

    /** Four vec4s, std140. */
    private const val SIZE = 16 * 4
    private var buffer: GpuBuffer? = null
    private val start = System.nanoTime()

    /** Wall time, not ticks: the heart beats on in a paused frame as it would in a held breath. */
    private fun seconds(): Float = (System.nanoTime() - start) / 1e9f

    private fun draw() {
        val k = knobs() ?: return
        val target = Minecraft.getInstance().gameRenderer.mainRenderTarget()
        val out = target.colorTextureView ?: return
        SceneColor.capture()
        if (!SceneColor.ready) return
        val device = RenderSystem.getDevice()
        val ubo = buffer ?: device.createBuffer({ "Mind lens config" }, GpuBuffer.USAGE_UNIFORM or GpuBuffer.USAGE_COPY_DST, SIZE.toLong()).also { buffer = it }
        val encoder = device.createCommandEncoder()
        MemoryStack.stackPush().use { stack ->
            val data = Std140Builder.onStack(stack, SIZE)
                .putVec4(k.focusX, k.focusY, k.radius, k.grey)
                .putVec4(seconds(), k.heartHz, k.ripple, k.vignette)
                .putVec4(k.echoX, k.echoY, k.echoAlpha, k.iris)
                .putVec4(k.tintR, k.tintG, k.tintB, k.spiral)
                .get()
            encoder.writeToBuffer(ubo.slice(), data)
        }
        encoder.createRenderPass({ "Mind lens" }, out, Optional.empty()).use { pass ->
            pass.setPipeline(PIPELINE)
            RenderSystem.bindDefaultUniforms(pass)
            pass.setUniform("MindLensConfig", ubo)
            pass.bindTexture("InSampler", SceneColor.getTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR))
            pass.draw(3, 1, 0, 0)
        }
    }

    /**
     * The double under a shader pack, drawn over the world and under the HUD: a grey veil with a soft clear round at
     * the focus, a vignette that beats with the heart, and the lens's tint as a wash. No ripples, no echo, no spiral:
     * a GUI fill cannot bend the frame.
     */
    private fun hud(graphics: GuiGraphicsExtractor) {
        val k = knobs() ?: return
        val w = graphics.guiWidth()
        val h = graphics.guiHeight()
        val veil = (k.grey * VEIL_PEAK).coerceIn(0f, 1f)
        if (veil > 0f) {
            val colour = UiTheme.argb(0xFFFFFF, veil)
            if (k.radius <= 0f) {
                graphics.blit(RenderPipelines.GUI_TEXTURED, VEIL, 0, 0, 0f, 0f, w, h, 1, 1, 128, 128, colour)
            } else {
                // The clear round is the veil texture's middle; past its square the veil is solid.
                val r = (k.radius * h / VEIL_CLEAR).toInt()
                val cx = (k.focusX * w).toInt()
                val cy = ((1 - k.focusY) * h).toInt()
                graphics.blit(RenderPipelines.GUI_TEXTURED, VEIL, cx - r, cy - r, 0f, 0f, 2 * r, 2 * r, 128, 128, 128, 128, colour)
                val solid = UiTheme.argb(VEIL_GREY, veil)
                graphics.fill(0, 0, w, cy - r, solid)
                graphics.fill(0, cy + r, w, h, solid)
                graphics.fill(0, cy - r, cx - r, cy + r, solid)
                graphics.fill(cx + r, cy - r, w, cy + r, solid)
            }
        }
        val beat = (seconds() * k.heartHz) % 1f
        val knock = exp(-beat * 9f) + if (beat > KNOCK_GAP) 0.6f * exp(-(beat - KNOCK_GAP) * 9f) else 0f
        val dark = (k.vignette * (0.75f + 0.25f * knock)).coerceIn(0f, 1f)
        if (dark > 0f) graphics.blit(RenderPipelines.GUI_TEXTURED, VIGNETTE, 0, 0, 0f, 0f, w, h, 128, 128, 128, 128, UiTheme.argb(0xFFFFFF, dark))
        val warm = maxOf(k.tintR - 1f, 0f)
        if (warm > 0f) graphics.fill(0, 0, w, h, UiTheme.argb(FRENZY_WASH, (warm * (0.5f + 0.5f * knock)).coerceIn(0f, 0.5f)))
    }

    private fun ease(t: Float): Float = t.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

    /** Ticks a lens takes to come on, and to go once its term is over. */
    private const val RISE_TICKS = 6f
    private const val FADE_TICKS = 10f

    /** Where on a body the focus is held: a little under the top of the head. */
    private const val HEAD_SHARE = 0.85

    private val VEIL = modId("textures/gui/mind_veil.png")
    private val VIGNETTE = modId("textures/gui/mind_vignette.png")

    /** The veil texture's clear round reaches this share of its half-width. */
    private const val VEIL_CLEAR = 0.7f
    private const val VEIL_PEAK = 0.55f
    private const val VEIL_GREY = 0x70757D
    private const val FRENZY_WASH = 0xB0303C

    /** A heartbeat is two knocks: the second this far into the beat. */
    private const val KNOCK_GAP = 0.18f
}
