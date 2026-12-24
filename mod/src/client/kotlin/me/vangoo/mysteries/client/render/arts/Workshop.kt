package me.vangoo.mysteries.client.render.arts

import com.mojang.math.Axis
import me.vangoo.mysteries.client.net.sendToServer
import me.vangoo.mysteries.client.render.Mesh
import me.vangoo.mysteries.client.render.Plaster
import me.vangoo.mysteries.client.render.argbOf
import me.vangoo.mysteries.client.render.smooth
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.SpellPayload
import me.vangoo.mysteries.net.payload.WorkshopPayload
import me.vangoo.mysteries.pathways.whitetower.arts.Core
import me.vangoo.mysteries.pathways.whitetower.arts.Form
import me.vangoo.mysteries.pathways.whitetower.arts.Spell
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.util.LightCoordsUtil
import net.minecraft.world.level.block.LecternBlock
import net.minecraft.world.phys.Vec3
import org.joml.Vector3f
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * The workshop over a lectern (Mystic Arts design §1): frames on the left, essences on the right, the bare stand in the
 * middle and the theatre on the book. A thing is looked at, taken with a right click, carried by the eye with a weight of
 * its own, and set with another; a left click takes the last thing off again. The power's key closes the book on the spell.
 *
 * The first slice (phase 0): it lives on the Master's client alone and forgets everything when it shuts.
 *
 * All places are in the lectern's own space: x to the reader's right, y up from its foot, z towards the reader.
 */
object Workshop {

    private enum class Where { HOME, HELD, SET, AWAY }

    private class Piece(val form: Form?, val core: Core?, val home: Vector3f, val order: Int) {
        var where = Where.AWAY
        val at = Vector3f(BOOK)
        val was = Vector3f(BOOK)
        val speed = Vector3f()
        var near = 0f
        var nearWas = 0f
        /** Ticks since it sat down on the stand. */
        var sat = 0
        /** How far its lid is up or its tube drawn out. */
        var open = 0f
        var openWas = 0f
        val label: String get() = form?.label ?: core!!.label
    }

    private class Spark(val at: Vector3f, val way: Vector3f, val heat: Float) { var age = 0; val was = Vector3f(at) }

    private class Shop(val pos: BlockPos, val yaw: Float) {
        val pieces = listOf(
            Piece(Form.BALL, null, arc(157f), 0), Piece(Form.RAY, null, arc(184f), 1),
            Piece(null, Core.FIRE, arc(23f), 2), Piece(null, Core.FROST, arc(-4f), 3),
        )
        val sockets = listOf(arc(211f), arc(-31f))
        val stage = Stage()
        val sparks = ArrayList<Spark>()
        var age = 0
        /** Ticks since it began to shut, and whether a spell went into the book. */
        var shut = -1
        var made: Spell? = null
        var shake = 100
        var stare = 0
        var gazed: Piece? = null
        var atMiddle = false
        fun set(form: Boolean) = pieces.firstOrNull { it.where == Where.SET && (it.form != null) == form }
        val held get() = pieces.firstOrNull { it.where == Where.HELD }
    }

    private var shop: Shop? = null

    @JvmStatic
    val isOpen: Boolean get() = shop != null

    /** For client game tests: where a thing stands in the world, by its label; empty for the middle of the stand. */
    @JvmStatic
    fun spot(label: String): Vec3 = shop!!.let { s -> world(s, s.pieces.firstOrNull { it.label == label }?.home ?: MIDDLE) }

    @JvmStatic
    fun standing(): String = shop?.let { s -> s.pieces.joinToString { "${it.label}:${it.where}" } } ?: "none"

    fun install() = ClientTickEvents.START_CLIENT_TICK.register(::hands)

    fun accept(payload: WorkshopPayload) {
        if (!payload.open) return finish()
        val level = Minecraft.getInstance().level ?: return
        val front = level.getBlockState(payload.at).let { if (it.hasProperty(LecternBlock.FACING)) it.getValue(LecternBlock.FACING) else return }
        shop = Shop(payload.at, atan2(front.stepX.toFloat(), front.stepZ.toFloat()))
        sound(SoundEvents.BOOK_PAGE_TURN, 0.8f, BOOK)
    }

