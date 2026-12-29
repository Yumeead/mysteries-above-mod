package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.PrimitiveTopology
import com.mojang.blaze3d.pipeline.BlendFunction
import com.mojang.blaze3d.pipeline.ColorTargetState
import com.mojang.blaze3d.pipeline.DepthStencilState
import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.platform.CompareOp
import com.mojang.blaze3d.vertex.DefaultVertexFormat
import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.payload.CommonShape
import me.vangoo.mysteries.net.payload.CommonShape.Aura
import me.vangoo.mysteries.net.payload.VisionaryShape.Mind.Lens
import me.vangoo.mysteries.net.payload.WorldEffectPayload
import me.vangoo.mysteries.pathways.common.soul.Contemplation
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.model.EntityModel
import net.minecraft.client.renderer.BindGroupLayouts
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.entity.LivingEntityRenderer
import net.minecraft.client.renderer.entity.RenderLayerParent
import net.minecraft.client.renderer.entity.layers.RenderLayer
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.client.renderer.rendertype.RenderSetup
import net.minecraft.client.renderer.rendertype.RenderType
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.resources.Identifier
import net.minecraft.sounds.SoundSource
import net.minecraft.util.LightCoordsUtil.FULL_BRIGHT
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.Vec3
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * What the eyes of the spirit see (`pathways/common/soul`).
 *
 * - **The light round a living body** ([Aura]): white and thick on a hale one, thin and dull on a failing one, eaten by a dark
 *   smoulder where something is wrong; the mood tints it close to the body, and in the chest of a Beyonder the core of their
 *   pathway turns. All of it lies behind the body and never on it, save the core. Behind a wall the body itself is light.
 * - **Contemplation**: motes going round the head of whoever sits in it; for themselves the sounds of the world go far away,
 *   and once the sight opens the world dims.
 * - **A soul knocked out of its body** ([CommonShape.Knock]) and drawn back into its place.
 */
object SoulLight {

    /** Everything about a light goes over smoothly: it comes on, ebbs with a wound, darkens where it starts to ache. */
    private class Light(var aura: Aura) {
        var left = 0
        var age = 0
        var there = 0f
        var life = aura.life
        var core = 0f
        val troubles = FloatArray(Aura.Place.entries.size)
        val moods = FloatArray(Aura.Mood.entries.size)

        /** 1: a wall stands between, and the body itself has to be drawn as light. */
        var walled = 0f
    }

    private class Knock(val entity: Int, val away: Vec3) { var age = 0 }

    private val lights = HashMap<Int, Light>()
    private val knocks = ArrayList<Knock>()
    /** How strongly the double now being drawn is a soul: it goes with the state it is drawn from. */
    private var ghost = 0f
    private val GHOST: RenderStateDataKey<Float> = RenderStateDataKey.create { "mysteries_above:soul_ghost" }
    private val LIGHT: RenderStateDataKey<Light> = RenderStateDataKey.create { "mysteries_above:soul_light" }

    /** Somebody heard behind a wall by one who listens there ([Hearsay]). */
    private val HEARD: RenderStateDataKey<Hearsay.Heard> = RenderStateDataKey.create { "mysteries_above:heard" }

    fun accept(payload: CommonShape.Auras) {
        for (aura in payload.bodies) lights.getOrPut(aura.entity) { Light(aura) }.let {
            it.aura = aura
            it.left = payload.ticks
        }
    }

    fun accept(payload: CommonShape.Knock) {
        val yaw = Math.toRadians(payload.yaw.toDouble())
        knocks.removeAll { it.entity == payload.entity }
        knocks += Knock(payload.entity, Vec3(cos(yaw), 0.0, sin(yaw)))
    }

