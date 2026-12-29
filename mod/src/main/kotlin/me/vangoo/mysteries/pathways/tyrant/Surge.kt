package me.vangoo.mysteries.pathways.tyrant

import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.net.payload.TyrantShape
import me.vangoo.mysteries.net.payload.TyrantShape.Lunge.Kind
import net.minecraft.core.BlockPos
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.sin

/**
 * One Sea Lunge on its way ([me.vangoo.mysteries.pathways.tyrant.abilities.SeaLunge]): the water that carries a body, and
 * whoever it takes along. Whoever holds it turns it a tick at a time ([step]) and says when it is over ([close]).
 */
internal class Surge private constructor(val kind: Kind, private val way: Vec3, private val swell: Swell, private val reach: Double) {

    private var age = 0
    private var tick = 0
    private var gone = 0.0
    /** Where the back of the wave is. The place of a player comes here late: steered by it alone, they are thrown up over the water and sink in it by turns. */
    private var back = 0.0
    private var wall = false

    /** One tick of it, from the first of its gathering; `false`: it is over. */
    fun step(rider: LivingEntity): Boolean {
        if (kind != Kind.WAVE) return dart(rider)
        if (++age < TyrantShape.Lunge.GATHER) return true
        if (age == TyrantShape.Lunge.GATHER) {
            sound(rider, ModSounds.TIDE_RUN)
            back = rider.y
        }
        return ride(rider)
    }

    /** The water falls apart round [rider], wherever it was on its way. */
    fun close(rider: LivingEntity) {
        if (kind == Kind.SPIN) rider.setLivingEntityFlag(SPINNING, false)
        tell(rider, TyrantShape.Break(rider.id, wall))
        if (kind == Kind.WAVE) sound(rider, ModSounds.TIDE_CRASH)
    }

    /** Over the ground on top of the swell, which goes up steps and off edges as water would. */
    private fun ride(rider: LivingEntity): Boolean {
        if (gone >= reach) {
            // The crest goes over and throws them all on.
            Swell.push(rider, way.scale(0.2).add(0.0, 0.05, 0.0))
            swell.letGo(way.scale(0.42).add(0.0, 0.28, 0.0))
            return false
        }
        // So much water does not start at once, and it slows as its crest begins to fall.
        val speed = minOf(START + tick * GAINS, LAND_SPEED, FALLING + (reach - gone) * 0.09)
        val pace = way.scale(speed)
        val rocks = 0.1 * sin(tick * 0.45)
        gone += speed
        tick++
        val level = rider.world
        val here = Swell.floor(level, rider, rider.position(), 0.4, FALLS)
        val next = Swell.floor(level, rider, rider.position().add(way), 0.4, FALLS)
        // Off the edge of a cliff the water falls, and its rider flies on.
        if (here == null) return false.also { swell.letGo(pace); Swell.push(rider, pace.add(0.0, 0.1, 0.0)) }
        val floor = maxOf(here, next ?: here)
        if (Swell.blocked(level, rider, pace, over = (floor + STEP - rider.y).coerceAtLeast(0.1))) {
            wall = true
            swell.dashAll(rider)
            Swell.push(rider, way.scale(-0.12).add(0.0, 0.12, 0.0))
            return false
        }
        val rise = ((floor + LIFT + rocks - back) * 0.4).coerceIn(-0.5, 0.45)
        Swell.push(rider, pace.add(0.0, rise + (back - rider.y).coerceIn(-1.0, 1.0) * 0.15, 0.0))
        back += rise
        val heart = Vec3(rider.x, floor + 0.35, rider.z).add(way.scale(1.3))
        swell.take(rider, AABB.ofSize(heart.add(0.0, 0.6, 0.0), 2.4, 2.2, 2.4))
        if (swell.carry(rider, pace, heart)) {
            wall = true
            Swell.push(rider, way.scale(0.1))
            return false
        }
        return true
    }

