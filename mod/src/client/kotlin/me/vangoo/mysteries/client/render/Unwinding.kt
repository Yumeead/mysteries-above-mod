package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import me.vangoo.mysteries.client.render.Paint.Companion.WHITE
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.net.payload.TowerPayload.Pulled
import me.vangoo.mysteries.net.payload.TowerPayload.Trace
import me.vangoo.mysteries.net.payload.TowerPayload.Traced.End
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.CameraType
import net.minecraft.client.Minecraft
import net.minecraft.client.model.Model
import net.minecraft.client.player.LocalPlayer
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.util.Mth
import net.minecraft.util.RandomSource
import net.minecraft.world.entity.HumanoidArm
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.PlayerModelPart
import net.minecraft.world.phys.Vec3
import org.joml.Matrix4f
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tan

/**
 * Analysis as everybody sees it: the current of a power is drawn out of a body as a thread and wound into a clew in the hand of
 * whoever takes it apart. Imitation winds the same clew up between the palms again ([Imitations]).
 *
 * All there is to know is in the thread: one end is in the hand and the other in the light that has to be looked at.
 *
 * | | |
 * |---|---|
 * | looked at | taut, it sings and runs home, bright |
 * | not looked at | slack, it hangs down, and still leads to the light |
 * | the time runs out | thinner, its fibres come off, it trembles |
 * | [End.SOLVED] | its end whips out of the body, and the fist closes on the clew |
 * | [End.KEPT] | it snaps |
 * | [End.SHUT] | it slips out of the hand, back where it came from |
 */
object Unwinding {

    internal class Pull(val reader: Int, val body: Int, val flow: Currents.Flow, val danger: Boolean, val ticks: Int) {
        var age = 0
        /** How taut it is, and how much of the current is in the hand, 0 → 1. */
        var taut = 0f
        var tautWas = 0f
        var share = 0f
        var shareWas = 0f
        /** How far the current is to be read by now, where somebody else is told of it. */
        var goal = 0f
        /** It has just been pulled tight, and rings. */
        var rings = 0f
        var end: End? = null
        var ending = 0

        internal var seen: Vec3? = null
        internal var beside: Vec3? = null
        internal var light: Vec3? = null
        /** What share of its time is left. */
        fun left(partial: Float) = 1 - ((age + partial - Trace.OPEN) / ticks).coerceIn(0f, 1f)
        fun raised(partial: Float): Float = smooth((age + partial) / 7f) * if (end == null) 1f else 1 - smooth((ending + partial - 9) / 8f)
        fun size(partial: Float): Float = 0.55f + 1.15f * (shareWas + (share - shareWas) * partial)
    }

    class Held(val much: Float, val wind: Float, val right: Boolean)

    private val HELD: RenderStateDataKey<Held> = RenderStateDataKey.create { "mysteries_above:unwinding" }
    private val pulls = HashMap<Int, Pull>()

    /** Where one's own palm was drawn last, before the eyes, in blocks. */
    private var palm = Vector3f(-0.35f, -0.3f, -0.8f)

    // ── What is known of it ─────────────────────────────────────────────────

    internal fun begin(reader: Int, body: Int, flow: Currents.Flow, danger: Boolean, ticks: Int): Pull =
        Pull(reader, body, flow, danger, ticks).also { pulls[reader] = it }

    internal fun finish(pull: Pull, how: End) {
        if (pull.end != null) return
        pull.end = how
        val at = pull.light ?: return
        when (how) {
            End.SOLVED -> Readings.sound(ModSounds.RITE_TEAR, at, 0.5f, 1.5f)
            End.KEPT -> Readings.sound(ModSounds.CHARM_BREAK, at, 0.6f, 1.4f)
            End.SHUT -> Readings.sound(ModSounds.DUST_RUN, at, 0.6f, 0.8f)
        }
    }

    /** Somebody else's; one's own is told by [Tracing], which knows where the gaze is. */
    fun accept(payload: Pulled) {
        val own = pulls[payload.reader]?.takeIf { it.end == null && it.body == payload.body && it.flow.power == payload.power }
        payload.end?.let {
            finish(own ?: return, it)
            if (!Tracing.follows(payload.body)) own.flow.fade(12)
            return
        }
        if (own != null) { own.goal = payload.share * Vessels.END; return }
        val flow = Currents.of(payload.body).takeIf { Tracing.follows(payload.body) } ?: Currents.Flow(payload.power, Trace.OPEN + payload.ticks + 20).also {
            it.knots = Trace.knots(payload.power)
            Currents.show(payload.body, it)
        }
        begin(payload.reader, payload.body, flow, payload.danger, payload.ticks).apply { goal = payload.share * Vessels.END; share = payload.share; shareWas = share }
    }