    fun tick() {
        val client = Minecraft.getInstance()
        lights.entries.removeIf { (id, light) ->
            // By the depth of the frame alone a body seen over another's shoulder would be painted onto that shoulder.
            val behind = light.aura.through && client.level?.getEntity(id)?.let { body -> client.player?.let { !it.hasLineOfSight(body) && !shaded(it, body) } } == true
            light.walled = near(light.walled, if (behind) 1f else 0f, APPEAR)
            light.age++
            light.there = near(light.there, if (--light.left > 0) 1f else 0f, APPEAR)
            light.life = near(light.life, light.aura.life, EBB)
            light.core = near(light.core, if (light.aura.core != Aura.NO_CORE) 1f else 0f, EBB)
            for (place in Aura.Place.entries) light.troubles[place.ordinal] = near(light.troubles[place.ordinal], if (place in light.aura.troubles) 1f else 0f, EBB)
            for (mood in Aura.Mood.entries) light.moods[mood.ordinal] = near(light.moods[mood.ordinal], if (mood == light.aura.mood) 1f else 0f, EBB)
            light.left <= 0 && light.there <= 0f
        }
        knocks.removeIf { ++it.age >= CommonShape.Knock.TICKS }
        val stage = client.player?.let { Contemplation.of(it).stage } ?: 0
        if (stage == 3) MindLens.keep(Lens.CONTEMPLATION) else MindLens.release(Lens.CONTEMPLATION)
        hush(if (stage > 0) 1f else 0f)
    }

    /** Whether another lit body stands between: the one behind the wall would be painted onto it. */
    private fun shaded(viewer: Player, body: Entity): Boolean {
        val eye = viewer.eyePosition
        val far = body.distanceToSqr(eye)
        return lights.keys.any { id ->
            val other = viewer.level().getEntity(id) ?: return@any false
            other !== body && other.distanceToSqr(eye) < far && other.boundingBox.inflate(body.bbWidth * 0.5).clip(eye, body.boundingBox.center).isPresent
        }
    }

    fun clear() {
        lights.clear()
        knocks.clear()
        quiet = 0f
        for (source in WORLD) Minecraft.getInstance().soundManager.updateCategoryVolume(source, 1f)
    }

    /** For client game tests: how many bodies stand in their light now. */
    @JvmStatic
    fun seen(): Int = lights.size

    // ── the sounds of the world go far away ─────────────────────────────────

    private var quiet = 0f

    private fun hush(wanted: Float) {
        val now = near(quiet, wanted, if (wanted > quiet) HUSH else RETURN)
        if (now == quiet) return
        quiet = now
        for (source in WORLD) Minecraft.getInstance().soundManager.updateCategoryVolume(source, 1 - HUSHED * now)
    }

    // ── the light round a body ──────────────────────────────────────────────

    @JvmStatic
    fun extract(entity: LivingEntity, state: LivingEntityRenderState) {
        state.setData(LIGHT, lights[entity.id])
        state.setData(GHOST, ghost)
        state.setData(HEARD, Hearsay.heard(entity))
    }

