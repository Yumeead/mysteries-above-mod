package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import me.vangoo.mysteries.client.net.sendToServer
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.TowerChoicePayload
import me.vangoo.mysteries.net.payload.TowerPayload.Heap
import me.vangoo.mysteries.net.payload.TowerPayload.Puzzle
import me.vangoo.mysteries.net.payload.TowerPayload.Puzzled
import me.vangoo.mysteries.net.payload.TowerPayload.Undone
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.CameraType
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.util.LightCoordsUtil
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.Vec3
import org.joml.Vector3f
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * How a Polymath of the White Tower takes a power apart (plan, §7.6; server: `whitetower/abilities/Analysis`).
 *
 * | figure | who sees it | |
 * |---|---|---|
 * | the heap | the Polymath | the sign of a power just used stands whole over whoever used it for an instant, falls to pieces, and the pieces crumble |
 * | the puzzle | the Polymath | the sign comes before the eyes, whole, and its pieces fly out in an arch, each turned its own way; brass climbs the one looked at, and it turns home with a click |
 * | the blow | the Polymath | what was known already goes back from the eyes to whoever used it, and splits on them |
 * | seen through | everybody | over whoever used it hangs their sign, bled white, in a frame whose brass runs out with the time |
 *
 * A power that is known hangs nearly whole, in its colours and with brass in its seams: it is not to be learnt but to be
 * turned against its owner, and only two pieces have slipped.
 *
 * What is foreign is bare plaster until it sits in its place: only then does it take on colour.
 */
object Puzzles {

    private class Pile(val told: Heap) { var age = 0 }

    private class Open(val told: Puzzle, aim: Vec3) : Readings.Hover(aim) {
        val part = Dismantle.sign(told.power)
        val n = part.pieces.size
        var age = 0
        var set = told.set
        /** How far each has turned home. */
        val home = FloatArray(n) { if (set and (1 shl it) != 0) 1f else 0f }
        val homeWas = home.copyOf()
        val held = FloatArray(n)
        val heldWas = FloatArray(n)
        var end: Puzzled.End? = null
        var ending = 0
        var averted = false
        val whole get() = set == (1 shl n) - 1
    }

    /** [struck]: the sign has flown there before these very eyes, so it is there at once, and splits. */
    private class Mark(val told: Undone, val struck: Boolean) { var age = if (struck) -STRIKE else 0 }

    private val piles = HashMap<Int, Pile>()
    private var open: Open? = null
    private val marks = HashMap<Int, Mark>()

    fun accept(payload: Heap) { piles[payload.body] = Pile(payload) }

    fun accept(payload: Puzzle) {
        val player = Minecraft.getInstance().player ?: return
        piles.remove(payload.body)
        open = Open(payload, player.lookAngle)
        Readings.sound(ModSounds.PAGE_RUSTLE, payload.from, 0.5f, 1.2f)
    }

    fun accept(payload: Puzzled) { open?.end = payload.end }
    fun accept(payload: Undone) { marks[payload.body] = Mark(payload, open?.told?.let { it.known && it.body == payload.body } == true) }

    fun clear() {
        piles.clear()
        marks.clear()
        open = null
    }

    /** For the client tests, whose gaze has to find it: where the next loose piece hangs. */
    fun loose(): Vec3? {
        val o = open ?: return null
        val eye = Minecraft.getInstance().player?.eyePosition ?: return null
        val i = (0 until o.n).firstOrNull { o.set and (1 shl it) == 0 } ?: return null
        val plane = Facing(o.aim, Vec3.ZERO)
        val at = ring(o, i)
        return eye.add(o.aim.scale(Readings.REACH).add(plane.right.scale(at.x.toDouble() * SIZE)).add(plane.up.scale(at.y.toDouble() * SIZE + LIFT)).scale(o.scale.toDouble()))
    }
    val placed: Int get() = open?.set?.countOneBits() ?: -1

    /** Where a loose piece hangs, in signs across: in an arch over the frame, for beneath it is whoever one is fighting. */
    private fun ring(o: Open, i: Int): Vector3f {
        val turn = -0.42f + slot(i, o.n) * (3.1416f + 0.84f) / (o.n - 1)
        return Vector3f(cos(turn) * RING * 1.08f, sin(turn) * RING, 0f)
    }

    /** Neighbours in the sign are not neighbours in the ring. */
    private fun slot(i: Int, n: Int) = i * (if (n == 5) 2 else n - 1) % n

    private val Open.steady get() = end == null && age >= Puzzle.OPEN

