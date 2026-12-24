package me.vangoo.mysteries.client.render

import me.vangoo.domain.PathwayBranding
import me.vangoo.mysteries.effect.ModParticles
import me.vangoo.mysteries.net.payload.WorldEffectPayload
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Mind
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Mind.Echo
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.entity.state.EntityRenderState
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.resources.ResourceKey
import net.minecraft.util.Mth
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.Level
import net.minecraft.world.phys.Vec3
import java.util.UUID
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * Echoes: see-through doubles of a body — the same model in the same pose, tinted the pathway's pale blue and faded.
 * What the Visionary sees of a mind laid over the body it belongs to: a head that splits in two under a blow, the
 * body a breath ahead of where it means to go, a hidden body sliding back into its place, a moving body dragging a
 * trace in a sharpened eye — and memories, bodies replaying where they were last seen.
 *
 * The double is vanilla's "invisible to all but the viewer" body ([Lashes.double]); its white at 15 % becomes the
 * echo's own colour while it is submitted ([me.vangoo.mysteries.mixin.client.EchoTintMixin]). The layers (armour,
 * the item in hand) are not drawn on it: an echo is the body, not the kit.
 *
 * **Memories are recorded here, not on the server** (Good Memory, plan §6.2). The server says whom the Spectator keeps
 * ([Mind.Memory.KEEP]); while a kept body is in this client's sight its place **and its look** (vanilla's render state:
 * model, skin, pose) go into a short tape, which freezes when the body leaves sight and starts over when it comes back.
 * [Mind.Memory.RECALL] plays every tape back where it was recorded, as the body was then: it may since have died, gone
 * far away or lain down to sleep.
 *
 * **Where a memory waits, the air is uneasy** ([Refraction]), for the Spectator alone: it shivers faintly over the body the
 * moment it is kept, and once the body has gone out of sight a wide, low unrest spreads from where its replay would begin.
 * While the body is in sight there is none: the beginning of the tape is only where it stood three seconds ago, and would
 * trail after it. The haze gives way to the replay while it plays. Under a shader pack, where air
 * cannot be bent, thin low wisps wind there instead.
 */
object Echoes {

    private class Shown(val entity: Int, val echo: Echo, var ticks: Int) {
        var age = 0

        /** Where the body was last tick, and how far it goes in one, smoothed: a teleported body has no motion of its own. */
        var last: Vec3? = null
        var step: Vec3 = Vec3.ZERO
    }

    /** A body as it was in one tick. The turning and walking numbers are kept apart: a replay blends them between ticks. */
    private class Frame(val at: Vec3, val look: EntityRenderState) {
        private val living = look as? LivingEntityRenderState
        private val age = look.ageInTicks
        private val bodyRot = living?.bodyRot ?: 0f
        private val yRot = living?.yRot ?: 0f
        private val xRot = living?.xRot ?: 0f
        private val walkPos = living?.walkAnimationPos ?: 0f
        private val walkSpeed = living?.walkAnimationSpeed ?: 0f

        /** The look [part] of the way to [next]. */
        fun towards(next: Frame, part: Float): EntityRenderState {
            look.ageInTicks = Mth.lerp(part, age, next.age)
            living?.let {
                it.bodyRot = Mth.rotLerp(part, bodyRot, next.bodyRot)
                it.yRot = Mth.rotLerp(part, yRot, next.yRot)
                it.xRot = Mth.lerp(part, xRot, next.xRot)
                it.walkAnimationPos = Mth.lerp(part, walkPos, next.walkPos)
                it.walkAnimationSpeed = Mth.lerp(part, walkSpeed, next.walkSpeed)
            }
            return look
        }
    }

    /**
     * What is remembered of one body. Its network [id] changes when it is loaded anew or respawns, its [uuid] does not;
     * the uuid is `null` until this client first meets the body.
     */
    private class Tape(var id: Int, var uuid: UUID?) {
        val frames = ArrayDeque<Frame>()
        var world: ResourceKey<Level>? = null
        var seenAt = Int.MIN_VALUE

        /** Ticks since it was kept, for the shiver that says so. */
        var age = 0

        /** How uneasy the air is where the replay would begin, 0 → 1, and what it was a tick ago. */
        var unease = 0f
        var uneaseBefore = 0f

        /** Ticks the unrest has been spreading. */
        var spreading = 0

        fun isOf(other: Int, otherUuid: UUID?) = id == other || uuid != null && uuid == otherUuid
    }

    private class Replay(val tape: Tape, val frames: List<Frame>) {
        var age = 0
    }

