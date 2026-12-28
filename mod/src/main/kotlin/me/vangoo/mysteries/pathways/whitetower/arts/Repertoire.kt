package me.vangoo.mysteries.pathways.whitetower.arts

import com.mojang.serialization.Codec
import com.mojang.serialization.codecs.RecordCodecBuilder
import me.vangoo.domain.spells.Bend
import me.vangoo.domain.spells.Detail
import me.vangoo.domain.spells.Draft
import me.vangoo.domain.spells.Essence
import me.vangoo.domain.spells.Facet
import me.vangoo.domain.spells.Form
import me.vangoo.domain.spells.Honing
import me.vangoo.domain.spells.Joint
import me.vangoo.domain.spells.Link
import me.vangoo.domain.spells.Spell
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.BeyonderStatus
import me.vangoo.mysteries.item.ModComponents
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.ArtPayload
import me.vangoo.mysteries.net.payload.TowerPayload
import me.vangoo.mysteries.pathways.common.Notebook
import me.vangoo.mysteries.pathways.whitetower.Library
import me.vangoo.mysteries.pathways.whitetower.abilities.Art
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.component.WrittenBookContent
import net.minecraft.world.phys.Vec3
import me.vangoo.mysteries.net.payload.TowerPayload.Arts.Known

/**
 * What a Magister has of the Mystic Arts (design §7): the details they may set, and the spells they keep in mind with what is
 * their own about each: its name, its tint, how often it has found somebody and what that honed it to. Kept on the player.
 */
object Repertoire {

    /** [offered]: whether Omniscience has given its gift. */
    private data class Mind(val details: List<String> = emptyList(), val arts: List<Known> = emptyList(), val offered: Boolean = false)

    private val KNOWN: Codec<Known> = RecordCodecBuilder.create { row ->
        row.group(
            Codec.STRING.fieldOf("spell").forGetter(Known::spell),
            Codec.STRING.fieldOf("name").forGetter(Known::name),
            Codec.INT.optionalFieldOf("tint", ArtPayload.NO_TINT).forGetter(Known::tint),
            Codec.INT.optionalFieldOf("hits", 0).forGetter(Known::hits),
            Codec.STRING.listOf().optionalFieldOf("facets", emptyList()).forGetter(Known::facets),
        ).apply(row, ::Known)
    }

    private val CODEC: Codec<Mind> = RecordCodecBuilder.create { row ->
        row.group(
            Codec.STRING.listOf().fieldOf("details").forGetter(Mind::details),
            KNOWN.listOf().fieldOf("arts").forGetter(Mind::arts),
            Codec.BOOL.fieldOf("offered").forGetter(Mind::offered),
        ).apply(row, ::Mind)
    }

    /** Lazy, and touched in [install]: see [Library]. */
    private val MIND: AttachmentType<Mind> by lazy { AttachmentRegistry.create(modId("arts")) { it.persistent(CODEC).copyOnDeath() } }

    fun install() { MIND }

    private fun mind(player: ServerPlayer) = player.getAttached(MIND) ?: Mind()
    private fun change(player: ServerPlayer, how: (Mind) -> Mind) { player.setAttached(MIND, how(mind(player))) }

    fun isMagister(player: ServerPlayer): Boolean =
        Library.belongsTo(player) && (AbilityServices.beyonders.of(player.uuid)?.sequenceLevel ?: 9) <= MAGISTER

    private fun digested(player: ServerPlayer): Double = AbilityServices.beyonders.of(player.uuid)?.let { if (it.sequenceLevel < MAGISTER) 1.0 else it.mastery.value / 100.0 } ?: 0.0
    fun room(player: ServerPlayer): Int = Draft.room(digested(player))
    fun memory(player: ServerPlayer): Int = Draft.memory(digested(player))

    // ── Details ─────────────────────────────────────────────────────────────

    /** Those one was given or has drawn out of nature, and those that stand behind every power one has mastered. */
    fun details(player: ServerPlayer): Set<Detail> =
        mind(player).details.mapNotNull(Detail::of).toSet() + Sources.behind(Library.of(player).filterValues { it == Library.Degree.MASTERED }.keys)

