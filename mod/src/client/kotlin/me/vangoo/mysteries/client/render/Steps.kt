package me.vangoo.mysteries.client.render

import me.vangoo.mysteries.client.ClientOptions
import me.vangoo.mysteries.net.payload.WorldEffectPayload
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Charges
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Step
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Trick
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.DeltaTracker
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.renderer.entity.state.AvatarRenderState
import net.minecraft.client.renderer.entity.state.EntityRenderState
import net.minecraft.client.renderer.entity.state.HumanoidRenderState
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sin

/**
 * What a Traveller's body leaves and loses on its way through space (Door, Seq. 5):
 *
 * - **afterimages** of a step ([Step]): the body as it was at several points of the way, each caught in another moment of
 *   the same stride. They go out from where it set off to where it came out;
 * - **the turn** of one's own sight when one steps behind somebody: it goes round with the flight, frame by frame, and on
 *   top of whatever the mouse does;
 * - **the steps left**, three small arches under the crosshair for a second and a half after each step ([Charges]);
 * - **the glass**: a Traveller in the edge between worlds is their own reflection, bare of everything they carry.
 */
object Steps : HudElement {

    private class Image(val at: Vec3, val share: Float) {
        var look: EntityRenderState? = null
        /** The tick of the step at which it was left; until then there is nothing to see. */
        var born = -1
    }

    private class Stepping(val shown: Step) {
        val images = List(if (shown.from.distanceTo(shown.to) < CLOSE) 1 else Step.IMAGES) { i -> Image(shown.from.lerp(shown.to, i / Step.IMAGES.toDouble()), i / Step.IMAGES.toFloat()) }
        var age = 0
        /** How much of the turn one's own sight has made already. */
        var turned = 0f
        val life get() = shown.delay + shown.flight + Step.IMAGE_TICKS + 2
    }

    private class Glass(val ticks: Int) {
        var age = 0
        /** The tick it began to clear before its time. */
        var ends = ticks
    }

    private val steps = mutableListOf<Stepping>()
    private val glasses = HashMap<Int, Glass>()
    private var charges: Charges? = null
    private var chargesAge = 0

    fun accept(payload: Step) {
        steps += Stepping(payload)
    }

    fun accept(payload: Charges) {
        charges = payload
        chargesAge = 0
    }

    fun accept(payload: Trick) {
        if (payload.ticks > 1) glasses[payload.entity] = Glass(payload.ticks)
        else glasses[payload.entity]?.let { it.ends = minOf(it.ends, it.age + GLASS_OUT) }
    }

    fun tick() {
        val mc = Minecraft.getInstance()
        for (step in steps) {
            step.age++
            val body = mc.level?.getEntity(step.shown.entity) ?: continue
            for ((i, image) in step.images.withIndex()) {
                if (image.born >= 0 || along(step, step.age.toFloat()) < image.share) continue
                image.born = step.age
                image.look = mc.entityRenderDispatcher.extractEntity(body, 1f).also { bare(it); stride(it, step.shown, i) }
            }
        }
        steps.removeAll { it.age > it.life }
        glasses.values.removeAll { ++it.age > it.ends }
        if (charges != null && ++chargesAge > CHARGES_SHOWN) charges = null
    }

    fun clear() {
        steps.clear()
        glasses.clear()
        charges = null
    }

    /** How much of the way is behind the body at [t] ticks; below nothing while the door is still opening. */
    private fun along(step: Stepping, t: Float): Float =
        if (t < step.shown.delay) -1f else WorldEffectPayload.Passage.travelled((t - step.shown.delay) / step.shown.flight)

    /** Running along the way, each image at another moment of the stride. */
    private fun stride(state: EntityRenderState, shown: Step, i: Int) {
        if (state !is LivingEntityRenderState) return
        val way = shown.to.subtract(shown.from)
        if (way.horizontalDistance() > 0.5) {
            state.bodyRot = Math.toDegrees(atan2(-way.x, way.z)).toFloat()
            state.yRot = 0f
        }
        state.walkAnimationPos = i * 2.2f + 1.1f
        state.walkAnimationSpeed = 1f
    }

    /** What is worn and held would stand in the air by itself, solid, on a body one sees through. */
    private fun bare(state: EntityRenderState) {
        state.nameTag = null
        if (state is LivingEntityRenderState) {
            state.headItem.clear()
            state.wornHeadType = null
        }
        if (state is HumanoidRenderState) {
            state.headEquipment = ItemStack.EMPTY
            state.chestEquipment = ItemStack.EMPTY
            state.legsEquipment = ItemStack.EMPTY
            state.feetEquipment = ItemStack.EMPTY
            state.rightHandItemState.clear()
            state.leftHandItemState.clear()
        }
        if (state is AvatarRenderState) {
            state.showCape = false
            state.arrowCount = 0
            state.stingerCount = 0
            state.parrotOnLeftShoulder = null
            state.parrotOnRightShoulder = null
        }
    }

