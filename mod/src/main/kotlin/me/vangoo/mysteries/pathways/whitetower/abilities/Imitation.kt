package me.vangoo.mysteries.pathways.whitetower.abilities

import me.vangoo.domain.abilities.AbilityType
import me.vangoo.domain.entities.Pathway
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityContext
import me.vangoo.mysteries.ability.AbilityMode
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.PermanentPassiveAbility
import me.vangoo.mysteries.ability.Potency
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.context.Fizzle
import me.vangoo.mysteries.ability.context.on
import me.vangoo.mysteries.ability.runtime.AbilityModes
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.BeyonderStatus
import me.vangoo.mysteries.effect.EyeGlow
import me.vangoo.mysteries.effect.Eyes
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.refused
import me.vangoo.mysteries.event.IncomingDamage
import me.vangoo.mysteries.item.TreatiseData
import me.vangoo.mysteries.item.Treatises
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.TowerPayload
import me.vangoo.mysteries.net.payload.TowerPayload.Made
import me.vangoo.mysteries.net.payload.TowerPayload.Making
import me.vangoo.mysteries.net.payload.TowerPayload.Mastered
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.common.CombatProficiency
import me.vangoo.mysteries.pathways.common.Notebook
import me.vangoo.mysteries.pathways.common.PhysicalEnhancement
import me.vangoo.mysteries.pathways.door.abilities.Record
import me.vangoo.domain.spells.Bend
import me.vangoo.mysteries.pathways.whitetower.arts.Repertoire
import me.vangoo.mysteries.pathways.whitetower.Library
import me.vangoo.mysteries.pathways.whitetower.Library.Degree
import me.vangoo.mysteries.pathways.whitetower.Mutation
import me.vangoo.mysteries.pathways.whitetower.Retold
import me.vangoo.mysteries.pathways.whitetower.Stance
import me.vangoo.mysteries.pathways.whitetower.Told
import me.vangoo.mysteries.pathways.whitetower.WhiteTower
import me.vangoo.mysteries.pathways.whitetower.Worn
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import me.vangoo.mysteries.schedule.TaskHandle
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import java.util.UUID
import kotlin.random.Random

/**
 * White Tower, Seq. 6 (Polymath): **Imitation** (plan, §7.7).
 *
 * A power that has been taken apart can be put together again, by whoever understands it, as often as they like. Eight of
 * them are held ready as powers of their own ([Copy], a ring in the wheel); which, is chosen in the book. This one, cast by
 * itself, repeats whatever was used before the Polymath's eyes a moment ago, held ready or not.
 *
 * | share of the time | what everybody sees |
 * |---|---|
 * | 0 → 0.15 | brass in the eyes, and before them whoever it was taken from |
 * | → [Making.WHOLE] | the pieces of the sign come between the palms and sit down one by one |
 * | → 1 | it takes on its pathway's colour, the brass seams stay; if the last piece sits **crooked**, it has gone wrong, and there is this long to let go |
 * | 1 | the power comes out |
 *
 * A blow knocks it out of the hands. It is a share of the real thing ([strength]), and goes wrong now and then in one of the
 * ways of [Mutation]: a mistake teaches twice as much as a success.
 *
 * It teaches where it is needed: on somebody, or in a fight, and no oftener than once in [REST] ticks ([Trial]).
 *
 * With a book and quill in a hand, a mastered power goes into the book instead: a treatise for whoever reads it. One that is
 * not mastered comes out as ever: there is nothing to write about it yet.
 */
class Imitation : ActiveAbility(IDENTITY) {

    override val displayName: Component = Component.literal("Імітація")

