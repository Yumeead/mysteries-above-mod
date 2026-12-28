package me.vangoo.mysteries.pathways.whitetower.abilities

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.Numbness
import me.vangoo.mysteries.ability.Potency
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.context.on
import me.vangoo.mysteries.ability.session
import me.vangoo.mysteries.creature.Creatures
import me.vangoo.mysteries.effect.EyeGlow
import me.vangoo.mysteries.effect.Eyes
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.event.AbilityCast
import me.vangoo.mysteries.event.CreatureCast
import me.vangoo.mysteries.event.IncomingDamage
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.TowerPayload.Clue
import me.vangoo.mysteries.pathways.whitetower.Library
import me.vangoo.mysteries.pathways.whitetower.Weakness
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.Vec3
import java.util.EnumMap
import java.util.UUID

/**
 * White Tower, Seq. 8 (Student): **Deduction** (plan, §7.3).
 *
 * A Student does not strike harder, they strike where it will tell. Whatever the one they watch does gives away the part it
 * was done with; three such clues make a conclusion, and the conclusion is one weak place, for one blow.
 *
 * | what it does | clue | what a blow there takes |
 * |---|---|---|
 * | strikes, shoots, uses a power | the hand | the hands, for [HANDS] ticks: no blow, no thing used |
 * | runs, jumps | the knee | the legs, for [LEGS] ticks: neither run nor jump |
 * | shows its back | the back | twice the hurt |
 * | is wounded | the head | a moment of the whole body, and whatever it was preparing |
 *
 * A clue is there for three seconds and has to be looked at. Of whom one has read, or recognised in a Reconstruction, one
 * clue is known before they stir. Only the Student sees the clues; the crack is seen by all, and so are the eyes.
 */
class Deduction : ActiveAbility(IDENTITY) {

    override val displayName: Component = Component.literal("Дедукція")

    override val spiritualityCost: Int = 100

    override fun cooldownSeconds(sequence: Sequence): Int = 30

    override fun description(sequence: Sequence): Component = Component.literal(
        "Кожен рух видає вам супротивника. Зберіть поглядом три докази, і ви знатимете, куди вдарити один раз. Уражене місце біліє й не слухається.\n" +
            "▪ Б'є, стріляє чи застосовує силу: рука. Удар по ній відбирає руки на ${HANDS / TICKS_PER_SECOND} с\n" +
            "▪ Біжить чи стрибає: коліно. Удар забирає біг і стрибок на ${LEGS / TICKS_PER_SECOND} с\n" +
            "▪ Повертається спиною: спина. Удар ззаду завдає подвійної шкоди\n" +
            "▪ Отримує рану: голова. Удар приголомшує на ${STUN / TICKS_PER_SECOND} с й обриває те, до чого готувалися\n" +
            "▪ Слабке місце тримається ${WEAK / TICKS_PER_SECOND} с, стежите за ціллю $SECONDS с, до ${RANGE.toInt()} бл.\n" +
            "▪ Один доказ готовий одразу, якщо ви вже читали таку істоту або впізнали цю людину в Реконструкції, чи щойно розібрали її силу",
    )

    override fun contestedTarget(context: CastContext): LivingEntity? = context.targeting.lookingAt(RANGE)

    private class Live(var until: Long) { var held = 0 }

    /** One under study: the clues there are now, those already caught (`null`: known beforehand), and the place they have led to. */
    private class Study(val body: LivingEntity) {
        val live = EnumMap<Weakness, Live>(Weakness::class.java)
        val rests = EnumMap<Weakness, Long>(Weakness::class.java)
        val caught = ArrayList<Weakness?>()
        var weak: Weakness? = null
        var weakUntil = 0L
        var struck = false
        // As it was a tick ago: a clue is in the change.
        var swinging = body.swinging
        var using = body.isUsingItem
        var hurt = body.hurtTime
        var ground = body.onGround()
        var at: Vec3 = body.position()
    }