    fun clear() {
        shop = null
    }

    /** The key again: what stands on the stand goes into the book, whole or not at all. */
    private fun finish() {
        val s = shop?.takeIf { it.shut < 0 } ?: return
        val spell = Spell(s.set(true)?.form ?: return close(s), s.set(false)?.core ?: return close(s))
        s.made = spell
        ModChannels.SPELL.sendToServer(SpellPayload(spell.code))
        sound(SoundEvents.VAULT_INSERT_ITEM, 0.8f, MIDDLE)
        s.shut = 0
    }

    private fun close(s: Shop) {
        s.shut = 0
        sound(SoundEvents.BOOK_PAGE_TURN, 0.6f, BOOK)
    }

    // ── Hands ───────────────────────────────────────────────────────────────

    /** Before the game reads the mouse: over the workshop both buttons are its own. */
    private fun hands(mc: Minecraft) {
        val s = shop ?: return
        if (s.shut >= 0 || s.age < READY || mc.gui.screen() != null || !facing(s)) return
        while (mc.options.keyUse.consumeClick()) take(s)
        while (mc.options.keyAttack.consumeClick()) back(s)
        mc.options.keyUse.setDown(false)
        mc.options.keyAttack.setDown(false)
    }

    private fun take(s: Shop) {
        val held = s.held
        if (held == null) {
            val piece = s.gazed ?: return
            piece.where = Where.HELD
            sound(SoundEvents.COPPER_BULB_TURN_OFF, 1.5f, piece.at)
            return
        }
        if (!s.atMiddle) {
            held.where = Where.HOME
            sound(SoundEvents.COPPER_BULB_TURN_OFF, 1.1f, held.at)
            return
        }
        // Whatever of its kind was there gives up the place.
        s.set(held.form != null)?.let { it.where = Where.HOME; it.speed.add(it.home.x * 0.12f, 0.08f, 0.1f) }
        held.where = Where.SET
        held.sat = -1
    }

    private fun back(s: Shop) {
        val piece = s.held ?: (if (s.atMiddle) s.set(false) ?: s.set(true) else null) ?: return
        if (piece.where == Where.SET) { s.shake = 4; piece.speed.add(0f, 0.12f, 0.12f) }
        piece.where = Where.HOME
        sound(SoundEvents.COPPER_BULB_TURN_OFF, 0.9f, piece.at)
    }

    // ── Time ────────────────────────────────────────────────────────────────

    fun tick() {
        val s = shop ?: return
        val mc = Minecraft.getInstance()
        val player = mc.player
        if (player == null || mc.level?.getBlockState(s.pos)?.block !is LecternBlock) { shop = null; return }
        s.age++
        s.shake++
        if (s.shut < 0 && player.distanceToSqr(Vec3.atCenterOf(s.pos)) > AWAY * AWAY) close(s)
        if (s.shut >= 0 && ++s.shut > SHUTTING) { shop = null; return }
        gaze(s)
        for (piece in s.pieces) move(s, piece)
        val (hovered, held) = s.gazed to s.held
        val offered = held ?: hovered?.takeIf { it.where == Where.HOME }
        s.stage.show(offered?.form ?: s.set(true)?.form, offered?.core ?: s.set(false)?.core)
        if (s.age > READY) s.stage.tick()
        s.sparks.removeAll { spark ->
            spark.was.set(spark.at)
            spark.at.add(spark.way)
            spark.way.mul(0.9f).add(0f, -0.006f, 0f)
            ++spark.age > 14
        }
    }

