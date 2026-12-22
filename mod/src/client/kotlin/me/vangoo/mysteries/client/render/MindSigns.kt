package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import com.mojang.math.Axis
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.payload.WorldEffectPayload
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Mind
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.item.ItemStackRenderState
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.util.LightCoordsUtil.FULL_BRIGHT
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemDisplayContext
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.sin

/**
 * What the Visionary reads off others, drawn where it is read — and the ripple, the one thing of a blow at a mind
 * that onlookers see too.
 *
 * - **Tells:** pixel signs of body language, each on the part of the body that gives it away (a trembling hand by the
 *   hands, a limp by the feet, fear by the face), coming up one after another and fading. For the reader alone.
 * - **Thoughts:** a bubble over the head with what the mind is busy with inside it: an item it means to use, a small
 *   figure of whoever it thinks of, a sign for flight, sleep or hunger. For the reader alone.
 * - **Aura:** thin rings of a Beyonder's pathway colour behind the body, one inside another, as many as they are
 *   strong, breathing. For the reader alone.
 * - **Ripple:** a double ring with an oily film runs from the caster's eyes to the target's head, three rings a tick
 *   apart, square to the way they run; where they arrive the air bends ([Refraction]) and the target's head splits.
 *
 * Sprites are one sheet, `textures/effect/mind_signs.png`: 16×16 cells, tells and icons on the top row, the bubble and
 * the ring below. Everything is drawn emissive, with depth: it belongs to the body, so the body's own wall hides it.
 */
object MindSigns {

    private class Tells(val entity: Int, val tells: List<Mind.Tell>, val ticks: Int) {
        var age = 0
    }

    private class Thought(val entity: Int, val thought: Mind.Thought, val subject: Int, val ticks: Int) {
        var age = 0
    }

    private class Ripple(val from: Int, val to: Int, val whisper: Boolean) {
        var age = 0
    }

    private class Dream(val entity: Int, val thing: Mind.Dream, val yaw: Float, val item: Int, val ticks: Int) {
        var age = 0
    }

    private class Aura(val entity: Int, val rgb: Int, val rings: Int, val ticks: Int) {
        var age = 0
    }

    private val tells = mutableListOf<Tells>()
    private val thoughts = mutableListOf<Thought>()
    private val ripples = mutableListOf<Ripple>()
    private val auras = mutableListOf<Aura>()
    private val dreams = mutableListOf<Dream>()

    /** Whether some ripple is bending the air this frame: the frame's colour must be copied for it. */
    val bending: Boolean get() = ripples.any { !it.whisper && it.age >= Mind.RIPPLE_TICKS - 1 }

    fun accept(payload: Mind) {
        when (payload.kind) {
            Mind.Kind.TELLS -> {
                tells.removeAll { it.entity == payload.to }
                tells += Tells(payload.to, Mind.Tell.entries.filter { payload.detail and (1 shl it.ordinal) != 0 }, payload.ticks)
            }
            Mind.Kind.THOUGHT -> {
                val thought = Mind.Thought.entries.getOrNull(payload.detail) ?: return
                thoughts.removeAll { it.entity == payload.to }
                thoughts += Thought(payload.to, thought, payload.subject, payload.ticks)
            }
            Mind.Kind.RIPPLE -> {
                val whisper = payload.detail == Mind.WHISPER
                ripples += Ripple(payload.from, payload.to, whisper)
                if (!whisper) Echoes.accept(WorldEffectPayload.Mind(Mind.Kind.ECHO, payload.to, payload.to, Mind.RIPPLE_TICKS + SPLIT_TICKS, Mind.Echo.SPLIT.ordinal))
            }
            Mind.Kind.DREAM -> {
                val thing = Mind.Dream.entries.getOrNull(payload.detail and 0xFF) ?: return
                // Several keepsakes of one dream lie round the body in different directions: one per heading.
                val yaw = (payload.detail shr 8).toFloat()
                dreams.removeAll { it.entity == payload.to && it.thing == thing && it.yaw == yaw }
                dreams += Dream(payload.to, thing, yaw, payload.subject, payload.ticks)
            }
            Mind.Kind.AURA -> {
                auras.removeAll { it.entity == payload.to }
                auras += Aura(payload.to, payload.detail, payload.subject.coerceIn(1, MAX_RINGS), payload.ticks)
            }
            else -> {}
        }
    }

