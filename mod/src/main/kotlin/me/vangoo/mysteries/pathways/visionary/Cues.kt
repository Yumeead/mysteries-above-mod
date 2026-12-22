package me.vangoo.mysteries.pathways.visionary

import me.vangoo.domain.PathwayBranding
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.mysteries.ability.context.Subscription
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.effect.ward
import me.vangoo.mysteries.event.GameEvent
import me.vangoo.mysteries.event.IncomingDamage
import me.vangoo.mysteries.event.MobTargeting
import me.vangoo.mysteries.event.SanityBreak
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import me.vangoo.mysteries.schedule.TaskHandle
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentSyncPredicate
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.server.level.ServerLevel
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.player.Player
import java.util.UUID

/**
 * The Psychiatrist's cues (Visionary plan, §6.9): a thought planted in a mind beforehand, which lies there up to
 * [WAIT_TICKS] until its moment comes, and is then spent.
 *
 * | cue | its moment | what it does |
 * |---|---|---|
 * | [Cue.NO_PAIN] | a blow of [STRONG] or more | for [NUMB_TICKS] half of every blow is put off, and the body no longer feels how much of it is left ([NUMB]); then it all comes due, a little each second |
 * | [Cue.STEADY] | a blow at the mind, or a sanity break | that one shatters against it |
 * | [Cue.KIN] | the body means its planter harm | a mob never takes the planter for prey while it holds; a player's first blow slips |
 *
 * A mind holds one cue ([Psyche.Mark.CUE]), a planter keeps [MOST] of them: a fourth lets the oldest go. When one is spent
 * the planter hears a heartbeat from that side. Appeasement takes it out, unspent.
 *
 * The subscriptions belong to the body, not to the planter's ability: the planter may die or leave meanwhile, and the
 * thought stays where it was put.
 */
object Cues {

    enum class Cue { NO_PAIN, STEADY, KIN }

    private class Planted(val body: LivingEntity, val cue: Cue, val by: UUID) {
        val watches = mutableListOf<Subscription>()
        var numb = false
        var owed = 0f
    }

    /** By body, oldest first. */
    private val planted = LinkedHashMap<UUID, Planted>()

    /** A debt being paid is not a blow: it is neither put off again nor added to what is owed. */
    private var paying = false

    /** On a body that does not feel its wounds. Synced to it alone: its own health is what its client hides. */
    val NUMB: AttachmentType<Boolean> by lazy {
        AttachmentRegistry.create(modId("mind_numb")) { it.syncWith(ByteBufCodecs.BOOL, AttachmentSyncPredicate.targetOnly()) }
    }

    fun install() {
        NUMB
        // What got through armour is the half that was let through, so the half put off is as much again.
        ServerLivingEntityEvents.AFTER_DAMAGE.register { body, _, _, taken, _ ->
            planted[body.uuid]?.takeIf { it.numb && !paying }?.let { it.owed += taken }
        }
    }

    /** Plants [cue] in [body]'s mind for [by], in place of whatever was planted there. */
    fun plant(body: LivingEntity, cue: Cue, by: UUID) {
        val mine = planted.values.filter { it.by == by && it.body !== body }
        if (mine.size >= MOST) Psyche.remove(mine.first().body, Psyche.Mark.CUE)

        val entry = Planted(body, cue, by)
        Psyche.mark(body, Psyche.Mark.CUE, WAIT_TICKS, by) { end(entry) }
        planted[body.uuid] = entry
        when (cue) {
            Cue.NO_PAIN -> watch<IncomingDamage>(entry) { if (it.victim === body && !paying) numb(entry, it) }
            Cue.STEADY -> watch<SanityBreak>(entry) { if (it.beyonder === body && steadied(body)) it.cancel() }
            Cue.KIN -> {
                if ((body as? Mob)?.target?.uuid == by) body.target = null
                watch<MobTargeting>(entry) { if (it.mob === body && it.target.uuid == by) it.deny() }
                watch<IncomingDamage>(entry) { kin(entry, it) }
            }
        }
    }