    private fun gaze(s: Shop) {
        val player = Minecraft.getInstance().player ?: return
        val eye = local(s, player.eyePosition)
        val look = turn(s, player.getViewVector(1f))
        fun off(at: Vector3f): Float = acos(Vector3f(at).sub(eye).normalize().dot(look).coerceIn(-1f, 1f))
        s.atMiddle = off(MIDDLE) < 0.2f
        val seen = if (s.held != null || s.shut >= 0) null else s.pieces.filter { it.where == Where.HOME }.minByOrNull { off(it.home) }?.takeIf { off(it.home) < 0.19f }
        s.stare = if (seen != null && seen === s.gazed) s.stare + 1 else 0
        if (seen != null && seen !== s.gazed) sound(SoundEvents.AMETHYST_BLOCK_STEP, 1.4f + 0.1f * seen.order, seen.at, 0.25f)
        s.gazed = seen
    }

    private fun move(s: Shop, p: Piece) {
        p.was.set(p.at)
        p.nearWas = p.near
        p.openWas = p.open
        p.near += ((if (p === s.gazed) 1f else 0f) - p.near) * 0.3f
        if (p.where == Where.AWAY) {
            // One after another, out of the book.
            if (s.age < FIRST + p.order * 4) return
            p.where = Where.HOME
            p.speed.set(p.home.x * 0.1f, 0.16f, 0.02f)
            sound(SoundEvents.COPPER_BULB_TURN_ON, 0.9f + p.order * 0.13f, p.home, 0.5f)
        }
        val player = Minecraft.getInstance().player ?: return
        val goal = Vector3f(p.home)
        var (pull, drag) = 0.2f to 0.68f
        if (s.shut >= 0) {
            if (p.where == Where.SET && s.made != null) goal.set(MIDDLE) else goal.set(BOOK)
            if (p.where != Where.SET) { pull = 0.14f; drag = 0.6f } else { pull = 0.5f; drag = 0.4f }
        } else when (p.where) {
            Where.HELD -> {
                val eye = local(s, player.eyePosition)
                goal.set(eye).fma((eye.distance(MIDDLE) * 0.86f).coerceIn(0.8f, 1.6f), turn(s, player.getViewVector(1f)))
                // The stand draws it in before the hand has quite brought it.
                if (s.atMiddle) goal.lerp(Vector3f(MIDDLE).add(0f, 0.05f, 0.24f), 0.75f)
                pull = 0.17f; drag = 0.62f
            }
            Where.SET -> { goal.set(MIDDLE); pull = 0.42f; drag = 0.5f }
            else -> goal.add(0f, 0f, 0.12f * p.near).add(0f, 0.012f * sin(s.age * 0.06f + p.order), 0f)
        }
        p.speed.add(Vector3f(goal).sub(p.at).mul(pull)).mul(drag)
        p.at.add(p.speed)
        val wants = when (p.where) { Where.HELD -> if (s.atMiddle) 1f else 0.35f; Where.SET -> if (s.set(false) == null) 0.6f else 0f; else -> 0.25f * p.near }
        p.open += (wants - p.open) * 0.35f
        if (p.where != Where.SET) return
        if (p.sat >= 0) p.sat++ else if (p.at.distance(MIDDLE) < 0.05f) {
            p.sat = 0
            clack(s, p)
        }
    }

    /** It is home: the brass rings, sparks fly, the stand shudders; and the first core in a frame catches. */
    private fun clack(s: Shop, p: Piece) {
        s.shake = 0
        val alive = s.set(true) != null && s.set(false) != null
        sound(SoundEvents.VAULT_INSERT_ITEM, 1.1f, MIDDLE)
        sound(SoundEvents.COPPER_BULB_TURN_ON, if (alive) 1.5f else 1.1f, MIDDLE)
        if (alive) sound(if (s.set(false)?.core == Core.FIRE) SoundEvents.FIRECHARGE_USE else SoundEvents.AMETHYST_BLOCK_CHIME, 1.3f, MIDDLE, 0.45f)
        val r = Minecraft.getInstance().level!!.getRandom()
        repeat(if (alive) 22 else 12) {
            val a = r.nextFloat() * 6.283f
            val out = Vector3f(cos(a), 0.35f + r.nextFloat() * 0.6f, sin(a)).mul(0.03f + 0.05f * r.nextFloat())
            s.sparks += Spark(Vector3f(MIDDLE).fma(2f, out), out, r.nextFloat())
        }
    }

