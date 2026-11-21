package me.vangoo.mysteries.pathways.visionary.abilities

import me.vangoo.domain.valueobjects.AbilityIdentity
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
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.mindEcho
import me.vangoo.mysteries.effect.mindThought
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Mind
import me.vangoo.mysteries.pathways.visionary.hostileTo
import me.vangoo.mysteries.pathways.visionary.isArmed
import me.vangoo.mysteries.pathways.visionary.movingAway
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.monster.Enemy
import net.minecraft.world.entity.npc.Npc
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import java.util.UUID

/**
 * Visionary, Seq. 8 (Telepathist): **Mind Reading** (Visionary plan, §6.4). The identity is the old Intent Reader's;
 * the old Danger Sense lives on in it as "a thought of using an item".
 *
 * "Reads surface thoughts and, to a degree, works out where they are going." While it is open, every mind in sight
 * wears its thought over its head for the Telepathist alone: a small figure of whoever it thinks of, the item it
 * means to use, flight, sleep, hunger. A bubble comes when the thought changes, holds four seconds and fades — a
 * crowd that keeps thinking the same is quiet.
 *
 * **The trajectory of a thought:** a mind set on the Telepathist sends its pale double half a second ahead along the
 * way it is going ([Mind.Echo.LEAD]) — the edge the power gives in a fight. Only hostile minds get one.
 */
class IntentReader : ActiveAbility(AbilityIdentity.of("visionary_intent_reader")) {

    override val displayName: Component = Component.literal("Читання думок")

    /** A power that goes out by itself costs only its upkeep: the cast that closes it must not charge. */
    override val spiritualityCost: Int = 0

    override fun periodicCost(sequence: Sequence): Int = UPKEEP

    override fun cooldownSeconds(sequence: Sequence): Int = COOLDOWN_SECONDS

    override fun description(sequence: Sequence): Component = Component.literal(
        "Над кожним, хто перед вами, видно його думку: про кого він думає, що збирається вжити, чи тікає, спить або голодний. " +
            "Ворог показує, куди рушить, ще до того, як рушить.\n" +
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
            val shown = HashMap<UUID, Pair<Mind.Thought, Int>>()
            val end = sustain(periodTicks = READ_TICKS, upkeep = periodicCost) { reader ->
                val seen = HashSet<UUID>()
                for (mind in LiveTargeting(reader).livingNear(RANGE)) {
                    if (!thinks(mind) || !inSight(reader, mind)) continue
                    seen += mind.uuid
                    val thought = thoughtOf(mind, reader)
                    if (thought == null) shown.remove(mind.uuid)
                    else if (shown.put(mind.uuid, thought.key) != thought.key) thought.show(reader, mind)
                    if (hostileTo(mind, reader)) mindEcho(listOf(reader), mind, Mind.Echo.LEAD, LEAD_TICKS)
                }
                shown.keys.retainAll(seen)
            }
            if (end == SessionEnd.EXHAUSTED) messaging.hint(ownerId, Component.literal("Духовність скінчилась"), Fizzle.EMPTY)
        }
        return AbilityOutcome.Done()
    }

    /** One thought: of someone, or of using something. [key] says whether it is the same thought as before. */
    private class Read(val thought: Mind.Thought, val about: Entity? = null, val item: Item? = null) {
        val key: Pair<Mind.Thought, Int> = thought to (about?.id ?: item?.hashCode() ?: 0)

        fun show(reader: ServerPlayer, mind: LivingEntity) {
            if (item != null) mindThought(reader, mind, item, BUBBLE_TICKS) else mindThought(reader, mind, thought, BUBBLE_TICKS, about)
        }
    }

    private fun thoughtOf(mind: LivingEntity, reader: ServerPlayer): Read? {
        if (mind.isSleeping) return Read(Mind.Thought.SLEEP)
        if (mind.health / mind.maxHealth.coerceAtLeast(1f) < FLEEING_HEALTH && movingAway(mind, reader)) return Read(Mind.Thought.FLEE)
        if (mind is Mob) return mind.target?.let { Read(Mind.Thought.TARGET, about = it) }
        if (mind !is ServerPlayer) return null
        if (isArmed(mind.mainHandItem)) return Read(Mind.Thought.ITEM, item = mind.mainHandItem.item)
        LiveTargeting(mind).lookingAt(RANGE)?.let { return Read(Mind.Thought.TARGET, about = it) }
        if (mind.foodData.foodLevel < HUNGRY) return Read(Mind.Thought.HUNGER)
        return null
    }

    /** A mind worth reading: a person, a villager, a monster. Animals do not think in thoughts one can read. */
    private fun thinks(body: LivingEntity): Boolean = body is Player || body is Npc || body is Enemy

    private fun inSight(reader: ServerPlayer, body: LivingEntity): Boolean =
        body.boundingBox.center.subtract(reader.eyePosition).normalize().dot(reader.getViewVector(1f)) > FIELD_OF_VIEW &&
            reader.hasLineOfSight(body)

    private companion object {
        const val RANGE = 16.0
        const val READ_TICKS = 10
        const val BUBBLE_TICKS = 4 * TICKS_PER_SECOND

        /** Resent every reading while the mind stays hostile, so it carries on a little past the last one. */
        const val LEAD_TICKS = READ_TICKS + 10
        const val UPKEEP = 3
        const val COOLDOWN_SECONDS = 3
        const val FLEEING_HEALTH = 0.3f
        const val HUNGRY = 6
        const val FIELD_OF_VIEW = 0.5
    }
}