    // ── Time ────────────────────────────────────────────────────────────────

    fun tick() {
        val mc = Minecraft.getInstance()
        piles.entries.removeIf { (id, it) -> ++it.age > Heap.TICKS || mc.level?.getEntity(id) == null }
        for ((id, it) in marks) if (it.struck && it.age == -1) mc.level?.getEntity(id)?.let { body -> Readings.sound(ModSounds.PLASTER_CRACK, body.eyePosition, 0.9f, 0.8f) }
        marks.entries.removeIf { (id, it) -> ++it.age > it.told.ticks + FADE || (mc.level?.getEntity(id) as? LivingEntity)?.isAlive != true }
        val o = open ?: return
        val player = mc.player ?: return
        o.age++
        val look = player.lookAngle
        // What looks back does not come after a gaze that has turned from it: that is how one is rid of it.
        o.follow(player, look, if (o.told.danger) 9f else LIMIT, first = o.age <= 1)
        if (o.end != null && ++o.ending > ENDING) { open = null; return }
        if (o.told.danger && o.steady && !o.averted && acos(look.dot(o.aim).coerceIn(-1.0, 1.0)) > AWAY) {
            o.averted = true
            ModChannels.TOWER_CHOICE.sendToServer(TowerChoicePayload(TowerChoicePayload.AVERTED, true))
        }
        val at = player.eyePosition.add(o.aim)
        if (o.age == APART) Readings.sound(ModSounds.PLASTER_CRACK, at, 0.5f, 1.4f)
        val plane = Facing(o.aim, Vec3.ZERO)
        val ahead = look.dot(o.aim)
        val (gx, gy) = (look.dot(plane.right) / ahead * Readings.REACH).toFloat() to (look.dot(plane.up) / ahead * Readings.REACH).toFloat() - LIFT
        fun off(i: Int) = ring(o, i).let { hypot(gx - it.x * SIZE, gy - it.y * SIZE) }
        val looked = if (o.steady && ahead > 0.2) (0 until o.n).filter { o.set and (1 shl it) == 0 }.minByOrNull(::off)?.takeIf { off(it) < CATCH } else null
        for (i in 0 until o.n) {
            o.heldWas[i] = o.held[i]
            o.homeWas[i] = o.home[i]
            if (o.set and (1 shl i) != 0) { o.home[i] = (o.home[i] + 1f / TURN).coerceAtMost(1f); continue }
            o.held[i] = (o.held[i] + if (i == looked) 1f / Puzzle.HOLD else -0.08f).coerceIn(0f, 1f)
            if (o.held[i] < 1f) continue
            o.set = o.set or (1 shl i)
            ModChannels.TOWER_CHOICE.sendToServer(TowerChoicePayload(i, true))
            Readings.sound(ModSounds.PIECE_CLICK, at, 0.8f, 0.9f + 0.12f * o.set.countOneBits())
        }
        if (o.told.danger && o.end == null && (0 until o.n).any { Readings.EYES + it * 7 == o.age }) Readings.sound(ModSounds.BRASS_TOLL, at, 0.35f, 0.6f)
    }

    // ── The look of it ──────────────────────────────────────────────────────

    fun submit(context: LevelRenderContext) {
        val mc = Minecraft.getInstance()
        val partial = mc.deltaTracker.getGameTimeDeltaPartialTick(false)
        for ((id, it) in piles) (mc.level?.getEntity(id) as? LivingEntity)?.let { body -> pile(context, body, it, partial) }
        for ((id, it) in marks) {
            val body = mc.level?.getEntity(id) as? LivingEntity ?: continue
            if (body === mc.player && mc.options.cameraType == CameraType.FIRST_PERSON) own(context, it, partial) else mark(context, body, it, partial)
        }
        open?.let { puzzle(context, it, partial) }
    }

    /** As large to the eye from afar as from near, or a power used across a field would be a speck. */
    private fun large(at: Vec3, context: LevelRenderContext) = (0.62f + 0.045f * at.distanceTo(context.levelState().cameraRenderState.pos).toFloat()).coerceAtMost(2f)

    private fun over(body: LivingEntity, partial: Float) = body.getPosition(partial).add(0.0, body.bbHeight + 0.35, 0.0)

    /** Before the breast, on the side of whoever looks. */
    private fun chest(body: LivingEntity, partial: Float, context: LevelRenderContext): Vec3 {
        val at = body.getPosition(partial).add(0.0, body.bbHeight * 0.62, 0.0)
        return at.add(context.levelState().cameraRenderState.pos.subtract(at).multiply(1.0, 0.0, 1.0).normalize().scale(body.bbWidth * 0.5 + 0.25))
    }

