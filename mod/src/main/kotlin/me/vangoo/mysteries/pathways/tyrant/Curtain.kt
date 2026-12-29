package me.vangoo.mysteries.pathways.tyrant

import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.sound
import me.vangoo.mysteries.net.payload.TyrantShape
import me.vangoo.mysteries.pathways.common.quench
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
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
 */
internal class Curtain(private val told: TyrantShape.Curtain, caster: ServerPlayer) {

    private class Stuck(val arrow: AbstractArrow, val at: Vec3) { var age = 0 }

    private val level: ServerLevel = caster.level()
    private val wide = TyrantShape.Curtain.wide(told.full)
    private val high = TyrantShape.Curtain.high(told.full)
    private val box = AABB.ofSize(told.from.add(0.0, high / 2, 0.0), wide + 2, high + 3, wide + 2)
    private val stuck = ArrayList<Stuck>()
    private val waded = HashSet<UUID>()
    private val feet = (0..LANES).map { k -> told.at(wide * (k / LANES.toDouble() - 0.5)).let { p -> p to (Swell.floor(level, caster, p, 1.4, 3.0) ?: p.y) } }

    /** Whether it falls forward now, and is a wave from here on. */
    var falls = false

    fun tick(caster: ServerPlayer, age: Int) {
        if (age % 8 == 1) for ((foot, y) in feet) for (up in 0 until high.toInt() + 1) quench(level, BlockPos.containing(foot.x, y + 0.1 + up, foot.z))
        // What is fast crosses it between two ticks: it is caught by where it will be.
        for (shot in level.getEntitiesOfClass(Projectile::class.java, box.inflate(4.0)) { shot -> shot.isAlive && stuck.none { it.arrow === shot } }) catch(shot)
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
        sound(level, at.add(0.0, -1.0, 0.0), ModSounds.CURTAIN_CATCHES, 0.8f, 1f)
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

    /** Whatever still sticks in it falls with it. */
    fun fall() {
        stuck.forEach { it.arrow.isNoGravity = false }
        stuck.clear()
    }

    private companion object {
        const val LANES = 12
        const val SLIDES = 0.05
        const val HOLDS = 24
        const val SLOW_TICKS = 50
    }
}
