package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt
import me.vangoo.mysteries.net.payload.TowerPayload.Mirror
import me.vangoo.mysteries.net.payload.TowerPayload.Mirror.Stage
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.CameraType
import net.minecraft.client.Minecraft
import net.minecraft.client.model.Model
import net.minecraft.client.model.geom.ModelPart
import net.minecraft.client.player.LocalPlayer
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.core.BlockPos
import net.minecraft.util.LightCoordsUtil
import net.minecraft.util.Mth
import net.minecraft.util.RandomSource
import net.minecraft.world.entity.HumanoidArm
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.PlayerModelPart
import net.minecraft.world.phys.Vec3
import org.joml.Matrix4f
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The brass mirror of the Mirror Curse (White Tower plan §7.9; server: `whitetower/abilities/MirrorCurse`), as everybody sees it.
 *
 * It is a thing in a hand: its handle is in the fist of whichever hand does not hold the weapon, and it goes wherever the fist goes.
 *
 * | ticks | |
 * |---|---|
 * | 0–10 | it is flicked up out of the sleeve, turns over once and stands; a gleam runs over the glass, the breath on it clears, and whoever is looked at is in it alive |
 * | held | low and aside of the fight, swaying a little; every blow to the holder jolts it and leaves a crack |
 * | the pinch | it comes up to the eyes, the print out of the glass between two fingers; a white spot on the body itself |
 * | the tear | the print is drawn out into a thread and the mirror recoils, the wound spreads on the body, and red dust runs from it to the mirror |
 * | the end | the glass bursts out of the frame, the empty frame drops back into the sleeve, and the wound runs on by itself; or it is put away whole, if nothing came of it |
 */
object Mirrors {

    private class Glass(var told: Mirror) {
        var age = 0
        /** Since this body has been in it. */
        var fresh = 0
        var stage = Stage.SHOWN
        var since = 0
        /** It has done its work: the wound runs on without it. */
        var torn = false
        /** Since the last crack. */
        var jolt = 99
        val over get() = stage == Stage.AWAY || stage == Stage.BROKEN
    }

    /** How the arms of the holder are: one with the mirror, the other at the glass and then away from it. */
    private class Held(val glass: Glass, val much: Float, val pinch: Float, val pull: Float, val partial: Float, val holder: LivingEntity)

    private val HELD: RenderStateDataKey<Held> = RenderStateDataKey.create { "mysteries_above:mirror" }
    private val glasses = HashMap<Int, Glass>()

    fun accept(told: Mirror) {
        val old = glasses[told.caster]
        if (told.stage == Stage.SHOWN && (old == null || old.over)) { glasses[told.caster] = Glass(told); return }
        val glass = old ?: return
        if (glass.told.body != told.body) glass.fresh = 0
        if (told.cracks > glass.told.cracks) glass.jolt = 0
        // Folded or broken, it keeps the wounds it had: they are let go of with it.
        glass.told = told
        if (glass.stage != told.stage) { glass.torn = glass.stage == Stage.PULLED; glass.stage = told.stage; glass.since = 0 }
    }

    fun clear() = glasses.clear()

    fun tick() = glasses.values.removeIf {
        it.age++; it.fresh++; it.since++; it.jolt++
        // Nobody says that a holder who is gone has let go of it.
        it.over && it.since > (if (it.torn) BLEEDS else OUT) || Minecraft.getInstance().level?.getEntity(it.told.caster) == null
    }

    // ── The holder ──────────────────────────────────────────────────────────

    private fun held(glass: Glass, partial: Float, holder: LivingEntity): Held {
        val since = glass.since + partial
        // The hand goes down with the mirror already in the sleeve.
        val much = smooth((glass.age + partial) / 5f) * if (glass.over) 1 - smooth((since - (if (glass.stage == Stage.BROKEN) 11 else 5)) / 8f) else 1f
        return Held(glass, much, pinch(glass, partial), drawn(glass, since), partial, holder)
    }

    /** How far the other hand has come to the glass, and the mirror up to the eyes for it. */
    private fun pinch(glass: Glass, partial: Float): Float = (glass.since + partial).let {
        when (glass.stage) {
            Stage.PINCHED -> smooth(it / 5f)
            Stage.PULLED -> 1f
            Stage.BROKEN -> if (glass.torn) 1 - smooth((it - 1) / 8f) else 0f
            else -> 0f
        }
    }

    /** How far the print is drawn out. */
    private fun drawn(glass: Glass, since: Float) = when (glass.stage) {
        Stage.PULLED -> smooth(since / 5f)
        Stage.BROKEN -> 1 - smooth(since / 3f)
        else -> 0f
    }

