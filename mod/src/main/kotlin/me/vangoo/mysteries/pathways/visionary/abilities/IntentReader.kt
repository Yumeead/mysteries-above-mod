package me.vangoo.mysteries.pathways.visionary.abilities

import me.vangoo.domain.PathwayBranding
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.RgbColor
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.SessionEnd
import me.vangoo.mysteries.ability.context.Fizzle
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.ability.runtime.LiveTargeting
import me.vangoo.mysteries.ability.session
import me.vangoo.mysteries.ability.sessionRunning
import me.vangoo.mysteries.ability.stopSession
import me.vangoo.mysteries.ability.sustain
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.mindEcho
import me.vangoo.mysteries.effect.mindIntent
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Mind
import me.vangoo.mysteries.pathways.visionary.hostileTo
import me.vangoo.mysteries.pathways.visionary.isArmed
import me.vangoo.mysteries.pathways.visionary.movingAway
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.monster.Enemy
import net.minecraft.world.entity.monster.RangedAttackMob
import net.minecraft.world.entity.npc.Npc
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Items
import java.util.EnumSet
import java.util.UUID

/**
 * Visionary, Seq. 8 (Telepathist): **Mind Reading** (Visionary plan, §6.4). The identity is the old Intent Reader's;
 * the old Danger Sense lives on in it as "a thought of using an item".
 *
 * "Reads surface thoughts and, to a degree, works out where they are going." While it is open, every mind in sight shows
 * the Telepathist what it wants with its own body (`client/render/MindBody`), and nobody else sees it:
 *
 * | what it wants | how it shows |
 * |---|---|
 * | to strike | eyes red and narrow under drawn brows, turned to the one it means |
 * | someone on its mind | eyes that shine and follow that very one |
 * | to use the power it holds ready | the hands glow with the colour of its pathway |
 * | about to strike, shoot, eat or run | a pale double steps out of the body and does it first ([Mind.Echo]) |
 *
 * **The trajectory of a thought:** a mind set on the Telepathist also sends its double half a second ahead along the way it
 * is going ([Mind.Echo.LEAD]) — the edge the power gives in a fight.
 */
class IntentReader : ActiveAbility(AbilityIdentity.of("visionary_intent_reader")) {

    override val displayName: Component = Component.literal("Читання думок")

    /** A power that goes out by itself costs only its upkeep: the cast that closes it must not charge. */
    override val spiritualityCost: Int = 0

    override fun periodicCost(sequence: Sequence): Int = UPKEEP

    override fun cooldownSeconds(sequence: Sequence): Int = COOLDOWN_SECONDS

    override fun description(sequence: Sequence): Component = Component.literal(
        "Тіла перед вами видають, чого хочуть їхні розуми.\n" +
            "▪ Очі червоніють у того, хто хоче напасти; світяться й стежать за тим, про кого він думає\n" +
            "▪ Руки світяться кольором шляху, коли сила вже напоготові\n" +
            "▪ Блідий двійник виходить з тіла й першим робить те, що воно зробить: б'є, стріляє, їсть, тікає\n" +
            "▪ Бачите лише ви\n" +
            "▪ Дальність ${RANGE.toInt()} бл., витрата $UPKEEP духовності/с, повторне застосування вимикає",
    )

    override fun cast(context: CastContext): AbilityOutcome {
        if (context.sessionRunning) {
            context.stopSession()
            return AbilityOutcome.Done()
        }
        val messaging = context.messaging
        privateSound(context.caster, context.eye, ModSounds.MIND_WHISPER, 0.5f, 1f)
        context.session {
            val acted = HashMap<UUID, Long>()
            val end = sustain(periodTicks = READ_TICKS, upkeep = periodicCost) { reader ->
                for (mind in LiveTargeting(reader).livingNear(RANGE)) {
                    if (!thinks(mind) || !inSight(reader, mind)) continue
                    read(reader, mind) { echo ->
                        // Once in a while, not every reading: a double doing the same over and over hides the body itself.
                        val last = acted[mind.uuid]
                        if (last == null || ticksAlive - last >= ACT_PERIOD) {
                            acted[mind.uuid] = ticksAlive
                            mindEcho(listOf(reader), mind, echo, Mind.ACT_TICKS)
                        }
                    }
                }
                acted.values.removeIf { ticksAlive - it >= ACT_PERIOD }
            }
            if (end == SessionEnd.EXHAUSTED) messaging.hint(ownerId, Component.literal("Духовність скінчилась"), Fizzle.EMPTY)
        }
        return AbilityOutcome.Done()
    }

