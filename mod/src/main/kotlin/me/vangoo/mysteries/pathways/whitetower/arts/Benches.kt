package me.vangoo.mysteries.pathways.whitetower.arts

import me.vangoo.domain.spells.Bend
import me.vangoo.domain.spells.Detail
import me.vangoo.domain.spells.Draft
import me.vangoo.domain.spells.Essence
import me.vangoo.domain.spells.Facet
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.effect.EyeGlow
import me.vangoo.mysteries.effect.Eyes
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.flare
import me.vangoo.mysteries.item.ModComponents
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.ArtPayload
import me.vangoo.mysteries.net.payload.WorkshopHandPayload
import me.vangoo.mysteries.net.payload.WorkshopPayload
import me.vangoo.mysteries.net.payload.WorkshopPayload.What
import me.vangoo.mysteries.pathways.common.Notebook
import me.vangoo.mysteries.pathways.whitetower.Library
import net.fabricmc.fabric.api.event.player.UseBlockCallback
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.network.Filterable
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.tags.ItemTags
import net.minecraft.util.StringUtil
import net.minecraft.world.InteractionResult
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.DyedItemColor
import net.minecraft.world.item.component.WrittenBookContent
import net.minecraft.world.level.block.LecternBlock
import net.minecraft.world.level.block.entity.LecternBlockEntity
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.UUID

/**
 * The workshop over a lectern (Mystic Arts design §1): the server's half. The stand is kept in the book itself, so whoever goes
 * away comes back to it; everybody near is told of every movement, for the workshop is a sight of its own.
 *
 * A signed book is only taken apart: its spell stays in it, but a detail lifted off that one did not know is learnt.
 */
object Benches {

    private class Bench(val level: ServerLevel, val at: BlockPos, val master: UUID, var draft: Draft, val signed: Boolean) {
        var held = ""
        var link = 0
        /** Too hot to touch until then. */
        var rests = 0L
    }

    private val open = HashMap<UUID, Bench>()

    /** Shut on a spell that has no name yet: whose hand is over the page. */
    private val unnamed = HashMap<UUID, Bench>()

    fun install() {
        ModChannels.WORKSHOP_HAND.receiveOnServer { payload, context -> hand(context.player(), payload) }
        UseBlockCallback.EVENT.register { player, level, hand, hit ->
            val at = hit.blockPos
            if (level !is ServerLevel || player !is ServerPlayer || level.getBlockState(at).block !is LecternBlock || !Repertoire.isMagister(player)) return@register InteractionResult.PASS
            val lectern = level.getBlockEntity(at) as? LecternBlockEntity ?: return@register InteractionResult.PASS
            val thing = player.getItemInHand(hand)
            if (dye(player, level, lectern, thing) || burn(player, level, lectern, thing)) InteractionResult.SUCCESS_SERVER else InteractionResult.PASS
        }
    }

    fun reset() { open.clear(); unnamed.clear() }