    fun tick() {
        tells.removeAll { ++it.age >= it.ticks }
        thoughts.removeAll { ++it.age >= it.ticks }
        ripples.removeAll { ++it.age >= Mind.RIPPLE_TICKS + WAVE_TICKS }
        auras.removeAll { ++it.age >= it.ticks }
        dreams.removeAll { ++it.age >= it.ticks }
    }

    fun clear() {
        tells.clear()
        thoughts.clear()
        ripples.clear()
        auras.clear()
        dreams.clear()
    }

    fun submit(context: LevelRenderContext) {
        if (tells.isEmpty() && thoughts.isEmpty() && ripples.isEmpty() && auras.isEmpty() && dreams.isEmpty()) return
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val partial = mc.deltaTracker.getGameTimeDeltaPartialTick(false)
        val camera = context.levelState().cameraRenderState.pos
        val sprites = ArrayList<Sprite>()
        val discs = ArrayList<Pair<Vec3, Float>>()

        for (shown in tells) {
            val body = level.getEntity(shown.entity) ?: continue
            shown.tells.forEachIndexed { i, tell ->
                val age = shown.age + partial - i * TELL_STAGGER
                val alpha = fade(age, shown.ticks - i * TELL_STAGGER, TELL_FADE_IN)
                if (alpha > 0f) sprites += tell(body, tell, age, alpha, camera, partial)
            }
        }

        for (shown in thoughts) {
            val body = level.getEntity(shown.entity) ?: continue
            val age = shown.age + partial
            val alpha = fade(age, shown.ticks, BUBBLE_FADE_IN)
            if (alpha <= 0f) continue
            val k = reading(body.getPosition(partial), camera)
            // Over a player's name tag, not through it.
            val top = body.bbHeight + if (body is Player) NAME_TAG_CLEARANCE else 0.0
            val head = body.getPosition(partial).add(0.0, top, 0.0)
            // It rises into place out of the head, and then bobs as a thought does.
            val rise = 1 - (1 - (age / BUBBLE_FADE_IN).coerceIn(0f, 1f)).let { it * it }
            val lift = BUBBLE_LIFT * k * rise
            val centre = head.add(0.0, lift + sin(age * 0.15) * 0.03, 0.0)
            sprites += billboard(centre, camera, BUBBLE_SIZE * k, BUBBLE_CELL, argb(BUBBLE_TINT, alpha))
            sprites += billboard(head.add(0.0, lift * 0.22, 0.0), camera, 0.09 * k, BUBBLE_CELL, argb(BUBBLE_TINT, alpha))
            sprites += billboard(head.add(0.0, lift * 0.48, 0.0), camera, 0.14 * k, BUBBLE_CELL, argb(BUBBLE_TINT, alpha))
            when (shown.thought) {
                Mind.Thought.FLEE -> sprites += billboard(centre, camera, ICON_SIZE * k, FLEE_CELL, argb(SIGN_TINT, alpha), toward = 0.01)
                Mind.Thought.SLEEP -> sprites += billboard(centre, camera, ICON_SIZE * k, SLEEP_CELL, argb(SIGN_TINT, alpha), toward = 0.01)
                Mind.Thought.HUNGER -> sprites += billboard(centre, camera, ICON_SIZE * k, Mind.Tell.HUNGER.ordinal, argb(SIGN_TINT, alpha), toward = 0.01)
                Mind.Thought.ITEM -> item(context, centre, camera, shown.subject, alpha, k.toFloat())
                Mind.Thought.TARGET -> figure(context, centre, camera, level.getEntity(shown.subject), partial, alpha, k.toFloat())
            }
        }

        for (aura in auras) {
            val body = level.getEntity(aura.entity) ?: continue
            // Behind the body and turned to the eye, so the body stands in the middle of its own rings.
            val centre = body.getPosition(partial).add(0.0, body.bbHeight * 0.5, 0.0)
            for (ring in 0 until aura.rings) {
                // From the innermost out, a couple of ticks apart, each breathing a beat behind the one inside it.
                val age = aura.age + partial - ring * AURA_STAGGER
                val alpha = fade(age, aura.ticks - ring * AURA_STAGGER, AURA_FADE_IN) * AURA_ALPHA
                if (alpha <= 0f) continue
                val breath = 1 + AURA_BREATH * sin(age * 0.2 + ring)
                val size = body.bbHeight * (AURA_INNER + AURA_STEP * ring) * breath
                sprites += billboard(centre, camera, size, RING_CELL, argb(aura.rgb, alpha), toward = -body.bbWidth.toDouble())
            }
        }

        for (dream in dreams) {
            val body = level.getEntity(dream.entity) ?: continue
            val age = dream.age + partial
            val alpha = fade(age, dream.ticks, DREAM_FADE_IN)
            if (alpha <= 0f) continue
            // Lying the way it points, at arm's length from the body, and rocking as a thing in a dream does.
            val r = Math.toRadians(dream.yaw.toDouble())
            val centre = body.getPosition(partial)
                .add(-kotlin.math.sin(r) * DREAM_REACH, body.bbHeight * 0.5 + 0.08 * sin(age * 0.12), kotlin.math.cos(r) * DREAM_REACH)
            sprites += billboard(centre, camera, DREAM_HALO, RING_CELL, argb(BUBBLE_TINT, alpha * 0.55f), toward = -0.05)
            val raw = when (dream.thing) {
                Mind.Dream.BED -> BuiltInRegistries.ITEM.getId(Items.BED.white())
                Mind.Dream.GRAVE -> BuiltInRegistries.ITEM.getId(Items.SKELETON_SKULL)
                Mind.Dream.KEEPSAKE -> dream.item
            }
            item(context, centre, camera, raw, alpha, DREAM_ITEM_SCALE)
        }

        for (ripple in ripples) {
            val from = level.getEntity(ripple.from) ?: continue
            val to = level.getEntity(ripple.to) ?: continue
            val eyes = from.getEyePosition(partial)
            val head = to.getPosition(partial).add(0.0, to.bbHeight * HEAD_SHARE, 0.0)
            val age = ripple.age + partial
            if (ripple.whisper) {
                whisper(sprites, eyes, head, age, camera)
                continue
            }
            for (ring in 0 until RINGS) {
                // Ring after ring, a tick apart, the last arriving on the ripple's own tick.
                val t = (age - ring) / (Mind.RIPPLE_TICKS - RINGS + 1)
                if (t < 0f || t > 1.15f) continue
                val at = eyes.add(head.subtract(eyes).scale(t.coerceAtMost(1f).toDouble()))
                // The last rings run into the victim's own eyes: past arm's length they would fill the screen.
                if (at.distanceTo(camera) < RING_NEAR) continue
                val alpha = if (t <= 1f) 0.85f else 0.85f * (1.15f - t) / 0.15f
                // The heart beats in it: the ring swells on each of its knocks.
                val beat = 1 + 0.12f * sin(age * PI.toFloat() * 0.9f)
                // Square to the way it runs, but leaning to the eye: a ripple crossing the view edge-on would be a line.
                val facing = head.subtract(eyes).normalize().scale(RING_LEAN).add(camera.subtract(at).normalize())
                sprites += across(at, facing, (RING_FROM + (RING_TO - RING_FROM) * t.coerceAtMost(1f)) * beat, RING_CELL, argb(0xFFFFFF, alpha))
            }
            val arrived = age - Mind.RIPPLE_TICKS
            // A wave round one's own head in the first person would bend the whole screen: the lens is what the victim sees.
            val ownHead = to === Minecraft.getInstance().cameraEntity && Minecraft.getInstance().options.cameraType.isFirstPerson
            if (arrived >= 0f && !ownHead) discs += head to (arrived / WAVE_TICKS)
        }

        val collector = context.submitNodeCollector()
        if (sprites.isNotEmpty()) {
            // Emissive under a shader pack blows the signs out to white shapes (see MindDragon).
            val sheet = if (ShaderPacks.inUse) RenderTypes.entityTranslucent(SHEET) else RenderTypes.entityTranslucentEmissive(SHEET)
            collector.submitCustomGeometry(context.poseStack(), sheet) { pose, buffer ->
                for (s in sprites) s.write(pose, buffer, camera)
            }
        }
        if (discs.isNotEmpty() && !ShaderPacks.inUse && Refraction.ready) {
            collector.submitCustomGeometry(context.poseStack(), Refraction.TYPE) { pose, buffer ->
                for ((at, t) in discs) Refraction.disc(pose, buffer, camera, at, WAVE_RADIUS, Refraction.Kind.WAVE, 1 - t, RIM, front = t)
            }
        }
    }

