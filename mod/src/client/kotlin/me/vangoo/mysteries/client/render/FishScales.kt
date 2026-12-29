package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.platform.NativeImage
import com.mojang.blaze3d.vertex.PoseStack
import me.vangoo.mysteries.client.render.Waters.Companion.ease
import me.vangoo.mysteries.client.render.arts.chance
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.payload.TyrantShape.Scales
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.model.geom.ModelPart
import net.minecraft.client.model.player.PlayerModel
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.entity.RenderLayerParent
import net.minecraft.client.renderer.entity.layers.RenderLayer
import net.minecraft.client.renderer.entity.state.AvatarRenderState
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.core.BlockPos
import net.minecraft.resources.Identifier
import net.minecraft.util.LightCoordsUtil
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.player.PlayerModelType
import net.minecraft.world.level.Level
import net.minecraft.world.phys.Vec3
import org.joml.Vector3f
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The Sailor's Illusory Scales: small round fish scales that come up out of the skin where a blow lands, run out from it with
 * a gleam, and sink back from the edge to the middle. Cracked, they stand up thick all at once, fly apart, and leave the place
 * bare for a while with a torn rim round it.
 *
 * Painted anew every frame into a skin-shaped texture, for the place is wherever the blow was; every texel knows where on the
 * body it lies. Three times as fine as the skin: at its own grain a scale would be the size of an eye.
 */
object FishScales {

    /** [hit]: the place of the blow in the skin's pixels, x to the body's right, y up from the feet, z forward. */
    private class Patch(val body: Int, val hit: Vector3f, val cracked: Boolean, val slot: Int, val at: Vec3, val seed: Int) {
        var age = 0
        val ticks get() = if (cracked) Scales.BARE else SHOWN
    }

    private class Shard(var at: Vec3, var way: Vec3, val seed: Int) { var age = 0; var was = at }

    private val patches = ArrayList<Patch>()
    private val shards = ArrayList<Shard>()

    fun accept(payload: Scales) {
        val client = Minecraft.getInstance()
        val body = client.level?.getEntity(payload.body) as? LivingEntity ?: return
        // A bare place stays bare: nothing comes up there meanwhile.
        if (!payload.cracked && patches.any { it.body == body.id && it.cracked }) return
        patches.removeIf { it.body == body.id }
        val slot = (0 until SLOTS).firstOrNull { s -> patches.none { it.slot == s } } ?: return
        patches += Patch(body.id, if (body === client.player && client.options.cameraType.isFirstPerson) Vector3f(OWN_ARM) else onSkin(body, payload.at), payload.cracked, slot, payload.at, body.tickCount)
        if (payload.cracked) shatter(body, payload.at)
    }

    /** From the world round a body to the skin of it: blows stop at the body's box, which is wider than the body. */
    private fun onSkin(body: LivingEntity, at: Vec3): Vector3f {
        val turn = Math.toRadians(body.yBodyRot.toDouble())
        val right = (-at.x * cos(turn) - at.z * sin(turn)) * PIXELS
        val ahead = (-at.x * sin(turn) + at.z * cos(turn)) * PIXELS
        val y = (at.y * PIXELS).coerceIn(1.0, 31.0)
        val deep = if (y > 24) 4.0 else 2.0
        // From the side it is the arm that takes it.
        val x = if (abs(right) > 3.6 && abs(right) > abs(ahead) && y in 12.0..24.0) (if (right > 0) 8.0 else -8.0) else right.coerceIn(-4.0, 4.0)
        return Vector3f(x.toFloat(), y.toFloat(), ahead.coerceIn(-deep, deep).toFloat())
    }

    private fun shatter(body: LivingEntity, at: Vec3) {
        val out = Vec3(at.x, 0.0, at.z).let { if (it.lengthSqr() < 1e-4) Vec3(0.0, 0.0, 1.0) else it.normalize() }
        repeat(22) { i ->
            fun r(k: Int) = chance(i, body.tickCount, k) - 0.5
            shards += Shard(body.position().add(at).add(r(1) * 0.7, r(2) * 0.8, r(3) * 0.7), out.scale(0.12 + 0.16 * (r(4) + 0.5)).add(r(5) * 0.22, 0.1 + 0.22 * (r(6) + 0.5), r(7) * 0.22), i)
        }
    }

    fun tick() {
        patches.removeIf { ++it.age >= it.ticks }
        shards.removeIf {
            it.was = it.at
            it.at = it.at.add(it.way)
            it.way = it.way.scale(0.94).add(0.0, -0.045, 0.0)
            // They were never quite there: what falls at the end is water.
            val over = ++it.age > 9 + it.seed % 6
            if (over) Tides.drip(it.at)
            over
        }
    }

