package me.vangoo.mysteries.client.render

import me.vangoo.mysteries.client.ClientOptions
import me.vangoo.mysteries.client.render.Waters.Companion.ease
import me.vangoo.mysteries.net.payload.TyrantShape.Guide
import me.vangoo.mysteries.pathways.tyrant.SureHand
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.tags.FluidTags
import net.minecraft.util.LightCoordsUtil
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.CollisionContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * What a Seafarer alone sees: the wind that blows past them to where they are bound (Navigation), and the drop that hangs where a
 * thing in their hand would fall ([SureHand]).
 *
 * The wind comes in gusts with a lull after each: a thing that shows the way for half a minute must not stand before the eyes all
 * that time. Each gust finds its own way from where one stands, round what is steep, low over the ground.
 */
object Guides {

    private class Gust(val path: List<Vec3>, val seed: Int) { var age = 0; val long = path.size - 1.0 }

    private var to: Vec3? = null
    private var left = 0
    private var lull = 0
    private val gusts = ArrayList<Gust>()
    private var held = 0f
    private var was = 0f

    fun accept(payload: Guide) {
        to = payload.to
        left = payload.ticks
        lull = 0
    }

    fun clear() {
        to = null
        gusts.clear()
        held = 0f
        was = 0f
    }

    fun tick() {
        val client = Minecraft.getInstance()
        val level = client.level ?: return clear()
        val player = client.player ?: return
        was = held
        val aims = SureHand.has(player) && (SureHand.of(player.mainHandItem) ?: SureHand.of(player.offhandItem)) != null
        held = (held + if (aims) 0.2f else -0.2f).coerceIn(0f, 1f)
        val goal = to
        if (goal != null && --left > GUST_LASTS / 2 && --lull <= 0) {
            way(level, player.position(), goal).takeIf { it.size > 4 }?.let { gusts += Gust(it, left) }
            lull = if (ClientOptions.reducedMotion) 90 else 38
        }
        gusts.removeIf { gust ->
            val front = SPEED * gust.age
            val at = along(gust, front)
            if (front < gust.long) {
                val r = level.random
                // Spray goes with it, and on the water it leaves a wake.
                repeat(2) { Tides.fling(at.add((r.nextDouble() - 0.5) * 1.4, (r.nextDouble() - 0.4) * 1.1, (r.nextDouble() - 0.5) * 1.4), along(gust, front + 1).subtract(at).scale(0.5).add(0.0, 0.05 * r.nextDouble(), 0.0), at.y - 2.5, 0.05 + 0.04 * r.nextDouble()) }
            }
            ++gust.age > gust.long / SPEED + TAIL
        }
    }

    private fun along(gust: Gust, far: Double): Vec3 {
        val s = far.coerceIn(0.0, gust.long)
        val i = floor(s).toInt().coerceAtMost(gust.path.size - 2)
        return gust.path[i].lerp(gust.path[i + 1], s - i)
    }

    /**
     * A way over the ground from behind [from] towards [goal], a place a block: at every step the least steep of the headings that
     * still bring one nearer, so that it goes round a hill and not over it.
     */
    private fun way(level: ClientLevel, from: Vec3, goal: Vec3): List<Vec3> {
        val toward = goal.subtract(from).multiply(1.0, 0.0, 1.0)
        if (toward.lengthSqr() < 1.0) return emptyList()
        val path = ArrayList<Vec3>()
        var at = from
        var turned = 0.0
        path += from.subtract(toward.normalize().scale(BEHIND))
        path += from.subtract(toward.normalize().scale(BEHIND / 2))
        path += from
        while (path.size < REACH) {
            val left = goal.subtract(at).multiply(1.0, 0.0, 1.0)
            if (left.length() < 1.2) break
            val straight = left.normalize()
            val best = HEADINGS.minBy { turn ->
                val next = step(at, straight, turn)
                // Not the next block alone: a slope is felt from afar.
                val climb = (1..3).sumOf { k ->
                    val there = at.add(next.subtract(at).scale(k.toDouble()))
                    val floor = floor(level, there, at.y)
                    if (floor == null) 6.0 / k else ((floor - at.y).coerceAtLeast(0.0) + 0.4 * (at.y - floor - 3).coerceAtLeast(0.0)) / k
                }
                climb + abs(turn) * 1.1 + abs(turn - turned) * 0.5
            }
            turned = best
            at = step(at, straight, best).let { Vec3(it.x, floor(level, it, at.y) ?: (at.y + 1), it.z) }
            path += at
        }
        // Evened out: the wind does not go up stairs.
        val low = path.map { it.y }
        return path.mapIndexed { i, p -> Vec3(p.x, (-2..2).map { low[(i + it).coerceIn(low.indices)] }.average() + 1.15, p.z) }
    }

