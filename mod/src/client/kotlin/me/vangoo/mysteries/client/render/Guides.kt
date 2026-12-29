package me.vangoo.mysteries.client.render

import me.vangoo.mysteries.client.render.Waters.Companion.ease
import me.vangoo.mysteries.net.payload.TyrantShape.Guide
import me.vangoo.mysteries.pathways.tyrant.SureHand
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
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
 * What a Seafarer alone sees: the wind that shows them the way (Navigation; [Breeze] is how it looks, and here it finds its way
 * round what is steep), and the drop that hangs where a thing in their hand would fall ([SureHand]).
 */
object Guides {

    private var held = 0f
    private var was = 0f

    fun accept(payload: Guide) = Breeze.blow(payload.to, payload.ticks)

    fun clear() {
        Breeze.clear()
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
        Breeze.tick(level, player)
    }

    /** Which way to set out from [from] so as to come to [goal], level: the heading of the first blocks of [way]. */
    internal fun toward(level: ClientLevel, from: Vec3, goal: Vec3): Vec3? {
        val path = way(level, from, goal)
        if (path.size < 2) return null
        return path[minOf(AHEAD, path.size - 1)].subtract(from).multiply(1.0, 0.0, 1.0).takeIf { it.lengthSqr() > 0.25 }?.normalize()
    }

    /**
     * A way over the ground from [from] towards [goal], a place a block: at every step the least steep of the headings that
     * still bring one nearer, so that it goes round a hill and not over it.
     */
    private fun way(level: ClientLevel, from: Vec3, goal: Vec3): List<Vec3> {
        val toward = goal.subtract(from).multiply(1.0, 0.0, 1.0)
        if (toward.lengthSqr() < 1.0) return emptyList()
        val path = ArrayList<Vec3>()
        var at = from
        var turned = 0.0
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
        return path
    }

    private fun step(at: Vec3, straight: Vec3, turn: Double) = at.add(straight.x * cos(turn) - straight.z * sin(turn), 0.0, straight.x * sin(turn) + straight.z * cos(turn))

    internal fun floor(level: ClientLevel, at: Vec3, near: Double): Double? {
        val hit = level.clip(ClipContext(Vec3(at.x, near + 2.4, at.z), Vec3(at.x, near - 8, at.z), ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, CollisionContext.empty()))
        return if (hit.isInside) null else if (hit.type == HitResult.Type.MISS) near - 8 else hit.location.y
    }

    // ── Drawing ─────────────────────────────────────────────────────────────

    fun submit(context: LevelRenderContext) {
        val client = Minecraft.getInstance()
        val level = client.level ?: return
        val partial = client.deltaTracker.getGameTimeDeltaPartialTick(false)
        Breeze.submit(context, level, partial)
        aim(context, level, partial)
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

    private const val REACH = 14
    private const val AHEAD = 9
    private val HEADINGS = doubleArrayOf(0.0, 0.35, -0.35, 0.7, -0.7, 1.05, -1.05, 1.4, -1.4)
}