    /** `null`: there is no lectern before the caster. */
    fun cast(context: CastContext): AbilityOutcome? {
        val caster = context.caster
        open[caster.uuid]?.takeIf { stands(it, caster) }?.let { bench ->
            finish(caster, bench)
            return AbilityOutcome.Awaiting()
        }
        open.remove(caster.uuid)
        val seen = caster.pick(NEAR, 1f, false) as? BlockHitResult ?: return null
        if (seen.type == HitResult.Type.MISS) return null
        val at = seen.blockPos.immutable()
        val state = context.level.getBlockState(at)
        if (state.block !is LecternBlock) return null
        val book = (context.level.getBlockEntity(at) as? LecternBlockEntity)?.book?.takeIf { state.getValue(LecternBlock.HAS_BOOK) && !it.isEmpty }
            ?: return AbilityOutcome.failed("На кафедрі немає книги")
        val draft = Repertoire.codeIn(book)?.let(Draft::of)
        val signed = Repertoire.signed(book) != null
        if (signed && draft == null) return AbilityOutcome.failed("У цій книзі вже нема де писати")
        if (open.values.any { it.level === context.level && it.at == at }) return AbilityOutcome.failed("За цією кафедрою вже працюють")
        if (signed) Repertoire.read(caster, book)
        val bench = Bench(context.level, at, caster.uuid, draft ?: Draft(), signed)
        open[caster.uuid] = bench
        unnamed.remove(caster.uuid)
        Eyes.light(caster, EyeGlow.TOWER)
        tell(bench, What.OPEN)
        sound(bench, SoundEvents.BOOK_PAGE_TURN, 1f, 0.8f)
        sound(bench, ModSounds.PAGE_RUSTLE, 0.7f, 0.9f)
        // Whoever walks away leaves everything in the book.
        me.vangoo.mysteries.effect.lasting(AbilityServices.scheduling, Int.MAX_VALUE - 20, 10) {
            if (open[caster.uuid] !== bench) return@lasting false
            val master = AbilityServices.playerOf(caster.uuid)
            if (master == null || !stands(bench, master)) { shut(bench, What.SHUT); return@lasting false }
            true
        }
        return AbilityOutcome.Awaiting()
    }

    private fun lectern(bench: Bench) = (bench.level.getBlockEntity(bench.at) as? LecternBlockEntity)?.takeIf { it.hasBook() }

    private fun stands(bench: Bench, master: ServerPlayer): Boolean =
        master.isAlive && master.level() === bench.level && Vec3.atCenterOf(bench.at).closerThan(master.position(), LEAVES) && lectern(bench) != null

    private fun shut(bench: Bench, how: What) {
        tell(bench, how)
        open.remove(bench.master)
        AbilityServices.playerOf(bench.master)?.let(Eyes::dim)
        sound(bench, if (how != What.SHUT) SoundEvents.BOOK_PUT else SoundEvents.BOOK_PAGE_TURN, 1f, 0.9f)
    }

    private fun finish(caster: ServerPlayer, bench: Bench) {
        val spell = bench.draft.spell
        if (bench.signed || spell == null) return shut(bench, What.SHUT)
        val book = lectern(bench)?.book ?: return shut(bench, What.SHUT)
        val find = Repertoire.FINDS[spell.code]?.takeIf { Repertoire.art(caster, spell.code) == null }
        if (find == null) {
            unnamed[caster.uuid] = bench
            return shut(bench, What.SIGN)
        }
        // Somebody has made it before: the page signs itself, and there is nothing left to name.
        sign(caster, bench, book, find.first, find.second)
        Library.quench(caster, List(4) { "find/${spell.code}/$it" })
        shut(bench, What.DONE)
    }

    /** The master has written a name under the spell. The book stays where it lies, signed: to be kept, hidden or given away. */
    private fun name(master: ServerPlayer, said: String) {
        val bench = unnamed.remove(master.uuid)?.takeIf { stands(it, master) } ?: return
        val book = lectern(bench)?.book?.takeIf { Repertoire.signed(it) == null && Repertoire.codeIn(it) == bench.draft.code } ?: return
        val name = StringUtil.filterText(said).trim().take(WrittenBookContent.TITLE_MAX_LENGTH)
        if (name.isNotEmpty()) sign(master, bench, book, name, master.gameProfile.name)
    }

    private fun sign(master: ServerPlayer, bench: Bench, book: ItemStack, name: String, author: String) {
        val pages = book.get(DataComponents.WRITABLE_BOOK_CONTENT)?.pages().orEmpty().map { page -> page.map<Component>(Component::literal) }
        val whole = book.transmuteCopy(Items.WRITTEN_BOOK)
        whole.remove(DataComponents.WRITABLE_BOOK_CONTENT)
        whole.set(DataComponents.WRITTEN_BOOK_CONTENT, WrittenBookContent(Filterable.passThrough(name), author, 0, pages, true))
        put(bench, whole)
        Repertoire.read(master, whole, Vec3.atCenterOf(bench.at).add(0.0, 0.8, 0.0))
        sound(bench, ModSounds.PAGE_RUSTLE, 1f, 0.6f)
    }