    // ── In the world ─────────────────────────────────────────────────────────────

    fun submit(context: LevelRenderContext) {
        if (steps.isEmpty() && glasses.isEmpty()) return
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val camera = context.levelState().cameraRenderState.pos
        val partial = mc.deltaTracker.getGameTimeDeltaPartialTick(false)
        for (step in steps) {
            turn(step, partial)
            for (image in step.images) {
                val look = image.look ?: continue
                // Its own middle, not its feet: one stands inside the first of one's own.
                if (image.at.add(0.0, 1.0, 0.0).distanceTo(camera) < IN_THE_EYES) continue
                // The farthest from the end goes first.
                val lasts = Step.IMAGE_TICKS * (0.55f + 0.45f * image.share * Step.IMAGES / (Step.IMAGES - 1))
                val k = ((step.age + partial - image.born) / lasts).coerceIn(0f, 1f)
                // One left right beside the viewer, a giant's above all, would curtain off everything behind it.
                val clear = ((image.at.subtract(camera).horizontalDistance() - CURTAIN) / (look.boundingBoxHeight * 0.7)).coerceIn(0.0, 1.0).toFloat()
                val alpha = IMAGE_ALPHA * (1 - k * k) * clear
                if (alpha < 0.02f) continue
                Echoes.tinted(alpha, blend(0xFFFFFF, step.shown.color, 0.25f + 0.6f * k)) { Lashes.double(context, look, image.at, camera) }
            }
        }
        // Thick glass reflects twice: a fainter one stands a hand's breadth off the first.
        for ((id, glass) in glasses) {
            val body = level.getEntity(id) ?: continue
            if (body === mc.cameraEntity && mc.options.cameraType.isFirstPerson) continue
            val at = body.getPosition(partial)
            val aside = camera.subtract(at).cross(Vec3(0.0, 1.0, 0.0)).let { if (it.lengthSqr() < 1e-6) Vec3(1.0, 0.0, 0.0) else it.normalize() }
            val state = mc.entityRenderDispatcher.extractEntity(body, partial)
            val sway = 0.09 + 0.03 * sin((glass.age + partial) * 0.11)
            Echoes.tinted(GHOST_ALPHA * depth(glass, partial), GLASS) { Lashes.double(context, state, at.add(aside.scale(sway)).add(0.0, 0.03, 0.0), camera) }
        }
    }

    /** One's own sight goes round with the flight; whoever asked for less motion is simply facing the other way half-way through. */
    private fun turn(step: Stepping, partial: Float) {
        val shown = step.shown
        val me = Minecraft.getInstance().player ?: return
        if (me.id != shown.entity || step.turned >= 1f || shown.turn == 0f && shown.tilt == 0f) return
        val t = ((step.age + partial - shown.delay) / shown.flight).coerceIn(0f, 1f)
        val now = if (ClientOptions.reducedMotion) (if (t >= 0.5f) 1f else 0f) else smooth(t)
        val more = now - step.turned
        if (more <= 0f) return
        step.turned = now
        me.turn(shown.turn * more / MOUSE_TO_DEGREES, shown.tilt * more / MOUSE_TO_DEGREES)
    }

    // ── Behind glass ─────────────────────────────────────────────────────────────

    private val TINT: RenderStateDataKey<Int> = RenderStateDataKey.create { "mysteries_above:glass" }

    /** How far behind the glass a body is, 0 → 1. */
    private fun depth(glass: Glass, partial: Float): Float {
        val t = glass.age + partial
        return smooth(minOf(t / GLASS_IN, (glass.ends - t) / GLASS_OUT))
    }

    @JvmStatic
    fun extract(entity: LivingEntity, state: LivingEntityRenderState, partial: Float) {
        val glass = glasses[entity.id]
        if (glass == null) {
            state.setData(TINT, null)
            return
        }
        val t = glass.age + partial
        // A sheen runs up the body now and then, the way light runs over a pane one walks past.
        val sheen = sin((t * 0.13f).coerceAtLeast(0f)).let { it * it * it }.coerceAtLeast(0f)
        val alpha = 1 - (1 - GLASS_ALPHA - 0.14f * sheen) * depth(glass, partial)
        state.setData(TINT, argbOf(blend(0xFFFFFF, GLASS, depth(glass, partial)), alpha))
        state.isInvisible = true
        state.isInvisibleToPlayer = false
        state.shadowRadius *= 1 - depth(glass, partial)
        bare(state)
    }

    @JvmStatic
    fun glass(state: LivingEntityRenderState): Int? = state.getData(TINT)

    // ── In one's own eyes ────────────────────────────────────────────────────────

