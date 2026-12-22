package me.vangoo.mysteries.client.render

import me.vangoo.domain.PathwayBranding
import me.vangoo.mysteries.client.beyonder.ClientMemory
import me.vangoo.mysteries.effect.ModParticles
import me.vangoo.mysteries.pathways.visionary.Visionary
import net.minecraft.client.Minecraft
import net.minecraft.core.particles.ColorParticleOption
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.phys.Vec3

/**
 * The dream thread (Visionary plan, §8.10): a place pinned in the book's «Пам'ять» — someone's home, the grave they
 * last fell at — and pale thoughts swim from the Visionary towards it, a little ahead and at eye height, the way a fish
 * shows the current. Nothing on the screen points: the world itself leads.
 *
 * Client-only, so only the one who remembers sees it. In another dimension the thread waits; within [ARRIVED] of the
 * place it is let go with a chime.
 */
object DreamThread {

    private var clock = 0

    fun tick() {
        val place = ClientMemory.pinned ?: return
        val client = Minecraft.getInstance()
        val player = client.player ?: return
        val level = client.level ?: return
        if (level.dimension().identifier().toString() != place.dimension) return
        val target = Vec3.atCenterOf(place.pos)
        val to = target.subtract(player.position()).let { Vec3(it.x, 0.0, it.z) }
        if (to.length() < ARRIVED) {
            ClientMemory.pinned = null
            player.playSound(SoundEvents.AMETHYST_BLOCK_RESONATE, 0.6f, 1.4f)
            return
        }
        if (clock++ % PERIOD != 0) return
        val heading = to.normalize()
        val option = ColorParticleOption.create(ModParticles.MIND_MOTE, OPAQUE or PathwayBranding.liquidOf(Visionary.NAME).packed)
        repeat(PER_PULSE) {
            val ahead = LEAD_MIN + level.random.nextDouble() * (LEAD_MAX - LEAD_MIN)
            val side = (level.random.nextDouble() - 0.5) * SPREAD
            val at = player.eyePosition.add(heading.scale(ahead)).add(-heading.z * side, -0.3 + level.random.nextDouble() * 0.5, heading.x * side)
            level.addParticle(option, at.x, at.y, at.z, heading.x, 0.0, heading.z)
        }
    }

    private const val PERIOD = 6
    private const val PER_PULSE = 2
    private const val LEAD_MIN = 1.5
    private const val LEAD_MAX = 6.0
    private const val SPREAD = 1.2
    private const val ARRIVED = 6.0
    private const val OPAQUE = 0xFF shl 24
}
