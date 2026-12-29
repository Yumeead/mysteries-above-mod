package me.vangoo.mysteries.pathways.tyrant.abilities

import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityMode
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.session
import me.vangoo.mysteries.ability.sessionRunning
import me.vangoo.mysteries.ability.stopSession
import me.vangoo.mysteries.net.payload.TyrantShape.Voice
import me.vangoo.mysteries.pathways.tyrant.Anger
import me.vangoo.mysteries.pathways.tyrant.SeaKin
import me.vangoo.mysteries.pathways.tyrant.Song
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.minecraft.network.chat.Component
import kotlin.math.roundToInt

/**
 * Tyrant, Seq. 5 (Ocean Songster): **Singing**. One voice and four songs: a charm, a discord, a thunder and the call of the sea.
 * A song is led ([Song]): one walks and sings, and every second a wave of the voice goes a step further into whoever hears it.
 */
class Singing : ActiveAbility(Song.SINGING) {

    override val displayName: Component = Component.literal("Спів")

    override val spoken: Boolean get() = true

    override val spiritualityCost: Int = 120

    override fun cooldownSeconds(sequence: Sequence): Int = COOLDOWN_SECONDS

    override fun modes(sequence: Sequence): List<AbilityMode> = Voice.Kind.entries.map { AbilityMode(it.name.lowercase(), Component.literal(NAMES.getValue(it))) }

    override fun description(sequence: Sequence): Component = Component.literal(
        "Ви співаєте до ${waves(sequence)} с, і голос б'є по самій душі. Затулені вуха й стіни не рятують, лише відстань.\n" +
            "▪ Щосекунди хвиля на ${Voice.RADIUS.toInt()} бл. Перша повертає слухачеві голову, третя діє, п'ята забирає зовсім. Хто вийшов із кола, той урятувався\n" +
            "▪ Чари: з третьої хвилі витікає духовність і сили зриваються, з п'ятої ноги самі несуть до вас. Доспівали до кінця: ваш гнів одразу на другому ступені\n" +
            "▪ Какофонія: моби б'ються між собою, люди бачать усіх однаковими тінями. З п'ятої хвилі сил немає зовсім, а шкода від ударів більша на чверть\n" +
            "▪ Грім: секунда вдиху й один удар голосом. Відкидає, приголомшує і зриває все, що хтось готував, а потім ще ${Song.DEAFENS / TICKS_PER_SECOND} с ніхто з них не може застосувати сили\n" +
            "▪ Поклик моря: біля води з глибини приходять потопельники, дельфіни й вартові, стають за вас і лишаються ще на ${SeaKin.STAYS / TICKS_PER_SECOND} с\n" +
            "▪ Ближче ніж за ${Voice.NEAR.toInt()} бл. голос відкидає кожного, хто йде до вас, і обважнює йому ноги\n" +
            "▪ Руки зайняті, біг неможливий, дуже важкий удар по вас обриває пісню. Повторне застосування її завершує",
    )

    override fun cast(context: CastContext): AbilityOutcome {
        if (context.sessionRunning) {
            context.stopSession()
            return AbilityOutcome.Awaiting()
        }
        val voice = Voice.Kind.entries.firstOrNull { it.name.lowercase() == mode(context) } ?: Voice.Kind.CHARM
        val shores = if (voice == Voice.Kind.SEA) SeaKin.shores(context.caster) else emptyList()
        if (voice == Voice.Kind.SEA && shores.isEmpty()) return AbilityOutcome.failed("Поруч немає води, нема кому озватись")
        val song = Song.begin(context.caster, voice, share(context.sequence, LEARNT))
        val cooldowns = context.cooldowns
        val waves = waves(context.sequence)
        context.session {
            var whole = false
            try {
                waitTicks(1)
                // As long as it is sung it may be ended.
                cooldowns.clear(ownerId, identity)
                if (voice == Voice.Kind.THUNDER) {
                    waitTicks(BREATH - 1)
                    owner?.takeUnless { song.broken }?.let { Song.thunder(it, song) }
                    // The roar rings out while the mouth is still open.
                    waitTicks(RINGS)
                    whole = !song.broken
                    return@session
                }
                waitTicks(FIRST)
                if (voice == Voice.Kind.SEA) owner?.let(SeaKin::rally)
                for (wave in 1..waves) {
                    val singer = owner?.takeIf { it.isAlive && it.level() === context.level && !song.broken } ?: return@session
                    Song.wave(singer, song)
                    if (voice == Voice.Kind.SEA) SeaKin.summon(singer, wave, shores)
                    var left = EVERY
                    while (left-- > 0 && !song.broken) waitTicks(1)
                }
                whole = !song.broken
                if (whole && voice == Voice.Kind.CHARM) owner?.let { Anger.raise(it, 2) }
            } finally {
                Song.end(ownerId, song, owner, whole)
                cooldowns.set(ownerId, identity, COOLDOWN_SECONDS)
            }
        }
        return AbilityOutcome.Done()
    }

    /** A song off a page is a shorter one. */
    private fun waves(sequence: Sequence): Int = (WAVES * share(sequence, LEARNT)).roundToInt()

    companion object {
        const val WAVES = 8
        private const val LEARNT = 5
        /** Ticks of breath before the first wave of a song, and before a thunder. */
        const val FIRST = 9
        const val BREATH = 20
        const val RINGS = 16
        /** Ticks from one wave to the next. */
        const val EVERY = TICKS_PER_SECOND
        private const val COOLDOWN_SECONDS = 30
        private val NAMES = mapOf(Voice.Kind.CHARM to "Чари", Voice.Kind.DISCORD to "Какофонія", Voice.Kind.THUNDER to "Грім", Voice.Kind.SEA to "Поклик моря")
    }
}
