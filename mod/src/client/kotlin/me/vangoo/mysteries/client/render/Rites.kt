package me.vangoo.mysteries.client.render

import com.mojang.math.Axis
import me.vangoo.domain.rituals.RiteDomain
import me.vangoo.mysteries.client.beyonder.ClientAbilityState
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.payload.RitePayload
import me.vangoo.mysteries.net.payload.RitePayload.Frame
import me.vangoo.mysteries.net.payload.RitePayload.Stage
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.FontDescription
import net.minecraft.network.chat.Style
import net.minecraft.resources.Identifier
import net.minecraft.sounds.SoundSource
import net.minecraft.util.ARGB
import net.minecraft.util.FormattedCharSequence
import net.minecraft.util.LightCoordsUtil
import net.minecraft.util.Mth
import net.minecraft.util.RandomSource
import net.minecraft.world.phys.Vec3
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * A rite as everybody near sees it (White Tower plan, §5): the film that climbs up after the blade and closes in a dome, the
 * flames in the colours of their candles, the offering that burns, the words that run round the wall, and whoever answers.
 *
 * The server tells the state over and over ([Frame]); here it is only eased and given a body.
 *
 * Whoever leads it is shown the next step by the rite itself and never told: a low wave runs along the ground where the wall is
 * still to be drawn, sparks rise from the wick that waits for the gaze, flames cower while one stirs in prayer, and
 * the flame to be put out reaches for the one who lit it.
 */
object Rites {

    private class Shown(var told: Frame) {
        var age = 0
        /** Ticks since the server last spoke of it, since this stage began, since the wall closed, since it began to fall (−1: it stands). */
        var silent = 0
        var staged = 0
        var closed = if (told.stage == Stage.WALL) -1 else 0
        var gone = -1
        var torn = false
        var swept = told.swept
        var sweptWas = told.swept
        var progress = told.progress
        var progressWas = told.progress
        var heat = FloatArray(told.flames.size) { told.flames[it].let { f -> if (f.lit) 1f else 0f } }
        var heatWas = heat.copyOf()
        /** The prayer stands still because whoever prays does not. */
        var stirred = false
        var cower = 0f
        var cowerWas = 0f
        val glyphs: List<FormattedCharSequence> by lazy { letters(told) }
    }

    private val shown = LinkedHashMap<Int, Shown>()
    private var hush = 1f

    fun accept(payload: RitePayload) {
        when (payload) {
            is Frame -> {
                val rite = shown.getOrPut(payload.id) { Shown(payload) }
                if (payload.stage != rite.told.stage) {
                    rite.staged = 0
                    rite.progress = payload.progress
                    rite.progressWas = payload.progress
                }
                rite.stirred = payload.stage == Stage.PRAYER && rite.told.stage == Stage.PRAYER && payload.progress <= rite.told.progress
                rite.told = payload
                rite.silent = 0
                if (payload.stage != Stage.WALL && rite.closed < 0) rite.closed = 0
            }
            is RitePayload.Gone -> shown[payload.id]?.let { if (it.gone < 0) { it.gone = 0; it.torn = payload.torn } }
            is RitePayload.Mirror -> RiteSights.accept(payload)
            is RitePayload.LastSight -> LastSights.accept(payload)
            is RitePayload.Guest -> RiteSights.accept(payload)
            is RitePayload.Charm -> RiteSights.accept(payload)
        }
    }

    fun clear() {
        shown.clear()
        if (hush < 1f) { hush = 1f; mute() }
        RiteSights.clear()
        LastSights.clear()
    }

    fun tick() {
        RiteSights.tick()
        LastSights.tick()
        shown.values.removeAll { rite ->
            rite.age++
            rite.staged++
            if (rite.closed >= 0) rite.closed++
            // Walked away from, or the server went: what nobody speaks of any more comes down by itself.
            if (++rite.silent > 60 && rite.gone < 0) rite.gone = 0
            rite.sweptWas = rite.swept
            rite.swept += (rite.told.swept - rite.swept) * 0.5f
            rite.progressWas = rite.progress
            rite.progress += (rite.told.progress - rite.progress) * 0.5f
            rite.cowerWas = rite.cower
            rite.cower += ((if (rite.stirred) 1f else 0f) - rite.cower) * 0.3f
            rite.heatWas = rite.heat.copyOf()
            for ((i, flame) in rite.told.flames.withIndex()) if (i < rite.heat.size) rite.heat[i] += ((if (flame.lit) 1f else 0f) - rite.heat[i]) * 0.3f
            if (rite.gone >= 0) rite.gone++
            rite.gone > FALL
        }
        listen()
    }

