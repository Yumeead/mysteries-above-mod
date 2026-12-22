package me.vangoo.mysteries.pathways.visionary.abilities

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityContext
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.Ticking
import me.vangoo.mysteries.ability.context.Beyonders
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.mindForget
import me.vangoo.mysteries.effect.mindKeep
import me.vangoo.mysteries.effect.mindRecall
import me.vangoo.mysteries.effect.privateGlow
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Mind
import me.vangoo.mysteries.pathways.visionary.Recollections
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import java.util.UUID

/**
 * Visionary, Seq. 9 (Spectator): **Good Memory** — a trait, and one cast (Visionary plan, §6.2).
 *
 * Always on: whoever the Spectator read with body language, or watched for two seconds, is **kept** — `11 − Seq.`
 * of them, the newest pushing out the oldest. A kept face that comes back into sight flashes its outline for the
 * Spectator alone. The cast, **Recall**, sets a pale double of every kept body where it was last seen, replaying its
 * last three seconds, and then it crumbles into motes.
 *
 * The replay costs the server nothing: the Spectator's own client records each kept body's motion while it is in
 * sight (`client/render/Echoes`), the server only says whom to keep and when to recall. What a Sheriff's
 * Identification **tracks** (traces, a case in the book), the Spectator **remembers**: a different verb.
 *
 * An active that also ticks: `PassiveTicker` ticks every [Ticking] power the Beyonder has, the cast stays the cast.
 */
class GoodMemory : ActiveAbility(IDENTITY), Ticking {

    override val displayName: Component = Component.literal("Хороша пам'ять")

    override val spiritualityCost: Int = 10

    override val tickPeriodTicks: Int = WATCH_PERIOD

    override fun cooldownSeconds(sequence: Sequence): Int = COOLDOWN_SECONDS

    override fun description(sequence: Sequence): Component = Component.literal(
        "Ви запам'ятовуєте тих, кого читали або на кого дивились ${OBSERVE_TICKS / TICKS_PER_SECOND} с. " +
            "Знайоме обличчя спалахує, щойно знову з'являється перед очима.\n" +
            "▪ Застосування: там, де ви їх бачили востаннє, проступають їхні спогади й повторюють останні " +
            "${Mind.MEMORY_TICKS / TICKS_PER_SECOND} с руху\n" +
            "▪ Де чекає спогад, там хвилюється повітря; бачите це лише ви\n" +
            "▪ Пам'ятаєте облич: ${capacity(sequence)}, спогади в межах ${Mind.RECALL_REACH.toInt()} бл., відкат $COOLDOWN_SECONDS с",
    )

    /** Kept bodies per Spectator, oldest first; and which of them were in sight on the last look. */
    private class Memory {
        val kept = LinkedHashSet<UUID>()
        val inSight = HashSet<UUID>()
        var watching: UUID? = null
        var watchedTicks = 0
    }

    private val memories = HashMap<UUID, Memory>()

    /** [body] kept by [viewer]: the newest of at most [capacity]. Re-keeping someone makes them the newest again. */
    fun remember(viewer: ServerPlayer, body: Entity, capacity: Int) {
        val memory = memories.getOrPut(viewer.uuid, ::Memory)
        memory.kept.remove(body.uuid)
        memory.kept.add(body.uuid)
        while (memory.kept.size > capacity) memory.kept.remove(memory.kept.first())
        memory.inSight += body.uuid
        mindKeep(viewer, body, capacity)
        if (body is LivingEntity) Recollections.keep(viewer, body)
    }

    /** [viewer] no longer keeps [body]. */
    fun forget(viewer: ServerPlayer, body: Entity) {
        val memory = memories[viewer.uuid] ?: return
        if (!memory.kept.remove(body.uuid)) return
        memory.inSight -= body.uuid
        mindForget(viewer, body)
    }

    /** Whom [viewer] keeps, oldest first. */
    fun kept(viewer: UUID): Set<UUID> = memories[viewer]?.kept.orEmpty()

    override fun cleanUp() = memories.clear()

    override fun tick(context: AbilityContext) {
        val caster = context.caster
        val memory = memories.getOrPut(caster.uuid, ::Memory)

        // Two seconds of watching keeps a face, as reading it would.
        val watched = context.targeting.lookingAt(WATCH_RANGE)
        if (watched == null || watched.uuid != memory.watching) {
            memory.watching = watched?.uuid
            memory.watchedTicks = 0
        } else if (watched.uuid !in memory.kept) {
            memory.watchedTicks += WATCH_PERIOD
            if (memory.watchedTicks >= OBSERVE_TICKS) {
                remember(caster, watched, capacity(context.sequence))
                privateSound(caster, watched.eyePosition, ModSounds.MIND_WHISPER, 0.4f, 1.4f)
            }
        }

        // A known face coming back into sight flashes, for the Spectator alone.
        for (id in memory.kept) {
            val body = context.level.getEntity(id) as? LivingEntity
            val seen = body != null && inSight(caster, body)
            if (seen && memory.inSight.add(id)) privateGlow(caster, listOf(body!!), FLASH_TICKS)
            if (!seen) memory.inSight -= id
        }
    }

    override fun cast(context: CastContext): AbilityOutcome {
        if (kept(context.caster.uuid).isEmpty()) return AbilityOutcome.failed("Ви ще нікого не запам'ятали")
        mindRecall(context.caster)
        privateSound(context.caster, context.eye, ModSounds.DREAM_CHIME, 0.6f, 0.8f)
        return AbilityOutcome.Done()
    }

    private fun inSight(viewer: ServerPlayer, body: LivingEntity): Boolean {
        val toBody = body.eyePosition.subtract(viewer.eyePosition)
        if (toBody.lengthSqr() > SIGHT_RANGE * SIGHT_RANGE) return false
        return toBody.normalize().dot(viewer.getViewVector(1f)) > FIELD_OF_VIEW && viewer.hasLineOfSight(body)
    }

    companion object {
        val IDENTITY: AbilityIdentity = AbilityIdentity.of("visionary_good_memory")

        /** The Spectator's memory, if [viewer] has one: what Body Language writes into. */
        fun of(beyonders: Beyonders, viewer: ServerPlayer): GoodMemory? =
            beyonders.of(viewer.uuid)?.abilityBy(IDENTITY) as? GoodMemory

        fun capacity(sequence: Sequence): Int = 11 - sequence.level

        private const val COOLDOWN_SECONDS = 10
        private const val WATCH_PERIOD = 5
        private const val WATCH_RANGE = 24.0
        private const val OBSERVE_TICKS = 2 * TICKS_PER_SECOND
        private const val SIGHT_RANGE = 48.0

        /** A cone of about 60° each way: "in front of the eyes", not "anywhere around". */
        private const val FIELD_OF_VIEW = 0.5
        private const val FLASH_TICKS = 15
    }
}