    private fun pile(context: LevelRenderContext, body: LivingEntity, it: Pile, partial: Float) {
        val age = it.age + partial
        val left = 1 - smooth((age - Heap.TICKS + 12) / 12f)
        val place = over(body, partial)
        val size = large(place, context) * Dismantle.back(age / 5f)
        if (size <= 0.02f || left <= 0f) return
        val fall = smooth((age - 7) / 8f)
        val part = Dismantle.sign(it.told.power)
        val known = it.told.known
        fun set(i: Int) = it.told.set and (1 shl i) != 0
        Readings.facing(context, place.add(0.0, size * 0.5, 0.0), true) { poses, light ->
            poses.scale(size, size, size)
            Dismantle.pieces(poses, context.submitNodeCollector(), part, light, { i -> if (known || set(i)) 0f else if (it.told.foreign) 0.85f * smooth((age - 3) / 5f) else 0.4f * fall }) { i, m ->
                if (known || set(i)) {
                    // It holds together; of what is known two pieces have slipped, and want only a push.
                    val drop = smooth((age - Heap.TICKS + 14 - i * 1.2f) / 9f)
                    val slip = if (set(i)) 0f else fall
                    val away = hypot(m.x, m.y).coerceAtLeast(0.05f)
                    poses.translate(m.x + m.x / away * 0.13f * slip, m.y + m.y / away * 0.13f * slip - 0.5f * drop * drop, 0.05f * slip)
                    poses.mulPose(Axis.ZP.rotationDegrees((if (i % 4 == 1) 19f else -16f) * slip + 40f * drop))
                    poses.scale(1 - drop, 1 - drop, 1 - drop)
                    return@pieces
                }
                val turn = (slot(i, part.pieces.size) + 0.5f) * 6.2832f / part.pieces.size
                val sway = 0.03f * sin(age * 0.13f + i * 2f)
                // At the end they give way one after another and drop.
                val drop = smooth((age - Heap.TICKS + 14 - i * 1.2f) / 9f)
                poses.translate(m.x + (cos(turn) * 0.42f - m.x) * fall, m.y + (sin(turn) * 0.3f + sway - m.y) * fall - 0.5f * drop * drop, 0.05f * i * fall)
                poses.mulPose(Axis.ZP.rotationDegrees(((i * 97 + 60) % 300 + 30f) * fall + 40f * drop))
                poses.mulPose(Axis.YP.rotationDegrees((i * 53 % 50 - 25f) * fall))
                val s = 1 - drop
                poses.scale(s, s, s)
            }
            val seams = smooth((age - 2) / 6f) * smooth((Heap.TICKS - 14 - age) / 5f)
            if (known && seams > 0.05f) part.seams(0.5f * seams).submit(poses, context.submitNodeCollector(), RenderTypes.entityCutout(Plaster.BRASS), light, white = 0.22f)
        }
    }