    /** What is planted in [body], if anything. */
    fun of(body: LivingEntity): Cue? = planted[body.uuid]?.takeIf { it.body === body }?.cue

    /** Whether a blow at [body]'s mind shatters against [Cue.STEADY]. It is spent on it. */
    fun steadied(body: LivingEntity): Boolean {
        val entry = planted[body.uuid]?.takeIf { it.body === body && it.cue == Cue.STEADY } ?: return false
        ward(body, PathwayBranding.liquidOf(Visionary.NAME))
        spend(entry)
        return true
    }

    private fun numb(entry: Planted, damage: IncomingDamage) {
        if (!entry.numb) {
            if (damage.amount < STRONG) return
            entry.numb = true
            entry.body.setAttached(NUMB, true)
            tell(entry)
            AbilityServices.scheduler.after(NUMB_TICKS) {
                if (planted[entry.body.uuid] === entry) Psyche.remove(entry.body, Psyche.Mark.CUE)
            }
        }
        damage.scale(PUT_OFF)
    }

    private fun kin(entry: Planted, damage: IncomingDamage) {
        val body = entry.body
        when {
            damage.attacker === body && damage.victim.uuid == entry.by -> {
                damage.cancel()
                if (body !is Player) return
                body.level().playSound(null, body.x, body.y, body.z, SoundEvents.PLAYER_ATTACK_NODAMAGE, SoundSource.PLAYERS, 1f, 0.7f)
                spend(entry)
            }
            // Struck first: kin do not do that.
            damage.attacker?.uuid == entry.by && damage.victim === body -> Psyche.remove(body, Psyche.Mark.CUE)
        }
    }

    private fun spend(entry: Planted) {
        tell(entry)
        Psyche.remove(entry.body, Psyche.Mark.CUE)
    }

    /** A heartbeat from the side the body is on, near enough to be heard however far off that is. */
    private fun tell(entry: Planted) {
        val planter = AbilityServices.playerOf(entry.by) ?: return
        val away = entry.body.eyePosition.subtract(planter.eyePosition)
        val near = if (entry.body.level() !== planter.level()) away.scale(0.0) else away.normalize().scale(minOf(away.length(), EARSHOT))
        privateSound(planter, planter.eyePosition.add(near), ModSounds.MIND_PULSE, 1f, 0.9f)
    }

    /** The cue is gone from the mind, however it went. */
    private fun end(entry: Planted) {
        entry.watches.forEach { it.cancel() }
        planted.remove(entry.body.uuid, entry)
        if (!entry.numb) return
        entry.body.removeAttached(NUMB)
        if (entry.owed > 0f) pay(entry.body, entry.owed)
    }

    /** What was put off comes due over [DUE_BEATS] seconds. ponytail: leaving the world drops the debt; keep it on the body if that is abused. */
    private fun pay(body: LivingEntity, owed: Float) {
        val share = maxOf(owed / DUE_BEATS, 1f)
        var left = owed
        var beat: TaskHandle? = null
        beat = AbilityServices.scheduler.every(TICKS_PER_SECOND) {
            val level = body.level() as? ServerLevel
            if (level == null || !body.isAlive || body.isRemoved || left <= 0f) {
                beat?.cancel()
                return@every
            }
            paying = true
            try {
                body.hurtServer(level, level.damageSources().magic(), minOf(share, left))
            } finally {
                paying = false
            }
            left -= share
        }
    }

    private inline fun <reified E : GameEvent> watch(entry: Planted, noinline handler: (E) -> Unit) {
        entry.watches += AbilityServices.events.subscribe(entry.body.uuid, IDENTITY, E::class, WAIT_TICKS, handler)
    }

    private val IDENTITY = AbilityIdentity.of("visionary_psychic_cue")

    const val WAIT_TICKS = 10 * 60 * TICKS_PER_SECOND
    const val NUMB_TICKS = 20 * TICKS_PER_SECOND
    const val MOST = 3
    private const val STRONG = 4f
    private const val PUT_OFF = 0.5
    private const val DUE_BEATS = 10
    private const val EARSHOT = 4.0
}