    /** Behind the wall the world is hushed: what is outside is heard as through water. */
    private fun listen() {
        val me = Minecraft.getInstance().player
        val inside = me != null && shown.values.any { it.gone < 0 && it.closed >= 0 && it.told.radius > 0f && me.position().distanceTo(it.told.at) < it.told.radius }
        val goal = if (inside || Crimes.isLed) HUSHED else 1f
        if (abs(goal - hush) < 0.01f) return
        hush = Mth.approach(hush, goal, 0.06f)
        mute()
    }

    private fun mute() = OUTSIDE.forEach { Minecraft.getInstance().soundManager.updateCategoryVolume(it, hush) }

    fun submit(context: LevelRenderContext) {
        val partial = Minecraft.getInstance().deltaTracker.getGameTimeDeltaPartialTick(false)
        // Through the eyes of the dead there was no rite here yet.
        if (!LastSights.isShown) for (rite in shown.values) {
            flames(context, rite, partial)
            offering(context, rite, partial)
            answer(context, rite, partial)
            words(context, rite, partial)
            if (rite.told.radius > 0f) wall(context, rite, partial)
            if (rite.gone < 0 && leads(rite)) shallows(context, rite, partial)
        }
        RiteSights.submit(context)
        LastSights.submit(context)
    }

    // ── The wall ────────────────────────────────────────────────────────────

    private fun wall(context: LevelRenderContext, rite: Shown, partial: Float) {
        val told = rite.told
        val swept = Mth.lerp(partial, rite.sweptWas, rite.swept)
        val falling = if (rite.gone < 0) 0f else ((rite.gone + partial) / FALL).coerceIn(0f, 1f)
        val closed = if (rite.closed < 0) -1f else rite.closed + partial
        // As it closes a light runs up it to the crown, once.
        val run = if (closed < 0) -1f else closed / 14f
        val aside = told.stage == Stage.ASIDE
        val colour = if (aside) ARGB.linearLerp(0.6f, told.color or OPAQUE, 0xFFB9BCC6.toInt()) else told.color
        val drift = if (aside) 0 else ((rite.age + partial) * 0.22f).toInt()
        // Whoever stands within must see through it: it is thinner from there.
        val within = Minecraft.getInstance().gameRenderer.mainCamera().position().distanceTo(told.at) < told.radius + 0.4
        val body = if (within) 0.55f else 0.85f
        film(context, told.at, told.radius, colour, drift, if (rite.torn) falling else 0f, told.from) { turn, up ->
            val way = if (swept < 0) TAU - turn else turn
            // Once closed the last strip still has to climb, or a slit stays where the blade began.
            val behind = abs(swept) - way + if (closed < 0) 0f else 0.02f + closed / 20f
            // The film climbs behind the blade: at the blade it is only a hem.
            val grown = if (closed > 20) 1f else smooth(behind / 0.9f) * 1.15f
            if (behind <= 0f || up > grown) return@film 0f
            val hem = if (closed < 0) (1 - behind / 0.16f).coerceIn(0f, 1f) else 0f
            val edge = if (grown < 1f) (1 - (grown - up) / 0.14f).coerceIn(0f, 1f) * 0.6f else 0f
            val flash = if (run in 0f..1.3f) (1 - abs(run - up) / 0.16f).coerceIn(0f, 1f) else 0f
            val fall = if (rite.torn) 1 - falling else smooth(1.5f - falling * 1.5f - up * 0.5f)
            val lowered = if (!rite.torn && falling > 0f && up > 1 - falling) 0f else fall
            ((0.16f + 0.62f * (1 - up) * (1 - up)) * body + hem * 0.7f + edge * 0.5f + flash * 0.6f) * lowered
        }
    }