    @JvmStatic
    fun extract(entity: LivingEntity, state: LivingEntityRenderState, partial: Float) = state.setData(HELD, glasses[entity.id]?.let { held(it, partial, entity) })

    internal fun bend(model: Model<*>, state: Any?) {
        val held = (state as? LivingEntityRenderState)?.getData(HELD) ?: return
        val root = model.root()
        val (holds, side) = if (right(held.holder)) "right_arm" to -1f else "left_arm" to 1f
        if (root.hasChild(holds)) root.getChild(holds).let {
            it.xRot = Mth.lerp(held.much, it.xRot, -1.12f - 0.28f * held.pinch)
            it.yRot = Mth.lerp(held.much, it.yRot, side * (0.2f + 0.2f * held.pinch))
            it.zRot = Mth.lerp(held.much, it.zRot, 0f)
        }
        // Two fingers on the glass, and then out to the side with what they hold.
        val other = if (side > 0) "right_arm" else "left_arm"
        if (root.hasChild(other)) root.getChild(other).let {
            it.xRot = Mth.lerp(held.pinch, it.xRot, -1.5f + 0.1f * held.pull)
            it.yRot = Mth.lerp(held.pinch, it.yRot, side * (-0.62f + 1.25f * held.pull))
            it.zRot = Mth.lerp(held.pinch, it.zRot, 0f)
        }
    }

    /** Whether the hand with the mirror is the right one: a left-handed fighter keeps the weapon in the left. */
    private fun right(holder: LivingEntity) = holder.mainArm == HumanoidArm.LEFT

    private fun first(id: Int) = Minecraft.getInstance().let { id == it.player?.id && it.options.cameraType == CameraType.FIRST_PERSON }

    /** Whether the hand of [id] without the weapon is taken by the mirror, whatever else it holds. */
    @JvmStatic
    fun busy(id: Int): Boolean = glasses[id]?.let { !it.over || it.since < OUT } ?: false

    /** One's own hands: one holds it up, the other comes to the glass. `true`: that one is taken by it as well. */
    @JvmStatic
    fun hands(partial: Float, poses: PoseStack, collector: SubmitNodeCollector, player: LocalPlayer, light: Int): Boolean {
        val held = held(glasses[player.id] ?: return false, partial, player)
        if (held.much <= 0.01f) return false
        val side = if (right(player)) 1f else -1f
        fun between(low: Vector3f, high: Vector3f) = low.lerp(high, held.pinch)
        val fist = between(Vector3f(side * 0.35f, -0.33f, -0.72f), Vector3f(side * 0.25f, -0.26f, -0.64f)).add(0f, -0.7f * (1 - held.much), 0f)
        arm(player, side, fist, Vector3f(-side * 0.35f, 0.75f, -0.5f), GRIP, SLIGHT, poses, collector, light)
        poses.pushPose()
        poses.translate(fist.x, fist.y, fist.z)
        // To the eye, but not quite: it is a thing one glances at.
        poses.mulPose(Axis.YP.rotation(-side * 0.3f))
        poses.mulPose(Axis.XP.rotation(-0.12f))
        mirror(poses, collector, held, light)
        poses.popPose()
        if (held.pinch <= 0.01f) return false
// They have hold of the end of the thread, wherever that is; the glass gone, they go down from there.
        if (held.glass.stage != Stage.BROKEN) Matrix4f(poses.last().pose()).invert().transformPosition(thread, tip)
        val fingers = Vector3f(tip).add(0f, -0.7f * (1 - held.pinch), 0.012f)
        arm(player, -side, fingers, Vector3f(side * 0.3f, 0.9f, -0.25f), 0f, SLIGHTER, poses, collector, light)
        return true
    }

    /** One's own arm, right with [side] 1 and left with -1: it comes along [way], and [tip] is [deep] pixels within the end of it. */
    private fun arm(player: LocalPlayer, side: Float, tip: Vector3f, way: Vector3f, deep: Float, size: Float, poses: PoseStack, collector: SubmitNodeCollector, light: Int) {
        val renderer = Minecraft.getInstance().entityRenderDispatcher.getPlayerRenderer(player)
        val part = if (side > 0) renderer.model.rightArm else renderer.model.leftArm
        val texture = player.skin.body().texturePath()
        // Where the end of it comes to by itself: the part is at rest while a hand is drawn.
        part.resetPose()
        part.zRot = side * 0.1f
        val end = PoseStack().also(part::translateAndRotate).last().pose().transformPosition(fist(part, deep))
        poses.pushPose()
        poses.translate(tip.x, tip.y, tip.z)
        poses.mulPose(Quaternionf().rotationTo(Vector3f(0f, 1f, 0f), way.normalize()))
        // A slight one is as long as any: it must come from beyond the edge of the screen.
        poses.scale(size, if (size < SLIGHT) SLIGHT * 1.15f else size, size)
        poses.translate(-end.x, -end.y, -end.z)
        if (side > 0) renderer.renderRightHand(poses, collector, light, texture, player.isModelPartShown(PlayerModelPart.RIGHT_SLEEVE))
        else renderer.renderLeftHand(poses, collector, light, texture, player.isModelPartShown(PlayerModelPart.LEFT_SLEEVE))
        poses.popPose()
    }