    fun clear() {
        patches.clear()
        shards.clear()
    }

    // ── Painting ────────────────────────────────────────────────────────────

    /** Every texel of a player's skin and of its outer layer with its place on the body, six floats each: u, v, x, y, z and which way is down the scale. */
    private class Skin(slim: Boolean) {
        val texels: FloatArray

        init {
            val all = ArrayList<Float>()
            val arm = if (slim) 3 else 4
            fun box(u: Int, v: Int, w: Int, h: Int, d: Int, x0: Float, y0: Float, z0: Float) {
                val (x1, y1, z1) = Triple(x0 + w, y0 + h, z0 + d)
                fun put(fu: Int, fv: Int, fw: Int, fh: Int, at: (Float, Float) -> Vector3f) {
                    for (i in 0 until fw * FINE) for (j in 0 until fh * FINE) {
                        val p = at((i + 0.5f) / FINE, (j + 0.5f) / FINE)
                        all += listOf(((u + fu) * FINE + i).toFloat(), ((v + fv) * FINE + j).toFloat(), p.x, p.y, p.z)
                    }
                }
                put(0, d, d, h) { a, b -> Vector3f(x1, y1 - b, z0 + a) }
                put(d, d, w, h) { a, b -> Vector3f(x1 - a, y1 - b, z1) }
                put(d + w, d, d, h) { a, b -> Vector3f(x0, y1 - b, z1 - a) }
                put(2 * d + w, d, w, h) { a, b -> Vector3f(x0 + a, y1 - b, z0) }
                put(d, 0, w, d) { a, b -> Vector3f(x1 - a, y1, z0 + b) }
                put(d + w, 0, w, d) { a, b -> Vector3f(x1 - a, y0, z1 - b) }
            }
            for ((u, v) in listOf(0 to 0, 32 to 0)) box(u, v, 8, 8, 8, -4f, 24f, -4f)
            for (v in listOf(16, 32)) box(16, v, 8, 12, 4, -4f, 12f, -2f)
            for (v in listOf(16, 32)) box(40, v, arm, 12, 4, 4f, 12f, -2f)
            for (u in listOf(32, 48)) box(u, 48, arm, 12, 4, -4f - arm, 12f, -2f)
            for (v in listOf(16, 32)) box(0, v, 4, 12, 4, 0f, 0f, -2f)
            for (u in listOf(16, 0)) box(u, 48, 4, 12, 4, -4f, 0f, -2f)
            texels = all.toFloatArray()
        }
    }

    private val wide by lazy { Skin(false) }
    private val slim by lazy { Skin(true) }

    private class Sheet(val texture: DynamicTexture, val id: Identifier)

    private val sheets = arrayOfNulls<Sheet>(SLOTS)

    private fun sheet(patch: Patch, model: PlayerModelType, age: Float): Identifier {
        val sheet = sheets[patch.slot] ?: modId("dynamic/fish_scales_${patch.slot}").let { id ->
            Sheet(DynamicTexture({ id.toString() }, NativeImage(SIDE, SIDE, true)), id).also { Minecraft.getInstance().textureManager.register(id, it.texture); sheets[patch.slot] = it }
        }
        val image = sheet.texture.pixels!!
        image.fillRect(0, 0, SIDE, SIDE, 0)
        val texels = (if (model == PlayerModelType.SLIM) slim else wide).texels
        for (i in texels.indices step 5) {
            val (dx, dy, dz) = Triple(texels[i + 2] - patch.hit.x, texels[i + 3] - patch.hit.y, texels[i + 4] - patch.hit.z)
            val far = sqrt(dx * dx + dy * dy + dz * dz)
            if (far > MOST) continue
            val (u, v) = texels[i].toInt() to texels[i + 1].toInt()
            val colour = if (patch.cracked) torn(u, v, far, age) else risen(u, v, far, age)
            if (colour ushr 24 != 0) image.setPixel(u, v, colour)
        }
        sheet.texture.upload()
        return sheet.id
    }

    /** Out from the blow and back to it, whole scales at a time: a scale is up or it is not. */
    private fun risen(u: Int, v: Int, far: Float, age: Float): Int {
        val reach = REACH * ease(((age + 1) / 5).toDouble()) * (1 - ease(((age - 8) / (SHOWN - 8)).toDouble()))
        val s = Scale(u, v)
        if (far + s.odd * 2.4f - 1.2f > reach) return 0
        // The gleam runs ahead of them and off the edge.
        val gleam = (1 - abs(far - age * 1.6f) / 2.4f).coerceAtLeast(0f)
        return s.shade(gleam, 1f)
    }

