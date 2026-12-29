package me.vangoo.mysteries.pathways.door.abilities

import me.vangoo.mysteries.effect.sound
import me.vangoo.mysteries.effect.lasting
import me.vangoo.domain.abilities.AbilitySpec
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityContext
import me.vangoo.mysteries.ability.AbilityMode
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.Ticking
import me.vangoo.mysteries.ability.context.Fizzle
import me.vangoo.mysteries.ability.runtime.AbilityModes
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.BeyonderStatus
import me.vangoo.mysteries.effect.ModParticles
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.NotebookShape.Page as Sheet
import me.vangoo.mysteries.net.payload.NotebookShape.Pattern
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.common.Notebook
import me.vangoo.mysteries.pathways.door.Patterns
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import java.util.UUID

/**
 * Door, Seq. 6 (Scribe): **Record**. "I came, I saw, I recorded."
 *
 * A power used before the Scribe's eyes leaves its pattern in the air for three seconds ([DecryptPatterns]). Looking at the
 * pattern, the Scribe takes it down on a sheet: the page goes into the notebook, and the power on it is theirs to use once.
 * Nothing is aimed and nothing waited for: what is asked of the Scribe is to be there, and quick.
 *
 * | ticks | writing | using a page |
 * |---|---|---|
 * | 0 → | the pattern peels off in strips that fly to the sheet | the page tears out of the air |
 * | → | they lie down as lines; the words run past | it burns from its edges, the letters fly up |
 * | → | the sheet is folded in two and put into the bosom | they make the pattern, and the power comes out of it |
 *
 * A stronger owner's pattern may not hold: the letters run, and the sheet is only a stain. That costs as much as a page:
 * the paper and the effort are spent. A pattern missed costs nothing.
 *
 * How many pages there are and what a copy is worth is [Notebook]'s business.
 */
class Record : ActiveAbility(IDENTITY) {

    override val displayName: Component = Component.literal("Запис здібності")

    override val spiritualityCost: Int = 80

    override fun cooldownSeconds(sequence: Sequence): Int = COOLDOWN_SECONDS

    override val icon: ItemStack get() = ItemStack(Items.WRITABLE_BOOK)

    override fun description(sequence: Sequence): Component = Component.literal(
        "Ви бачите чужу силу, записуєте її й раз застосовуєте як свою.\n" +
            "▪ Гляньте на візерунок, доки він не розсипався: це ${Pattern.TICKS / TICKS_PER_SECOND} с\n" +
            "▪ Копія слабша за оригінал: сила Посл. 9-7 майже повна, від сили Посл. 6-5 лишається трохи більше половини\n" +
            "▪ Що сильніший власник, то сильніша й копія; кращий запис тієї самої сили замінює гірший\n" +
            "▪ У зошиті від 6 до 10 простих сторінок і від 2 до 4 складних; зайва витісняє найстарішу\n" +
            "▪ Візерунок сильнішого за вас може розпливтися чорнилом",
    )

    override fun cast(context: CastContext): AbilityOutcome {
        val scribe = context.caster
        val pattern = Patterns.under(scribe) ?: return AbilityOutcome.failed("Перед вами немає візерунка чужої сили")
        val page = Page(pattern.power, Sequence(pattern.sequence))
        val old = context.beyonder.abilityBy(page.identity) as? Page
        if (old != null && !old.yieldsTo(page)) return AbilityOutcome.failed("Ця сила вже є у вашому зошиті")
        Patterns.take(scribe, pattern)

        val written = Patterns.chance(scribe, pattern).rollSuccess()
        val kind = if (written) Sheet.Kind.WRITE else Sheet.Kind.SMUDGE
        // The pattern is the Scribe's own sight: the others see lines come to the paper out of nowhere.
        ModChannels.WORLD_EFFECT.sendTo(scribe, Sheet(kind, scribe.id, pattern.power.identity.id, pattern.id))
        ModChannels.WORLD_EFFECT.sendTo(PlayerLookup.tracking(scribe), Sheet(kind, scribe.id, pattern.power.identity.id))
        sound(scribe, ModSounds.QUILL)
        val owner = scribe.uuid
        if (written) {
            // The same power from a stronger hand: written over the old page, not beside it.
            if (old != null) context.beyonder.remove(old.identity) else makeRoom(context, page)
            context.beyonder.grantOffPathway(page)
        }
        context.scheduling.after(Sheet.FOLD) {
            val self = AbilityServices.playerOf(owner) ?: return@after
            if (written) sound(self, SoundEvents.BOOK_PAGE_TURN, pitch = 1.2f) else sound(self, SoundEvents.SLIME_BLOCK_BREAK, 0.4f, 0.7f)
            // Only now is it in the notebook for the eye as well.
            if (written) BeyonderStatus.pushRoster(self)
        }
        if (written) context.scheduling.after(Sheet.STOW) {
            sound(AbilityServices.playerOf(owner) ?: return@after, SoundEvents.ARMOR_EQUIP_LEATHER.value(), 0.4f, 1.3f)
        }
        return AbilityOutcome.Done()
    }

