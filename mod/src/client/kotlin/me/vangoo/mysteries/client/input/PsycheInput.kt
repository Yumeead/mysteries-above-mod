package me.vangoo.mysteries.client.input

import me.vangoo.mysteries.pathways.visionary.Psyche
import net.minecraft.client.Minecraft
import net.minecraft.client.player.ClientInput
import net.minecraft.world.entity.player.Input
import net.minecraft.world.phys.Vec2
import net.minecraft.world.phys.Vec3
import kotlin.math.cos
import kotlin.math.sin

/**
 * The client half of a Visionary's sway on the local player's mind ([Psyche.Sway]), applied right after the keys are
 * read, as [RestraintInput] is:
 * - **frenzy** — no crouching: a frenzied mind does not think to cover itself;
 * - **avoid** — no step towards the dragon's caster: whatever part of the step leads there is taken out.
 */
object PsycheInput {

    @JvmStatic
    fun apply(input: ClientInput) {
        val player = Minecraft.getInstance().player ?: return
        val sway = player.getAttached(Psyche.SWAY) ?: return
        val keys = input.keyPresses
        when (sway.kind) {
            Psyche.Sway.Kind.FRENZY -> if (keys.shift()) {
                input.keyPresses = Input(keys.forward(), keys.backward(), keys.left(), keys.right(), keys.jump(), false, keys.sprint())
            }
            Psyche.Sway.Kind.AVOID -> {
                val from = player.level().getEntity(sway.entity) ?: return
                val toward = from.position().subtract(player.position()).multiply(1.0, 0.0, 1.0)
                if (toward.lengthSqr() < 1e-4) return
                val world = toWorld(input.moveVector, player.yRot)
                val dot = world.dot(toward.normalize())
                if (dot <= 0) return
                input.moveVector = toLocal(world.subtract(toward.normalize().scale(dot)), player.yRot)
                player.isSprinting = false
            }
        }
    }

    /** The step the keys ask for, along the ground: vanilla's own turn of `(strafe, forward)` by the yaw. */
    private fun toWorld(move: Vec2, yaw: Float): Vec3 {
        val r = Math.toRadians(yaw.toDouble())
        return Vec3(move.x * cos(r) - move.y * sin(r), 0.0, move.y * cos(r) + move.x * sin(r))
    }

    private fun toLocal(world: Vec3, yaw: Float): Vec2 {
        val r = Math.toRadians(yaw.toDouble())
        return Vec2((world.x * cos(r) + world.z * sin(r)).toFloat(), (-world.x * sin(r) + world.z * cos(r)).toFloat())
    }
}
