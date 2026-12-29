package me.vangoo.mysteries.client.hud

import me.vangoo.mysteries.client.ClientOptions
import me.vangoo.mysteries.client.HudMode
import me.vangoo.mysteries.client.render.UiTheme
import me.vangoo.mysteries.client.render.blend
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.pathways.tyrant.Anger
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements
import net.minecraft.client.DeltaTracker
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import kotlin.math.sin

/**
 * One's own anger, which one cannot see on one's own body: a small trident by the crosshair. Its three prongs are the three
 * stages, and light climbs up each in turn. Let out, all of it burns, and burns down with the time that is left; before a
 * crushing blow the points are white. In peace there is nothing of it.
 */
object AngerHud : HudElement {

    /** Which prong each pixel is of, 1..3 in the order they fill; `0`: the shaft. */
    private val TRIDENT = listOf(
        "......2......",
        ".1...222...3.",
        "111..222..333",
        ".1....2....3.",
        ".1....2....3.",
        ".1....2....3.",
        ".1....2....3.",
        ".11...2...33.",
        "..11..2..33..",
        "...1102033...",
        ".....000.....",
        "......0......",
        ".....000.....",
        "......0......",
        "......0......",
        "......0......",
    )
    /** The rows a prong is lit over, from its foot up to its point. */
    private const val FOOT = 9

    private var shown = 0f
    private var fresh = 0f
    private var temper = Anger.Temper(0)
    /** What was seen last, so that it goes out as it was and not all at once. */
    private var kept = temper
    private val flash = FloatArray(4)

    fun register() = HudElementRegistry.attachElementAfter(VanillaHudElements.CROSSHAIR, modId("anger"), this)

    fun clear() {
        shown = 0f
        fresh = 0f
        temper = Anger.Temper(0)
        flash.fill(0f)
    }

    fun tick() {
        val now = Minecraft.getInstance().player?.let(Anger::of) ?: return clear()
        if (now.bits != temper.bits) {
            // Going down by itself it does not call for attention; going up it does.
            if (now.stage > temper.stage || now.raging != temper.raging || now.charged != temper.charged || now.stage == temper.stage && now.part > temper.part) fresh = 1f
            if (now.stage > temper.stage) for (k in temper.stage + 1..now.stage) flash[k] = 1f
            temper = now
        }
        if (temper.bits != 0) kept = temper
        shown = (shown + if (temper.bits != 0) 0.15f else -0.08f).coerceIn(0f, 1f)
        fresh = (fresh - 0.02f).coerceAtLeast(0f)
        for (k in flash.indices) flash[k] = (flash[k] - 0.07f).coerceAtLeast(0f)
    }

    override fun extractRenderState(graphics: GuiGraphicsExtractor, delta: DeltaTracker) {
        val client = Minecraft.getInstance()
        if (shown <= 0.05f || client.gui.hud.isHidden() || ClientOptions.hud == HudMode.NEVER || client.player?.isSpectator != false) return
        val time = client.player!!.tickCount + delta.getGameTimeDeltaPartialTick(false)
        val pulse = if (ClientOptions.reducedMotion) 0.5f else 0.5f + 0.5f * sin(time * if (kept.raging) 0.55f else 0.3f)
        val alpha = shown * (0.62f + 0.38f * maxOf(fresh, if (kept.raging || kept.stage == 3) 1f else 0f))
        val left = graphics.guiWidth() / 2 + BESIDE
        val top = graphics.guiHeight() / 2 - TRIDENT.size / 2
        // Its shadow first, to be seen against the sky as well as in the dark.
        each { x, y, _ -> for ((dx, dy) in EDGES) if (TRIDENT.getOrNull(y + dy)?.getOrNull(x + dx).let { it == null || it == '.' }) graphics.dot(left + x + dx, top + y + dy, SHADOW, alpha * 0.55f) }
        each { x, y, prong ->
            val lit = when {
                kept.raging -> (TRIDENT.size - 1 - y) / TRIDENT.size.toFloat() < kept.part
                prong == 0 -> kept.stage > 0
                prong <= kept.stage -> true
                prong == kept.stage + 1 -> FOOT - y < kept.part * (FOOT + 1) - 0.5f
                else -> false
            }
            val point = y <= 2
            val colour = when {
                !lit -> if (prong == 0) 0x4A5A66 else 0x35434F
                kept.charged && point -> 0xFFFFFF
                kept.raging || kept.stage == 3 -> blend(0x2696BE, 0xCEFAFF, 0.35f + 0.65f * pulse)
                prong != 0 && prong <= kept.stage -> 0x7FDCEB
                else -> 0x4C9FB8
            }
            graphics.dot(left + x, top + y, blend(colour, 0xFFFFFF, flash[prong]), alpha)
        }
    }

    private inline fun each(act: (Int, Int, Int) -> Unit) {
        for ((y, row) in TRIDENT.withIndex()) for ((x, what) in row.withIndex()) if (what != '.') act(x, y, what - '0')
    }

    private fun GuiGraphicsExtractor.dot(x: Int, y: Int, rgb: Int, alpha: Float) = fill(x, y, x + 1, y + 1, UiTheme.argb(rgb, alpha))

    private const val BESIDE = 13
    private const val SHADOW = 0x070B10
    private val EDGES = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)
}
