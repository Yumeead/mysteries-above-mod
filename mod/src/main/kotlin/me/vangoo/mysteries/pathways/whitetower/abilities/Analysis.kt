package me.vangoo.mysteries.pathways.whitetower.abilities

import kotlinx.coroutines.isActive
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.Potency
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.ability.session
import me.vangoo.mysteries.effect.EyeGlow
import me.vangoo.mysteries.effect.Eyes
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.effect.refused
import me.vangoo.mysteries.item.ModComponents
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.SanityThreatPayload
import me.vangoo.mysteries.net.payload.TowerChoicePayload
import me.vangoo.mysteries.net.payload.TowerPayload
import me.vangoo.mysteries.net.payload.TowerPayload.Fact
import me.vangoo.mysteries.net.payload.TowerPayload.Used
import me.vangoo.mysteries.net.payload.TowerPayload.Trace
import me.vangoo.mysteries.net.payload.TowerPayload.Traced
import me.vangoo.mysteries.pathways.common.Notebook
import me.vangoo.mysteries.pathways.death.DeathTraces
import me.vangoo.mysteries.pathways.whitetower.arts.Sources
import me.vangoo.mysteries.pathways.whitetower.Library
import me.vangoo.mysteries.pathways.whitetower.Library.Degree
import me.vangoo.mysteries.pathways.whitetower.Nature
import me.vangoo.mysteries.pathways.whitetower.Remains
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.phys.Vec3
import java.util.Optional
import java.util.UUID

/**
 * White Tower, Seq. 6 (Polymath): **Analysis** (plan, §7.6).
 *
 * A power used before a Polymath's eyes is seen running through the body of whoever used it. Cast while it runs, it goes
 * pale, and burns again as far as the gaze follows it from the heart to where it leaves the body, from knot to knot.
 *
 * | ticks | |
 * |---|---|
 * | [Used.TICKS] | the current is seen in its owner |
 * | 0 → [Trace.OPEN] | it is seen whole, and goes pale |
 * | → [RUSH] | it is followed, whatever goes on around |
 *
 * To the end: the power is understood, and the current torn, and whoever used it is seen through for [UNDONE] ticks. Not to the
 * end: what is passed waits for the next time. How much is passed from the first is what the Library already knows of the pathway.
 *
 * Off a Characteristic, a potion or a Beyonder's body that lies still, the same is done at leisure, one power at a time. A body,
 * dead or bound, is opened too for the powers that are never used and only are ([Remains]): there is no other way to those.
 */
class Analysis : ActiveAbility(IDENTITY) {

    override val displayName: Component = Component.literal("Аналіз")

    override val spiritualityCost: Int = 50

    override fun cooldownSeconds(sequence: Sequence): Int = 4

    override fun description(sequence: Sequence): Component = Component.literal(
        "Ви розбираєте чужу силу, щоб потім повторити її Імітацією.\n" +
            "\n1. Дочекайтеся, доки хтось за ${RANGE.toInt()} бл. перед вами застосує силу. Його тілом потече світло.\n" +
            "2. Застосуйте Аналіз, поки це світло видно. Воно тримається ${Used.TICKS / TICKS_PER_SECOND} с.\n" +
            "3. З грудей того, хто застосував силу, у вашу вільну руку вихопиться світла нитка. Дивіться туди, де вона виходить з тіла, і вона намотуватиметься в клубок. Місце рухається: до руки, до очей чи до ніг, у кожної сили по-своєму. Ведіть погляд слідом.\n" +
            "4. Витягніть нитку до кінця за ${RUSH / TICKS_PER_SECOND} с, і сила ваша.\n" +
            "\nНитка провисла, отже ви дивитеся не туди: гляньте, куди вона веде. З неї лізуть волокна, отже час спливає. Порветься, то намотане лишиться вам, і наступного разу почнете з того самого місця.\n" +
            "\n▪ Зілля чи Характеристику в руці, а також скутого чи сплячого Потойбічного можна розбирати без поспіху\n" +
            "▪ Загиблий Потойбічний ще ${DeathTraces.CORPSE_TICKS / 60 / TICKS_PER_SECOND} хв лежить перед вами гіпсовим зліпком. Розітніть його й витягніть з органа силу, яка діяла сама, без застосування\n" +
            "▪ Після розбору супротивник слабший ${UNDONE / TICKS_PER_SECOND} с: б'є вас на чверть м'якше, гірше опирається, а Дедукція одразу має проти нього доказ. Заради цього варто розбирати й відомі сили, вони коротші\n" +
            "▪ Сила, набагато вища за вашу, дивиться на вас очима, а нитка темніє й тягне вас до себе. Дійдете до кінця, і втратите глузд. Щоб урятуватися, відверніться",
    )

