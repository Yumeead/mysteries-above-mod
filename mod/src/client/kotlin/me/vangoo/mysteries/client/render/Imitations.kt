package me.vangoo.mysteries.client.render

import me.vangoo.mysteries.client.render.Paint.Companion.WHITE
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.net.payload.TowerPayload.Made
import me.vangoo.mysteries.net.payload.TowerPayload.Made.End
import me.vangoo.mysteries.net.payload.TowerPayload.Making
import me.vangoo.mysteries.net.payload.TowerPayload.Mastered
import me.vangoo.mysteries.net.payload.TowerPayload.Worn
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.CameraType
import net.minecraft.client.Minecraft
import net.minecraft.client.model.HumanoidModel
import net.minecraft.client.model.Model
import net.minecraft.client.renderer.entity.LivingEntityRenderer
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.util.Mth
import net.minecraft.util.RandomSource
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.Vec3
import org.joml.Vector3f
import kotlin.math.cos
import kotlin.math.sin

/**
 * A power wound together between a Polymath's palms, as everybody sees it (plan, §7.7; server: `whitetower/abilities/Imitation`).
 *
 * | share of the time | |
 * |---|---|
 * | 0 → a third | its current lights up in one's own arms ([Currents]); the less it has been practised, the more it wavers |
 * | → [Making.WHOLE] | it runs out of both palms and is wound into a clew between them |
 * | → 1 | the clew is whole. One that will go wrong tangles, and the arms spark |
 * | then | it goes the way it was made to go ([Made.End]) |
 *
 * The cast that makes a master is followed by one thing more: the hands come up empty, the current runs down the arms for once
 * without a tremble, and what it leaves behind sets into brass. From then on the brass is there under every cast of that power.
 *
 * Before one's own eyes both hands come up with it ([Currents.hands]).
 */
object Imitations {

    /** A clew already out of the hands: the next may be begun meanwhile. */
    private class Gone(val made: Made, val from: Vec3, val colour: Int, val other: Int, val size: Float, val lumpy: Float) { var since = 0 }

    /** How the arms of somebody at it are held this frame. */
    class Held(val much: Float, val time: Float)

    private val HELD: RenderStateDataKey<Held> = RenderStateDataKey.create { "mysteries_above:assembling" }

    private val gone = ArrayList<Gone>()
    /** Those whose last try is still leaving their hands. */
    private val due = ArrayList<Mastered>()

    fun accept(payload: Making) {
        Currents.show(payload.caster, Currents.Flow(payload.power, payload.ticks, making = true).apply { rough = payload.rough; crooked = payload.crooked; brass = payload.rough == 0f; ticks += LATE })
        Minecraft.getInstance().level?.getEntity(payload.caster)?.let { Readings.sound(ModSounds.MIND_PULSE, it.eyePosition, 0.6f, 0.8f) }
    }

    fun accept(payload: Made) {
        val flow = Currents.release(payload.caster, if (payload.end == End.INWARD) INTO + HURTS else 10) ?: return
        val caster = Minecraft.getInstance().level?.getEntity(payload.caster) as? LivingEntity
        val from = caster?.let { palms(it, 1f) } ?: payload.at
        val whole = smooth(flow.age / (flow.wound * Making.WHOLE))
        gone += Gone(payload, from, flow.colour, if (payload.other.isEmpty()) flow.colour else Outlet.colour(payload.other), whole * if (mine(payload.caster)) 1.9f else 2.5f, if (flow.crooked) 1f else flow.rough * 0.35f)
        val (sound, pitch) = when (payload.end) {
            End.OUT, End.OTHER, End.ASKEW, End.INWARD -> ModSounds.RITE_TEAR to if (flow.crooked) 0.7f else 1.4f
            End.CRUMBLED, End.STRUCK -> ModSounds.CHARM_BREAK to 0.9f
            End.LATE -> ModSounds.BRASS_TOLL to 0.4f
            End.BACK -> ModSounds.DUST_RUN to 1.2f
            End.WRITTEN -> ModSounds.PAGE_RUSTLE to 1f
        }
        Readings.sound(sound, from, 0.5f, pitch)
    }