    /** A place [deep] pixels within the end of an arm: a handle goes through the fist and not before it. */
    private fun fist(arm: ModelPart, deep: Float): Vector3f = arm.getRandomCube(RandomSource.create(0)).let { Vector3f((it.minX + it.maxX) / 32, (it.maxY - deep) / 16, 0f) }

    /** Somebody else's: [poses] are those of the whole body, [model] has its pose already. */
    @JvmStatic
    fun inHand(poses: PoseStack, collector: SubmitNodeCollector, light: Int, state: LivingEntityRenderState, model: Model<*>) {
        val held = state.getData(HELD) ?: return
        val root = model.root()
        val name = if (right(held.holder)) "right_arm" else "left_arm"
        if (drawing || held.much <= 0.01f || !root.hasChild(name)) return
        poses.pushPose()
        root.translateAndRotate(poses)
        val at = PoseStack().also(root.getChild(name)::translateAndRotate).last().pose().transformPosition(fist(root.getChild(name), GRIP))
        poses.translate(at.x, at.y, at.z)
        // A model stands on its head: up is down in it, and before it is behind.
        poses.mulPose(Axis.ZP.rotationDegrees(180f))
        poses.mulPose(Axis.YP.rotation(atan2(at.x, -at.z) * 0.8f))
        poses.mulPose(Axis.XP.rotation(-0.15f))
        mirror(poses, collector, held, light)
        poses.popPose()
    }

    /** `true`: that hand of [state]'s has the mirror in it, and nothing else. */
    @JvmStatic
    fun fills(state: LivingEntityRenderState, arm: HumanoidArm): Boolean = state.getData(HELD)?.let { it.much > 0.01f && (arm == HumanoidArm.RIGHT) == right(it.holder) } ?: false

    // ── The mirror ──────────────────────────────────────────────────────────

    fun submit(context: LevelRenderContext) {
        val partial = Minecraft.getInstance().deltaTracker.getGameTimeDeltaPartialTick(false)
        for (glass in glasses.values) {
            val level = Minecraft.getInstance().level ?: return
            val holder = level.getEntity(glass.told.caster) as? LivingEntity ?: continue
            val body = level.getEntity(glass.told.body) as? LivingEntity
            val at = place(holder, partial)
            if (Imitations.handless(holder)) alone(context, glass, holder, at, partial)
            if (body != null) wound(context, glass, body, at, partial)
        }
    }

    /** About where the glass is in the world: what leaves the wound goes there. */
    private fun place(holder: LivingEntity, partial: Float): Vec3 {
        val side = if (right(holder)) 1.0 else -1.0
        if (first(holder.id)) {
            val look = holder.getViewVector(partial)
            val facing = Facing(look, Vec3.ZERO)
            return holder.getEyePosition(partial).add(look.scale(0.7)).add(facing.right.scale(side * 0.27))
        }
        val at = Imitations.before(holder, partial, 0.8)
        if (Imitations.handless(holder)) return at
        val ahead = Imitations.ahead(holder, partial)
        return at.add(Vec3(-ahead.z, 0.0, ahead.x).scale(side * 0.25))
    }

    /** What has no hands has it stand in the air before its eyes. */
    private fun alone(context: LevelRenderContext, glass: Glass, holder: LivingEntity, at: Vec3, partial: Float) {
        val camera = context.levelState().cameraRenderState.pos
        val back = holder.getEyePosition(partial).subtract(at)
        val poses = context.poseStack()
        poses.pushPose()
        poses.translate(at.x - camera.x, at.y - camera.y, at.z - camera.z)
        poses.mulPose(Axis.YP.rotation(atan2(back.x, back.z).toFloat()))
        poses.mulPose(Axis.XP.rotation(-atan2(back.y, back.horizontalDistance()).toFloat()))
        poses.scale(1.5f, 1.5f, 1.5f)
        poses.translate(0f, -MIDDLE, 0f)
        mirror(poses, context.submitNodeCollector(), held(glass, partial, holder), LightCoordsUtil.getLightCoords(holder.level(), BlockPos.containing(at)))
        poses.popPose()
    }

