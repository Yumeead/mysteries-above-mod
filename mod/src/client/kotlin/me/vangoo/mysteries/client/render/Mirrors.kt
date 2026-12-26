package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import me.vangoo.mysteries.net.payload.TowerPayload.Mirror
import me.vangoo.mysteries.net.payload.TowerPayload.Mirror.Stage
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.CameraType
import net.minecraft.client.Minecraft
import net.minecraft.client.model.Model
import net.minecraft.client.player.LocalPlayer
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.core.BlockPos
import net.minecraft.util.LightCoordsUtil
import net.minecraft.util.Mth
import net.minecraft.util.RandomSource
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.PlayerModelPart
import net.minecraft.world.phys.Vec3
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
 * | ticks | |
 * |---|---|
 * | 0–12 | the frame comes together piece by piece in the left hand, the glass clouds and clears, and whoever is looked at stands in it alive |
 * | the pinch | the print comes up out of the glass between two fingers; a white spot on the body itself |
 * | the pull | it is drawn out into a thread, the wound spreads on the body, and red dust runs from it to the mirror |
 * | the end | the glass cracks clean in two and the halves come apart; or it is folded up, if nothing came of it |
 */
object Mirrors {

    private class Glass(var told: Mirror) {
        var age = 0
        /** Since this body has been in it. */
        var fresh = 0
        var stage = Stage.SHOWN
        var since = 0
        val over get() = stage == Stage.AWAY || stage == Stage.BROKEN
    }

    /** How the arms of the holder are: the left with the mirror, the right at the glass and then away from it. */
    private class Held(val much: Float, val pinch: Float, val pull: Float)

    private val HELD: RenderStateDataKey<Held> = RenderStateDataKey.create { "mysteries_above:mirror" }
    private val glasses = HashMap<Int, Glass>()

    fun accept(told: Mirror) {
        val old = glasses[told.caster]
        if (told.stage == Stage.SHOWN && (old == null || old.over)) { glasses[told.caster] = Glass(told); return }
        val glass = old ?: return
        if (glass.told.body != told.body) glass.fresh = 0
        // Folded or broken, it keeps the wounds it had: they are let go of with it.
        glass.told = told
        if (glass.stage != told.stage) { glass.stage = told.stage; glass.since = 0 }
    }

    fun clear() = glasses.clear()

    fun tick() = glasses.values.removeIf {
        it.age++; it.fresh++; it.since++
        // Nobody says that a holder who is gone has let go of it.
        it.over && it.since > OUT || Minecraft.getInstance().level?.getEntity(it.told.caster) == null
    }

    // ── The holder ──────────────────────────────────────────────────────────

    private fun held(glass: Glass, partial: Float): Held {
        val since = glass.since + partial
        val much = smooth((glass.age + partial) / 7f) * if (glass.over) 1 - smooth((since - 4) / 9f) else 1f
        val pinch = if (glass.stage == Stage.PINCHED) smooth(since / 5f) else if (glass.stage == Stage.PULLED) 1f else if (glass.stage == Stage.BROKEN) 1 - smooth(since / 8f) else 0f
        return Held(much, pinch, drawn(glass, since))
    }

    /** How far the print is drawn out. */
    private fun drawn(glass: Glass, since: Float) = when (glass.stage) {
        Stage.PULLED -> smooth(since / 7f) * (0.45f + 0.55f * (since / PULL).coerceAtMost(1f))
        Stage.BROKEN -> 1 - smooth(since / 3f)
        else -> 0f
    }

    @JvmStatic
    fun extract(entity: LivingEntity, state: LivingEntityRenderState, partial: Float) = state.setData(HELD, glasses[entity.id]?.let { held(it, partial) })

    internal fun bend(model: Model<*>, state: Any?) {
        val held = (state as? LivingEntityRenderState)?.getData(HELD) ?: return
        val root = model.root()
        if (root.hasChild("left_arm")) root.getChild("left_arm").let {
            it.xRot = Mth.lerp(held.much, it.xRot, -1.35f)
            it.yRot = Mth.lerp(held.much, it.yRot, 0.38f)
            it.zRot = Mth.lerp(held.much, it.zRot, 0f)
        }
        // Two fingers on the glass, and then out to the side with what they hold.
        if (root.hasChild("right_arm")) root.getChild("right_arm").let {
            it.xRot = Mth.lerp(held.pinch, it.xRot, -1.35f + 0.1f * held.pull)
            it.yRot = Mth.lerp(held.pinch, it.yRot, -0.75f + 1.25f * held.pull)
            it.zRot = Mth.lerp(held.pinch, it.zRot, 0f)
        }
    }