    fun clear() = pulls.clear()

    fun tick() {
        val mc = Minecraft.getInstance()
        pulls.values.removeIf { p ->
            p.age++
            p.tautWas = p.taut
            p.shareWas = p.share
            p.rings *= 0.86f
            if (p.end != null) p.ending++
            if (p.reader != mc.player?.id && p.end == null && !Tracing.follows(p.body)) {
                if (p.age == Trace.OPEN) p.flow.follow(p.goal)
                val runs = p.age > Trace.OPEN && p.flow.read < p.goal
                if (runs) p.flow.read = minOf(p.goal, p.flow.read + Currents.knot(0, p.flow.knots) / Trace.HOLD)
                p.flow.lit = if (runs) 1f else 0.4f
                pull(p, runs, maxOf(0f, p.flow.read) / Vessels.END)
            }
            p.ending > GOES || p.age > Trace.OPEN + p.ticks + 60 || mc.level?.getEntity(p.reader) == null
        }
    }

    /** [held]: the light is looked at. [share]: how much of the current is out. */
    internal fun pull(p: Pull, held: Boolean, share: Float) {
        if (held && p.taut < 0.15f) {
            p.rings = 1f
            p.light?.let { Readings.sound(ModSounds.MIND_PULSE, it, 0.35f, 1.7f) }
        }
        p.taut = (p.taut + if (held) 0.3f else -0.12f).coerceIn(0f, 1f)
        p.share = share.coerceIn(0f, 1f)
    }

    // ── The hand ────────────────────────────────────────────────────────────

    /** The hand that is not one's main one: the main one goes on fighting. */
    private fun right(body: LivingEntity) = body.mainArm == HumanoidArm.LEFT

    @JvmStatic
    fun busy(player: Int): Boolean = pulls[player] != null

    internal fun hold(entity: LivingEntity, state: LivingEntityRenderState, partial: Float) =
        state.setData(HELD, pulls[entity.id]?.let { Held(it.raised(partial), (it.age + partial) * 0.55f * (0.3f + 0.7f * it.taut), right(entity)) })

    /** One arm held out along the gaze, the wrist going round as it winds. */
    internal fun bend(model: Model<*>, state: Any?) {
        val held = (state as? LivingEntityRenderState)?.getData(HELD) ?: return
        val root = model.root()
        val name = if (held.right) "right_arm" else "left_arm"
        if (!root.hasChild(name)) return
        val arm = root.getChild(name)
        val head = if (root.hasChild("head")) root.getChild("head") else null
        arm.xRot = Mth.lerp(held.much, arm.xRot, -1.45f + (head?.xRot ?: 0f) * 0.8f + 0.07f * sin(held.wind))
        arm.yRot = Mth.lerp(held.much, arm.yRot, (head?.yRot ?: 0f) * 0.8f + 0.07f * sin(held.wind + 1.57f))
        arm.zRot = Mth.lerp(held.much, arm.zRot, 0f)
    }

