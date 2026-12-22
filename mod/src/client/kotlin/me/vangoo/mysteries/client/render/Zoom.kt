package me.vangoo.mysteries.client.render

import me.vangoo.mysteries.net.payload.WorldEffectPayload

/**
 * How far the view is narrowed, as a spyglass narrows it: 2 is twice as close. Read by
 * [me.vangoo.mysteries.mixin.client.ZoomFovMixin]; vanilla eases towards it on its own. The Spectator's Sharp Vision
 * holds it from the server ([WorldEffectPayload.Mind.Kind.ZOOM]) while the stillness lasts (Visionary plan, §6.3).
 */
object Zoom {
    @JvmStatic
    var factor = 1f

    private var left = 0

    fun accept(payload: WorldEffectPayload.Mind) {
        factor = payload.detail.coerceIn(10, 40) / 10f
        left = payload.ticks
    }

    fun tick() {
        if (left > 0 && --left == 0) factor = 1f
    }

    fun clear() {
        factor = 1f
        left = 0
    }
}