    /** The current in a body, for one Polymath: [level] is its owner's Sequence. */
    private class Pile(val body: LivingEntity, val power: String, val level: Int, val until: Long)

    /** What is being taken apart now. [body]: whose power it is, if it has just been used. */
    private class Work(val power: String, val body: LivingEntity?, val fresh: Boolean, val gap: Int, var set: Int, val ticks: Int, val source: Library.Source?) {
        val all = (1 shl Trace.knots(power)) - 1
        val placed = ArrayDeque<Int>()
        var averted = false
        var last = -100
    }

    override fun cast(context: CastContext): AbilityOutcome {
        val caster = context.caster
        val now = context.scheduling.tick
        val eye = caster.eyePosition
        val pile = piles[caster.uuid].orEmpty().filter { it.until >= now && it.body.level() === caster.level() }
            .maxByOrNull { it.body.eyePosition.subtract(eye).normalize().dot(context.look) }
        if (pile == null && works[caster.uuid] != null) {
            context.scheduling.stop(caster.uuid, IDENTITY)
            return AbilityOutcome.failed("Ви відпустили течію")
        }
        val (work, from) = if (pile != null) {
            piles[caster.uuid]?.remove(pile)
            work(caster, context.sequence, pile.power, pile.body, true, pile.level, RUSH) to pile.body.eyePosition.add(0.0, 0.7, 0.0)
        } else calm(context) ?: return Sources.draw(context) ?: context.refused(Component.literal(unseen(caster)))
        if (work == null) return context.refused(Component.literal("Тут вам уже все зрозуміло"))

        val danger = work.gap >= ABOVE
        val pending = context.cast
        works[caster.uuid] = work
        fun threaten(reader: ServerPlayer) = SanityThreatPayload.over(reader, if (danger) PRICE * work.gap else 0, work.set.countOneBits().toFloat() / work.all.countOneBits())
        threaten(caster)
        /** The thread is seen by all who are near, and by whoever it is drawn from. */
        fun tell(reader: ServerPlayer, end: Traced.End?) {
            val body = work.body ?: return
            val near = (PlayerLookup.tracking(reader) + PlayerLookup.tracking(body) + listOfNotNull(body as? ServerPlayer)).distinct() - reader
            ModChannels.TOWER.sendTo(near, TowerPayload.Pulled(reader.id, body.id, work.power, work.set.countOneBits() / work.all.countOneBits().toFloat(), work.ticks, danger, end))
        }
        tell(caster, null)
        context.session {
            var end = Traced.End.KEPT
            try {
                owner?.let { Eyes.light(it, EyeGlow.TOWER) }
                for (tick in 1..Trace.OPEN + work.ticks + LATE) {
                    waitTicks(1)
                    val reader = owner ?: return@session
                    if (work.averted) { end = Traced.End.SHUT; return@session }
                    // The client says which knot the gaze has passed; it cannot pass them all at once, and what comes early waits.
                    if (tick >= Trace.OPEN && tick - work.last >= Trace.HOLD / 2) work.placed.removeFirstOrNull()?.let { piece ->
                        if (work.set and (1 shl piece) != 0) return@let
                        work.last = tick
                        work.set = work.set or (1 shl piece)
                        // The nearer the whole, the nearer the price.
                        if (danger) threaten(reader)
                        tell(reader, null)
                        if (!pending.isComplete) pending.complete()
                    }
                    if (work.set != work.all) continue
                    end = Traced.End.SOLVED
                    solve(reader, work)
                    return@session
                }
            } finally {
                val replaced = !isActive && works[ownerId] !== work
                owner?.let {
                    // What looked back is not to be come back to piece by piece.
                    if (end == Traced.End.KEPT && (Library.of(it)[work.power] ?: Degree.SEEN) < Degree.UNDERSTOOD) Library.keep(it, work.power, if (danger && work.set != work.all) 0 else work.set)
                    if (!replaced) {
                        works.remove(ownerId)
                        Eyes.dim(it)
                        if (danger) SanityThreatPayload.lift(it)
                        ModChannels.TOWER.sendTo(listOf(it), Traced(end))
                        tell(it, end)
                    }
                }
            }
        }
        ModChannels.TOWER.sendTo(listOf(caster), Trace(work.body?.id ?: NOBODY, work.power, from, work.set, work.ticks, danger, foreign(caster, work.power), knows(caster, work.power)))
        return AbilityOutcome.Awaiting()
    }

    /** Why there is nothing to take apart. */
    private fun unseen(caster: ServerPlayer): String {
        val last = justSeen(caster).firstOrNull() ?: return "Спершу хтось має застосувати силу у вас на очах"
        return if (AbilityServices.beyonders.of(caster.uuid)?.abilities.orEmpty().any { it.identity.id == last }) "Цю силу ви й так маєте" else "Світло вже згасло, дочекайтеся наступного разу"
    }