    class Layer<S : LivingEntityRenderState, M : EntityModel<in S>>(private val renderer: LivingEntityRenderer<*, S, M>) :
        @Suppress("UNCHECKED_CAST") RenderLayer<S, M>(renderer as RenderLayerParent<S, M>) {

        override fun submit(pose: PoseStack, collector: SubmitNodeCollector, light: Int, state: S, yRot: Float, xRot: Float) {
            val ghost = state.getData(GHOST) ?: 0f
            val lit = state.getData(LIGHT)
            val heard = state.getData(HEARD)
            if (ShaderPacks.shadowPass || (ghost <= 0f && lit == null && heard == null)) return
            // Any other pale double of a body is drawn from the same state, and has no light of its own.
            if (ghost <= 0f && state.isInvisible && !state.isInvisibleToPlayer) return
            val shape = BodyPaint.silhouette(renderer.getTextureLocation(state)) ?: return
            val at = pose.last().pose().getTranslation(Vector3f())
            val side = Vector3f(at.z, 0f, -at.x).normalize()
            val far = at.length().coerceAtLeast(1f)
            val big = (state.boundingBoxWidth / 0.6f).coerceIn(0.7f, 2.2f)
            val pack = ShaderPacks.inUse

            if (ghost > 0f) {
                // A soul: the figure itself is light, and thins out at the edges.
                collector.order(1).submitModel(parentModel, state, pose, RenderTypes.eyes(shape), FULL_BRIGHT, OverlayTexture.NO_OVERLAY, argbOf(GHOST_COLOR, ghost * if (pack) 0.25f else 0.5f), null, 0, null)
            }

            /** The silhouette over and over, each a little aside, so that it thickens towards the body; [by] blocks nearer the eye or further. */
            fun halo(type: RenderType, order: Int, alpha: Float, color: Int, width: Float, by: Float, rings: Int, turns: Int = TURNS) {
                if (alpha <= 0.01f || width <= 0f) return
                val tint = argbOf(color, alpha)
                fun one(aside: Float, up: Float) {
                    pose.pushPose()
                    pose.last().pose().scaleLocal((1 + by / far).coerceAtLeast(0.2f)).translateLocal(side.x * aside, up, side.z * aside)
                    collector.order(order).submitModel(parentModel, state, pose, type, FULL_BRIGHT, OverlayTexture.NO_OVERLAY, tint, null, 0, null)
                    pose.popPose()
                }
                for (ring in 1..rings) for (i in 0 until turns) {
                    val turn = (i + ring * 0.5f) * 2 * PI.toFloat() / turns
                    // It breathes, and no two sides of it at once.
                    val out = width * ring / rings * (1 + 0.1f * sin(state.ageInTicks * 0.09f + i * 0.8f))
                    one(sin(turn) * out, cos(turn) * out)
                }
            }

            if (ghost > 0f) return halo(RenderTypes.eyes(shape), 1, ghost * if (pack) PACK_ALPHA else ALPHA, GHOST_COLOR, 0.1f * big, 0.05f, 2)
            if (heard != null) {
                // Whoever was heard: pale, with a light edge, and their outline going out from them as the sound does.
                val before = -(state.boundingBoxWidth * 0.8f + 0.3f)
                val t = ((heard.age + state.ageInTicks % 1) / Hearsay.ECHO).coerceIn(0f, 1f)
                val out = (0.05f + 0.4f * (1 - (1 - t) * (1 - t))) * big
                if (pack) {
                    halo(Hearsay.GLOW, 1, heard.there * 0.1f, Hearsay.PALE, 0.02f, before, 1, 4)
                    halo(Hearsay.GLOW, 1, heard.there * (1 - t) * 0.06f, Hearsay.PALE, out, before, 1)
                } else {
                    halo(hidden(shape), 1, heard.there * (1 - t) * 0.07f, Hearsay.PALE, out, before, 1, 12)
                    halo(hidden(shape), 1, heard.there * 0.16f, Hearsay.PALE, 0.045f * big, before, 1)
                    halo(hidden(renderer.getTextureLocation(state)), 2, heard.there * 0.36f, HEARD_TINT, 0.001f, before, 1, 2)
                }
            }
            if (lit == null) return
            val ground = when (lit.aura.kind) { Aura.Kind.LIVING -> LIVING; Aura.Kind.DEAD -> DEAD; Aura.Kind.SPIRIT -> SPIRIT }
            // What has no life left in it to speak of is lit thinly even when it is whole.
            val life = if (lit.aura.kind == Aura.Kind.DEAD) 0.25f + 0.35f * lit.life else lit.life
            val width = (THIN + (THICK - THIN) * life) * big
            val strength = lit.there * (0.4f + 0.6f * life)
            val color = Strands.mix(dull(ground), ground, life)
            val behind = maxOf(BEHIND, state.boundingBoxWidth * 0.8f)
            val open = RenderTypes.eyes(shape)
            halo(open, 1, strength * if (pack) PACK_ALPHA else ALPHA, color, width, behind, RINGS)
            for (mood in Aura.Mood.entries) MOODS[mood]?.let {
                halo(open, 1, lit.moods[mood.ordinal] * lit.there * if (pack) PACK_ALPHA * 1.6f else MOOD_ALPHA, it, MOOD_WIDTH * big, behind, 1)
            }
            if (lit.walled > 0f) {
                // In front of the body, and drawn only where something stands nearer still: so only behind a wall.
                val before = -(state.boundingBoxWidth * 0.8f + 0.3f)
                val much = lit.walled * strength
                // A pack does not draw the material below at all: there the figure is bare light, without its cut-outs, and a pack warms it.
                if (pack) halo(Hearsay.GLOW, 1, much * 0.12f, Strands.mix(color, COLD, 0.6f), 0.03f, before, 1, 4)
                else halo(hidden(shape), 1, much * HIDDEN_ALPHA, color, width * 0.6f, before, 2)
                // Two of them on one spot: the figure itself, solid enough to be told by its outline.
                if (!pack) halo(hidden(shape), 1, much * HIDDEN_ALPHA * 2, color, 0.01f, before, 1, 2)
            }
        }
    }

    // ── what is not the shape of the body: the dark in the light, the core, the motes, the double ──

