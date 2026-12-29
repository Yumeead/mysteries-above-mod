package me.vangoo.mysteries.pathways.common.soul

import me.vangoo.domain.PathwayBranding
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.creature.Creatures
import me.vangoo.mysteries.creature.ai.FleeGoal
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.CommonShape
import me.vangoo.mysteries.net.payload.CommonShape.Aura
import me.vangoo.mysteries.pathways.death.Spirits
import me.vangoo.mysteries.pathways.death.isUndead
import me.vangoo.mysteries.pathways.fool.abilities.ExpressionControl
import me.vangoo.mysteries.pathways.tyrant.Anger
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.minecraft.server.level.ServerPlayer
import net.minecraft.tags.DamageTypeTags
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.ai.goal.AvoidEntityGoal
import net.minecraft.world.entity.ai.goal.PanicGoal
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.decoration.Mannequin
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.schedule.Activity
import java.util.EnumSet
import java.util.UUID

/**
 * The Ether Body as Spirit Vision sees it: light round a living thing, and the one language in which every pathway's sight
 * speaks. How thick and how bright it is says how much life there is; a dark place in it is where the trouble sits; the
 * colour in its core is the pathway, the colour under the white is the mood. No words and no numbers: the viewer's own
 * client draws all of it (`client/render/SoulLight`), and nobody else is told.
 */
object Auras {

    /**
     * Whose eyes these are. [own]: a sight of the pathway's own, which knows a Beyonder by the core of the light; whoever has
     * only sat down in contemplation knows only those two Sequences below. The mood is read from [MOOD_SEQUENCE] on.
     */
    class Sight(val sequence: Int, val own: Boolean)

    /** When each last came down hard, and what they had left then: the legs ache till that is healed. */
    private class Fall(val tick: Long, val health: Float)

    private val falls = HashMap<UUID, Fall>()

    /** Until when each looks with a sight of their own, so that contemplation does not tell them less over it. */
    private val keen = HashMap<UUID, Long>()

    fun install() {
        ServerLivingEntityEvents.AFTER_DAMAGE.register { body, source, _, taken, _ ->
            if (taken > 0f && source.`is`(DamageTypeTags.IS_FALL)) falls[body.uuid] = Fall(AbilityServices.scheduling.tick, body.health)
        }
        ServerLivingEntityEvents.AFTER_DEATH.register { body, _ -> falls.remove(body.uuid) }
    }

    fun reset() {
        falls.clear()
        keen.clear()
    }

    fun isKeen(viewer: UUID): Boolean = (keen[viewer] ?: 0L) > AbilityServices.scheduling.tick

    /**
     * [bodies] in their light for [viewer] alone, until it is shown again or [SHOWN_TICKS] pass. Of those out of the line of
     * sight only the ones [through] says yes to are seen, as figures of light behind the wall.
     */
    fun show(viewer: ServerPlayer, bodies: List<LivingEntity>, sight: Sight, through: (LivingEntity) -> Boolean = { false }) {
        if (sight.own) keen[viewer.uuid] = AbilityServices.scheduling.tick + SHOWN_TICKS
        val seen = bodies.asSequence().filter { it !is ArmorStand && it !is Mannequin }
            .filter { through(it) || viewer.hasLineOfSight(it) }
            .take(CommonShape.MAX_AURAS).map { read(it, sight, through(it)) }.toList()
        // A vanilla client has no such channel: the list form asks before it sends.
        if (seen.isNotEmpty()) ModChannels.WORLD_EFFECT.sendTo(listOf(viewer), CommonShape.Auras(seen, SHOWN_TICKS))
    }