    private val shown = mutableListOf<Shown>()

    /** Oldest first. */
    private val tapes = mutableListOf<Tape>()
    private val replays = mutableListOf<Replay>()
    private var clock = 0

    /** The tint of the double being submitted right now; `null` outside one, so vanilla's own see-through bodies stay. */
    private var current: Int? = null

    @JvmStatic
    fun tint(original: Int, state: LivingEntityRenderState): Int = current ?: Steps.glass(state) ?: original

    fun accept(payload: Mind) {
        if (payload.kind == Mind.Kind.MEMORY) return remember(payload)
        val echo = Echo.entries.getOrNull(payload.detail) ?: return
        val still = shown.firstOrNull { it.entity == payload.to && it.echo == echo }
        // A lead or a trail resent while it shows carries on: starting over would blink it out and in.
        if (still != null && echo in CARRIED_ON) {
            still.ticks = still.age + payload.ticks
            return
        }
        shown.removeAll { it.entity == payload.to && it.echo == echo }
        shown += Shown(payload.to, echo, payload.ticks)
    }

    private fun remember(payload: Mind) {
        val uuid = Minecraft.getInstance().level?.getEntity(payload.to)?.uuid
        when (Mind.Memory.entries.getOrNull(payload.detail)) {
            Mind.Memory.KEEP -> {
                tapes.removeAll { it.isOf(payload.to, uuid) }
                tapes += Tape(payload.to, uuid)
                while (tapes.size > payload.subject.coerceAtLeast(1)) tapes.removeAt(0)
            }
            Mind.Memory.RECALL -> {
                val me = Minecraft.getInstance().player ?: return
                for (tape in tapes) {
                    if (tape.frames.isEmpty() || !inReach(tape, me.level(), me.position())) continue
                    replays.removeAll { it.tape === tape }
                    replays += Replay(tape, tape.frames.toList())
                }
            }
            Mind.Memory.FORGET -> {
                tapes.removeAll { it.isOf(payload.to, uuid) }
                replays.removeAll { it.tape.isOf(payload.to, uuid) }
            }
            null -> {}
        }
    }

    fun tick() {
        val mc = Minecraft.getInstance()
        val level = mc.level
        clock++
        for (echo in shown) {
            val at = level?.getEntity(echo.entity)?.position() ?: continue
            echo.last?.let { echo.step = echo.step.lerp(at.subtract(it), STEP_SMOOTHING) }
            echo.last = at
        }
        shown.removeAll { ++it.age >= it.ticks }

        val me = mc.player
        if (level != null && me != null) {
            for (tape in tapes) {
                val body = level.getEntity(tape.id) ?: tape.uuid?.let(level::getEntity) ?: continue
                tape.id = body.id
                tape.uuid = body.uuid
                if (!me.hasLineOfSight(body)) continue
                if (tape.seenAt != clock - 1) tape.frames.clear()
                tape.seenAt = clock
                tape.world = level.dimension()
                tape.frames.addLast(Frame(body.position(), mc.entityRenderDispatcher.extractEntity(body, 1f)))
                while (tape.frames.size > Mind.MEMORY_TICKS) tape.frames.removeFirst()
            }
        }
        for (tape in tapes) {
            if (tape.frames.isNotEmpty()) tape.age++
            tape.uneaseBefore = tape.unease
            val goal = if (level != null && me != null && waits(tape, level, me.position())) 1f else 0f
            tape.unease += (goal - tape.unease).coerceIn(-UNEASE_STEP, UNEASE_STEP)
            tape.spreading = if (tape.unease > 0f) tape.spreading + 1 else 0
            if (level != null && tape.unease > 0.5f && tape.age % MOTE_PERIOD == 0) mote(level, tape.frames.first(), 0.3)
        }
        replays.removeAll { replay ->
            val done = ++replay.age >= replay.frames.size + MEMORY_LINGER
            if (done && level != null) crumble(level, replay)
            done
        }
    }

    /** Whether [tape] could be recalled from [here] and its body is gone from sight, so that its beginning stays put. */
    private fun waits(tape: Tape, level: ClientLevel, here: Vec3): Boolean {
        if (tape.frames.isEmpty() || !inReach(tape, level, here) || replays.any { it.tape === tape }) return false
        return clock - tape.seenAt > SIGHT_GRACE
    }

    private fun inReach(tape: Tape, level: Level, here: Vec3): Boolean =
        tape.world == level.dimension() && tape.frames.last().at.distanceTo(here) <= Mind.RECALL_REACH