    /** From 0 to 1 and a little over before it stands. */
    private fun spring(t: Float): Float = if (t <= 0f) 0f else 1 - exp(-4.2f * t) * cos(6.5f * t)

    /** The whole of it, with the fist at nought, the crown up and the glass to the holder's eyes. */
    private fun mirror(poses: PoseStack, collector: SubmitNodeCollector, held: Held, light: Int) {
        val (glass, partial) = held.glass to held.partial
        val (age, since) = glass.age + partial to glass.since + partial
        val burst = if (glass.stage == Stage.BROKEN) (since - 1).coerceAtLeast(0f) else 0f
        val away = if (glass.stage == Stage.AWAY) since / 8f else if (glass.stage == Stage.BROKEN) (since - 9) / 8f else 0f
        val there = smooth(age / 4f) * (1 - smooth((away - 0.55f) / 0.45f))
        if (there <= 0.02f) return
        val shock = exp(-0.38f * (glass.jolt + partial))
        val recoil = if (glass.stage == Stage.PULLED) smooth(since / 3f) else if (glass.torn) exp(-0.35f * since) else 0f
        val side = if (right(held.holder)) 1f else -1f
        poses.pushPose()
        // Up out of the sleeve and over once; back the way it came.
        poses.mulPose(Axis.ZP.rotation(0.03f * sin(age * 0.09f) + side * 0.3f * shock * cos((glass.jolt + partial) * 1.5f) + side * 0.22f * recoil))
        poses.mulPose(Axis.XP.rotation(-2.3f * (1 - spring(age / 11f)) - 2.3f * smooth(away) + 0.022f * sin(age * 0.13f) - 0.25f * shock))
        poses.mulPose(Axis.YP.rotation(side * (3.14f * (1 - smooth(age / 8f)) + 0.35f * recoil + 0.02f * sin(since * 2.1f) * held.pinch)))
        poses.scale(there, there, there)
        poses.translate(0f, MIDDLE, 0f)
        val white = if (glass.stage == Stage.BROKEN) 0.35f * (1 - smooth(since / 5f)) else 0f
        for ((mesh, tint) in METAL) mesh.submit(poses, collector, RenderTypes.entityCutout(Plaster.PLAIN), light, tint, white = white)
        val lit = LightCoordsUtil.max(light, DIM)
        if (burst > 0f) shards(poses, collector, burst, lit)
        else {
            // There is a breath on it first, and again when another comes into it.
            val clear = smooth((minOf(age - 6, glass.fresh + partial + (if (glass.fresh == glass.age) 0 else 2)) - 1) / 7f)
            PANE.submit(poses, collector, RenderTypes.entityCutout(Plaster.PLAIN), lit, blend(0xF2F4F2, 0x61717C, clear))
            gleam(poses, collector, age, glass, partial, lit)
            val body = Minecraft.getInstance().level?.getEntity(glass.told.body) as? LivingEntity
            if (body != null && clear > 0.02f) print(poses, collector, glass, held.holder, body, clear, since, partial)
            if (glass.told.cracks > 0) cracks(poses, collector, glass.told.cracks, lit)
        }
        poses.popPose()
    }

    /** Two pale streaks that lie across the glass, and one bright that runs over it: at first, with a new face in it, and now and then. */
    private fun gleam(poses: PoseStack, collector: SubmitNodeCollector, age: Float, glass: Glass, partial: Float, light: Int) {
        val mesh = Mesh()
        fun streak(from: Float, wide: Float, rgb: Int, z: Float) {
            for (y in -ROWS until ROWS) {
                val half = half(y)
                val x = from + (y + 0.5f) * 0.6f
                val (a, b) = (x - wide / 2).roundToInt().coerceAtLeast(-half) to (x + wide / 2).roundToInt().coerceAtMost(half)
                if (b > a) mesh.box(a * P, y * P, z, b * P, (y + 1) * P, z + 0.1f * P, 64f, rgb)
            }
        }
        streak(-3.4f, 2f, 0x82939C, 0.45f * P)
        streak(-0.6f, 1f, 0x7A8B94, 0.45f * P)
        val runs = minOf((age - 7) / 7f, 9f).takeIf { it in 0f..1f } ?: ((glass.fresh + partial) / 7f).takeIf { it in 0f..1f && glass.fresh != glass.age } ?: ((age % 74) / 9f).takeIf { it in 0f..1f && age > 20 }
        if (runs != null) streak(-11f + 22f * runs, 3f, 0xF6FBFB, 2.4f * P)
        mesh.submit(poses, collector, RenderTypes.entityCutout(Plaster.PLAIN), light)
    }