    fun submit(context: LevelRenderContext) {
        val client = Minecraft.getInstance()
        val level = client.level ?: return
        val partial = client.deltaTracker.getGameTimeDeltaPartialTick(false)
        val camera = context.levelState().cameraRenderState.pos
        val left = Vec3(client.gameRenderer.mainCamera().leftVector())
        val dark = ArrayList<Sprite>()
        val bright = ArrayList<Sprite>()
        val darkHidden = ArrayList<Sprite>()
        val brightHidden = ArrayList<Sprite>()
        for ((id, light) in lights) {
            val body = level.getEntity(id) as? LivingEntity ?: continue
            if (light.there <= 0f) continue
            val age = light.age + partial
            for (place in Aura.Place.entries) {
                val much = light.troubles[place.ordinal] * light.there
                if (much <= 0f) continue
                // On either side of the body, and over the head: under it nobody would see them.
                val size = 0.2f + body.bbWidth.coerceIn(0.4f, 2f) * 0.32f
                val at = spot(body, place, partial)
                val aside = left.scale(body.bbWidth * 0.5 + 0.06)
                for ((i, where) in listOfNotNull(at.add(aside), at.subtract(aside), at.add(0.0, 0.3, 0.0).takeIf { place == Aura.Place.HEAD }).withIndex()) {
                    val swell = size * (1 + 0.12f * sin(age * 0.11f + place.ordinal * 2 + i * 1.7f))
                    fun blot(by: Double) = Sprite(where.add(where.subtract(camera).normalize().scale(by)), swell, swell, frame(BLOT_FRAMES, 1, (age / 7 + place.ordinal + i).toInt() % BLOT_FRAMES, 0), argbOf(BLOT, 0.95f * much))
                    dark += blot(body.bbWidth * 0.5 + 0.15)
                    if (light.walled > 0f) darkHidden += blot(-body.bbWidth * 0.8 - 0.35)
                }
            }
            if (light.core > 0f && light.aura.core != Aura.NO_CORE) {
                val at = spot(body, Aura.Place.CHEST, partial)
                val storm = light.aura.stir == Aura.Stir.STORM
                val size = CORE * (body.bbWidth / 0.6f).coerceIn(0.7f, 2.5f) * (1 + (if (storm) 0.1f else 0.05f) * sin(age * if (storm) 0.5f else 0.12f))
                val core = Sprite(
                    at.add(camera.subtract(at).normalize().scale(body.bbWidth * 0.5 + 0.3)), size, size,
                    frame(CORE_FRAMES, 3, (age / (if (light.aura.stir == Aura.Stir.LAKE) 6 else 2)).toInt() % CORE_FRAMES, light.aura.stir.ordinal),
                    argbOf(lively(light.aura.core), light.core * light.there * if (ShaderPacks.inUse) 0.5f else 1f),
                )
                bright += core
                if (light.walled > 0f) brightHidden += core
            }
        }
        for (player in level.players()) motes(player, partial, camera)?.let(bright::addAll)
        // What burns only adds to a pack's picture: dark has to be a thing there.
        draw(context, camera, if (ShaderPacks.inUse) RenderTypes.entityTranslucent(BLOTS) else RenderTypes.eyes(BLOTS), 2, dark)
        draw(context, camera, RenderTypes.eyes(CORES), 3, bright)
        if (!ShaderPacks.inUse) {
            draw(context, camera, hidden(BLOTS), 2, darkHidden)
            draw(context, camera, hidden(CORES), 3, brightHidden)
        } else draw(context, camera, Hearsay.GLOW, 3, brightHidden.map { Sprite(it.at, it.half * 0.35f, it.high * 0.35f, it.uv, it.argb) })

        for (knock in knocks) {
            val body = level.getEntity(knock.entity) ?: continue
            if (Whips.firstPerson(body)) continue
            val t = (knock.age + partial) / CommonShape.Knock.TICKS
            // Out in a blink, hangs, and is drawn back in faster and faster.
            val out = if (t < OUT) t / OUT else 1 - ((t - OUT) / (1 - OUT)).let { it * it }
            ghost = minOf(1f, t * 8, (1 - t) * 6)
            Echoes.tinted(KNOCK_ALPHA * ghost, GHOST_COLOR) {
                Lashes.double(context, body, body.getPosition(partial).add(knock.away.scale(THROW * out.toDouble())).add(0.0, 0.12 * out, 0.0), partial, camera)
            }
            ghost = 0f
        }
    }