    /** One's own hand comes up beside the other, with the clew in it. */
    @JvmStatic
    fun hand(partial: Float, poses: PoseStack, collector: SubmitNodeCollector, player: LocalPlayer, light: Int) {
        val p = pulls[player.id] ?: return
        val much = p.raised(partial)
        if (much <= 0.01f) return
        val age = p.age + partial
        val taut = Mth.lerp(partial, p.tautWas, p.taut)
        val renderer = Minecraft.getInstance().entityRenderDispatcher.getPlayerRenderer(player)
        val texture = player.skin.body().texturePath()
        val back = Matrix4f(poses.last().pose()).invert()
        val side = if (right(player)) 1f else -1f
        val wind = age * 0.55f
        // What looks back pulls by itself, in jerks.
        val jerk = if (p.danger && p.end == null) 0.09f * smooth(1 - (age % 14f) / 9f) * smooth((age - Trace.OPEN) / 20f) else 0f
        poses.pushPose()
        poses.translate(side * -0.14f + 0.014f * taut * sin(wind + 1.57f), 0.05f - 0.8f * (1 - much) + 0.014f * taut * sin(wind), -0.74f - jerk)
        poses.mulPose(Axis.YP.rotationDegrees(182f))
        poses.mulPose(Axis.XP.rotationDegrees(45f))
        poses.mulPose(Axis.ZP.rotationDegrees(side * -41f))
        poses.translate(side * 0.3f, -1.1f, 0.45f)
        val part = if (side > 0) renderer.model.rightArm else renderer.model.leftArm
        if (side > 0) renderer.renderRightHand(poses, collector, light, texture, player.isModelPartShown(PlayerModelPart.RIGHT_SLEEVE))
        else renderer.renderLeftHand(poses, collector, light, texture, player.isModelPartShown(PlayerModelPart.LEFT_SLEEVE))
        part.translateAndRotate(poses)
        val box = part.getRandomCube(RandomSource.create(0))
        val tip = back.transformPosition(poses.last().pose().transformPosition(Vector3f((box.minX + box.maxX) / 32, box.maxY / 16, 0f)))
        poses.popPose()
        palm.set(tip).add(side * -0.02f, 0.075f, -0.05f)
        val at = Vector3f(palm).mul(16f)
        val paint = Paint()
        clew(paint, p, at, Vector3f(at).negate().normalize(), 0.8f, partial)
        paint.submit(poses, collector)
    }

    /** What is wound already; at the end the fist closes on it, or it comes undone. */
    private fun clew(paint: Paint, p: Pull, at: Vector3f, eye: Vector3f, size: Float, partial: Float) {
        val end = p.ending + partial
        val age = p.age + partial
        val taut = Mth.lerp(partial, p.tautWas, p.taut)
        val swell = if (p.end == End.SOLVED) (1 + 0.5f * smooth((end - 4) / 3f)) * (1 - smooth((end - 8) / 5f)) else 1f
        val loose = if (p.end == null || p.end == End.SOLVED) 0f else smooth(end / 13f)
        val r = p.size(partial) * size * swell * smooth((age - 6) / 6f)
        Currents.clew(paint, at, eye, tone(p, age), r, age * (0.5f + 1.6f * taut), loose, 0.25f * (1 - taut), if (p.danger) GLOOM else null)
        if (p.end == End.SOLVED && end > 6 && end < 15) {
            val right = Vector3f(0f, 1f, 0f).cross(eye).normalize()
            paint.shine(Spot(Vector3f(at).fma(1f, eye), right, Vector3f(right).cross(eye), eye), 5f * size * sin((end - 6) / 9f * PI.toFloat()), p.flow.colour, 1f)
        }
    }

    /** What is much above one goes dark as it is drawn. */
    private fun tone(p: Pull, age: Float) = if (p.danger) blend(p.flow.colour, 0x2A0E42, smooth((age - 8) / 12f)) else p.flow.colour

    // ── The thread ──────────────────────────────────────────────────────────

    private fun mine(id: Int): Boolean = Minecraft.getInstance().let { id == it.player?.id && it.options.cameraType == CameraType.FIRST_PERSON }

    /** The clew in the hand, in the world. */
    private fun held(reader: LivingEntity, partial: Float): Vec3 {
        val camera = Minecraft.getInstance().gameRenderer.mainCamera()
        if (mine(reader.id)) {
            // A hand is drawn with a view of its own, whatever the world's is: the same place on the screen is another one there.
            val k = tan(camera.fov * PI.toFloat() / 360) / tan(HAND_FOV * PI.toFloat() / 360)
            val at = camera.rotation().transform(Vector3f(palm.x * k, palm.y * k, palm.z))
            return camera.position().add(at.x.toDouble(), at.y.toDouble(), at.z.toDouble())
        }
        if (Imitations.handless(reader)) return Imitations.before(reader, partial, 0.7)
        val ahead = Imitations.ahead(reader, partial)
        val aside = Vec3(ahead.z, 0.0, -ahead.x).scale(if (right(reader)) -0.33 else 0.33)
        return reader.getPosition(partial).add(aside).add(0.0, reader.bbHeight * 0.76, 0.0).add(reader.getViewVector(partial).scale(0.72)).add(0.0, 0.06, 0.0)
    }

