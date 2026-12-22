package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Trick
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.fog.FogData
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.core.BlockPos
import net.minecraft.util.LightCoordsUtil
import net.minecraft.util.Mth
import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The Trickmaster's fog (Door, Seq. 8): out of the sleeve, down to the feet and outwards along the ground, and only then
 * up. Seen from outside it is a bank of puffs over a sheet lying on the ground, so nothing is cut by it; from inside it is
 * the game's own fog closed in ([closeIn]). A pack never asks the game for its fog, so there thin shells round the eye add
 * up to the same blindness.
 */
object TrickFog {

    private class Bank(val at: Vec3, val entity: Int, var ticks: Int) {
        var age = 0
        /** The wind that blew it apart, and when. */
        var wind: Vec3? = null
        var sleeve: Vec3 = at.add(0.0, 1.0, 0.0)

        fun thick(t: Float): Float = ease(t / Trick.FOG_RISE) * (1 - ease((t - (ticks - thinning)) / thinning))
        private val thinning: Float get() = if (wind != null) SCATTER_TICKS else Trick.FOG_THIN.toFloat()
    }

    private val banks = mutableListOf<Bank>()

    fun accept(payload: Trick) {
        if (payload.kind == Trick.Kind.FOG) {
            banks += Bank(payload.at, payload.entity, payload.ticks)
            return
        }
        banks.filter { it.wind == null && it.at.distanceToSqr(payload.at) < 0.01 }.forEach {
            it.wind = payload.to
            it.ticks = minOf(it.ticks, it.age + SCATTER_TICKS.toInt())
        }
    }

    fun tick() {
        banks.removeAll { ++it.age >= it.ticks }
    }

    fun clear() = banks.clear()

    private val partial: Float get() = Minecraft.getInstance().deltaTracker.getGameTimeDeltaPartialTick(false)

    /** How deep in a fog [eye] is, 0 to 1. */
    private fun inside(eye: Vec3): Float = banks.maxOfOrNull { bank ->
        val flat = eye.subtract(bank.at).horizontalDistance()
        val reach = ((Trick.FOG_RADIUS + 1 - flat) / 2.5).coerceIn(0.0, 1.0) * ((TALL + 1.5 - (eye.y - bank.at.y)) / 1.5).coerceIn(0.0, 1.0)
        reach.toFloat() * bank.thick(bank.age + partial)
    } ?: 0f

    @JvmStatic
    fun closeIn(data: FogData, eye: Vec3) {
        if (banks.isEmpty()) return
        val inside = inside(eye)
        if (inside <= 0f) return
        val k = Mth.sqrt(inside)
        data.environmentalStart = Mth.lerp(k, data.environmentalStart, 0.2f)
        data.environmentalEnd = Mth.lerp(k, minOf(data.environmentalEnd, 96f), SIGHT)
        data.skyEnd = Mth.lerp(k, minOf(data.skyEnd, 96f), SIGHT)
        data.cloudEnd = Mth.lerp(k, minOf(data.cloudEnd, 96f), SIGHT)
        val day = max(data.color.x, max(data.color.y, data.color.z))
        data.color.lerp(org.joml.Vector4f(day * 0.80f, day * 0.81f, day * 0.84f, 1f), k)
    }

    fun submit(context: LevelRenderContext) {
        if (banks.isEmpty()) return
        val level = Minecraft.getInstance().level ?: return
        val camera = context.levelState().cameraRenderState.pos
        val part = partial
        val inside = inside(camera)
        val dark = level.skyDarken / 11f
        for (bank in banks) {
            val t = bank.age + part
            level.getEntity(bank.entity)?.takeIf { t < Trick.FOG_RISE }?.let { bank.sleeve = Whips.grip(it, part) }
            val light = LightCoordsUtil.getLightCoords(level, BlockPos.containing(bank.at.add(0.0, 1.0, 0.0)))
            // The night's own light is blue enough to make a white thing glow: moonlit fog is the darker for it, unless a lamp is near.
            val night = dark * (1 - LightCoordsUtil.block(light) / 15f)
            val puffs = puffs(bank, t).sortedByDescending { it.at.distanceToSqr(camera) }
            layers(context, light, night) { pose, buffer, ink ->
                for (puff in puffs) if (puff.flat) lay(pose, buffer, camera, puff, ink, 1.0 - inside)
                for (puff in puffs) if (!puff.flat) face(pose, buffer, camera, puff, ink)
            }
        }
        if (ShaderPacks.inUse && inside > 0f) layers(context, LightCoordsUtil.FULL_BRIGHT, dark) { pose, buffer, ink -> shells(pose, buffer, inside, ink) }
    }

