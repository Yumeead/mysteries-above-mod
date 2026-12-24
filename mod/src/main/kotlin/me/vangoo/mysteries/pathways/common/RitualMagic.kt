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
        append("Обряд веде тіло: клинок, погляд і нерухомість. Який саме, вирішують свічки й приношення на землі.\n")
        append("▪ Клинок: мідний, залізний чи золотий меч у руці. Оберніться з ним повільно навколо себе\n")
        append("▪ Дивіться на ґноти: дальні свічки зліва направо, потім ближню. Далі стійте нерухомо\n")
        append("▪ Прощання: ближня свічка, потім дальні справа наліво. Хто не попрощався, того не відпустять\n")
        append("▪ 1 свічка: до себе. 2: до сили в речі. 3: до вищої істоти, її кличуть дві дальні\n")
        append("▪ Ніч: чорна й червона. Сонце: жовта й біла. Буря: синя й блакитна. Знання: блакитна й коричнева. Таємниця: сіра й фіолетова\n")
        RiteBook.known(sequence.level, tower).sortedByDescending { it.sequence }.forEach { append("▪ ${told(it)}\n") }
        if (RiteBook.expert(sequence.level, tower)) append("▪ Згодяться й споріднені приношення. Повторний виклик відкладає обряд на 10 хвилин і повертає до нього\n")
        if (RiteBook.master(sequence.level, tower)) append("▪ Обряди вдвічі швидші, а дар може взяти той, хто присів у колі\n")
        append("▪ Удар, крок за стіну чи згасла свічка обривають обряд")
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

        if (survey.wicks.isEmpty()) {
            val corners = LuckWalk.square(level, Rite.LUCK.offerings.single().accepted(expert), player.position())
                ?: return AbilityOutcome.failed("Поруч немає ні свічок, ні хліба в чотирьох кутах")
            context.session { LuckWalk(corners, RiteBook.master(sequence.level, tower), pending).run(this) }
            return AbilityOutcome.Awaiting()
        }
        if (!Blades.held(player)) return AbilityOutcome.failed("Стіну креслять клинком із чистого металу: мідним, залізним чи золотим мечем")
        if (survey.wicks.any { it.crowded }) return AbilityOutcome.failed("Кожна свічка має стояти окремо")
        if (survey.wicks.size > RiteBook.DEITY) return AbilityOutcome.failed("Свічок має бути не більше трьох")

        val reading = reading(survey, player)
        val rite = RiteBook.choose(reading, sequence.level, tower)
            ?: return AbilityOutcome.Failed(RiteBook.nearest(reading, sequence.level, tower)?.let(::lacking) ?: Component.literal("Цей вівтар ні до кого не звернений"))
        refusal(rite, survey, player, reading.domain, sequence.level)?.let { return AbilityOutcome.failed(it) }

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

        private fun told(rite: Rite): String = "${name(rite)}. " + when (rite) {
            Rite.LUCK -> "Без вівтаря: хліб у чотирьох кутах, обійдіть їх проти годинникової стрілки. День удачі, і часом удар минає вас"
            Rite.SANCTIFICATION -> "1 свічка або 3 для Сонця, залізо чи золото й річ. Лагодить її, а Сонце ще й палить прокляття"
            Rite.SACRIFICE -> "3 свічки й щось цінне. Повертає духовність, а істота запам'ятає щедрість"
            Rite.BESTOWMENT -> "3 свічки й порожній вівтар. Щедрим раніше дарує оберіг своєї царини"
            Rite.DUALITY -> "2 свічки, інгредієнт або Характеристика. Два чи три обереги"
            Rite.MEDIUMSHIP -> "3 свічки Ночі й кістка там, де хтось загинув. Останнє, що бачив мертвий"
            Rite.MIRROR -> "3 свічки Ночі або Знання, скло й аметист. Усі, хто недавно був поруч"
            Rite.WALL -> "1 свічка й лазурит. Стіна стоїть сама: не пускає ворогів і чужі стріли"
            Rite.SOULFALL -> "3 свічки Знання, папір і перо. Душа далекого гравця прийде поговорити, якщо згодиться"
            Rite.SECRET_DEED -> "3 свічки, порожній вівтар, почати навприсядки. Незнана сила стає зрозумілою ціною крові й глузду"
        }
    }
}