    private fun first(id: Int) = Minecraft.getInstance().let { id == it.player?.id && it.options.cameraType == CameraType.FIRST_PERSON }

    /** One's own hands: the left holds it up, the right comes to the glass. `false`: they do no such thing now. */
    @JvmStatic
    fun hands(partial: Float, poses: PoseStack, collector: SubmitNodeCollector, player: LocalPlayer, light: Int): Boolean {
        val held = held(glasses[player.id] ?: return false, partial)
        if (held.much <= 0.01f) return false
        val renderer = Minecraft.getInstance().entityRenderDispatcher.getPlayerRenderer(player)
        val texture = player.skin.body().texturePath()
        for (side in listOf(1f, -1f)) {
            val much = if (side < 0) held.much else held.pinch
            if (much <= 0.01f) continue
            poses.pushPose()
            if (side < 0) poses.translate(0.08f, -0.04f - 0.8f * (1 - much), -0.72f)
            else poses.translate(-0.5f + 0.26f * held.pull, 0.25f - 0.8f * (1 - much) - 0.02f * held.pull, -0.8f + 0.08f * held.pull)
            poses.mulPose(Axis.YP.rotationDegrees(182f))
            poses.mulPose(Axis.XP.rotationDegrees(45f))
            poses.mulPose(Axis.ZP.rotationDegrees(side * -41f))
            poses.translate(side * 0.3f, -1.1f, 0.45f)
            if (side > 0) renderer.renderRightHand(poses, collector, light, texture, player.isModelPartShown(PlayerModelPart.RIGHT_SLEEVE))
            else renderer.renderLeftHand(poses, collector, light, texture, player.isModelPartShown(PlayerModelPart.LEFT_SLEEVE))
            poses.popPose()
        }
        return true
    }

    // ── The mirror ──────────────────────────────────────────────────────────

    fun submit(context: LevelRenderContext) {
        val partial = Minecraft.getInstance().deltaTracker.getGameTimeDeltaPartialTick(false)
        for (glass in glasses.values) {
            val level = Minecraft.getInstance().level ?: return
            val holder = level.getEntity(glass.told.caster) as? LivingEntity ?: continue
            val body = level.getEntity(glass.told.body) as? LivingEntity
            val at = place(holder, partial)
            mirror(context, glass, holder, body, at, partial)
            if (body != null) wound(context, glass, body, at, partial)
        }
    }

    /** In the left hand, or low on the left before one's own eyes. */
    private fun place(holder: LivingEntity, partial: Float): Vec3 {
        if (first(holder.id)) {
            val look = holder.getViewVector(partial)
            val facing = Facing(look, Vec3.ZERO)
            return holder.getEyePosition(partial).add(look.scale(0.9)).add(facing.right.scale(-0.4)).add(facing.up.scale(-0.08))
        }
        val yaw = Mth.rotLerp(partial, holder.yBodyRotO, holder.yBodyRot) * Mth.DEG_TO_RAD
        val ahead = Vec3(-sin(yaw).toDouble(), 0.0, cos(yaw).toDouble())
        val left = Vec3(cos(yaw).toDouble(), 0.0, sin(yaw).toDouble())
        return holder.getPosition(partial).add(ahead.scale(0.42 + holder.bbWidth * 0.5)).add(left.scale(0.2)).add(0.0, holder.bbHeight * 0.74 + 0.04, 0.0)
    }