    /** The notebook is full of pages of this kind: the oldest falls out of it. */
    private fun makeRoom(context: CastContext, page: Page) {
        val scribe = context.beyonder
        val capacity = Notebook.capacity(page.high, scribe.sequence, scribe.mastery)
        val pages = scribe.abilities.filterIsInstance<Page>().filter { it.high == page.high }
        for (old in pages.take((pages.size - capacity + 1).coerceAtLeast(0))) {
            scribe.remove(old.identity)
            val at = context.origin
            context.level.sendParticles(ModParticles.scrap(), at.x, at.y + 1.1, at.z, 6, 0.15, 0.1, 0.15, 0.02)
        }
    }

    /**
     * Someone else's power on a sheet of paper: it works once and burns.
     *
     * A wrapper round the very power it records, not a copy of it. The identity is its own, so cooldowns, modes and sessions
     * of the page never mix with those of the same power if the Scribe has it too. What the power is told of the world is
     * [Copied]: a weaker Sequence, reckoned from [owner]'s, who showed it, and the mode picked for the page. So a power asks
     * its strength of the context and never of the Beyonder: the Scribe's own Sequence is not what is on the paper.
     *
     * A page belongs to one notebook, so unlike any other ability it may keep a state: is it burning.
     */
    internal class Page(private val inner: ActiveAbility, private val owner: Sequence) : ActiveAbility(AbilityIdentity.of(Notebook.PAGE_PREFIX + inner.identity.id)) {

        private val level = Notebook.levelOf(inner.identity)
        val high: Boolean get() = Notebook.isHigh(level)

        /** The sheet is torn out and has not burnt down yet. */
        private var burning = false

        /** The power has begun and is not over: it waits for something, or is kept up. Cast again, it is the same power's second word. */
        private var open = false

        /** It has worked: whatever is left of it is not worth saving. */
        var spent = false
            private set

        private var turn = 0

        private val strength = Notebook.strength(owner, level)

        val saved: String get() = Notebook.saved(identity, owner)

        /** Whether a new record of the same power is worth more, and this one is not in use. */
        fun yieldsTo(other: Page): Boolean = !burning && !open && other.strength.level < strength.level

        override val displayName: Component = Component.literal("${inner.displayName.string} (запис)")
        override val spiritualityCost: Int get() = inner.spiritualityCost
        override fun cooldownSeconds(sequence: Sequence): Int = inner.cooldownSeconds(strength)
        override fun periodicCost(sequence: Sequence): Int = inner.periodicCost(strength)
        override fun modes(sequence: Sequence): List<AbilityMode> = inner.modes(strength)
        override val castsWhileRestrained: Boolean get() = inner.castsWhileRestrained
        override val spoken: Boolean get() = inner.spoken
        override val icon: ItemStack get() = ItemStack(Items.WRITTEN_BOOK)

        override fun description(sequence: Sequence): Component = Component.literal(
            "Сторінка зошита: згорить, щойно ви застосуєте силу.\n" + inner.description(strength).string,
        )

        override fun canCast(context: CastContext): Boolean = inner.canCast(copied(context))

        override fun contestedTarget(context: CastContext): LivingEntity? = inner.contestedTarget(copied(context))

        override fun switchMode(context: AbilityContext): Boolean =
            open && inner.switchMode(Switched(context, strength, modesOf(context)))

        private fun copied(context: CastContext): CastContext = Copied(context, strength, modesOf(context))

        /** The mode picked for the page, told to the power as its own. */
        private fun modesOf(context: AbilityContext) = AbilityModes().also { modes ->
            context.modes.of(context.caster.uuid, this, context.sequence)?.let { modes.select(context.caster.uuid, inner, strength, it.id) }
        }

        override fun cast(context: CastContext): AbilityOutcome {
            if (burning) return AbilityOutcome.failed("Сторінка вже горить")
            val caster = context.caster
            if (open) return inner.cast(copied(context)).also { follow(context, it, again = true) }
            burning = true
            show(caster, Sheet.Kind.CAST)
            sound(caster, SoundEvents.BOOK_PAGE_TURN, pitch = 0.7f)
            context.scheduling.after(Sheet.RELEASE) {
                burning = false
                if (AbilityServices.playerOf(caster.uuid) !== caster || !caster.isAlive) return@after
                val outcome = if (Restraints.isRestrained(caster) && !castsWhileRestrained) AbilityOutcome.failed("Вас тримають")
                else inner.cast(copied(context))
                if (outcome is AbilityOutcome.Failed) {
                    // Nothing came out of it: the fire goes back, and the page with it.
                    show(caster, Sheet.Kind.RETURN)
                    context.messaging.hint(caster, outcome.message, Fizzle.SPARK)
                    return@after
                }
                if (outcome is AbilityOutcome.Done && !context.cast.isComplete) context.cast.complete()
                sound(caster, SoundEvents.FIRECHARGE_USE, 0.35f, 1.6f)
                follow(context, outcome, again = false)
                AbilityServices.statePump.pushNow(caster.uuid)
            }
            return AbilityOutcome.Awaiting()
        }