    /** `false`: it was known. */
    fun find(player: ServerPlayer, detail: Detail): Boolean {
        if (detail in details(player)) return false
        change(player) { it.copy(details = it.details + detail.id) }
        Library.quench(player, List(if (detail is Essence && detail.isAlloy) 5 else 2) { "detail/${detail.id}/$it" })
        return true
    }

    // ── Spells ──────────────────────────────────────────────────────────────

    fun arts(player: ServerPlayer): List<Known> = mind(player).arts
    fun art(player: ServerPlayer, code: String): Known? = arts(player).firstOrNull { it.spell == code }

    enum class Learning { NEW, KNOWN, FULL }

    /** Puts a spell in mind under [name]; one that is there already only takes the new name and tint. */
    fun learn(player: ServerPlayer, code: String, name: String, tint: Int = ArtPayload.NO_TINT): Learning {
        Spell.of(code) ?: return Learning.KNOWN
        val before = art(player, code)
        if (before != null) {
            if (before.name != name || before.tint != tint) alter(player, code) { it.copy(name = name, tint = tint) }
            return Learning.KNOWN
        }
        if (arts(player).count { it.spell !in GIVEN } >= memory(player)) return Learning.FULL
        change(player) { it.copy(arts = it.arts + Known(code, name, tint, 0, emptyList())) }
        refresh(player, always = true)
        Library.quench(player, listOf("spell/$code"))
        return Learning.NEW
    }

    fun forget(player: ServerPlayer, code: String): Boolean {
        if (art(player, code) == null) return false
        change(player) { mind -> mind.copy(arts = mind.arts.filter { it.spell != code }) }
        refresh(player, always = true)
        return true
    }

    fun alter(player: ServerPlayer, code: String, how: (Known) -> Known) {
        change(player) { mind -> mind.copy(arts = mind.arts.map { if (it.spell == code) how(it) else it }) }
        // The wrapper reads its name off here, but the wheel has been told the old one.
        refresh(player, always = true)
    }

    /** It has found somebody: once a cast, however many. */
    fun hit(player: ServerPlayer, code: String) {
        val before = art(player, code) ?: return
        change(player) { mind -> mind.copy(arts = mind.arts.map { if (it.spell == code) it.copy(hits = it.hits + 1) else it }) }
        if (Honing.level(before.hits + 1) > Honing.level(before.hits)) {
            sync(player)
            me.vangoo.mysteries.effect.sound(player.level(), player.position(), me.vangoo.mysteries.effect.ModSounds.PIECE_CLICK, 0.8f, 1.7f)
        }
    }

    /** How many facets of [art] are still to be chosen. */
    fun open(art: Known): Int = Honing.level(art.hits) - art.facets.size

    fun cut(player: ServerPlayer, code: String, facet: Facet): Boolean {
        val art = art(player, code) ?: return false
        if (open(art) <= 0) return false
        alter(player, code) { it.copy(facets = it.facets + facet.id) }
        return true
    }

    // ── Hands ───────────────────────────────────────────────────────────────

    /** Gives [player] the spells they have in mind as powers of their own, and takes away those they no longer have. */
    fun refresh(player: ServerPlayer, always: Boolean = false) {
        val beyonder = AbilityServices.beyonders.of(player.uuid) ?: return
        val able = isMagister(player)
        val there = beyonder.abilities.filterIsInstance<Art>()
        if (!able && there.isEmpty()) return
        if (able && !mind(player).offered) change(player) { mind ->
            mind.copy(details = (mind.details + GIFT.map { (it as Detail).id }).distinct(), arts = (mind.arts + SPELLS.filter { (spell, _) -> mind.arts.none { it.spell == spell.code } }.map { (spell, name) -> Known(spell.code, name, ArtPayload.NO_TINT, 0, emptyList()) }), offered = true)
        }
        val wanted = if (able) arts(player).map { it.spell } else emptyList()
        val gone = there.filter { it.spell.code !in wanted }
        val fresh = wanted.filter { code -> there.none { it.spell.code == code } }
        if (gone.isEmpty() && fresh.isEmpty() && !always) return
        for (art in gone) beyonder.remove(art.identity)
        for (code in fresh) Spell.of(code)?.let { beyonder.grantOffPathway(Art(player.uuid, it)) }
        sync(player)
        BeyonderStatus.pushRoster(player)
        AbilityServices.statePump.markDirty(player.uuid)
    }