    /** A memory that has played out falls apart into thought motes where it stood. */
    private fun crumble(level: ClientLevel, replay: Replay) = repeat(MOTES) { mote(level, replay.frames.last(), 1.0) }

    /** One thought mote off the body of [frame], flying outwards at [speed]. */
    private fun mote(level: ClientLevel, frame: Frame, speed: Double) {
        val (at, look) = frame.at to frame.look
        val random = level.random
        val angle = random.nextDouble() * 2 * PI
        level.addParticle(
            ModParticles.thought(VISIONARY), at.x + (random.nextDouble() - 0.5) * look.boundingBoxWidth,
            at.y + random.nextDouble() * look.boundingBoxHeight, at.z + (random.nextDouble() - 0.5) * look.boundingBoxWidth,
            cos(angle) * speed, 0.2, sin(angle) * speed,
        )
    }

    fun clear() {
        shown.clear()
        tapes.clear()
        replays.clear()
    }

    /** A patch of uneasy air [reach] blocks to either side, [phase] of the way through its loop. */
    private class Haze(val at: Vec3, val reach: Double, val strength: Float, val phase: Float)

    /** Whether any air is bent: the frame's colour is copied only then. */
    val bending: Boolean get() = tapes.any { it.unease > 0f || it.age in 1..KEPT_TICKS }

    private fun submitUnease(context: LevelRenderContext, partial: Float, camera: Vec3) {
        val hazes = tapes.flatMap { hazes(it, partial, camera) }
        if (hazes.isEmpty()) return
        val collector = context.submitNodeCollector()
        if (!ShaderPacks.inUse && Refraction.ready) {
            collector.submitCustomGeometry(context.poseStack(), Refraction.TYPE) { pose, buffer ->
                for (h in hazes) {
                    Refraction.disc(pose, buffer, camera, h.at, h.reach, Refraction.Kind.HAZE, h.strength, PALE, h.phase, HAZE_TALL)
                }
            }
        } else {
            collector.submitCustomGeometry(context.poseStack(), RenderTypes.lightning()) { pose, buffer ->
                for (h in hazes) {
                    wisps(h, camera) { from, to, argb -> pixelLine(pose, buffer, camera, from, to, argb) }
                }
            }
        }
    }

    /** What is left of a haze where air cannot be bent: thin low wisps that wind, drift and melt. */
    private fun wisps(haze: Haze, camera: Vec3, line: (Vec3, Vec3, Int) -> Unit) {
        val side = haze.at.subtract(camera).cross(Vec3(0.0, 1.0, 0.0)).normalize()
        for (i in 0 until WISPS) {
            // Whole turns of the loop only, or a wisp would jump where the loop closes.
            val life = (haze.phase * 2 + i.toFloat() / WISPS) % 1f
            val from = (i * 0.618 % 1 - 0.5) * 1.2 - 0.35 + (life - 0.5) * 0.4
            val height = (i * 0.382 % 1 - 0.6) * HAZE_TALL
            fun at(t: Double) = haze.at.add(side.scale(haze.reach * (from + t * 0.7)))
                .add(0.0, haze.reach * (height + 0.07 * sin(t * 6 + i * 2 + life * 5)), 0.0)
            for (n in 0 until WISP_STEPS) {
                val t = (n + 0.5) / WISP_STEPS
                val alpha = haze.strength * sin(life * PI) * sin(t * PI) * WISP_ALPHA
                if (alpha > 0.02) line(at(n.toDouble() / WISP_STEPS), at((n + 1.0) / WISP_STEPS), (alpha * 255).toInt().coerceAtMost(255) shl 24 or PALE)
            }
        }
    }

    /** The uneasy air of one memory: a shiver over the body as it is kept, then the patch where its replay would begin. */
    private fun hazes(tape: Tape, partial: Float, camera: Vec3): List<Haze> {
        val first = tape.frames.firstOrNull() ?: return emptyList()
        val age = tape.age + partial
        val phase = age % HAZE_LOOP / HAZE_LOOP
        val height = first.look.boundingBoxHeight.toDouble()
        val out = mutableListOf<Haze>()
        val kept = age / KEPT_TICKS
        if (kept < 1f) {
            val chest = tape.frames.last().at.add(0.0, height * 0.5, 0.0)
            // In front of the body, or the body would hide it.
            out += Haze(chest.add(camera.subtract(chest).normalize().scale(height * 0.4)), height * KEPT_REACH, KEPT_STRENGTH * sin(kept * PI).toFloat(), phase)
        }

        val unease = Mth.lerp(partial, tape.uneaseBefore, tape.unease)
        if (unease <= 0f) return out
        // Far away it would be a speck: it grows with the distance.
        val far = (first.at.distanceTo(camera) / FAR_FROM).coerceIn(1.0, FAR_GROWTH)
        val breath = 0.8f + 0.2f * sin(age * BREATH_RATE)
        // It seeps outwards from the spot, quickly at first, and never quite stops where it was.
        val spread = 1 - exp(-(tape.spreading + partial) / SPREAD_TICKS)
        val reach = Mth.lerp(spread.toDouble(), HAZE_FROM, HAZE_REACH) * far
        // Low over the ground: its middle is half its own height up.
        out += Haze(first.at.add(0.0, reach * HAZE_TALL * 0.8, 0.0), reach, breath * unease, phase)
        return out
    }