    override fun description(sequence: Sequence): Component = Component.literal(
        "Застосовує чужу силу, яку ви розібрали Аналізом. Ця здібність повторює ту, що хтось щойно застосував у вас на очах.\n" +
            "▪ Ще ${Library.READY} розібраних сил завжди напоготові в другому колі колеса: оберіть їх у Бібліотеці\n" +
            "▪ Силу, витягнуту з мертвого тіла, ви вживляєте у власне. Вона діє сама, але постійно забирає трохи духовності. Неопанована вміщається лише одна, опановані живуть поруч із нею: оберіть їх у Бібліотеці\n" +
            "▪ Сила збирається між долонь від 1 до 2,5 с, удар вибиває силу з рук\n" +
            "▪ Копія слабша за справжню щонайменше вдвічі: що більше тремтить світло в руках, то слабша\n" +
            "▪ Світло сплуталось і заіскрило: сила вийде не так. Застосуйте її ще раз, щоб встигнути розтиснути долоні\n" +
            "▪ Силу опановують у ділі: на комусь або в бою, раз на ${REST / TICKS_PER_SECOND} с, помилка вчить удвічі більше. Вправи наодинці дають лише першу чверть латунної рамки\n" +
            "▪ На трьох чвертях рамка завмирає: розберіть цю силу Аналізом ще раз у того, хто нею володіє\n" +
            "▪ Рамка замкнулась, і на руках застигла латунь: силу опановано, вона сильніша й майже не схиблює\n" +
            "▪ З книгою з пером у руці опанована сила стає трактатом. Його прочитає інший гравець Білої Вежі",
    )

    override fun cast(context: CastContext): AbilityOutcome {
        val caster = context.caster
        val seen = Analysis.justSeen(caster)
        if (seen.isEmpty()) return context.refused(Component.literal("Спершу хтось має застосувати силу у вас на очах"))
        val known = Library.of(caster)
        val own = context.beyonder.abilities.map { it.identity.id }.toSet()
        val power = seen.firstOrNull { it !in own && (known[it] ?: Degree.SEEN) >= Degree.UNDERSTOOD } 
            ?: return context.refused(Component.literal(if (seen.all(own::contains)) "Цю силу ви й так маєте" else "Спершу розберіть цю силу Аналізом"))
        lent[caster.uuid] = power
        refresh(caster)
        AbilityRequests.cast(caster, AbilityIdentity.of(Notebook.IMITATION_PREFIX + power))
        // Its price and its rest are those of the power it calls on.
        return AbilityOutcome.Awaiting()
    }

    /**
     * Somebody's power as a Polymath has put it together. A wrapper round the power itself, as a Scribe's page is, with an
     * identity of its own; one to a player, so it may keep what it is busy with.
     */
    internal class Copy(private val inner: ActiveAbility) : ActiveAbility(AbilityIdentity.of(Notebook.IMITATION_PREFIX + inner.identity.id)) {

        val power: String = inner.identity.id
        private val level = Notebook.levelOf(inner.identity)

        /** It works as in hands it is not at home in: what does not grow with the Sequence knows a copy by that. */
        private val told = Sequence((level + 1).coerceAtMost(WEAKEST))

        /** One putting-together, from the first piece to the last. */
        private inner class Work(val context: CastContext, val mutation: Mutation?, val ticks: Int, val writing: Boolean) {
            var age = 0
            var beat: TaskHandle? = null
            var over = false

            fun end() {
                over = true
                beat?.cancel()
                if (work === this) work = null
                works.remove(context.caster.uuid, this@Copy)
                AbilityServices.playerOf(context.caster.uuid)?.let(Eyes::dim)
            }
        }

        private var work: Work? = null

        /** What came out and is not over: it waits for something, or is kept up. Cast again, it is that power's second word. */
        private class Open(val power: ActiveAbility, val ticket: () -> Boolean, val until: Long)

        private var open: Open? = null

        val busy: Boolean get() = work != null || open != null

        override val displayName: Component = Component.literal("${inner.displayName.string} (імітація)")
        override val spiritualityCost: Int get() = inner.spiritualityCost
        override fun cooldownSeconds(sequence: Sequence): Int = inner.cooldownSeconds(told)
        override fun periodicCost(sequence: Sequence): Int = inner.periodicCost(told)
        override fun modes(sequence: Sequence): List<AbilityMode> = inner.modes(told)
        override val icon: ItemStack get() = inner.icon

        override fun description(sequence: Sequence): Component = Component.literal(
            "Складена вами копія: слабша за справжню й може вийти не так.\n" + inner.description(told).string,
        )

        override val spoken: Boolean get() = inner.spoken

        override fun canCast(context: CastContext): Boolean = inner.canCast(told(context, inner))

        override fun switchMode(context: AbilityContext): Boolean =
            running(context.caster.uuid)?.let { it.switchMode(Retold(context, told, modesOf(context, it))) } ?: false

        private fun told(context: CastContext, of: ActiveAbility, self: ServerPlayer? = null) = Told(context, told, modesOf(context, of), self)