    /**
     * A cue said: one thin ring from below the eyes (the mouth) to the head, then a seed of light that sinks into the
     * head and is gone. Nothing bends: a cue is quiet.
     */
    private fun whisper(sprites: MutableList<Sprite>, eyes: Vec3, head: Vec3, age: Float, camera: Vec3) {
        val mouth = eyes.add(0.0, -MOUTH_DROP, 0.0)
        val t = age / Mind.RIPPLE_TICKS
        if (t <= 1f) {
            val at = mouth.add(head.subtract(mouth).scale(t.toDouble()))
            val facing = head.subtract(mouth).normalize().scale(RING_LEAN).add(camera.subtract(at).normalize())
            sprites += across(at, facing, WHISPER_RING, RING_CELL, argb(0xFFFFFF, 0.6f))
            return
        }
        val sink = ((age - Mind.RIPPLE_TICKS) / WAVE_TICKS).coerceIn(0f, 1f)
        val seed = head.add(0.0, SEED_LIFT * (1 - sink) - SEED_DEPTH * sink, 0.0)
        sprites += billboard(seed, camera, SEED_SIZE, BUBBLE_CELL, argb(SEED_TINT, 1f - sink * sink), toward = 0.02)
    }

    /** [tell] on [body], where it is read: shifted to the viewer's side of the body, so the body does not hide it. */
    private fun tell(body: Entity, tell: Mind.Tell, age: Float, alpha: Float, camera: Vec3, partial: Float): Sprite {
        val (height, side) = ANCHORS.getValue(tell)
        val base = body.getPosition(partial)
        val toEye = camera.subtract(base).multiply(1.0, 0.0, 1.0).let { if (it.lengthSqr() < 1e-6) Vec3(0.0, 0.0, 1.0) else it.normalize() }
        val right = Vec3(-toEye.z, 0.0, toEye.x)
        var at = base.add(0.0, body.bbHeight * height, 0.0)
            .add(right.scale(side * (body.bbWidth * 0.5 + SIDE_GAP)))
            .add(toEye.scale(body.bbWidth * 0.6))
        var size = TELL_SIZE * reading(base, camera)
        // Each moves as what it shows: the hand shakes, the step drops, fear throbs; the rest only breathe.
        when (tell) {
            Mind.Tell.TREMBLE -> at = at.add(right.scale(if ((age.toInt() / 2) % 2 == 0) 0.025 else -0.025))
            Mind.Tell.LIMP -> at = at.add(0.0, -0.05 * maxOf(0.0, sin(age * 0.5)), 0.0)
            Mind.Tell.FEAR -> size *= 1 + 0.12 * sin(age * 0.9)
            else -> at = at.add(0.0, 0.015 * sin(age * 0.2), 0.0)
        }
        return billboard(at, camera, size, tell.ordinal, argb(SIGN_TINT, alpha))
    }