    fun accept(payload: Mastered) { due += payload }

    /** A passive power in an organ of somebody's own body: it sets in brass there, and the brass shows again whenever something becomes of it. */
    fun accept(payload: Worn) {
        val body = Minecraft.getInstance().level?.getEntity(payload.wearer) ?: return
        val state = payload.state
        // Put in with one's own hands.
        if (state == Worn.State.SETS) due += Mastered(payload.wearer, payload.power)
        Currents.show(payload.wearer, Currents.Flow(payload.power, if (state == Worn.State.SETS) Currents.SEALS + 30 else SHOWS).apply {
            inward = true
            sealing = state == Worn.State.SETS
            brass = !sealing
            breaks = state == Worn.State.SLIPS
            withdrawn = state == Worn.State.LEAVES
        })
        when (state) {
            Worn.State.SETS -> Unit
            Worn.State.SLIPS -> Readings.sound(ModSounds.PLASTER_CRACK, body.eyePosition, 0.7f, 0.8f)
            Worn.State.WAKES -> Readings.sound(ModSounds.MIND_PULSE, body.eyePosition, 0.4f, 0.9f)
            Worn.State.LEAVES -> Readings.sound(ModSounds.PIECE_CLICK, body.eyePosition, 0.7f, 0.7f)
        }
    }

    fun clear() { gone.clear(); due.clear() }

    fun tick() {
        gone.removeAll {
            // It has turned on whoever made it.
            if (++it.since == INTO && it.made.end == End.INWARD) Currents.makingOf(it.made.caster)?.takeIf { flow -> flow.released >= 0 }?.let { flow -> flow.torn = flow.age }
            it.since > if (it.made.end == End.LATE) Made.LATE + OUT else OUT
        }
        val mc = Minecraft.getInstance()
        due.removeAll {
            if (Currents.makingOf(it.caster) != null) return@removeAll false
            val body = mc.level?.getEntity(it.caster) ?: return@removeAll true
            Currents.show(it.caster, Currents.Flow(it.power, Currents.SEALS, making = true).apply { sealing = true })
            Readings.sound(ModSounds.MIND_PULSE, body.eyePosition, 0.6f, 1.1f)
            true
        }
        Currents.sealing { id, flow ->
            if (flow.age == Currents.SET) mc.level?.getEntity(id)?.let { Readings.sound(ModSounds.BRASS_TOLL, it.eyePosition, 0.8f, 1f) }
            // One's own hands are wanted for something else.
            if (id == mc.player?.id && flow.age > 8 && mc.player?.swinging == true) flow.fade(8)
        }
    }

    // ── The body ────────────────────────────────────────────────────────────

    internal fun hold(state: LivingEntityRenderState, much: Float, time: Float) = state.setData(HELD, if (much > 0f) Held(much, time) else null)

    /** Both arms before the chest, palms to each other, busy. */
    internal fun bend(model: Model<*>, state: Any?) {
        val held = (state as? LivingEntityRenderState)?.getData(HELD) ?: return
        val root = model.root()
        for ((name, side) in listOf("right_arm" to -1f, "left_arm" to 1f)) {
            if (!root.hasChild(name)) continue
            val arm = root.getChild(name)
            val busy = 0.09f * sin(held.time * 0.7f + side)
            arm.xRot = Mth.lerp(held.much, arm.xRot, -1.15f + busy)
            arm.yRot = Mth.lerp(held.much, arm.yRot, side * (0.32f + busy * 0.6f))
            arm.zRot = Mth.lerp(held.much, arm.zRot, 0f)
        }
    }

    private fun mine(id: Int): Boolean = Minecraft.getInstance().let { id == it.player?.id && it.options.cameraType == CameraType.FIRST_PERSON }

    /** Between the palms; low before the eyes of whoever they belong to. */
    private fun palms(body: LivingEntity, partial: Float): Vec3 {
        if (mine(body.id)) {
            val look = body.getViewVector(partial)
            return body.getEyePosition(partial).add(look.scale(0.95)).add(Facing(look, Vec3.ZERO).up.scale(-0.36))
        }
        return before(body, partial, 0.62)
    }

