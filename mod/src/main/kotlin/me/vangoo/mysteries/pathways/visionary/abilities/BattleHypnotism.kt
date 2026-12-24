package me.vangoo.mysteries.pathways.visionary.abilities

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityMode
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.Disguise
import me.vangoo.mysteries.ability.SelectiveVisibility
import me.vangoo.mysteries.ability.context.Events
import me.vangoo.mysteries.ability.context.Fizzle
import me.vangoo.mysteries.ability.context.Scheduling
import me.vangoo.mysteries.ability.context.on
import me.vangoo.mysteries.ability.session
import me.vangoo.mysteries.creature.Creatures
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.mindLens
import me.vangoo.mysteries.effect.mindRipple
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.event.IncomingDamage
import me.vangoo.mysteries.event.MobTargeting
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Mind
import me.vangoo.mysteries.pathways.visionary.Guard
import me.vangoo.mysteries.pathways.visionary.Psyche
import me.vangoo.mysteries.pathways.visionary.glaze
import me.vangoo.mysteries.pathways.visionary.guardOf
import me.vangoo.mysteries.pathways.visionary.settle
import me.vangoo.mysteries.pathways.visionary.windup
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import me.vangoo.mysteries.schedule.TaskHandle
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.PathfinderMob
import net.minecraft.world.entity.ai.util.DefaultRandomPos
import net.minecraft.world.entity.monster.Enemy
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Visionary, Seq. 6 (Hypnotist): **Battle Hypnotism** (Visionary plan, §6.11).
 *
 * By force, the Hypnotist makes an enemy do something abnormal for a few seconds; the enemy soon comes round and knows
 * something was wrong, and cannot be made to strike themself. Seen coming, as every blow at a mind is ([windup]):
 *
 * | mode | a mob | a player |
 * |---|---|---|
 * | Avoid | runs from the caster | cannot step towards the caster nor strike them, and does not see them |
 * | Friends as foes | goes for its nearest ally | sees the caster in their nearest ally's face and the ally in the caster's: strikes the "caster", hits their own |
 *
 * The victim's world doubles and folds into a false order (`MindLens` MIRROR); onlookers see glassy eyes. Coming round,
 * the mind holds fast against the same trick for ten seconds.
 */
class BattleHypnotism : ActiveAbility(AbilityIdentity.of("visionary_battle_hypnotism")) {

    override val displayName: Component = Component.literal("Бойовий гіпноз")

    override val spiritualityCost: Int = COST

    override fun cooldownSeconds(sequence: Sequence): Int = COOLDOWN_SECONDS

    override fun description(sequence: Sequence): Component = Component.literal(
        "Ворог під вашим поглядом ${trance(sequence) / TICKS_PER_SECOND} с робить те, чого не зробив би.\n" +
            "▪ Уникай: тікає від вас, гравець не може підійти, вдарити й не бачить вас\n" +
            "▪ Свої як чужі: б'є найближчого союзника; гравцеві ви здаєтесь союзником, а союзник вами\n" +
            "▪ Отямившись, ціль ${IMMUNE_TICKS / TICKS_PER_SECOND} с не піддається знову\n" +
            "▪ Дальність ${RANGE.toInt()} бл., відкат $COOLDOWN_SECONDS с",
    )

    override fun modes(sequence: Sequence): List<AbilityMode> = listOf(
        AbilityMode(AVOID, Component.literal("Уникай")),
        AbilityMode(TURN, Component.literal("Свої як чужі")),
    )

    /** When each mind came round last, by server tick: for a while it sees through the trick. */
    private val awoken = HashMap<UUID, Int>()

    override fun cleanUp() = awoken.clear()