    /** Straight along the look, with nothing to ride on. */
    private fun dart(diver: LivingEntity): Boolean {
        val pace = way.scale(if (kind == Kind.SPIN) WATER_SPEED else AIR_SPEED)
        if (tick++ >= (reach / pace.length()).toInt()) {
            Swell.push(diver, way.scale(0.3))
            swell.letGo(way.scale(0.5))
            return false
        }
        // Out of the sea it goes as a dolphin does.
        if (kind == Kind.SPIN && !diver.isInWater) return false.also { Swell.push(diver, pace.scale(0.75)); swell.letGo(pace.scale(0.5)) }
        if (kind == Kind.SPIN) diver.setLivingEntityFlag(SPINNING, true)
        if (Swell.blocked(diver.world, diver, pace, over = 0.1)) {
            wall = true
            swell.dashAll(diver)
            Swell.push(diver, way.scale(-0.1))
            return false
        }
        Swell.push(diver, pace)
        swell.take(diver, diver.boundingBox.inflate(0.9).move(way.scale(0.6)))
        wall = swell.carry(diver, pace, diver.position().add(way.scale(1.2)))
        return !wall
    }

    companion object {
        const val LAND_REACH = 8.0
        const val WATER_REACH = 34.0
        private const val AIR_REACH = 8.0
        /** Blocks a tick: more than twice as fast as one runs. Its water has to gather sooner then as well (`Tides.RISE`). */
        private const val LAND_SPEED = 0.68
        private const val START = 0.26
        private const val GAINS = 0.11
        private const val FALLING = 0.34
        private const val AIR_SPEED = 0.9
        private const val WATER_SPEED = 1.7
        private const val RAIN = 4 / 3.0
        /** How far below the feet there may be ground for a wave to rise from. */
        private const val NEAR_GROUND = 2.5
        private const val FALLS = 3.0
        private const val LIFT = 1.0
        /** What the swell goes over without breaking on it. */
        private const val STEP = 1.1
        /** The vanilla flag of one spinning with a trident (`LivingEntity.LIVING_ENTITY_FLAG_SPIN_ATTACK`). */
        private const val SPINNING = 4

        /** Which of them [rider] has now: what the sea or the ground gives. `null`: there is nothing under the feet. */
        fun kind(rider: LivingEntity): Kind? = when {
            rider.isInWater && (rider.isUnderWater || !rider.onGround()) -> Kind.SPIN
            Swell.floor(rider.world, rider, rider.position(), 0.6, NEAR_GROUND) != null -> Kind.WAVE
            else -> null
        }

        /** [rider] is carried where they [look], but no further than [most]. */
        fun start(rider: LivingEntity, kind: Kind, look: Vec3, contact: Float, slam: Float, most: Double = Double.MAX_VALUE): Surge {
            val way = if (kind == Kind.WAVE) Vec3(look.x, 0.0, look.z).let { if (it.lengthSqr() < 1e-4) Vec3.directionFromRotation(0f, rider.yRot) else it.normalize() } else look.normalize()
            val rain = if (kind != Kind.SPIN && rider.level().isRainingAt(BlockPos.containing(rider.eyePosition))) RAIN else 1.0
            val reach = when (kind) { Kind.WAVE -> LAND_REACH; Kind.SPIN -> WATER_REACH; Kind.LEAP -> AIR_REACH }
            tell(rider, TyrantShape.Lunge(rider.id, way, kind))
            sound(rider, if (kind == Kind.WAVE) ModSounds.TIDE_GATHER else ModSounds.TIDE_RUN)
            return Surge(kind, way, Swell(contact, slam), (reach * rain).coerceAtMost(most))
        }

        private fun sound(at: LivingEntity, sound: SoundEvent) =
            at.level().playSound(null, at.x, at.y, at.z, sound, SoundSource.PLAYERS, 1f, 0.95f + at.random.nextFloat() * 0.1f)
    }
}