    fun submit(context: LevelRenderContext) {
        if (shown.isEmpty() && replays.isEmpty() && !bending) return
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val partial = mc.deltaTracker.getGameTimeDeltaPartialTick(false)
        val camera = context.levelState().cameraRenderState.pos
        submitUnease(context, partial, camera)
        for (echo in shown) {
            val body = level.getEntity(echo.entity) ?: continue
            // One's own double in the first person would stand in the camera: panes of skin across the whole screen.
            if (body === mc.cameraEntity && mc.options.cameraType.isFirstPerson) continue
            val t = ((echo.age + partial) / echo.ticks).coerceIn(0f, 1f)
            val act = ACTS[echo.echo]
            if (act != null || echo.echo == Echo.FLEE) {
                forerun(context, body, act, t, partial, camera)
                continue
            }
            for ((offset, alpha) in doubles(echo, body, t, partial)) {
                tinted(alpha) { Lashes.double(context, body, body.getPosition(partial).add(offset), partial, camera) }
            }
        }
        for (replay in replays) {
            val age = replay.age + partial
            val last = replay.frames.lastIndex
            val frame = replay.frames[age.toInt().coerceAtMost(last)]
            val next = replay.frames[(age.toInt() + 1).coerceAtMost(last)]
            val part = Mth.frac(age)
            val alpha = MEMORY_ALPHA * minOf(age / MEMORY_FADE_IN, (replay.frames.size + MEMORY_LINGER - age) / MEMORY_LINGER, 1f)
            tinted(alpha) { Lashes.double(context, frame.towards(next, part), frame.at.lerp(next.at, part.toDouble()), camera) }
        }
    }

    /** A double that steps out of [body] and does [act] before it does; with no [act] it tears away from the reader and runs. */
    private fun forerun(context: LevelRenderContext, body: Entity, act: MindBody.Act?, t: Float, partial: Float, camera: Vec3) {
        val state = Minecraft.getInstance().entityRenderDispatcher.extractEntity(body, partial)
        val at = body.getPosition(partial)
        val step = 1 - (1 - (t / STEP_OUT).coerceAtMost(1f)).let { it * it }
        val alpha = FORERUN_ALPHA * minOf(t / 0.15f, (1 - t) / 0.3f, 1f)
        val offset = if (act != null) {
            state.setData(MindBody.LOOK, MindBody.Shown.acting(act, ((t - STEP_OUT * 0.5f) / 0.7f).coerceIn(0f, 1f)))
            body.getViewVector(partial).multiply(1.0, 0.0, 1.0).normalize().scale(STEP_REACH * step)
        } else {
            val away = at.subtract(camera).multiply(1.0, 0.0, 1.0).normalize()
            (state as? LivingEntityRenderState)?.let {
                it.bodyRot = Math.toDegrees(kotlin.math.atan2(-away.x, away.z)).toFloat()
                it.yRot = 0f
                it.walkAnimationPos = t * FLEE_STRIDE
                it.walkAnimationSpeed = 1f
            }
            // Not straight away from the reader: the body would hide it.
            away.add(Vec3(-away.z, 0.0, away.x).scale(0.7)).scale(FLEE_REACH * t.toDouble())
        }
        tinted(alpha) { Lashes.double(context, state, at.add(offset), camera) }
    }

    internal inline fun tinted(alpha: Float, rgb: Int = PALE, draw: () -> Unit) {
        if (alpha <= 0.01f) return
        current = (alpha.coerceIn(0f, 1f) * 255).toInt() shl 24 or rgb
        try {
            draw()
        } finally {
            current = null
        }
    }

