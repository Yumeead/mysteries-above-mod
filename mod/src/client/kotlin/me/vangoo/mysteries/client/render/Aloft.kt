package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import me.vangoo.mysteries.client.render.Waters.Companion.ease
import me.vangoo.mysteries.pathways.tyrant.WindWalk.State
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey
import net.minecraft.client.Minecraft
import net.minecraft.client.model.HumanoidModel
import net.minecraft.client.model.geom.ModelPart
import net.minecraft.client.player.AbstractClientPlayer
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.entity.state.HumanoidRenderState
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.util.Mth
import net.minecraft.util.RandomSource
import net.minecraft.world.entity.HumanoidArm
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.player.PlayerModelPart
import net.minecraft.world.phys.Vec3
import org.joml.Matrix4f
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * How a body bears itself upon the wind ([WindFeet]). It gathers itself and shoots up fist first; at a place it keeps its balance
 * with its hands; it lies down along its way the more the faster it goes, a fist before it; leans into a turn, sits back when it
 * stops, comes down feet first and lands on a knee.
 */
object Aloft {

    /** What a body does now, each 0 → 1 but [lean] and [roll], which are angles: forwards and to the left. */
    internal class Bearing(
        val time: Float, val fly: Float, val lean: Float, val roll: Float, val fast: Float, val rise: Float, val sink: Float, val back: Float,
        val glide: Float, val gather: Float, val burst: Float, val land: Float, val fails: Float, val sag: Float,
    ) {
        val much: Float get() = maxOf(maxOf(fly, glide, land), gather, burst)
        /** Thrown up it reaches for the sky, unless it is on its way elsewhere already. */
        val throws: Float get() = burst * (1 - maxOf(sink, back))
        /** Standing upon the air, it is never quite still, and the less wind there is, the harder it is to stand. */
        val calm: Float get() = fly * (1 - fast) * (1 - (abs(lean) / CRUISE).coerceAtMost(1f)) * (1 - gather) * (1 - burst)
        val sway: Float get() = (sin(time * 0.11f) + 0.6f * sin(time * 0.173f + 1)) / 1.6f + fails * 0.8f * sin(time * 0.47f)
        val tilt: Float get() = roll + 0.07f * sway * calm
        val height: Float get() = (0.07f * sin(time * 0.09f) * calm) - 0.2f * gather - 0.3f * land
    }

    /** The same from tick to tick. Lean and roll are held by a spring: a body that stops short swings past the upright and back. */
    internal class Poise {
        private class Eased {
            var was = 0f
            var now = 0f
            private var speed = 0f
            fun ramp(on: Boolean, up: Float, down: Float) { was = now; now = (now + if (on) up else -down).coerceIn(0f, 1f) }
            fun near(goal: Float) { was = now; now += (goal - now) * 0.22f }
            fun spring(goal: Float) { was = now; speed = (speed + (goal - now) * 0.1f) * 0.7f; now += speed }
            fun at(partial: Float) = Mth.lerp(partial, was, now)
        }

        private val fly = Eased(); private val lean = Eased(); private val roll = Eased(); private val fast = Eased(); private val rise = Eased()
        private val sink = Eased(); private val back = Eased(); private val glide = Eased(); private val fails = Eased()
        private var launched = 99
        private var landed = 99
        private var hard = 0f
        private var sag = 99
        private var flew = false
        /** For how long yet a touch of the ground is a landing, and how quickly it was coming down. */
        private var aloft = 0
        private var fell = 0f
        private var turned = Float.NaN

        val idle: Boolean get() = fly.now <= 0f && glide.now <= 0f && landed > LANDS

