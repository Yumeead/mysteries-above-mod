package me.vangoo.mysteries.client.screen

import me.vangoo.mysteries.MOD_ID
import me.vangoo.mysteries.client.beyonder.ClientMemory
import me.vangoo.domain.PathwayBranding
import me.vangoo.mysteries.client.render.BookGlyphs
import me.vangoo.mysteries.client.render.GrimoireSkin
import me.vangoo.mysteries.client.render.UiTheme
import me.vangoo.mysteries.net.payload.RecollectionsPayload
import me.vangoo.mysteries.pathways.visionary.MemoryMaps
import me.vangoo.mysteries.pathways.visionary.Recollections
import me.vangoo.mysteries.pathways.visionary.Whereabouts.Place
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.PlayerFaceExtractor
import net.minecraft.client.gui.screens.inventory.InventoryScreen
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.util.FormattedCharSequence
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.SpawnEggItem
import net.minecraft.world.phys.Vec3
import java.util.UUID
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The book's «Пам'ять»: the Visionary's cards (Good Memory keeps a face, Telepathy fills it from the bottom of their
 * dream), shown only while there is at least one (Visionary plan, §8.10).
 *
 * Left, the remembered ones with their faces. Right, the chosen one: the portrait, then a row of tiles — one per thing
 * the dream gave up (home, grave, the day's steps, what they hold dear, their pathway, whom they fear) — and one big map
 * under them. The map is a compass rose round the reader (north up, the places in their true direction, farther out the
 * farther away, no numbers anywhere) or, for a home or a grave, the torn fragment of a vanilla-style map the server drew
 * of it. A place's map has the pin tile: the dream thread then leads there in the world.
 *
 * Built on change and twice a second, never in the frame; the book hands in its geometry and its sprite drawer.
 */
internal class MemoryPage(
    private val font: Font,
    private val sprite: (GuiGraphicsExtractor, Identifier, Int, Int, Int, Int) -> Unit,
    private val rowOn: Identifier,
    private val slot: Identifier,
) {
    private var cx = 0; private var cy = 0; private var lw = 0; private var rx = 0; private var rw = 0; private var ch = 0
    private var accent = UiTheme.ACCENT

    private enum class View { COMPASS, HOME, GRAVE }

    /** One tile of the row: what it shows, its words, and which map it opens (or the pin). */
    private class Tile(val kind: String, val tooltip: List<Component>, val view: View? = null, val item: ItemStack? = null)

    private var chosen: UUID? = null
    private var view: View
        get() = View.entries.firstOrNull { it.name == ClientMemory.shown } ?: View.COMPASS
        set(value) { ClientMemory.shown = value.name }
    private var scroll = 0
    private var built: List<RecollectionsPayload.Entry>? = null
    private var rows: List<Pair<RecollectionsPayload.Entry, FormattedCharSequence>> = emptyList()
    private var tiles: List<Tile> = emptyList()
    private var title: FormattedCharSequence = FormattedCharSequence.EMPTY
    private var subtitle: FormattedCharSequence = FormattedCharSequence.EMPTY
    private var unread: List<FormattedCharSequence> = emptyList()

    fun layout(cx: Int, cy: Int, lw: Int, rx: Int, rw: Int, ch: Int, accent: Int) {
        this.cx = cx; this.cy = cy; this.lw = lw; this.rx = rx; this.rw = rw; this.ch = ch; this.accent = accent
        rebuild()
    }

    val stale: Boolean get() = built !== ClientMemory.entries

    private fun entry(): RecollectionsPayload.Entry? = ClientMemory.entries.firstOrNull { it.card.id == chosen }

    fun rebuild() {
        val entries = ClientMemory.entries
        built = entries
        if (entries.none { it.card.id == chosen }) chosen = entries.firstOrNull()?.card?.id
        rows = entries.map { it to fit(Component.literal(it.card.name), lw - HEAD - 30 - font.width(stateOf(it).first)) }
        scroll = scroll.coerceIn(0, (rows.size - visibleRows()).coerceAtLeast(0))
        val entry = entry() ?: return
        val card = entry.card
        title = fit(Component.literal(card.name), rw - PORTRAIT - 24)
        subtitle = fit(kindOf(entry), rw - PORTRAIT - 24)
        val dream = card.dream
        // A map of a place this card does not have (another card, a new reading) falls back to the compass.
        if (placeOf(view) == null) view = View.COMPASS
        unread = if (dream == null) font.split(tr("unread"), rw - 20) else emptyList()
        tiles = buildList {
            add(Tile("compass", listOf(tr("compass")), View.COMPASS))
            if (dream == null) return@buildList
            dream.home?.let { add(Tile("home", listOf(tr("home"), where(it)), View.HOME, ItemStack(Items.BED.red()))) }
            dream.grave?.let { add(Tile("grave", listOf(tr("grave"), where(it)), View.GRAVE, ItemStack(Items.SKELETON_SKULL))) }
            if (dream.trail.size > 1) add(Tile("trail", listOf(tr("trail")), null, ItemStack(Items.LEATHER_BOOTS)))
            dream.treasure?.let { id ->
                val item = Identifier.tryParse(id)?.let { BuiltInRegistries.ITEM.getOptional(it).orElse(null) } ?: return@let
                val stack = ItemStack(item)
                add(Tile("treasure", listOf(tr("treasure", stack.hoverName)), null, stack))
            }
            dream.pathway?.let { add(Tile("pathway", listOf(tr("pathway", pathwayName(it)), tr("stronger.${dream.stronger.coerceIn(-1, 1) + 1}")))) }
            dream.fear?.let { add(Tile("fear", listOf(tr("fear", it.name)))) }
            if (view != View.COMPASS) add(Tile("pin", listOf(tr("pin"))))
        }
    }

    fun refresh(tick: Int) {
        if (tick % 10 == 0) rebuild()
    }

    fun click(x: Int, y: Int) {
        if (x in cx until cx + lw && y >= listTop()) {
            val row = rows.getOrNull(scroll + (y - listTop()) / ROW)?.takeIf { (y - listTop()) / ROW < visibleRows() } ?: return
            if (chosen != row.first.card.id) view = View.COMPASS
            chosen = row.first.card.id
            rebuild()
            return
        }
        val tile = tileAt(x, y) ?: return
        when {
            tile.kind == "pin" -> placeOf(view)?.let { ClientMemory.pinned = if (ClientMemory.pinned == it) null else it }
            tile.view != null -> view = tile.view
            else -> return
        }
        rebuild()
    }

    fun scrollBy(mouseX: Double, step: Int) {
        if (mouseX < rx) scroll = (scroll + step).coerceIn(0, (rows.size - visibleRows()).coerceAtLeast(0))
    }

    // ── Frame ───────────────────────────────────────────────────────────────────

    fun draw(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val top = listTop()
        val shown = rows.drop(scroll).take(visibleRows())
        shown.forEachIndexed { i, (row, _) ->
            val y = top + i * ROW
            if (row.card.id == chosen) sprite(graphics, rowOn, cx + 3, y, lw - 10, ROW - 1)
            else if (mouseX in cx + 3 until cx + lw - 7 && mouseY in y until y + ROW - 1) {
                graphics.outline(cx + 3, y, lw - 10, ROW - 1, UiTheme.argb(UiTheme.ACCENT_DEEP, 1f))
            }
            face(graphics, row.card.id, row.card.player, row.card.kind, row.face, cx + 6, y + (ROW - HEAD) / 2, HEAD)
            if (row.card.dream != null) BookGlyphs.draw(graphics, "memory", cx + lw - 20, y + (ROW - 9) / 2, UiTheme.argb(accent, 1f))
        }
        val entry = entry()
        if (entry != null) drawCard(graphics, entry, mouseX, mouseY)
        graphics.nextStratum()

        shown.forEachIndexed { i, (row, name) ->
            val y = top + i * ROW
            val on = row.card.id == chosen
            graphics.text(font, name, cx + HEAD + 12, y + (ROW - font.lineHeight) / 2, UiTheme.argb(if (on) UiTheme.TEXT else UiTheme.MUTED, 1f))
            val (state, rgb) = stateOf(row)
            graphics.text(font, state, cx + lw - 24 - font.width(state), y + (ROW - font.lineHeight) / 2, UiTheme.argb(rgb, 1f))
        }
        if (entry == null) return
        val hx = rx + PORTRAIT + 16
        graphics.text(font, title, hx, cy + 10, UiTheme.argb(accent, 1f))
        graphics.text(font, subtitle, hx, cy + 22, UiTheme.argb(UiTheme.MUTED, 1f))
        var y = mapTop() + 4
        for (line in unread) { graphics.text(font, line, rx + 10, y, UiTheme.argb(UiTheme.MUTED, 1f)); y += LINE }
        if (view == View.COMPASS) {
            val (mx, my, size) = mapBox()
            graphics.centeredText(font, tr("north"), mx + size / 2, my + 7, UiTheme.argb(INK, 0.9f))
        } else if (ClientMemory.map(mapKey(entry, view)) == null) {
            val (mx, my, size) = mapBox()
            graphics.centeredText(font, tr("fading"), mx + size / 2, my + size / 2 - 4, UiTheme.argb(INK, 0.8f))
        }
        tileAt(mouseX, mouseY)?.let { graphics.setComponentTooltipForNextFrame(font, it.tooltip, mouseX, mouseY) }
    }

    private fun drawCard(graphics: GuiGraphicsExtractor, entry: RecollectionsPayload.Entry, mouseX: Int, mouseY: Int) {
        val card = entry.card
        sprite(graphics, slot, rx + 6, cy + 6, PORTRAIT + 4, PORTRAIT + 4)
        val body = bodyOf(card.id) as? LivingEntity
        if (body != null && !card.dead) {
            val size = (PORTRAIT * 0.85f / maxOf(body.bbHeight, body.bbWidth, 0.5f)).roundToInt()
            InventoryScreen.extractEntityInInventoryFollowsMouse(
                graphics, rx + 8, cy + 8, rx + 8 + PORTRAIT, cy + 8 + PORTRAIT, size, 0.0625f, mouseX.toFloat(), mouseY.toFloat(), body,
            )
        } else {
            face(graphics, card.id, card.player, card.kind, entry.face, rx + 8 + (PORTRAIT - FACE) / 2, cy + 8 + (PORTRAIT - FACE) / 2, FACE)
        }

        tiles.forEachIndexed { i, tile ->
            val x = tileX(i); val y = tileY(i)
            val on = tile.view == view || (tile.kind == "pin" && ClientMemory.pinned != null && ClientMemory.pinned == placeOf(view))
            sprite(graphics, if (on) rowOn else slot, x, y, TILE, TILE)
            if (!on && mouseX in x until x + TILE && mouseY in y until y + TILE) graphics.outline(x, y, TILE, TILE, UiTheme.argb(UiTheme.ACCENT_DEEP, 1f))
            val ix = x + (TILE - 16) / 2; val iy = y + (TILE - 16) / 2
            when {
                tile.item != null -> graphics.item(tile.item, ix, iy)
                tile.kind == "pathway" -> card.dream?.pathway?.let {
                    graphics.blitSprite(RenderPipelines.GUI_TEXTURED, AbilityBookScreen.emblemOf(it, EMBLEM), ix, iy, 16, 16, UiTheme.argb(pathwayRgb(it), 1f))
                }
                tile.kind == "fear" -> card.dream?.fear?.let { face(graphics, it.id, it.player, it.kind, entry.fearFace, ix, iy, 16) }
                else -> BookGlyphs.draw(graphics, tile.kind, x + (TILE - 9) / 2, y + (TILE - 9) / 2, UiTheme.argb(if (on) UiTheme.TEXT else accent, 1f))
            }
        }
        if (card.dream == null && view == View.COMPASS && bodyOf(card.id) == null) return
        when (view) {
            View.COMPASS -> drawCompass(graphics, entry)
            View.HOME, View.GRAVE -> drawFragment(graphics, entry, view)
        }
    }

    /**
     * North up, the reader at the centre, every remembered place in its true direction and the farther out the farther
     * away (a log scale: next door and across the world both fit). The rings are only the paper's guide lines.
     */
    private fun drawCompass(graphics: GuiGraphicsExtractor, entry: RecollectionsPayload.Entry) {
        val (mx, my, size) = mapBox()
        graphics.blit(RenderPipelines.GUI_TEXTURED, PAPER, mx, my, 0f, 0f, size, size, 128, 128, 128, 128)
        val c = mx + size / 2; val m = my + size / 2
        val radius = size / 2 - 12
        val self = Minecraft.getInstance().player ?: return
        val here = self.level().dimension().identifier().toString()
        for (ring in RINGS) dottedCircle(graphics, c, m, (radius * scale(ring)).roundToInt(), INK, 0.35f)

        fun at(pos: Vec3): Pair<Int, Int> {
            val dx = pos.x - self.x; val dz = pos.z - self.z
            val r = radius * scale(sqrt(dx * dx + dz * dz))
            val a = atan2(dz, dx)
            return (c + cos(a) * r).roundToInt() to (m + sin(a) * r).roundToInt()
        }
        val dream = entry.card.dream
        val trail = dream?.trail.orEmpty().filter { it.dimension == here }.map { at(Vec3.atCenterOf(it.pos)) }
        dottedPath(graphics, trail, TRAIL, 0.85f)
        dream?.home?.takeIf { it.dimension == here }?.let { val (x, y) = at(Vec3.atCenterOf(it.pos)); icon(graphics, ItemStack(Items.BED.red()), x, y, it) }
        dream?.grave?.takeIf { it.dimension == here }?.let { val (x, y) = at(Vec3.atCenterOf(it.pos)); icon(graphics, ItemStack(Items.SKELETON_SKULL), x, y, it) }
        bodyOf(entry.card.id)?.let { body ->
            val (x, y) = at(body.position())
            face(graphics, entry.card.id, entry.card.player, entry.card.kind, entry.face, x - 5, y - 5, 10)
        }
        selfMarker(graphics, c, m)
    }

    /** The server's drawing of a home or a grave: its torn fragment, the place at its heart, the day's steps over it. */
    private fun drawFragment(graphics: GuiGraphicsExtractor, entry: RecollectionsPayload.Entry, view: View) {
        val (mx, my, size) = mapBox()
        val place = placeOf(view) ?: return
        val texture = ClientMemory.map(mapKey(entry, view))
        if (texture == null) {
            graphics.blit(RenderPipelines.GUI_TEXTURED, PAPER, mx, my, 0f, 0f, size, size, 128, 128, 128, 128)
            return
        }
        graphics.blit(RenderPipelines.GUI_TEXTURED, texture, mx, my, 0f, 0f, size, size, MemoryMaps.SIZE, MemoryMaps.SIZE, MemoryMaps.SIZE, MemoryMaps.SIZE)
        val span = (MemoryMaps.SIZE * MemoryMaps.SCALE).toDouble()
        fun at(x: Double, z: Double): Pair<Int, Int>? {
            val px = (x - place.pos.x) / span + 0.5; val pz = (z - place.pos.z) / span + 0.5
            if (px !in 0.04..0.96 || pz !in 0.04..0.96) return null
            return (mx + px * size).roundToInt() to (my + pz * size).roundToInt()
        }
        val trail = entry.card.dream?.trail.orEmpty().filter { it.dimension == place.dimension }.mapNotNull { at(it.pos.x + 0.5, it.pos.z + 0.5) }
        dottedPath(graphics, trail, TRAIL, 0.9f)
        val pinned = ClientMemory.pinned == place
        if (pinned) dottedCircle(graphics, mx + size / 2, my + size / 2, 9, accent, 1f)
        cross(graphics, mx + size / 2, my + size / 2)
        val self = Minecraft.getInstance().player ?: return
        if (self.level().dimension().identifier().toString() == place.dimension) at(self.x, self.z)?.let { (x, y) -> selfMarker(graphics, x, y) }
    }

    /** An item standing for a place on the rose, small and centred on it; a pinned place is ringed. */
    private fun icon(graphics: GuiGraphicsExtractor, stack: ItemStack, x: Int, y: Int, place: Place?) {
        if (place != null && ClientMemory.pinned == place) dottedCircle(graphics, x, y, 9, accent, 1f)
        graphics.pose().pushMatrix()
        graphics.pose().translate(x - 6f, y - 6f)
        graphics.pose().scale(0.75f, 0.75f)
        graphics.item(stack, 0, 0)
        graphics.pose().popMatrix()
    }

    /** The place itself on its own map: a treasure map's red cross, so the house under it stays in sight. */
    private fun cross(graphics: GuiGraphicsExtractor, x: Int, y: Int) {
        val ink = UiTheme.argb(CROSS, 1f)
        for (d in -3..3) {
            graphics.fill(x + d, y + d, x + d + 1, y + d + 1, ink)
            graphics.fill(x + d, y - d, x + d + 1, y - d + 1, ink)
        }
    }

    /** The reader: their own face, and a dot the way they look. */
    private fun selfMarker(graphics: GuiGraphicsExtractor, x: Int, y: Int) {
        val self = Minecraft.getInstance().player ?: return
        val look = Math.toRadians(self.yRot + 90.0)
        val lx = x + (cos(look) * 8).roundToInt(); val ly = y + (sin(look) * 8).roundToInt()
        graphics.fill(lx - 1, ly - 1, lx + 1, ly + 1, UiTheme.argb(accent, 1f))
        graphics.fill(x - 5, y - 5, x + 5, y + 5, UiTheme.argb(INK, 1f))
        PlayerFaceExtractor.extractRenderState(graphics, self.skin, x - 4, y - 4, 8)
    }

    private fun dottedCircle(graphics: GuiGraphicsExtractor, x: Int, y: Int, r: Int, rgb: Int, alpha: Float) {
        if (r <= 0) return
        val steps = (r * 2 * Math.PI / 3).toInt().coerceAtLeast(8)
        for (i in 0 until steps) {
            val a = i * 2 * Math.PI / steps
            val px = x + (cos(a) * r).roundToInt(); val py = y + (sin(a) * r).roundToInt()
            graphics.fill(px, py, px + 1, py + 1, UiTheme.argb(rgb, alpha))
        }
    }

    /** Footsteps: a dot every few pixels along each leg, the newest leg the darkest. */
    private fun dottedPath(graphics: GuiGraphicsExtractor, points: List<Pair<Int, Int>>, rgb: Int, alpha: Float) {
        points.zipWithNext().forEachIndexed { i, (a, b) ->
            val fade = alpha * (0.35f + 0.65f * (i + 1) / points.size)
            val dx = (b.first - a.first).toDouble(); val dy = (b.second - a.second).toDouble()
            val steps = (sqrt(dx * dx + dy * dy) / 4).toInt().coerceAtLeast(1)
            for (s in 0 until steps) {
                val px = a.first + (dx * s / steps).roundToInt(); val py = a.second + (dy * s / steps).roundToInt()
                graphics.fill(px, py, px + 2, py + 2, UiTheme.argb(rgb, fade))
            }
        }
        points.lastOrNull()?.let { (x, y) -> graphics.fill(x - 1, y - 1, x + 2, y + 2, UiTheme.argb(rgb, alpha)) }
    }

    /** A player's face (the true one the server knows, else the one this client sees); a creature's egg. */
    private fun face(graphics: GuiGraphicsExtractor, id: UUID, player: Boolean, kind: String, known: net.minecraft.world.item.component.ResolvableProfile?, x: Int, y: Int, size: Int) {
        if (known != null) { PlayerFaceExtractor.extractRenderState(graphics, known, x, y, size); return }
        if (player) {
            val info = Minecraft.getInstance().connection?.getPlayerInfo(id)
            if (info != null) { PlayerFaceExtractor.extractRenderState(graphics, info.skin, x, y, size); return }
        }
        val type = BuiltInRegistries.ENTITY_TYPE.getOptional(Identifier.tryParse(kind) ?: return).orElse(null) ?: return
        val stack = HEADS[kind]?.let(::ItemStack) ?: SpawnEggItem.byId(type).orElse(null)?.let(::ItemStack) ?: return
        graphics.pose().pushMatrix()
        graphics.pose().translate(x.toFloat(), y.toFloat())
        graphics.pose().scale(size / 16f, size / 16f)
        graphics.item(stack, 0, 0)
        graphics.pose().popMatrix()
    }

    // ── Words ───────────────────────────────────────────────────────────────────

    private fun stateOf(entry: RecollectionsPayload.Entry): Pair<Component, Int> = when {
        entry.card.dead -> tr("state.dead") to UiTheme.CRITICAL
        bodyOf(entry.card.id) != null -> tr("state.near") to accent
        else -> tr("state.away") to UiTheme.MUTED
    }

    private fun kindOf(entry: RecollectionsPayload.Entry): Component {
        if (entry.card.player) return tr("player")
        val type = BuiltInRegistries.ENTITY_TYPE.getOptional(Identifier.tryParse(entry.card.kind) ?: return Component.empty()).orElse(null)
        return type?.description ?: Component.literal(entry.card.kind)
    }

    /** How far and which way [place] lies from the reader, in words: near, not far, far, very far; or another world. */
    private fun where(place: Place): Component {
        val self = Minecraft.getInstance().player ?: return Component.empty()
        if (self.level().dimension().identifier().toString() != place.dimension) return tr("where.elsewhere")
        val dx = place.pos.x + 0.5 - self.x; val dz = place.pos.z + 0.5 - self.z
        val distance = sqrt(dx * dx + dz * dz)
        if (distance < NEAR) return tr("where.near")
        // Minecraft's north is −Z: the angle counts from it, clockwise, in eighths.
        val eighth = ((Math.toDegrees(atan2(dx, -dz)) + 360 + 22.5) % 360 / 45).toInt()
        val reach = when { distance < 300 -> "close"; distance < 1500 -> "far"; else -> "very_far" }
        return tr("where.$reach", tr("dir.$eighth"))
    }

    private fun pathwayName(pathway: String) = Component.translatable("book.$MOD_ID.pathway.${pathway.lowercase()}")

    private fun pathwayRgb(pathway: String): Int =
        runCatching { GrimoireSkin.readableAccent(PathwayBranding.liquidOf(pathway).packed) }.getOrDefault(UiTheme.ACCENT)

    // ── Geometry ────────────────────────────────────────────────────────────────

    private fun placeOf(view: View): Place? = entry()?.card?.dream?.let { if (view == View.HOME) it.home else if (view == View.GRAVE) it.grave else null }

    private fun mapKey(entry: RecollectionsPayload.Entry, view: View) =
        MemoryMaps.key(entry.card.id, if (view == View.HOME) Recollections.HOME else Recollections.GRAVE)

    /** The tiles stand beside the portrait, under the name, and wrap there; the map gets the page's full width below. */
    private fun perRow() = ((rx + rw - 8 - (rx + PORTRAIT + 16)) / (TILE + 2)).coerceAtLeast(1)
    private fun tileX(i: Int) = rx + PORTRAIT + 16 + i % perRow() * (TILE + 2)
    private fun tileY(i: Int = 0) = cy + 34 + i / perRow() * (TILE + 2)
    private fun tileAt(x: Int, y: Int): Tile? =
        tiles.indices.firstOrNull { x in tileX(it) until tileX(it) + TILE && y in tileY(it) until tileY(it) + TILE }?.let(tiles::get)

    private fun mapTop() = maxOf(cy + PORTRAIT + 14, tileY(tiles.size - 1) + TILE + 6)
    private fun mapBox(): Triple<Int, Int, Int> {
        val size = minOf(rw - 16, cy + ch - 6 - mapTop())
        return Triple(rx + (rw - size) / 2, mapTop(), size)
    }

    private fun bodyOf(id: UUID): Entity? = Minecraft.getInstance().level?.entitiesForRendering()?.firstOrNull { it.uuid == id }

    private fun listTop() = cy + 6
    private fun visibleRows() = ((ch - 12) / ROW).coerceAtLeast(1)

    private fun fit(text: Component, width: Int): FormattedCharSequence {
        if (font.width(text) <= width) return text.visualOrderText
        return Component.literal(font.plainSubstrByWidth(text.string, (width - font.width("…")).coerceAtLeast(0)) + "…").visualOrderText
    }

    private fun tr(key: String, vararg args: Any) = Component.translatable("book.$MOD_ID.memory.$key", *args)

    private companion object {
        const val HEAD = 16
        const val ROW = 22
        const val PORTRAIT = 48
        const val FACE = 32
        const val LINE = 10
        const val TILE = 20
        const val EMBLEM = 24
        const val NEAR = 48.0

        /** Map ink and the day's steps: the colours a vanilla map's own marks are drawn in. */
        const val INK = 0x3A2A1A
        const val TRAIL = 0x2A1A10
        const val CROSS = 0xB0201A

        /** A creature's own head where vanilla has one: it reads at a glance, an egg does not. */
        val HEADS = mapOf(
            "minecraft:zombie" to Items.ZOMBIE_HEAD, "minecraft:husk" to Items.ZOMBIE_HEAD, "minecraft:drowned" to Items.ZOMBIE_HEAD,
            "minecraft:skeleton" to Items.SKELETON_SKULL, "minecraft:stray" to Items.SKELETON_SKULL,
            "minecraft:wither_skeleton" to Items.WITHER_SKELETON_SKULL, "minecraft:creeper" to Items.CREEPER_HEAD,
            "minecraft:piglin" to Items.PIGLIN_HEAD, "minecraft:piglin_brute" to Items.PIGLIN_HEAD, "minecraft:ender_dragon" to Items.DRAGON_HEAD,
        )

        /** The guide rings: next door, across the village, a day's walk. */
        val RINGS = listOf(NEAR, 300.0, 1500.0)
        const val FARTHEST = 2000.0

        val PAPER: Identifier = Identifier.withDefaultNamespace("textures/map/map_background.png")

        /**
         * Distance to the share of the rose's radius: a log, so the same rose holds the next house and the far side, and
         * never closer than a fifth of the way out, or a place next door would sit on the reader's own face.
         */
        fun scale(distance: Double): Double = INNER + (1 - INNER) * (ln(1 + distance / 16) / ln(1 + FARTHEST / 16)).coerceIn(0.0, 1.0)
        const val INNER = 0.22
    }
}
