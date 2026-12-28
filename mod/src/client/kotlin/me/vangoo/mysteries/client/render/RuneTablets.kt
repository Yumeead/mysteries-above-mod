package me.vangoo.mysteries.client.render

import me.vangoo.mysteries.net.payload.TowerPayload
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.EnchantmentScreen
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.FontDescription
import net.minecraft.network.chat.Style
import net.minecraft.resources.Identifier
import net.minecraft.util.Util

/**
 * The enchanting table as a Reader of the White Tower sees it (plan, §7.2): beside each offer stands a tablet of plaster
 * with everything that offer holds, and its runes turn into words, letter after letter.
 */
object RuneTablets {

    private var offers: List<List<Component>> = emptyList()
    private var since = 0L

    fun accept(payload: TowerPayload.Runes) {
        if (payload.offers.map { row -> row.map { it.string } } == offers.map { row -> row.map { it.string } }) return
        offers = payload.offers
        since = Util.getMillis()
    }

    fun register() {
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen !is EnchantmentScreen) return@register
            offers = emptyList()
            ScreenEvents.afterExtract(screen).register { _, graphics, _, _, _ -> draw(graphics, (screen.width + WIDE) / 2 + 5, (screen.height - TALL) / 2 + 14) }
            ScreenEvents.remove(screen).register { offers = emptyList() }
        }
    }

    private fun draw(graphics: GuiGraphicsExtractor, left: Int, top: Int) {
        val font = Minecraft.getInstance().font
        val age = (Util.getMillis() - since) / 50f
        var free = top
        offers.forEachIndexed { slot, row ->
            if (row.isEmpty()) return@forEachIndexed
            val shown = smooth((age - slot * 3) / 7f)
            if (shown <= 0f) return@forEachIndexed
            val wide = row.maxOf { font.width(it) } + 12
            val tall = row.size * 10 + 7
            // Level with its offer, unless the one above has taken the place.
            val y = maxOf(free, top + slot * 19 + (19 - tall) / 2)
            free = y + tall + 3
            graphics.enableScissor(left, y - 1, left + (wide * shown).toInt() + 1, y + tall + 1)
            graphics.blit(RenderPipelines.GUI_TEXTURED, Plaster.BRASS, left, y, 0f, slot * 5f, wide, tall, wide, tall, 16, 16)
            graphics.blit(RenderPipelines.GUI_TEXTURED, Plaster.PLAIN, left + 1, y + 1, slot * 17f, slot * 9f, wide - 2, tall - 2, wide - 2, tall - 2, 64, 64)
            // The cut from the offer to its tablet.
            row.forEachIndexed { line, name -> letters(graphics, name.string, left + 6, y + 4 + line * 10, age - slot * 3 - 6 - line * 2) }
            graphics.disableScissor()
        }
    }

    /** The first [age] letters are read, the rest are still runes. */
    private fun letters(graphics: GuiGraphicsExtractor, name: String, x: Int, y: Int, age: Float) {
        val font = Minecraft.getInstance().font
        val read = (age * 1.4f).toInt().coerceIn(0, name.length)
        val done = name.take(read)
        graphics.text(font, done, x, y, INK, false)
        if (read < name.length) {
            val rest = Component.literal(name.drop(read).map { if (it.isLetter()) 'a' + it.code % 26 else it }.joinToString("")).withStyle(Style.EMPTY.withFont(GLYPHS))
            graphics.text(font, rest, x + font.width(done), y, FAINT, false)
        }
    }

    private val GLYPHS = FontDescription.Resource(Identifier.withDefaultNamespace("alt"))
    private const val WIDE = 176
    private const val TALL = 166
    private const val INK = 0xFF4A3820.toInt()
    private const val FAINT = 0xFF9C845A.toInt()
}