        /** One tick of it; `true` in the one in which the wind throws the body up. */
        fun tick(body: Player, state: State, full: Float, sag: Int): Boolean {
            val flies = state == State.FLIES
            val glides = state == State.GLIDES
            launched = if (flies && !flew) 0 else (launched + 1).coerceAtMost(99)
            landed = (landed + 1).coerceAtMost(99)
            flew = flies
            this.sag = sag

            val went = Vec3(body.x - body.xo, body.y - body.yo, body.z - body.zo).let { if (it.lengthSqr() > 9) Vec3.ZERO else it }
            val yaw = body.yBodyRot * Mth.DEG_TO_RAD
            val ahead = (-sin(yaw) * went.x + cos(yaw) * went.z).toFloat()
            val aside = (-cos(yaw) * went.x - sin(yaw) * went.z).toFloat()
            val flat = hypot(ahead, aside)
            val up = went.y.toFloat()
            val turn = if (turned.isNaN()) 0f else Mth.wrapDegrees(body.yBodyRot - turned).coerceIn(-12f, 12f)
            turned = body.yBodyRot

            if (flies || glides) { aloft = 6; fell = maxOf(fell * 0.8f, -up) }
            else if (aloft > 0) {
                aloft--
                if (body.onGround()) { landed = 0; aloft = 0; hard = (fell / 0.35f).coerceIn(0.4f, 1f) }
            } else fell = 0f

            fly.ramp(flies, 0.2f, 0.12f)
            glide.ramp(glides, 0.1f, 0.12f)
            fails.near(1 - full)
            val pace = (ahead / WALKS).coerceIn(-1f, 1f)
            val quick = ease(((ahead - WALKS * 1.15f) / (WALKS * 0.35f)).toDouble()).toFloat()
            fast.near(if (flies) quick else 0f)
            val still = 1 - (flat / WALKS).coerceAtMost(1f)
            rise.near(if (flies) (up / CLIMBS).coerceIn(0f, 1f) * still else 0f)
            sink.near(if (flies) (-up / CLIMBS).coerceIn(0f, 1f) * still else 0f)
            back.near(if (flies) (-pace).coerceAtLeast(0f) else 0f)
            lean.spring(when {
                !flies -> 0f
                // Along the way it goes, up and down as well.
                pace > 0 -> pace * CRUISE + quick * (FLAT - CRUISE) - atan2(up, maxOf(flat, 0.3f)) * pace
                else -> pace * 0.4f
            })
            roll.spring(if (!flies) 0f else -(aside / WALKS).coerceIn(-1f, 1f) * 0.4f - turn * 0.06f * pace.coerceAtLeast(0f))
            return flies && launched == GATHERS
        }

        fun at(time: Float, partial: Float): Bearing {
            val up = launched + partial
            val down = landed + partial
            fun wave(at: Float, rise: Float, stay: Float, fall: Float) = (ease((at / rise).toDouble()) * (1 - ease(((at - rise - stay) / fall).toDouble()))).toFloat()
            return Bearing(
                time, ease(fly.at(partial).toDouble()).toFloat(), lean.at(partial), roll.at(partial), fast.at(partial), rise.at(partial), sink.at(partial), back.at(partial),
                ease(glide.at(partial).toDouble()).toFloat(), wave(up, 2f, GATHERS - 2f, 3f), if (up < GATHERS) 0f else wave(up - GATHERS, 3f, 6f, 9f),
                if (landed > LANDS) 0f else hard * wave(down, 2f, 3f, LANDS - 5f), fails.at(partial), if (sag > 12) 0f else wave(sag + partial, 2f, 2f, 8f),
            )
        }

        private companion object {
            const val GATHERS = 4
            const val LANDS = 15
            /** Blocks a tick: of plain flight, and straight up or down. */
            const val WALKS = 0.54f
            const val CLIMBS = 0.35f
            const val FLAT = 1.45f
        }
    }

    private const val CRUISE = 0.8f

    /** How far forwards a leg goes as it is drawn up. */
    private const val KNEE = 0.4f

    /** What the body turns about. */
    const val HEART = 0.95

    private val BEARING: RenderStateDataKey<Bearing> = RenderStateDataKey.create { "mysteries_above:aloft" }

    @JvmStatic
    fun extract(entity: LivingEntity, state: LivingEntityRenderState, partial: Float) =
        state.setData(BEARING, WindFeet.bearing(entity, partial)?.takeIf { it.much > 0.005f && !state.isInWater })

    /** The turn of the body, from its own space into the world. */
    internal fun turn(how: Bearing, body: LivingEntity, partial: Float): Quaternionf =
        Quaternionf().rotateY((180 - Mth.rotLerp(partial, body.yBodyRotO, body.yBodyRot)) * Mth.DEG_TO_RAD).rotateZ(how.tilt).rotateX(-how.lean)

    internal fun Quaternionf.of(x: Float, y: Float, z: Float): Vec3 = Vec3(transform(Vector3f(x, y, z)))

    @JvmStatic
    fun tumble(state: LivingEntityRenderState, poses: PoseStack) {
        val how = state.getData(BEARING) ?: return
        poses.translate(0f, HEART.toFloat() + how.height, 0f)
        poses.mulPose(Axis.ZP.rotation(how.tilt))
        poses.mulPose(Axis.XP.rotation(-how.lean - 0.42f * how.gather - 0.3f * how.land))
        poses.translate(0f, -HEART.toFloat(), 0f)
    }