    // ── The look of it ──────────────────────────────────────────────────────

    fun submit(context: LevelRenderContext) {
        val s = shop ?: return
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val partial = mc.deltaTracker.getGameTimeDeltaPartialTick(false)
        val view = context.levelState().cameraRenderState
        val poses = context.poseStack()
        val collector = context.submitNodeCollector()
        val age = s.age + partial
        val shut = if (s.shut < 0) 0f else s.shut + partial
        val place = LightCoordsUtil.getLightCoords(level, s.pos.above())
        val (frame, core) = s.set(true) to s.set(false)
        val lit = if (frame != null && core != null && frame.sat >= 0 && core.sat >= 0) smooth((minOf(frame.sat, core.sat) + partial) / 10f) else 0f
        val glow = if (core?.core == Core.FIRE) lit * (1 - smooth(shut / 10)) else 0f
        // A lit core lights the brass round it.
        val light = LightCoordsUtil.max(place, LightCoordsUtil.pack((13 * glow + 1.5f * sin(age * 0.9f) * glow).toInt().coerceIn(0, 15), 0))
        val origin = Vec3.atBottomCenterOf(s.pos)
        val eye = local(s, view.pos)

        poses.pushPose()
        poses.translate(origin.x - view.pos.x, origin.y - view.pos.y, origin.z - view.pos.z)
        poses.mulPose(Axis.YP.rotation(s.yaw))

        val stands = smooth((age - 4) / 12f) * (1 - smooth((shut - 14) / 8f))
        poses.pushPose()
        poses.translate(STAGE.x, STAGE.y, STAGE.z)
        poses.mulPose(Axis.XP.rotationDegrees(TILT))
        s.stage.draw(poses, collector, view, light, partial, stands)
        poses.popPose()

        // The mechanism: the stand, and what is set in it, shuddering together.
        val t = s.shake + partial
        val kick = if (t < 12) sin(t * 1.9f) * (1 - t / 12f) else 0f
        val squeeze = if (s.made != null) smooth(shut / 8f) else 0f
        val sink = if (s.made != null) smooth((shut - 9) / 9f) else 0f
        poses.pushPose()
        poses.translate(MIDDLE.x, MIDDLE.y, MIDDLE.z)
        poses.mulPose(Axis.ZP.rotationDegrees(kick * 7))
        poses.mulPose(Axis.XP.rotationDegrees(kick * 4))
        poses.scale(SET, SET, SET)
        val flash = if (t < 5) 0.5f * (1 - t / 5f) else 0f
        Details.stand(poses, collector, light, stands * (1 - sink), flash)
        if (frame == null && core == null) {
            val beat = 0.75f + 0.12f * sin(age * 0.12f)
            poses.scale(beat, beat, beat)
            poses.mulPose(Axis.YP.rotationDegrees(age * 2))
            Details.socket(poses, collector, light, stands * (1 - smooth(shut / 8f)))
        }
        poses.popPose()

        for (at in s.sockets) {
            poses.pushPose()
            poses.translate(at.x, at.y, at.z)
            poses.mulPose(Axis.YP.rotation(atan2(eye.x - at.x, eye.z - at.z)))
            poses.scale(0.36f, 0.36f, 0.36f)
            Details.socket(poses, collector, place, smooth((age - 26) / 8f) * (1 - smooth(shut / 10f)))
            poses.popPose()
        }

        for (p in s.pieces) {
            if (p.where == Where.AWAY) continue
            val at = Vector3f(p.was).lerp(p.at, partial)
            val near = p.nearWas + (p.near - p.nearWas) * partial
            val open = p.openWas + (p.open - p.openWas) * partial
            val seated = p.where == Where.SET
            val settled = if (seated && p.sat >= 0) smooth((p.sat + partial) / 4f) else 0f
            val there = smooth((age - FIRST - p.order * 4) / 7f) * (1 - smooth((shut - if (seated && s.made != null) 16f else 3f) / 9f))
            val size = (HOME + (SET - HOME) * (if (seated) maxOf(settled, 0.5f) else if (p.where == Where.HELD) 0.35f else 0f)) * (1 + 0.22f * near)
            poses.pushPose()
            poses.translate(at.x, at.y - sink * (MIDDLE.y - BOOK.y) * (if (seated) 1f else 0f), at.z)
            if (seated) { poses.mulPose(Axis.ZP.rotationDegrees(kick * 7)); poses.mulPose(Axis.YP.rotationDegrees(sink * 540)) }
            else poses.mulPose(Axis.YP.rotation(atan2(eye.x - at.x, eye.z - at.z)))
            // Carried, it swings after the hand.
            if (!seated) { poses.mulPose(Axis.ZP.rotationDegrees((-p.speed.x * 160).coerceIn(-35f, 35f))); poses.mulPose(Axis.XP.rotationDegrees((p.speed.y * 120).coerceIn(-25f, 25f))) }
            val small = size * (1 - 0.45f * squeeze) * (1 - 0.6f * sink)
            poses.scale(small, small, small)
            val white = maxOf(if (seated && p.sat in 0..4) 0.6f * (1 - (p.sat + partial) / 5f) else 0f, 0.7f * squeeze * (1 - sink))
            p.form?.let { form ->
                poses.pushPose()
                if (seated) poses.mulPose(if (form == Form.BALL) Axis.YP.rotationDegrees(age * 2.2f * lit) else Axis.XP.rotationDegrees(0f))
                else poses.mulPose(if (form == Form.BALL) Axis.YP.rotationDegrees(age * (0.8f + near)) else Axis.YP.rotationDegrees(-24 + 10 * Details.wobble(age, 3)))
                Details.form(poses, collector, form, light, open + 0.05f * lit * sin(age * 0.25f), there, white)
                poses.popPose()
            }
            p.core?.let { essence ->
                val bare = if (seated) 1 - settled else 1f
                if (bare > 0.02f) Details.cup(poses, collector, if (essence == Core.FIRE) LightCoordsUtil.max(place, WARM) else place, there * bare, white)
                val painter = Painter(poses, collector, place)
                // Alone it only smoulders; in a frame it catches, and in a tube there is less room to burn.
                val room = if (seated && frame?.form == Form.RAY) 0.55f else 0.95f
                painter.essence(essence, Vector3f(0f, if (seated) 0.02f else 0.05f, 0f), room * there * (0.75f + 0.25f * near + 0.3f * lit) * (if (seated && p.sat in 0..6) 1 + 0.6f * sin(p.sat * 0.5f) else 1f), age, maxOf(0.25f * near, lit))
                painter.submit()
            }
            poses.popPose()
            if (p === s.gazed) name(context, p.label, Vector3f(at).add(0f, 0.4f, 0.05f), smooth((s.stare - 16 + partial) / 8f) * (1 - smooth((s.stare - 70 + partial) / 14f)), s.yaw)
        }

        val motes = Mesh()
        for (spark in s.sparks) {
            val at = Vector3f(spark.was).lerp(spark.at, partial)
            motes.speck(at.x, at.y, at.z, 0.026f * (1 - (spark.age + partial) / 15f), Painter.fire(0.95f - 0.6f * (spark.age / 14f) - 0.2f * spark.heat), glow = true)
        }
        motes.submit(poses, collector, RenderTypes.entityCutout(Plaster.GRAIN), LightCoordsUtil.FULL_BRIGHT)
        dust(age, shut).submit(poses, collector, RenderTypes.entityCutout(Plaster.PLAIN), light)
        poses.popPose()
    }