    private fun mirror(context: LevelRenderContext, glass: Glass, holder: LivingEntity, body: LivingEntity?, at: Vec3, partial: Float) {
        val view = context.levelState().cameraRenderState
        val poses = context.poseStack()
        val collector = context.submitNodeCollector()
        val (age, since) = glass.age + partial to glass.since + partial
        val light = LightCoordsUtil.getLightCoords(holder.level(), BlockPos.containing(at))
        val back = holder.getEyePosition(partial).subtract(at)
        // The size of one in the hand for others, and a third less than life before one's own eyes, or it would hide the fight.
        val size = if (first(holder.id)) 1f else 1.15f
        val gone = if (glass.stage == Stage.AWAY) smooth(since / 12f) else 0f
        val split = if (glass.stage == Stage.BROKEN) (since - 3).coerceAtLeast(0f) else 0f
        poses.pushPose()
        poses.translate(at.x - view.pos.x, at.y - view.pos.y, at.z - view.pos.z)
        poses.mulPose(Axis.YP.rotation(atan2(back.x, back.z).toFloat()))
        poses.mulPose(Axis.XP.rotation(-atan2(back.y, back.horizontalDistance()).toFloat()))
        poses.scale(size, size, size)
        val white = if (glass.stage == Stage.BROKEN) 0.8f * (1 - smooth(since / 6f)) else 0f
        for ((n, piece) in PIECES.withIndex()) {
            // Up out of the sleeve, turning, and home with a click; the same way back.
            val there = smooth((age - n * 0.75f) / 5.5f) * (1 - smooth((gone * 14 - (PIECES.size - n) * 0.8f) / 5f)) * (1 - smooth((split - 8) / 9f))
            if (there <= 0.02f) continue
            poses.pushPose()
            halves(poses, piece.middle.x, split)
            val far = 1 - there
            poses.translate(piece.middle.x * (1 + 1.6f * far * (1 - split.coerceAtMost(1f))), piece.middle.y * (1 + 1.1f * far) - 0.22f * far * (if (split > 0) 0f else 1f), 0.12f * far * sin(n * 2f))
            poses.mulPose(Axis.ZP.rotation(far * 2.6f * (if (n % 2 == 0) 1 else -1)))
            poses.scale(there, there, there)
            poses.translate(-piece.middle.x, -piece.middle.y, 0f)
            for ((texture, mesh) in piece.skins) mesh.submit(poses, collector, RenderTypes.entityCutout(texture), light, white = white)
            poses.popPose()
        }
        // The glass is milk first, and then deep.
        val clear = smooth((minOf(age - 9, glass.fresh + partial + 3) - 2) / 9f)
        val pane = smooth((age - 5) / 5f) * (1 - smooth(gone * 2.2f)) * (1 - smooth((split - 8) / 9f))
        if (pane > 0.02f) for (half in GLASS) {
            poses.pushPose()
            halves(poses, half.middle.x, split)
            poses.scale(pane, pane, 1f)
            for (mesh in half.skins.values) mesh.submit(poses, collector, RenderTypes.entityCutout(Plaster.PLAIN), LightCoordsUtil.max(light, DIM), blend(0xE6E8E6, 0x5E6B72, clear), white = white)
            poses.popPose()
        }
        if (body != null && clear > 0.02f && gone < 0.5f && split <= 0f) print(context, poses, glass, holder, body, clear * (1 - smooth(gone * 2.2f)), since, partial, light)
        if (split > 0f) shards(poses, collector, split, light)
        poses.popPose()
    }

    /** The two halves lean away from the crack and drop. */
    private fun halves(poses: PoseStack, x: Float, split: Float) {
        if (split <= 0f) return
        val side = if (x < 0) -1f else 1f
        poses.translate(side * 0.012f * split.coerceAtMost(4f) + side * 0.004f * split, -0.0022f * split * split * 0.6f, 0f)
        poses.mulPose(Axis.ZP.rotation(-side * 0.035f * split))
    }

