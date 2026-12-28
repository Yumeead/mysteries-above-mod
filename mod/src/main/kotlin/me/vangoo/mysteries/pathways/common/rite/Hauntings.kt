package me.vangoo.mysteries.pathways.common.rite

import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.creature.CreatureRegistries
import me.vangoo.mysteries.creature.Creatures
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.RitePayload
import me.vangoo.mysteries.net.payload.RitePayload.Frame
import me.vangoo.mysteries.net.payload.RitePayload.Stage
import me.vangoo.mysteries.pathways.common.Altar
import me.vangoo.mysteries.schedule.TaskHandle
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ServerLevel
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.monster.Enemy
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.UUID

/**
 * Altars nobody took leave of. The listener stays: for some minutes the candles light by themselves, black, and in the dark
 * something comes to the altar and looks for whoever called. Taking the candles away, or a rite there properly ended, sends
 * it off.
 *
 * ponytail: kept in memory, a restart sends every listener home; an attachment of the level if that is ever missed.
 */
object Hauntings {

    private class Haunting(val id: Int, val level: ServerLevel, val wicks: List<Altar.Wick>, val altar: Vec3, val caller: UUID) {
        var handle: TaskHandle? = null
        var age = 0
    }

    private val altars = ArrayList<Haunting>()

    internal fun begin(level: ServerLevel, wicks: List<Altar.Wick>, altar: Vec3, caller: UUID) {
        appease(level, wicks)
        val haunting = Haunting(Ceremony.newId(), level, wicks, altar, caller)
        altars += haunting
        haunting.handle = AbilityServices.scheduling.every(Frame.SELDOM, delayTicks = 1) { beat(haunting) }
    }

    fun isHaunted(pos: BlockPos): Boolean = altars.any { one -> one.wicks.any { it.pos == pos } }

    internal fun appease(level: ServerLevel, wicks: List<Altar.Wick>) =
        altars.filter { one -> one.level === level && one.wicks.any { mine -> wicks.any { it.pos == mine.pos } } }.forEach(::end)

    private fun end(haunting: Haunting) {
        haunting.handle?.cancel()
        altars -= haunting
        ModChannels.RITE.sendTo(PlayerLookup.around(haunting.level, haunting.altar, Ceremony.AUDIENCE), RitePayload.Gone(haunting.id, torn = false))
    }

    private fun beat(haunting: Haunting) {
        val level = haunting.level
        haunting.age += Frame.SELDOM
        val standing = haunting.wicks.filter { it.stands(level) }
        if (standing.isEmpty() || haunting.age > NIGHTFALL) return end(haunting)
        // It burns for some minutes after, and again at night, till whoever listened has come.
        val burns = haunting.age < BURNS || level.isDarkOutside
        if (!burns) return
        // Put out, they catch again.
        if (haunting.age % RELIGHT == 0) standing.filter { !it.isLit(level) }.forEach {
            it.set(level, true)
            level.playSound(null, it.at.x, it.at.y, it.at.z, ModSounds.RITE_WICK, SoundSource.HOSTILE, 0.6f, 0.6f)
        }
        ModChannels.RITE.sendTo(PlayerLookup.around(level, haunting.altar, Ceremony.AUDIENCE), Frame(
            haunting.id, 0, haunting.altar, 0f, Stage.HAUNTED, 0f, 0f, 1f, null, BLACK, standing.map { RitePayload.Flame(it.at, BLACK, 1f, it.isLit(level)) }, haunting.altar, emptyList(), Component.empty(),
        ))
        val prey = level.getPlayerInAnyDimension(haunting.caller)?.takeIf { it.level() === level && it.position().distanceTo(haunting.altar) < COMES } ?: return
        if (level.isDarkOutside && haunting.age > FIRST) {
            val guest = Creatures.spawn(level, LISTENER, haunting.altar.add(0.0, 0.2, 0.0))
            guest?.target = prey
            level.playSound(null, haunting.altar.x, haunting.altar.y, haunting.altar.z, ModSounds.WHISPER, SoundSource.HOSTILE, 1.5f, 0.6f)
            standing.forEach { it.set(level, false) }
            end(haunting)
        }
    }