    /** Whoever is in the glass, as they are now, turned as they are turned to the holder and left for right; thin as a print. */
    private fun print(poses: PoseStack, collector: SubmitNodeCollector, glass: Glass, holder: LivingEntity, body: LivingEntity, clear: Float, since: Float, partial: Float) {
        val view = Minecraft.getInstance().gameRenderer.gameRenderState().levelRenderState.cameraRenderState
        val light = LightCoordsUtil.max(LightCoordsUtil.getLightCoords(body.level(), BlockPos.containing(body.eyePosition)), DIM)
        val state = Minecraft.getInstance().entityRenderDispatcher.extractEntity(body, partial)
        state.shadowPieces.clear()
        val tall = body.bbHeight
        val fit = minOf(H * 0.86f / tall, W * 1.1f / body.bbWidth)
        val away = body.getPosition(partial).subtract(holder.getPosition(partial))
        val face = -atan2(-away.x, -away.z).toFloat()
        val main = glass.told.wounds.maxByOrNull { it.much }
        val pinched = if (glass.stage == Stage.PINCHED) Mth.clamp(since / 5f, 0f, 1f) else if (glass.stage == Stage.PULLED) 1f else 0f
        val out = drawn(glass, since)
        poses.pushPose()
        poses.translate(0f, -tall * fit / 2, 1.1f * P)
        // Where the wound is on the print: its side as the holder sees it, turned over by the glass.
        fun spot(side: Float, high: Float): Vector3f {
            val turn = Math.toRadians((side + Mth.rotLerp(partial, body.yBodyRotO, body.yBodyRot)).toDouble()).toFloat() + face
            return Vector3f(sin(turn) * body.bbWidth * 0.3f, tall * high, 0f)
        }
        poses.pushPose()
        poses.scale(-fit, fit, fit * THIN)
        val pinch = if (main == null || pinched <= 0f) null else {
            // Up out of the glass first; pulled, it follows the hand aside.
            val lift = tall * (0.12f * pinched + 0.16f * out) / THIN
            val tremble = 0.02f * tall * sin(since * 1.7f) * (pinched - out * 0.5f)
            Casts.Pinch(spot(main.side, main.high), Vector3f(-tall * 0.62f * out + tremble, tall * 0.08f * out, lift), tall * (0.26f - 0.08f * out))
        }
        poses.pushPose()
        poses.mulPose(Axis.YP.rotation(face))
        // The pinch is told in the print's own turn.
        val turned = pinch?.let { Casts.Pinch(it.at.rotateY(-face), it.by.rotateY(-face), it.radius) }
        // Whoever is in the glass may have a mirror too, and that one shows nothing.
        drawing = true
        try {
            Casts.put(poses, collector, view, state, Casts.Look(grown = clear, plaster = false, tall = tall, pinch = turned))
        } finally {
            drawing = false
        }
        poses.popPose()
        poses.popPose()
        val from = main?.let { spot(it.side, it.high) }?.let { Vector3f(-it.x * fit, it.y * fit, 1.6f * P) }
        val to = from?.let { Vector3f(it).add(tall * fit * 0.62f * out, tall * fit * 0.08f * out, tall * fit * (0.12f * pinched + 0.3f * out)) }
        to?.let { poses.last().pose().transformPosition(it, thread) }
        val marks = Mesh()
        for ((n, wound) in glass.told.wounds.withIndex()) {
            val big = (0.45f + sqrt(wound.much / 20f)).coerceAtMost(1.2f) * tall * fit * 0.12f * clear * (1 + 0.6f * out)
            val p = spot(wound.side, wound.high).let { Vector3f(-it.x * fit, it.y * fit, 1.6f * P) }
            if (wound === main && pinched > 0f) p.add(tall * fit * 0.62f * out, tall * fit * 0.08f * out, tall * fit * (0.12f * pinched + 0.16f * out))
            for (k in -1..1) {
                val slant = 0.5f + n * 0.7f
                val c = Vector3f(p).add(k * big * 0.42f * cos(slant + 1.57f), k * big * 0.42f * sin(slant + 1.57f), 0f)
                val long = big * (if (k == 0) 1f else 0.7f)
                marks.spike(Vector3f(c).add(cos(slant) * long, sin(slant) * long, 0f), Vector3f(c).sub(cos(slant) * long, sin(slant) * long, 0f), big * 0.26f, if (k == 0) 0xC2231C else 0x7C1212, shoulder = 0.5f)
            }
            // What is held between the fingers goes white.
            if (wound === main && pinched > 0f) marks.speck(p.x, p.y, p.z + 0.3f * P, big * (0.4f + 0.5f * pinched) * (1 - 0.5f * out), 0xFFFFFF, 64f)
        }
        // Drawn far enough, it is a thread from the glass to the hand.
        if (out > 0.05f && from != null && to != null) {
            for (k in 0..2) marks.spike(Vector3f(from).add(0f, (k - 1) * 0.5f * P, 0f), Vector3f(to), 0.55f * P * (1.2f - 0.7f * out), if (k == 1) 0xF2ECE2 else 0xA8302A, shoulder = 0.2f)
        }
        marks.submit(poses, collector, RenderTypes.entityCutout(Plaster.PLAIN), light)
        poses.popPose()
    }

