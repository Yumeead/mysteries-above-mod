package me.vangoo.mysteries.pathways.tyrant

import me.vangoo.mysteries.pathways.tyrant.abilities.SailorBody
import net.minecraft.server.level.ServerPlayer
import net.minecraft.util.Mth
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.entity.projectile.ProjectileUtil
import net.minecraft.world.entity.projectile.arrow.ThrownTrident
import net.minecraft.world.entity.projectile.hurtingprojectile.windcharge.AbstractWindCharge
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrowableItemProjectile
import net.minecraft.world.item.EggItem
import net.minecraft.world.item.EnderpearlItem
import net.minecraft.world.item.ExperienceBottleItem
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.SnowballItem
import net.minecraft.world.item.ThrowablePotionItem
import net.minecraft.world.item.TridentItem
import net.minecraft.world.item.WindChargeItem
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import kotlin.math.acos

/**
 * The hands of a Seafarer do not miss: whatever they throw goes to the one they were looking at, turning a little after them on
 * its way. Nothing has to be cast for it. What a string or a crossbow lets fly is no work of the hand.
 */
object SureHand {

    private class Thrown(val thing: Projectile, val mark: LivingEntity) { var age = 0 }

    private val thrown = ArrayList<Thrown>()

    /** How a thing leaves the hand: blocks a tick, how many degrees over the look, and what the air and the earth do to it. */
    class Throw(val speed: Double, val over: Float, val gravity: Double, val drag: Double)

    /** `null`: it is not thrown. */
    fun of(thing: ItemStack): Throw? = when (thing.item) {
        is SnowballItem, is EggItem, is EnderpearlItem -> Throw(1.5, 0f, 0.03, 0.99)
        is ThrowablePotionItem -> Throw(0.5, 20f, 0.05, 0.99)
        is ExperienceBottleItem -> Throw(0.7, 20f, 0.07, 0.99)
        is TridentItem -> Throw(2.5, 0f, 0.05, 0.99)
        is WindChargeItem -> Throw(1.5, 0f, 0.0, 1.0)
        else -> null
    }

    fun has(body: LivingEntity): Boolean = (SailorBody.of(body) ?: 10) <= 7

    /** Whom [thrower] has under the crosshair. */
    fun mark(thrower: LivingEntity): LivingEntity? {
        val hit = ProjectileUtil.getHitResultOnViewVector(thrower, { it is LivingEntity && it.isAlive && !it.isSpectator && it !== thrower.vehicle }, RANGE)
        return (hit as? net.minecraft.world.phys.EntityHitResult)?.takeIf { it.type == HitResult.Type.ENTITY }?.entity as? LivingEntity
    }

    fun launched(thing: Projectile) {
        if (thing !is ThrowableItemProjectile && thing !is ThrownTrident && thing !is AbstractWindCharge) return
        val thrower = thing.owner as? ServerPlayer ?: return
        if (!has(thrower)) return
        send(thing, mark(thrower) ?: return)
    }

    /** [thing], already flying, goes to [mark]. */
    fun send(thing: Projectile, mark: LivingEntity) { thrown += Thrown(thing, mark) }

    fun tick() = thrown.removeIf { one ->
        val thing = one.thing
        if (thing.isRemoved || !one.mark.isAlive || one.mark.level() !== thing.level() || ++one.age > LONGEST || thing.deltaMovement.lengthSqr() < 0.01) return@removeIf true
        val turned = turn(thing.deltaMovement, thing.position(), one.mark.boundingBox.center, one.mark.deltaMovement.multiply(1.0, 0.0, 1.0), thing.gravity)
        // Past the mark already: it is not a bird, and does not come back.
        if (turned == null) return@removeIf true
        thing.deltaMovement = turned
        thing.needsSync = true
        // The game widens the box it hits by a little every tick, and does not see a thing that begins its tick already inside: it
        // would go right through the body. Drawn back out of that box, it comes in again and strikes.
        if (one.mark.boundingBox.inflate(Mth.clamp((thing.tickCount - 1) / 20.0, 0.0, 0.3)).contains(thing.position())) thing.setPos(thing.position().subtract(turned.normalize().scale(DRAWN)))
        false
    }

    /** [way] turned by no more than [TURNS] towards where it will meet the mark at [mark], which goes [runs] a tick; `null`: that is behind it. */
    fun turn(way: Vec3, at: Vec3, mark: Vec3, runs: Vec3, gravity: Double): Vec3? {
        val speed = way.length()
        val ticks = at.distanceTo(mark) / speed
        // What the earth takes off its height on the way there is added beforehand.
        val to = mark.add(runs.scale(ticks)).add(0.0, 0.5 * gravity * ticks * (ticks + 1), 0.0).subtract(at)
        if (to.lengthSqr() < 1e-6) return way
        val (from, want) = way.normalize() to to.normalize()
        val apart = Math.toDegrees(acos(from.dot(want).coerceIn(-1.0, 1.0)))
        if (apart > BEHIND) return null
        val share = if (apart <= TURNS) 1.0 else Mth.clamp(TURNS / apart, 0.0, 1.0)
        return from.scale(1 - share).add(want.scale(share)).normalize().scale(speed)
    }

    fun reset() = thrown.clear()

    const val RANGE = 40.0
    private const val TURNS = 8.0
    private const val BEHIND = 100.0
    private const val LONGEST = 100
    private const val DRAWN = 0.25
}