        /** The mode picked for the copy, told to the power as its own. */
        private fun modesOf(context: AbilityContext, of: ActiveAbility) = AbilityModes().also { modes ->
            context.modes.of(context.caster.uuid, this, context.sequence)?.let { modes.select(context.caster.uuid, of, told, it.id) }
        }

        private fun running(owner: UUID): ActiveAbility? {
            val it = open ?: return null
            if (AbilityServices.scheduling.isRunning(owner, identity) || !it.ticket() && AbilityServices.scheduling.tick < it.until) return it.power
            open = null
            return null
        }

        override fun cast(context: CastContext): AbilityOutcome {
            val caster = context.caster
            work?.let {
                show(caster, Made.End.CRUMBLED)
                it.end()
                return AbilityOutcome.failed("Ви розтиснули долоні")
            }
            running(caster.uuid)?.let { power ->
                // If it has nothing to add, it may be put together anew.
                val said = Potency.at(share(caster)) { power.cast(told(context, power)) }
                if (said !is AbilityOutcome.Failed) return said
            }

            val degree = Library.of(caster)[power] ?: Degree.SEEN
            val writing = degree == Degree.MASTERED && book(caster) != null
            // There is one pair of hands.
            works.remove(caster.uuid)?.drop(caster, Made.End.CRUMBLED)

            val mutation = if (writing) null else (if (caster.uuid in fated) fated.remove(caster.uuid) else roll(caster, degree))?.takeIf { it in Mutation.of(power, kin(caster).isNotEmpty()) }
            val length = length(level, degree)
            val work = Work(context, mutation, length, writing)
            this.work = work
            works[caster.uuid] = this
            Eyes.light(caster, EyeGlow.TOWER)
            val blow = context.events.on<IncomingDamage>(durationTicks = length + 1) {
                if (!work.over && it.victim.uuid == caster.uuid && it.amount > 0 && it.attacker != null && it.attacker !== it.victim) drop(caster, Made.End.STRUCK)
            }
            work.beat = context.scheduling.every(1) {
                work.age++
                val lost = AbilityServices.playerOf(caster.uuid) !== caster || !caster.isAlive
                when {
                    work.over -> Unit
                    lost -> work.end()
                    Restraints.isRestrained(caster) -> drop(caster, Made.End.STRUCK)
                    work.age >= length -> { work.end(); release(work, caster) }
                }
                if (work.over) blow.cancel()
            }
            toAll(caster, Making(caster.id, power, length, if (degree == Degree.MASTERED) 0f else 1 - Library.practice(caster, power).toFloat() * 0.85f, mutation != null))
            return AbilityOutcome.Awaiting()
        }

        private fun drop(caster: ServerPlayer, how: Made.End) {
            val work = work ?: return
            show(caster, how)
            if (how == Made.End.STRUCK) sound(caster, ModSounds.PLASTER_CRACK, 0.8f, 1.2f)
            work.end()
        }

        private fun roll(caster: ServerPlayer, degree: Degree): Mutation? =
            if (Random.nextDouble() >= risk(level, degree)) null else Mutation.of(power, kin(caster).isNotEmpty()).random()

        /** The other powers of the same pathway one knows, however little. */
        private fun kin(caster: ServerPlayer): List<ActiveAbility> {
            val pathway = pathwayOf(power) ?: return emptyList()
            val known = Library.of(caster)
            return (0..WEAKEST).flatMap(pathway::abilitiesFor).filter { it.identity.id != power && it.identity.id in known && copyable(it.identity.id) }.distinctBy { it.identity }.map { it as ActiveAbility }
        }

        private fun share(caster: ServerPlayer): Double =
            strength(AbilityServices.beyonders.of(caster.uuid)?.sequenceLevel ?: WEAKEST, level, Library.practice(caster, power))