    /** The light on the body, or where it was on it when it was seen last. */
    private fun light(p: Pull, partial: Float): Vec3? {
        val body = Minecraft.getInstance().level?.getEntity(p.body) as? LivingEntity
        val seen = p.flow.headAt
        if (body == null) return (seen ?: p.light).also { p.light = it }
        val stands = body.getPosition(partial)
        val to = when {
            // One's own breast, that one does not see.
            mine(body.id) -> body.getEyePosition(partial).add(0.0, -0.5, 0.0).add(Imitations.ahead(body, partial).scale(0.25)).subtract(stands)
            seen != null && seen !== p.seen -> seen.subtract(stands)
            else -> p.beside ?: Vec3(0.0, body.bbHeight * 0.7, 0.0)
        }
        p.seen = seen
        val beside = p.beside?.lerp(to, 0.35) ?: to
        p.beside = beside
        return stands.add(beside).also { p.light = it }
    }

    fun submit(context: LevelRenderContext) {
        val mc = Minecraft.getInstance()
        val partial = mc.deltaTracker.getGameTimeDeltaPartialTick(false)
        val camera = context.levelState().cameraRenderState.pos
        for (p in pulls.values) {
            val reader = mc.level?.getEntity(p.reader) as? LivingEntity ?: continue
            val hand = held(reader, partial)
            val paint = Paint()
            light(p, partial)?.let { thread(paint, p, hand, it, camera, partial) }
            if (!mine(p.reader)) clew(paint, p, Vector3f(), camera.subtract(hand).normalize().toVector3f(), 1.25f, partial)
            val poses = context.poseStack()
            poses.pushPose()
            poses.translate(hand.x - camera.x, hand.y - camera.y, hand.z - camera.z)
            paint.submit(poses, context.submitNodeCollector())
            poses.popPose()
        }
    }