    /** What the blows have done to the glass: each a star of its own with crooked rays, and the ones before stay. */
    private fun cracks(poses: PoseStack, collector: SubmitNodeCollector, many: Int, light: Int) {
        val mesh = Mesh()
        for (n in 0 until many.coerceAtMost(STARS.size)) {
            val r = RandomSource.create(31L + n)
            val (x, y) = STARS[n]
            for (ray in 0 until 6) {
                var a = ray * 1.047f + r.nextFloat() * 0.6f
                var p = Vector3f(x * W, y * H, 2.2f * P)
                for (part in 0 until 3) {
                    val long = (1.1f + 1.7f * r.nextFloat()) * P * (1 - part * 0.2f)
                    val next = Vector3f(p).add(cos(a) * long, sin(a) * long, 0f)
                    // Not past the frame.
                    if ((next.x / (W / 2)).let { it * it } + (next.y / (H / 2)).let { it * it } > 0.95f) break
                    mesh.spike(p, next, (0.36f - part * 0.08f) * P, if (ray % 2 == 0) 0xF4F8F8 else 0xAEBCC0, shoulder = 0.4f)
                    p = next
                    a += (r.nextFloat() - 0.5f) * 1.3f
                }
            }
        }
        mesh.submit(poses, collector, RenderTypes.entityCutout(Plaster.PLAIN), light)
    }

    /** The glass comes out of the frame in pieces that fit together: a ring about the heart of the crack and one along the frame. */
    private fun shards(poses: PoseStack, collector: SubmitNodeCollector, burst: Float, light: Int) {
        val mesh = Mesh()
        for ((n, shard) in SHARDS.withIndex()) {
            val r = RandomSource.create(17L * n)
            val c = Vector3f(shard[0]).add(shard[1]).add(shard[2]).div(3f)
            val small = 1 - smooth((burst - 5 - 4 * r.nextFloat()) / 7f)
            if (small <= 0.02f) continue
            val spin = Quaternionf().rotationAxis(burst * (0.12f + 0.25f * r.nextFloat()), Vector3f(r.nextFloat() - 0.5f, r.nextFloat() - 0.5f, r.nextFloat() - 0.5f).normalize())
            val go = Vector3f(c.x * 1.6f + (r.nextFloat() - 0.5f) * 0.03f, c.y * 1.1f + 0.05f, 0.05f + 0.07f * r.nextFloat()).mul(burst * 0.16f).add(c).add(0f, -0.0011f * burst * burst, P)
            val p = shard.map { spin.transform(Vector3f(it).sub(c)).mul(small).add(go) }
            val rgb = SPLINTERS[n % SPLINTERS.size]
            val uv = floatArrayOf(0f, 0.1f, 0.1f, 0.1f, 0.1f, 0f, 0.1f, 0f)
// The game lights a face seen from behind as if it looked down: whichever side is to the holder is the front.
            val front = Vector3f(p[1]).sub(p[0]).cross(Vector3f(p[2]).sub(p[0])).z >= 0
            mesh.quad(p[0], if (front) p[1] else p[2], if (front) p[2] else p[1], if (front) p[2] else p[1], uv, rgb, Vector3f(0f, 1f, 0f))
        }
        mesh.submit(poses, collector, RenderTypes.entityCutout(Plaster.PLAIN), light)
    }

    // ── The body itself ─────────────────────────────────────────────────────

