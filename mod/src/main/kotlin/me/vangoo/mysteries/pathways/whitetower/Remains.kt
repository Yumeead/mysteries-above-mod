package me.vangoo.mysteries.pathways.whitetower

import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.creature.Creatures
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.TowerPayload
import me.vangoo.mysteries.pathways.death.DeathTraces
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.Vec3
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

/**
 * What is left of a Beyonder for a Polymath to study (plan, §7.7): the powers that never show themselves, for they are not used
 * but simply are, sit in the organs of a body and leave it only under the knife ([abilities.Analysis]).
 *
 * How long a body lies, and whether it has stood up since, is [DeathTraces]' to say; here is only what was in it. A Polymath
 * sees it as a cast, and only while there is something in it they do not know.
 */
internal object Remains {

    /** [at] is the ground under the middle of it, whatever it died over; its head is to the side it fell to from [yaw]. */
    class Body(val id: Int, val at: Vec3, val yaw: Float, val passives: List<String>, val level: Int, val source: Library.Source, val died: Long)

    private val bodies = HashMap<UUID, Body>()

    fun install() {
        ServerLivingEntityEvents.AFTER_DEATH.register { entity, _ -> keep(entity) }
    }

    fun reset() = bodies.clear()

    private fun keep(body: LivingEntity) {
        val level = body.level() as? ServerLevel ?: return
        val passives = Nature.passives(body)
        if (passives.isEmpty()) return
        val now = AbilityServices.scheduler.tick
        bodies.values.removeIf { now - it.died > DeathTraces.CORPSE_TICKS }
        val from = body.position().add(0.0, 0.1, 0.0)
        val ground = level.clip(ClipContext(from, from.add(0.0, -FALL, 0.0), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, body)).location
        // As vanilla lets a body fall: over its side, the feet where they stood.
        val yaw = Math.toRadians(body.yBodyRot.toDouble())
        val middle = ground.add(Vec3(cos(yaw), 0.0, sin(yaw)).scale(body.bbHeight / 2.0))
        bodies[body.uuid] = Body(body.id, middle, body.yBodyRot, passives, AbilityServices.beyonders.of(body.uuid)?.sequenceLevel ?: Creatures.sequenceOf(body) ?: return, Library.sourceFrom(body), now)
    }

    /** The bodies within [radius] of [reader] with something in them that is new to them. */
    private fun near(reader: ServerPlayer, radius: Double): List<Body> {
        return DeathTraces.corpses(reader.level().dimension(), reader.position(), radius, reader.uuid).distinctBy { it.victimId }.mapNotNull { bodies[it.victimId] }
            .filter { body -> body.passives.any { (Library.of(reader)[it] ?: Library.Degree.SEEN) < Library.Degree.UNDERSTOOD } }
    }

    /** The body [reader] stands over and looks at. */
    fun before(reader: ServerPlayer, look: Vec3): Body? = near(reader, REACH)
        .map { it to it.at.add(0.0, 0.2, 0.0).subtract(reader.eyePosition) }
        .filter { (_, to) -> to.dot(look) > 0 && to.cross(look).length() < WIDE }
        .minByOrNull { (_, to) -> to.cross(look).length() }?.first

    /** Told anew every second: the client lets go of what it no longer hears of. */
    fun show(reader: ServerPlayer) {
        val seen = near(reader, SEEN).take(TowerPayload.Remains.MOST).map { TowerPayload.Lying(it.id, it.source.type, it.at, it.yaw, it.source.face) }
        if (seen.isNotEmpty()) ModChannels.TOWER.sendTo(listOf(reader), TowerPayload.Remains(seen))
    }

    private const val REACH = 5.0
    /** A body lies long: its head and its feet are it too. */
    private const val WIDE = 1.1
    private const val SEEN = 32.0
    private const val FALL = 48.0
}