        private fun release(work: Work, caster: ServerPlayer) {
            val context = work.context
            if (work.writing) return write(context, caster)
            val trial = Trial(context, caster)
            if (work.mutation == null) {
                val plain = told(context, inner)
                AbilityServices.executor.contest(plain, inner)?.let {
                    context.cooldowns.set(caster.uuid, identity, cooldownSeconds(context.sequence))
                    show(caster, Made.End.BACK)
                    return
                }
                val foe = inner.contestedTarget(plain)
                val outcome = Potency.at(share(caster)) { inner.cast(plain) }
                if (outcome is AbilityOutcome.Failed) {
                    show(caster, Made.End.BACK)
                    context.messaging.hint(caster, outcome.message, Fizzle.SPARK)
                    return
                }
                show(caster, Made.End.OUT)
                follow(context, inner, outcome)
                trial.over(SUCCESS, foe)
                return
            }
            val stance = Stance(caster)
            when (work.mutation) {
                Mutation.INWARD -> {
                    // What turned on its maker has shown how a thing is turned: no other way teaches it.
                    Repertoire.find(caster, Bend.INVERT)
                    show(caster, Made.End.INWARD)
                    ceiling(context, caster)
                    wrong(context, caster, inner, Stance(stance.at, stance.yaw, 90f), caster)
                }
                Mutation.ASKEW -> {
                    val bent = Stance(stance.at, stance.yaw + (30 + Random.nextInt(25)) * (if (Random.nextBoolean()) 1 else -1), (stance.pitch - 8f).coerceAtLeast(-90f))
                    show(caster, Made.End.ASKEW, bent)
                    wrong(context, caster, inner, bent)
                }
                Mutation.LATE -> {
                    show(caster, Made.End.LATE)
                    val level = caster.level()
                    context.scheduling.after(Made.LATE) {
                        val self = AbilityServices.playerOf(caster.uuid)
                        if (self !== caster || !caster.isAlive || caster.level() !== level) return@after
                        wrong(context, caster, inner, stance)
                    }
                }
                Mutation.OTHER -> {
                    val other = kin(caster).random()
                    show(caster, Made.End.OTHER, other = other.identity.id)
                    wrong(context, caster, other, stance)
                }
                Mutation.CRUMBLED -> show(caster, Made.End.CRUMBLED)
            }
            if (!context.cast.isComplete && work.mutation == Mutation.CRUMBLED) context.cast.complete()
            trial.over(MISTAKE)
        }

        /** The power as it has gone wrong. Whether it finds anything to work on or not, it is spent. */
        private fun wrong(context: CastContext, caster: ServerPlayer, power: ActiveAbility, stance: Stance, self: ServerPlayer? = null) {
            val outcome = Potency.at(share(caster)) { stance.during(caster) { power.cast(told(context, power, self)) } }
            if (outcome is AbilityOutcome.Failed) {
                if (!context.cast.isComplete) context.cast.complete()
            } else follow(context, power, outcome)
            AbilityServices.statePump.pushNow(caster.uuid)
        }

        private fun follow(context: CastContext, power: ActiveAbility, outcome: AbilityOutcome) {
            if (outcome is AbilityOutcome.Done && !context.cast.isComplete) context.cast.complete()
            val owner = context.caster.uuid
            if (outcome is AbilityOutcome.Awaiting || AbilityServices.scheduling.isRunning(owner, identity)) {
                open = Open(power, { context.cast.isComplete }, AbilityServices.scheduling.tick + PATIENCE)
            }
            AbilityServices.statePump.pushNow(owner)
        }

        /** Turned upon its own caster it takes no more than half of the life they have. */
        private fun ceiling(context: CastContext, caster: ServerPlayer) {
            var left = caster.health / 2
            context.events.on<IncomingDamage>(durationTicks = CEILING) {
                if (it.victim.uuid != caster.uuid || !Potency.isOf(caster.uuid, identity.id)) return@on
                it.amount = minOf(it.amount, left)
                left -= it.amount
                if (it.amount <= 0f) it.cancel()
            }
        }

        /** What one imitation teaches: a lesson, if it was done on somebody or in a fight; else an exercise. Whom it hurts is known only a while after. */
        private inner class Trial(context: CastContext, caster: ServerPlayer) {
            private val owner = caster.uuid
            private var met = fighting(caster)
            private var worth = 0

            init {
                context.events.on<IncomingDamage>(durationTicks = AFTERMATH) {
                    if (met || it.victim.uuid == owner || it.amount <= 0f || !Potency.isOf(owner, identity.id)) return@on
                    met = true
                    if (worth > 0) tell()
                }
            }

            fun over(much: Int, foe: LivingEntity? = null) {
                worth = much
                if (foe != null && foe.uuid != owner) met = true
                if (met) tell() else AbilityServices.scheduler.after(AFTERMATH) { if (!met) tell() }
            }

            private fun tell() {
                val caster = AbilityServices.playerOf(owner) ?: return
                val now = AbilityServices.scheduler.tick
                val lesson = met && (taught[owner to power] ?: now) <= now
                if (lesson) taught[owner to power] = now + REST
                if (Library.practise(caster, power, if (lesson) worth * Library.LESSON else worth, lesson)) toAll(caster, Mastered(caster.id, power))
            }
        }