    /** What has no hands holds what it makes before its muzzle. */
    internal fun handless(body: Entity): Boolean =
        (Minecraft.getInstance().entityRenderDispatcher.getRenderer(body) as? LivingEntityRenderer<*, *, *>)?.model !is HumanoidModel<*>

    /** Which way it holds it: the breast says so, and where there is none, the head. A shulker's body never turns at all. */
    internal fun ahead(body: LivingEntity, partial: Float): Vec3 {
        val yaw = (if (handless(body)) body.getViewYRot(partial) else Mth.rotLerp(partial, body.yBodyRotO, body.yBodyRot)) * Mth.DEG_TO_RAD
        return Vec3(-sin(yaw).toDouble(), 0.0, cos(yaw).toDouble())
    }

    /** The place before [body], [high] of its height up. */
    internal fun before(body: LivingEntity, partial: Float, high: Double): Vec3 =
        body.getPosition(partial).add(ahead(body, partial).scale(0.42 + body.bbWidth * 0.5)).add(0.0, if (handless(body)) body.eyeHeight + 0.15 else body.bbHeight * high, 0.0)

    // ── What has left the hands ─────────────────────────────────────────────

    fun submit(context: LevelRenderContext) {
        val partial = Minecraft.getInstance().deltaTracker.getGameTimeDeltaPartialTick(false)
        for (it in gone) made(context, it, partial)
        Currents.wild { body, flow -> muzzle(context, body, flow, partial) }
    }

    /** A beast winds it before its muzzle, out of both its sides. */
    private fun muzzle(context: LevelRenderContext, body: LivingEntity, flow: Currents.Flow, partial: Float) {
        val camera = context.levelState().cameraRenderState.pos
        val at = palms(body, partial)
        val ahead = ahead(body, partial)
        val side = ahead.cross(Vec3(0.0, 1.0, 0.0)).scale(body.bbWidth * 0.5)
        val paint = Paint()
        Currents.winding(paint, flow, flow.age + partial, listOf(side, side.reverse()).map { it.subtract(ahead.scale(0.4)).scale(16.0).toVector3f() }, Vector3f(), camera.subtract(at).normalize().toVector3f(), 1f)
        val poses = context.poseStack()
        poses.pushPose()
        poses.translate(at.x - camera.x, at.y - camera.y, at.z - camera.z)
        paint.submit(poses, context.submitNodeCollector())
        poses.popPose()
    }