    private fun put(bench: Bench, book: ItemStack) = lectern(bench)?.let { it.setBook(book); it.setChanged() }

    private fun keep(bench: Bench) {
        val book = lectern(bench)?.book ?: return
        if (bench.draft.isEmpty) book.remove(ModComponents.SPELL) else book.set(ModComponents.SPELL, bench.draft.code)
        lectern(bench)?.setChanged()
    }

    // ── The hand ────────────────────────────────────────────────────────────

    /** Said by a client: nothing in it is taken on trust, neither that the detail is theirs nor that it fits. */
    fun hand(master: ServerPlayer, payload: WorkshopHandPayload) {
        if (payload.what == WorkshopHandPayload.What.SIGN) return name(master, payload.detail)
        val bench = open[master.uuid]?.takeIf { stands(it, master) } ?: return
        val link = payload.link.coerceIn(0, 1)
        when (payload.what) {
            WorkshopHandPayload.What.HOLD -> {
                val held = payload.detail.takeIf { id -> id.isNotEmpty() && offers(master, bench).any { it == id } }.orEmpty()
                if (held == bench.held && link == bench.link) return
                bench.held = held
                bench.link = link
                tell(bench, What.HOLD)
            }
            WorkshopHandPayload.What.SET -> if (AbilityServices.scheduler.tick >= bench.rests) set(master, bench, payload.detail, link)
            WorkshopHandPayload.What.OFF -> {
                val (draft, detail) = bench.draft.take(link) ?: return
                bench.draft = draft
                bench.link = link
                if (!bench.signed) keep(bench)
                val fresh = (if (detail is Essence && detail.isInside) null else detail)?.let { Repertoire.find(master, it) } ?: false
                bench.held = if (fresh) detail.id else ""
                tell(bench, What.OFF)
                sound(bench, ModSounds.PIECE_CLICK, 0.8f, 0.8f)
                if (fresh) sound(bench, SoundEvents.AMETHYST_BLOCK_CHIME, 1f, 1.3f)
            }
            WorkshopHandPayload.What.SIGN -> {}
        }
    }

    private fun set(master: ServerPlayer, bench: Bench, id: String, link: Int) {
        Facet.entries.firstOrNull { it.id == id }?.let { facet ->
            val code = bench.draft.spell?.code ?: return
            if (Repertoire.cut(master, code, facet)) { tell(bench, What.SAT); sound(bench, SoundEvents.GRINDSTONE_USE, 0.6f, 1.6f) }
            return
        }
        val detail = Detail.of(id)
        bench.link = link
        val said = if (bench.signed || detail == null || detail !in Repertoire.details(master)) Draft.Set.Refused else bench.draft.set(link, detail, Repertoire.room(master))
        when (said) {
            Draft.Set.Refused -> { bench.held = id; tell(bench, What.REFUSED); sound(bench, SoundEvents.CHAIN_HIT, 0.5f, 0.7f) }
            is Draft.Set.Sat -> {
                bench.draft = said.draft
                bench.held = ""
                keep(bench)
                tell(bench, What.SAT)
                sound(bench, ModSounds.PIECE_CLICK, 1f, 0.95f + 0.09f * bench.draft.sockets)
            }
            is Draft.Set.Pressed -> {
                bench.draft = said.draft
                bench.held = id
                bench.rests = AbilityServices.scheduler.tick + PRESS + 20
                keep(bench)
                tell(bench, if (said.alloy != null) What.FUSED else What.BURST)
                sound(bench, SoundEvents.BEACON_ACTIVATE, 0.6f, 0.6f)
                AbilityServices.scheduling.after(PRESS) {
                    val now = AbilityServices.playerOf(master.uuid) ?: return@after
                    if (said.alloy == null) Accidents.happen(bench.level, bench.at, now, said.a, said.b)
                    else {
                        sound(bench, SoundEvents.AMETHYST_CLUSTER_PLACE, 1f, 0.7f)
                        flare(AbilityServices.scheduling, bench.level, bench.at.above(), 30, 14)
                        // It stays among the details from now on: nobody has to burn their fingers twice.
                        if (Repertoire.find(now, said.alloy!!)) sound(bench, SoundEvents.PLAYER_LEVELUP, 0.5f, 1.4f)
                    }
                    if (open[now.uuid] === bench) { bench.held = ""; tell(bench, What.HOLD) }
                }
            }
        }
    }