    /**
     * A dome of film, a texel to a pixel of a block at [radius] 4. [alpha] of a point: its turn from the first look (radians)
     * and its height, 0 at the ground → 1 at the crown. [burst] 0 → 1: it goes to pieces.
     */
    internal fun film(context: LevelRenderContext, at: Vec3, radius: Float, colour: Int, drift: Int, burst: Float, from: Float = 0f, alpha: (Float, Float) -> Float) {
        val points = ArrayList<FloatArray>()
        val random = RandomSource.create(77)
        for (col in 0 until COLS) for (row in -1 until ROWS) {
            val (t0, t1) = col * TAU / COLS to (col + 1) * TAU / COLS
            val (e0, e1) = row / ROWS.toFloat() to (row + 1) / ROWS.toFloat()
            val a = floatArrayOf(alpha(t0, e0.coerceAtLeast(0f)), alpha(t1, e0.coerceAtLeast(0f)), alpha(t1, e1), alpha(t0, e1))
            val (ox, oy, spin) = Triple(random.nextFloat(), random.nextFloat(), random.nextFloat())
            if (a.all { it <= 0.004f }) continue
            val u = (col % 8) / 8f
            val v = -((row + 1) * 8 + drift) / 64f
            fun point(t: Float, e: Float): Vector3f {
                val yaw = from + t
                val lift = e.coerceAtLeast(0f) * PI.toFloat() / 2
                val p = Vector3f(-sin(yaw) * cos(lift) * radius, if (e < 0) -0.7f else sin(lift) * radius, cos(yaw) * cos(lift) * radius)
                if (burst > 0f) p.mul(1 + burst * (0.15f + ox * 0.5f)).add(0f, burst * (0.5f * oy) - burst * burst * (1f + 1.6f * spin), 0f)
                return p
            }
            val p = arrayOf(point(t0, e0), point(t1, e0), point(t1, e1), point(t0, e1))
            if (burst > 0f) {
                // Every scrap shrinks about its own middle.
                val middle = Vector3f(p[0]).add(p[1]).add(p[2]).add(p[3]).mul(0.25f)
                p.forEach { it.sub(middle).mul(1 - burst * 0.7f).add(middle) }
            }
            val uv = floatArrayOf(u, v, u + 0.125f, v, u + 0.125f, v - 0.125f, u, v - 0.125f)
            for (k in 0..3) points += floatArrayOf(p[k].x, p[k].y, p[k].z, uv[k * 2], uv[k * 2 + 1], a[k])
        }
        skin(context, at, colour, points)
    }

    /** Quads of film about [at]: place, texture and alpha of every corner. */
    private fun skin(context: LevelRenderContext, at: Vec3, colour: Int, points: List<FloatArray>) {
        if (points.isEmpty()) return
        val camera = context.levelState().cameraRenderState.pos
        val poses = context.poseStack()
        poses.pushPose()
        poses.translate(at.x - camera.x, at.y - camera.y, at.z - camera.z)
        context.submitNodeCollector().submitCustomGeometry(poses, RenderTypes.entityTranslucent(FILM)) { pose, buffer ->
            val q = Vector3f()
            for (p in points) {
                pose.pose().transformPosition(p[0], p[1], p[2], q)
                buffer.addVertex(q.x, q.y, q.z, ARGB.color((p[5].coerceIn(0f, 1f) * 255).toInt(), colour), p[3], p[4], OverlayTexture.NO_OVERLAY, LightCoordsUtil.FULL_BRIGHT, 0f, 1f, 0f)
            }
        }
        poses.popPose()
    }

    private fun leads(rite: Shown): Boolean = Minecraft.getInstance().player?.id == rite.told.caster

    /**
     * Where the wall is still to be drawn, for whoever draws it: its film lies low along the ground, and a wave runs in it the
     * way the blade is to go; before the first step, both ways from it.
     */
    private fun shallows(context: LevelRenderContext, rite: Shown, partial: Float) {
        val told = rite.told
        if (told.stage != Stage.WALL) return
        val time = rite.age + partial
        val swept = Mth.lerp(partial, rite.sweptWas, rite.swept)
        film(context, told.at, told.radius, told.color, (time * 0.22f).toInt(), 0f, told.from) { turn, up ->
            // How far ahead of the blade it is, whichever way that goes.
            val ahead = if (abs(swept) < 0.12f) minOf(turn, TAU - turn) else (if (swept < 0) TAU - turn else turn) - abs(swept)
            if (ahead < 0f) return@film 0f
            val here = smooth((time - ahead * 5f) / 8f)
            val wave = smooth(1 - abs(Mth.positiveModulo(ahead - time * 0.13f + 1f, 2.1f) - 1f) / 0.7f)
            // Ankle deep, and the crest of the wave to the knee.
            here * (0.22f + 0.78f * wave) * (1 - up / (0.09f + 0.13f * wave)).coerceIn(0f, 1f)
        }
    }

    // ── The flames ──────────────────────────────────────────────────────────