    /** Where in [body] that is: what goes on four legs carries its head before it. */
    private fun spot(body: LivingEntity, place: Aura.Place, partial: Float): Vec3 {
        val upright = body.bbHeight > body.bbWidth * 1.9f
        val (up, ahead) = when (place) {
            Aura.Place.HEAD -> 0.88 to 0.75
            Aura.Place.CHEST -> (if (upright) 0.66 else 0.62) to 0.3
            Aura.Place.BELLY -> 0.48 to -0.15
            Aura.Place.LEGS -> 0.17 to 0.0
        }
        val way = Vec3.directionFromRotation(0f, body.getPreciseBodyRotation(partial))
        return body.getPosition(partial).add(0.0, up * body.bbHeight, 0.0).add(way.scale(if (upright) 0.0 else ahead * body.bbWidth))
    }

    /** A few motes of the pathway's colour going round the head of whoever sits in contemplation, more once the sight is open. */
    private fun motes(player: Player, partial: Float, camera: Vec3): List<Sprite>? {
        val depth = Contemplation.of(player)
        if (depth.stage < 2 || player.isInvisible || Whips.firstPerson(player) || player.distanceToSqr(camera) > FAR * FAR) return null
        val age = player.tickCount + partial
        val head = player.getEyePosition(partial)
        return List(if (depth.stage == 3) 9 else 5) { i ->
            val turn = age * (0.035f + 0.004f * (i % 3)) + i * 2.4f
            val round = 0.42 + 0.1 * sin(age * 0.03f + i * 1.9f)
            val at = head.add(cos(turn) * round, 0.12 + 0.2 * sin(age * 0.05f + i * 1.3f), sin(turn) * round)
            // Each glows up and dies down in its own time, so none is ever switched on.
            val glow = (0.55f + 0.45f * sin(age * 0.08f + i * 2.1f)) * if (ShaderPacks.inUse) 0.6f else 1f
            Sprite(at, MOTE, MOTE, MOTE_UV, argbOf(Strands.mix(lively(depth.color), 0xFFFFFF, if (i % 3 == 0) 0.6f else 0.2f), glow))
        }
    }

    private class Sprite(val at: Vec3, val half: Float, val high: Float, val uv: FloatArray, val argb: Int)

    private fun frame(columns: Int, rows: Int, column: Int, row: Int) =
        floatArrayOf(column.toFloat() / columns, row.toFloat() / rows, (column + 1f) / columns, (row + 1f) / rows)

    private fun draw(context: LevelRenderContext, camera: Vec3, type: RenderType, order: Int, sprites: List<Sprite>) {
        if (sprites.isEmpty()) return
        val view = Minecraft.getInstance().gameRenderer.mainCamera()
        val left = Vec3(view.leftVector())
        val up = Vec3(view.upVector())
        context.submitNodeCollector().order(order).submitCustomGeometry(context.poseStack(), type) { pose, buffer ->
            for (s in sprites) {
                val at = s.at.subtract(camera)
                fun corner(x: Double, y: Double, u: Float, v: Float) = vertex(pose, buffer, at.add(left.scale(-x * s.half)).add(up.scale(y * s.high)), u, v, s.argb)
                corner(-1.0, 1.0, s.uv[0], s.uv[1])
                corner(-1.0, -1.0, s.uv[0], s.uv[3])
                corner(1.0, -1.0, s.uv[2], s.uv[3])
                corner(1.0, 1.0, s.uv[2], s.uv[1])
            }
        }
    }

    private fun vertex(pose: PoseStack.Pose, buffer: VertexConsumer, at: Vec3, u: Float, v: Float, argb: Int) {
        buffer.addVertex(pose, at.x.toFloat(), at.y.toFloat(), at.z.toFloat()).setColor(argb).setUv(u, v)
            .setOverlay(OverlayTexture.NO_OVERLAY).setLight(FULL_BRIGHT).setNormal(pose, 0f, 1f, 0f)
    }

    private fun near(now: Float, wanted: Float, step: Float): Float = if (now < wanted) minOf(now + step, wanted) else maxOf(now - step, wanted)