    // ── What is put on the lectern ──────────────────────────────────────────

    private fun dye(player: ServerPlayer, level: ServerLevel, lectern: LecternBlockEntity, thing: ItemStack): Boolean {
        val colour = thing.get(DataComponents.DYE) ?: return false
        val book = lectern.book
        val code = Repertoire.codeIn(book) ?: return false
        if (Repertoire.signed(book) != null && !Repertoire.isBy(player, book) && Repertoire.FINDS[code] == null) return false
        val tint = colour.textureDiffuseColor and 0xFFFFFF
        if (Repertoire.tintOf(book) == tint) return false
        book.set(DataComponents.DYED_COLOR, DyedItemColor(tint))
        lectern.setChanged()
        thing.consume(1, player)
        Repertoire.art(player, code)?.let { Repertoire.alter(player, code) { art -> art.copy(tint = tint) } }
        level.playSound(null, lectern.blockPos, SoundEvents.DYE_USE, SoundSource.PLAYERS, 1f, 1f)
        open[player.uuid]?.takeIf { it.at == lectern.blockPos }?.let { tell(it, What.DYED) }
        return true
    }

    private fun burn(player: ServerPlayer, level: ServerLevel, lectern: LecternBlockEntity, thing: ItemStack): Boolean {
        if (!thing.typeHolder().`is`(ItemTags.CREEPER_IGNITERS) || !lectern.hasBook()) return false
        val code = Repertoire.codeIn(lectern.book) ?: return false
        if (!Repertoire.forget(player, code)) return false
        val at = lectern.blockPos
        open.values.firstOrNull { it.level === level && it.at == at }?.let { shut(it, What.SHUT) }
        LecternBlock.resetBookState(player, level, at, level.getBlockState(at), false)
        lectern.setBook(ItemStack.EMPTY)
        val over = Vec3.atCenterOf(at).add(0.0, 0.6, 0.0)
        level.playSound(null, at, SoundEvents.FIRECHARGE_USE, SoundSource.PLAYERS, 0.7f, 1.3f)
        flare(AbilityServices.scheduling, level, at.above(), 50, 12)
        me.vangoo.mysteries.effect.lasting(AbilityServices.scheduling, 50, 2) { age ->
            level.sendParticles(if (age < 30) ParticleTypes.FLAME else ParticleTypes.SMOKE, over.x, over.y, over.z, 3, 0.16, 0.05, 0.12, 0.01)
            level.sendParticles(ParticleTypes.WHITE_ASH, over.x, over.y + 0.3, over.z, 4, 0.2, 0.2, 0.2, 0.0)
            true
        }
        return true
    }

    // ── Told ────────────────────────────────────────────────────────────────

    /** Ids of what the bench has for its master: the details, and below them the facets honing has earned. */
    private fun offers(master: ServerPlayer, bench: Bench): List<String> {
        val art = bench.draft.spell?.code?.let { Repertoire.art(master, it) }
        return Repertoire.details(master).map { it.id } + (if (art != null && Repertoire.open(art) > 0) Facet.entries.map { it.id } else emptyList())
    }

