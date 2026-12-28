package me.vangoo.mysteries.client.render

import me.vangoo.mysteries.client.render.Waters.Companion.ease
import me.vangoo.mysteries.net.payload.TyrantShape.Stream
import me.vangoo.mysteries.net.payload.TyrantShape.Wash
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.util.LightCoordsUtil
import net.minecraft.world.entity.Entity
import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** The Seafarer's living water: it climbs a body from the feet to the head and runs off it, or goes over the ground and leaves it clean. */
object Streams {

    private class Climb(val told: Stream) { var age = 0 }
    private class Clean(val told: Wash) { var age = 0 }

    private val climbs = ArrayList<Climb>()
    private val cleans = ArrayList<Clean>()

    fun accept(payload: Stream) { climbs.removeIf { it.told.body == payload.body }; climbs += Climb(payload) }

    fun accept(payload: Wash) {
        val level = Minecraft.getInstance().level ?: return
        if (payload.old) Damp.spread(level, payload.at, payload.side, Wash.RADIUS, 2.0) else cleans += Clean(payload)
    }

    fun clear() {
        climbs.clear()
        cleans.clear()
    }

    fun tick() {
        val level = Minecraft.getInstance().level ?: return clear()
        climbs.removeIf { climb ->
            val body = level.getEntity(climb.told.body)
            val since = climb.age % ROUND
            if (body != null && climb.age < climb.told.ticks) {
                for (k in 0..11) Damp.touch(level, body.x + cos(k * PI / 6) * 0.55, body.z + sin(k * PI / 6) * 0.55, body.y, 0.7f, flows = true)
                // It has come to the top, and falls off all round.
                if (since in Stream.CLIMB - 2..Stream.CLIMB + 8 && !Whips.firstPerson(body)) repeat(5) {
                    val a = level.random.nextDouble() * 2 * PI
                    val r = body.bbWidth * 0.5
                    Tides.fling(Vec3(body.x + cos(a) * r, body.y + body.bbHeight * (0.85 + 0.2 * level.random.nextDouble()), body.z + sin(a) * r), Vec3(cos(a) * 0.05, 0.07 * level.random.nextDouble(), sin(a) * 0.05), body.y - 0.2, 0.05 + 0.05 * level.random.nextDouble())
                }
            }
            ++climb.age > climb.told.ticks || body == null
        }
        cleans.removeIf { clean ->
            val far = Wash.RADIUS * ease(clean.age / 12.0)
            if (clean.age <= 14) {
                Damp.spread(level, clean.told.at, clean.told.side, far.coerceAtLeast(0.4), 2.5)
                rim(level, clean, far)
            }
            ++clean.age > CLEANS
        }
    }

    /** Drops thrown up along its edge as it goes. */
    private fun rim(level: ClientLevel, clean: Clean, far: Double) {
        val r = level.random
        val (aside, up) = plane(clean.told.side)
        repeat(9) {
            val a = r.nextDouble() * 2 * PI
            val out = aside.scale(cos(a)).add(up.scale(sin(a)))
            Tides.fling(clean.told.at.add(out.scale(far * 0.9)).add(clean.told.side.scale(0.1)), out.scale(0.06 + 0.06 * r.nextDouble()).add(clean.told.side.scale(0.08 + 0.1 * r.nextDouble())), clean.told.at.y - 4, 0.05 + 0.06 * r.nextDouble())
        }
    }

    private fun plane(side: Vec3): Pair<Vec3, Vec3> = if (abs(side.y) > 0.5) Vec3(1.0, 0.0, 0.0) to Vec3(0.0, 0.0, 1.0) else Vec3(-side.z, 0.0, side.x) to Vec3(0.0, 1.0, 0.0)

    fun submit(context: LevelRenderContext) {
        if (climbs.isEmpty() && cleans.isEmpty()) return
        val client = Minecraft.getInstance()
        val level = client.level ?: return
        val camera = context.levelState().cameraRenderState.pos
        val partial = client.deltaTracker.getGameTimeDeltaPartialTick(false)
        fun light(at: Vec3) = LightCoordsUtil.getLightCoords(level, BlockPos.containing(at))
        for (climb in climbs) {
            val body = level.getEntity(climb.told.body) ?: continue
            val feet = body.getPosition(partial)
            Waters(feet, camera).apply { climb(this, body, feet, climb, partial) }.submit(context.poseStack(), context.submitNodeCollector(), camera, light(feet.add(0.0, 1.0, 0.0)))
        }
        for (clean in cleans) {
            val age = (clean.age + partial).toDouble()
            val there = (1 - ease((age - 16) / (CLEANS - 18.0))).toFloat()
            val at = clean.told.at
            val side = clean.told.side
            val waters = Waters(at, camera)
            if (side.y > 0.5) {
                val ground = Tides.Ground(level, at.y)
                waters.pool(at, Wash.RADIUS * 0.96, age * 2, ease(age / 12), 3, ground::at)
            }
            waters.submit(context.poseStack(), context.submitNodeCollector(), camera, light(at.add(side.scale(0.5))), there)
        }
    }

    /** Round after round: the strands wind up the body, each its head foaming and its tail thin; the first round is the fullest. */
    private fun climb(waters: Waters, body: Entity, feet: Vec3, climb: Climb, partial: Float) {
        val age = (climb.age + partial).toDouble()
        val own = Whips.firstPerson(body)
        val round = (age / ROUND).toInt()
        if (round * ROUND + 22 > climb.told.ticks) return
        val since = age - round * ROUND
        val much = if (round == 0) 1.0 else 0.72
        // Before one's own eyes it stops at the breast, and stands off far enough to be seen there.
        val top = body.bbHeight * if (own) 0.8 else 1.04
        val (head, tail) = ease(since / Stream.CLIMB) to ease((since - 7) / (Stream.CLIMB + 3))
        if (head - tail < 0.03) return
        for (k in 0 until STRANDS) {
            val path = List(16) { i ->
                val q = tail + (head - tail) * i / 15.0
                val a = k * 2 * PI / STRANDS + q * 5.2 + round * 0.8
                // In at the waist, over the shoulders, and together at the crown.
                val r = (body.bbWidth * 0.5 + 0.1 + if (own) 0.45 else 0.0) * (1 + 0.12 * sin(q * 6)) * (1 - 0.45 * ease((q - 0.85) / 0.15))
                feet.add(cos(a) * r, 0.05 + top * q, sin(a) * r)
            }
            waters.strand(path, age, run = 0.3, froth = { q -> 0.05 + 0.6 * q * q * q }) { q -> (if (own) 0.075 else 0.125) * much * sin(PI * (0.05 + 0.85 * q)) * (0.55 + 0.45 * q) }
        }
        // What it rises from.
        val ground = Tides.Ground(Minecraft.getInstance().level ?: return, feet.y)
        if (round == 0 && !body.isInWater) waters.pool(feet, 0.85, age, ease(age / 5) * (1 - ease((age - 12) / 12)), body.id, ground::at)
    }

    private const val ROUND = 34
    private const val STRANDS = 4
    private const val CLEANS = 44
}