    private fun puzzle(context: LevelRenderContext, o: Open, partial: Float) {
        val player = Minecraft.getInstance().player ?: return
        val eye = player.getEyePosition(partial)
        val age = o.age + partial
        val ending = if (o.end != null) o.ending + partial else 0f
        val solved = o.end == Puzzled.End.SOLVED
        // What was known goes not home into the mind but at whoever used it.
        val struck = if (solved && o.told.known) Minecraft.getInstance().level?.getEntity(o.told.body) as? LivingEntity else null
        val gone = when (o.end) {
            null -> 0f
            Puzzled.End.SOLVED -> if (struck != null) smooth((ending - 6) / (STRIKE - 6f)) else smooth((ending - 9) / 14f)
            Puzzled.End.KEPT -> smooth(ending / 14f)
            Puzzled.End.SHUT -> smooth(ending / 5f)
        }
        val plane = Facing(o.aim(partial), Vec3.ZERO)
        val near = eye.add(o.aim(partial).scale(Readings.REACH).add(plane.up.scale(LIFT.toDouble())).scale(o.scale(partial).toDouble()))
        val target = struck?.let { chest(it, partial, context) }
        val large = target?.let { large(it, context) * 0.72f } ?: 0f
        val home = target ?: eye.add(player.getViewVector(partial).scale(0.7)).add(0.0, -0.45, 0.0)
        val at = o.told.from.lerp(near, smooth(age / 9f).toDouble()).lerp(home, if (solved) gone.toDouble() else 0.0)
        val whole = SIZE * o.scale(partial) * Dismantle.back((age + 2) / 7f)
        val size = if (struck != null) whole + (large - whole) * gone else whole * (1 - (if (solved) 0.9f else 1f) * gone)
        if (size <= 0.01f || gone >= 1f) return
        val apart = Dismantle.back((age - APART) / 8f)
        // The time is running out: it shakes harder and harder in the hold of the thought.
        val strain = if (o.end == null) smooth((age - Puzzle.OPEN - o.told.ticks * 0.6f) / (o.told.ticks * 0.4f)) else 0f
        val collector = context.submitNodeCollector()
        Readings.facing(context, at, true) { poses, light ->
            poses.scale(size, size, size)
            val nest = apart * (if (o.end == null) 1f else 1 - smooth(ending / 6f))
            if (nest > 0.02f) {
                poses.pushPose()
                poses.translate(0f, 0f, -0.06f)
                poses.scale(nest, nest, 1f)
                Readings.HOLLOW.submit(poses, collector, RenderTypes.entityTranslucent(Plaster.PLAIN), light, tint = Readings.DARK, alpha = 0.62f)
                poses.scale(1f, 1f, 0.5f)
                Readings.RIM.submit(poses, collector, RenderTypes.entityCutout(Plaster.BRASS), light)
                poses.popPose()
            }
            val first = smooth((age - 3) / 6f)
            val k = FloatArray(o.n) { smooth(o.homeWas[it] + (o.home[it] - o.homeWas[it]) * partial) }
            val held = FloatArray(o.n) { o.heldWas[it] + (o.held[it] - o.heldWas[it]) * partial }
            val flash = if (solved) 0.8f * (1 - smooth(ending / 8f)) else 0f
            Dismantle.pieces(poses, collector, o.part, light, { i ->
                // Bare until it sits; a flash as it does.
                val bare = if (o.told.foreign) 0.85f * first else 0.45f * first * apart
                maxOf(flash, bare * (1 - k[i]), if (k[i] > 0f && k[i] < 1f && o.age > APART) 0.8f * (1 - k[i]) else 0f)
            }) { i, m ->
                val loose = (1 - k[i]) * apart * (if (o.end == Puzzled.End.KEPT) 1 - gone else 1f)
                val to = ring(o, i)
                val shake = strain * 0.035f
                poses.translate(
                    m.x + (to.x - m.x) * loose + shake * sin(age * 2.3f + i) * loose,
                    m.y + (to.y - m.y) * loose + (0.025f * sin(age * 0.11f + i * 2f) + shake * sin(age * 2.9f + i * 3)) * loose,
                    0.12f * held[i] + 0.2f * sin(k[i] * 3.1416f),
                )
                // It turns home as it is looked at, by a quarter, and then all at once.
                val turned = (90f + 90 * (i * 5 % 3) + 24) * loose * (1 - 0.18f * held[i])
                poses.mulPose(Axis.ZP.rotationDegrees(if (i % 2 == 0) turned else -turned))
                poses.mulPose(Axis.YP.rotationDegrees((if (i % 3 == 0) 22f else -16f) * loose))
                val s = 1 + 0.22f * held[i] * (1 - k[i])
                poses.scale(s, s, s)
                if (held[i] > 0f && k[i] < 1f) {
                    poses.pushPose()
                    poses.translate(-m.x, -m.y, -m.z)
                    val (low, high) = extent(o.part.pieces[i])
                    val line = low - 0.01f + (high - low + 0.02f) * held[i]
                    poses.scale(1f, 1f, 1.12f)
                    for (mesh in o.part.pieces[i].skins.values) mesh.submit(poses, collector.order(1), RenderTypes.entityCutout(Plaster.BRASS), light, white = 0.2f) { p -> p.y < line }
                    poses.popPose()
                }
            }
            if (o.whole) o.part.seams(0.6f).submit(poses, collector, RenderTypes.entityCutout(Plaster.BRASS), light, white = 0.22f)
            if (o.told.danger) for (i in 0 until o.n) {
                poses.pushPose()
                val to = ring(o, i)
                val m = o.part.pieces[i].middle
                val loose = (1 - k[i]) * apart
                poses.translate(m.x + (to.x - m.x) * loose, m.y + (to.y - m.y) * loose, 0.14f)
                Readings.eye(context, poses, light, age, i, if (o.end == null) 1e6f else o.age - ending, 0.34f)
                poses.popPose()
            }
        }
    }