    private fun step(at: Vec3, straight: Vec3, turn: Double) = at.add(straight.x * cos(turn) - straight.z * sin(turn), 0.0, straight.x * sin(turn) + straight.z * cos(turn))

    private fun floor(level: ClientLevel, at: Vec3, near: Double): Double? {
        val hit = level.clip(ClipContext(Vec3(at.x, near + 2.4, at.z), Vec3(at.x, near - 8, at.z), ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, CollisionContext.empty()))
        return if (hit.isInside) null else if (hit.type == HitResult.Type.MISS) near - 8 else hit.location.y
    }

    // ── Drawing ─────────────────────────────────────────────────────────────

    fun submit(context: LevelRenderContext) {
        val client = Minecraft.getInstance()
        val level = client.level ?: return
        val partial = client.deltaTracker.getGameTimeDeltaPartialTick(false)
        for (gust in gusts) blow(context, level, gust, partial)
        aim(context, level, partial)
    }

    private fun blow(context: LevelRenderContext, level: ClientLevel, gust: Gust, partial: Float) {
        val age = gust.age + partial
        val front = SPEED * age
        val camera = context.levelState().cameraRenderState.pos
        val middle = along(gust, front.coerceAtMost(gust.long))
        val light = LightCoordsUtil.getLightCoords(level, BlockPos.containing(middle))
        val winds = Winds(context, level, light)
        val there = (1 - ease((front - gust.long + 2) / 6)).toFloat()
        val (from, to) = (front - LONG).coerceAtLeast(0.0) to front.coerceIn(0.5, gust.long)
        if (to > from + 0.5) winds.streaks({ q -> along(gust, from + (to - from) * q) }, STREAKS, 0.95, 0.075f, age, there, gust.seed)
        val way = gust.path.last().subtract(gust.path.first()).multiply(1.0, 0.0, 1.0).normalize()
        winds.litter({ q -> along(gust, gust.long * q) }, way, gust.long, SPEED, 44, age, lift = 1.3, drag = 3.4, seed = gust.seed)
        winds.submit()
        // Ripples over water it has gone across.
        val waters = Waters(middle, camera)
        var wet = false
        for (i in 1 until gust.path.size - 1) {
            val since = age - i / SPEED
            if (since !in 0.0..RIPPLES) continue
            val p = gust.path[i]
            val top = floor(level, p, p.y) ?: continue
            if (!level.getFluidState(BlockPos.containing(p.x, top - 0.1, p.z)).`is`(FluidTags.WATER)) continue
            wet = true
            val side = gust.path[i + 1].subtract(gust.path[i - 1]).cross(Vec3(0.0, 1.0, 0.0)).normalize()
            val half = 0.35 + 0.05 * since
            waters.froth(7, { k -> val x = (k / 3.0 - 1); Vec3(p.x, top + 0.02, p.z).add(side.scale(x * half * 2)).add(way.scale(0.35 * (1 - x * x) + 0.03 * since)) }, { way.scale(-0.12) }) { k -> 1.2 * (1 - since / RIPPLES) * ease(1 - abs(k / 3.0 - 1)) + 0.1 }
        }
        if (wet) waters.submit(context.poseStack(), context.submitNodeCollector(), camera, light)
    }