    /** Whoever is in the glass, as they are now, turned as they are turned to the holder and left for right; thin as a print. */
    private fun print(context: LevelRenderContext, poses: PoseStack, glass: Glass, holder: LivingEntity, body: LivingEntity, clear: Float, since: Float, partial: Float, light: Int) {
        val view = context.levelState().cameraRenderState
        val state = Minecraft.getInstance().entityRenderDispatcher.extractEntity(body, partial)
        state.shadowPieces.clear()
        val tall = body.bbHeight
        val fit = minOf(H * 0.8f / tall, W * 1.25f / body.bbWidth)
        val away = body.getPosition(partial).subtract(holder.getPosition(partial))
        val face = -atan2(-away.x, -away.z).toFloat()
        val main = glass.told.wounds.maxByOrNull { it.much }
        val pinched = if (glass.stage == Stage.PINCHED) Mth.clamp(since / 5f, 0f, 1f) else if (glass.stage == Stage.PULLED) 1f else 0f
        val out = drawn(glass, since)
        poses.pushPose()
        poses.translate(0f, -tall * fit / 2, 0.004f)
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
        Casts.put(poses, context.submitNodeCollector(), view, state, Casts.Look(grown = clear, plaster = false, tall = tall, pinch = turned))
        poses.popPose()
        poses.popPose()
        val marks = Mesh()
        for ((n, wound) in glass.told.wounds.withIndex()) {
            val big = (0.45f + sqrt(wound.much / 20f)).coerceAtMost(1.2f) * tall * fit * 0.12f * clear * (1 + 0.6f * out)
            val p = spot(wound.side, wound.high).let { Vector3f(-it.x * fit, it.y * fit, 0.012f) }
            if (wound === main && pinched > 0f) p.add(tall * fit * 0.62f * out, tall * fit * 0.08f * out, tall * fit * (0.12f * pinched + 0.16f * out))
            for (k in -1..1) {
                val slant = 0.5f + n * 0.7f
                val c = Vector3f(p).add(k * big * 0.42f * cos(slant + 1.57f), k * big * 0.42f * sin(slant + 1.57f), 0f)
                val long = big * (if (k == 0) 1f else 0.7f)
                marks.spike(Vector3f(c).add(cos(slant) * long, sin(slant) * long, 0f), Vector3f(c).sub(cos(slant) * long, sin(slant) * long, 0f), big * 0.26f, if (k == 0) 0xC2231C else 0x7C1212, shoulder = 0.5f)
            }
            // What is held between the fingers goes white.
            if (wound === main && pinched > 0f) marks.speck(p.x, p.y, p.z + 0.008f, big * (0.4f + 0.5f * pinched) * (1 - 0.5f * out), 0xFFFFFF, 64f)
        }
        // Drawn far enough, it is a thread from the glass to the hand.
        if (out > 0.05f && main != null) {
            val from = spot(main.side, main.high).let { Vector3f(-it.x * fit, it.y * fit, 0.012f) }
            val to = Vector3f(from).add(tall * fit * 1.25f * out, tall * fit * 0.12f * out, tall * fit * 0.4f * out)
            for (k in 0..2) marks.spike(Vector3f(from).add(0f, (k - 1) * 0.012f, 0f), Vector3f(to), 0.012f * (1.2f - 0.7f * out), if (k == 1) 0xF2ECE2 else 0xA8302A, shoulder = 0.2f)
        }
        marks.submit(poses, context.submitNodeCollector(), RenderTypes.entityCutout(Plaster.PLAIN), LightCoordsUtil.max(light, DIM))
        poses.popPose()
    }

    /** Slivers of the glass along the crack. */
    private fun shards(poses: PoseStack, collector: SubmitNodeCollector, split: Float, light: Int) {
        val mesh = Mesh()
        val r = RandomSource.create(5)
        for (i in 0 until 22) {
            val (y, a, v) = Triple((r.nextFloat() - 0.5f) * H, r.nextFloat() * 6.283f, 0.006f + 0.012f * r.nextFloat())
            val size = 0.02f * (1 - smooth(split / 15f))
            val p = Vector3f(cos(a) * v * split, y + 0.01f * split - 0.0016f * split * split, 0.02f + abs(sin(a)) * v * split)
            mesh.spike(p, Vector3f(p).add(size * cos(a * 3), size * sin(a * 3), 0f), size * 0.6f, 0xC9D3D6)
        }
        mesh.submit(poses, collector, RenderTypes.entityCutout(Plaster.FROST), LightCoordsUtil.max(light, DIM))
    }

    // ── The body itself ─────────────────────────────────────────────────────

