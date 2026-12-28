package me.vangoo.mysteries.pathways.whitetower.arts

import me.vangoo.domain.spells.Essence
import me.vangoo.mysteries.net.payload.ArtPayload.Stage
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.UUID

/**
 * What spells leave in the world, and what becomes of it when another spell comes by (Mystic Arts design §6). Walls and crusts
 * are blocks ([Conjured]); what hangs in the air is a [Zone] here. Both answer to the same rules of touch.
 */
object Traces {

    class Zone(val work: Work, val strand: Work.Strand, var essence: Essence, var at: Vec3, val size: Double, val ticks: Int, val way: Vec3, val part: Int) {
        var over = false
        /** Where everybody was when last looked at: a charge strikes who stirs. */
        val seen = HashMap<UUID, Vec3>()
        val struck = HashMap<UUID, Int>()
        fun holds(pos: Vec3) = pos.distanceToSqr(at.x, at.y + size * 0.3, at.z) < size * size
    }

    private val zones = ArrayList<Zone>()
    var count = 100
        private set

    fun reset() = zones.clear()
    fun all(level: ServerLevel): List<Zone> = zones.filter { it.work.level === level && !it.over }
    fun holds(level: ServerLevel, at: Vec3, vararg which: Essence): Boolean = all(level).any { it.essence in which && it.holds(at) }

    fun zone(work: Work, s: Work.Strand, essence: Essence, at: Vec3, size: Double, ticks: Int, way: Vec3) {
        val zone = Zone(work, s, essence, at, size, ticks, Vec3(way.x, 0.0, way.z).let { if (it.lengthSqr() < 1e-4) it else it.normalize() }, count++)
        zones += zone
        work.tell(s, Stage.STAY, at, zone.way, ticks, zone.part, size.toFloat(), essence = essence)
        work.lasting(ticks, { zones -= zone; work.tell(s, Stage.GONE, zone.at, way, 0, zone.part, essence = zone.essence) }) { age ->
            if (!zone.over) Essences.stay(work, zone, age)
            !zone.over
        }
    }

    /** Somebody else's pull near [at]: where to, and whose. */
    fun puller(level: ServerLevel, at: Vec3, whose: UUID): Pair<Vec3, UUID>? =
        all(level).firstOrNull { it.essence == Essence.PULL && it.work.owner != whose && it.at.closerThan(at, it.size + 1.5) }?.let { zone -> (zone.work.level.getEntityInAnyDimension(whose)?.position() ?: zone.at) to zone.work.owner }

    /** What flies into [box] flies out of it again, away from [from]. */
    fun turnAside(level: ServerLevel, box: AABB, from: Vec3, wearer: LivingEntity? = null) {
        for (arrow in level.getEntitiesOfClass(Projectile::class.java, box) { it.owner !== wearer || wearer == null }) {
            val speed = arrow.deltaMovement
            val out = arrow.position().subtract(from)
            if (speed.lengthSqr() < 0.04 || speed.dot(out) > 0) continue
            val aside = speed.cross(Vec3(0.0, 1.0, 0.0)).let { if (it.dot(out) < 0) it.scale(-1.0) else it }.normalize()
            arrow.deltaMovement = aside.scale(speed.length() * 0.7).add(0.0, 0.25, 0.0)
            arrow.needsSync = true
        }
    }

    /** What stands or hangs round [at] meets what [s] carries. */
    fun meet(work: Work, s: Work.Strand, at: Vec3, way: Vec3, reach: Double) {
        val level = work.level
        val mine = s.essence
        var steamed = false
        val r = reach.toInt().coerceIn(1, 3)
        val middle = BlockPos.containing(at)
        for (pos in BlockPos.betweenClosed(middle.offset(-r, -1, -r), middle.offset(r, 2, r)).map { it.immutable() }) {
            val there = Conjured.at(level, pos)?.takeIf { it.until > 0 } ?: continue
            val becomes = meets(mine, there.essence) ?: continue
            if (there.essence == mine) continue
            Conjured.undo(level, pos)
            if (steamed || becomes == Essence.HUSH) continue
            steamed = true
            work.stay(s, becomes, Vec3.atBottomCenterOf(pos), 3.0, if (becomes == Essence.WHIRL) 80 else 160, way)
        }
        for (zone in all(level)) {
            if (zone.essence == mine || !zone.at.closerThan(at, zone.size + reach)) continue
            val becomes = meets(mine, zone.essence) ?: continue
            zone.over = true
            if (becomes != Essence.HUSH) work.stay(s, becomes, zone.at, zone.size, 140, way)
        }
    }

    /** [mine] comes to [there]: what it turns into, [Essence.HUSH] for nothing at all, `null` if they pass each other by. */
    fun meets(mine: Essence, there: Essence): Essence? = when (mine) {
        Essence.FIRE, Essence.WHIRL, Essence.EMBER -> if (there == Essence.FROST || there == Essence.BLIZZARD) Essence.STEAM else if (there == Essence.ROOTS || there == Essence.LIFE) Essence.WHIRL else null
        Essence.FROST, Essence.BLIZZARD -> if (there == Essence.FIRE || there == Essence.EMBER || there == Essence.WHIRL) Essence.STEAM else if (there == Essence.STEAM) Essence.BLIZZARD else null
        Essence.WIND, Essence.PULL -> if (there == Essence.FIRE) Essence.WHIRL else if (there == Essence.STEAM || there == Essence.BLIZZARD || there == Essence.DARK || there == Essence.STORM) Essence.HUSH else null
        Essence.LIGHT, Essence.DAWN -> if (there == Essence.DARK) Essence.HUSH else null
        Essence.DARK -> if (there == Essence.LIGHT || there == Essence.DAWN) Essence.HUSH else null
        Essence.LIGHTNING -> if (there == Essence.STEAM) Essence.STORM else null
        Essence.SMOULDER -> if (there == Essence.FIRE || there == Essence.WHIRL || there == Essence.EMBER) Essence.HUSH else null
        Essence.THIRST -> if (there == Essence.FROST || there == Essence.STEAM || there == Essence.BLIZZARD || there == Essence.LIFE) Essence.HUSH else null
        Essence.HUSH -> if (there == Essence.STORM || there == Essence.LIGHTNING) Essence.HUSH else null
        else -> null
    }
}
