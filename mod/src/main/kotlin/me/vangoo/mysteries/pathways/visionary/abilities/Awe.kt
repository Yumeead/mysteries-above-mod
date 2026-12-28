package me.vangoo.mysteries.pathways.visionary.abilities

import me.vangoo.domain.services.SequenceScaler
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.Fear
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.context.Beyonders
import me.vangoo.mysteries.ability.context.Scheduling
import me.vangoo.mysteries.ability.context.on
import me.vangoo.mysteries.ability.session
import me.vangoo.mysteries.creature.Creatures
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.mindLens
import me.vangoo.mysteries.effect.mindLoom
import me.vangoo.mysteries.effect.mindSignature
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.event.MobTargeting
import me.vangoo.mysteries.net.payload.VisionaryShape.Mind
import me.vangoo.mysteries.pathways.visionary.Guard
import me.vangoo.mysteries.pathways.visionary.Psyche
import me.vangoo.mysteries.pathways.visionary.gap
import me.vangoo.mysteries.pathways.visionary.glaze
import me.vangoo.mysteries.pathways.visionary.guardOf
import me.vangoo.mysteries.pathways.visionary.settle
import me.vangoo.mysteries.pathways.visionary.windup
import me.vangoo.mysteries.schedule.TaskHandle
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.PathfinderMob
import net.minecraft.world.entity.ai.util.DefaultRandomPos
import net.minecraft.world.entity.monster.Enemy

/**
 * Visionary, Seq. 7 (Psychiatrist): **Awe** (Visionary plan, §6.6). New: the novel has it, the plugin did not.
 *
 * Behind the caster rears the grey-white silhouette of the Mental Dragon, signs glowing on its scales — and everyone it
 * reaches is facing a dragon. Only they see it; the caster sees a pale shape of it, onlookers only the caster's pupils.
 * A second and a quarter later its forefeet strike the ground and it roars: the heart stops for a beat, the edge of sight darkens, and each mind gives way as it
 * can — it freezes where it stands, it runs, or it loses order and turns on its own.
 *
 * Who knew it was coming is ready for it: looking at the caster and crouching through the wind-up, the dragon only
 * flickers and is gone. A mind two Sequences above the caster's does not give way at all.
 *
 * | struck | what it does |
 * |---|---|
 * | a much weaker player, or one whose sanity is slipping | freezes ([Restraints.hold]) |
 * | any other player | panics: cannot take a step towards the caster |
 * | a monster with others of its kind struck too | loses order: turns on the nearest of them |
 * | a lone monster | freezes |
 * | anything else | runs |
 */
class Awe : ActiveAbility(AbilityIdentity.of("visionary_awe")) {

    override val displayName: Component = Component.literal("Благоговіння")

    override val spiritualityCost: Int = 100

    override fun cooldownSeconds(sequence: Sequence): Int = COOLDOWN_SECONDS

    override fun description(sequence: Sequence): Component = Component.literal(
        "За вашою спиною постає Ментальний дракон, і всі, хто його бачить, втрачають лад: завмирають, тікають або " +
            "кидаються одне на одного.\n" +
            "▪ Хто дивився на вас і присів, підготувався й не піддається\n" +
            "▪ Сильніший за вас на дві Послідовності не піддається\n" +
            "▪ Радіус ${radius(sequence).toInt()} бл., відкат $COOLDOWN_SECONDS с",
    )

    override fun cast(context: CastContext): AbilityOutcome {
        val caster = context.caster
        val struck = context.targeting.livingNear(radius(context.sequence)).filter { caster.hasLineOfSight(it) }
        if (struck.isEmpty()) return AbilityOutcome.failed("Поруч немає нікого, хто побачив би дракона")
        val ticket = context.cast
        val beyonders = context.beyonders
        val scheduling = context.scheduling
        val events = context.events
        val level = context.level
        val casterId = caster.uuid

        mindLoom(struck.filterIsInstance<ServerPlayer>(), caster, LOOM_TICKS)
        mindLoom(listOf(caster), caster, LOOM_TICKS, pale = true)

        // A mob in awe does not take the dragon's caster for its prey.
        events.on<MobTargeting>(LOOM_TICKS) { event ->
            if (event.target.uuid == casterId && Psyche.has(event.mob, Psyche.Mark.AWE)) event.deny()
        }

        val sequence = context.sequence
        context.session {
            try {
                val watches = windup(WINDUP_TICKS, struck) ?: return@session
                val owner = owner ?: return@session
                ticket.complete()
                level.playSound(null, owner.x, owner.y, owner.z, SoundEvents.ENDER_DRAGON_GROWL, SoundSource.PLAYERS, ROAR_VOLUME, ROAR_PITCH)
                mindSignature(level, owner.eyePosition)

                val alive = watches.filter { it.target.isAlive }
                val mobsInAwe = alive.map { it.target }.filter { it is Mob && it is Enemy }
                for (watch in alive) {
                    val target = watch.target
                    val guard = guardOf(beyonders, sequence, watch)
                    if (guard == Guard.ABOVE || guard == Guard.PREPARED || guard == Guard.HELD) {
                        // Braced for it: the dragon only flickers.
                        if (target is ServerPlayer) mindLoom(listOf(target), owner, BLINK_TICKS)
                        continue
                    }
                    if (target is ServerPlayer) {
                        mindLens(target, Mind.Lens.AWE, Fear.ticks(target, SWAY_TICKS))
                        privateSound(target, target.eyePosition, ModSounds.MIND_PULSE, 1f, 0.6f)
                        glaze(target, Fear.ticks(target, SWAY_TICKS), scheduling)
                    }
                    strike(owner, target, sequence, beyonders, scheduling, mobsInAwe)
                }
            } finally {
                settle(owner)
            }
        }
        return AbilityOutcome.Awaiting()
    }

