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
 * - **follow** — a song leads the feet to whoever sings: they walk and hop there by themselves, and one's own keys only hold back;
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
            Psyche.Sway.Kind.FOLLOW -> {
                val toward = (player.level().getEntity(sway.entity) ?: return).position().subtract(player.position()).multiply(1.0, 0.0, 1.0)
                val pull = if (toward.lengthSqr() < NEAR * NEAR) Vec3.ZERO else toward.normalize().scale(PULL)
                val world = toWorld(input.moveVector, player.yRot).scale(OWN).add(pull)
                input.moveVector = toLocal(if (world.lengthSqr() > 1) world.normalize() else world, player.yRot)
                // A step in the way does not stop them.
                input.keyPresses = Input(keys.forward(), keys.backward(), keys.left(), keys.right(), keys.jump() || player.horizontalCollision && player.onGround() && pull != Vec3.ZERO, false, false)
                player.isSprinting = false
            }
            // Those are for the eyes and not for the feet (`Songs`).
            Psyche.Sway.Kind.TURN, Psyche.Sway.Kind.SHADOWS -> Unit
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

    /** How hard a song leads, what is left of one's own will against it, and how near to the singer it lets one stand. */
    private const val PULL = 0.9
    private const val OWN = 0.55
    private const val NEAR = 2.2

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