    private fun wound(context: LevelRenderContext, glass: Glass, body: LivingEntity, mirror: Vec3, partial: Float) {
        if (glass.stage != Stage.PINCHED && glass.stage != Stage.PULLED && !(glass.stage == Stage.BROKEN)) return
        val main = glass.told.wounds.maxByOrNull { it.much } ?: return
        val since = glass.since + partial
        val left = if (glass.stage == Stage.BROKEN) 1 - smooth(if (glass.torn) (since - BLEEDS + 10) / 10f else (since - 2) / 14f) else 1f
        if (left <= 0.02f) return
        val out = if (glass.stage == Stage.PULLED) smooth(since / 5f) else if (glass.torn) left * (0.65f + 0.2f * sin(since * 0.63f)) else 0f
        val yaw = (Mth.rotLerp(partial, body.yBodyRotO, body.yBodyRot) + main.side) * Mth.DEG_TO_RAD
        val aside = Vector3f(-sin(yaw), 0f, cos(yaw)).mul(body.bbWidth * 0.42f).add(0f, body.bbHeight * main.high, 0f)
        val here = body.getPosition(partial)
        // One's own body is not seen from within; the dust leaving it is.
        if (!first(body.id)) {
            val view = context.levelState().cameraRenderState
            val poses = context.poseStack()
            poses.pushPose()
            poses.translate(here.x - view.pos.x, here.y - view.pos.y, here.z - view.pos.z)
            fun patch(wide: Float, tint: Int) = Casts.put(
                poses, context.submitNodeCollector(), view, Minecraft.getInstance().entityRenderDispatcher.extractEntity(body, partial),
                Casts.Look(tall = body.bbHeight, tint = tint, patch = Casts.Patch(aside, body.bbHeight * wide)),
            )
            if (glass.stage == Stage.PINCHED) patch(0.17f * smooth(since / 5f), 0xFFFFFF) else patch((0.15f + 0.24f * out) * left, blend(0xFFFFFF, 0xA01A16, smooth(since / 4f + if (glass.stage == Stage.BROKEN) 1f else 0f)))
            poses.popPose()
        }
        if (out <= 0.02f) return
        val from = here.add(Vec3(aside.x.toDouble(), aside.y.toDouble(), aside.z.toDouble()))
        // While there is a mirror it runs there; after that, down.
        val runs = glass.torn
        val way = if (runs) Vec3(aside.x * 0.4, -aside.y.toDouble(), aside.z * 0.4) else mirror.subtract(from)
        val camera = context.levelState().cameraRenderState.pos
        val mesh = Mesh()
        val r = RandomSource.create(77)
        val long = way.length()
        for (i in 0 until (10 + long * 7).toInt().coerceAtMost(90)) {
            val t = (r.nextFloat() + since * (0.9f / long.toFloat().coerceAtLeast(2f)) * (0.35f + 0.2f * r.nextFloat())) % 1f
            // Loose at the wound, and drawn thin into the glass.
            val wide = (0.32f * (1 - t) * (1 - t) + 0.03f) * body.bbWidth
            val a = r.nextFloat() * 6.283f + t * 5
            val p = way.scale(t.toDouble()).add(cos(a) * wide.toDouble(), sin(a) * wide.toDouble() + (if (runs) 0.0 else 0.25 * sin(t * PI)), sin(a * 1.3) * wide.toDouble())
            mesh.speck(p.x.toFloat(), p.y.toFloat(), p.z.toFloat(), (0.03f + 0.04f * r.nextFloat()) * (1 - 0.5f * t) * out.coerceAtMost(1f), blend(0xB4231B, 0xE8D9CC, t * t), 64f)
        }
        val poses = context.poseStack()
        poses.pushPose()
        poses.translate(from.x - camera.x, from.y - camera.y, from.z - camera.z)
        mesh.submit(poses, context.submitNodeCollector(), RenderTypes.entityCutout(Plaster.PLAIN), LightCoordsUtil.getLightCoords(body.level(), BlockPos.containing(from)))
        poses.popPose()
    }

    // ── What it is made of ──────────────────────────────────────────────────

    /** A pixel of it: it is a thing for a hand, and finer than a block. */
    private const val P = 1 / 76f
    private const val ROWS = 8
    private const val W = 11 * P
    private const val H = 15 * P
    /** From the fist to the middle of the glass. */
    private const val MIDDLE = 25.5f * P
    /** How deep in the fist the handle is, in pixels of the arm, and how slight one's own arms are beside so small a thing. */
    private const val GRIP = 1.7f
    private const val SLIGHT = 0.6f
    /** The one that comes to the glass must not hide it, nor the one behind it. */
    private const val SLIGHTER = 0.42f
    private const val THIN = 0.05f
    private val DIM = LightCoordsUtil.pack(8, 0)
    private const val OUT = 22
    private const val BLEEDS = 44
    /** Where on the glass the blows land, in shares of it. */
    private val STARS = listOf(0.2f to 0.2f, -0.2f to -0.12f, 0.12f to -0.28f)
    private val SPLINTERS = intArrayOf(0xB9CED8, 0xE9F3F6, 0x9DB4C0, 0xFFFFFF)

    /** The end of the last thread drawn, where the renderer has it, and of one's own, before one's eyes. */
    private val thread = Vector3f()
    private val tip = Vector3f()

    /** Whoever is in a glass is being drawn. */
    private var drawing = false

    private fun oval(x: Float, y: Float) = sqrt((x / 5.5f).let { it * it } + (y / 7.5f).let { it * it })