    /** How one pass colours the fog: a share of each channel, of the alpha, and the light it stands in. */
    private class Ink(val r: Float, val g: Float, val b: Float, val alpha: Float, val light: Int) {
        fun argb(alpha: Double, tone: Int): Int =
            (alpha * this.alpha * 255).toInt().coerceIn(0, 255) shl 24 or ((tone * r).toInt() shl 16) or ((tone * g).toInt() shl 8) or (tone * b).toInt()
    }

    /**
     * A pack lights a translucent face from the sun and lets the fog shade itself, so white fog comes out as smoke. There
     * it is painted with an emissive one, toned down. By night an emissive face dim enough hides nobody, so an ordinary one
     * takes over: at full light, and blue to undo the warmth a pack gives to lamps.
     */
    private fun layers(context: LevelRenderContext, light: Int, night: Float, draw: (PoseStack.Pose, VertexConsumer, Ink) -> Unit) {
        val out = context.submitNodeCollector()
        if (!ShaderPacks.inUse) {
            val ink = Ink(1 - 0.42f * night, 1 - 0.40f * night, 1 - 0.55f * night, 1f, light)
            out.submitCustomGeometry(context.poseStack(), RenderTypes.entityTranslucent(PUFF)) { pose, buffer -> draw(pose, buffer, ink) }
            return
        }
        if (night > 0.05f) {
            val moonlit = Ink(0.28f, 0.43f, 0.65f, night, LightCoordsUtil.FULL_BRIGHT)
            out.submitCustomGeometry(context.poseStack(), RenderTypes.entityTranslucent(PUFF)) { pose, buffer -> draw(pose, buffer, moonlit) }
        }
        if (night < 0.95f) {
            val sunlit = Ink(0.66f, 0.66f, 0.67f, 1 - night, LightCoordsUtil.FULL_BRIGHT)
            out.submitCustomGeometry(context.poseStack(), RenderTypes.entityTranslucentEmissive(PUFF)) { pose, buffer -> draw(pose, buffer, sunlit) }
        }
    }

    private class Puff(val at: Vec3, val size: Double, val alpha: Double, val tone: Int, val turn: Int, val flat: Boolean)

    private fun puffs(bank: Bank, t: Float): List<Puff> {
        val thick = bank.thick(t).toDouble()
        val blown = bank.wind?.let { wind -> wind.multiply(1.0, 0.25, 1.0).scale(ease(1 - (bank.ticks - t) / SCATTER_TICKS) * 7.0) } ?: Vec3.ZERO
        val list = ArrayList<Puff>(PUFFS + SHEET + STREAM)
        for (i in 0 until PUFFS + SHEET) {
            val flat = i >= PUFFS
            val n = if (flat) i - PUFFS else i
            val r = Trick.FOG_RADIUS * sqrt((n + 0.5) / if (flat) SHEET else PUFFS)
            // The front runs outwards along the ground, and what it has passed swells up behind it.
            val since = ((t - r / Trick.FOG_RADIUS * FRONT_TICKS) / RISE_TICKS).coerceIn(0.0, 1.0).let { it * it * (3 - 2 * it) }
            if (since <= 0.0) continue
            val a = n * 2.39996323 + t * 0.0025 * (if (n % 2 == 0) 1 else -1)
            val roof = TALL * sqrt((1 - (r / (Trick.FOG_RADIUS + 1)).let { it * it }).coerceAtLeast(0.0))
            val h = (n * 0.7548777 % 1.0).let { it * it * (0.4 + 0.6 * it) } * roof * since
            val size = if (flat) 1.9 + 0.8 * (n * 0.37 % 1.0) else (1.4 + 0.7 * (n * 0.37 % 1.0)) * (0.35 + 0.65 * since)
            // Standing puffs keep their soft edge off the ground; the sheet lying there covers the seam.
            val y = if (flat) 0.06 + n * 0.006 else size * 0.72 + h + 0.12 * sin(t * 0.03 + n)
            val drift = blown.scale(0.6 + 0.8 * (n * 0.531 % 1.0))
            val lift = ((y / (TALL + 1.5)).coerceIn(0.0, 1.0))
            val tone = (TONE + (246 - TONE) * lift + 9 * sin(n * 1.7)).toInt().coerceIn(0, 255)
            list += Puff(Vec3(bank.at.x + r * cos(a), bank.at.y + y, bank.at.z + r * sin(a)).add(drift), size, (if (flat) 0.7 else 0.8) * thick.coerceAtLeast(0.0).let { if (bank.wind != null || t > Trick.FOG_RISE) it else since }, tone, n % 4, flat)
        }
        // Out of the sleeve and down: only while it still pours.
        val pour = 1 - ease((t - Trick.FOG_RISE * 0.6f) / (Trick.FOG_RISE * 0.4f))
        if (pour > 0) for (i in 0 until STREAM) {
            val k = (i / STREAM.toDouble() + t * 0.09) % 1.0
            if (t < k * 6) continue
            val foot = bank.at.add((bank.sleeve.x - bank.at.x) * 1.6, 0.25, (bank.sleeve.z - bank.at.z) * 1.6)
            list += Puff(bank.sleeve.lerp(foot, k * k * 0.7 + k * 0.3), 0.14 + 0.5 * k, 0.75 * pour * (0.35 + 0.65 * k), 228, i % 4, false)
        }
        return list
    }