    override fun cast(context: CastContext): AbilityOutcome {
        val caster = context.caster
        if (caster.isShiftKeyDown) {
            val next = context.modes.cycle(caster.uuid, this, context.sequence)
            return AbilityOutcome.Awaiting(Component.literal("Гіпноз: ${next?.name?.string}"))
        }
        val target = context.targeting.lookingAt(RANGE) ?: return AbilityOutcome.failed("Нікого немає під поглядом")
        val now = context.level.server.tickCount
        if (awoken[target.uuid]?.let { now - it < IMMUNE_TICKS } == true) return AbilityOutcome.failed("Цей розум ще пам'ятає ваш гіпноз")
        val turn = mode(context) == TURN
        val ticket = context.cast
        val beyonders = context.beyonders
        val messaging = context.messaging
        val scheduling = context.scheduling
        val events = context.events
        val level = context.level

        val sequence = context.sequence
        context.session {
            try {
                val watch = windup(WINDUP_TICKS, listOf(target))?.single() ?: return@session
                val owner = owner ?: return@session
                ticket.complete()
                mindRipple(level, owner, target)
                waitTicks(Mind.RIPPLE_TICKS)
                if (!target.isAlive || !owner.hasLineOfSight(target)) {
                    messaging.hint(ownerId, Component.literal("Ціль сховалась від погляду"), Fizzle.SPARK)
                    return@session
                }
                val guard = guardOf(beyonders, sequence, watch)
                if (guard == Guard.ABOVE) {
                    messaging.hint(ownerId, Component.literal("Цей розум сильніший за ваш"), Fizzle.SPARK)
                    return@session
                }
                if (guard == Guard.HELD) {
                    messaging.hint(ownerId, Component.literal("Цей розум щось тримає"), Fizzle.SPARK)
                    return@session
                }
                val strength = when (guard) {
                    Guard.MET -> EYES_MET
                    Guard.PREPARED -> BRACED
                    else -> 1.0
                }
                val ticks = (trance(sequence) * strength).roundToInt()
                if (turn) turn(owner, target, ticks, scheduling) else avoid(owner, target, ticks, scheduling, events)
                glaze(target, ticks, scheduling)
                if (target is ServerPlayer) {
                    mindLens(target, Mind.Lens.MIRROR, ticks)
                    privateSound(target, target.eyePosition, ModSounds.MIND_PULSE, 1f, 1.6f)
                }
            } finally {
                settle(owner)
            }
        }
        return AbilityOutcome.Awaiting()
    }

    /** Avoid: away from the caster, and for a player, the caster gone from sight and out of reach of their hands. */
    private fun avoid(caster: ServerPlayer, target: LivingEntity, ticks: Int, scheduling: Scheduling, events: Events) {
        val casterId = caster.uuid
        val sway = if (target is ServerPlayer) Psyche.Sway(Psyche.Sway.Kind.AVOID, entity = caster.id) else null
        if (target is ServerPlayer) SelectiveVisibility.hide(caster, target)
        Psyche.mark(target, Psyche.Mark.TRANCE, ticks, casterId, sway) {
            if (target is ServerPlayer && caster.isAlive && !caster.hasDisconnected()) SelectiveVisibility.show(caster, target)
            awaken(target)
        }
        events.on<IncomingDamage>(ticks) { damage ->
            if (damage.attacker === target && damage.victim.uuid == casterId && Psyche.by(target, Psyche.Mark.TRANCE) == casterId) damage.cancel()
        }
        if (target !is Mob) return
        events.on<MobTargeting>(ticks) { event ->
            if (event.mob === target && event.target.uuid == casterId && Psyche.has(target, Psyche.Mark.TRANCE)) event.deny()
        }
        target.target = null
        Creatures.mindOf(target)?.panic(caster)
        val runner = target as? PathfinderMob ?: return
        var beat: TaskHandle? = null
        beat = scheduling.every(FLEE_STEP_TICKS, delayTicks = 0) {
            if (!runner.isAlive || !Psyche.has(runner, Psyche.Mark.TRANCE)) {
                beat?.cancel()
                return@every
            }
            DefaultRandomPos.getPosAway(runner, FLEE_REACH, FLEE_HEIGHT, caster.position())?.let { runner.navigation.moveTo(it.x, it.y, it.z, FLEE_SPEED) }
        }
    }

