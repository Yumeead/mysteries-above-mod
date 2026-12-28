package me.vangoo.mysteries.pathways.whitetower.abilities

import me.vangoo.domain.abilities.AbilitySpec
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityContext
import me.vangoo.mysteries.ability.PermanentPassiveAbility
import me.vangoo.mysteries.ability.context.on
import me.vangoo.mysteries.ability.Ticking
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.event.AbilityCast
import me.vangoo.mysteries.event.CreatureCast
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.TowerPayload
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.common.Notebook
import me.vangoo.mysteries.pathways.whitetower.arts.Repertoire
import me.vangoo.mysteries.pathways.whitetower.Keepsakes
import me.vangoo.mysteries.pathways.whitetower.Library
import me.vangoo.mysteries.pathways.whitetower.Observation
import me.vangoo.mysteries.pathways.whitetower.Library.Degree
import me.vangoo.mysteries.pathways.whitetower.Remains
import me.vangoo.mysteries.pathways.whitetower.Unread
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.inventory.EnchantmentMenu
import net.minecraft.world.item.enchantment.Enchantment

/**
 * White Tower, Seq. 9 (Reader): **Enhanced Mind** (plan, §7.2–7.3).
 *
 * Nothing slips past a Reader, and nothing is forgotten:
 *
 * - a power used before their eyes is recognised, and its sign comes to them ([Library]);
 * - what lay in every chest they once shut is remembered ([Keepsakes]): [Reading] a thing in the hand shows where there is more;
 * - an enchanting table's runes are words to them, all of them;
 * - a book nobody has read calls ([Unread]);
 * - from Seq. 8 a trap and a hiding place pale before they are stepped on, and a robbed chest shows what lay in it ([Observation]).
 *
 * No numbers and no line above the hotbar: each of them is met where the thing itself is. Seeing hearts and Sequences is
 * the Visionary's; what a thing is by nature is asked with [Reading].
 */
class EnhancedMind :
    PermanentPassiveAbility(AbilityIdentity.of("whitetower_enhanced_mind")),
    Ticking {

    override val tickPeriodTicks: Int = 2

    override val displayName: Component = Component.literal("Загострений розум")

    override fun description(sequence: Sequence): Component = Component.literal(
        "Ви помічаєте все й нічого не забуваєте.\n" +
            "▪ Сила, застосована у вас на очах, стає на полицю Бібліотеки\n" +
            "▪ Пам'ятаєте вміст усіх скринь, у які заглядали: прочитайте річ у руці й побачите, де лежить така сама\n" +
            "▪ Руни на столі зачарування для вас звичайні слова\n" +
            "▪ Непрочитаний трактат поруч шелестить сторінками" +
            if (sequence.level > OBSERVES) "" else
                "\n▪ Пастки, заражений камінь і підозрілий пісок за 8 бл. біліють, щойно потраплять вам на очі\n" +
                    "▪ В обкраденій скрині видно, що там лежало",
    )

    override fun onActivate(context: AbilityContext) {
        val owner = context.caster.uuid
        fun notice(body: LivingEntity, power: AbilitySpec?, sequence: Int, real: Boolean = true) {
            if (body.uuid == owner || power == null || !Library.shelved(power)) return
            val reader = AbilityServices.playerOf(owner) ?: return
            val id = Notebook.source(power.identity.id)
            if (!sees(reader, body)) return
            val fresh = Library.learn(reader, mapOf(id to Degree.SEEN)).isNotEmpty()
            // A Polymath sees it to work on; the rest see it once, and there is nothing to take apart in what a fellow has just put together.
            if (!(real && Analysis.heap(reader, body, id, sequence)) && fresh) {
                if (real) ModChannels.TOWER.sendTo(listOf(reader), TowerPayload.Used(body.id, id, foreign = true, known = false))
                ModChannels.TOWER.sendTo(listOf(reader), TowerPayload.Learned(id, body.position().add(0.0, body.bbHeight * 0.7, 0.0)))
            }
        }
        context.events.on<AbilityCast> { notice(it.caster, ModPathways.ability(AbilityIdentity.of(Notebook.source(it.spec.identity.id))), AbilityServices.beyonders.of(it.caster.uuid)?.sequenceLevel ?: LEAST, !Notebook.isImitation(it.spec.identity.id)) }
        context.events.on<CreatureCast> { notice(it.caster, ModPathways.ability(it.power), it.sequence) }
        Library.sync(context.caster)
        Imitation.refresh(context.caster)
        Repertoire.refresh(context.caster, always = true)
    }

    override fun onDeactivate(context: AbilityContext) {
        Keepsakes.forget(context.caster.uuid)
        Unread.forget(context.caster.uuid)
        Observation.forget(context.caster.uuid)
    }

    override fun tick(context: AbilityContext) {
        val reader = context.caster
        Keepsakes.watch(reader)
        val now = context.level.server.tickCount
        if ((now + reader.id) % LISTEN < 2) {
            Unread.listen(reader)
            // An ascension, a fall or an operator may have changed what may be held ready.
            Imitation.refresh(reader)
            Repertoire.refresh(reader)
        }
        if ((now + reader.id) % 10 < 2) Repertoire.watch(reader)
        if (context.sequence.level <= Imitation.POLYMATH && (now + reader.id) % LOOK < 2) Remains.show(reader)
        if (context.sequence.level <= OBSERVES) {
            if ((now + reader.id) % LOOK < 2) Observation.look(reader)
            Observation.chest(reader)
        }
        if (now % 4 < 2) (reader.containerMenu as? EnchantmentMenu)?.let { runes(reader, it) }
    }

    /** All that each offer holds, not only the one the table hints at. ponytail: sent anew five times a second while the table is open; the client drops what it already has. */
    private fun runes(reader: ServerPlayer, menu: EnchantmentMenu) {
        val item = menu.getSlot(0).item
        val offers = List(3) { slot ->
            if (item.isEmpty || menu.costs[slot] <= 0) emptyList()
            else menu.getEnchantmentList(reader.registryAccess(), item, slot, menu.costs[slot]).map { Enchantment.getFullname(it.enchantment(), it.level()) }
        }
        ModChannels.TOWER.sendTo(listOf(reader), TowerPayload.Runes(offers))
    }

    private fun sees(reader: ServerPlayer, body: LivingEntity): Boolean {
        val to = body.boundingBox.center.subtract(reader.eyePosition)
        return body.level() === reader.level() && to.length() < RANGE && (to.length() < 2 || to.normalize().dot(reader.getViewVector(1f)) > SIGHT) && reader.hasLineOfSight(body)
    }

    private companion object {
        const val RANGE = 30.0
        /** A little wider than the screen: the corner of the eye counts. */
        const val SIGHT = 0.5
        const val LISTEN = 40
        const val LEAST = 9
        const val LOOK = 20
        /** From this Sequence on. */
        const val OBSERVES = 8
    }
}
