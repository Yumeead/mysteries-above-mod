package me.vangoo.mysteries.client.render

import me.vangoo.mysteries.pathways.whitetower.abilities.Imitation
import com.mojang.math.Axis
import me.vangoo.mysteries.client.net.sendToServer
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.TowerChoicePayload
import me.vangoo.mysteries.net.payload.TowerPayload.Trace
import me.vangoo.mysteries.net.payload.TowerPayload.Traced
import me.vangoo.mysteries.net.payload.TowerPayload.Undone
import me.vangoo.mysteries.net.payload.TowerPayload.Used
import me.vangoo.mysteries.net.payload.VisionaryShape
import me.vangoo.mysteries.net.payload.WorldEffectPayload
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.Mannequin
import net.minecraft.world.phys.Vec3
import kotlin.math.acos
import kotlin.math.atan2

/**
 * How a Polymath of the White Tower takes a power apart (plan, §7.6; server: `whitetower/abilities/Analysis`): the gaze follows
 * its current ([Currents]) from the heart to where it leaves the body.
 *
 * What is followed is in the very body one is fighting, so nothing comes between. From afar it is enough to keep the eyes on
 * whoever it is; from near they have to go down the arm. Off it, the light stops where it is and beats till it is found again:
 * where to look is always to be seen, and the thread that is drawn from it leads there ([Unwinding]).
 *
 * What lies in a thing and not in a body rises from it as the shade of one, before the eyes. The dead are worked on where they
 * lie ([Fallen]).
 */
object Tracing {

    private class Open(val told: Trace, val body: LivingEntity?, val lies: Fallen.Cast?, val flow: Currents.Flow, val pull: Unwinding.Pull, aim: Vec3) : Readings.Hover(aim) {
        val n = Trace.knots(told.power)
        var done = told.set.countOneBits()
        val shade: LivingEntity? = if (body != null || lies != null) null else Minecraft.getInstance().level?.let { Mannequin.create(EntityTypes.MANNEQUIN, it) }
        var age = 0
        var end: Traced.End? = null
        var ending = 0
        var averted = false
        /** The gaze has the light; it is not lost by a tremble of the hand. */
        var caught = false
        val from get() = if (done == 0) 0f else Currents.knot(done - 1, n)
        val steady get() = end == null && age >= Trace.OPEN
    }

    private fun reach(away: Double) = maxOf(WIDE / away, LEAST)

    private var open: Open? = null

    fun accept(payload: Used) {
        // What is being followed is not swept away by the next one.
        if (open?.let { it.end == null && it.body?.id == payload.body } == true) return
        Currents.show(payload.body, Currents.Flow(payload.power, Used.TICKS).apply { foreign = payload.foreign })
    }

    fun accept(payload: Trace) {
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        val body = mc.level?.getEntity(payload.body) as? LivingEntity
        val flow = body?.let { Currents.of(it.id) }?.takeIf { it.power == payload.power }
            ?: Currents.Flow(payload.power, 0).also { fresh -> body?.let { Currents.show(it.id, fresh) } }
        val lies = if (body == null) Fallen.at(payload.from) else null
        lies?.flow = flow
        flow.foreign = payload.foreign
        flow.cut = Imitation.wearable(payload.power)
        flow.knots = Trace.knots(payload.power)
        flow.ticks = flow.age + Trace.OPEN + payload.ticks + 40
        val pull = Unwinding.begin(player.id, payload.body, flow, payload.danger, payload.ticks)
        open = Open(payload, body, lies, flow, pull, player.lookAngle).also { pull.share = it.from / Vessels.END; pull.shareWas = pull.share }
        MindLens.look(VisionaryShape.Mind.Lens.UNWIND, body?.id ?: WorldEffectPayload.NO_ANCHOR, Trace.OPEN + payload.ticks + 20)
        Readings.sound(ModSounds.MIND_PULSE, payload.from, 0.4f, 1.3f)
    }

