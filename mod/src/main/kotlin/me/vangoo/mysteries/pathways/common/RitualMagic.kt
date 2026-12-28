package me.vangoo.mysteries.pathways.common

import me.vangoo.domain.rituals.AltarReading
import me.vangoo.domain.rituals.Lack
import me.vangoo.domain.rituals.Need
import me.vangoo.domain.rituals.Rite
import me.vangoo.domain.rituals.RiteBook
import me.vangoo.domain.rituals.RiteDomain
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.session
import me.vangoo.mysteries.effect.refused
import me.vangoo.mysteries.pathways.common.rite.Blades
import me.vangoo.mysteries.pathways.common.rite.Ceremonies
import me.vangoo.mysteries.pathways.common.rite.Ceremony
import me.vangoo.mysteries.pathways.common.rite.LuckWalk
import me.vangoo.mysteries.pathways.common.rite.RiteEffects
import me.vangoo.mysteries.pathways.common.rite.RiteGifts
import me.vangoo.mysteries.pathways.common.rite.Souls
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer

/**
 * The shared Seq. 9 power: **Ritual Magic** (White Tower plan, §5). An altar is built out of candles and an offering, and
 * what stands there decides which rite it is ([RiteBook]); the rite itself is led by the body, not by a menu: see [Ceremony].
 *
 * [tower]: the White Tower knows rites better than anyone and learns more of them with every Sequence.
 */
