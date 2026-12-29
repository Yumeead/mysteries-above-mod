package me.vangoo.mysteries.pathways.tyrant

import net.minecraft.world.level.Level
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.sound
import me.vangoo.mysteries.net.payload.TyrantShape
import me.vangoo.mysteries.pathways.common.quench
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.entity.projectile.arrow.AbstractArrow
import net.minecraft.world.entity.projectile.hurtingprojectile.AbstractHurtingProjectile
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.UUID
import kotlin.math.abs

/**
 * A wall of water that stands (the Wind-Blessed's Curtain). There is no water there for the world: what flies sticks in it, slides
 * down and falls, fire that comes through goes out, and a body that wades through is wet and slow for a while after.
 *
 * Powers that fly are no things in the world, so each of them asks for itself whether a curtain is in its way ([meets]). It
 * stands against others: what its own caster sends goes through. What comes down from the sky or speaks to the mind does not
 * fly, and is not stopped.
 */
internal class Curtain private constructor(private val told: TyrantShape.Curtain, caster: LivingEntity) {

    private class Stuck(val arrow: AbstractArrow, val at: Vec3) { var age = 0 }

    private val level: ServerLevel = caster.world
    private val owner: UUID = caster.uuid
    private val wide = TyrantShape.Curtain.wide(told.full)
    private val high = TyrantShape.Curtain.high(told.full)
    private val box = AABB.ofSize(told.from.add(0.0, high / 2, 0.0), wide + 2, high + 3, wide + 2)
    private val stuck = ArrayList<Stuck>()
    private val waded = HashSet<UUID>()
    private val feet = (0..LANES).map { k -> told.at(wide * (k / LANES.toDouble() - 0.5)).let { p -> p to (Swell.floor(level, caster, p, 1.4, 3.0) ?: p.y) } }

    /** Whether it falls forward now, and is a wave from here on. */
    var falls = false
    /** It has risen high enough to be in anybody's way. */
    private var up = false
    private var age = 0

    val from: Vec3 get() = told.from
    val way: Vec3 get() = told.way
    val full: Boolean get() = told.full

    /** One tick of it; `false`: its time is over, or it goes on as a wave from here ([falls]). */
    fun step(caster: LivingEntity): Boolean {
        if (caster.level() !== level || age >= TyrantShape.Curtain.TICKS || falls && age >= TyrantShape.Curtain.RISES) return false
        // Until it has stood up there is nothing to be caught in.
        if (++age > TyrantShape.Curtain.RISES / 2) tick(caster)
        return true
    }

    /** It is there no more, and whatever still sticks in it falls with it. [forward]: a wave comes in its place. */
    fun drop(caster: LivingEntity?, forward: Boolean = false) {
        if (!standing.remove(owner, this)) return
        stuck.forEach { it.arrow.isNoGravity = false }
        stuck.clear()
        caster?.let { tell(it, TyrantShape.Break(told.id, forward)) }
    }

    private fun tick(caster: LivingEntity) {
        up = true
        if (age % 8 == 1) for ((foot, y) in feet) for (up in 0 until high.toInt() + 1) quench(level, BlockPos.containing(foot.x, y + 0.1 + up, foot.z))
        // What is fast crosses it between two ticks: it is caught by where it will be.
        for (shot in level.getEntitiesOfClass(Projectile::class.java, box.inflate(4.0)) { shot -> shot.isAlive && shot.owner !== caster && stuck.none { it.arrow === shot } }) catch(shot)
        stuck.removeIf { s ->
            val arrow = s.arrow
            if (arrow.isRemoved) return@removeIf true
            val low = s.at.y - ++s.age * SLIDES
            val over = s.age > HOLDS || low < told.from.y + 0.2
            arrow.deltaMovement = if (over) Vec3(0.0, -0.05, 0.0) else Vec3(0.0, -SLIDES, 0.0)
            if (over) arrow.isNoGravity = false
            arrow.needsSync = true
            over
        }
        for (body in level.getEntitiesOfClass(LivingEntity::class.java, box) { it.isAlive && !it.isSpectator }) {
            val (off, deep) = told.of(body.position())
            if (abs(deep) > 0.35 + body.bbWidth / 2 || abs(off) > wide / 2 + 0.2 || body.y > told.from.y + high) continue
            Soaked.soak(body)
            if (waded.add(body.uuid)) sound(level, body.position(), ModSounds.CURTAIN_WADED, 0.8f, 1f)
            if (body !== caster) body.addEffect(MobEffectInstance(MobEffects.SLOWNESS, SLOW_TICKS, 1, false, false, true))
        }
    }

