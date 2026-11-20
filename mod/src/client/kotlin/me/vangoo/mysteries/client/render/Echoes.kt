package me.vangoo.mysteries.client.render

import me.vangoo.mysteries.net.payload.WorldEffectPayload
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Mind.Echo
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.world.entity.Entity
import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.sin

/**
 * Echoes: see-through doubles of a body — the same model in the same pose, tinted the pathway's pale blue and faded.
 * What the Visionary sees of a mind laid over the body it belongs to: a head that splits in two under a blow, the
 * body a breath ahead of where it means to go, a hidden body sliding back into its place.
 *
 * The double is vanilla's "invisible to all but the viewer" body ([Lashes.double]); its white at 15 % becomes the
 * echo's own colour while it is submitted ([me.vangoo.mysteries.mixin.client.EchoTintMixin]). The layers (armour,
 * the item in hand) are not drawn on it: an echo is the body, not the kit.
 */
object Echoes {

    private class Shown(val entity: Int, val echo: Echo, val ticks: Int) {
        var age = 0

        /** Where the body was last tick, and how far it goes in one, smoothed: a teleported body has no motion of its own. */
        var last: Vec3? = null
        var step: Vec3 = Vec3.ZERO
    }

    private val shown = mutableListOf<Shown>()

    /** The tint of the double being submitted right now; `null` outside one, so vanilla's own see-through bodies stay. */
    private var current: Int? = null

    @JvmStatic
    fun tint(original: Int): Int = current ?: original

    fun accept(payload: WorldEffectPayload.Mind) {
        val echo = Echo.entries.getOrNull(payload.detail) ?: return
        shown.removeAll { it.entity == payload.to && it.echo == echo }
        shown += Shown(payload.to, echo, payload.ticks)
    }

    fun tick() {
        val level = Minecraft.getInstance().level
        for (echo in shown) {
            val at = level?.getEntity(echo.entity)?.position() ?: continue
            echo.last?.let { echo.step = echo.step.lerp(at.subtract(it), STEP_SMOOTHING) }
            echo.last = at
        }
        shown.removeAll { ++it.age >= it.ticks }
    }

    fun clear() {
        shown.clear()
    }

    fun submit(context: LevelRenderContext) {
        if (shown.isEmpty()) return
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val partial = mc.deltaTracker.getGameTimeDeltaPartialTick(false)
        val camera = context.levelState().cameraRenderState.pos
        for (echo in shown) {
            val body = level.getEntity(echo.entity) ?: continue
            val t = ((echo.age + partial) / echo.ticks).coerceIn(0f, 1f)
            for ((offset, alpha) in doubles(echo, body, t, partial)) {
                if (alpha <= 0.01f) continue
                current = (alpha.coerceIn(0f, 1f) * 255).toInt() shl 24 or PALE
                try {
                    Lashes.double(context, body, body.getPosition(partial).add(offset), partial, camera)
                } finally {
                    current = null
                }
            }
        }
    }

    /** Where each double of [body] stands off it and how strongly it shows, at [t] (0 → 1) of its life. */
    private fun doubles(shown: Shown, body: Entity, t: Float, partial: Float): List<Pair<Vec3, Float>> {
        val swell = sin(t * PI).toFloat()
        return when (shown.echo) {
            // Two doubles part to either side and close again: a head that does not know which of it is real.
            Echo.SPLIT -> {
                val side = sideways(body, partial).scale(SPLIT_REACH * swell)
                listOf(side to SPLIT_ALPHA * swell, side.reverse() to SPLIT_ALPHA * swell)
            }
            // A breath ahead of where it is going: its own motion carried on.
            Echo.LEAD -> listOf(shown.step.scale(LEAD_TICKS.toDouble()) to LEAD_ALPHA * minOf(1f, swell * 3f))
            // Slides in from behind into its own place and becomes it.
            Echo.SETTLE -> {
                val eased = 1 - (1 - t) * (1 - t)
                listOf(body.getViewVector(partial).multiply(1.0, 0.0, 1.0).scale(-SETTLE_REACH * (1 - eased)) to SETTLE_ALPHA * (1 - t))
            }
        }
    }

    private fun sideways(body: Entity, partial: Float): Vec3 {
        val look = body.getViewVector(partial)
        val side = Vec3(-look.z, 0.0, look.x)
        return if (side.lengthSqr() < 1e-6) Vec3(1.0, 0.0, 0.0) else side.normalize()
    }

    /** The pathway's blue, paled towards white: a double is a ghost of the body, not a coat of paint on it. */
    private const val PALE = 0xB4CDF6

    private const val SPLIT_REACH = 0.35
    private const val SPLIT_ALPHA = 0.5f
    private const val LEAD_TICKS = 12
    private const val LEAD_ALPHA = 0.4f
    private const val SETTLE_REACH = 1.4
    private const val SETTLE_ALPHA = 0.6f
    private const val STEP_SMOOTHING = 0.5
}