    /** Where a limb is: forwards is less than nought, [out] is away from the body, [lift] draws it up, which is all the knee there is. */
    private class Limb(var x: Float, var out: Float, var lift: Float = 0f, val bends: Float = 0f) {
        fun to(much: Float, x: Float, out: Float, lift: Float = 0f) {
            this.x += (x - this.x) * much
            this.out += (out - this.out) * much
            this.lift += (lift - this.lift) * much
        }
    }

    @JvmStatic
    fun pose(model: HumanoidModel<*>, state: HumanoidRenderState) {
        val how = state.getData(BEARING) ?: return
        val much = how.much * (1 - state.swimAmount)
        val leads = state.mainArm
        for (hand in HumanoidArm.entries) {
            val side = if (hand == HumanoidArm.RIGHT) 1f else -1f
            // An arm that strikes, draws or shields is busy with that.
            val free = if (state.isUsingItem) 0f else if (state.attackArm == hand && state.attackTime > 0) abs(2 * state.attackTime - 1) else 1f
            model.getArm(hand).put(arm(how, side, hand == leads), side, much * free)
            (if (hand == HumanoidArm.RIGHT) model.rightLeg else model.leftLeg).put(leg(how, side, hand == leads), side, much)
        }
        // The eyes stay on the way however the body lies.
        val nods = (state.xRot * Mth.DEG_TO_RAD - how.lean).coerceIn(-1.15f, 1.3f)
        model.head.xRot = Mth.lerp(how.fly * (1 - state.swimAmount), model.head.xRot, nods)
        model.head.yRot *= 1 - 0.6f * how.fly * (abs(how.lean) / 1.4f).coerceAtMost(1f)
    }

    private fun ModelPart.put(limb: Limb, side: Float, much: Float) {
        xRot = Mth.lerp(much, xRot, limb.x)
        yRot *= 1 - much
        zRot = Mth.lerp(much, zRot, limb.out * side)
        y -= limb.lift * much
        z -= limb.lift * limb.bends * much
    }

    private fun arm(how: Bearing, side: Float, leads: Boolean): Limb {
        val t = how.time
        // Palms upon the air: the side that sinks presses down.
        val limb = Limb(-0.2f + 0.12f * sin(t * 0.13f + side), 0.6f + 0.2f * side * how.sway + 0.35f * how.fails * abs(sin(t * 0.4f + side)))
        limb.to((how.lean / CRUISE).coerceIn(0f, 1f), 0.42f + 0.03f * sin(t * 0.6f + side), 0.3f)
        limb.to(how.back, -0.6f, 0.45f)
        limb.to(how.sink, -0.25f, 1.25f + 0.08f * sin(t * 0.7f + side))
        limb.to(how.gather, 1.1f, 0.4f)
        // Half raised, it would hang down before the breast: it goes quickly from one to the other.
        val reach = ease(maxOf(how.fast, how.rise, how.throws).toDouble() * 1.6 - 0.3).toFloat()
        if (leads) limb.to(reach, -3.0f, 0.02f, 3f) else limb.to(reach, 0.14f, 0.12f)
        limb.to(how.sag, -0.5f, 1.9f)
        limb.to(how.glide, 0.12f + 0.05f * sin(t * 0.3f + side), 1.25f)
        if (leads) limb.to(how.land, -0.55f, 0.1f) else limb.to(how.land, 0.9f, 0.7f)
        return limb
    }

    private fun leg(how: Bearing, side: Float, leads: Boolean): Limb {
        val t = how.time
        val limb = if (leads) Limb(0.02f + 0.06f * sin(t * 0.1f), 0.05f, bends = KNEE) else Limb(0.42f + 0.07f * sin(t * 0.1f + 1), 0.07f, 2.5f, KNEE)
        limb.to((how.lean / CRUISE).coerceIn(0f, 1f), 0.12f + 0.08f * side * sin(t * 0.45f), 0.04f)
        limb.to(how.back, -0.35f - 0.12f * side, 0.06f)
        limb.to(how.sink, if (leads) -0.2f else 0.3f, 0.1f, if (leads) 1.5f else 0f)
        if (leads) limb.to(how.gather, -0.9f, 0.08f, 3f) else limb.to(how.gather, 0.55f, 0.08f, 1f)
        limb.to(maxOf(how.fast, how.rise, how.throws), 0.05f + 0.05f * side * sin(t * 0.7f), 0.025f)
        limb.to(how.glide, 0.1f + 0.05f * side * sin(t * 0.4f), 0.12f)
        if (leads) limb.to(how.land, 0.95f, 0.05f) else limb.to(how.land, -0.95f, 0.08f, 2f)
        return limb
    }