    private fun thread(paint: Paint, p: Pull, hand: Vec3, light: Vec3, camera: Vec3, partial: Float) {
        val age = p.age + partial
        val end = p.ending + partial
        val taut = Mth.lerp(partial, p.tautWas, p.taut)
        val to = light.subtract(hand)
        val long = to.length().toFloat()
        // It leaps from the breast into the hand.
        val grown = smooth((age - 3) / 7f)
        var (first, last) = 1 - grown to 1f
        var gap = 0f
        var droop = 0f
        when (p.end) {
            End.SOLVED -> last = 1 - smooth(end / 7f)
            End.KEPT -> { gap = smooth(end / 9f); droop = gap }
            End.SHUT -> { first = smooth(end / 10f); droop = 0.5f * first }
            null -> Unit
        }
        if (last - first <= 0.01f || gap >= 1f) return
        val fray = if (p.end == null) smooth((FRAYS - p.left(partial)) / FRAYS) else 0f
        val sag = minOf(long * SAGS, 0.55f) * (1 - taut) * grown + droop * minOf(long * 0.2f, 1.2f)
        val aside = to.cross(Vec3(0.0, 1.0, 0.0)).let { if (it.lengthSqr() < 1e-6) Vec3(1.0, 0.0, 0.0) else it.normalize() }
        val round = round(p, hand, to, camera)
        val floor = minOf(hand.y, light.y, (Minecraft.getInstance().level?.getEntity(p.reader)?.y ?: hand.y) + 0.12)
        val whip = if (p.end == End.SOLVED) 0.5f * sin(end * 0.8f) else 0f
        fun at(t: Float): Vec3 {
            val arc = 4 * t * (1 - t)
            // Taut it rings, slack it sways; before it breaks it trembles.
            val ring = (p.rings * 0.12f * sin(age * 2.6f) + 0.02f * fray * sin(age * 3.7f + t * 40)) * sin(t * 3 * PI.toFloat()) * minOf(1f, long / 4)
            val sway = (1 - taut) * 0.12f * sin(age * 0.09f + t * 3) + whip * t
            var place = hand.add(to.scale(t.toDouble()))
            if (round != null) place = place.lerp(hand.scale(((1 - t) * (1 - t)).toDouble()).add(round.first.scale(2.0 * t * (1 - t))).add(light.scale((t * t).toDouble())), round.second)
            place = place.add(aside.scale((ring + sway * arc).toDouble())).add(0.0, (-sag * arc + ring * 0.6f).toDouble(), 0.0)
            // It leads to the light, so it may lie on the ground, but not in it.
            return if (place.y < floor) Vec3(place.x, floor, place.z) else place
        }
        val tone = tone(p, age)
        val dull = blend(blend(tone, Paint.deep(tone), 0.5f), 0x8A90A0, 0.25f)
        val dim = if (p.danger && ShaderPacks.inUse) 0.15f else 1f
        fun bead(t: Float, thin: Float = 1f): Bead {
            val place = at(t)
            val far = place.distanceTo(camera).toFloat()
            // Pulses run home while it is pulled, and with what looks back they run the other way.
            val heat = maxOf(0f, 1 - abs(((t * long * 0.22f + age * (if (p.danger) -0.05f else 0.09f)) % 1f + 1) % 1f - 0.5f) * 3.2f) * (0.25f + 0.75f * taut)
            val wide = THICK * maxOf(far, 0.6f).pow(0.8f) * (0.7f + 0.3f * taut + 0.35f * heat) * (1 - 0.5f * fray) * thin
            val core = blend(blend(dull, tone, 0.35f + 0.65f * taut), if (p.danger) GLOOM else WHITE, if (p.danger) 0.7f * heat else 0.25f * taut + 0.7f * heat)
            return Bead(place.subtract(hand).scale(16.0).toVector3f(), camera.subtract(place).normalize().toVector3f(), wide, core, (0.25f + 0.35f * taut + 0.4f * heat) * dim, if (p.danger) GLOOM else tone)
        }
        fun stretch(from: Float, till: Float) {
            if (till - from <= 0.005f) return
            // Close by, where a bend shows, the beads are close together.
            paint.thread((0..BEADS).map { i -> val k = (i / BEADS.toFloat()).pow(1.5f); bead(from + (till - from) * k, minOf(1f, (1 - k) * 30 + 0.35f)) }, 0.9f, !p.danger)
        }
        if (gap > 0f) { stretch(first, 0.5f * (1 - gap)); stretch(0.5f + 0.5f * gap, last) } else stretch(first, last)
        if (fray > 0.05f) {
            val r = RandomSource.create(p.flow.seed.toLong()).also { it.nextFloat() }
            repeat(16) {
                val t = 0.06f + 0.88f * r.nextFloat()
                val (up, over, late) = Triple(r.nextFloat() * 2 - 1, r.nextFloat() * 2 - 1, r.nextFloat())
                val out = smooth(fray * 1.8f - late) * (0.12f + 0.03f * long)
                if (out < 0.02f) return@repeat
                val root = bead(t, 0.55f)
                val curl = Vector3f(root.at)
                paint.thread((0..5).map { i ->
                    val k = i / 5f
                    val lift = out * 16 * k
                    Bead(Vector3f(curl).add((aside.x * over).toFloat() * lift, up * lift - 6 * out * k * k, (aside.z * over).toFloat() * lift).add(to.scale(0.02 * k * 16 / long.coerceAtLeast(1f) * out * 8).toVector3f()), root.out, root.wide * (1 - k), root.rgb, root.glow * 0.5f * (1 - k), tone)
                }, 0.5f)
            }
        }
    }

    /** Where the light is behind the eyes, the thread goes round them on the side it is on, and does not run through them: the bend of it, and how much of one there is. */
    private fun round(p: Pull, hand: Vec3, to: Vec3, camera: Vec3): Pair<Vec3, Double>? {
        if (!mine(p.reader)) return null
        val view = Minecraft.getInstance().gameRenderer.mainCamera()
        val look = Vec3(Vector3f(view.forwardVector()))
        val left = Vec3(Vector3f(view.leftVector()))
        val way = hand.add(to).subtract(camera).normalize()
        val much = smooth(((0.45 - way.dot(look)) * 2.2).toFloat()).toDouble()
        if (much <= 0.01) return null
        val side = if (way.dot(left) >= 0) 1.0 else -1.0
        return camera.add(look.scale(1.5)).add(left.scale(2.1 * side)).add(0.0, -0.35, 0.0) to much
    }

    private const val GOES = 20
    /** What glows in a thread that has gone dark. */
    private const val GLOOM = 0x9A48E0
    private const val THICK = 0.13f
    private const val SAGS = 0.07f
    private const val BEADS = 44
    /** The share of the time at which its fibres begin to come off. */
    private const val FRAYS = 0.45f
    /** What vanilla draws the hands with. */
    private const val HAND_FOV = 70f
}