    private fun made(context: LevelRenderContext, it: Gone, partial: Float) {
        val end = it.made.end
        val since = it.since + partial
        val late = end == End.LATE
        // A late one hangs where it was made, and then goes as any other.
        val go = (if (late) since - Made.LATE else since).coerceAtLeast(0f)
        val waiting = late && since < Made.LATE
        val caster = Minecraft.getInstance().level?.getEntity(it.made.caster) as? LivingEntity
        val way = Vec3.directionFromRotation(it.made.pitch, it.made.yaw)
        var at = it.from
        var size = it.size
        var loose = 0f
        var colour = it.colour
        val paint = Paint()
        val camera = context.levelState().cameraRenderState.pos
        fun flying(fly: Float) {
            at = at.add(way.scale(1.7 * smooth(fly / 8f) + 0.07 * fly))
            size *= 1 + 0.35f * smooth(fly / 6f)
            loose = smooth((fly - 3) / 8f)
            // It draws its thread after it, out of the palms.
            val left = 1 - smooth((fly - 4) / 8f)
            val back = it.from.subtract(at).scale(16.0).toVector3f()
            val eye = camera.subtract(at).normalize().toVector3f()
            if (fly > 0 && left > 0) for (n in -1..1) paint.thread((0..10).map { i ->
                val t = i / 10f
                Bead(Vector3f(back).mul(t).add(0f, n * 0.8f * sin(t * 6f + fly * 0.8f + n), 0f), eye, 0.7f * left * (1 - t * 0.8f), blend(WHITE, colour, t), left * 0.8f * (1 - t), colour)
            }, 1.8f)
        }
        when (end) {
            End.OUT -> flying(go)
            End.LATE -> if (waiting) {
                val shake = 0.01 + 0.03 * smooth((since - Made.LATE * 0.5f) / (Made.LATE * 0.5f))
                at = at.add(shake * sin(since * 2.1), shake * sin(since * 2.7 + 1), shake * sin(since * 1.7))
            } else flying(go)
            End.ASKEW -> {
                // It slips aside before it is off.
                val aside = Facing(way, Vec3.ZERO).right.scale(0.45 * smooth(go / 5f))
                at = at.add(aside)
                flying((go - 2).coerceAtLeast(0f))
            }
            End.OTHER -> {
                colour = blend(it.colour, it.other, smooth(go / 7f))
                size *= 1 + 0.4f * sin(smooth(go / 7f) * 3.1416f)
                flying((go - 6).coerceAtLeast(0f))
            }
            End.INWARD -> {
                val chest = caster?.let { body -> if (mine(body.id)) body.getEyePosition(partial).add(0.0, -0.5, 0.0) else body.getPosition(partial).add(0.0, body.bbHeight * 0.7, 0.0) } ?: at
                // It starts back, and then goes home at a run.
                val rush = ((go - 5) / (INTO - 5f)).coerceIn(0f, 1f).let { t -> t * t }
                at = at.add(way.scale(0.25 * smooth(go / 5f))).lerp(chest, rush.toDouble())
                size *= 1 - 0.6f * rush
                if (go >= INTO) return
            }
            End.WRITTEN -> caster?.let { body ->
                val yaw = body.yBodyRot * Mth.DEG_TO_RAD
                val hand = at.add(Vec3(-cos(yaw).toDouble(), 0.0, -sin(yaw).toDouble()).scale(0.38)).add(0.0, -0.22, 0.0)
                val k = smooth((go - 3) / 14f)
                at = at.lerp(hand, k.toDouble())
                size *= 1 - k
            }
            End.BACK -> size *= 1 - smooth(go / 10f)
            End.CRUMBLED, End.STRUCK -> {
                // Undone, it is light with nothing to hold it: thrown wide by a blow, or simply down.
                val struck = end == End.STRUCK
                loose = smooth(go / if (struck) 5f else 9f)
                val r = RandomSource.create(it.made.caster * 31L).also { r -> r.nextFloat() }
                val eye = camera.subtract(at).normalize().toVector3f()
                repeat(if (struck) 26 else 16) {
                    val a = r.nextFloat() * 6.28f
                    val out = (if (struck) 1.7f else 0.35f) * (0.4f + r.nextFloat())
                    val up = (if (struck) 1.1f else 0.1f) * r.nextFloat()
                    val t = go - r.nextFloat() * if (struck) 1f else 7f
                    if (t <= 0) return@repeat
                    val vy = up - 0.11f * t
                    paint.drop(Vector3f(cos(a) * out * t, up * t - 0.055f * t * t, sin(a) * out * t), Vector3f(cos(a) * out, vy, sin(a) * out).normalize(), eye, 0.42f * (1 - smooth((t - 8) / 12f)), colour)
                }
            }
        }
        val eye = camera.subtract(at).normalize().toVector3f()
        Currents.clew(paint, Vector3f(), eye, colour, size, 60 + since, loose, it.lumpy)
        val poses = context.poseStack()
        poses.pushPose()
        poses.translate(at.x - camera.x, at.y - camera.y, at.z - camera.z)
        paint.submit(poses, context.submitNodeCollector())
        poses.popPose()
    }

    /** How long the brass of a worn power shows when something becomes of it. */
    private const val SHOWS = 44
    private const val OUT = 26
    /** How long it is waited for what came of it. */
    private const val LATE = 40
    /** When one that turns on its maker is in the breast, and how long it is seen there. */
    private const val INTO = 11
    private const val HURTS = 44
}
