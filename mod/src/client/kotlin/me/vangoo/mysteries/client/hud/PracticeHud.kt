package me.vangoo.mysteries.client.hud

import me.vangoo.mysteries.pathways.whitetower.abilities.Imitation
import me.vangoo.mysteries.MOD_ID
import me.vangoo.mysteries.client.ClientOptions
import me.vangoo.mysteries.client.render.BookAbilityIcons
import me.vangoo.mysteries.client.render.MasteryFrame
import me.vangoo.mysteries.client.render.UiTheme
import me.vangoo.mysteries.client.render.smooth
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.pathways.whitetower.Library
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements
import net.minecraft.client.DeltaTracker
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.network.chat.Component
import kotlin.math.roundToInt

/**
 * What a cast has just taught: where the copy left the palms stays its icon for a moment, in its frame of brass, and the part
 * that has been added flashes. The same when a power is understood, the frame still empty, and when it is mastered.
 */
object PracticeHud : HudElement {

    private class Shown(val power: String, val from: Float, val to: Float) {
        /** The copy itself is still flying off at first. */
        var age = -LATER
        val fresh = ((to - from) * Library.tries(power)).roundToInt()
        val words: Component = when {
            to >= 1f -> Component.translatable("hud.$MOD_ID.mastered")
            fresh <= 0 -> Component.translatable("hud.$MOD_ID.${if (Imitation.wearable(power)) "extracted" else "understood"}")
            (to * 100).roundToInt() == MasteryFrame.STUCK -> Component.translatable("hud.$MOD_ID.stuck")
            else -> Component.literal("${(to * 100).roundToInt()} %")
        }
    }

    private var shown: Shown? = null

    fun register() = HudElementRegistry.attachElementAfter(VanillaHudElements.CROSSHAIR, modId("practice"), this)

    /** The practice of [power] has come [from] one share [to] another; the same twice: it has only just been understood. */
    fun show(power: String, from: Float, to: Float) { shown = Shown(power, from, to) }

    fun tick() { shown?.let { if (++it.age > STAYS + FADE) shown = null } }

    fun clear() { shown = null }

    override fun extractRenderState(graphics: GuiGraphicsExtractor, delta: DeltaTracker) {
        val it = shown ?: return
        val mc = Minecraft.getInstance()
        if (mc.gui.hud.isHidden) return
        val age = it.age + delta.getGameTimeDeltaPartialTick(false)
        val alpha = smooth(age / 5f) * (1 - smooth((age - STAYS) / FADE))
        if (alpha < 0.05f) return
        val rise = if (ClientOptions.reducedMotion) 0 else ((1 - smooth(age / 6f)) * 4).roundToInt()
        val x = graphics.guiWidth() / 2 - SIZE / 2
        val y = graphics.guiHeight() / 2 + BELOW + rise
        graphics.fill(x, y, x + SIZE, y + SIZE, UiTheme.argb(0x15110E, 0.72f * alpha))
        if (!BookAbilityIcons.drawTexture(graphics, it.power, x + 3, y + 3, 16, alpha)) MasteryFrame.sign(graphics, it.power, x + 3, y + 3, alpha)
        // The new part comes in a little after the rest, white, and cools down to brass.
        val added = age >= COMES
        MasteryFrame.draw(graphics, it.power, x, y, SIZE, if (added) it.to else it.from, alpha, if (added) it.fresh else 0, 1 - smooth((age - COMES - 3) / 12f))
        graphics.centeredText(mc.font, it.words, x + SIZE / 2, y + SIZE + 3, UiTheme.argb(MasteryFrame.BRASS, alpha))
    }

    private const val SIZE = 22
    private const val BELOW = 24
    private const val LATER = 6
    private const val COMES = 7f
    private const val STAYS = 45
    private const val FADE = 12f
}