    /** An item flat in the bubble (or in a dream), turned to the eye. */
    private fun item(context: LevelRenderContext, centre: Vec3, camera: Vec3, raw: Int, alpha: Float, k: Float) {
        if (alpha < 0.5f) return // An item has no alpha of its own: it appears once the bubble has.
        val item = BuiltInRegistries.ITEM.byId(raw).takeIf { it != Items.AIR } ?: return
        val mc = Minecraft.getInstance()
        val state = ItemStackRenderState()
        mc.itemModelResolver.updateForTopItem(state, ItemStack(item), ItemDisplayContext.FIXED, mc.level, null, 0)
        val poses = context.poseStack()
        poses.pushPose()
        poses.translate(centre.x - camera.x, centre.y - camera.y, centre.z - camera.z)
        poses.mulPose(context.levelState().cameraRenderState.orientation)
        poses.mulPose(Axis.YP.rotationDegrees(180f))
        poses.scale(ITEM_SIZE * k, ITEM_SIZE * k, ITEM_SIZE * k)
        state.submit(poses, context.submitNodeCollector(), FULL_BRIGHT, OverlayTexture.NO_OVERLAY, 0)
        poses.popPose()
    }

    /** A small figure of whoever the mind thinks of, standing in the bubble. */
    private fun figure(context: LevelRenderContext, centre: Vec3, camera: Vec3, subject: Entity?, partial: Float, alpha: Float, k: Float) {
        if (subject == null || alpha < 0.5f) return
        val dispatcher = Minecraft.getInstance().entityRenderDispatcher
        val state = dispatcher.extractEntity(subject, partial)
        state.nameTag = null
        state.shadowRadius = 0f
        state.shadowPieces.clear()
        state.lightCoords = FULL_BRIGHT
        val scale = FIGURE_HEIGHT * k / maxOf(subject.bbHeight, 0.3f)
        val poses = context.poseStack()
        poses.pushPose()
        poses.translate(centre.x - camera.x, centre.y - camera.y, centre.z - camera.z)
        poses.scale(scale, scale, scale)
        dispatcher.submit(state, context.levelState().cameraRenderState, 0.0, -subject.bbHeight / 2.0, 0.0, poses, context.submitNodeCollector())
        poses.popPose()
    }

