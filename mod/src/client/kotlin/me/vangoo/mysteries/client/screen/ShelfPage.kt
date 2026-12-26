package me.vangoo.mysteries.client.screen

import me.vangoo.domain.PathwayBranding
import me.vangoo.domain.entities.Pathway
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.MOD_ID
import me.vangoo.mysteries.ability.Ability
import me.vangoo.mysteries.client.beyonder.ClientAbilityState
import me.vangoo.mysteries.client.beyonder.ClientLibrary
import me.vangoo.mysteries.client.net.sendToServer
import me.vangoo.mysteries.client.render.GrimoireSkin
import me.vangoo.mysteries.client.render.MasteryFrame
import me.vangoo.mysteries.client.render.Plaster
import me.vangoo.mysteries.client.render.UiTheme
import me.vangoo.mysteries.client.render.blend
import me.vangoo.mysteries.client.render.smooth
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.TowerReadyPayload
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.whitetower.Library
import me.vangoo.mysteries.pathways.whitetower.Library.Degree
import me.vangoo.mysteries.pathways.whitetower.abilities.Imitation
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.network.chat.Component
import net.minecraft.util.FormattedCharSequence

/**
 * The book's «Бібліотека»: the White Tower's knowledge of other powers as a bookcase (plan, §4).
 *
 * Left, twenty-two spines, one to a pathway. A pathway nothing is known of is a thin blank cast; the more is known, the
 * thicker the volume, and the brass on it grows. Right, the volume open: a recess in plaster for every power of the pathway,
 * by Sequences. Empty: never met. A pale cast: seen. In colour: understood, and the brass round it closes as imitation teaches
 * it, with the percent beneath. The brass is whole: mastered, or one's own.
 *
 * A Polymath has a row of eight more beneath the bookcase: the powers held ready for imitation. A click on an understood
 * power puts it there, or takes it away.
 *
 * Under the hand each of them says what is to be done with it next.
 */
internal class ShelfPage(private val font: Font) {

    private class Spine(val pathway: Pathway, val powers: List<String>) {
        var x = 0; var floor = 0; var wide = 0
        val known get() = powers.count { it in ClientLibrary.powers }
        val share get() = if (powers.isEmpty()) 0f else powers.sumOf { ((ClientLibrary.powers[it]?.ordinal ?: -1) + 1) } / (powers.size * 3f)
    }

    private class Recess(val power: String, val x: Int, val y: Int)

    private var cx = 0; private var cy = 0; private var lw = 0; private var rx = 0; private var rw = 0; private var ch = 0
    private var built: Any? = null
    private var spines: List<Spine> = emptyList()
    private var recesses: List<Recess> = emptyList()
    private var rows: List<Pair<FormattedCharSequence, Int>> = emptyList()
    private var empty: List<FormattedCharSequence> = emptyList()
    private var opened = 0
    /** What the row of the ready takes off the bookcase. */
    private var low = 0
    private var scroll = 0
    private var over = 0

    fun layout(cx: Int, cy: Int, lw: Int, rx: Int, rw: Int, ch: Int) {
        this.cx = cx; this.cy = cy; this.lw = lw; this.rx = rx; this.rw = rw; this.ch = ch
        rebuild()
    }

    fun tick() {
        opened++
        if (built != state()) rebuild()
    }

    private fun state() = Triple(ClientLibrary.powers, ClientLibrary.ready, ClientAbilityState.roster?.sequence)

    private fun rebuild() {
        built = state()
        low = if ((ClientAbilityState.roster?.sequence?.level ?: 9) <= 6) READY_ROW else 0
        spines = ModPathways.all.map { pathway ->
            Spine(pathway, (9 downTo 0).flatMap { pathway.abilitiesFor(it) }.filter(Library::shelved).map { it.identity.id }.distinct())
        }
        if (chosen == null || spines.first { it.pathway.name == chosen }.known == 0) chosen = spines.maxByOrNull { it.known }?.takeIf { it.known > 0 }?.pathway?.name
        val boards = 2
        spines.chunked((spines.size + boards - 1) / boards).forEachIndexed { board, row ->
            val wide = row.map { if (it.known == 0) THIN else THIN + 3 + (5 * it.share + 0.5f).toInt() + (if (it.known > 0) 2 else 0) }
            var x = cx + 12 + (lw - 24 - wide.sum() - (row.size - 1) * 2).coerceAtLeast(0) / 2
            row.forEachIndexed { i, spine -> spine.x = x; spine.floor = boardAt(board); spine.wide = wide[i]; x += wide[i] + 2 }
        }
        open()
    }