        /**
         * When the page is gone: at once, if the power is done; else when what it waits for has happened, or it is no longer
         * kept up. A power that came to nothing leaves the page as it was.
         */
        private fun follow(context: CastContext, outcome: AbilityOutcome, again: Boolean) {
            if (outcome is AbilityOutcome.Failed) return
            val owner = context.caster.uuid
            val scheduling = context.scheduling
            val kept = periodicCost(context.sequence) > 0
            val mine = ++turn
            if (outcome is AbilityOutcome.Done && (again || !kept || !scheduling.isRunning(owner, identity))) return burn(owner)
            open = true
            spent = outcome is AbilityOutcome.Done
            lasting(scheduling, WAIT_TICKS, FOLLOW_PERIOD, end = { if (mine == turn) open = false }) { age ->
                if (mine != turn) return@lasting false
                val running = scheduling.isRunning(owner, identity)
                spent = spent || context.cast.isComplete
                if (spent && !(kept && running)) {
                    burn(owner)
                    return@lasting false
                }
                running || age < PATIENCE_TICKS
            }
        }

        private fun burn(owner: UUID) {
            turn++
            open = false
            spent = true
            if (AbilityServices.beyonders.of(owner)?.remove(identity) != true) return
            // The hand goes back to the pen.
            if (AbilityServices.selection.of(owner) == identity) AbilityServices.selection.select(owner, IDENTITY)
            BeyonderStatus.pushRoster(AbilityServices.playerOf(owner) ?: return)
            AbilityServices.statePump.pushNow(owner)
        }

        private fun show(caster: ServerPlayer, kind: Sheet.Kind) =
            ModChannels.WORLD_EFFECT.sendTo(PlayerLookup.tracking(caster) + caster, Sheet(kind, caster.id, inner.identity.id))
    }

    private class Switched(base: AbilityContext, override val sequence: Sequence, override val modes: AbilityModes) : AbilityContext by base

    private class Copied(base: CastContext, override val sequence: Sequence, override val modes: AbilityModes) : CastContext by base

    companion object {
        val IDENTITY: AbilityIdentity = AbilityIdentity.of("door_record")

        private const val COOLDOWN_SECONDS = 20
        private const val FOLLOW_PERIOD = 2

        /** How long an open page waits for a power that is not kept up, and how long it is watched at all. */
        private const val PATIENCE_TICKS = 60 * TICKS_PER_SECOND
        private const val WAIT_TICKS = 3600 * TICKS_PER_SECOND

        /** A page worth saving: one whose power has already come out of it is not. */
        fun isPage(spec: AbilitySpec): Boolean = spec is Page && !spec.spent

        /** The pages worth saving, as [page] reads them back. */
        fun pagesOf(abilities: Collection<AbilitySpec>): List<String> = abilities.filter(::isPage).map { (it as Page).saved }

        /** A saved page, written again round whatever power it records: the notebook outlives a restart. */
        fun page(identity: AbilityIdentity): AbilitySpec? {
            val page = Notebook.identityOf(identity.id)
            val recorded = AbilityIdentity.of(Notebook.source(page).takeIf { it != page } ?: return null)
            val power = ModPathways.ability(recorded)?.takeIf(::isRecordable) as? ActiveAbility ?: return null
            // An old page does not say who showed it: someone who had only just learnt it, then.
            return Page(power, Notebook.ownerOf(identity.id) ?: Sequence(Notebook.levelOf(recorded)))
        }

        /**
         * Only what is **done** leaves a pattern: an active power, and one with an effect of its own. Those left out only
         * handle other people's powers or one's own puppets; a copy is not copied again. Nor is there anything to write of a
         * power that lives by being owned: the Spectator's memory gathers faces all along, and a page would come to it empty.
         */
        fun isRecordable(spec: AbilitySpec): Boolean =
            spec is ActiveAbility && spec !is Page && spec !is Ticking && spec.identity.id !in FORBIDDEN && !Notebook.isHandmade(spec.identity.id)

        private val FORBIDDEN = setOf(
            "door_record",
            "whitetower_analysis",
            // Empty without a Library behind it.
            "whitetower_imitation",
            "whitetower_spellcasting",
            // It walks into a body of the caster's own, and keeps their powers, pages and all, until they come back.
            "fool_marionette_possession",
            // The dead live on in the Gatekeeper's body after the cast; with the page burnt there would be no letting them out.
            "death_internal_underworld",
        )

        private fun sound(at: LivingEntity, sound: SoundEvent, volume: Float = 0.8f, pitch: Float = 1f) =
            at.level().playSound(null, at.x, at.eyeY, at.z, sound, SoundSource.PLAYERS, volume, pitch)
    }
}