    /** One cell of the sheet, four corners and both faces. */
    private class Sprite(val a: Vec3, val b: Vec3, val c: Vec3, val d: Vec3, val cell: Int, val argb: Int) {
        fun write(pose: PoseStack.Pose, buffer: VertexConsumer, camera: Vec3) {
            val u0 = (cell % COLUMNS) / COLUMNS.toFloat()
            val v0 = (cell / COLUMNS) / ROWS.toFloat()
            val u1 = u0 + 1f / COLUMNS
            val v1 = v0 + 1f / ROWS
            val corners = arrayOf(a, b, c, d)
            val us = floatArrayOf(u0, u1, u1, u0)
            val vs = floatArrayOf(v1, v1, v0, v0)
            for (order in ORDERS) for (i in order) {
                val p = corners[i]
                buffer.addVertex(pose, (p.x - camera.x).toFloat(), (p.y - camera.y).toFloat(), (p.z - camera.z).toFloat())
                    .setColor(argb).setUv(us[i], vs[i]).setOverlay(OverlayTexture.NO_OVERLAY)
                    .setLight(FULL_BRIGHT).setNormal(pose, 0f, 1f, 0f)
            }
        }
    }

    /** Cell [cell], [size] across, at [centre], turned to the eye — and [toward] it, to sit in front of what shares the spot. */
    private fun billboard(centre: Vec3, camera: Vec3, size: Double, cell: Int, argb: Int, toward: Double = 0.0): Sprite {
        val toEye = camera.subtract(centre).normalize()
        val at = centre.add(toEye.scale(toward))
        val right = UP.cross(toEye).let { if (it.lengthSqr() < 1e-6) Vec3(1.0, 0.0, 0.0) else it.normalize() }.scale(size / 2)
        val up = toEye.cross(right).normalize().scale(size / 2)
        return Sprite(at.subtract(right).subtract(up), at.add(right).subtract(up), at.add(right).add(up), at.subtract(right).add(up), cell, argb)
    }

    /** Cell [cell], [size] across, at [centre], square to [along]: a ring running that way. */
    private fun across(centre: Vec3, along: Vec3, size: Float, cell: Int, argb: Int): Sprite {
        val axis = along.normalize()
        val side = (if (kotlin.math.abs(axis.y) < 0.95) axis.cross(UP) else axis.cross(Vec3(1.0, 0.0, 0.0))).normalize().scale(size / 2.0)
        val up = axis.cross(side).normalize().scale(size / 2.0)
        return Sprite(centre.subtract(side).subtract(up), centre.add(side).subtract(up), centre.add(side).add(up), centre.subtract(side).add(up), cell, argb)
    }