    override fun cast(context: CastContext): AbilityOutcome {
        val body = context.targeting.lookingAt(RANGE) ?: return AbilityOutcome.failed("Нема за ким стежити")
        val study = Study(body)
        val casterId = context.caster.uuid
        val knows = if (body is Player) CrimeReconstruction.knows(context.caster, body.uuid) else Library.hasRead(context.caster, body)
        // Whose power has been taken apart is known through it.
        if (knows || Analysis.sawThrough(casterId, body.uuid)) study.caught += null

        val blow = context.events.on<IncomingDamage>(durationTicks = SECONDS * TICKS_PER_SECOND) { damage ->
            if (damage.victim === body && damage.attacker?.uuid == casterId) strike(study, damage, context.scheduling.tick)
        }
        val power = context.events.on<AbilityCast>(durationTicks = SECONDS * TICKS_PER_SECOND) { if (it.caster === body) study.struck = true }
        val skill = context.events.on<CreatureCast>(durationTicks = SECONDS * TICKS_PER_SECOND) { if (it.caster === body) study.struck = true }

        context.session {
            studies[ownerId] = study
            try {
                owner?.let { Eyes.light(it, EyeGlow.TOWER) }
                for (n in 0 until SECONDS * TICKS_PER_SECOND) {
                    waitTicks(1)
                    val student = owner ?: return@session
                    if (!body.isAlive || body.isRemoved || body.level() !== student.level() || body.distanceTo(student) > LOST) return@session
                    val now = context.scheduling.tick
                    if (study.weak != null && now >= study.weakUntil) over(student, study)
                    betray(student, study, now)
                    watch(student, study, now)
                }
            } finally {
                blow.cancel()
                power.cancel()
                skill.cancel()
                // Taken up again, the new study is already under way when this one ends.
                val next = if (studies.remove(ownerId, study)) null else studies[ownerId]
                owner?.let {
                    if (next == null) Eyes.dim(it)
                    if (next?.body !== body) tell(it, body, null, Clue.Stage.OVER)
                }
            }
        }
        tell(context.caster, body, null, Clue.Stage.STUDIED, study.caught.size)
        privateSound(context.caster, context.caster.eyePosition, ModSounds.PAGE_RUSTLE, 0.6f, 0.8f)
        return AbilityOutcome.Done()
    }

    /** What it does now that says something of it. */
    private fun betray(student: ServerPlayer, study: Study, now: Long) {
        val body = study.body
        val step = body.position().subtract(study.at).horizontalDistance()
        val turn = Vec3.directionFromRotation(0f, body.yBodyRot)
        val away = turn.dot(student.position().subtract(body.position()).multiply(1.0, 0.0, 1.0).normalize()) < -0.3
        val said = mapOf(
            Weakness.HAND to (body.swinging && !study.swinging || body.isUsingItem && !study.using || study.struck),
            Weakness.KNEE to (if (body is Player) body.isSprinting else step > RUN || study.ground && !body.onGround() && body.y > study.at.y + 0.1),
            Weakness.BACK to away,
            Weakness.HEAD to (body.hurtTime > study.hurt),
        )
        study.swinging = body.swinging
        study.using = body.isUsingItem
        study.hurt = body.hurtTime
        study.ground = body.onGround()
        study.at = body.position()
        study.struck = false
        if (study.weak != null) return
        for ((part, shown) in said) {
            if (!shown || part in study.live || now < (study.rests[part] ?: 0)) continue
            study.live[part] = Live(now + CLUE)
            tell(student, body, part, Clue.Stage.SHOWN)
        }
    }

    /** The clues the gaze is on; the third one is the conclusion. */
    private fun watch(student: ServerPlayer, study: Study, now: Long) {
        val body = study.body
        val eye = student.eyePosition
        val sees = student.hasLineOfSight(body)
        for ((part, clue) in study.live.toList()) {
            val spot = part.spot(body)
            if (sees && Weakness.off(eye, student.getViewVector(1f), spot) < Weakness.zone(body, spot.distanceTo(eye))) clue.held++
            if (clue.held < HOLD && now < clue.until) continue
            study.live.remove(part)
            study.rests[part] = now + REST
            if (clue.held < HOLD) {
                tell(student, body, part, Clue.Stage.FADED)
                continue
            }
            study.caught += part
            tell(student, body, part, Clue.Stage.CAUGHT, study.caught.size - 1)
            privateSound(student, spot, ModSounds.PIECE_CLICK, 0.8f, 0.9f + 0.15f * study.caught.size)
            if (study.caught.size >= CLUES) return conclude(student, study, now)
        }
    }

    private fun conclude(student: ServerPlayer, study: Study, now: Long) {
        val real = study.caught.filterNotNull()
        // Said twice, it is that; said once each, the latest word is the freshest.
        val weak = real.groupingBy { it }.eachCount().let { counts -> real.last { counts[it] == counts.values.max() } }
        study.weak = weak
        study.weakUntil = now + WEAK
        study.live.keys.toList().forEach { study.rests[it] = now + REST }
        study.live.clear()
        tell(student, study.body, weak, Clue.Stage.WEAK)
        privateSound(student, student.eyePosition, ModSounds.BRASS_TOLL, 0.6f, 1.1f)
    }

