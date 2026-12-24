package me.vangoo.mysteries.pathways.visionary.abilities

import kotlin.math.roundToInt
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.SelectiveVisibility
import me.vangoo.mysteries.ability.SessionEnd
import me.vangoo.mysteries.ability.context.EVENT_FOREVER
import me.vangoo.mysteries.ability.context.Fizzle
import me.vangoo.mysteries.ability.context.Scheduling
import me.vangoo.mysteries.ability.context.on
import me.vangoo.mysteries.ability.session
import me.vangoo.mysteries.ability.sessionRunning
import me.vangoo.mysteries.ability.stopSession
import me.vangoo.mysteries.ability.sustain
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.mindEcho
import me.vangoo.mysteries.effect.mindLens
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.event.IncomingDamage
import me.vangoo.mysteries.event.MobTargeting
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Mind
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents
import net.fabricmc.fabric.api.event.player.UseBlockCallback
import net.fabricmc.fabric.api.networking.v1.EntityTrackingEvents
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Visionary, Seq. 6 (Hypnotist): **Psychological Invisibility** (Visionary plan, §6.12) — a session with upkeep.
 *
 * The Hypnotist hides in the blind spot of every mind around. Other players' clients are not sent the body at all —
 * no armour, no item in hand, no swirl, which vanilla invisibility left — and mobs do not take it for a target. No power
 * picks it either ([SelectiveVisibility.inBlindSpot]): not Spirit Vision, not the sense of danger until the blow, not
 * Body Language of a lower Sequence. Footsteps sound as they did: what one does to the world is noticed.
 *
 * When it is done too loudly to ignore, the invisibility falls: a blow either way, bumping into a body, a block broken or
 * set down, a door or chest used within a few blocks of anyone. Each onlooker sees the caster come back: a blurred double
 * slides into place and turns sharp.
 *
 * ## Hidden by the packet, kept hidden by the tracker's own event
 *
 * The body is taken off each client with [SelectiveVisibility.hide]; the tracker still thinks it is paired and keeps
 * sending moves, which a client that forgot the body drops. A viewer who walks out of range and back is paired anew and
 * sent the body again, so `START_TRACKING` hides it once more; `STOP_TRACKING` forgets them, so the end of the session
 * shows the body only to those still paired and never leaves a frozen ghost behind.
 */
class PsychologicalInvisibility : ActiveAbility(IDENTITY) {

    override val displayName: Component = Component.literal("Психологічна невидимість")

    override val spiritualityCost: Int = 0

    /** Off a page it is held with more effort, and so for less time. */
    override fun periodicCost(sequence: Sequence): Int = (COST_PER_SECOND / share(sequence, LEARNT)).roundToInt()

    override fun cooldownSeconds(sequence: Sequence): Int = COOLDOWN_SECONDS

    override fun description(sequence: Sequence): Component = Component.literal(
        "Ви ховаєтесь у сліпій плямі чужої свідомості: вас не бачать ні гравці, ні моби, вас не відчуває жодна сила.\n" +
            "▪ Спадає від удару, зіткнення, зламаного чи поставленого блока, дверей чи скрині поруч із кимось\n" +
            "▪ Витрата ${periodicCost(sequence)} духовності/с; повторне застосування вимикає",
    )