    /** Shows [reader] what [mind] wants; [act] sends out the double of what it is about to do. */
    private fun read(reader: ServerPlayer, mind: LivingEntity, act: (Mind.Echo) -> Unit) {
        if (mind.isSleeping) return
        val held = mind.mainHandItem
        val about = if (mind is Mob) mind.target else LiveTargeting(mind as? ServerPlayer ?: return).lookingAt(RANGE)
        val attacks = about != null && (mind is Mob || isArmed(held))
        val power = if (about == null) null else readied(mind)
        val intents = EnumSet.noneOf(Mind.Intent::class.java)
        if (attacks) intents += Mind.Intent.ATTACK
        if (about != null) intents += Mind.Intent.GAZE
        if (power != null) intents += Mind.Intent.CAST
        if (intents.isNotEmpty()) mindIntent(reader, mind, intents, INTENT_TICKS, about, power)

        val faint = mind.health / mind.maxHealth.coerceAtLeast(1f) < FLEEING_HEALTH
        when {
            faint && (movingAway(mind, reader) || !attacks && mind !is Enemy) -> act(Mind.Echo.FLEE)
            attacks && (held.item in SHOT || mind is RangedAttackMob) -> act(Mind.Echo.SHOOT)
            attacks && about.distanceTo(mind) <= STRIKE_REACH -> act(Mind.Echo.STRIKE)
            about == null && mind is Player && mind.foodData.needsFood() && held.has(DataComponents.FOOD) -> act(Mind.Echo.EAT)
        }
        if (hostileTo(mind, reader)) mindEcho(listOf(reader), mind, Mind.Echo.LEAD, LEAD_TICKS)
    }

    /** The colour of the power [mind] could use this very moment, or `null`: none chosen, not back yet, or too dear. */
    private fun readied(mind: LivingEntity): RgbColor? {
        val beyonder = AbilityServices.beyonders.of(mind.uuid) ?: return null
        val chosen = AbilityServices.selection.of(mind.uuid) ?: return null
        val power = beyonder.abilities.firstOrNull { it.identity == chosen } as? ActiveAbility ?: return null
        if (AbilityServices.cooldowns.remainingSeconds(mind.uuid, chosen) > 0 || beyonder.spirituality.current < power.spiritualityCost) return null
        return PathwayBranding.liquidOf(beyonder.pathway.name)
    }

    /** A mind worth reading: a person, a villager, a monster. Animals do not think in thoughts one can read. */
    private fun thinks(body: LivingEntity): Boolean = body is Player || body is Npc || body is Enemy

    private fun inSight(reader: ServerPlayer, body: LivingEntity): Boolean =
        body.boundingBox.center.subtract(reader.eyePosition).normalize().dot(reader.getViewVector(1f)) > FIELD_OF_VIEW &&
            reader.hasLineOfSight(body)

    private companion object {
        const val RANGE = 16.0
        const val READ_TICKS = 10

        /** Resent every reading, so it lasts a little past the last one. */
        const val INTENT_TICKS = READ_TICKS + 6
        const val ACT_PERIOD = 3L * TICKS_PER_SECOND
        const val STRIKE_REACH = 5f
        val SHOT = setOf(Items.BOW, Items.CROSSBOW, Items.TRIDENT)

        /** Resent every reading while the mind stays hostile, so it carries on a little past the last one. */
        const val LEAD_TICKS = READ_TICKS + 10
        const val UPKEEP = 3
        const val COOLDOWN_SECONDS = 3
        const val FLEEING_HEALTH = 0.3f
        const val FIELD_OF_VIEW = 0.5
    }
}