    private fun over(student: ServerPlayer, study: Study) {
        study.weak?.let { tell(student, study.body, it, Clue.Stage.FADED) }
        study.weak = null
        study.caught.clear()
    }

    /** A blow of the Student's: at the weak place it breaks it, anywhere else it is only a blow. */
    private fun strike(study: Study, damage: IncomingDamage, now: Long) {
        val part = study.weak ?: return
        val student = damage.attacker as? ServerPlayer ?: return
        val body = study.body
        if (now >= study.weakUntil || !reaches(part, body, student, damage)) return
        study.weak = null
        study.caught.clear()
        if (part == Weakness.BACK) damage.scale(2.0)
        val lasts = crack(part, body)
        // Nothing new is said while this lasts: the wound of this very blow would speak over what it has done.
        Weakness.entries.forEach { study.rests[it] = now + maxOf(lasts, REST) }
    }

    private fun reaches(part: Weakness, body: LivingEntity, student: ServerPlayer, damage: IncomingDamage): Boolean {
        val spot = part.spot(body)
        val by = damage.directCause
        val from = if (by == null || by === student) student.eyePosition else by.position()
        // Through the chest is not in the back.
        if (part == Weakness.BACK && Vec3.directionFromRotation(0f, body.yBodyRot).dot(from.subtract(body.position())) > 0) return false
        val zone = Weakness.zone(body, spot.distanceTo(from)) * LENIENT
        if (by == null || by === student) return Weakness.off(student.eyePosition, student.getViewVector(1f), spot) < zone
        val way = by.deltaMovement
        return way.lengthSqr() > 1e-4 && way.normalize().let { spot.subtract(from.subtract(way)).cross(it).length() } < zone
    }

    private fun tell(student: ServerPlayer, body: LivingEntity, part: Weakness?, stage: Clue.Stage, count: Int = 0) =
        ModChannels.TOWER.sendTo(listOf(student), Clue(body.id, part ?: Weakness.HEAD, stage, count))

    companion object {
        val IDENTITY: AbilityIdentity = AbilityIdentity.of("whitetower_deduction")

        private val studies = HashMap<UUID, Study>()

        /** The weak place [student] has worked out by now, if any. */
        fun weakIn(student: ServerPlayer): Weakness? = studies[student.uuid]?.weak
        fun caughtBy(student: ServerPlayer): Int = studies[student.uuid]?.caught?.size ?: 0

        fun reset() = studies.clear()

        /** The weak [part] of [body] has been struck and does not obey for the ticks returned. A blow in the back is all in its weight, and that is the striker's. */
        fun crack(part: Weakness, body: LivingEntity): Int {
            val lasts = when (part) { Weakness.HAND -> HANDS; Weakness.KNEE -> LEGS; Weakness.BACK -> BOW; Weakness.HEAD -> STUN }
            when (part) {
                Weakness.HAND -> Numbness.strike(body, Numbness.Limb.HANDS, HANDS)
                Weakness.KNEE -> Numbness.strike(body, Numbness.Limb.LEGS, LEGS)
                Weakness.BACK -> {}
                Weakness.HEAD -> {
                    Restraints.hold(body, STUN)
                    body.stopUsingItem()
                    Creatures.mindOf(body)?.interrupt()
                }
            }
            val spot = part.spot(body)
            ModChannels.TOWER.sendTo((PlayerLookup.tracking(body) + listOfNotNull(body as? ServerPlayer)).distinct(), Clue(body.id, part, Clue.Stage.CRACKED, Potency.ticks(lasts, body)))
            body.level().playSound(null, spot.x, spot.y, spot.z, ModSounds.PLASTER_CRACK, SoundSource.PLAYERS, 1f, 1f)
            return lasts
        }

        const val CLUES = 3
        const val CLUE = 60
        const val WEAK = 5 * TICKS_PER_SECOND
        /** A third of a second of the eyes on it. */
        const val HOLD = 6
        private const val SECONDS = 20
        private const val RANGE = 16.0
        private const val LOST = 28.0
        private const val REST = 24
        private const val RUN = 0.1
        private const val HANDS = 2 * TICKS_PER_SECOND
        private const val LEGS = 3 * TICKS_PER_SECOND
        private const val STUN = TICKS_PER_SECOND
        /** How long a back that was struck stays bent: only a look, the blow itself has done its work. */
        private const val BOW = 14
        private const val LENIENT = 1.3
    }
}
