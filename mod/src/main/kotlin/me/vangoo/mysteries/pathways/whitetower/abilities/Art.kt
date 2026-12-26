package me.vangoo.mysteries.pathways.whitetower.abilities

import me.vangoo.domain.spells.Bend
import me.vangoo.domain.spells.Essence
import me.vangoo.domain.spells.Facet
import me.vangoo.domain.spells.Form
import me.vangoo.domain.spells.Joint
import me.vangoo.domain.spells.Link
import me.vangoo.domain.spells.Spell
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.pathways.whitetower.arts.Arts
import me.vangoo.mysteries.pathways.whitetower.arts.Repertoire
import me.vangoo.mysteries.pathways.whitetower.arts.Work
import net.minecraft.network.chat.Component
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import java.util.UUID

/** One spell a Magister has put together and signed, as a power of their own ([Repertoire]). One to a player. */
internal class Art(private val owner: UUID, val spell: Spell) : ActiveAbility(Repertoire.identity(spell)) {

    private val known get() = AbilityServices.playerOf(owner)?.let { Repertoire.art(it, spell.code) }
    private var busyUntil = 0L

    override val displayName: Component get() = Component.literal(known?.name ?: said(spell.first).replaceFirstChar { it.uppercase() })
    override val spiritualityCost: Int get() = spell.price(known?.facets.orEmpty().mapNotNull { id -> Facet.entries.firstOrNull { it.id == id } })
    override fun cooldownSeconds(sequence: Sequence): Int = spell.cooldown()
    override val icon: ItemStack get() = ItemStack(Items.WRITTEN_BOOK)

    override fun description(sequence: Sequence): Component = Component.literal(
        "Заклинання, яке ви склали.\n▪ " + said(spell.first).replaceFirstChar { it.uppercase() } +
            (spell.second?.let { "\n▪ ${WHEN[spell.joint]}: ${said(it)}" } ?: "") + "\n▪ Відкат ${spell.cooldown()} с",
    )

    override fun cast(context: CastContext): AbilityOutcome {
        val caster = context.caster
        if (Work.waits(caster.uuid, spell.code)) {
            // The second word of a spell that waits for it: free, and only now does it rest.
            Work.click(caster.uuid, spell.code)
            context.cooldowns.set(caster.uuid, identity, spell.cooldown())
            AbilityServices.statePump.pushNow(caster.uuid)
            return AbilityOutcome.Awaiting()
        }
        val now = AbilityServices.scheduler.tick
        if (busyUntil > now) return AbilityOutcome.Awaiting()
        busyUntil = now + 20
        Arts.throwing(context, spell, identity.id) {
            busyUntil = 0
            context.cast.complete()
            if (spell.joint == Joint.CLICK) context.cooldowns.clear(caster.uuid, identity)
            for (other in context.beyonder.abilities) if (other is Art && context.cooldowns.remainingSeconds(caster.uuid, other.identity) < Arts.PAUSE && !Work.waits(caster.uuid, other.spell.code) && !(other === this && spell.joint == Joint.CLICK)) {
                context.cooldowns.set(caster.uuid, other.identity, Arts.PAUSE)
            }
            AbilityServices.statePump.pushNow(caster.uuid)
        }
        return AbilityOutcome.Awaiting()
    }

    companion object {
        val FORMS = mapOf(Form.RAY to "промінь", Form.BALL to "куля", Form.WALL to "стіна", Form.ARMOUR to "обладунок", Form.SEAL to "печать", Form.TOUCH to "дотик")
        val OF = mapOf(
            Essence.FIRE to "вогню", Essence.FROST to "морозу", Essence.WIND to "вітру", Essence.LIGHT to "світла", Essence.STONE to "каменю", Essence.LIGHTNING to "блискавки", Essence.LIFE to "життя",
            Essence.SMOULDER to "тління", Essence.THIRST to "спраги", Essence.PULL to "тяги", Essence.DARK to "пітьми", Essence.LIFT to "легкості", Essence.HUSH to "тиші", Essence.WITHER to "в'янення",
            Essence.STEAM to "пари", Essence.WHIRL to "вихору", Essence.EMBER to "жару", Essence.BLIZZARD to "хуртовини", Essence.CRYSTAL to "кришталю", Essence.STORM to "грози", Essence.ROOTS to "коріння", Essence.DAWN to "світанку",
        )
        private val WAYS = mapOf(Bend.ECHO to "луна повторить", Bend.LEAP to "стрибає на сусідів", Bend.SPLIT to "ділиться на три", Bend.RETURN to "повертається", Bend.QUIET to "без світла й звуку")
        private val WHEN = mapOf(Joint.STRUCK to "Де влучило", Joint.LATER to "Через 2 с там само", Joint.HURT to "Коли вдарять носія", Joint.CLICK to "Коли застосуєте вдруге")

        fun said(link: Link): String = "${FORMS[link.form]} ${OF[link.carries]}" + (WAYS[link.bend]?.let { ", $it" } ?: "")
    }
}