    private fun solve(reader: ServerPlayer, work: Work) {
        work.source?.let { Library.takenFrom(reader, work.power, it) }
        Library.learn(reader, mapOf(work.power to Degree.UNDERSTOOD))
        Library.keep(reader, work.power, 0)
        Library.behold(reader, work.power)
        privateSound(reader, reader.eyePosition, ModSounds.BRASS_TOLL, 0.8f, 1f)
        if (work.gap >= ABOVE) AbilityServices.beyonders.of(reader.uuid)?.increaseSanityLoss(PRICE * work.gap)
        AbilityServices.statePump.markDirty(reader.uuid)
        val body = work.body?.takeIf { work.fresh && it.isAlive && it.level() === reader.level() } ?: return
        tear(reader, body, work.power)
    }

    // ── What there is to take apart ─────────────────────────────────────────

    private fun work(caster: ServerPlayer, sequence: Sequence, power: String, body: LivingEntity?, fresh: Boolean, level: Int, ticks: Int, source: Library.Source? = null): Work {
        return Work(power, body, fresh, sequence.level - level, begun(caster, power), ticks, body?.let(Library::sourceFrom) ?: source)
    }

    /** What lies still: a thing in the hand or on the ground with a power's trace in it, or a body that cannot stir. `null` for the work: nothing in it is new. */
    private fun calm(context: CastContext): Pair<Work?, Vec3>? {
        val caster = context.caster
        fun new(powers: Collection<String>, fit: (String) -> Boolean = Imitation::copyable) = powers.filter { fit(it) && Library.seeks(caster, it) }.maxByOrNull { Notebook.levelOf(AbilityIdentity.of(it)) }
        fun off(stack: ItemStack, at: Vec3): Pair<Work?, Vec3>? {
            // A treatise is there to be read.
            if (stack.isEmpty || stack.has(ModComponents.TREATISE)) return null
            val answer = Nature.of(stack, context.level)
            if (answer.knowledge.isEmpty()) return null
            return new(answer.knowledge.keys)?.let { work(caster, context.sequence, it, null, false, answer.level ?: context.sequence.level, LEISURE) } to at
        }
        off(caster.mainHandItem, caster.eyePosition.add(context.look).add(0.0, -0.4, 0.0))?.let { return it }
        caster.level().getEntitiesOfClass(ItemEntity::class.java, caster.boundingBox.inflate(NEAR)) { caster.hasLineOfSight(it) }
            .map { it to it.boundingBox.center.subtract(caster.eyePosition) }
            .filter { (_, to) -> to.dot(context.look) > 0 && to.cross(context.look).length() < 0.5 }
            .minByOrNull { (_, to) -> to.cross(context.look).length() }
            ?.let { (thing, _) -> off(thing.item, thing.boundingBox.center) }?.let { return it }
        // The dead keep what they had in their organs; what they could do has left with the life.
        Remains.before(caster, context.look)?.let { body -> return new(body.passives, Imitation::wearable)?.let { work(caster, context.sequence, it, null, false, body.level, LEISURE, body.source) } to body.at }
        val body = context.targeting.lookingAt(NEAR) ?: return null
        if (!(Restraints.isRestrained(body) || body.isSleeping || body is Mob && body.isNoAi)) return null
        val answer = Nature.of(body, caster)
        val powers = answer.facts.filter { it.kind == Fact.Kind.POWER && it.id.isNotEmpty() }.map { it.id }
        val passives = Nature.passives(body)
        if (powers.isEmpty() && passives.isEmpty()) return null
        return (new(powers) ?: new(passives, Imitation::wearable))?.let { work(caster, context.sequence, it, body, false, answer.level ?: context.sequence.level, LEISURE) } to body.boundingBox.center
    }

