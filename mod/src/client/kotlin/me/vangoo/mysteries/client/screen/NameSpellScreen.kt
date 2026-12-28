package me.vangoo.mysteries.client.screen

import me.vangoo.mysteries.MOD_ID
import me.vangoo.mysteries.client.net.sendToServer
import me.vangoo.mysteries.client.render.PowerSign
import me.vangoo.mysteries.client.render.UiTheme
import me.vangoo.mysteries.client.render.smooth
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.WorkshopHandPayload
import me.vangoo.mysteries.pathways.common.Notebook
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.AbstractButton
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.narration.NarrationElementOutput
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.InputWithModifiers
import net.minecraft.client.input.KeyEvent
import net.minecraft.network.chat.Component
import net.minecraft.world.item.component.WrittenBookContent

/**
 * The foot of the page a new spell has just been pressed into: its sign, drawn by the pen as one looks, and a line for its
 * name. Enter signs, and the spell is one's own; Escape leaves the book on the lectern as it is, to be come back to.
 */
class NameSpellScreen(code: String) : Screen(Component.translatable("workshop.$MOD_ID.name")) {

    private val power = Notebook.ART_PREFIX + code
    private var line: EditBox? = null
    private var seal: Seal? = null
    private var age = 0

    override fun init() {
        val box = EditBox(font, left + 32, 0, WIDE - 40, 10, title)
        box.setBordered(false)
        box.setTextShadow(false)
        box.setTextColor(UiTheme.argb(INK, 1f))
        box.setMaxLength(WrittenBookContent.TITLE_MAX_LENGTH)
        line?.let { box.value = it.value }
        line = addRenderableWidget(box)
        seal = addRenderableWidget(Seal(Component.translatable("workshop.$MOD_ID.sign")))
        box.setResponder { seal?.active = it.isNotBlank() }
        seal?.active = box.value.isNotBlank()
        setInitialFocus(box)
    }

    private val left: Int get() = (width - WIDE) / 2

    override fun tick() { age++ }

    private fun sign() {
        val name = line?.value?.trim().orEmpty()
        if (name.isEmpty()) return
        ModChannels.WORKSHOP_HAND.sendToServer(WorkshopHandPayload(WorkshopHandPayload.What.SIGN, name, 0))
        onClose()
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        if (event.isConfirmation && focused === line) { sign(); return true }
        return super.keyPressed(event)
    }

    override fun isPauseScreen(): Boolean = false

    /** The lectern stays in sight behind it. */
    override fun extractBackground(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
        val t = age + partialTick
        val top = height * 3 / 5 + ((1 - smooth(t / 7f)) * (height * 2 / 5)).toInt()
        line?.y = top + 12
        seal?.setPosition(left + WIDE - 10 - (seal?.width ?: 0), top + TALL - 15)
        // A leaf: lighter in the middle, its edges worn by a pixel here and there.
        for (row in 0 until TALL) {
            val (from, to) = nibble(row) to nibble(row + 57)
            graphics.fill(left + from, top + row, left + WIDE - to, top + row + 1, UiTheme.argb(if (row < 2 || row > TALL - 3) EDGE else PAPER, 1f))
            graphics.fill(left + from, top + row, left + from + 2, top + row + 1, UiTheme.argb(EDGE, 1f))
            graphics.fill(left + WIDE - to - 2, top + row, left + WIDE - to, top + row + 1, UiTheme.argb(EDGE, 1f))
        }
        for (i in 0 until 60) graphics.fill(left + 4 + i * 71 % (WIDE - 8), top + 3 + i * 37 % (TALL - 6), left + 5 + i * 71 % (WIDE - 8), top + 4 + i * 37 % (TALL - 6), UiTheme.argb(GRAIN, 1f))
        graphics.fill(left + 32, top + 23, left + WIDE - 10, top + 24, UiTheme.argb(FAINT, 0.7f))
        // The box shows its own hint only while nobody is about to write in it, and here somebody always is.
        if (line?.value.isNullOrEmpty()) graphics.text(font, title, left + 40, top + 12, UiTheme.argb(FAINT, 0.8f), false)
        val drawn = (t - 5) / 14f
        for (cell in PowerSign.of(power).cells) if (cell.order <= drawn) {
            val (x, y) = left + 9 + cell.x to top + 11 + cell.y
            graphics.fill(x + 1, y + 1, x + 2, y + 2, UiTheme.argb(GRAIN, 1f))
            graphics.fill(x, y, x + 1, y + 1, UiTheme.argb(ink(cell.rgb), 1f))
        }
    }

    /** The colours of a sign are of light; on paper they have to be of ink. */
    private fun ink(rgb: Int): Int = (rgb shr 1 and 0x7F7F7F) - (rgb shr 3 and 0x0F0F0F)

    private fun nibble(row: Int): Int = (row * 7919 xor (row * 31)).mod(5).let { if (it == 0) 1 else 0 }

    /** The word that puts one's hand to it. */
    private inner class Seal(word: Component) : AbstractButton(0, 0, font.width(word) + 4, 11, word) {
        override fun onPress(input: InputWithModifiers) = sign()

        override fun extractContents(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
            val colour = UiTheme.argb(if (active) WAX else FAINT, 1f)
            graphics.text(Minecraft.getInstance().font, message, x + 2, y + 1, colour, false)
            if (active && isHoveredOrFocused) graphics.fill(x + 2, y + 10, x + width - 2, y + 11, colour)
        }

        override fun updateWidgetNarration(output: NarrationElementOutput) = defaultButtonNarrationText(output)
    }

    private companion object {
        const val WIDE = 232
        const val TALL = 40
        const val PAPER = 0xE8DCBE
        const val EDGE = 0xC9B78E
        const val GRAIN = 0xDACBA6
        const val INK = 0x2E2118
        const val FAINT = 0x9A8864
        const val WAX = 0x8C2A2A
    }
}