    internal fun reset() = altars.clear()

    private val LISTENER by lazy { ResourceKey.create(CreatureRegistries.CREATURE, modId("spirit_wandering")) }
    /** What the candles burn with while the listener stays. */
    internal const val BLACK = 0x120A1C
    private const val BURNS = 6000
    private const val NIGHTFALL = 30_000
    private const val RELIGHT = 60
    private const val FIRST = 200
    private const val COMES = 32.0
}

/** Walls left standing without a rite in them: no enemy walks in, and nothing shot from outside flies in. */
internal object StandingWalls {

    fun raise(ceremony: Ceremony, ticks: Int) {
        val level = ceremony.level
        val centre = ceremony.centre
        val colour = Candles.wall(ceremony.domain, ceremony.wicks.first().colour)
        val inside = HashSet<Int>()
        var age = 0
        var handle: TaskHandle? = null
        handle = AbilityServices.scheduling.every(1) {
            age++
            if (age >= ticks || level.server.isStopped) {
                handle?.cancel()
                ceremony.tell(RitePayload.Gone(ceremony.id, torn = false))
                ceremony.sound(centre, ModSounds.RITE_FALL, 0.9f, 0.9f)
                return@every
            }
            guard(level, centre, inside)
            // While the rite itself still goes on, it speaks for its wall.
            if (age % Frame.SELDOM == 0 && Ceremonies.of(ceremony.owner) !== ceremony) ceremony.tell(
                Frame(ceremony.id, 0, centre, Ceremony.RADIUS, Stage.STANDING, 0f, Mth2PI, age / ticks.toFloat(), null, colour, emptyList(), ceremony.altar, emptyList(), Component.empty()),
            )
        }
    }

    private fun guard(level: ServerLevel, centre: Vec3, inside: MutableSet<Int>) {
        val box = AABB.ofSize(centre, REACH * 2, REACH * 2, REACH * 2)
        for (body in level.getEntitiesOfClass(LivingEntity::class.java, box) { it is Enemy && it.isAlive }) {
            val out = body.position().subtract(centre)
            if (out.length() > Ceremony.RADIUS + 0.4 + body.bbWidth / 2) continue
            val way = Vec3(out.x, 0.0, out.z).let { if (it.lengthSqr() < 0.01) Vec3(1.0, 0.0, 0.0) else it.normalize() }
            body.deltaMovement = Vec3(way.x * PUSH, body.deltaMovement.y.coerceAtMost(0.1), way.z * PUSH)
            body.hurtMarked = true
            (body as? Mob)?.navigation?.stop()
        }
        val shots = level.getEntitiesOfClass(Projectile::class.java, box)
        inside.retainAll(shots.map { it.id }.toSet())
        for (shot in shots) {
            val near = shot.position().distanceTo(centre)
            // What was let fly from within goes out freely.
            if (shot.tickCount <= 1 && near < Ceremony.RADIUS) inside += shot.id
            if (shot.id in inside) continue
            val next = shot.position().add(shot.deltaMovement).distanceTo(centre)
            if (next > Ceremony.RADIUS + 0.3 || next >= near) continue
            val normal = shot.position().subtract(centre).normalize()
            val v = shot.deltaMovement
            shot.deltaMovement = v.subtract(normal.scale(2 * v.dot(normal))).scale(0.3)
            shot.hurtMarked = true
            level.playSound(null, shot.x, shot.y, shot.z, ModSounds.RITE_WICK, SoundSource.PLAYERS, 0.7f, 1.7f)
        }
    }

    private const val REACH = 8.0
    private const val PUSH = 0.45
    private const val Mth2PI = 6.2831855f
}
