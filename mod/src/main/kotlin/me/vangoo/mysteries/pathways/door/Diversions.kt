package me.vangoo.mysteries.pathways.door

import me.vangoo.mysteries.event.Commotion
import me.vangoo.mysteries.event.EvidenceLog
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.phys.Vec3

/**
 * Whether anybody is looking elsewhere just now: the Vanishing Trick works only while they are (Door plan §6.4).
 *
 * It need not be the Trickmaster's own doing. A blast, a bolt or a horn close by will do ([Commotion]), and so will
 * anybody's power ([EvidenceLog] keeps those already) — except the Trickmaster's own ones, of which only Distraction counts.
 */
object Diversions {

    private class Noise(val level: ServerLevel, val at: Vec3, val tick: Long)

    private val noises = ArrayDeque<Noise>()

    fun record(event: Commotion) {
        val now = event.level.gameTime
        noises.removeAll { it.level === event.level && now - it.tick > WINDOW_TICKS || it.level.server !== event.level.server }
        noises += Noise(event.level, event.at, now)
    }

    fun open(player: ServerPlayer): Boolean {
        val level = player.level()
        val now = level.gameTime
        return noises.any { it.level === level && now - it.tick <= WINDOW_TICKS && it.at.distanceToSqr(player.position()) <= REACH * REACH } ||
            EvidenceLog.near(player.blockPosition(), REACH, WINDOW_TICKS).any {
                it.kind == EvidenceLog.Trace.POWER && (it.actorId != player.uuid || it.detail == DISTRACTION)
            }
    }

    const val DISTRACTION = "door_flash"
    const val WINDOW_TICKS = 60
    private const val REACH = 16
}