    private fun catch(shot: Projectile) {
        val now = shot.boundingBox.center
        val next = now.add(shot.deltaMovement)
        val (a, b) = told.of(now).second to told.of(next).second
        if (a * b > 0 && abs(a) > 0.25) return
        val at = if (abs(a - b) < 1e-4) now else now.lerp(next, (a / (a - b)).coerceIn(0.0, 1.0))
        if (abs(told.of(at).first) > wide / 2 || at.y !in told.from.y - 0.8..told.from.y + high + 0.1) return
        if (shot is AbstractArrow && shot.deltaMovement.lengthSqr() < 0.04) return
        dent(at, 1f)
        shot.clearFire()
        if (shot is AbstractHurtingProjectile) return shot.discard()
        shot.setPos(at)
        shot.deltaMovement = Vec3(0.0, -SLIDES, 0.0)
        shot.needsSync = true
        if (shot is AbstractArrow) {
            shot.isNoGravity = true
            stuck += Stuck(shot, at)
        }
    }

    private fun dent(at: Vec3, hard: Float) {
        sound(level, at.add(0.0, -1.0, 0.0), ModSounds.CURTAIN_CATCHES, 0.6f + 0.3f * hard, 1.15f - 0.15f * hard)
        ModChannels.WORLD_EFFECT.sendTo(PlayerLookup.around(level, at, 64.0), TyrantShape.Dent(told.id, at, hard))
    }

    /** Where something that flew was stopped. The water gives way only when it is there: [splash]. */
    class Met(val at: Vec3, private val by: Curtain) {
        fun splash(hard: Float = 1f) = by.dent(at, hard)
    }

    companion object {
        private const val LANES = 12
        private const val SLIDES = 0.05
        private const val HOLDS = 24
        private const val SLOW_TICKS = 50
        private const val GATHERS = 8

        /** Whose curtain stands now. */
        val standing = HashMap<UUID, Curtain>()

        /** Where one would stand before [caster], [way] of them; `null`: there is nothing there to stand on. */
        fun place(caster: LivingEntity, way: Vec3): Vec3? {
            val ahead = caster.position().add(way.scale(2.4 + (caster.bbWidth - 0.6) / 2))
            return Swell.floor(caster.world, caster, ahead, 1.2, 3.0)?.let { Vec3(ahead.x, it, ahead.z) }
        }

        fun raise(caster: LivingEntity, spring: Spring, from: Vec3, way: Vec3): Curtain {
            val told = TyrantShape.Curtain(nextWater(), from, way, spring.full, caster.id)
            tell(caster, TyrantShape.Draw(caster.id, spring.at, GATHERS, lights = false))
            tell(caster, told)
            Billow.sound(caster, from, ModSounds.CURTAIN_RISES)
            standing[caster.uuid]?.drop(caster)
            return Curtain(told, caster).also { standing[caster.uuid] = it }
        }

        /** The first curtain against which something of [by]'s comes on its straight way from [start] to [end], if there is one. */
        fun meets(level: Level, start: Vec3, end: Vec3, by: UUID?): Met? = standing.values
            .filter { it.up && it.level === level && it.owner != by }
            .mapNotNull { wall -> wall.told.meets(start, end)?.let { Met(it, wall) } }
            .minByOrNull { it.at.distanceToSqr(start) }
    }
}