    private fun strike(
        caster: ServerPlayer,
        target: LivingEntity,
        sequence: Sequence,
        beyonders: Beyonders,
        scheduling: Scheduling,
        mobsInAwe: List<LivingEntity>,
    ) {
        val below = gap(beyonders, sequence, target)
        when (target) {
            is ServerPlayer -> {
                val slipping = (beyonders.of(target.uuid)?.sanityLoss?.scale ?: 0) >= SLIPPING
                if (below >= FREEZE_GAP || slipping) freeze(target, below) else {
                    Psyche.mark(target, Psyche.Mark.AWE, Fear.ticks(target, PANIC_TICKS), caster.uuid, Psyche.Sway(Psyche.Sway.Kind.AVOID, entity = caster.id))
                }
            }
            is Mob -> {
                val kin = mobsInAwe.filter { it !== target }.minByOrNull { it.distanceToSqr(target) }
                when {
                    target is Enemy && kin != null -> {
                        Psyche.mark(target, Psyche.Mark.AWE, SWAY_TICKS, caster.uuid)
                        target.target = kin
                    }
                    target is Enemy -> freeze(target, below)
                    else -> flee(target, caster, scheduling)
                }
            }
            else -> freeze(target, below)
        }
    }

    /** Stupor: the body stands where it was, the weaker the longer. */
    private fun freeze(target: LivingEntity, below: Int) {
        val ticks = Fear.ticks(target, FREEZE_BASE_TICKS + FREEZE_STEP_TICKS * (below - FREEZE_GAP).coerceIn(0, FREEZE_STEPS))
        Restraints.hold(target, ticks)
        Psyche.mark(target, Psyche.Mark.AWE, ticks)
    }

    /** Panic: away from the caster, as far as its legs carry it, while the awe lasts. */
    private fun flee(mob: Mob, caster: ServerPlayer, scheduling: Scheduling) {
        Psyche.mark(mob, Psyche.Mark.AWE, SWAY_TICKS, caster.uuid)
        mob.target = null
        Creatures.mindOf(mob)?.panic(caster)
        val runner = mob as? PathfinderMob ?: return
        val from = caster.position()
        var beat: TaskHandle? = null
        beat = scheduling.every(FLEE_STEP_TICKS, delayTicks = 0) {
            if (!runner.isAlive || !Psyche.has(runner, Psyche.Mark.AWE)) {
                beat?.cancel()
                return@every
            }
            DefaultRandomPos.getPosAway(runner, FLEE_REACH, FLEE_HEIGHT, from)?.let { runner.navigation.moveTo(it.x, it.y, it.z, FLEE_SPEED) }
        }
    }

    private fun radius(sequence: Sequence): Double = scale(BASE_RADIUS, sequence, SequenceScaler.ScalingStrategy.MODERATE).toDouble()

    private companion object {
        const val BASE_RADIUS = 8
        const val COOLDOWN_SECONDS = 45
        const val WINDUP_TICKS = Mind.ROAR_TICK

        /** The dragon: rises through the wind-up, stands through the awe, comes apart over the last 24 ticks. */
        const val LOOM_TICKS = 110
        const val BLINK_TICKS = Mind.BRACED_TICKS
        const val SWAY_TICKS = 60
        const val PANIC_TICKS = 30
        const val ROAR_VOLUME = 1.6f
        const val ROAR_PITCH = 0.5f

        const val FREEZE_GAP = 3
        const val FREEZE_BASE_TICKS = 30
        const val FREEZE_STEP_TICKS = 10
        const val FREEZE_STEPS = 3
        const val SLIPPING = 50

        const val FLEE_STEP_TICKS = 10
        const val FLEE_REACH = 12
        const val FLEE_HEIGHT = 6
        const val FLEE_SPEED = 1.4
    }
}