    private fun flames(context: LevelRenderContext, rite: Shown, partial: Float) {
        val told = rite.told
        val time = rite.age + partial
        val cower = Mth.lerp(partial, rite.cowerWas, rite.cower)
        val leads = leads(rite)
        /** The candle whose turn it is. */
        val next = when (told.stage) {
            Stage.CANDLES -> told.flames.indexOfFirst { !it.lit }
            Stage.FAREWELL -> told.flames.indexOfLast { it.lit }
            else -> -1
        }
        val pull = when (told.stage) {
            Stage.PRAYER -> smooth(Mth.lerp(partial, rite.progressWas, rite.progress) * 3f) * (1 - cower)
            Stage.ANSWER -> 1 - smooth((rite.staged + partial) / 20f)
            else -> 0f
        }
        for ((i, flame) in told.flames.withIndex()) {
            val lit = Mth.lerp(partial, rite.heatWas.getOrElse(i) { 0f }, rite.heat.getOrElse(i) { 0f }) * if (rite.gone >= 0) (1 - rite.gone / 8f).coerceAtLeast(0f) else 1f
            val mesh = Mesh()
            val calls = leads && i == next && rite.gone < 0
            if (calls && told.stage == Stage.CANDLES) beckon(mesh, time, flame.color, smooth((rite.staged + partial) / 10f) * (1 - flame.heat))
            if (flame.lit || lit > 0.05f) {
                // Being looked out, it sinks to the wick; cowering, it shivers there.
                val sinks = if (told.stage == Stage.FAREWELL) 1 - flame.heat * 0.75f else 1 - cower * (0.62f + 0.13f * sin(time * 2.3f + i * 2))
                if (calls) {
                    // It reaches for whoever has to take leave of it, and falls back, and again.
                    val reach = smooth(0.5f + 0.5f * sin(time * 0.16f)) * smooth((rite.staged + partial) / 14f) * (1 - flame.heat)
                    val to = context.levelState().cameraRenderState.pos.subtract(flame.at).normalize()
                    burn(mesh, time + i * 17, lit * sinks * (1 + 0.35f * reach), flame.color, Vector3f(to.x.toFloat(), 0.25f, to.z.toFloat()).mul(0.5f * reach), 0.5f * reach)
                } else {
                    val lean = told.altar.add(0.0, 0.9, 0.0).subtract(flame.at)
                    burn(mesh, time + i * 17, lit * sinks, flame.color, Vector3f(lean.x.toFloat(), lean.y.toFloat(), lean.z.toFloat()).mul(pull * 0.62f), pull)
                }
            } else if (flame.heat > 0f) {
                // Spirituality rubbed into the wick: a grain of its colour that swells till it catches.
                val glow = flame.heat
                mesh.speck(0f, -0.02f, 0f, 0.03f + 0.05f * glow, ARGB.linearLerp(glow * 0.5f, flame.color or OPAQUE, -1) and 0xFFFFFF, glow = true)
                for (k in 0 until 4) {
                    val t = ((time * 0.06f + k * 0.25f) % 1f)
                    val turn = k * 1.7f + time * 0.12f
                    mesh.speck(cos(turn) * 0.16f * (1 - t), 0.16f * (1 - t) - 0.02f, sin(turn) * 0.16f * (1 - t), 0.022f * glow, flame.color, glow = true)
                }
            }
            put(context, mesh, flame.at)
        }
    }

    /** The wick that waits: it smoulders and breathes, and sparks of its colour go up from it one after another. */
    private fun beckon(mesh: Mesh, time: Float, colour: Int, here: Float) {
        if (here <= 0.02f) return
        val pale = ARGB.linearLerp(0.45f, colour or OPAQUE, -1) and 0xFFFFFF
        mesh.speck(0f, -0.02f, 0f, (0.085f + 0.035f * sin(time * 0.25f)) * here, pale, glow = true)
        for (k in 0 until SPARKS) {
            val t = Mth.positiveModulo(time * 0.022f + k / SPARKS.toFloat(), 1f)
            val turn = time * 0.05f + k * 2.4f
            mesh.speck(cos(turn) * 0.07f * t, 0.04f + 0.62f * t, sin(turn) * 0.07f * t, 0.085f * sin(t * PI.toFloat()) * here, if (k % 2 == 0) pale else colour, glow = true)
        }
    }