    /**
     * How much larger a sign is drawn at [at]: a reader sees body language across a room, so past [READING_NEAR] blocks
     * a sign keeps its size on screen rather than shrinking into a speck, up to [READING_MAX] times its own.
     */
    private fun reading(at: Vec3, camera: Vec3): Double = (at.distanceTo(camera) / READING_NEAR).coerceIn(1.0, READING_MAX)

    /** 0 → 1 over [fadeIn] ticks, held, 1 → 0 over the last [FADE_OUT] of [ticks]. */
    private fun fade(age: Float, ticks: Int, fadeIn: Float): Float {
        if (age < 0f) return 0f
        return minOf(age / fadeIn, (ticks - age) / FADE_OUT, 1f).coerceAtLeast(0f)
    }

    private fun argb(rgb: Int, alpha: Float): Int = (alpha.coerceIn(0f, 1f) * 255).toInt() shl 24 or (rgb and 0xFFFFFF)

    /** Where on the body each tell is read: a share of the body's height, and which side of it (−1 left, 1 right). */
    private val ANCHORS: Map<Mind.Tell, Pair<Double, Double>> = mapOf(
        Mind.Tell.TREMBLE to (0.42 to 1.0),
        Mind.Tell.LIMP to (0.14 to -1.0),
        Mind.Tell.HUNGER to (0.5 to -1.0),
        Mind.Tell.FEAR to (0.9 to 1.0),
        Mind.Tell.HOSTILE to (1.12 to 0.0),
        Mind.Tell.HIDDEN to (0.7 to -1.0),
    )

    private val SHEET = modId("textures/effect/mind_signs.png")
    private const val COLUMNS = 8
    private const val ROWS = 2
    private const val FLEE_CELL = 6
    private const val SLEEP_CELL = 7
    private const val BUBBLE_CELL = 8
    private const val RING_CELL = 9
    private val ORDERS = arrayOf(intArrayOf(0, 1, 2, 3), intArrayOf(3, 2, 1, 0))
    private val UP = Vec3(0.0, 1.0, 0.0)

    /** The pathway's blue, paled: signs read as light in the reader's eye, not as paint on the body. */
    private const val SIGN_TINT = 0xD2E2FF
    private const val BUBBLE_TINT = 0xE6EEFF
    private const val RIM = 0xC8D8FF

    private const val TELL_SIZE = 0.3
    private const val READING_NEAR = 4.0
    private const val READING_MAX = 3.0
    private const val NAME_TAG_CLEARANCE = 0.35
    private const val SIDE_GAP = 0.2
    private const val TELL_STAGGER = 3
    private const val TELL_FADE_IN = 4f
    private const val FADE_OUT = 10f

    private const val BUBBLE_SIZE = 0.62
    private const val BUBBLE_LIFT = 0.55
    private const val BUBBLE_FADE_IN = 5f
    private const val ICON_SIZE = 0.36
    private const val ITEM_SIZE = 0.34f
    private const val FIGURE_HEIGHT = 0.36f

    private const val MAX_RINGS = 10
    private const val AURA_INNER = 1.15
    private const val AURA_STEP = 0.16
    private const val AURA_STAGGER = 2
    private const val AURA_FADE_IN = 6f
    private const val AURA_ALPHA = 0.8f
    private const val AURA_BREATH = 0.06

    private const val DREAM_REACH = 1.8
    private const val DREAM_FADE_IN = 10f
    private const val DREAM_HALO = 0.9
    private const val DREAM_ITEM_SCALE = 1.6f

    private const val MOUTH_DROP = 0.18
    private const val WHISPER_RING = 0.22f
    private const val SEED_SIZE = 0.09
    private const val SEED_LIFT = 0.25
    private const val SEED_DEPTH = 0.1
    /** Iridescent: the pale blue gone a little violet. */
    private const val SEED_TINT = 0xE2CCFF

    private const val RINGS = 3
    private const val RING_FROM = 0.4f
    private const val RING_TO = 1.1f
    private const val RING_LEAN = 1.2
    private const val RING_NEAR = 1.2

    private const val HEAD_SHARE = 0.85
    private const val WAVE_TICKS = 8
    private const val WAVE_RADIUS = 1.1
    /** Ticks the target's head stays split after the rings arrive. */
    private const val SPLIT_TICKS = 10
}