    /** Where what is in the hand would come down: a drop hangs there, and rings go out from under it. */
    private fun aim(context: LevelRenderContext, level: ClientLevel, partial: Float) {
        val much = was + (held - was) * partial
        val player = Minecraft.getInstance().player ?: return
        val flight = SureHand.of(player.mainHandItem) ?: SureHand.of(player.offhandItem) ?: return
        if (much <= 0.02f || player.isSpectator) return
        val camera = context.levelState().cameraRenderState.pos
        val age = (player.tickCount + partial).toDouble()
        val mark = SureHand.mark(player)
        val hit = if (mark == null) fall(level, player.getEyePosition(partial), player.getViewXRot(partial), player.getViewYRot(partial), flight) ?: return else null
        val at = mark?.getPosition(partial)?.add(0.0, mark.bbHeight + 0.42, 0.0) ?: hit!!.first
        val side = hit?.second ?: Vec3(0.0, 1.0, 0.0)
        // The same to the eye from near and from afar.
        val size = (0.055 + 0.011 * at.distanceTo(camera)).coerceAtMost(0.3) * ease(much.toDouble())
        val hang = at.add(side.scale(size * (1.9 + 0.35 * sin(age * 0.16))))
        val light = LightCoordsUtil.getLightCoords(level, BlockPos.containing(hang))
        Waters(at, camera).apply {
            globe(hang, size, age, tall = 1.15, thin = 0.35)
            strand(List(4) { hang.add(0.0, size * (0.7 + it * 0.45), 0.0) }, age, froth = { 0.4 }) { q -> size * 0.5 * (1 - q) }
            if (mark == null) for (k in 0..1) {
                val t = (age / 26 + k * 0.5).let { it - floor(it) }
                val (a, b) = if (abs(side.y) > 0.5) Vec3(1.0, 0.0, 0.0) to Vec3(0.0, 0.0, 1.0) else Vec3(-side.z, 0.0, side.x) to Vec3(0.0, 1.0, 0.0)
                val r = size * (1.2 + 3.6 * t)
                froth(19, { i -> val turn = -2 * PI * i / 18; at.add(side.scale(0.03)).add(a.scale(cos(turn) * r)).add(b.scale(sin(turn) * r)) }, { i -> val turn = -2 * PI * i / 18; a.scale(cos(turn)).add(b.scale(sin(turn))).scale(size * 0.5) }) { 1.3 * (1 - t) }
            }
        }.submit(context.poseStack(), context.submitNodeCollector(), camera, light, 0.95f)
    }

    /** The flight of a thing thrown now, step by step as the game will take it: where it strikes and which way that faces. */
    private fun fall(level: ClientLevel, eye: Vec3, pitch: Float, yaw: Float, flight: SureHand.Throw): Pair<Vec3, Vec3>? {
        // What is thrown over the look goes up more than it goes on: the game turns only its height.
        val flat = Vec3.directionFromRotation(pitch, yaw)
        var way = Vec3(flat.x, -sin(Math.toRadians(pitch - flight.over.toDouble())), flat.z).normalize().scale(flight.speed)
        var at = eye.add(0.0, -0.1, 0.0)
        repeat(160) {
            way = way.add(0.0, -flight.gravity, 0.0).scale(flight.drag)
            val next = at.add(way)
            val hit = level.clip(ClipContext(at, next, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()))
            if (hit.type != HitResult.Type.MISS) return hit.location to hit.direction.unitVec3
            at = next
        }
        return null
    }

    private const val SPEED = 0.8
    private const val REACH = 26
    private const val BEHIND = 3.0
    private const val LONG = 7.0
    private const val STREAKS = 7
    private const val TAIL = 26
    private const val RIPPLES = 22.0
    private const val GUST_LASTS = 40
    private val HEADINGS = doubleArrayOf(0.0, 0.35, -0.35, 0.7, -0.7, 1.05, -1.05, 1.4, -1.4)
}
