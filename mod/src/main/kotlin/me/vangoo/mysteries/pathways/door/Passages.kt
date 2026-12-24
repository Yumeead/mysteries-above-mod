package me.vangoo.mysteries.pathways.door

import me.vangoo.domain.PathwayBranding
import me.vangoo.domain.valueobjects.RgbColor
import me.vangoo.mysteries.ability.Disguise
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.creature.Creatures
import me.vangoo.mysteries.event.EvidenceLog
import me.vangoo.mysteries.event.Teleported
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Scars
import me.vangoo.mysteries.pathways.door.abilities.AntiDivination
import me.vangoo.mysteries.pathways.door.abilities.horizontal
import me.vangoo.mysteries.pathways.justiciar.Prohibitions
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.item.component.ResolvableProfile
import net.minecraft.world.level.Level
import net.minecraft.world.phys.Vec3
import java.util.UUID
import kotlin.math.abs
import kotlin.math.atan2

/**
 * Where somebody passed through space, and who: the last five minutes of it, for the Door's Spiritual Vision.
 *
 * Every way of passing comes here as one event ([Teleported]): a power, a pearl, a chorus fruit, a portal, an enderman, a
 * command. A blink is a flight and not a teleport, so it records itself.
 *
 * Nothing is written for one who hides from divination ([AntiDivination]) or for a spectator.
 *
 * Either end of a passage knows the other: a Traveller who sees a scar can open it again and go where it leads
 * (`TravellersDoor`).
 */
object Passages {

    class Passage(
        val id: Long, val level: ResourceKey<Level>, val at: Vec3, val yaw: Float, val arrival: Boolean, val tick: Long,
        val who: UUID, val face: ResolvableProfile?, val body: Int,
        /** Where its other end is. */
        val farLevel: ResourceKey<Level>, val far: Vec3,
        /** The pathway of the creature that passed, if it was one: nobody writes down what a creature cast. */
        val pathway: String? = null,
    )

    private val passages = ArrayDeque<Passage>()
    private var ids = 0L

    fun record(event: Teleported) {
        val body = event.body
        if (body is ServerPlayer && (body.isSpectator || AntiDivination.hides(body.uuid))) return
        val face = (body as? ServerPlayer)?.let { Disguise.profileOf(Disguise.wornBy(it.uuid) ?: Disguise.faceOf(it)) }
        val kind = BuiltInRegistries.ENTITY_TYPE.getId(body.type)
        val pathway = Creatures.mindOf(body)?.pathway
        val here = event.from.dimension() == event.to.dimension()
        // A rent is square to the way they went; into another world, to the way they looked.
        val way = horizontal(if (here) event.arrived.subtract(event.left) else body.lookAngle)
        val yaw = atan2(way.z, way.x).toFloat()
        fun add(level: ServerLevel, at: Vec3, arrival: Boolean, farLevel: ServerLevel, far: Vec3) {
            if (passages.size >= CAPACITY) passages.removeFirst()
            passages += Passage(ids++, level.dimension(), at, yaw, arrival, now(), body.uuid, face, kind, farLevel.dimension(), far, pathway)
        }
        add(event.from, event.left, false, event.to, event.arrived)
        add(event.to, event.arrived, true, event.from, event.left)
    }

    /** The warm ones in [level] within [range] of [at], nearest first. */
    fun near(level: ServerLevel, at: Vec3, range: Double): List<Passage> {
        val oldest = now() - Scars.LIFE_TICKS
        while (passages.isNotEmpty() && passages.first().tick < oldest) passages.removeFirst()
        return passages.filter { it.level == level.dimension() && it.at.distanceToSqr(at) <= range * range }
            .sortedBy { it.at.distanceToSqr(at) }
    }

    /**
     * The scar [eye] looks at along [look], no farther than [reach]. Somebody else's before one of [me]'s own: a Traveller
     * leaves a trail of their own steps wherever they fight. The one the gaze goes closest to, of those alike.
     */
    fun gazed(level: ServerLevel, eye: Vec3, look: Vec3, reach: Double, me: UUID): Passage? = near(level, eye, reach + 2)
        .mapNotNull { passage ->
            val aside = GAZED_HEIGHTS.minOf { height ->
                val off = passage.at.add(0.0, height, 0.0).subtract(eye)
                val along = off.dot(look)
                if (along <= 0 || along > reach) Double.MAX_VALUE else off.subtract(look.scale(along)).length()
            }
            if (aside <= GAZE_WIDTH) passage to aside else null
        }
        .minWithOrNull(compareBy({ it.first.who == me }, { it.second }))?.first

    fun scar(passage: Passage): Scars.Scar = Scars.Scar(
        passage.at, passage.yaw, color(passage).packed, (now() - passage.tick).toInt().coerceIn(0, Scars.LIFE_TICKS),
        passage.arrival, passage.face, passage.body,
    )

    /**
     * Whose power opened it: a passing power used just then by whoever passed, or by somebody right there, for a door lets
     * others through too. With no such power it was the End's own way: a pearl, a chorus fruit, a portal.
     */
    fun color(passage: Passage): RgbColor {
        val used = (EvidenceLog.by(passage.who) + EvidenceLog.near(BlockPos.containing(passage.at), POWER_REACH))
            .filter { it.detail?.let(Prohibitions::carries) == true && abs(it.atTick - passage.tick) <= POWER_WINDOW }
            .minByOrNull { abs(it.atTick - passage.tick) }
        return (used?.let { AbilityServices.beyonders.of(it.actorId)?.pathway?.name } ?: passage.pathway)?.let(PathwayBranding::liquidOf) ?: ENDER
    }

    fun reset() = passages.clear()

    private fun now(): Long = AbilityServices.scheduling.tick

    // ponytail: a plain deque scanned linearly, twice a second per Astrologer; index it by chunk if it ever shows in a profile.
    private const val CAPACITY = 2048
    private const val POWER_REACH = 4
    private val GAZED_HEIGHTS = listOf(0.4, 0.8, 1.2, 1.6)
    private const val GAZE_WIDTH = 0.6
    private const val POWER_WINDOW = 12L * TICKS_PER_SECOND
    private val ENDER = RgbColor.of(0xC8, 0x6B, 0xF0)
}