    private fun wound(context: LevelRenderContext, glass: Glass, body: LivingEntity, mirror: Vec3, partial: Float) {
        if (glass.stage != Stage.PINCHED && glass.stage != Stage.PULLED && !(glass.stage == Stage.BROKEN)) return
        val main = glass.told.wounds.maxByOrNull { it.much } ?: return
        val since = glass.since + partial
        val left = if (glass.stage == Stage.BROKEN) 1 - smooth((since - 2) / 14f) else 1f
        if (left <= 0.02f) return
        val out = if (glass.stage == Stage.PULLED) smooth(since / 6f) * (0.5f + 0.5f * (since / PULL).coerceAtMost(1f)) else if (glass.stage == Stage.BROKEN) left else 0f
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
        val way = mirror.subtract(from)
        val camera = context.levelState().cameraRenderState.pos
        val mesh = Mesh()
        val r = RandomSource.create(77)
        val long = way.length()
        for (i in 0 until (10 + long * 7).toInt().coerceAtMost(90)) {
            val t = (r.nextFloat() + since * (0.9f / long.toFloat().coerceAtLeast(2f)) * (0.35f + 0.2f * r.nextFloat())) % 1f
            // Loose at the wound, and drawn thin into the glass.
            val wide = (0.32f * (1 - t) * (1 - t) + 0.03f) * body.bbWidth
            val a = r.nextFloat() * 6.283f + t * 5
            val p = way.scale(t.toDouble()).add(cos(a) * wide.toDouble(), sin(a) * wide.toDouble() + 0.25 * sin(t * PI), sin(a * 1.3) * wide.toDouble())
            mesh.speck(p.x.toFloat(), p.y.toFloat(), p.z.toFloat(), (0.03f + 0.04f * r.nextFloat()) * (1 - 0.5f * t) * out.coerceAtMost(1f), blend(0xB4231B, 0xE8D9CC, t * t), 64f)
        }
        val poses = context.poseStack()
        poses.pushPose()
        poses.translate(from.x - camera.x, from.y - camera.y, from.z - camera.z)
        mesh.submit(poses, context.submitNodeCollector(), RenderTypes.entityCutout(Plaster.PLAIN), LightCoordsUtil.getLightCoords(body.level(), BlockPos.containing(from)))
        poses.popPose()
    }

    // ── What it is made of ──────────────────────────────────────────────────

    private class Piece(val skins: Map<net.minecraft.resources.Identifier, Mesh>, val middle: Vector3f)

    private const val W = 0.25f
    private const val H = 0.4f
    /** Pixels finer than a block's: it is a thing for the hand. */
    private const val FINE = 0.32f
    private const val THIN = 0.05f
    private val DIM = LightCoordsUtil.pack(8, 0)
    private const val PULL = 40f
    private const val OUT = 22

    private fun far(x: Int, y: Int) = sqrt(((x + 0.5f) / 6.4f).let { it * it } + ((y + 0.5f) / 10.2f).let { it * it })

    private fun small(skins: Map<net.minecraft.resources.Identifier, Mesh>, x: Float, y: Float) = Piece(skins.mapValues { (_, mesh) -> mesh.scaled(FINE) }, Vector3f(x, y, 0f).mul(FINE / 16))

    private val SIDES = mapOf(Plaster.BRASS to 16f, Plaster.PLAIN to 64f)

    /** Eight arcs of the frame, each with its bead, the crown over it and the handle under. */
    private val PIECES: List<Piece> by lazy {
        (0 until 8).map { n ->
            val from = n * 45f - 90f
            val middle = Math.toRadians((from + 22.5f).toDouble()).toFloat()
            small(Mesh.voxels(-9..8, -13..12, -2..1, SIDES) { x, y, z ->
                val a = Math.toDegrees(atan2((y + 0.5) / 10.2, (x + 0.5) / 6.4)).toFloat()
                val r = far(x, y)
                when {
                    Mth.wrapDegrees(a - from - 22.5f).let { it < -22.5f || it >= 22.5f } -> null
                    r in 1f..1.24f && (z in -1..0 || r < 1.13f) -> Plaster.BRASS
                    // The back of it is one sheet, cut the same way.
                    r < 1f && z == -2 -> Plaster.BRASS
                    else -> null
                }
            }, cos(middle) * 6f, sin(middle) * 9.6f)
        } + small(Mesh.voxels(-3..2, 12..16, -2..1, SIDES) { x, y, _ -> if (abs(x + 0.5f) < 3.2f - (y - 12) * 0.75f && !(y == 13 && x in -1..0)) Plaster.BRASS else null }, 0f, 14f) +
            small(Mesh.voxels(-2..1, -26..-12, -2..1, SIDES) { x, y, z ->
                val thick = if (y == -26 || y == -13 || y == -19) 2 else 1
                if (x in -thick until thick && z in -thick until thick) if (y == -16 || y == -22) Plaster.PLAIN else Plaster.BRASS else null
            }, 0f, -19f)
    }

    /** Two halves, so that it can crack in two. */
    private val GLASS: List<Piece> by lazy {
        listOf(-7..-1, 0..6).map { side -> small(Mesh.voxels(side, -11..10, -1..-1, SIDES) { x, y, _ -> if (far(x, y) < 1.02f) Plaster.PLAIN else null }, if (side.first < 0) -3f else 3f, 0f) }
    }
}
