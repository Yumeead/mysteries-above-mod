package me.vangoo.mysteries.pathways.common.rite

import me.vangoo.domain.rituals.Rite
import me.vangoo.domain.rituals.RiteBook
import me.vangoo.domain.rituals.RiteDomain
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.PendingCast
import me.vangoo.mysteries.ability.SessionScope
import me.vangoo.mysteries.ability.context.Fizzle
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.pathways.common.soul.Soul
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.RitePayload
import me.vangoo.mysteries.net.payload.RitePayload.Frame
import me.vangoo.mysteries.net.payload.RitePayload.Stage
import me.vangoo.mysteries.pathways.common.Altar
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import net.minecraft.util.Mth
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.phys.Vec3
import java.util.UUID
import kotlin.math.abs
import kotlin.math.acos

/**
 * One rite from the wall to the farewell (White Tower plan, §5.1), beaten once a tick inside the caster's session.
 *
 * | stage | what one does |
 * |---|---|
 * | [Stage.WALL] | turns right round with the blade, slowly: the film follows it |
 * | [Stage.CANDLES] | looks at each wick: the "god" from left to right, then oneself |
 * | [Stage.PRAYER] | stands still; the offering burns, and the price is paid here |
 * | [Stage.ANSWER] | is answered |
 * | [Stage.FAREWELL] | looks the other way round: the flames go out, and the wall falls |
 *
 * Until the prayer it is free to give up. After, what was laid down is gone; and whoever was called does not forget the one
 * who called and did not take leave ([Hauntings]).
 */
