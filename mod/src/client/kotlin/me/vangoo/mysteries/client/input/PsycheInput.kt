package me.vangoo.mysteries.client.input

import me.vangoo.mysteries.pathways.visionary.Psyche
import net.minecraft.client.Minecraft
import net.minecraft.client.player.ClientInput
import net.minecraft.util.Mth
import net.minecraft.world.entity.player.Input
import net.minecraft.world.phys.Vec2
import net.minecraft.world.phys.Vec3
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * The client half of a Visionary's sway on the local player's mind ([Psyche.Sway]), applied right after the keys are
 * read, as [RestraintInput] is:
 * - **frenzy** — no crouching: a frenzied mind does not think to cover itself;
 * - **avoid** — no step towards the dragon's caster: whatever part of the step leads there is taken out;
 * - **walk** — the game takes the controls: the body turns to the place a cue named and walks there, until the player
 *   resists with a key of their own;
 * - **follow** — the same, after a body rather than to a place, keeping a few blocks behind it.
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
            Psyche.Sway.Kind.WALK, Psyche.Sway.Kind.FOLLOW -> {
                // Any key of one's own is resistance, and it wins for as long as it is held.
                if (input.moveVector != Vec2.ZERO || keys.jump() || keys.shift()) return
                val goal = if (sway.kind == Psyche.Sway.Kind.WALK) Vec3.atBottomCenterOf(sway.at) else player.level().getEntity(sway.entity)?.position() ?: return
                val toward = goal.subtract(player.position()).multiply(1.0, 0.0, 1.0)
                val arrived = if (sway.kind == Psyche.Sway.Kind.WALK) ARRIVED else BEHIND
                if (toward.lengthSqr() < arrived * arrived) return
                // The game has the controls: the body turns to the place and walks there, over a step if one is in the way.
                val heading = Math.toDegrees(atan2(-toward.x, toward.z)).toFloat()
                player.yRot = Mth.approachDegrees(player.yRot, heading, TURN)
                val climb = player.horizontalCollision && player.onGround()
                input.keyPresses = Input(true, false, false, false, climb, false, false)
                input.moveVector = Vec2(0f, 1f)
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

    /** Degrees a tick the body turns towards the place: a walk, not a snap. */
    private const val TURN = 12f
    private const val ARRIVED = 1.2
    private const val BEHIND = 3.0
}