    private fun torn(u: Int, v: Int, far: Float, age: Float): Int {
        val s = Scale(u, v)
        val ragged = far + s.odd * 3f - 1.5f
        if (age < 3f) return if (ragged > THICK * ease(((age + 1) / 2).toDouble())) 0 else s.shade((1 - age / 3f) * 0.8f + 0.2f, 1f)
        val healing = ease(((age - 22) / (Scales.BARE - 24)).toDouble()).toFloat()
        // The rim goes from without inwards, and skin comes back under it.
        if (ragged > HOLE && ragged < HOLE + (THICK - HOLE) * 0.5f * (1 - healing)) return s.shade(0f, 1f)
        return if (ragged <= HOLE) ((1 - healing) * 105).toInt() shl 24 or RAW else 0
    }

    /** The scale a texel belongs to: rows of them, each row shifted by half, every one round at its lower end and laid over the next. */
    private class Scale(u: Int, private val v: Int) {
        private val row = v / TALL
        private val shifted = u + (row and 1) * (BROAD / 2)
        /** From the middle of its root, where the row above lies over it: the scale is a half circle hung from there. */
        private val from = hypot(shifted % BROAD - (BROAD - 1) / 2f, v % TALL + 0.3f)
        /** The scale's own chance, one for all its texels. */
        val odd = chance(shifted / BROAD, row, 11)

        fun shade(gleam: Float, there: Float): Int {
            // Past its round edge it is the shade between it and its neighbour.
            val rim = from > BROAD / 2f + 0.15f
            val body = if (odd > 0.7f) VIOLET else if (odd > 0.35f) MID else GREEN
            val base = if (rim) EDGE else if (from > BROAD / 2f - 0.75f) LIGHT else if (v % TALL == 0) blend(body, EDGE, 0.45f) else body
            return (there * 255).roundToInt() shl 24 or blend(base, WHITE, (gleam * if (rim) 0.35f else 0.8f).coerceIn(0f, 1f))
        }
    }

    // ── Drawing ─────────────────────────────────────────────────────────────

    class Layer(parent: RenderLayerParent<AvatarRenderState, PlayerModel>) : RenderLayer<AvatarRenderState, PlayerModel>(parent) {
        override fun submit(pose: PoseStack, collector: SubmitNodeCollector, light: Int, state: AvatarRenderState, yRot: Float, xRot: Float) {
            if (state.isInvisible || patches.isEmpty() || ShaderPacks.shadowPass) return
            val patch = patches.find { it.body == state.id } ?: return
            val texture = sheet(patch, state.skin.model(), patch.age + partial())
            collector.order(2).submitModel(parentModel, state, pose, RenderTypes.entityTranslucent(texture), light, OverlayTexture.NO_OVERLAY, -1, null, 0, null)
        }
    }

    /** On one's own bare arm before one's own eyes. */
    @JvmStatic
    fun hand(pose: PoseStack, collector: SubmitNodeCollector, light: Int, arm: ModelPart) {
        val player = Minecraft.getInstance().player ?: return
        val patch = patches.find { it.body == player.id } ?: return
        collector.order(2).submitModelPart(arm, pose, RenderTypes.entityTranslucent(sheet(patch, player.skin.model(), patch.age + partial())), light, OverlayTexture.NO_OVERLAY, null)
    }

    private fun partial() = Minecraft.getInstance().deltaTracker.getGameTimeDeltaPartialTick(false)

    /** One scale by itself, for the pieces that fly. */
    private val single: Identifier by lazy {
        val image = NativeImage(4, 4, true)
        val rows = listOf(".ll.", "lmml", "dmmd", ".dd.")
        for (y in 0..3) for (x in 0..3) when (rows[y][x]) { 'l' -> LIGHT; 'm' -> MID; 'd' -> DARK; else -> null }?.let { image.setPixel(x, y, 0xFF shl 24 or it) }
        modId("dynamic/fish_scale").also { id -> Minecraft.getInstance().textureManager.register(id, DynamicTexture({ id.toString() }, image)) }
    }