    /** White dust out of the opened book, and back into it. */
    private fun dust(age: Float, shut: Float): Mesh {
        val mesh = Mesh()
        val r = net.minecraft.util.RandomSource.create(77)
        for (i in 0 until 60) {
            val (a, far, late) = Triple(r.nextFloat() * 6.283f, r.nextFloat(), r.nextFloat() * 16)
            val high = r.nextFloat()
            val t = if (shut > 0) 1 - (shut - late * 0.4f) / 12f else (age - late) / 20f
            if (t !in 0f..1f) continue
            val out = (0.1f + 0.7f * far) * smooth(t)
            mesh.speck(BOOK.x + cos(a + t) * out, BOOK.y + (0.3f + 0.7f * high) * t, BOOK.z + sin(a + t) * out * 0.5f, 0.03f * (1 - t), 0xFFFFFF, 64f)
        }
        return mesh
    }

    private fun name(context: LevelRenderContext, text: String, at: Vector3f, alpha: Float, yaw: Float) {
        if (alpha < 0.1f) return
        val font = Minecraft.getInstance().font
        val line = Component.literal(text).visualOrderText
        val poses = context.poseStack()
        poses.pushPose()
        poses.translate(at.x, at.y, at.z)
        poses.mulPose(Axis.YP.rotation(-yaw))
        poses.mulPose(context.levelState().cameraRenderState.orientation)
        poses.scale(0.008f, -0.008f, 0.008f)
        context.submitNodeCollector().submitText(poses, -font.width(line) / 2f, 0f, line, true, Font.DisplayMode.NORMAL, LightCoordsUtil.FULL_BRIGHT, argbOf(0xF6EEDC, alpha), 0, 0)
        poses.popPose()
    }