    /** A flame of whole pixels, pale at the wick and its own colour above; [lean] draws its tip out towards the offering. */
    private fun burn(mesh: Mesh, time: Float, size: Float, colour: Int, lean: Vector3f, pull: Float) {
        val rows = 11 + (pull * 16).toInt()
        // A black flame has no light in its heart either, only a bruise.
        val core = if (ARGB.red(colour) + ARGB.green(colour) + ARGB.blue(colour) < 120) 0xFF5A2E86.toInt() else 0xFFFFFBEA.toInt()
        for (k in 0 until rows) {
            val h = k / (rows - 1f)
            val wide = WIDTHS[(h * (WIDTHS.size - 1)).toInt()] / 32f * size
            if (wide < 0.008f) continue
            val sway = h * h * 0.035f
            val x = sin(time * 0.31f + h * 3f) * sway + lean.x * h * h
            val z = cos(time * 0.27f + h * 2.4f) * sway + lean.z * h * h
            val y = h * 0.33f * size * (1 + 0.12f * sin(time * 0.5f)) + lean.y * h * h
            val rgb = ARGB.linearLerp(((0.45f - h) * 1.7f).coerceIn(0f, 0.72f), colour or OPAQUE, core) and 0xFFFFFF
            mesh.speck(x, y - 0.03f, z, wide, rgb, glow = true)
        }
    }

    // ── The offering ────────────────────────────────────────────────────────

    private fun offering(context: LevelRenderContext, rite: Shown, partial: Float) {
        val told = rite.told
        if (told.offering.isEmpty() || told.stage != Stage.PRAYER) return
        val p = Mth.lerp(partial, rite.progressWas, rite.progress)
        val time = rite.age + partial
        val camera = context.levelState().cameraRenderState.pos
        val poses = context.poseStack()
        val embers = Mesh()
        val tone = told.flames.firstOrNull()?.color ?: told.color
        for ((i, stack) in told.offering.withIndex()) {
            val thing = Dismantle.item(stack) ?: continue
            val round = if (told.offering.size == 1) 0f else 0.34f
            val turn = i * TAU / told.offering.size + time * 0.05f
            val at = told.altar.add((cos(turn) * round).toDouble(), 0.25 + 0.95 * smooth(p * 1.4f), (sin(turn) * round).toDouble())
            val left = 1 - smooth((p - 0.35f) / 0.6f)
            if (left > 0.01f) {
                poses.pushPose()
                poses.translate(at.x - camera.x, at.y - camera.y, at.z - camera.z)
                poses.mulPose(Axis.YP.rotation(time * 0.07f + i))
                poses.scale(0.5f, 0.5f, 0.5f)
                // It whitens before it goes, and goes in chips from the edge.
                Dismantle.whole(poses, context.submitNodeCollector(), thing, LightCoordsUtil.FULL_BRIGHT, smooth((p - 0.2f) / 0.5f) * 0.7f, alpha = left) { RenderTypes.entityCutoutDissolve(it, Casts.SHARDS) }
                poses.popPose()
            }
            val r = RandomSource.create(i * 31L + 5)
            for (k in 0 until 22) {
                val (start, a, far) = Triple(r.nextFloat() * 0.7f + 0.2f, r.nextFloat() * TAU, 0.05f + r.nextFloat() * 0.3f)
                val t = (p - start) / 0.28f
                val size = (1 + r.nextInt(2)) / 32f
                if (t !in 0f..1f) continue
                val out = far + t * 0.12f
                embers.speck(
                    (at.x - told.altar.x).toFloat() + cos(a + t * 2) * out, (at.y - told.altar.y).toFloat() + t * 1.7f, (at.z - told.altar.z).toFloat() + sin(a + t * 2) * out,
                    size * (1 - t * 0.6f), if (k % 3 == 0) 0xFFF4D8 else tone, glow = true,
                )
            }
        }
        put(context, embers, told.altar)
    }

    private fun put(context: LevelRenderContext, mesh: Mesh, at: Vec3) {
        if (mesh.isEmpty) return
        val camera = context.levelState().cameraRenderState.pos
        val poses = context.poseStack()
        poses.pushPose()
        poses.translate(at.x - camera.x, at.y - camera.y, at.z - camera.z)
        mesh.submit(poses, context.submitNodeCollector(), RenderTypes.entityCutout(WHITE), LightCoordsUtil.FULL_BRIGHT)
        poses.popPose()
    }

    // ── The words ───────────────────────────────────────────────────────────

    /** Whoever leads the rite and whoever reads everything see words; the rest see that something is written. */
    private fun letters(told: Frame): List<FormattedCharSequence> {
        val plain = told.caster == Minecraft.getInstance().player?.id || ClientAbilityState.roster?.pathwayId == "WhiteTower"
        return told.words.string.map { c ->
            if (plain || !c.isLetter()) Component.literal(c.toString()).visualOrderText
            else Component.literal(('a' + c.code % 26).toString()).withStyle(Style.EMPTY.withFont(GLYPHS)).visualOrderText
        }
    }