    /** The top of the [board]-th board, and the room over it. */
    private fun boardAt(board: Int) = if (board == 0) cy + (ch - low) / 2 - 1 else cy + ch - low - 10
    private fun room() = (ch - low) / 2 - 14

    private fun open() {
        val spine = spines.firstOrNull { it.pathway.name == chosen }
        if (spine == null) {
            empty = font.split(tr("empty"), rw - 40)
            recesses = emptyList(); rows = emptyList()
            return
        }
        // By Sequences: the name to the left, its recesses in a row beside it.
        val left = rx + 12 + LABEL
        val across = ((rx + rw - 8 - left) / CELL).coerceAtLeast(1)
        val found = ArrayList<Recess>()
        val heads = ArrayList<Pair<FormattedCharSequence, Int>>()
        var y = 0
        for (level in 9 downTo 0) {
            val powers = spine.pathway.abilitiesFor(level).filter(Library::shelved).map { it.identity.id }.distinct()
            if (powers.isEmpty()) continue
            val name = font.split(Component.literal(spine.pathway.sequenceName(level)), LABEL - 6).take(2)
            name.forEachIndexed { i, line -> heads += line to y + (HOLE - name.size * 9) / 2 + i * 9 + 1 }
            powers.forEachIndexed { i, power -> found += Recess(power, left + i % across * CELL, y + i / across * tall()) }
            y += (powers.size + across - 1) / across * tall() + 3
        }
        over = (y - (ch - TOP - 4)).coerceAtLeast(0)
        scroll = scroll.coerceIn(0, over)
        recesses = found.map { Recess(it.power, it.x, cy + TOP + it.y - scroll) }
        rows = heads.map { it.first to cy + TOP + it.second - scroll }
    }

    /** A Polymath's recesses have the percent under them. */
    private fun tall() = if (low > 0) CELL + 6 else CELL

    /** [step] is a notch of the wheel; only a volume taller than the page moves. */
    fun scrollBy(step: Int) {
        scroll = (scroll + step * CELL).coerceIn(0, over)
        open()
    }

    fun click(x: Int, y: Int) {
        (readyAt(x, y) ?: recesses.firstOrNull { within(it, x, y) }?.power)?.let { power ->
            val put = power !in ClientLibrary.ready
            if (low == 0 || put && (ClientLibrary.powers[power] ?: Degree.SEEN) < Degree.UNDERSTOOD) return
            ModChannels.TOWER_READY.sendToServer(TowerReadyPayload(power))
            Minecraft.getInstance().soundManager.play(SimpleSoundInstance.forUI(ModSounds.PIECE_CLICK, if (put) 1.2f else 0.8f))
            return
        }
        val spine = spineAt(x, y)?.takeIf { it.known > 0 } ?: return
        if (spine.pathway.name == chosen) return
        chosen = spine.pathway.name
        opened = 0
        scroll = 0
        open()
    }

    private fun within(it: Recess, x: Int, y: Int) = y >= cy + TOP && y < cy + ch - 3 && x in it.x until it.x + HOLE && y in it.y until it.y + HOLE

    private fun readyX(i: Int) = cx + (lw - Library.READY * CELL + CELL - HOLE) / 2 + i * CELL
    private fun readyY() = cy + ch - low - 1
    private fun readyAt(x: Int, y: Int): String? =
        if (low == 0) null else ClientLibrary.ready.withIndex().firstOrNull { (i, _) -> x in readyX(i) until readyX(i) + HOLE && y in readyY() until readyY() + HOLE }?.value

    private fun spineAt(x: Int, y: Int): Spine? = spines.firstOrNull { x in it.x..it.x + it.wide && y in it.floor - room()..it.floor }

    // ── Frame ───────────────────────────────────────────────────────────────────