    private fun dull(color: Int): Int = Strands.mix(color, 0x5A5E6A, 0.6f)

    /** A pathway's colour as light, bright and with the grey taken out of it: a dull one would only dirty the chest. */
    private fun lively(color: Int): Int {
        val parts = intArrayOf(color shr 16 and 255, color shr 8 and 255, color and 255)
        val grey = parts.min() * 6 / 10
        val high = (parts.max() - grey).coerceAtLeast(1)
        return parts.fold(0) { all, part -> all shl 8 or ((part - grey) * LIVELY / high) }
    }

    // ── materials ───────────────────────────────────────────────────────────

    /** Light where something stands before it, and nowhere else; the depth of 26.x is reversed, so nearer is greater. */
    private val HIDDEN_PIPELINE: RenderPipeline = RenderPipeline.builder()
        .withLocation(modId("pipeline/soul_hidden"))
        .withBindGroupLayout(BindGroupLayouts.GLOBALS)
        .withBindGroupLayout(BindGroupLayouts.MATRICES_PROJECTION)
        .withBindGroupLayout(BindGroupLayouts.FOG)
        .withBindGroupLayout(BindGroupLayouts.SAMPLER0)
        .withVertexShader("core/entity")
        .withFragmentShader("core/entity")
        .withShaderDefine("EMISSIVE")
        .withShaderDefine("NO_OVERLAY")
        .withShaderDefine("NO_CARDINAL_LIGHTING")
        .withVertexBinding(0, DefaultVertexFormat.ENTITY)
        .withPrimitiveTopology(PrimitiveTopology.QUADS)
        .withDepthStencilState(DepthStencilState(CompareOp.LESS_THAN, false))
        .withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT))
        .build()

    private val hidden = HashMap<Identifier, RenderType>()

    private fun hidden(texture: Identifier): RenderType = hidden.getOrPut(texture) {
        RenderType.create("mysteries_above_soul_hidden", RenderSetup.builder(HIDDEN_PIPELINE).withTexture("Sampler0", texture).createRenderSetup())
    }

    private val CORES = modId("textures/effect/soul/core.png")
    private val BLOTS = modId("textures/effect/soul/blot.png")

    private const val CORE_FRAMES = 8
    private const val BLOT_FRAMES = 4

    /** The solid middle of the first core. */
    private val MOTE_UV = floatArrayOf(7.2f / 128, 7.2f / 48, 8.8f / 128, 8.8f / 48)

    private const val APPEAR = 0.1f
    private const val EBB = 0.05f

    private const val LIVING = 0xFFFFFF
    private const val DEAD = 0xA9D3A0
    private const val SPIRIT = 0xA6CCFF
    private const val BLOT = 0x0B0912
    private const val COLD = 0x8FB8FF
    private const val HEARD_TINT = 0xA9CDD6
    private val MOODS = mapOf(Aura.Mood.CALM to 0x2F6DFF, Aura.Mood.ANGER to 0xFF2A1E, Aura.Mood.FEAR to 0x2A2340)

    /** How far from the body the light reaches, in blocks, on one at death's door and on a hale one. */
    private const val THIN = 0.045f
    private const val THICK = 0.26f
    private const val MOOD_WIDTH = 0.075f
    private const val RINGS = 4
    private const val TURNS = 8
    private const val ALPHA = 0.095f
    private const val MOOD_ALPHA = 0.28f
    private const val HIDDEN_ALPHA = 0.05f
    private const val PACK_ALPHA = 0.055f
    private const val BEHIND = 0.5f

    private const val CORE = 0.36f
    private const val LIVELY = 255
    private const val MOTE = 0.042f
    private const val FAR = 48.0

    private const val OUT = 0.22f
    private const val THROW = 0.85
    private const val KNOCK_ALPHA = 0.45f
    private const val GHOST_COLOR = 0xD6E4FF

    /** Two seconds and a half to go quiet, half of one to come back. */
    private const val HUSH = 0.02f
    private const val RETURN = 0.1f
    private const val HUSHED = 0.75f

    /** Everything that sounds in the world itself: music, menus and voices are left alone. */
    private val WORLD = listOf(SoundSource.RECORDS, SoundSource.WEATHER, SoundSource.BLOCKS, SoundSource.HOSTILE, SoundSource.NEUTRAL, SoundSource.PLAYERS, SoundSource.AMBIENT)
}
