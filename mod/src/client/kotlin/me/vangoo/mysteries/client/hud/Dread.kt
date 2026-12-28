package me.vangoo.mysteries.client.hud

import com.mojang.blaze3d.PrimitiveTopology
import com.mojang.blaze3d.pipeline.BlendFunction
import com.mojang.blaze3d.pipeline.ColorTargetState
import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.vertex.DefaultVertexFormat
import me.vangoo.mysteries.client.ClientOptions
import me.vangoo.mysteries.client.beyonder.ClientAbilityState
import me.vangoo.mysteries.client.render.UiTheme
import me.vangoo.mysteries.client.screen.AbilityWheelScreen
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.payload.AbilityRosterPayload
import me.vangoo.mysteries.net.payload.SanityThreatPayload
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements
import net.minecraft.client.DeltaTracker
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.renderer.BindGroupLayouts
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.resources.Identifier
import net.minecraft.util.ARGB
import kotlin.math.pow

/**
 * The body's own warning that a deed costs sanity: the edges of the sight go dark with blood, and the heart hurries.
 *
 * | | when | what |
 * |---|---|---|
 * | threat | what one is about will cost, and can still be left ([SanityThreatPayload]) | the edges darken, vessels grow in from them, the heart beats ever faster |
 * | reminder | the picked power has just become one that costs, for want of spirituality; or such a one is looked at in the wheel | the same, faint; by itself it goes in [REMINDED] ticks |
 * | payment | sanity has been lost, whatever took it | one heavy beat, and the edges start with it |
 *
 * There is one heart, and [me.vangoo.mysteries.client.beyonder.SanityAmbience] keeps it: at the edge of sanity it beats slowly
 * by itself, and under a threat the same heart hurries. Slow: one is near the edge. Fast: one is about to pay.
 */
object Dread : HudElement {

    private var threat: SanityThreatPayload? = null
    private var threatAge = 0

    /** The card the wheel is open on. */
    private var weighed: AbilityRosterPayload.Entry? = null
    private var reminded = 0
    private var sinceReminded = RARELY
    private var wasCostly: String? = null

    private var level = 0f
    private var levelWas = 0f
    private var pulse = 0f
    private var pulseWas = 0f
    /** Since the last beat: a swell of blood runs along the vessels with it. */
    private var beatAge = SWELL
    /** Of the vessels' slow sway, which comes round every [SWAY] ticks. */
    private var swayAge = 0

    /** The last payment: how heavy, and how long ago. */
    private var paid = 0f
    private var paidAge = GONE
    private var struck = false

    fun register() = HudElementRegistry.attachElementBefore(VanillaHudElements.CROSSHAIR, modId("dread"), this)

    fun accept(payload: SanityThreatPayload) {
        threat = payload.takeIf { it.price > 0 }
        threatAge = 0
    }

    fun weigh(entry: AbilityRosterPayload.Entry?) { weighed = entry }

    /** So much sanity has gone. What trickles away for a long time is felt only now and then. */
    fun paid(amount: Int) {
        if (amount <= TRICKLE && paidAge < SELDOM) return
        paid = (0.35f + amount / 16f).coerceAtMost(1f)
        paidAge = 0
        struck = true
    }

    /** The heavy beat of a payment, once: how heavy; `null`: nothing has been paid. */
    fun takeStroke(): Float? = if (struck) paid.also { struck = false } else null

    /** How long from beat to beat under a threat; `null`: there is none. */
    fun beatPeriod(): Int? = if (level < 0.08f) null else (SLOW + (FAST - SLOW) * level).toInt()

    /** How loud the hurrying heart is. The sound is nearly all below 150 Hz: any quieter, and it is not heard at all. */
    val loudness: Float get() = 0.7f + 0.3f * level

    fun beat() {
        pulse = 1f
        beatAge = 0
    }

    fun clear() {
        threat = null
        weighed = null
        wasCostly = null
        reminded = 0
        sinceReminded = RARELY
        level = 0f
        levelWas = 0f
        paidAge = GONE
        struck = false
    }

    fun tick() {
        if (Minecraft.getInstance().player?.isAlive != true) return clear()
        threatAge++
        if (beatAge < SWELL) beatAge++
        swayAge = (swayAge + 1) % SWAY
        if (paidAge < SELDOM) paidAge++
        remind()
        val wanted = maxOf(threat?.let(::weight) ?: 0f, if (weighed?.let(ClientAbilityState::costsSanity) == true) WEIGHED else 0f, if (reminded > 0) FAINT else 0f)
        levelWas = level
        level += (wanted - level).coerceIn(-0.05f, 0.06f)
        pulseWas = pulse
        pulse *= 0.78f
    }