    /** Half the width of the glass in the row [y]. */
    private fun half(y: Int): Int = sqrt((1 - ((y + 0.5f) / 8f).let { it * it }).coerceAtLeast(0f)).let { (it * 5.8f).roundToInt() }

    /** From the neck down: how thick the handle is, pixel by pixel. */
    private val TURNED = floatArrayOf(1.6f, 2.6f, 1.6f, 1.2f, 1.6f, 1.6f, 1.6f, 1.6f, 1.6f, 2.1f, 2.1f, 2.1f, 2.1f, 2.1f, 2.1f, 2.1f, 1.6f, 1.6f, 1.6f, 1.6f, 1.6f, 1.6f, 1.2f, 2.6f, 1.6f, 2.6f, 2.6f, 2.6f, 1.6f)
    private const val NECK = -11

    private enum class Metal(val rgb: Int) { BRASS(0xD8A548), DEEP(0x8E6126), BRIGHT(0xFFDE94), STONE(0x7C8FF2), SPARK(0xDCE4FF) }

    /** What is at a pixel, the middle of the glass at nought: the frame with its beads, the stone over it, the turned handle, a star on the back. */
    private fun metal(x: Int, y: Int, z: Int): Metal? {
        val (cx, cy, cz) = Triple(x + 0.5f, y + 0.5f, z + 0.5f)
        val far = oval(cx, cy)
        val down = NECK - y
        val aside = abs(cx)
        val bead = (0 until 8).any { k -> val a = k * 0.7854f + 0.3927f; abs(cx - 6.9f * cos(a)) < 0.8f && abs(cy - 9.1f * sin(a)) < 0.8f }
        return when {
            down in TURNED.indices -> TURNED[down].let { thick -> if (hypot(cx, cz + 0.5f) > thick) null else if (thick > 2.5f) Metal.BRIGHT else if (thick < 1.5f || down in 9..15 && (down + x + z).mod(3) == 0) Metal.DEEP else Metal.BRASS }
            bead && z in -2..1 -> Metal.BRIGHT
            far in 1.02f..1.36f && z in -2..0 -> if (far < 1.17f && z == 0) Metal.DEEP else Metal.BRASS
            far < 1.02f && z == -2 -> if (far in 0.72f..0.86f) Metal.DEEP else Metal.BRASS
            z == -3 && far < 0.7f && aside * abs(cy) < 1.6f -> Metal.BRIGHT
            // The stone in its claws.
            y in 10..12 && aside < 1f && z in -2..1 -> if (y == 12 && x == -1 || z == 1 && y == 11 && x == -1) Metal.SPARK else Metal.STONE
            y in 9..11 && aside < 2f && z in -2..0 || y == 13 && aside < 1f && z in -1..0 -> Metal.BRASS
            y == 9 && aside < 4f && z in -1..0 -> Metal.BRASS
            // The frame is set on the handle between two curls.
            y in -11..-9 && aside < 4.6f - (-9 - y) * 1.2f && z in -1..0 -> Metal.BRASS
            y == -11 && aside in 3f..4f && z in -2..1 -> Metal.BRIGHT
            else -> null
        }
    }

    private val METAL: List<Pair<Mesh, Int>> by lazy {
        Metal.entries.flatMap { kind ->
            Mesh.voxels(-9..8, -40..13, -4..3, mapOf(Plaster.PLAIN to 64f)) { x, y, z -> if (metal(x, y, z) == kind) Plaster.PLAIN else null }.values.map { it.scaled(16 * P) to kind.rgb }
        }
    }

    /** Lighter above and deeper below, as a glass is that has a sky over it. */
    private val PANE: Mesh by lazy {
        Mesh().also { for (y in -ROWS until ROWS) if (half(y) > 0) it.box(-half(y) * P, y * P, -P, half(y) * P, (y + 1) * P, 0.4f * P, 64f, blend(0xB4BCC4, 0xFFFFFF, (y + ROWS) / (2f * ROWS))) }
    }

    private val SHARDS: List<List<Vector3f>> by lazy {
        val r = RandomSource.create(9)
        val heart = Vector3f(0.1f * W, 0.08f * H, 0f)
        fun ring(share: Float) = List(7) { k -> (k * 0.8976f + (r.nextFloat() - 0.5f) * 0.4f).let { a -> Vector3f(cos(a) * W / 2 * share, sin(a) * H / 2 * share, 0f) } }
        val (near, rim) = ring(0.55f) to ring(1f)
        (0 until 7).flatMap { k -> val n = (k + 1) % 7; listOf(listOf(heart, near[k], near[n]), listOf(near[k], rim[k], rim[n]), listOf(near[k], rim[n], near[n])) }
    }
}