    private fun words(context: LevelRenderContext, rite: Shown, partial: Float) {
        val told = rite.told
        val ending = if (told.stage == Stage.ANSWER) (rite.staged + partial) / 24f else 0f
        if (told.stage != Stage.PRAYER && (told.stage != Stage.ANSWER || ending >= 1f) || rite.gone >= 0) return
        val font = Minecraft.getInstance().font
        // A pack lays its own dusk over letters: there they are paler and have a shadow to stand out by.
        val plain = ShaderPacks.inUse
        val said = if (told.stage == Stage.PRAYER) Mth.lerp(partial, rite.progressWas, rite.progress) * rite.glyphs.size else rite.glyphs.size.toFloat()
        val camera = context.levelState().cameraRenderState.pos
        val poses = context.poseStack()
        val radius = told.radius * 0.86f
        val heart = told.altar.subtract(told.at)
        // The line is written before the eyes of whoever prays and goes off to the left round the wall.
        val here = atan2(-heart.x, heart.z).toFloat() + 0.55f
        val colour = ARGB.linearLerp(if (plain) 0.85f else 0.55f, told.color or OPAQUE, -1)
        var along = 0f
        for (i in (said.toInt().coerceAtMost(rite.glyphs.size) - 1) downTo 0) {
            val wide = (font.width(rite.glyphs[i]) + 0.6f) * LETTER / radius
            along += wide
            if (along > TAU * 0.93f) break
            val fresh = ((said - i) / 3f).coerceIn(0f, 1f)
            val alpha = fresh * (1 - along / TAU) * (1 - ending).coerceIn(0f, 1f)
            if (alpha < 0.11f) continue
            val yaw = here - along + wide / 2
            val up = 1.72 + 0.06 * sin(along * 5 + (rite.age + partial) * 0.06f) + ending * 0.8
            poses.pushPose()
            poses.translate(told.at.x - sin(yaw) * radius - camera.x, told.at.y + up - camera.y, told.at.z + cos(yaw) * radius - camera.z)
            poses.mulPose(Axis.YP.rotation(PI.toFloat() - yaw))
            // From outside it would be read backwards, and it is not meant for those outside.
            poses.scale(LETTER, -LETTER, LETTER)
            context.submitNodeCollector().submitText(poses, -font.width(rite.glyphs[i]) / 2f, -4f, rite.glyphs[i], plain, Font.DisplayMode.POLYGON_OFFSET, LightCoordsUtil.FULL_BRIGHT, ARGB.color((alpha * 255).toInt(), colour), 0, 0)
            poses.popPose()
        }
    }

    // ── Who answers ─────────────────────────────────────────────────────────