    fun sync(player: ServerPlayer) = ModChannels.TOWER.sendTo(listOf(player), TowerPayload.Arts(arts(player)))

    // ── Books ───────────────────────────────────────────────────────────────

    fun codeIn(book: ItemStack): String? = book.get(ModComponents.SPELL)
    fun tintOf(book: ItemStack): Int = book.get(DataComponents.DYED_COLOR)?.rgb() ?: ArtPayload.NO_TINT
    fun signed(book: ItemStack): WrittenBookContent? = book.get(DataComponents.WRITTEN_BOOK_CONTENT)
    fun isBy(player: ServerPlayer, book: ItemStack): Boolean = signed(book)?.author() == player.gameProfile.name

    /** A book one has just signed is a spell learnt; it is looked for in the hand, where the signing is done. */
    fun watch(player: ServerPlayer) {
        val book = player.mainHandItem
        if (signed(book) != null && codeIn(book) != null && isBy(player, book) && art(player, codeIn(book)!!) == null) read(player, book)
    }

    /** The first time a book is read, whoever wrote it, its spell is learnt: a full memory only says so. [from]: where the book lies, if not in the hands. */
    fun read(player: ServerPlayer, book: ItemStack, from: Vec3 = player.eyePosition.add(player.lookAngle.scale(0.8)).add(0.0, -0.5, 0.0)) {
        val code = codeIn(book) ?: return
        val name = signed(book)?.title()?.raw() ?: return
        if (!isMagister(player)) return
        if (art(player, code) != null && !isBy(player, book)) return
        when (learn(player, code, name, tintOf(book))) {
            Learning.NEW -> ModChannels.TOWER.sendTo(listOf(player), TowerPayload.Learned(Notebook.ART_PREFIX + code, from))
            Learning.FULL -> if (said[player.uuid] != code) {
                said[player.uuid] = code
                AbilityServices.messaging.hint(player, Component.literal("Пам'ять повна: спаліть книгу непотрібного заклинання на кафедрі"))
            }
            Learning.KNOWN -> {}
        }
    }
    private val said = HashMap<java.util.UUID, String>()

    fun reset() = said.clear()

    fun identity(spell: Spell): AbilityIdentity = AbilityIdentity.of(Notebook.ART_PREFIX + spell.code)

    private const val MAGISTER = 5
    private val GIFT = listOf(Form.RAY, Form.BALL, Form.ARMOUR, Essence.FIRE, Essence.FROST, Essence.WIND)
    private val SPELLS = listOf(
        Spell(Link(Form.BALL, Essence.FIRE)) to "Вогняна куля",
        Spell(Link(Form.RAY, Essence.FIRE)) to "Вогняний розтин",
        Spell(Link(Form.BALL, Essence.FROST)) to "Крижаний розсип",
        Spell(Link(Form.ARMOUR, Essence.FROST)) to "Крижана кірка",
        Spell(Link(Form.BALL, Essence.WIND)) to "Повітряний удар",
        Spell(Link(Form.ARMOUR, Essence.WIND)) to "Плащ вітру",
    )

    /** What was given takes up no room: it was not learnt. */
    private val GIVEN = SPELLS.map { it.first.code }.toSet()

    /** Spells somebody has made before: put together, they are recognised, and the page signs itself. */
    val FINDS: Map<String, Pair<String, String>> = mapOf(
        Spell(Link(Form.RAY, Essence.FROST)) to ("Заморожувальний промінь Еванса" to "Еванс"),
        Spell(Link(Form.SEAL, Essence.FROST), Joint.STRUCK, Link(Form.WALL, Essence.STONE)) to ("Снігова пастка" to "Невідомий майстер"),
        Spell(Link(Form.BALL, Essence.STEAM, Bend.QUIET), Joint.CLICK, Link(Form.BALL, Essence.STORM)) to ("Скринька Пандори" to "Без підпису"),
        Spell(Link(Form.TOUCH, Essence.STONE, Bend.INVERT), Joint.LATER, Link(Form.TOUCH, Essence.STONE)) to ("Останнє слово" to "Без підпису"),
    ).mapKeys { it.key.code }
}