    private fun face(pose: PoseStack.Pose, buffer: VertexConsumer, camera: Vec3, puff: Puff, ink: Ink) {
        val to = puff.at.subtract(camera)
        val near = ((to.length() - 0.5 - puff.size * 0.5) / 2.5).coerceIn(0.0, 1.0)
        if (near <= 0.0) return
        val side = to.cross(UP).let { if (it.lengthSqr() < 1e-6) Vec3(1.0, 0.0, 0.0) else it.normalize() }.scale(puff.size)
        val up = side.cross(to).normalize().scale(puff.size)
        quad(pose, buffer, to, side, up, puff, near, ink)
    }

    /** From inside the sheet is seen edge by edge, and the game's fog hides the ground without it: [shown] takes it away. */
    private fun lay(pose: PoseStack.Pose, buffer: VertexConsumer, camera: Vec3, puff: Puff, ink: Ink, shown: Double) =
        quad(pose, buffer, puff.at.subtract(camera), Vec3(puff.size, 0.0, 0.0), Vec3(0.0, 0.0, -puff.size), puff, shown, ink)

    private fun quad(pose: PoseStack.Pose, buffer: VertexConsumer, to: Vec3, side: Vec3, up: Vec3, puff: Puff, near: Double, ink: Ink) {
        val argb = ink.argb(puff.alpha * near, puff.tone)
        for (k in 0..3) {
            val (a, b) = QUAD[k]
            val c = to.add(side.scale(a * 2.0 - 1)).add(up.scale(1 - b * 2.0))
            val (u, v) = QUAD[(k + puff.turn) % 4]
            buffer.addVertex(pose, c.x.toFloat(), c.y.toFloat(), c.z.toFloat()).setColor(argb)
                .setUv(u.toFloat(), v.toFloat()).setOverlay(OverlayTexture.NO_OVERLAY).setLight(ink.light).setNormal(pose, 0f, 1f, 0f)
        }
    }

    private fun shells(pose: PoseStack.Pose, buffer: VertexConsumer, inside: Float, ink: Ink) {
        val argb = ink.argb((SHELL_ALPHA * inside).toDouble(), 200)
        // Farthest first: they blend in the order they are written.
        for (k in SHELLS - 1 downTo 0) {
            val radius = 1.6 + k * 0.45
            for (i in 0 until 12) for (j in 0 until 20) for ((a, b) in QUAD.reversed()) {
                val t = PI * (i + a) / 12
                val p = PI * 2 * (j + b) / 20
                buffer.addVertex(pose, (radius * sin(t) * cos(p)).toFloat(), (radius * cos(t)).toFloat(), (radius * sin(t) * sin(p)).toFloat())
                    .setColor(argb).setUv(0.5f, 0.5f).setOverlay(OverlayTexture.NO_OVERLAY).setLight(ink.light).setNormal(pose, 0f, 1f, 0f)
            }
        }
    }

    private fun ease(t: Float): Float = t.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

    private val PUFF = modId("textures/effect/fog_puff.png")
    private val UP = Vec3(0.0, 1.0, 0.0)
    private val QUAD = listOf(0 to 0, 0 to 1, 1 to 1, 1 to 0)
    private const val PUFFS = 150
    private const val SHEET = 44
    private const val STREAM = 10
    private const val TALL = 3.6
    private const val TONE = 188
    /** How long the front takes to the rim, and a puff behind it to swell. */
    private const val FRONT_TICKS = 14f
    private const val RISE_TICKS = 14f
    private const val SCATTER_TICKS = 16f
    /** Where the game's own fog closes, in blocks. */
    private const val SIGHT = 4.5f
    private const val SHELLS = 9
    private const val SHELL_ALPHA = 0.34f
}
