package me.vangoo.mysteries.client.render

import me.vangoo.mysteries.net.payload.WorldEffectPayload.Trick
import me.vangoo.mysteries.pathways.door.abilities.AntiDivination
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.world.entity.Entity
import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * The two moments an Anti-Divination is seen at all: five tiny dark doors shut round the head as it goes on
 * ([Trick.Kind.SEALED], for everyone near), and the eye of a diviner opening over the one it hides ([Trick.Kind.EYE], for
 * them alone).
 */
object Hidings {

    private class Shown(val payload: Trick) {
        var age = 0
    }

    private val shown = ArrayList<Shown>()

    fun accept(payload: Trick) {
        shown.removeAll { it.payload.kind == payload.kind && it.payload.entity == payload.entity }
        shown += Shown(payload)
    }

    fun tick() {
        shown.removeAll { ++it.age > it.payload.ticks }
    }

    fun clear() = shown.clear()

    fun submit(context: LevelRenderContext) {
        if (shown.isEmpty()) return
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val camera = context.levelState().cameraRenderState.pos
        val partial = mc.deltaTracker.getGameTimeDeltaPartialTick(false)
        val out = Panes(camera)
        for (one in shown) {
            val age = one.age + partial
            if (one.payload.kind == Trick.Kind.EYE) eye(out, camera, one.payload, age)
            else level.getEntity(one.payload.entity)?.let { doors(out, camera, it, age, partial) }
        }
        out.submit(context)
    }

    // ── Five doors ─────────────────────────────────────────────────────────────

    private fun doors(out: Panes, camera: Vec3, body: Entity, age: Float, partial: Float) {
        val head = body.getEyePosition(partial)
        // One's own head is not seen: the doors go in an arc before the eyes, over the line of sight.
        val own = Whips.firstPerson(body)
        val yaw = Math.toRadians(body.getViewYRot(partial).toDouble())
        for (i in 0 until AntiDivination.DOORS) {
            val shut = (AntiDivination.SHUT_FROM + i * AntiDivination.SHUT_EVERY).toFloat()
            val come = smooth(span(age, i * 1f, i + 4f))
            val gone = span(age, shut + 9f, shut + 17f)
            if (come * (1 - gone) <= 0f) continue
            val angle = yaw + if (own) (i - 2) * 0.36 else i * 2 * PI / AntiDivination.DOORS
            val out_ = Vec3(-sin(angle), 0.0, cos(angle))
            // Round somebody's head they are half turned to whoever looks: edge-on a door is only a line.
            val face = if (own) out_ else out_.add(Vec3(camera.x - head.x, 0.0, camera.z - head.z).normalize().scale(0.9)).normalize()
            val across = Vec3(-face.z, 0.0, face.x)
            val reach = (if (own) OWN_REACH else REACH) + 0.12 * (1 - come)
            val foot = head.add(out_.scale(reach)).add(0.0, if (own) OWN_LIFT else -DOOR_TALL * PX / 2, 0.0)
            door(out, foot, across, out_, span(age, shut - 3f, shut), come * (1 - gone), 1 - span(age, shut, shut + 7f), age >= shut, age)
        }
    }

    /** One door six pixels wide: the dark between places in it, and two leaves that slide together and stay so. */
    private fun door(out: Panes, foot: Vec3, across: Vec3, away: Vec3, closed: Float, alpha: Float, struck: Float, shut: Boolean, age: Float) {
        val up = Vec3(0.0, 1.0, 0.0)
        for (row in 0 until DOOR_TALL) for (col in -DOOR_HALF - 1..DOOR_HALF) {
            // An arch: the two top rows are narrower.
            val half = if (row == DOOR_TALL - 1) DOOR_HALF - 2 else if (row == DOOR_TALL - 2) DOOR_HALF - 1 else DOOR_HALF
            val x = col + 0.5
            if (abs(x) > half + 1) continue
            val at = foot.add(across.scale(x * PX)).add(0.0, (row + 0.5) * PX, 0.0)
            val rim = abs(x) > half || row == DOOR_TALL - 1 || row == DOOR_TALL - 2 && abs(x) > half - 1
            // The leaves come in from the jambs: quick, and dead still where they meet.
            val leaf = abs(x) > half * (1 - closed * closed)
            val argb = when {
                // The click: for a moment the outline is light, and then it is dark like the rest.
                rim -> argbOf(if (shut) blend(0x2B3B52, 0x9BE9F5, struck) else 0x4FA9BC, alpha * (if (shut) 0.6f + 0.4f * struck else 0.9f))
                leaf -> argbOf(if (abs(x) < 1) 0x080B14 else 0x182234, alpha * 0.96f)
                else -> argbOf(if (Doors.roll(row, col + 9) > 0.86f && sin(age * 0.4f + row) > -0.4f) 0xE8FCFF else 0x05060D, alpha * 0.96f)
            }
            out.cell(at, across, up, PX * 1.002, argb)
        }
    }

    // ── The eye ────────────────────────────────────────────────────────────────

    /** An eye made of the night in the ball: it opens, looks, finds nothing or everything, and shuts. */
    private fun eye(out: Panes, camera: Vec3, payload: Trick, age: Float) {
        val open = smooth(span(age, 0f, 9f)) * (1 - smooth(span(age, payload.ticks - 9f, payload.ticks.toFloat())))
        if (open <= 0f) return
        val facing = Facing(payload.at, camera)
        // It searches: a glance aside, and then straight at whoever it is over.
        val glance = (2.4f * sin(age * 0.33f) * (1 - span(age, 14f, 20f)))
        for (col in -EYE_HALF until EYE_HALF) {
            val x = col + 0.5f
            val lid = (1 - (x / EYE_HALF) * (x / EYE_HALF)) * EYE_TALL
            val now = lid * open
            for (row in -EYE_TALL - 1..EYE_TALL) {
                val y = row + 0.5f
                if (abs(y) > lid + 1) continue
                val at = payload.at.add(facing.right.scale(x * EYE_PX.toDouble())).add(facing.up.scale(y * EYE_PX.toDouble()))
                val from = kotlin.math.sqrt((x - glance) * (x - glance) + y * y)
                val argb = when {
                    abs(y) > now + 1 -> continue
                    abs(y) > now -> argbOf(0x6A5BD0, 0.95f * open)
                    from < 1.6f -> argbOf(0x000000, 1f)
                    from < 4.1f -> argbOf(blend(0x9FEFFF, 0x3C6FD8, span(from, 1.6f, 4.1f)), 0.95f * open)
                    Doors.roll(col + 40, row + 40) > 0.93f -> argbOf(0xE8FCFF, 0.8f * open)
                    else -> argbOf(0x080A1A, 0.94f * open)
                }
                out.cell(at, facing.right, facing.up, EYE_PX * 1.002, argb)
            }
        }
    }

    private const val PX = 0.034
    private const val DOOR_HALF = 3
    private const val DOOR_TALL = 12
    private const val REACH = 0.62
    private const val OWN_REACH = 1.42
    private const val OWN_LIFT = 0.12

    private const val EYE_PX = 0.05f
    private const val EYE_HALF = 12
    private const val EYE_TALL = 6
}