    fun draw(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        case(graphics)
        val over = spineAt(mouseX, mouseY)
        for (spine in spines) spine(graphics, spine, if (spine.pathway.name == chosen) 4 else if (spine === over && spine.known > 0) 2 else 0)
        val spine = spines.firstOrNull { it.pathway.name == chosen }
        if (spine == null) {
            var y = cy + ch / 2 - empty.size * 5
            for (line in empty) { graphics.centeredText(font, line, rx + rw / 2, y, UiTheme.argb(UiTheme.MUTED, 1f)); y += 11 }
        } else page(graphics, spine)

        if (over != null) graphics.setTooltipForNextFrame(font, if (over.known > 0) title(over) else tr("blank"), mouseX, mouseY)
        if (low > 0) for (i in 0 until Library.READY) {
            val power = ClientLibrary.ready.getOrNull(i)
            if (power == null) hollow(graphics, readyX(i), readyY()) else recess(graphics, Recess(power, readyX(i), readyY()), 1f)
        }
        (readyAt(mouseX, mouseY) ?: recesses.firstOrNull { within(it, mouseX, mouseY) }?.power)?.let { power ->
            val degree = ClientLibrary.powers[power] ?: return@let
            val name = (nameOf(power) ?: return@let).copy().withStyle { it.withColor(GrimoireSkin.readableAccent(PathwayBranding.liquidOf(Imitation.pathwayOf(power)?.name ?: "").packed)) }
            // What a power truly does is told only by a power understood.
            val told = if (degree == Degree.SEEN) emptyList() else font.split(describe(power), 210)
            graphics.setTooltipForNextFrame(font, listOf(name.visualOrderText) + font.split(state(power, degree), 210) + told, mouseX, mouseY)
        }
    }

    /** Boards of plaster on a dark back, brass along their edges. */
    private fun case(graphics: GuiGraphicsExtractor) {
        val (x, y, w, h) = listOf(cx + 5, cy + 5, lw - 10, ch - low - 10)
        graphics.fill(x, y, x + w, y + h, BACK)
        fun board(bx: Int, by: Int, bw: Int, bh: Int) = graphics.blit(RenderPipelines.GUI_TEXTURED, Plaster.PLAIN, bx, by, bx % 64f, by % 64f, bw, bh, bw, bh, 64, 64, DIM)
        board(x, y, w, 4); board(x, y, 4, h); board(x + w - 4, y, 4, h)
        for (i in 0..1) {
            val at = boardAt(i)
            board(x, at, w, 5)
            brass(graphics, x, at, w, 1)
            graphics.fill(x + 4, at + 5, x + w - 4, at + 7, 0x66000000)
        }
    }

    private fun brass(graphics: GuiGraphicsExtractor, x: Int, y: Int, w: Int, h: Int) = graphics.blit(RenderPipelines.GUI_TEXTURED, Plaster.BRASS, x, y, x % 16f, y % 16f, w, h, w, h, 16, 16)