    override fun cast(context: CastContext): AbilityOutcome {
        if (context.sessionRunning) {
            context.stopSession()
            return AbilityOutcome.Done()
        }
        val caster = context.caster
        val casterId = caster.uuid
        val scheduling = context.scheduling
        val messaging = context.messaging
        val hider = Hider(caster, scheduling, context.ability.identity)
        hiders[casterId] = hider
        SelectiveVisibility.hideInBlindSpot(caster, context.sequence.level)
        for (viewer in caster.level().players()) if (viewer !== caster && viewer is ServerPlayer) hider.hideFrom(viewer)
        for (mob in caster.level().getEntitiesOfClass(Mob::class.java, caster.boundingBox.inflate(MOB_REACH)) { it.target === caster }) mob.target = null

        val damage = context.events.on<IncomingDamage>(EVENT_FOREVER) { event ->
            if (event.victim.uuid == casterId || event.attacker?.uuid == casterId) hider.reveal()
        }
        val targeting = context.events.on<MobTargeting>(EVENT_FOREVER) { event ->
            if (event.target.uuid == casterId) event.deny()
        }

        context.session {
            try {
                val end = sustain(periodTicks = 1, upkeep = periodicCost, upkeepPeriodTicks = TICKS_PER_SECOND) { player ->
                    if (ticksAlive % LENS_REFRESH == 0L) mindLens(player, Mind.Lens.BLINDSPOT, LENS_TICKS)
                    if (bumped(player)) hider.reveal()
                }
                if (end == SessionEnd.EXHAUSTED) messaging.hint(ownerId, Component.literal("Духовність вичерпано"), Fizzle.EMPTY)
            } finally {
                damage.cancel()
                targeting.cancel()
                hiders.remove(ownerId)
                SelectiveVisibility.leaveBlindSpot(caster)
                // Gone from the game or respawned, the old body left every client with its own removal: nothing to show back.
                if (!caster.hasDisconnected() && !caster.isRemoved) {
                    mindLens(caster, Mind.Lens.BLINDSPOT, 1)
                    hider.showAll()
                }
            }
        }
        privateSound(caster, caster.eyePosition, ModSounds.MIND_WHISPER, 0.6f, 0.8f)
        return AbilityOutcome.Done()
    }

    /** Pressed against another body: that is noticed. */
    private fun bumped(player: ServerPlayer): Boolean =
        player.level().getEntities(player, player.boundingBox.inflate(BUMP)) { it is LivingEntity && it.isAlive && !it.isSpectator }.isNotEmpty()

    /** One Hypnotist out of sight: those whose clients do not have the body. */
    private class Hider(val body: ServerPlayer, val scheduling: Scheduling, val power: AbilityIdentity) {
        val watchers: MutableSet<ServerPlayer> = ConcurrentHashMap.newKeySet()

        fun hideFrom(viewer: ServerPlayer) {
            watchers += viewer
            SelectiveVisibility.hide(body, viewer)
        }

        fun reveal() {
            scheduling.stop(body.uuid, power)
        }

        /** Back for each one still paired with the body: it slides into place out of a blurred double. */
        fun showAll() {
            for (viewer in watchers) {
                if (viewer.hasDisconnected() || viewer.level() !== body.level()) continue
                SelectiveVisibility.show(body, viewer)
                mindEcho(listOf(viewer), body, Mind.Echo.SETTLE, SETTLE_TICKS)
            }
            watchers.clear()
        }
    }

    companion object {
        private val IDENTITY = AbilityIdentity.of("visionary_psychological_invisibility")

        private val hiders = ConcurrentHashMap<UUID, Hider>()

        /** The world's own hooks: a viewer paired anew, a block broken or used near someone. */
        fun install() {
            EntityTrackingEvents.START_TRACKING.register { entity, viewer ->
                val hider = hiders[entity.uuid] ?: return@register
                // The spawn is on its way as this fires: take the body off again once it has arrived.
                viewer.level().server.execute { if (hiders[entity.uuid] === hider) hider.hideFrom(viewer) }
            }
            EntityTrackingEvents.STOP_TRACKING.register { entity, viewer -> hiders[entity.uuid]?.watchers?.remove(viewer) }
            PlayerBlockBreakEvents.AFTER.register { level, player, pos, _, _ -> loud(level, player, pos) }
            UseBlockCallback.EVENT.register { player, level, _, hit ->
                if (!level.isClientSide) loud(level, player, hit.blockPos)
                InteractionResult.PASS
            }
        }

        /** [player] did something to the block at [pos]: if they are hiding and anyone is near it, it is noticed. */
        private fun loud(level: Level, player: Player, pos: BlockPos) {
            val hider = hiders[player.uuid] ?: return
            val near = level.getEntitiesOfClass(LivingEntity::class.java, AABB(pos).inflate(NOTICED)) { it !== player && it.isAlive }
            if (near.isNotEmpty()) hider.reveal()
        }

        private const val LEARNT = 6
        private const val COST_PER_SECOND = 10
        private const val COOLDOWN_SECONDS = 5
        private const val MOB_REACH = 32.0
        private const val NOTICED = 3.0
        private const val BUMP = 0.05
        private const val LENS_REFRESH = 20L
        private const val LENS_TICKS = 30
        private const val SETTLE_TICKS = 16
    }
}
