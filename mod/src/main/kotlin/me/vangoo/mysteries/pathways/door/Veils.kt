package me.vangoo.mysteries.pathways.door

import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.TrickShape.Trick
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.phys.Vec3

/**
 * What a Trickmaster has put between eyes and their mark: a black cloth or a bank of fog. Mobs do not see through
 * either; players are stopped by their own eyes, which the client takes care of.
 */
class Veil(
    val level: ServerLevel,
    /** The middle of the cloth's hem, or of the fog's ground. */
    val at: Vec3,
    /** Square to the cloth; `null` — it is fog. */
    val facing: Vec3?,
) {

    fun hides(from: Vec3, to: Vec3): Boolean = if (facing == null) clouds(from, to) else crossing(from, to) != null

    private fun clouds(from: Vec3, to: Vec3): Boolean =
        from.distanceTo(to) > FOG_SIGHT && (inside(from) || inside(to))

    fun inside(point: Vec3): Boolean =
        at.distanceToSqr(point.x, at.y, point.z) <= Trick.FOG_RADIUS * Trick.FOG_RADIUS && point.y - at.y in -2.0..FOG_TALL

    /** Where the way from [from] to [to] goes through the cloth, if it does. */
    fun crossing(from: Vec3, to: Vec3): Vec3? {
        val normal = facing ?: return null
        val before = from.subtract(at).dot(normal)
        val after = to.subtract(at).dot(normal)
        if (before * after > 0 || before == after) return null
        val point = from.lerp(to, before / (before - after))
        val off = point.subtract(at)
        val along = off.dot(Vec3(-normal.z, 0.0, normal.x))
        return point.takeIf { along in -Trick.CLOTH_HALF..Trick.CLOTH_HALF && off.y in 0.0..Trick.CLOTH_TALL }
    }

    private companion object {
        /** How far one sees in the fog. */
        const val FOG_SIGHT = 3.0
        const val FOG_TALL = 5.0
    }
}

object Veils {

    private val standing = ArrayList<Veil>()

    fun raise(veil: Veil) {
        // Whatever a stopped server left behind goes with the first veil of the next one.
        standing.removeIf { it.level.server !== veil.level.server }
        standing += veil
    }

    fun lower(veil: Veil) = standing.remove(veil)

    fun stands(veil: Veil): Boolean = veil in standing

    fun between(level: ServerLevel, from: Vec3, to: Vec3): Boolean = standing.any { it.level === level && it.hides(from, to) }

    /** The wind along [way] from [from] blows apart the fog it reaches within [reach] blocks. */
    fun scatter(level: ServerLevel, from: Vec3, way: Vec3, reach: Double) {
        val blown = standing.filter { it.level === level && it.facing == null && (it.inside(from) || it.inside(from.add(way.scale(reach)))) }
        for (fog in blown) {
            standing -= fog
            ModChannels.WORLD_EFFECT.sendTo(PlayerLookup.around(level, fog.at, AUDIENCE), Trick(Trick.Kind.SCATTER, fog.at, way))
        }
    }

    /** The same for a wind that goes out of [from] all round. */
    fun scatterRound(level: ServerLevel, from: Vec3, reach: Double) {
        for (fog in standing.filter { it.level === level && it.facing == null && it.at.distanceTo(from) < reach + Trick.FOG_RADIUS }) {
            standing -= fog
            val way = fog.at.subtract(from).multiply(1.0, 0.0, 1.0).let { if (it.lengthSqr() < 1e-4) Vec3(1.0, 0.0, 0.0) else it.normalize() }
            ModChannels.WORLD_EFFECT.sendTo(PlayerLookup.around(level, fog.at, AUDIENCE), Trick(Trick.Kind.SCATTER, fog.at, way))
        }
    }

    private const val AUDIENCE = 64.0
}