    /** Where each double of [body] stands off it and how strongly it shows, at [t] (0 → 1) of its life. */
    private fun doubles(shown: Shown, body: Entity, t: Float, partial: Float): List<Pair<Vec3, Float>> {
        val swell = sin(t * PI).toFloat()
        // A lead or a trail is extended while it lasts, so it fades by its age, not by a share of a life that grows.
        val carried = minOf((shown.age + partial) / CARRIED_FADE_IN, (shown.ticks - shown.age - partial) / CARRIED_FADE_OUT, 1f)
        return when (shown.echo) {
            // Two doubles part to either side and close again: a head that does not know which of it is real.
            Echo.SPLIT -> {
                val side = sideways(body, partial).scale(SPLIT_REACH * swell)
                listOf(side to SPLIT_ALPHA * swell, side.reverse() to SPLIT_ALPHA * swell)
            }
            // A breath ahead of where it is going: its own motion carried on.
            Echo.LEAD -> listOf(shown.step.scale(LEAD_TICKS.toDouble()) to LEAD_ALPHA * carried)
            // Slides in from behind into its own place and becomes it.
            Echo.SETTLE -> {
                val eased = 1 - (1 - t) * (1 - t)
                listOf(body.getViewVector(partial).multiply(1.0, 0.0, 1.0).scale(-SETTLE_REACH * (1 - eased)) to SETTLE_ALPHA * (1 - t))
            }
            // Dragged behind: where it was a moment ago, fainter the further back.
            Echo.STRIKE, Echo.SHOOT, Echo.EAT, Echo.FLEE -> emptyList() // [forerun]
            Echo.TRAIL -> (1..TRAIL_DOUBLES).map { k -> shown.step.scale(-TRAIL_TICKS.toDouble() * k) to TRAIL_ALPHA * carried / k }
        }
    }

    private fun sideways(body: Entity, partial: Float): Vec3 {
        val look = body.getViewVector(partial)
        val side = Vec3(-look.z, 0.0, look.x)
        return if (side.lengthSqr() < 1e-6) Vec3(1.0, 0.0, 0.0) else side.normalize()
    }

    /** The pathway's blue, paled towards white: a double is a ghost of the body, not a coat of paint on it. */
    private const val PALE = 0xB4CDF6
    private val VISIONARY = PathwayBranding.liquidOf("Visionary")
    private val CARRIED_ON = setOf(Echo.LEAD, Echo.TRAIL)

    private val ACTS = mapOf(Echo.STRIKE to MindBody.Act.STRIKE, Echo.SHOOT to MindBody.Act.SHOOT, Echo.EAT to MindBody.Act.EAT)

    /** How far a forerunning double steps out of the body, and by when; how far one that flees gets. */
    private const val STEP_REACH = 0.9
    private const val STEP_OUT = 0.3f
    private const val FORERUN_ALPHA = 0.55f
    private const val FLEE_REACH = 3.2
    private const val FLEE_STRIDE = 14f

    private const val SPLIT_REACH = 0.35
    private const val SPLIT_ALPHA = 0.5f
    private const val LEAD_TICKS = 12
    private const val LEAD_ALPHA = 0.4f
    private const val SETTLE_REACH = 1.4
    private const val SETTLE_ALPHA = 0.6f
    private const val TRAIL_TICKS = 4
    private const val TRAIL_DOUBLES = 2
    private const val TRAIL_ALPHA = 0.3f
    private const val CARRIED_FADE_IN = 4f
    private const val CARRIED_FADE_OUT = 6f
    private const val STEP_SMOOTHING = 0.5
    private const val MEMORY_ALPHA = 0.5f
    private const val MEMORY_FADE_IN = 6f
    private const val MEMORY_LINGER = 10f
    private const val MOTES = 14

    /** The shiver over a body as it is kept. */
    private const val KEPT_TICKS = 20

    /** Ticks out of sight before a memory counts as left behind: a post passing between is not a parting. */
    private const val SIGHT_GRACE = 10
    private const val UNEASE_STEP = 0.05f

    /** The patch: blocks to either side as it opens and once it has spread, its height to its width, the ticks of its loop. */
    private const val HAZE_FROM = 0.9
    private const val HAZE_REACH = 2.1
    private const val HAZE_TALL = 0.65
    private const val SPREAD_TICKS = 50f
    private const val KEPT_REACH = 0.6
    private const val KEPT_STRENGTH = 0.6f
    private const val HAZE_LOOP = 160f
    private const val BREATH_RATE = 0.12f
    private const val WISPS = 5
    private const val WISP_STEPS = 9
    private const val WISP_ALPHA = 0.55
    private const val MOTE_PERIOD = 30
    private const val FAR_FROM = 14.0
    private const val FAR_GROWTH = 2.5
}