    /**
     * On a hide whose texture is not a player's the scales stand by themselves: rows of them laid like tiles over the side of the
     * body that was struck, up and down in the same order as on a skin.
     */
    private fun hide(context: LevelRenderContext, level: Level, body: LivingEntity, patch: Patch) {
        val age = patch.age + partial()
        val reach = 0.5 * (if (body.bbWidth > 1) 1.4 else 1.0) * ease(((age + 1) / 5).toDouble()) * (1 - ease(((age - 8) / (SHOWN - 8)).toDouble()))
        val feet = body.getPosition(partial())
        val turn = atan2(patch.at.z, patch.at.x)
        val round = body.bbWidth * SNUG
        val mesh = Mesh()
        for (row in -5..5) for (k in -6..6) {
            val along = (k + if (row and 1 == 0) 0.0 else 0.5) * TILE
            val odd = chance(k + 20, row + 20, patch.seed)
            if (hypot(along, row * TILE * 0.8) + 0.12 * odd - 0.06 > reach) continue
            val a = turn + along / round
            val out = Vec3(cos(a), 0.0, sin(a))
            val side = Vec3(-out.z, 0.0, out.x).scale(TILE * 0.56)
            // Its root is under the one above, and its round edge stands off a little.
            val root = feet.add(out.scale(round)).add(0.0, patch.at.y + row * TILE * 0.8 + TILE * 0.5, 0.0).subtract(context.levelState().cameraRenderState.pos)
            val edge = root.add(out.scale(0.035)).add(0.0, -TILE * 1.15, 0.0)
            fun corner(at: Vec3, s: Double) = at.add(side.scale(s)).toVector3f()
            mesh.quad(corner(edge, -1.0), corner(edge, 1.0), corner(root, 1.0), corner(root, -1.0), floatArrayOf(0f, 1f, 1f, 1f, 1f, 0f, 0f, 0f), n = Vector3f(0f, 1f, 0f))
        }
        mesh.submit(context.poseStack(), context.submitNodeCollector(), RenderTypes.entityCutout(single), LightCoordsUtil.getLightCoords(level, BlockPos.containing(feet.add(0.0, 1.0, 0.0))))
    }

    fun submit(context: LevelRenderContext) {
        val level = Minecraft.getInstance().level ?: return
        for (patch in patches) if (!patch.cracked) (level.getEntity(patch.body) as? LivingEntity)?.takeIf { it !is Player && !it.isInvisible }?.let { hide(context, level, it, patch) }
        if (shards.isEmpty()) return
        val camera = context.levelState().cameraRenderState.pos
        val mesh = Mesh()
        for (shard in shards) {
            val at = shard.was.lerp(shard.at, partial().toDouble()).subtract(camera).toVector3f()
            if (at.length() < 0.9f) continue
            val t = (shard.age + partial()) * (0.35f + 0.05f * (shard.seed % 5)) + shard.seed
            val a = Vector3f(cos(t), sin(t * 0.7f), sin(t)).normalize()
            val b = Vector3f(-sin(t), 0.6f, cos(t)).cross(a).normalize().mul(SHARD)
            a.mul(SHARD)
            fun corner(p: Float, q: Float) = Vector3f(at).add(a.x * p + b.x * q, a.y * p + b.y * q, a.z * p + b.z * q)
            mesh.quad(corner(-1f, -1f), corner(1f, -1f), corner(1f, 1f), corner(-1f, 1f), floatArrayOf(0f, 1f, 1f, 1f, 1f, 0f, 0f, 0f), n = Vector3f(0f, 1f, 0f))
        }
        mesh.submit(context.poseStack(), context.submitNodeCollector(), RenderTypes.entityCutout(single), LightCoordsUtil.getLightCoords(level, BlockPos.containing(shards.first().at)))
    }

    /** The player's model is drawn a sixteenth smaller than its pixels. */
    private const val PIXELS = 16 / 0.9375
    private const val FINE = 3
    private const val SIDE = 64 * FINE
    private const val SLOTS = 12
    private const val BROAD = 6
    private const val TALL = 3
    private const val SHOWN = 16
    private const val REACH = 8.5f
    private const val THICK = 12f
    private const val HOLE = 5.5f
    private const val MOST = 15f
    private const val SHARD = 0.055f
    /** The outer side of the forearm: what one sees of oneself. */
    private val OWN_ARM = Vector3f(6f, 15f, 2f)

    /** One scale on a hide, in blocks, and how much narrower than its box a body is. */
    private const val TILE = 0.12
    private const val SNUG = 0.43

    private const val EDGE = 0x0F3340
    private const val DARK = 0x1D5C69
    private const val MID = 0x3E9C94
    private const val LIGHT = 0x86D6C2
    private const val GREEN = 0x4BA583
    private const val VIOLET = 0x5F7FB4
    private const val WHITE = 0xF2FFFB
    private const val RAW = 0xC98A80
}
