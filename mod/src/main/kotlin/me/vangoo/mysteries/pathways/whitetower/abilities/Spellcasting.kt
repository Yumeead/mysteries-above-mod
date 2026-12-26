package me.vangoo.mysteries.pathways.whitetower.abilities

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.pathways.whitetower.arts.Benches
import net.minecraft.network.chat.Component

/**
 * White Tower, Seq. 5 (Mysticism Magister): **Mystic Arts** (`docs/pathways/whitetower-mystic-arts.md`).
 *
 * A Magister does not have spells, they put them together. This power opens the workshop over a lectern with a book on it, and
 * closes it with the spell pressed into the page. The name written under it there signs the book, and the spell becomes a power of its own
 * ([Art]): that is what is cast in a fight. Putting together costs nothing; what is put together does.
 */
class Spellcasting : ActiveAbility(AbilityIdentity.of("whitetower_spellcasting")) {

    override val displayName: Component = Component.literal("Містичні мистецтва")
    override val spiritualityCost: Int = 0
    override fun cooldownSeconds(sequence: Sequence): Int = 0

    override fun description(sequence: Sequence): Component = Component.literal(
        "Відкриває над кафедрою майстерню, де ви складаєте власні заклинання з деталей.\n" +
            "▪ Потрібна книга з пером на кафедрі. Дайте заклинанню назву, і воно стане вашим\n" +
            "▪ Деталі дають Опановані сили й Аналіз істот і речей\n" +
            "▪ Дві сутності в одній оправі іноді сплавляються\n" +
            "▪ Барвник на кафедрі змінює колір заклинання, вогонь спалює книгу й пам'ять про нього",
    )

    override fun cast(context: CastContext): AbilityOutcome = Benches.cast(context) ?: AbilityOutcome.failed("Потрібна кафедра з книгою")
}