    fun accept(payload: Traced) {
        val o = open ?: return
        o.end = payload.end
        Unwinding.finish(o.pull, payload.end)
        MindLens.release(VisionaryShape.Mind.Lens.UNWIND)
        val torn = o.body != null && Currents.of(o.body.id) !== o.flow
        when (payload.end) {
            Traced.End.SOLVED -> {
                if (o.shade != null) { o.flow.torn = o.flow.age; o.flow.ticks = o.flow.age + LINGERS } else if (!torn) o.flow.fade(LINGERS)
                // What is understood comes home; what was known already only goes to waste.
                if (!o.told.known) (o.flow.headAt ?: o.told.from).let { Readings.learnt(o.told.power, it) }
            }
            Traced.End.KEPT -> o.flow.fade(16)
            Traced.End.SHUT -> o.flow.fade(6)
        }
    }

    fun accept(payload: Undone) {
        Currents.tear(payload.body, payload.power, payload.ticks)
        Minecraft.getInstance().level?.getEntity(payload.body)?.let { Readings.sound(ModSounds.CHARM_BREAK, it.eyePosition, 0.8f, 0.8f) }
    }

    fun clear() { open = null }

    /** Whether one is drawing something out of [body] oneself. */
    internal fun follows(body: Int): Boolean = open?.let { it.end == null && it.body?.id == body } == true

    /** For the client tests, whose gaze has to follow it: where the head of the light is now. */
    fun head(): Vec3? = open?.takeIf { it.end == null && it.done < it.n }?.let(::target)
    /** How many knots are passed; below nought nothing is followed. */
    val passed: Int get() = open?.takeIf { it.end == null }?.done ?: -1

    private fun target(o: Open): Vec3 = o.flow.headAt?.takeIf { o.age > Trace.OPEN + 1 } ?: o.body?.boundingBox?.center ?: o.lies?.told?.at ?: Minecraft.getInstance().player!!.eyePosition.add(o.aim)

    fun tick() {
        val o = open ?: return
        val player = Minecraft.getInstance().player ?: return
        o.age++
        val look = player.lookAngle
        if (o.shade != null) {
            // What looks back does not come after a gaze that has turned from it: that is how one is rid of it.
            o.follow(player, look, if (o.told.danger) 9f else LIMIT, first = o.age <= 1)
            Currents.step(o.flow)
        }
        if (o.end != null) { if (++o.ending > LINGERS || o.flow.age > o.flow.ticks) open = null; return }
        if (o.body?.isRemoved == true) { open = null; return }
        val eye = player.eyePosition
        val centre = (o.body?.boundingBox?.center ?: o.lies?.told?.at)?.subtract(eye)?.normalize() ?: o.aim
        if (o.told.danger && o.steady && !o.averted && angle(look, centre) > AWAY) {
            o.averted = true
            ModChannels.TOWER_CHOICE.sendToServer(TowerChoicePayload(TowerChoicePayload.AVERTED, true))
        }
        if (o.age == Trace.OPEN) { o.flow.knots = o.n; o.flow.follow(o.from); o.flow.lit = 0f; o.flow.litWas = 0f }
        if (o.told.danger && (0 until o.n step 2).any { Readings.EYES + it * 7 == o.age }) Readings.sound(ModSounds.BRASS_TOLL, eye.add(centre), 0.35f, 0.6f)
        if (!o.steady) return
        if (o.done >= o.n) { Unwinding.pull(o.pull, true, o.flow.read / Vessels.END); o.flow.read = (o.flow.read + 0.04f).coerceAtMost(1f); return }
        val to = target(o).subtract(eye)
        val on = angle(look, to.normalize()) < reach(to.length()) * if (o.caught) HELD else 1.0
        o.caught = on
        o.flow.lit = (o.flow.lit + if (on) 0.25f else -0.12f).coerceIn(0f, 1f)
        val step = Currents.knot(0, o.n) / Trace.HOLD
        if (on) o.flow.read += step
        Unwinding.pull(o.pull, on, o.flow.read / Vessels.END)
        // What looks back draws one to itself.
        if (o.told.danger && on && o.body != null && to.horizontalDistance() > 2.5) player.addDeltaMovement(Vec3(to.x, 0.0, to.z).normalize().scale(TUGS))
        if (o.flow.read < Currents.knot(o.done, o.n) - 0.001f) return
        ModChannels.TOWER_CHOICE.sendToServer(TowerChoicePayload(o.done, true))
        o.done++
        Readings.sound(ModSounds.DREAM_CHIME, eye.add(to.normalize()), 0.5f, 0.8f + 0.14f * o.done)
    }