    private fun tell(bench: Bench, what: What) {
        val master = AbilityServices.playerOf(bench.master) ?: return
        val book = lectern(bench)?.book ?: ItemStack.EMPTY
        ModChannels.WORKSHOP.sendTo(
            (PlayerLookup.around(bench.level, Vec3.atCenterOf(bench.at), SEEN) + master).distinct(),
            WorkshopPayload(bench.at, master.id, what, bench.draft.code, offers(master, bench), bench.held, bench.link, Repertoire.room(master), Repertoire.tintOf(book)),
        )
    }

    private fun sound(bench: Bench, sound: SoundEvent, volume: Float, pitch: Float) = bench.level.playSound(null, bench.at, sound, SoundSource.PLAYERS, volume, pitch)

    fun isOpen(master: UUID): Boolean = master in open
    fun draft(master: UUID): String? = open[master]?.draft?.code

    private const val NEAR = 4.5
    private const val LEAVES = 6.0
    private const val SEEN = 40.0
    /** How long two essences are pressed before they give in. */
    const val PRESS = 24
}

/**
 * Two essences that do not hold together (design §5): something small, harmless and quite real happens over the lectern. Each pair
 * has its own, so that it says what it was made of.
 */
object Accidents {

    fun happen(level: ServerLevel, at: BlockPos, master: ServerPlayer, a: Essence, b: Essence) {
        val over = Vec3.atCenterOf(at).add(0.0, 0.9, 0.0)
        val pair = setOf(a, b)
        fun play(sound: SoundEvent, pitch: Float, volume: Float = 1f) = level.playSound(null, at, sound, SoundSource.PLAYERS, volume, pitch)
        fun puff(what: net.minecraft.core.particles.ParticleOptions, much: Int, wide: Double, fast: Double) = level.sendParticles(what, over.x, over.y, over.z, much, wide, wide * 0.6, wide, fast)
        fun near(reach: Double) = level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity::class.java, net.minecraft.world.phys.AABB.ofSize(over, reach * 2, reach * 2, reach * 2)) { it.isAlive && !it.isSpectator }
        fun effect(what: net.minecraft.core.Holder<net.minecraft.world.effect.MobEffect>, ticks: Int, level: Int = 0, reach: Double = 3.0) = near(reach).forEach { it.addEffect(net.minecraft.world.effect.MobEffectInstance(what, ticks, level, false, false)) }
        fun drop(item: net.minecraft.world.item.Item) = level.addFreshEntity(net.minecraft.world.entity.item.ItemEntity(level, over.x, over.y, over.z, ItemStack(item), 0.05, 0.3, 0.05))
        fun shove(how: Double) = near(3.0).forEach { Essences.push(it, it.position().subtract(over).multiply(1.0, 0.0, 1.0).normalize().scale(how).add(0.0, 0.2, 0.0)) }
        fun strew(what: net.minecraft.world.level.block.state.BlockState, tries: Int) = repeat(tries) {
            val spot = Motion.ground(level, at.offset(level.getRandom().nextInt(5) - 2, 0, level.getRandom().nextInt(5) - 2)) ?: return@repeat
            // It is gone by itself, whatever it looks like.
            if (level.getBlockState(spot).isAir && spot != at) Conjured.put(level, spot, a, what, 200)
        }
        when (pair) {
            setOf(Essence.FIRE, Essence.LIGHT) -> { play(SoundEvents.FIREWORK_ROCKET_BLAST, 1.4f); flare(AbilityServices.scheduling, level, at.above(), 40, 15); puff(ParticleTypes.FIREWORK, 30, 0.1, 0.2); effect(net.minecraft.world.effect.MobEffects.BLINDNESS, 25) }
            setOf(Essence.FIRE, Essence.LIGHTNING) -> { play(SoundEvents.GENERIC_EXPLODE.value(), 1.9f, 0.6f); puff(ParticleTypes.LARGE_SMOKE, 40, 0.4, 0.05); puff(ParticleTypes.ELECTRIC_SPARK, 20, 0.2, 0.3); shove(0.5); drop(Items.CHARCOAL) }
            setOf(Essence.FIRE, Essence.LIFE) -> { play(SoundEvents.FIRE_EXTINGUISH, 1.2f); puff(ParticleTypes.CAMPFIRE_COSY_SMOKE, 12, 0.3, 0.02); drop(Items.BAKED_POTATO) }
            setOf(Essence.FROST, Essence.STONE) -> { play(SoundEvents.GLASS_BREAK, 0.5f); puff(ParticleTypes.SNOWFLAKE, 40, 0.5, 0.05); strew(net.minecraft.world.level.block.Blocks.PACKED_ICE.defaultBlockState(), 5) }
            setOf(Essence.FROST, Essence.LIGHTNING) -> { play(SoundEvents.TRIDENT_THUNDER.value(), 1.9f, 0.4f); puff(ParticleTypes.ELECTRIC_SPARK, 40, 0.6, 0.2); effect(net.minecraft.world.effect.MobEffects.GLOWING, 60) }
            setOf(Essence.FROST, Essence.LIFE) -> { play(SoundEvents.SNOW_BREAK, 0.7f); puff(ParticleTypes.SNOWFLAKE, 30, 0.5, 0.02); drop(Items.DEAD_BUSH) }
            setOf(Essence.WIND, Essence.LIGHT) -> { play(SoundEvents.BREEZE_WIND_CHARGE_BURST.value(), 1.4f); puff(ParticleTypes.END_ROD, 40, 0.2, 0.25); effect(net.minecraft.world.effect.MobEffects.GLOWING, 100, reach = 5.0) }
            setOf(Essence.WIND, Essence.STONE) -> { play(SoundEvents.GRAVEL_BREAK, 0.6f); puff(net.minecraft.core.particles.BlockParticleOption(ParticleTypes.BLOCK, net.minecraft.world.level.block.Blocks.GRAVEL.defaultBlockState()), 60, 0.8, 0.2); shove(0.7); effect(net.minecraft.world.effect.MobEffects.BLINDNESS, 25) }
            setOf(Essence.WIND, Essence.LIFE) -> { play(SoundEvents.BREEZE_WIND_CHARGE_BURST.value(), 1.6f); puff(ParticleTypes.CHERRY_LEAVES, 60, 1.2, 0.1); effect(net.minecraft.world.effect.MobEffects.SLOW_FALLING, 60); shove(0.3) }
            setOf(Essence.LIGHT, Essence.STONE) -> { play(SoundEvents.AMETHYST_CLUSTER_BREAK, 0.6f); puff(ParticleTypes.END_ROD, 15, 0.3, 0.05); drop(Items.GLOWSTONE_DUST); flare(AbilityServices.scheduling, level, at.above(), 200, 12) }
            setOf(Essence.LIGHT, Essence.LIGHTNING) -> { play(SoundEvents.LIGHTNING_BOLT_IMPACT, 1.8f, 0.7f); flare(AbilityServices.scheduling, level, at.above(), 12, 15); puff(ParticleTypes.ELECTRIC_SPARK, 30, 0.3, 0.4); effect(net.minecraft.world.effect.MobEffects.BLINDNESS, 30) }
            setOf(Essence.STONE, Essence.LIGHTNING) -> { play(SoundEvents.ANVIL_LAND, 1.7f, 0.4f); puff(ParticleTypes.ELECTRIC_SPARK, 20, 0.4, 0.2); drop(Items.IRON_NUGGET) }
            else -> { play(SoundEvents.FROG_AMBIENT, 1.2f); puff(ParticleTypes.ELECTRIC_SPARK, 14, 0.3, 0.2); puff(ParticleTypes.HAPPY_VILLAGER, 10, 0.5, 0.0); near(3.0).forEach { Essences.push(it, Vec3(0.0, 0.42, 0.0)) } }
        }
        puff(ParticleTypes.SMOKE, 16, 0.25, 0.03)
    }
}