internal class Ceremony(
    val owner: UUID,
    val sequence: Sequence,
    val tower: Boolean,
    val level: ServerLevel,
    val centre: Vec3,
    val rite: Rite,
    val domain: RiteDomain?,
    val wicks: List<Altar.Wick>,
    val laid: List<ItemEntity>,
    val altar: Vec3,
    yaw: Float,
    /** The caster as clients know them. */
    private val body: Int,
    private val pending: PendingCast,
) {
    val id: Int = nextId++
    val master: Boolean = RiteBook.master(sequence.level, tower)
    val expert: Boolean = RiteBook.expert(sequence.level, tower)
    val scheduling = AbilityServices.scheduling

    var stage: Stage = Stage.WALL
        private set
    /** What burned: it is shown rising, and the effects read it. */
    var offering: List<ItemStack> = emptyList()
    /** Laid on the altar and to be given back: it only hangs over it. */
    var thing: ItemEntity? = null
    /** Leave the wall standing when all is done: it goes on by itself. */
    var keepWall: Boolean = false
    var answerTicks: Int = ANSWER

    private val from = Mth.wrapDegrees(yaw) * Mth.DEG_TO_RAD
    private var lastYaw = yaw
    private var swept = 0f
    private val heat = FloatArray(wicks.size)
    private var next = 0
    private var wrong = 0
    private var progress = 0f
    private var age = 0
    private var idle = 0
    private var stood: Vec3? = null
    /** Ticks a blow is still felt; one taken before the rite began is none of its business. */
    private var hurt = Int.MAX_VALUE
    private var asideFrom: Stage? = null
    private var asideTicks = 0
    private val pace = if (master) 2f else 1f
    private val words = Prayers.of(rite, domain)
    /** How long one stands still, in ticks: as long as it takes to read the words, for a master as well. */
    private val prayer = words.string.length / (LETTERS * Frame.WRITTEN)

    /** Whoever listens is a being, or it is one's own strength, or the power in the thing. */
    private val listener: Boolean get() = wicks.size == RiteBook.DEITY

    suspend fun run(scope: SessionScope) {
        wicks.forEach { it.set(level, false) }
        try {
            while (true) {
                val player = scope.owner ?: return
                if (player.level() !== level || !beat(player)) return
                scope.waitTicks(1)
            }
        } finally {
            close(torn = !done)
        }
    }

    private var done = false
    private var haunted = false

    private fun close(torn: Boolean) {
        thing?.let { if (it.isAlive) { it.isNoGravity = false; it.setDefaultPickUpDelay() } }
        // Whoever had to be left without a farewell keeps their candles burning.
        if (!haunted) wicks.forEach { it.set(level, false) }
        if (!keepWall) tell(RitePayload.Gone(id, torn))
        if (torn) sound(centre, ModSounds.RITE_TEAR, 1f, 1f)
    }

    /** `false`: the rite is over, one way or another. */
    private fun beat(player: ServerPlayer): Boolean {
        age++
        val torn = torn(player)
        if (torn != null) {
            tear(player, torn)
            return false
        }
        val goes = when (stage) {
            Stage.WALL -> wall(player)
            Stage.CANDLES -> candles(player)
            Stage.PRAYER -> prayer(player)
            Stage.ANSWER -> answer()
            Stage.FAREWELL -> farewell(player)
            Stage.ASIDE -> ++asideTicks < ASIDE_TICKS || run { tear(player, "Відкладений обряд розпався"); false }
            else -> false
        }
        if (goes && age % (if (stage == Stage.ASIDE) Frame.SELDOM else Frame.EVERY) == 0) tell(frame())
        return goes
    }

    /** Why it cannot go on; `null`: it can. */
    private fun torn(player: ServerPlayer): String? {
        val struck = player.hurtTime > hurt
        hurt = player.hurtTime
        if (wicks.any { !it.stands(level) }) return "Свічку забрано з вівтаря"
        // Nobody else may touch the flames either: a draught, a hand, a bucket of water.
        if (stage != Stage.WALL && wicks.indices.any { alight(it) && !wicks[it].isLit(level) }) return "Свічка згасла"
        if (stage == Stage.ASIDE) return null
        if (player.position().distanceToSqr(centre) > STRAY * STRAY) return "Ви вийшли за стіну"
        if (struck) return "Удар обірвав обряд"
        if (Soul.isShaken(player.uuid, Soul.Layer.ASTRAL)) return "Удар по душі обірвав обряд"
        return null
    }

    private fun alight(index: Int): Boolean = when (asideFrom ?: stage) {
        Stage.WALL -> false
        Stage.CANDLES -> index < next
        Stage.FAREWELL -> index < wicks.size - next
        else -> true
    }

    private fun tear(player: ServerPlayer, why: String) {
        AbilityServices.messaging.hint(player, Component.literal(why), Fizzle.SPARK)
        when (asideFrom ?: stage) {
            Stage.PRAYER -> backlash(player)
            Stage.ANSWER, Stage.FAREWELL -> if (listener) {
                haunted = true
                Hauntings.begin(level, wicks, altar, owner)
            }
            else -> Unit
        }
    }

    /** What answers a prayer broken off: nothing when it was to oneself, the thing's own power, or somebody's displeasure. */
    private fun backlash(player: ServerPlayer) {
        when (wicks.size) {
            2 -> {
                level.sendParticles(ParticleTypes.CRIT, altar.x, altar.y + 0.6, altar.z, 24, 0.2, 0.2, 0.2, 0.5)
                player.hurtServer(level, level.damageSources().magic(), BURST)
            }
            RiteBook.DEITY -> {
                player.addEffect(MobEffectInstance(MobEffects.UNLUCK, BAD_LUCK_TICKS, 1, false, true, true))
                AbilityServices.beyonders.of(owner)?.increaseSanityLoss(DISPLEASURE)
                AbilityServices.statePump.markDirty(owner)
            }
        }
    }

    // ── The wall ────────────────────────────────────────────────────────────

    private fun wall(player: ServerPlayer): Boolean {
        val turn = Mth.wrapDegrees(player.yRot - lastYaw)
        lastYaw = player.yRot
        if (Blades.held(player)) swept += turn.coerceIn(-TURN * pace, TURN * pace)
        idle = if (abs(turn) > 0.5f) 0 else idle + 1
        if (idle > PATIENCE) {
            tear(player, "Стіну не замкнено")
            return false
        }
        progress = (abs(swept) / ROUND).coerceIn(0f, 1f)
        if (progress >= 1f) {
            swept = if (swept < 0) -360f else 360f
            sound(centre, ModSounds.RITE_WALL, 1f, 1f)
            turnTo(Stage.CANDLES)
        }
        return true
    }

    // ── The candles ─────────────────────────────────────────────────────────

    private fun candles(player: ServerPlayer): Boolean {
        val seen = gazed(player)
        for (i in next until wicks.size) if (i != seen || i != next) heat[i] = (heat[i] - 0.05f).coerceAtLeast(0f)
        if (seen == next) {
            wrong = 0
            idle = 0
            heat[next] += pace / DWELL
            if (heat[next] >= 1f) {
                heat[next] = 1f
                wicks[next].set(level, true)
                sound(wicks[next].at, ModSounds.RITE_WICK, 0.9f, 0.9f + next * 0.12f)
                next++
            }
        } else if (seen > next) {
            // The wrong one: it smokes first, and if one insists, everything has to be begun again.
            wrong++
            if (wrong % 6 == 0) smoke(wicks[seen].at)
            if (wrong >= INSISTED) {
                wrong = 0
                next = 0
                heat.fill(0f)
                wicks.forEach { if (it.isLit(level)) smoke(it.at); it.set(level, false) }
                sound(altar, ModSounds.RITE_SNUFF, 1f, 0.7f)
            }
        }
        if (++idle > PATIENCE * 2) {
            tear(player, "Свічки не запалено")
            return false
        }
        progress = next.toFloat() / wicks.size
        if (next == wicks.size) turnTo(Stage.PRAYER)
        return true
    }

    private fun smoke(at: Vec3) = level.sendParticles(ParticleTypes.SMOKE, at.x, at.y + 0.1, at.z, 3, 0.03, 0.05, 0.03, 0.005)

    /** The candle looked at; −1 for none. What is nearer to the eye forgives more. */
    private fun gazed(player: ServerPlayer): Int {
        val eye = player.eyePosition
        val look = player.lookAngle
        return wicks.indices.map { i ->
            val to = wicks[i].at.subtract(0.0, 0.15, 0.0).subtract(eye)
            i to acos(to.normalize().dot(look).coerceIn(-1.0, 1.0)) / (GAZE + 0.25 / to.length())
        }.filter { it.second <= 1.0 }.minByOrNull { it.second }?.first ?: -1
    }

    // ── The prayer ──────────────────────────────────────────────────────────

    private fun prayer(player: ServerPlayer): Boolean {
        if (progress == 0f) {
            // The offering may have been taken away while the candles were being lit.
            if (laid.any { !it.isAlive }) {
                AbilityServices.messaging.hint(player, Component.literal("Приношення зникло"), Fizzle.SPARK)
                return false
            }
            pending.complete()
            RiteEffects.offer(this, player)
            // Blood given of one's own will is no blow.
            hurt = player.hurtTime
            sound(altar, ModSounds.RITE_PRAYER, 1f, 1f)
        }
        thing?.let(::hang)
        val moved = stood?.let { it.distanceToSqr(player.position()) > STILL } ?: false
        stood = player.position()
        if (!moved || progress == 0f) progress += 1 / prayer
        if (progress >= 1f) {
            turnTo(Stage.ANSWER)
            RiteEffects.answer(this, player)
        }
        return true
    }

    /** The thing rises over the altar and hangs there; nobody can take it out of the rite. */
    private fun hang(thing: ItemEntity) {
        if (!thing.isAlive) return
        thing.isNoGravity = true
        thing.setPickUpDelay(20)
        thing.deltaMovement = Vec3(altar.x, altar.y + 1.05, altar.z).subtract(thing.position()).scale(0.12)
        thing.hurtMarked = true
    }

    private fun answer(): Boolean {
        thing?.let(::hang)
        progress += 1f / answerTicks
        if (progress >= 1f) turnTo(Stage.FAREWELL)
        return true
    }

    // ── The farewell ────────────────────────────────────────────────────────

    private fun farewell(player: ServerPlayer): Boolean {
        thing?.let { if (it.isNoGravity) { it.isNoGravity = false; it.setPickUpDelay(0) } }
        // Back the way one came: oneself first, then the "god" from right to left.
        val index = wicks.size - 1 - next
        val seen = gazed(player)
        for (i in 0 until index) heat[i] = 0f
        heat[index] = if (seen == index) heat[index] + pace / DWELL else (heat[index] - 0.05f).coerceAtLeast(0f)
        if (heat[index] >= 1f) {
            wicks[index].set(level, false)
            smoke(wicks[index].at)
            sound(wicks[index].at, ModSounds.RITE_SNUFF, 0.8f, 1f + next * 0.1f)
            next++
            idle = 0
        }
        progress = next.toFloat() / wicks.size
        if (next == wicks.size) {
            done = true
            Hauntings.appease(level, wicks)
            sound(centre, ModSounds.RITE_FALL, 0.9f, 1f)
            return false
        }
        if (++idle > FAREWELL_TICKS) {
            tear(player, "Ви не попрощалися")
            return false
        }
        return true
    }

    // ── Set aside ───────────────────────────────────────────────────────────

    /** Called again while it lasts. An expert sets the rite aside and takes it up; whoever is not lets it go. */
    fun again(player: ServerPlayer): Boolean {
        val back = asideFrom
        when {
            back != null -> {
                if (player.position().distanceToSqr(centre) > STRAY * STRAY) {
                    AbilityServices.messaging.hint(player, Component.literal("Відкладений обряд чекає у своєму колі"), Fizzle.SPARK)
                    return true
                }
                asideFrom = null
                stage = back
                stood = null
                lastYaw = player.yRot
                idle = 0
                sound(centre, ModSounds.RITE_WALL, 0.7f, 1.2f)
            }
            expert && (stage == Stage.CANDLES || stage == Stage.PRAYER) -> {
                asideFrom = stage
                asideTicks = 0
                stage = Stage.ASIDE
                sound(centre, ModSounds.RITE_WALL, 0.7f, 0.7f)
                tell(frame())
            }
            stage == Stage.WALL || stage == Stage.CANDLES -> return false
            // Too late to change one's mind by a word: the way out is the farewell.
            else -> AbilityServices.messaging.hint(player, Component.literal("Обряд ще не завершено"), Fizzle.SPARK)
        }
        return true
    }

    // ── Telling ─────────────────────────────────────────────────────────────

    private fun turnTo(to: Stage) {
        stage = to
        progress = 0f
        idle = 0
        next = 0
        heat.fill(0f)
        tell(frame())
    }

    private fun frame(): Frame = Frame(
        id, body, centre, RADIUS, stage, from, swept * Mth.DEG_TO_RAD, progress, domain, Candles.wall(domain, wicks.first().colour),
        wicks.indices.map { RitePayload.Flame(wicks[it].at, Candles.flame(wicks[it].colour), heat[it], alight(it) && wicks[it].isLit(level)) },
        altar, offering, words,
    )

    fun tell(payload: RitePayload) = ModChannels.RITE.sendTo(PlayerLookup.around(level, centre, AUDIENCE), payload)

    fun sound(at: Vec3, sound: SoundEvent, volume: Float, pitch: Float) = level.playSound(null, at.x, at.y, at.z, sound, SoundSource.PLAYERS, volume, pitch)

    companion object {
        const val RADIUS = 4f
        /** A step off the wall itself, so that leaning over the altar is no crime. */
        const val STRAY = 3.8
        const val AUDIENCE = 72.0

        /** The most of a turn one tick may add, degrees: a flick of the wrist draws no wall, but the film must not lag behind an ordinary turn. */
        private const val TURN = 15f
        private const val ROUND = 345f
        private const val DWELL = 12f
        /** How many letters of the prayer are written in a tick. */
        private const val LETTERS = 0.7f
        private const val INSISTED = 24
        private const val GAZE = 0.05
        private const val PATIENCE = 200
        private const val FAREWELL_TICKS = 1200
        private const val ASIDE_TICKS = 12_000
        private const val STILL = 0.0025
        private const val ANSWER = 50
        private const val BURST = 4f
        private const val DISPLEASURE = 6
        private const val BAD_LUCK_TICKS = 3600
        private var nextId = 1

        fun newId(): Int = nextId++
    }
}

/** The rites going on now, one to a person. */
object Ceremonies {
    private val running = HashMap<UUID, Ceremony>()

    /** How far the rite of [owner] has got; `null`: they lead none. */
    fun stageOf(owner: UUID): Stage? = running[owner]?.stage

    internal fun of(owner: UUID): Ceremony? = running[owner]

    internal fun begin(ceremony: Ceremony) { running[ceremony.owner] = ceremony }

    internal fun end(ceremony: Ceremony) { running.remove(ceremony.owner, ceremony) }

    internal fun reset() = running.clear()
}