    /** What the light of [body] says to that [sight]. */
    fun read(body: LivingEntity, sight: Sight, through: Boolean = false): Aura {
        val masked = AbilityServices.beyonders.isToggled(body.uuid, ExpressionControl.IDENTITY)
        val sequence = Creatures.sequenceOf(body)
        val pathway = (AbilityServices.beyonders.of(body.uuid)?.pathway?.name ?: Creatures.mindOf(body)?.pathway)
            ?.takeIf { !masked && (sight.own || (sequence != null && sight.sequence <= sequence - KNOWN_BELOW)) }
        return Aura(
            entity = body.id,
            life = life(body),
            kind = if (Spirits.isSpirit(body)) Aura.Kind.SPIRIT else if (body.isUndead()) Aura.Kind.DEAD else Aura.Kind.LIVING,
            troubles = troubles(body),
            core = pathway?.let { PathwayBranding.liquidOf(it).packed and 0xFFFFFF } ?: Aura.NO_CORE,
            // [lore] A Seafarer's core is a tidal storm, a Spectator's a still lake; nobody else's is told of.
            stir = when (pathway) { "Tyrant" -> Aura.Stir.STORM; "Visionary" -> Aura.Stir.LAKE; else -> Aura.Stir.TURN },
            mood = if (masked || sight.sequence > MOOD_SEQUENCE) Aura.Mood.HIDDEN else mood(body),
            through = through,
        )
    }

    /** 0 → 1. Whoever has burnt their spirituality out looks worn even when the body is whole. */
    private fun life(body: LivingEntity): Float {
        val worn = AbilityServices.beyonders.of(body.uuid)?.spirituality?.isCritical() == true
        return (body.health / body.maxHealth.coerceAtLeast(1f)).coerceIn(0f, 1f) * if (worn) WORN else 1f
    }

    private fun troubles(body: LivingEntity): Set<Aura.Place> {
        val out = EnumSet.noneOf(Aura.Place::class.java)
        fun any(vararg effects: net.minecraft.core.Holder<net.minecraft.world.effect.MobEffect>) = effects.any(body::hasEffect)
        if (any(MobEffects.NAUSEA, MobEffects.BLINDNESS, MobEffects.DARKNESS) || AbilityServices.beyonders.of(body.uuid)?.sanityLoss?.let { it.scale > SHAKEN } == true) out += Aura.Place.HEAD
        if (any(MobEffects.POISON, MobEffects.WITHER, MobEffects.WEAKNESS) || body.airSupply < 0) out += Aura.Place.CHEST
        if (any(MobEffects.HUNGER) || (body is Player && body.foodData.foodLevel <= HUNGRY)) out += Aura.Place.BELLY
        if (any(MobEffects.SLOWNESS) || limps(body)) out += Aura.Place.LEGS
        return out
    }

    private fun limps(body: LivingEntity): Boolean {
        val fall = falls[body.uuid] ?: return false
        if (AbilityServices.scheduling.tick - fall.tick < LIMP_TICKS && body.health < minOf(fall.health + HEALED, body.maxHealth)) return true
        falls.remove(body.uuid)
        return false
    }

    private fun mood(body: LivingEntity): Aura.Mood = when {
        body.health < body.maxHealth * DYING || flees(body) -> Aura.Mood.FEAR
        fights(body) -> Aura.Mood.ANGER
        else -> Aura.Mood.CALM
    }

    private fun flees(body: LivingEntity): Boolean =
        body is Mob && (body.goalSelector.availableGoals.any { it.isRunning && (it.goal is PanicGoal || it.goal is AvoidEntityGoal<*> || it.goal is FleeGoal) } ||
            body.brain.isActive(Activity.PANIC))

    private fun fights(body: LivingEntity): Boolean {
        if (body is Mob) return body.target != null
        fun lately(at: Int, whom: LivingEntity?) = whom != null && body.tickCount - at < FIGHT_TICKS
        return Anger.of(body).bits != 0 || lately(body.lastHurtMobTimestamp, body.lastHurtMob) || lately(body.lastHurtByMobTimestamp, body.lastHurtByMob)
    }

    /** How often a sight that lasts asks anew, and how long each answer is shown: a little over two of them. */
    const val EVERY_TICKS = 10
    const val SHOWN_TICKS = 25

    /** [lore] "A sufficiently potent Spirit Vision": how far below the viewer one must stand to be known at a glance. */
    const val KNOWN_BELOW = 2

    /** [lore] The Astral Projection, which moods colour, is seen only by a sight that has grown. */
    const val MOOD_SEQUENCE = 6

    private const val WORN = 0.6f
    private const val SHAKEN = 60
    private const val HUNGRY = 6
    private const val LIMP_TICKS = 1200L
    private const val HEALED = 2f
    private const val DYING = 0.25f
    private const val FIGHT_TICKS = 200
}