    /** Friends as foes: a mob goes for its nearest ally; a player sees the caster and that ally in each other's faces. */
    private fun turn(caster: ServerPlayer, target: LivingEntity, ticks: Int, scheduling: Scheduling) {
        if (target is ServerPlayer) {
            val ally = target.level().players().filterIsInstance<ServerPlayer>()
                .filter { it !== target && it !== caster && !it.isSpectator && it.distanceTo(target) <= ALLY_REACH }
                .minByOrNull { it.distanceToSqr(target) }
            if (ally != null) {
                Disguise.lend(caster, target, Disguise.wornBy(ally.uuid) ?: Disguise.faceOf(ally))
                Disguise.lend(ally, target, Disguise.wornBy(caster.uuid) ?: Disguise.faceOf(caster))
            }
            Psyche.mark(target, Psyche.Mark.TRANCE, ticks, caster.uuid) {
                if (ally != null && !target.hasDisconnected()) {
                    if (!caster.hasDisconnected()) Disguise.lend(caster, target, null)
                    if (!ally.hasDisconnected()) Disguise.lend(ally, target, null)
                }
                awaken(target)
            }
            return
        }
        Psyche.mark(target, Psyche.Mark.TRANCE, ticks, caster.uuid) { awaken(target) }
        val mob = target as? Mob ?: return
        var beat: TaskHandle? = null
        beat = scheduling.every(RETARGET_TICKS, delayTicks = 0) {
            if (!mob.isAlive || !Psyche.has(mob, Psyche.Mark.TRANCE)) {
                beat?.cancel()
                if (mob.isAlive) mob.target = null
                return@every
            }
            val ally = mob.level().getEntitiesOfClass(Mob::class.java, mob.boundingBox.inflate(ALLY_REACH)) {
                it !== mob && it.isAlive && (if (mob is Enemy) it is Enemy else it.type == mob.type)
            }.minByOrNull { it.distanceToSqr(mob) }
            if (ally == null) {
                mob.target = null
                return@every
            }
            // ponytail: a creature-engine mind picks targets itself; a heavy grudge steers it the same way.
            Creatures.mindOf(mob)?.threat?.add(ally.uuid, GRUDGE)
            if (mob.target !== ally) mob.target = ally
        }
    }

    /** The trick is seen through: for a while this mind holds fast against it. */
    private fun awaken(target: LivingEntity) {
        val server = target.level().server ?: return
        awoken[target.uuid] = server.tickCount
        awoken.values.removeIf { server.tickCount - it >= IMMUNE_TICKS }
    }

    private fun trance(sequence: Sequence): Int = (BASE_SECONDS + (SEQUENCE - sequence.level)).coerceIn(BASE_SECONDS, MAX_SECONDS).let { (it * share(sequence, SEQUENCE)).roundToInt() } * TICKS_PER_SECOND

    private companion object {
        const val AVOID = "avoid"
        const val TURN = "turn"
        const val RANGE = 16.0
        const val COST = 80
        const val COOLDOWN_SECONDS = 20
        const val WINDUP_TICKS = 6
        const val SEQUENCE = 6
        const val BASE_SECONDS = 3
        const val MAX_SECONDS = 5
        const val EYES_MET = 1.5
        const val BRACED = 0.5
        const val IMMUNE_TICKS = 10 * TICKS_PER_SECOND
        const val ALLY_REACH = 16.0
        const val RETARGET_TICKS = 10
        const val GRUDGE = 1000.0
        const val FLEE_STEP_TICKS = 10
        const val FLEE_REACH = 12
        const val FLEE_HEIGHT = 6
        const val FLEE_SPEED = 1.4
    }
}