class RitualMagic(
    identity: AbilityIdentity = AbilityIdentity.of("common_ritual_magic"),
    private val tower: Boolean = false,
) : ActiveAbility(identity) {

    override val displayName: Component = Component.literal("Ритуальна магія")

    override val spiritualityCost: Int = 50

    override fun cooldownSeconds(sequence: Sequence): Int = 30

    override fun description(sequence: Sequence): Component = Component.literal(buildString {
        append("Ви ставите свічки, щось віддаєте й отримуєте за це оберіг, удачу чи відповідь.\n")
        append("\nПідготовка\n")
        append("1. Поставте свічки на землю поруч із собою, кожну на окремий блок. Якщо їх три, то дві кольорові стоять далі, а третя, будь-яка, ближче до вас.\n")
        append("2. Киньте приношення між свічками.\n")
        append("3. Візьміть у руку мідний, залізний або золотий меч і застосуйте здібність.\n")
        append("\nСам обряд\n")
        append("4. Повільно оберніться з мечем на повне коло. За ним виросте стіна.\n")
        append("5. Подивіться на кожну свічку, доки вона не загориться: спершу дальня ліва, за нею дальня права, а тоді ближня.\n")
        append("6. Не сходьте з місця, поки перед вами пишеться молитва.\n")
        append("7. Отримавши своє, погасіть свічки поглядом у зворотному порядку, від ближньої. Підете без цього, і той, кого ви кликали, лишиться біля вівтаря й шукатиме вас.\n")
        append("\nУдар, крок за стіну чи погасла свічка зривають обряд.\n")
        append("\nКого кличуть дві дальні свічки\n")
        append("▪ Ніч: чорна й червона\n▪ Сонце: жовта й біла\n▪ Буря: синя й блакитна\n▪ Знання: блакитна й коричнева\n▪ Таємниця: сіра й фіолетова\n")
        append("\nЩо ви вже вмієте")
        RiteBook.known(sequence.level, tower).sortedByDescending { it.sequence }.forEach { append("\n▪ ${told(it)}") }
        if (RiteBook.expert(sequence.level, tower)) append("\n\nЗамість названого приношення годиться схоже. А ще обряд можна відкласти: застосуйте здібність, коли палите свічки чи молитесь, і він чекатиме на вас 10 хвилин.")
        if (RiteBook.master(sequence.level, tower)) append("\n\nСтіну й свічки ви робите вдвічі швидше. Дар може забрати й інший гравець, якщо присяде у вашому колі.")
    })

    override fun cast(context: CastContext): AbilityOutcome {
        val player = context.caster
        Ceremonies.of(player.uuid)?.let { rite ->
            // Called again it is set aside, taken up or, while nothing is given yet, let go.
            if (!rite.again(player)) context.scheduling.stop(player.uuid, identity)
            return AbilityOutcome.Awaiting()
        }
        val level = context.level
        val sequence = context.sequence
        val survey = Altar.survey(level, player.blockPosition())
        val pending = context.cast
        val expert = RiteBook.expert(sequence.level, tower)

        // The altar itself says why it stays silent.
        fun refused(why: Component) = survey.heart?.let { context.refused(why, it.add(0.0, WORDS_OVER, 0.0)) } ?: context.refused(why)
        fun refused(why: String) = refused(Component.literal(why))

        if (survey.wicks.isEmpty()) {
            val corners = LuckWalk.square(level, Rite.LUCK.offerings.single().accepted(expert), player.position())
                ?: return refused("Поруч немає ні свічок, ні хліба в чотирьох кутах")
            context.session { LuckWalk(corners, RiteBook.master(sequence.level, tower), pending).run(this) }
            return AbilityOutcome.Awaiting()
        }
        if (!Blades.held(player)) return refused("Стіну креслять клинком із чистого металу: мідним, залізним чи золотим мечем")
        if (survey.wicks.any { it.crowded }) return refused("Кожна свічка має стояти окремо")
        if (survey.wicks.size > RiteBook.DEITY) return refused("Свічок має бути не більше трьох")

        val reading = reading(survey, player)
        val rite = RiteBook.choose(reading, sequence.level, tower)
            ?: return refused(
                RiteBook.beyond(reading, sequence.level, tower)?.let { Component.literal(TOO_EARLY) }
                    ?: RiteBook.nearest(reading, sequence.level, tower)?.let(::lacking) ?: Component.literal("Цей вівтар ні до кого не звернений"),
            )
        refusal(rite, survey, player, reading.domain, sequence.level)?.let { return refused(it) }

        val ceremony = Ceremony(
            player.uuid, sequence, tower, level, player.position(), rite, reading.domain, survey.ordered(player.position()), wanted(rite, survey), survey.heart!!, player.yRot, player.id, pending,
        )
        Ceremonies.begin(ceremony)
        context.session {
            try {
                ceremony.run(this)
            } finally {
                Ceremonies.end(ceremony)
            }
        }
        return AbilityOutcome.Awaiting()
    }

    private fun reading(survey: Altar.Survey, player: ServerPlayer): AltarReading {
        val domain = survey.domain(player.position())
        return survey.reading(player.position(), buildSet {
            if (domain != null && RiteGifts.favour(player, domain) >= RiteGifts.DEBT) add(Need.FAVOUR)
            if (player.isShiftKeyDown) add(Need.BLOOD)
        })
    }

    /** Only what the rite asked for: another thing lying by is not its business and may be taken away. */
    private fun wanted(rite: Rite, survey: Altar.Survey) = when {
        Need.VALUABLE in rite.needs -> survey.laid.filter { Altar.worth(it.item) != me.vangoo.domain.rituals.SacrificeKind.TRIFLE }
        rite.bare -> emptyList()
        else -> survey.laid
    }

    /** What is known at once to come to nothing is refused before anything is spent. */
    private fun refusal(rite: Rite, survey: Altar.Survey, player: ServerPlayer, domain: RiteDomain?, sequence: Int): String? = when (rite) {
        Rite.MEDIUMSHIP -> "Тут ніхто не помирав".takeIf { RiteEffects.lastDeath(player.level(), survey.heart!!) == null }
        Rite.MIRROR -> "Повз це місце давно ніхто не проходив".takeIf { RiteEffects.passed(player.level(), survey.heart!!, player.uuid).isEmpty() }
        Rite.SOULFALL -> "Кликати нікого".takeIf { Souls.reachable(null, player).isEmpty() }
        Rite.SECRET_DEED -> "Невідомого для вас тут не лишилося".takeIf { RiteEffects.unknown(player, sequence, domain).isEmpty() }
        else -> null
    }

    private fun lacking(lack: Lack): Component {
        val text = Component.literal("${name(lack.rite)}, бракує: ")
        val parts = lack.candles.map { it to 1 } + lack.items
        parts.forEachIndexed { i, (id, count) ->
            if (i > 0) text.append(", ")
            text.append(Component.translatable((if (id.endsWith("candle")) "block" else "item") + ".minecraft.$id"))
            if (count > 1) text.append(" ×$count")
        }
        lack.needs.forEachIndexed { i, need -> text.append((if (i > 0 || parts.isNotEmpty()) ", " else "") + wanted(need)) }
        return text
    }

    companion object {
        private const val WORDS_OVER = 1.3

        /** Said of an altar that is ready before its caster is. Neither the rite nor its Sequence is given away. */
        const val TOO_EARLY = "Цей обряд поки недоступний"

        fun name(rite: Rite): String = when (rite) {
            Rite.LUCK -> "Підсилення удачі"
            Rite.SANCTIFICATION -> "Освячення"
            Rite.SACRIFICE -> "Жертва"
            Rite.BESTOWMENT -> "Дарування"
            Rite.DUALITY -> "Дуалістичний обряд"
            Rite.MEDIUMSHIP -> "Медіумство"
            Rite.MIRROR -> "Дзеркало"
            Rite.WALL -> "Стіна духовності"
            Rite.SOULFALL -> "Падіння душі"
            Rite.SECRET_DEED -> "Таємне діяння"
        }

        fun wanted(need: Need): String = when (need) {
            Need.THING -> "зношена чи проклята річ"
            Need.VALUABLE -> "щось цінне"
            Need.POWER -> "інгредієнт або Характеристика"
            Need.FAVOUR -> "давніші дари цій царині"
            Need.BLOOD -> "ваша кров (присядьте)"
        }

        private fun told(rite: Rite): String = "${name(rite)}: " + when (rite) {
            Rite.LUCK -> "день везіння, коли й удар часом минає вас. Свічок не треба. Покладіть хліб у чотирьох кутах квадрата, застосуйте здібність і йдіть від кута до кута за димом"
            Rite.SANCTIFICATION -> "лагодить зношену річ. 1 свічка, залізний чи золотий зливок і сама річ. З трьома свічками Сонця ще й палить прокляття"
            Rite.SACRIFICE -> "повертає духовність, а той, кому ви жертвуєте, це запам'ятає. 3 свічки й щось цінне: діамант, зливок, зачарована річ"
            Rite.BESTOWMENT -> "оберіг від того, кому ви вже жертвували. 3 свічки тих самих кольорів і жодного приношення"
            Rite.DUALITY -> "два чи три обереги з однієї речі. 2 свічки та інгредієнт зілля або Характеристика"
            Rite.MEDIUMSHIP -> "покаже останнє, що бачив мертвий. 3 свічки Ночі й кістка, просто на місці смерті"
            Rite.MIRROR -> "покаже всіх, хто недавно тут проходив. 3 свічки Ночі або Знання, скло й аметистовий уламок"
            Rite.WALL -> "ваша стіна лишиться стояти й не пустить ворогів та їхні стріли. 1 свічка й лазурит"
            Rite.SOULFALL -> "душа далекого гравця прийде поговорити, якщо він погодиться. 3 свічки Знання, папір і перо"
            Rite.SECRET_DEED -> "ви зрозумієте силу, якої ще не знаєте, але заплатите кров'ю та глуздом. 3 свічки без приношення, і починати треба навприсядки"
        }
    }
}