    override fun extractRenderState(graphics: GuiGraphicsExtractor, delta: DeltaTracker) {
        val partial = delta.getGameTimeDeltaPartialTick(false)
        val mc = Minecraft.getInstance()
        mc.player?.let { me -> glasses[me.id] }?.let { pane(graphics, depth(it, partial), it.age + partial) }
        charges?.let { arches(graphics, it, chargesAge + partial) }
    }

    /** From behind the glass one sees its edge: a pale frost along the frame, in pixels, and two slanted glints. */
    private fun pane(graphics: GuiGraphicsExtractor, depth: Float, t: Float) {
        if (depth <= 0.01f) return
        val w = graphics.guiWidth()
        val h = graphics.guiHeight()
        for (ring in 0 until FROST) {
            val a = argbOf(GLASS, 0.30f * depth * (1 - ring / FROST.toFloat()).let { it * it })
            val x = ring * FROST_STEP
            val y = ring * FROST_STEP
            graphics.fill(x, y, w - x, y + FROST_STEP, a)
            graphics.fill(x, h - y - FROST_STEP, w - x, h - y, a)
            graphics.fill(x, y + FROST_STEP, x + FROST_STEP, h - y - FROST_STEP, a)
            graphics.fill(w - x - FROST_STEP, y + FROST_STEP, w - x, h - y - FROST_STEP, a)
        }
        if (ClientOptions.reducedMotion) return
        val run = (t * 0.012f).mod(1f)
        for (band in 0..1) for (row in 0 until h step 4) {
            val x = ((run * 1.6f - 0.3f) * w + band * 26 + (h - row) * 0.45f).toInt() / 4 * 4
            graphics.fill(x, row, x + if (band == 0) 14 else 5, row + 4, argbOf(0xFFFFFF, 0.05f * depth))
        }
    }

    /** Three arches under the crosshair: a step at hand is an open, lit one; a spent one has shut; the next to come back is filling. */
    private fun arches(graphics: GuiGraphicsExtractor, shown: Charges, t: Float) {
        val fade = minOf(t / 3f, (CHARGES_SHOWN - t) / 10f).coerceIn(0f, 1f)
        if (fade <= 0.02f) return
        val pose = graphics.pose()
        pose.pushMatrix()
        pose.translate(graphics.guiWidth() / 2f, graphics.guiHeight() / 2f)
        pose.scale(ClientOptions.hudScale)
        for (i in 0 until Charges.MAX) {
            val x = (i - 1) * 11 - 3
            val y = if (i == 1) 13 else 11
            // The one just spent is still shutting.
            val open = if (i < shown.left) 1f else if (i == shown.left) 1 - smooth((t - 2f) / 7f) else 0f
            arch(graphics, x, y, open, fade)
        }
        pose.popMatrix()
    }

    private fun arch(graphics: GuiGraphicsExtractor, x: Int, y: Int, open: Float, fade: Float) {
        val rim = argbOf(blend(0x55606A, ARCH, open), fade * (0.55f + 0.4f * open))
        fun cell(cx: Int, cy: Int, argb: Int) = graphics.fill(x + cx, y + cy, x + cx + 1, y + cy + 1, argb)
        // A dark edge keeps it legible against snow and sky.
        graphics.fill(x - 1, y + 1, x + ARCH_WIDE + 1, y + ARCH_TALL + 1, argbOf(0x05070F, 0.35f * fade))
        for (row in 0 until ARCH_TALL) for (column in 0 until ARCH_WIDE) {
            val inset = if (row == 0) 2 else if (row == 1) 1 else 0
            if (column < inset || column >= ARCH_WIDE - inset) continue
            val edge = row == 0 || column == inset || column == ARCH_WIDE - 1 - inset
            if (edge) cell(column, row, rim)
            else {
                // Two leaves close from the jambs to the middle; what is left between them is the light beyond.
                val middle = abs(column - (ARCH_WIDE - 1) / 2f) / (ARCH_WIDE / 2f)
                cell(column, row, if (middle < open) argbOf(0xDFFBFF, 0.75f * fade * open) else argbOf(0x2B333B, 0.8f * fade))
            }
        }
    }

    private const val IMAGE_ALPHA = 0.62f
    private const val CURTAIN = 0.8
    /** A way shorter than this has room for one image only. */
    private const val CLOSE = 2.5
    private const val IN_THE_EYES = 1.3
    /** `Entity.turn` takes mouse travel, not degrees. */
    private const val MOUSE_TO_DEGREES = 0.15

    private const val GLASS = 0xBFEFF5
    private const val GLASS_ALPHA = 0.26f
    private const val GHOST_ALPHA = 0.13f
    private const val GLASS_IN = 7f
    private const val GLASS_OUT = 8
    private const val FROST = 9
    private const val FROST_STEP = 4

    private const val CHARGES_SHOWN = 32
    private const val ARCH = 0x6AE6F7
    private const val ARCH_WIDE = 7
    private const val ARCH_TALL = 9
}