    // ── Space ───────────────────────────────────────────────────────────────

    private fun facing(s: Shop): Boolean {
        val player = Minecraft.getInstance().player ?: return false
        return turn(s, player.getViewVector(1f)).dot(Vector3f(MIDDLE).sub(local(s, player.eyePosition)).normalize()) > 0.55f
    }

    private fun local(s: Shop, at: Vec3): Vector3f = turn(s, at.subtract(Vec3.atBottomCenterOf(s.pos)))
    private fun turn(s: Shop, way: Vec3): Vector3f = Vector3f(way.x.toFloat(), way.y.toFloat(), way.z.toFloat()).rotateY(-s.yaw)
    private fun world(s: Shop, at: Vector3f): Vec3 = Vector3f(at).rotateY(s.yaw).let { Vec3.atBottomCenterOf(s.pos).add(it.x.toDouble(), it.y.toDouble(), it.z.toDouble()) }

    private fun sound(event: Any, pitch: Float, at: Vector3f, volume: Float = 0.7f) {
        val s = shop ?: return
        val where = world(s, at)
        val sound = event as? SoundEvent ?: (event as net.minecraft.core.Holder<*>).value() as SoundEvent
        Minecraft.getInstance().level?.playLocalSound(where.x, where.y, where.z, sound, SoundSource.PLAYERS, volume, pitch, false)
    }

    private val MIDDLE = Vector3f(0f, 2.12f, -0.3f)
    private val BOOK = Vector3f(0f, 1.2f, 0.05f)
    private val STAGE = Vector3f(0f, 1.3f, 0.06f)
    private val WARM = LightCoordsUtil.pack(9, 0)
    private const val TILT = 20f
    private const val HOME = 0.42f
    private const val SET = 0.6f
    private const val FIRST = 12
    private const val READY = 24
    private const val SHUTTING = 28
    private const val AWAY = 4.0

    /** A place on the arc round the stand, [degrees] anticlockwise from the reader's right; its ends come towards the reader. */
    private fun arc(degrees: Float): Vector3f {
        val a = Math.toRadians(degrees.toDouble()).toFloat()
        return Vector3f(MIDDLE.x + cos(a) * 1.12f, MIDDLE.y + sin(a) * 0.98f - 0.08f, MIDDLE.z + 0.42f)
    }
}