    /** One's own hands: down as one gathers, and what they hold is put forth as one goes fast. An empty one reaches out by itself ([reach]). */
    @JvmStatic
    fun thrust(poses: PoseStack) {
        val client = Minecraft.getInstance()
        val player = client.player ?: return
        val how = WindFeet.bearing(player, client.deltaTracker.getGameTimeDeltaPartialTick(false)) ?: return
        val much = if (player.mainHandItem.isEmpty) 0f else reach(how)
        poses.translate(-0.04f * much, 0.07f * much - 0.18f * how.gather + 0.012f * how.sway * how.calm, -0.16f * much)
        poses.mulPose(Axis.XP.rotationDegrees(-7 * much + 6 * how.gather))
    }

    private fun reach(how: Bearing) = ease(maxOf(how.fast, how.throws, how.rise * 0.7f).toDouble()).toFloat() * how.fly

    /**
     * One's own bare arm, stretched out along the way: the fist before one, the back of the hand up, the forearm coming from under the
     * edge of the screen. Between that and how the game holds it, it goes over by the fist, so nothing jumps; a blow draws it back
     * and throws it out again. `true`: it is drawn, and the game need not.
     */
    @JvmStatic
    fun reach(player: AbstractClientPlayer, partial: Float, swing: Float, height: Float, poses: PoseStack, collector: SubmitNodeCollector, light: Int): Boolean {
        val how = WindFeet.bearing(player, partial) ?: return false
        val much = reach(how) * if (swing > 0) abs(2 * swing - 1) else 1f
        if (much <= 0.005f || player.isInvisible) return false
        val right = player.mainArm == HumanoidArm.RIGHT
        val side = if (right) 1f else -1f
        val renderer = Minecraft.getInstance().entityRenderDispatcher.getPlayerRenderer(player)
        val part = if (right) renderer.model.rightArm else renderer.model.leftArm
        part.resetPose()
        part.zRot = side * HANGS
        val fist = PoseStack().also(part::translateAndRotate).last().pose()
            .transformPosition(part.getRandomCube(RandomSource.create(0)).let { Vector3f((it.minX + it.maxX) / 32, it.maxY / 16, 0f) })
        // As ItemInHandRenderer.renderPlayerArm holds it at rest.
        val rest = Matrix4f().translate(side * 0.64f, -0.6f - 0.6f * height, -0.72f).rotateY(side * 45 * Mth.DEG_TO_RAD).translate(-side, 3.6f, 3.5f)
            .rotateZ(side * 120 * Mth.DEG_TO_RAD).rotateX(200 * Mth.DEG_TO_RAD).rotateY(side * -135 * Mth.DEG_TO_RAD).translate(side * 5.6f, 0f, 0f)
        val turn = rest.getUnnormalizedRotation(Quaternionf()).slerp(Quaternionf().rotateY(side * 0.08f).rotateX(-Mth.HALF_PI + 0.3f).rotateZ(-side * HANGS), much)
        val shake = 0.006f * how.fast
        val at = rest.transformPosition(Vector3f(fist)).lerp(Vector3f(side * 0.25f + shake * sin(how.time * 1.3f), -0.3f + shake * sin(how.time * 1.7f), -1.05f), much)
        poses.pushPose()
        poses.translate(at.x, at.y, at.z)
        poses.mulPose(turn)
        Mth.lerp(much, 1f, SLIGHT).let { poses.scale(it, 1f, it) }
        poses.translate(-fist.x, -fist.y, -fist.z)
        val texture = player.skin.body().texturePath()
        if (right) renderer.renderRightHand(poses, collector, light, texture, player.isModelPartShown(PlayerModelPart.RIGHT_SLEEVE))
        else renderer.renderLeftHand(poses, collector, light, texture, player.isModelPartShown(PlayerModelPart.LEFT_SLEEVE))
        poses.popPose()
        return true
    }

    /** How far from the body the game lets an arm hang while a hand is drawn. */
    private const val HANGS = 0.1f

    /** In its full size it would hide what one flies to. */
    private const val SLIGHT = 0.7f
}