    private val extents = HashMap<Dismantle.Piece, Pair<Float, Float>>()
    private fun extent(piece: Dismantle.Piece) = extents.getOrPut(piece) { piece.skins.values.map { it.height() }.let { all -> all.minOf { it.first } to all.maxOf { it.second } } }

    // ── Seen through ────────────────────────────────────────────────────────

    private fun mark(context: LevelRenderContext, body: LivingEntity, it: Mark, partial: Float) {
        if (it.age < 0) return
        val place = over(body, partial)
        val size = large(place, context) * 0.72f
        // What has been struck out of it stands in the same place, and lower.
        val lift = if (Deductions.broken(body.id) != null) size * 0.9 else 0.0
        var at = place.add(0.0, size * 0.62 + lift, 0.0)
        if (it.struck) {
            // It splits on the breast, and what is left of it goes up over the head.
            val chest = chest(body, partial, context)
            Crimes.chips(context, chest, it.age + partial, 34, body.id.toLong())
            at = chest.lerp(at, smooth((it.age + partial - 7) / 9f).toDouble())
        }
        Readings.facing(context, at, true) { poses, light -> frame(context, poses, light, it, size, partial) }
    }

    /** Before one's own eyes only as it comes and as it goes: one is told, not hindered. */
    private fun own(context: LevelRenderContext, it: Mark, partial: Float) {
        val age = it.age + partial
        val there = maxOf(1 - smooth((age - 44) / 10f), smooth((age - it.told.ticks + 40) / 10f))
        if (there <= 0f) return
        val poses = context.poseStack()
        poses.pushPose()
        poses.mulPose(context.levelState().cameraRenderState.orientation)
        poses.translate(0f, -0.27f - 0.2f * (1 - there), -0.8f)
        frame(context, poses, LightCoordsUtil.FULL_BRIGHT, it, 0.13f, partial)
        poses.popPose()
    }

    private fun frame(context: LevelRenderContext, poses: PoseStack, light: Int, it: Mark, large: Float, partial: Float) {
        val age = it.age + partial
        val size = large * (if (it.struck) 1f else Dismantle.back(age / 7f)) * (1 - smooth((age - it.told.ticks) / FADE))
        if (size <= 0.01f) return
        val left = 1 - (age / it.told.ticks).coerceIn(0f, 1f)
        val line = -0.6f + 1.2f * left
        val collector = context.submitNodeCollector()
        poses.scale(size, size, size)
        Readings.HOLLOW.submit(poses, collector, RenderTypes.entityCutout(Plaster.PLAIN), light, tint = Readings.DARK)
        BORDER.submit(poses, collector, RenderTypes.entityCutout(Plaster.BRASS), light) { it.y < line }
        BORDER.submit(poses, collector, RenderTypes.entityCutout(Plaster.PLAIN), light) { it.y >= line }
        val part = Dismantle.sign(it.told.power)
        // Its colour has gone out of it, and it does not hold together.
        val slip = if (it.struck) Dismantle.back((age + 1) / 7f) * (1 + 0.8f * (1 - smooth(age / 14f))) else smooth((age - 6) / 6f)
        Dismantle.pieces(poses, collector, part, light, { _ -> maxOf(0.62f * smooth(age / 14f), if (it.struck) 0.9f * (1 - smooth(age / 6f)) else 0f) }) { i, m ->
            poses.translate(m.x * (1 + 0.16f * slip), m.y * (1 + 0.16f * slip), 0.02f * (i % 2))
            poses.mulPose(Axis.ZP.rotationDegrees((if (i % 2 == 0) 7f else -9f) * slip))
        }
    }

    /** The frame of a sign pixel by pixel: its brass is a measure. */
    private val BORDER = Mesh().apply {
        val s = 1.2f / 16
        for (i in 0..15) {
            val a = -0.6f + i * s
            for (b in listOf(-0.6f, 0.6f - s)) box(b, a, -0.05f, b + s, a + s, 0.05f, 16f)
            if (i in 1..14) for (b in listOf(-0.6f, 0.6f - s)) box(a, b, -0.05f, a + s, b + s, 0.05f, 16f)
        }
    }

    private const val SIZE = 0.5f
    /** Over the line of sight: whoever one is fighting stays to be seen under it. */
    private const val LIFT = 0.3f
    private const val RING = 1.02f
    private const val APART = 12
    private const val TURN = 5
    private const val CATCH = 0.24f
    private const val LIMIT = 0.62f
    private const val AWAY = 0.85
    private const val ENDING = 24
    private const val FADE = 10
    /** How long a known sign is on its way back to its owner. */
    private const val STRIKE = 15
}