    /** Dearer is denser, and closer is denser still. */
    private fun weight(it: SanityThreatPayload): Float {
        val near = if (it.ticks > 0) it.near + (1 - it.near) * (threatAge / it.ticks.toFloat()).coerceAtMost(1f) else it.near
        return (0.5f + it.price / 40f).coerceAtMost(1f) * (0.45f + 0.55f * near)
    }

    private fun remind() {
        if (reminded > 0) reminded--
        if (sinceReminded < RARELY) sinceReminded++
        val costly = ClientAbilityState.selected?.takeIf { id -> ClientAbilityState.entry(id)?.let(ClientAbilityState::costsSanity) == true }
        if (costly != null && costly != wasCostly && sinceReminded >= RARELY) {
            reminded = REMINDED
            sinceReminded = 0
        }
        wasCostly = costly
    }

    override fun extractRenderState(graphics: GuiGraphicsExtractor, delta: DeltaTracker) {
        val gui = Minecraft.getInstance().gui
        // The wheel blurs whatever lies under it, and draws this over the blur itself.
        if (!gui.hud.isHidden && gui.screen() !is AbilityWheelScreen) draw(graphics, delta)
    }

    fun draw(graphics: GuiGraphicsExtractor, delta: DeltaTracker) {
        val partial = delta.getGameTimeDeltaPartialTick(false)
        val held = levelWas + (level - levelWas) * partial
        val since = paidAge + partial
        val stroke = if (paidAge >= GONE) 0f else paid * (since / RISE).coerceAtMost(1f) * (1 - ((since - RISE) / (GONE - RISE)).coerceIn(0f, 1f)).pow(1.3f)
        if (held < 0.01f && stroke < 0.01f) return
        val calm = ClientOptions.reducedMotion
        val knock = maxOf((pulseWas + (pulse - pulseWas) * partial) * held, stroke) * if (calm) 0.4f else 1f
        val (w, h) = graphics.guiWidth() to graphics.guiHeight()
        // With every beat the sight narrows: the edges come in from beyond the screen.
        val out = (h * 0.10f * (1 - if (calm) 0.5f else knock)).toInt()
        val wide = out * w / h
        fun over(pipeline: RenderPipeline, texture: Identifier, colour: Int) =
            graphics.blit(pipeline, texture, -wide, -out, 0f, 0f, w + wide * 2, h + out * 2, 1, 1, 1, 1, colour)
        over(RenderPipelines.GUI_TEXTURED, DARK, UiTheme.argb(0xFFFFFF, maxOf(held * (0.75f + 0.25f * knock), stroke * 0.9f)))
        // Not a colour: what the shader is to know of this moment.
        val much = maxOf(held, stroke * 0.8f)
        val swell = if (calm) 1f else ((beatAge + partial) / SWELL).coerceAtMost(1f)
        val sway = if (calm) 0f else (swayAge + partial) / SWAY % 1f
        over(VESSELS, VEINS, ARGB.colorFromFloat((much * 6).coerceAtMost(1f) * (0.75f + 0.25f * knock), (much + 0.12f).coerceAtMost(1f), swell, sway))
    }

    private val DARK: Identifier = modId("textures/gui/dread.png")
    private val VEINS: Identifier = modId("textures/gui/dread_veins.png")

    /** The interface's own textured pipeline with a fragment shader of ours. */
    private val VESSELS: RenderPipeline = RenderPipeline.builder()
        .withLocation(modId("pipeline/dread_veins"))
        .withBindGroupLayout(BindGroupLayouts.MATRICES_PROJECTION)
        .withBindGroupLayout(BindGroupLayouts.SAMPLER0)
        .withVertexShader(Identifier.withDefaultNamespace("core/position_tex_color"))
        .withFragmentShader(modId("core/dread_veins"))
        .withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
        .withPrimitiveTopology(PrimitiveTopology.QUADS)
        .withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT))
        .build()

    private const val SWELL = 12
    private const val SWAY = 200

    /** Ticks between beats: at the faintest threat, and at the gravest. */
    private const val SLOW = 22
    private const val FAST = 8

    private const val FAINT = 0.34f
    /** The wheel darkens everything already. */
    private const val WEIGHED = 0.5f
    private const val REMINDED = 50
    /** A reminder comes no oftener than this. */
    private const val RARELY = 200

    private const val TRICKLE = 2
    private const val SELDOM = 120
    private const val RISE = 2f
    private const val GONE = 30
}
