package me.vangoo.mysteries.pathways.death.abilities

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.CorpseCollectorLore
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.SessionEnd
import me.vangoo.mysteries.ability.context.Fizzle
import me.vangoo.mysteries.ability.runtime.LiveTargeting
import me.vangoo.mysteries.ability.session
import me.vangoo.mysteries.ability.sessionRunning
import me.vangoo.mysteries.ability.stopSession
import me.vangoo.mysteries.ability.sustain
import me.vangoo.mysteries.pathways.common.soul.Auras
import me.vangoo.mysteries.pathways.death.Spirits
import me.vangoo.mysteries.pathways.death.isUndead
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource

/**
 * Death, Seq. 9 (Corpse Collector): **Spirit Vision**.
 *
 * "Can use Spirit Vision to see non-physical things… deduce a person's health and emotions." Unlike
 * the always-on [DeathSight], this has to be opened, reaches further and costs spirituality every
 * second; a second cast closes it, an empty pool closes it by itself.
 *
 * ## The world turns grey
 *
 * While the vision is open the Corpse Collector's screen loses its colour, the world seen as a graveyard. That is a
 * post-processing chain (`post_effect/death_sight.json`), i.e. data; the client puts it up for exactly as long as this
 * session runs, which it already learns from the ability state it receives anyway.
 *
 * What still glows in it is the light round bodies ([Auras]): the living one's where the eye reaches, the sickly light of
 * the dead through walls as well. How somebody fares is read off that light; nothing is written.
 */
class SpiritVision : ActiveAbility(IDENTITY) {

    override val displayName: Component = Component.literal("Духовний зір")

    // A power that goes out by itself costs only its upkeep — otherwise the cast that closes it
    // would charge for stopping to pay.
    override val spiritualityCost: Int = 0

    override fun periodicCost(sequence: Sequence): Int = CorpseCollectorLore.SPIRIT_VISION_PERIODIC_COST

    override fun cooldownSeconds(sequence: Sequence): Int = COOLDOWN_SECONDS

    override fun description(sequence: Sequence): Component = Component.literal(
        "Світ сіріє, як кладовище, і ви бачите ауру кожного тіла. Мертвотне світло нежиті проступає й крізь стіни.\n" +
            "▪ Рівне біле світло: здоровий; тонке й тьмяне: поранений; темна пляма: там болить\n" +
            "▪ У Потойбічного в осерді світиться колір його шляху\n" +
            (if (sequence.level <= Auras.MOOD_SEQUENCE) "▪ Під білим видно почуття: синій спокій, червоний гнів, темний страх\n" else "") +
            "▪ Радіус ${CorpseCollectorLore.spiritVisionRange(sequence).toInt()} бл." +
            (if (sequence.level <= SPIRIT_SIGHT_SEQUENCE) ", духів теж видно крізь стіни" else "") + "\n" +
            "▪ Витрата ${CorpseCollectorLore.SPIRIT_VISION_PERIODIC_COST} духовності/с, повторне застосування закриває",
    )

    override fun cast(context: CastContext): AbilityOutcome {
        if (context.sessionRunning) {
            context.stopSession()
            return AbilityOutcome.Done()
        }

        val messaging = context.messaging
        val at = context.origin
        context.level.playSound(null, at.x, at.y, at.z, SoundEvents.SCULK_CATALYST_BLOOM, SoundSource.PLAYERS, 0.8f, 0.7f)
        val sequence = context.sequence
        val range = CorpseCollectorLore.spiritVisionRange(sequence)
        val sight = Auras.Sight(sequence.level, own = true)
        context.session {
            val end = sustain(periodTicks = Auras.EVERY_TICKS, upkeep = periodicCost) { player ->
                Auras.show(player, LiveTargeting(player).livingNear(range), sight) {
                    it.isUndead() || (sequence.level <= SPIRIT_SIGHT_SEQUENCE && Spirits.isSpirit(it))
                }
            }
            if (end == SessionEnd.EXHAUSTED) messaging.hint(ownerId, Component.literal("Духовність вичерпана, зір мутніє"), Fizzle.EMPTY)
        }
        return AbilityOutcome.Done()
    }

    companion object {
        val IDENTITY: AbilityIdentity = AbilityIdentity.of("death_spirit_vision")

        private const val COOLDOWN_SECONDS = 3
        private const val SPIRIT_SIGHT_SEQUENCE = 8
    }
}
