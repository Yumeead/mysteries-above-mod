package me.vangoo.mysteries.pathways.whitetower

import net.minecraft.util.Mth
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.monster.zombie.Zombie
import net.minecraft.world.phys.Vec3
import kotlin.math.cos
import kotlin.math.sin

/**
 * Where a body gives itself away and where it can be broken (White Tower plan, §7.3). Both sides ask here: what the
 * server takes for a look at the knee has to be the knee the client shows.
 */
enum class Weakness {
    HAND, KNEE, BACK, HEAD;

    /** The middle of the part on [body] as it stands now. */
    fun spot(body: LivingEntity, partial: Float = 1f): Vec3 {
        val (up, on, by) = when (this) {
            // The dead walk with their arms held out.
            HAND -> if (body is Zombie) Triple(0.66, 0.95, 0.5) else Triple(0.45, 0.1, 0.6)
            KNEE -> Triple(0.27, 0.15, 0.2)
            BACK -> Triple(0.62, -0.32, 0.0)
            HEAD -> Triple(0.9, 0.0, 0.0)
        }
        return at(body, partial, up, on, by)
    }

    companion object {
        /** [up] of the height of [body], [on] of its width ahead and [by] of it to its right. */
        fun at(body: LivingEntity, partial: Float, up: Double, on: Double, by: Double): Vec3 {
            val turn = Math.toRadians(Mth.rotLerp(partial, body.yBodyRotO, body.yBodyRot).toDouble())
            val wide = body.bbWidth.toDouble()
            return body.getPosition(partial).add(0.0, body.bbHeight * up, 0.0).add(Vec3(-sin(turn), 0.0, cos(turn)).scale(on * wide)).add(Vec3(-cos(turn), 0.0, -sin(turn)).scale(by * wide))
        }

        /** How far past a part a look or a blow still counts as at it, from [away]. */
        fun zone(body: LivingEntity, away: Double): Double = (0.17 * body.bbHeight).coerceIn(0.28, 0.6) + 0.02 * away

        /** How far [spot] is off the line that goes from [eye] along [look]; behind the eye it is nowhere near. */
        fun off(eye: Vec3, look: Vec3, spot: Vec3): Double = spot.subtract(eye).let { if (it.dot(look) <= 0) Double.MAX_VALUE else it.cross(look).length() }
    }
}