    private fun angle(a: Vec3, b: Vec3) = acos(a.dot(b).coerceIn(-1.0, 1.0))

    // ── The look of it ──────────────────────────────────────────────────────

    fun submit(context: LevelRenderContext) {
        val o = open ?: return
        val partial = Minecraft.getInstance().deltaTracker.getGameTimeDeltaPartialTick(false)
        shade(context, o, partial)
        if (!o.told.danger || o.age < Trace.OPEN) return
        val camera = context.levelState().cameraRenderState.pos
        // At every other knot, or they would crowd each other.
        for (i in 0 until o.n step 2) {
            val at = o.flow.knotsAt[i] ?: continue
            val to = camera.subtract(at)
            val size = (EYE * (1 + 0.06 * to.length())).toFloat() * if (o.shade != null) 0.7f else 1f
            Readings.facing(context, at.add(to.normalize().scale(0.12)), true) { poses, light -> Readings.eye(context, poses, light, o.age + partial, i, if (o.end == null) 1e6f else (o.age - o.ending).toFloat(), size) }
        }
    }

    /** The body that is only remembered: hardly there, and the current in it. */
    private fun shade(context: LevelRenderContext, o: Open, partial: Float) {
        val body = o.shade ?: return
        val player = Minecraft.getInstance().player ?: return
        val age = o.age + partial
        val grown = smooth(age / 12f)
        val size = TALL * o.scale(partial) * (0.2f + 0.8f * grown) * (1 - smooth((o.flow.age + partial - o.flow.ticks + 9) / 9f))
        if (size <= 0.02f) return
        val aim = o.aim(partial)
        val near = player.getEyePosition(partial).add(aim.scale(Readings.REACH * o.scale(partial)))
        val at = o.told.from.lerp(near, grown.toDouble())
        val state = Rents.figure(body, at, null) as? LivingEntityRenderState ?: return
        state.isInvisible = true
        state.isInvisibleToPlayer = false
        state.shadowPieces.clear()
        state.nameTag = null
        state.bodyRot = 0f
        state.yRot = 0f
        state.xRot = 0f
        Currents.put(state, o.flow, o.flow.age + partial, partial, shade = true)
        val view = context.levelState().cameraRenderState
        val to = view.pos.subtract(at)
        val poses = context.poseStack()
        poses.pushPose()
        poses.translate(-to.x, -to.y, -to.z)
        poses.mulPose(Axis.YP.rotation(atan2(to.x, to.z).toFloat()))
        poses.scale(size, size, size)
        // The breast before the eyes, not the feet.
        poses.translate(0f, -1.15f, 0f)
        Minecraft.getInstance().entityRenderDispatcher.submit(state, view, 0.0, 0.0, 0.0, poses, context.submitNodeCollector())
        poses.popPose()
    }

    /** How near to the light the gaze has to be: so many blocks, but never less than so much of a turn. */
    private const val WIDE = 0.45
    private const val LEAST = 0.09
    private const val HELD = 1.4
    private const val LIMIT = 0.62f
    private const val AWAY = 0.85
    private const val LINGERS = 34
    private const val TUGS = 0.03
    private const val TALL = 0.62f
    private const val EYE = 0.26
}