    companion object {
        val IDENTITY: AbilityIdentity = AbilityIdentity.of("whitetower_analysis")

        private val piles = HashMap<UUID, MutableList<Pile>>()
        private val works = HashMap<UUID, Work>()
        /** Whom each has seen through, and till when. */
        private val seen = HashMap<UUID, HashMap<UUID, Long>>()
        /** What each has seen used of late, the last at the end, and till when it is fresh. */
        private val latest = HashMap<UUID, LinkedHashMap<String, Long>>()

        fun install() {
            Potency.edge = { caster, target -> (if (sawThrough(caster, target)) 1 else 0) - (if (sawThrough(target, caster)) 1 else 0) }
        }

        fun reset() {
            piles.clear()
            works.clear()
            seen.clear()
            latest.clear()
        }

        /** [power] has just been used by [body] before [reader]'s eyes. `false`: they are no Polymath, or it cannot be taken apart. */
        fun heap(reader: ServerPlayer, body: LivingEntity, power: String, level: Int): Boolean {
            val beyonder = AbilityServices.beyonders.of(reader.uuid) ?: return false
            if (beyonder.abilityBy(IDENTITY) == null || !Imitation.copyable(power)) return false
            val now = AbilityServices.scheduling.tick
            latest.getOrPut(reader.uuid, ::LinkedHashMap).let { it.remove(power); it[power] = now + REMEMBERED }
            if (beyonder.abilities.any { it.identity.id == power }) return false
            val all = piles.getOrPut(reader.uuid) { mutableListOf() }
            all.removeAll { it.until < now || it.body === body }
            all += Pile(body, power, level, now + Used.TICKS + LATE)
            ModChannels.TOWER.sendTo(listOf(reader), Used(body.id, power, foreign(reader, power), knows(reader, power)))
            privateSound(reader, body.eyePosition, ModSounds.PLASTER_CRACK, 0.35f, 1.5f)
            return true
        }

        /** What has just been used before [reader]'s eyes, the last first. */
        fun justSeen(reader: ServerPlayer): List<String> = latest[reader.uuid].orEmpty().filterValues { it >= AbilityServices.scheduling.tick }.keys.reversed()

        /** The client: the gaze has passed the knot [piece], or has left what looked back. */
        fun place(reader: ServerPlayer, piece: Int) {
            val work = works[reader.uuid] ?: return
            if (piece == TowerChoicePayload.AVERTED) work.averted = work.gap >= ABOVE
            else if (piece in 0 until Trace.knots(work.power) && work.placed.size < 8) work.placed += piece
        }

        /** The knots passed by now, as bits; `null`: nothing is being followed. */
        fun setBy(reader: ServerPlayer): Int? = works[reader.uuid]?.set

        /** [reader], whoever it is, has followed the current of [power] in [body] to its end: it is rent, and everybody sees it. */
        fun tear(reader: LivingEntity, body: LivingEntity, power: String, ticks: Int = UNDONE) {
            seen.getOrPut(reader.uuid, ::HashMap)[body.uuid] = AbilityServices.scheduling.tick + ticks
            ModChannels.TOWER.sendTo((PlayerLookup.tracking(body) + listOfNotNull(reader as? ServerPlayer, body as? ServerPlayer)).distinct(), TowerPayload.Undone(body.id, power, ticks))
        }

        fun sawThrough(reader: UUID, body: UUID): Boolean = (seen[reader]?.get(body) ?: return false) > AbilityServices.scheduling.tick

        /** What share of a power of [caster]'s reaches [body], who may have seen through them. */
        fun reaches(body: LivingEntity, caster: UUID): Double = if (sawThrough(body.uuid, caster)) SOFTER else 1.0

        /** How many powers of the same pathway are understood already. */
        private fun kin(reader: ServerPlayer, power: String): Int {
            val pathway = Imitation.pathwayOf(power) ?: return 0
            return Library.of(reader).count { (other, degree) -> degree >= Degree.UNDERSTOOD && other != power && Imitation.pathwayOf(other) === pathway }
        }

        /** Which knots are passed before [reader] begins, as bits. */
        private fun begun(reader: ServerPlayer, power: String): Int {
            val count = Trace.knots(power)
            // What is known already is only to be recognised.
            val given = when (Library.of(reader)[power] ?: Degree.SEEN) {
                Degree.MASTERED -> count - 1
                Degree.UNDERSTOOD -> count - 2
                Degree.SEEN -> when (kin(reader, power)) { 0 -> 0; in 1..2 -> 1; else -> 2 }
            }
            // From the heart on, without a gap, however it was kept.
            return (1 shl maxOf(given, Library.pieces(reader, power).countOneBits()).coerceAtMost(count - 1)) - 1
        }

        private fun knows(reader: ServerPlayer, power: String) = (Library.of(reader)[power] ?: Degree.SEEN) >= Degree.UNDERSTOOD

        private fun foreign(reader: ServerPlayer, power: String) = kin(reader, power) == 0

        const val RANGE = 30.0
        /** Time enough in the middle of a fight, and time enough for anybody. */
        const val RUSH = 10 * TICKS_PER_SECOND
        const val LEISURE = 40 * TICKS_PER_SECOND
        const val UNDONE = 30 * TICKS_PER_SECOND
        private const val SOFTER = 0.75
        private const val NEAR = 6.0
        /** The client sees it later than it was sent, and its answer comes later still. */
        private const val LATE = 6
        private const val REMEMBERED = 10 * TICKS_PER_SECOND
        private const val ABOVE = 2
        private const val PRICE = 4
        private const val NOBODY = -1
    }
}