        /** What is mastered can be told: it goes into the book in the hand, with whatever else is known of its pathway. */
        private fun write(context: CastContext, caster: ServerPlayer) {
            val hand = book(caster)
            val pathway = pathwayOf(power)
            if (hand == null || pathway == null) return show(caster, Made.End.BACK)
            val names = kin(caster).map { it.identity.id }.sortedBy { Notebook.levelOf(AbilityIdentity.of(it)) }.takeLast(3)
            caster.setItemInHand(hand, Treatises.of(TreatiseData(pathway.name, names, power)))
            show(caster, Made.End.WRITTEN)
            sound(caster, ModSounds.QUILL, 0.8f, 0.9f)
            context.cast.complete()
            AbilityServices.statePump.pushNow(caster.uuid)
        }

        private fun book(caster: ServerPlayer): InteractionHand? = InteractionHand.entries.firstOrNull { caster.getItemInHand(it).item === Items.WRITABLE_BOOK }

        private fun show(caster: ServerPlayer, end: Made.End, stance: Stance = Stance(caster), other: String = "") =
            toAll(caster, Made(caster.id, end, stance.at.add(0.0, caster.eyeHeight.toDouble(), 0.0), stance.yaw, stance.pitch, other))
    }

    companion object {
        val IDENTITY: AbilityIdentity = AbilityIdentity.of("whitetower_imitation")

        private const val WEAKEST = Pathway.SEQUENCE_COUNT - 1
        internal const val POLYMATH = 6

        /** The power each has called on out of turn, last seen and not held ready. */
        private val lent = HashMap<UUID, String>()
        /** What each has between their palms. */
        private val works = HashMap<UUID, Copy>()
        private val fated = HashMap<UUID, Mutation?>()
        private val putting = HashSet<UUID>()
        /** When a power will have something to teach each again. */
        private val taught = HashMap<Pair<UUID, String>, Long>()

        private fun fighting(body: ServerPlayer): Boolean =
            body.lastHurtMob != null && body.tickCount - body.lastHurtMobTimestamp < FIGHT || body.lastHurtByMob != null && body.tickCount - body.lastHurtByMobTimestamp < FIGHT

        /** For the tests, that cannot wait for luck: what the next imitation of [caster] turns into; `null`: it goes right. */
        fun fate(caster: ServerPlayer, mutation: Mutation?) { fated[caster.uuid] = mutation }

        fun reset() {
            lent.clear()
            works.clear()
            fated.clear()
            putting.clear()
            taught.clear()
        }

        /** For the tests, that cannot wait a minute: everything has something to teach [caster] again. */
        fun rested(caster: ServerPlayer) { taught.keys.removeIf { it.first == caster.uuid } }

        /** What can be put together at all: whatever can be written down can. */
        fun copyable(power: String): Boolean = ModPathways.ability(AbilityIdentity.of(power))?.let { it.type == AbilityType.ACTIVE && Record.isRecordable(it) } ?: false

        /** What can be put into one's own body: a power that simply is. A strong arm and a trained hand are no powers. */
        fun wearable(power: String): Boolean = ModPathways.ability(AbilityIdentity.of(power))
            .let { it is PermanentPassiveAbility && it !is PhysicalEnhancement && it !is CombatProficiency } && pathwayOf(power)?.name != WhiteTower.NAME

        /** What [player] wears has just been changed by them: it is put in before everybody's eyes, and not merely there. */
        fun putIn(player: ServerPlayer) { putting += player.uuid }

        /** For the tests, that cannot wait for luck: what [player] wears and has not mastered slips at the next beat. */
        fun slip(player: ServerPlayer) = wornBy(player).forEach { if (Library.practice(player, it.power) < 1) it.faulty = true }

        private fun wornBy(player: ServerPlayer): List<Worn> = AbilityServices.beyonders.of(player.uuid)?.abilities.orEmpty().filterIsInstance<Worn>()

        fun pathwayOf(power: String): Pathway? = ModPathways.all.firstOrNull { pathway -> (0..WEAKEST).any { level -> pathway.abilitiesFor(level).any { it.identity.id == power } } }

        /** What an imitation is worth of the real power, for a [caster]'s Sequence, a power of [level] and [practice] from 0 to 1. */
        fun strength(caster: Int, level: Int, practice: Double): Double =
            0.3 + 0.2 * practice + (if (caster < POLYMATH) 0.1 else 0.0) - (if (Notebook.isHigh(level)) 0.1 * (1 - practice) else 0.0)

        /** How often it goes wrong. */
        fun risk(level: Int, degree: Degree): Double = (if (degree == Degree.MASTERED) 0.05 else 0.25) * if (Notebook.isHigh(level)) 1.6 else 1.0

        fun length(level: Int, degree: Degree): Int = ((22 + (WEAKEST - level) * 7) * if (degree == Degree.MASTERED) 0.7 else 1.0).toInt().coerceIn(TICKS_PER_SECOND, 50)

        /** Puts in [player]'s hands the copies they hold ready, and takes away those they do not. */
        fun refresh(player: ServerPlayer) {
            val beyonder = AbilityServices.beyonders.of(player.uuid) ?: return
            val able = Library.belongsTo(player) && beyonder.sequenceLevel <= POLYMATH
            val there = beyonder.abilities.filterIsInstance<Copy>()
            val worn = wornBy(player)
            if (!able && there.isEmpty() && worn.isEmpty()) return
            val known = if (able) Library.of(player) else emptyMap()
            val own = beyonder.abilities.map { it.identity.id }.toSet()
            val wanted = (Library.ready(player) + listOfNotNull(lent[player.uuid])).distinct()
                .filter { it !in own && (known[it] ?: Degree.SEEN) >= Degree.UNDERSTOOD && copyable(it) }
            val gone = there.filter { it.power !in wanted && (!able || !it.busy) }
            val fresh = wanted.filter { power -> there.none { it.power == power } }
            val wear = Library.worn(player).filter { it !in own && (known[it] ?: Degree.SEEN) >= Degree.UNDERSTOOD && wearable(it) }
            val putting = putting.remove(player.uuid)
            val out = worn.filter { it.power !in wear }
            val into = wear.filter { power -> worn.none { it.power == power } }
            if (gone.isEmpty() && fresh.isEmpty() && out.isEmpty() && into.isEmpty()) return
            for (copy in gone) beyonder.remove(copy.identity)
            for (power in fresh) beyonder.grantOffPathway(Copy(ModPathways.ability(AbilityIdentity.of(power)) as ActiveAbility))
            if (out.isNotEmpty() || into.isNotEmpty()) {
                // What takes a place is seen instead of what gives it up.
                for (power in out) { beyonder.remove(power.identity); if (into.isEmpty()) power.show(player, TowerPayload.Worn.State.LEAVES) }
                for (power in into) beyonder.grantOffPathway(Worn(ModPathways.ability(AbilityIdentity.of(power)) as PermanentPassiveAbility, putting))
                AbilityServices.passives.activate(player)
            }
            BeyonderStatus.pushRoster(player)
            AbilityServices.statePump.markDirty(player.uuid)
        }

        private fun toAll(caster: ServerPlayer, payload: TowerPayload) =
            ModChannels.TOWER.sendTo((PlayerLookup.tracking(caster) + caster).distinct(), payload)

        private fun sound(at: ServerPlayer, sound: SoundEvent, volume: Float, pitch: Float) =
            at.level().playSound(null, at.x, at.eyeY, at.z, sound, SoundSource.PLAYERS, volume, pitch)

        private const val REST = 60 * TICKS_PER_SECOND
        private const val FIGHT = 10 * TICKS_PER_SECOND
        private const val AFTERMATH = 3 * TICKS_PER_SECOND
        private const val SUCCESS = 1
        private const val MISTAKE = 2
        /** How long a power that waits for something may be answered by a second cast. */
        private const val PATIENCE = 60 * TICKS_PER_SECOND
        private const val CEILING = 100
    }
}