    private fun answer(context: LevelRenderContext, rite: Shown, partial: Float) {
        val told = rite.told
        if (told.stage != Stage.ANSWER) return
        val time = rite.staged + partial
        val here = smooth(time / 12f) * (1 - smooth((Mth.lerp(partial, rite.progressWas, rite.progress) - 0.72f) / 0.28f))
        if (here <= 0.01f) return
        val r = RandomSource.create(told.id.toLong())
        val mesh = Mesh()
        when (told.domain) {
            // The dome fills with night from the crown down, and there are stars in it.
            RiteDomain.NIGHT -> {
                film(context, told.at, told.radius * 0.96f, 0x0A0714, 0, 0f) { _, up -> ((here * 1.6f - (1 - up)) / 0.6f).coerceIn(0f, 1f) * 0.9f }
                for (k in 0 until 70) {
                    val (yaw, lift, size) = Triple(r.nextFloat() * TAU, 0.25f + r.nextFloat() * 1.2f, 0.03f + r.nextInt(2) * 0.02f)
                    val twinkle = 0.6f + 0.4f * sin(time * 0.2f + k)
                    if (here > 1 - lift / 1.6f) mesh.speck(-sin(yaw) * cos(lift) * told.radius * 0.9f, sin(lift) * told.radius * 0.9f, cos(yaw) * cos(lift) * told.radius * 0.9f, size * twinkle, if (k % 5 == 0) 0xE0A8C8 else 0xDDE2FF, glow = true)
                }
                put(context, mesh, told.at)
            }
            // A shaft of noon falls on the altar, and dust stands in it.
            RiteDomain.SUN -> {
                shaft(context, told.altar, 0xFFE08A, here, time, crown(told))
                for (k in 0 until 34) {
                    val (a, far, start) = Triple(r.nextFloat() * TAU, r.nextFloat() * 0.7f, r.nextFloat())
                    val t = (start + time * 0.012f) % 1f
                    mesh.speck(cos(a + time * 0.02f) * far, crown(told) * (1 - t), sin(a + time * 0.02f) * far, 0.035f * here * sin(t * 3.14f), 0xFFF2C0, glow = true)
                }
                put(context, mesh, told.altar)
            }
            // It rains under the dome, slantwise, as at sea.
            RiteDomain.STORM -> {
                film(context, told.at, told.radius * 0.96f, 0x16283C, (time * 0.8f).toInt(), 0f) { _, up -> here * 0.55f * up }
                for (k in 0 until 150) {
                    val (a, far, start) = Triple(r.nextFloat() * TAU, kotlin.math.sqrt(r.nextFloat()) * told.radius * 0.88f, r.nextFloat())
                    val t = (start + time * 0.075f) % 1f
                    val (x, z) = cos(a) * far to sin(a) * far
                    val top = kotlin.math.sqrt(told.radius * told.radius * 0.8f - far * far * 0.9f)
                    if (k >= 150 * here) break
                    val y = top * (1 - t)
                    if (t > 0.93f) mesh.box(x - 0.06f, 0.01f, z - 0.06f, x + 0.06f, 0.03f, z + 0.06f, 16f, 0x9CC8EE)
                    else mesh.box(x - 0.012f, y, z - 0.012f, x + 0.012f, y + 0.3f, z + 0.012f, 16f, if (k % 4 == 0) 0xBFE0FF else 0x5C93C8)
                }
                put(context, mesh, told.at)
            }
            // Letters leave the floor and go up in a turning column, as pages do that are leafed too fast.
            RiteDomain.KNOWLEDGE -> letters(context, told, here, time, r)
            // Gray mist comes up to the knees and turns about the altar.
            RiteDomain.MYSTERY -> mist(context, told, here, time, r)
            // Nobody but oneself: the light of one's own candle spreads over the ground from it.
            null -> {
                val from = told.flames.last().at
                val ring = smooth(time / 26f) * told.radius
                for (k in 0 until 60) {
                    val a = k * TAU / 60 + (k % 2) * 0.03f
                    val far = ring * (0.82f + r.nextFloat() * 0.18f)
                    val p = Vec3(from.x + cos(a) * far, told.at.y + 0.05 + r.nextFloat() * 0.12 + 0.35 * sin((ring / told.radius) * 3.14f), from.z + sin(a) * far)
                    if (p.distanceTo(told.at) > told.radius * 0.97) continue
                    mesh.speck((p.x - from.x).toFloat(), (p.y - from.y).toFloat(), (p.z - from.z).toFloat(), 0.05f * (1 - time / 50f).coerceAtLeast(0f), if (k % 3 == 0) 0xFFF6E0 else told.color, glow = true)
                }
                put(context, mesh, from)
            }
        }
    }

    /** How high the wall is over the altar: what stands there must not come out through it. */
    private fun crown(told: Frame): Float {
        val off = told.altar.subtract(told.at)
        return kotlin.math.sqrt((told.radius * told.radius - off.x * off.x - off.z * off.z).coerceAtLeast(1.0)).toFloat() * 0.98f
    }

    /** A round shaft of light, thick at the crown and thin by the ground; it comes down like water let out. */
    private fun shaft(context: LevelRenderContext, at: Vec3, colour: Int, here: Float, time: Float, tall: Float) {
        val points = ArrayList<FloatArray>()
        val low = tall * (1 - smooth(time / 12f))
        for ((wide, alpha) in listOf(0.34f to 0.55f, 0.62f to 0.32f)) for (k in 0 until 16) for (row in 0 until 5) {
            val (y0, y1) = low + (tall - low) * row / 5 to low + (tall - low) * (row + 1) / 5
            for ((t, y, corner) in listOf(Triple(k, y0, 0), Triple(k + 1, y0, 1), Triple(k + 1, y1, 2), Triple(k, y1, 3))) {
                val turn = t * TAU / 16
                val far = wide * (1.12f - 0.24f * y / tall)
                val u = (k % 8) / 8f + if (corner == 1 || corner == 2) 0.125f else 0f
                points += floatArrayOf(cos(turn) * far, y, sin(turn) * far, u, (time * 0.4f).toInt() / 64f - y / 4, here * alpha * (0.35f + 0.65f * y / tall))
            }
        }
        skin(context, at, colour, points)
    }