    private fun spine(graphics: GuiGraphicsExtractor, spine: Spine, out: Int) {
        val floor = spine.floor
        val name = spine.pathway.name.hashCode()
        val tall = room() - 6 - Math.floorMod(name, 4) * 3 - (if (spine.known == 0) 9 else 0)
        val y = floor - tall - out
        val x = spine.x
        val w = spine.wide
        if (spine.known == 0) {
            graphics.blit(RenderPipelines.GUI_TEXTURED, Plaster.PLAIN, x, y, Math.floorMod(name, 64).toFloat(), 0f, w, tall, w, tall, 64, 64, GREY)
            graphics.fill(x + w - 1, y, x + w, floor, 0x50000000)
            return
        }
        val rgb = PathwayBranding.liquidOf(spine.pathway.name).packed
        for (i in 0 until w) {
            // Round, as a bound spine is.
            val t = (i + 0.5f) / w
            val lit = 0.42f + 0.5f * (1 - (t * 2 - 0.8f) * (t * 2 - 0.8f)).coerceIn(0f, 1f)
            graphics.fill(x + i, y, x + i + 1, floor, UiTheme.argb(blend(0x120E0B, rgb, lit * 0.8f), 1f))
        }
        val bands = 1 + (spine.share * 4).toInt()
        for (i in 0 until bands) {
            brass(graphics, x, y + 4 + i * 5, w, 2)
            if (i > 0) brass(graphics, x, floor - 3 - i * 5, w, 2)
        }
        val size = minOf(w, 12)
        val mid = y + tall / 2 - size / 2
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, AbilityBookScreen.emblemOf(spine.pathway.name), x + (w - size) / 2, mid, size, size, UiTheme.argb(GrimoireSkin.GOLD, 1f))
        if (out > 0) graphics.outline(x - 1, y - 1, w + 2, tall + 2, UiTheme.argb(GrimoireSkin.GOLD, if (out > 2) 0.9f else 0.45f))
    }

    private fun page(graphics: GuiGraphicsExtractor, spine: Spine) {
        val emblem = AbilityBookScreen.emblemOf(spine.pathway.name)
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, emblem, rx + 10, cy + 8, 18, 18, UiTheme.argb(accent(spine), 1f))
        graphics.text(font, title(spine), rx + 34, cy + 13, UiTheme.argb(accent(spine), 1f))
        graphics.enableScissor(rx, cy + TOP - 1, rx + rw, cy + ch - 3)
        for ((head, y) in rows) graphics.text(font, head, rx + 12, y, UiTheme.argb(UiTheme.MUTED, 1f))
        recesses.forEachIndexed { i, it -> recess(graphics, it, smooth((opened - i * 0.5f) / 6f)) }
        graphics.disableScissor()
    }

    private fun recess(graphics: GuiGraphicsExtractor, it: Recess, shown: Float) {
        val degree = ClientLibrary.powers[it.power]
        val (x, y) = it.x to it.y
        hollow(graphics, x, y)
        if (degree == null) return
        if (degree == Degree.MASTERED) {
            brass(graphics, x, y, HOLE, 1); brass(graphics, x, y + HOLE - 1, HOLE, 1); brass(graphics, x, y, 1, HOLE); brass(graphics, x + HOLE - 1, y, 1, HOLE)
        } else if (degree == Degree.UNDERSTOOD && low > 0) {
            MasteryFrame.draw(graphics, it.power, x, y, HOLE, MasteryFrame.of(it.power))
            if (y != readyY()) MasteryFrame.small(graphics, MasteryFrame.percent(it.power), x + HOLE / 2, y + HOLE + 1, UiTheme.argb(MasteryFrame.BRASS, shown))
        }
        MasteryFrame.sign(graphics, it.power, x + 1, y + 1, shown, pale = degree == Degree.SEEN)
        // A ribbon marks what is held ready.
        if (low > 0 && it.power in ClientLibrary.ready && it.y != readyY()) {
            graphics.fill(x + HOLE - 6, y - 1, x + HOLE - 3, y + 6, 0xFFB5322E.toInt())
            graphics.fill(x + HOLE - 5, y + 5, x + HOLE - 4, y + 6, HOLLOW)
        }
    }

    private fun hollow(graphics: GuiGraphicsExtractor, x: Int, y: Int) {
        graphics.fill(x, y, x + HOLE, y + HOLE, HOLLOW)
        graphics.fill(x, y, x + HOLE, y + 1, 0xFF0B0908.toInt())
        graphics.fill(x, y, x + 1, y + HOLE, 0xFF0B0908.toInt())
        graphics.fill(x + 1, y + HOLE - 1, x + HOLE, y + HOLE, 0xFF4A4239.toInt())
        graphics.fill(x + HOLE - 1, y + 1, x + HOLE, y + HOLE, 0xFF4A4239.toInt())
    }

    private fun title(spine: Spine): Component = Component.translatable("book.$MOD_ID.pathway.${spine.pathway.name.lowercase()}")
    private fun accent(spine: Spine) = GrimoireSkin.readableAccent(PathwayBranding.liquidOf(spine.pathway.name).packed)
    private fun tr(key: String) = Component.translatable("book.$MOD_ID.shelf.$key")

    companion object {
        /** The volume last opened, kept while the game runs. */
        private var chosen: String? = null

        fun nameOf(power: String): Component? = (ModPathways.ability(AbilityIdentity.of(power)) as? Ability)?.displayName

        private fun describe(power: String): Component {
            val id = AbilityIdentity.of(power)
            return (ModPathways.ability(id) as? Ability)?.description(Sequence(me.vangoo.mysteries.pathways.common.Notebook.levelOf(id))) ?: Component.empty()
        }

        /** Where [power] stands with the player, and what is to be done with it next. */
        fun state(power: String, degree: Degree): Component {
            val polymath = (ClientAbilityState.roster?.sequence?.level ?: 9) <= 6
            val key = when {
                ClientAbilityState.entry(power) != null -> "own"
                !Imitation.copyable(power) -> if (degree == Degree.SEEN) "seen_only" else "understood_only"
                degree == Degree.SEEN -> if (polymath) "seen" else "seen_only"
                degree == Degree.UNDERSTOOD -> if (polymath) "understood" else "understood_only"
                else -> "mastered"
            }
            return Component.translatable("book.$MOD_ID.shelf.state.$key", MasteryFrame.percent(power)).withColor(MasteryFrame.BRASS)
        }

        private const val THIN = 6
        private const val HOLE = 18
        private const val CELL = 20
        private const val LABEL = 84
        private const val TOP = 31
        private const val READY_ROW = 24
        private val BACK = 0xFF1C1713.toInt()
        private val HOLLOW = 0xFF15110E.toInt()
        private val DIM = 0xFFB9B0A2.toInt()
        private val GREY = 0xFF8F887C.toInt()
    }
}
