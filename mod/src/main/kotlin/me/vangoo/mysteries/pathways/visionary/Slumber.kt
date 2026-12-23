package me.vangoo.mysteries.pathways.visionary

import net.minecraft.core.BlockPos
import net.minecraft.world.entity.LivingEntity
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * A hypnotic sleep: a body lying asleep where it stood, with no bed under it (Visionary plan, §6.10, spike 0(d)).
 *
 * Vanilla wakes such a sleeper three ways, and each is answered by a hook that asks [isBedless]: `LivingEntity.tick`
 * the very next tick, finding no bed (`BedlessSleepMixin`); `Player.tick` by day, by the bed rule
 * (`BedlessPlayerSleepMixin`); and the sleeper's own client opens the "Leave Bed" screen (`BedlessSleepScreenMixin`).
 * A blow still wakes them: `hurtServer` stops anyone's sleep, and so does vanilla here.
 *
 * Such a sleep never counts towards skipping the night: it is not the sleeper's own choice.
 */
object Slumber {

    private val bodies: MutableSet<UUID> = ConcurrentHashMap.newKeySet()

    @JvmStatic
    fun isBedless(id: UUID): Boolean = id in bodies

    /** [body] lies down asleep on the ground where it stands. */
    fun fallAsleep(body: LivingEntity) {
        bodies += body.uuid
        body.startSleeping(ground(body))
    }

    /**
     * The block [body] will lie on: the one that holds it up, or the first below it if it was in the air. Over a chasm
     * there is none near, and it sleeps where it is. How high on that block it lies, `BedlessSleepMixin` says.
     */
    private fun ground(body: LivingEntity): BlockPos {
        val level = body.level()
        return generateSequence(body.onPos) { it.below() }.take(DROP).firstOrNull {
            val state = level.getBlockState(it)
            !state.fluidState.isEmpty || !state.getCollisionShape(level, it).isEmpty
        } ?: body.blockPosition()
    }

    /** Wakes [body] if it still sleeps this sleep; a sleep in a real bed is left alone. */
    fun wake(body: LivingEntity) {
        if (!bodies.remove(body.uuid)) return
        if (body.isSleeping) body.stopSleeping()
    }

    private const val DROP = 16
}