    private fun letters(context: LevelRenderContext, told: Frame, here: Float, time: Float, r: RandomSource) {
        val camera = context.levelState().cameraRenderState.pos
        val poses = context.poseStack()
        for (k in 0 until 90) {
            val (start, a, wide) = Triple(r.nextFloat(), r.nextFloat() * TAU, 0.45f + r.nextFloat() * 0.75f)
            val t = (start + time * 0.011f) % 1f
            val turn = a + time * 0.035f + t * 2.4f
            val alpha = here * sin(t * 3.14f)
            val glyph = SIGNS[r.nextInt(SIGNS.size)]
            if (alpha < 0.12f) continue
            poses.pushPose()
            poses.translate(told.altar.x + cos(turn) * wide * (1 - t * 0.45f) - camera.x, told.altar.y + 0.1 + t * (crown(told) - 0.15) - camera.y, told.altar.z + sin(turn) * wide * (1 - t * 0.45f) - camera.z)
            poses.mulPose(Axis.YP.rotation(PI.toFloat() / 2 - turn))
            val s = 0.02f + 0.008f * (k % 3)
            poses.scale(s, -s, s)
            for (side in 0..1) {
                context.submitNodeCollector().submitText(poses, -3f, -4f, glyph, false, Font.DisplayMode.POLYGON_OFFSET, LightCoordsUtil.FULL_BRIGHT, ARGB.color((alpha * 255).toInt(), if (k % 4 == 0) 0xFFF0C8 else 0xE0AE58), 0, 0)
                poses.mulPose(Axis.YP.rotationDegrees(180f))
            }
            poses.popPose()
        }
    }

    private fun mist(context: LevelRenderContext, told: Frame, here: Float, time: Float, r: RandomSource) {
        val camera = context.levelState().cameraRenderState
        val poses = context.poseStack()
        for (k in 0 until 80) {
            val (a, far, size) = Triple(r.nextFloat() * TAU, kotlin.math.sqrt(r.nextFloat()) * told.radius * 0.84f, 0.4f + r.nextFloat() * 0.45f)
            val turn = a + time * 0.012f * (1.4f - far / told.radius)
            val y = 0.3 + r.nextFloat() * r.nextFloat() * 1.1 * here + 0.08 * sin(time * 0.05f + k)
            val at = Vec3(told.at.x + cos(turn) * far, told.at.y + y, told.at.z + sin(turn) * far)
            val away = at.distanceTo(camera.pos)
            val alpha = here * 0.34f * ((away - 0.8) / 1.6).toFloat().coerceIn(0f, 1f)
            poses.pushPose()
            poses.translate(at.x - camera.pos.x, at.y - camera.pos.y, at.z - camera.pos.z)
            poses.mulPose(camera.orientation)
            val s = size * (0.5f + 0.5f * here)
            val mesh = Mesh()
            mesh.quad(Vector3f(-s, -s * 0.7f, 0f), Vector3f(s, -s * 0.7f, 0f), Vector3f(s, s * 0.7f, 0f), Vector3f(-s, s * 0.7f, 0f), floatArrayOf(0f, 1f, 1f, 1f, 1f, 0f, 0f, 0f), if (k % 3 == 0) 0xA79FBE else 0xB4B8C2, Vector3f(0f, 1f, 0f))
            mesh.submit(poses, context.submitNodeCollector(), RenderTypes.entityTranslucent(PUFF), LightCoordsUtil.FULL_BRIGHT, alpha = alpha)
            poses.popPose()
        }
    }

    internal val FILM: Identifier = modId("textures/effect/tower/film.png")
    internal val WHITE: Identifier = modId("textures/effect/tower/white.png")
    private val PUFF: Identifier = modId("textures/effect/fog_puff.png")
    private val GLYPHS = FontDescription.Resource(Identifier.withDefaultNamespace("alt"))
    private val SIGNS: List<FormattedCharSequence> = ('a'..'z').map { Component.literal(it.toString()).withStyle(Style.EMPTY.withFont(GLYPHS)).visualOrderText }
    private val WIDTHS = floatArrayOf(2f, 3f, 4f, 4f, 4f, 3.4f, 3f, 2.4f, 2f, 1.4f, 1f)
    private val OUTSIDE = listOf(SoundSource.AMBIENT, SoundSource.WEATHER, SoundSource.BLOCKS, SoundSource.HOSTILE, SoundSource.NEUTRAL, SoundSource.RECORDS)
    private const val OPAQUE = 0xFF000000.toInt()
    private const val TAU = (PI * 2).toFloat()
    private const val SPARKS = 6
    private const val COLS = 48
    private const val ROWS = 12
    private const val FALL = 26
    private const val HUSHED = 0.22f
    private const val LETTER = 0.021f
}
