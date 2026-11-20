package me.vangoo.mysteries.client.render

/**
 * How far the view is narrowed, as a spyglass narrows it: 2 is twice as close. Read by
 * [me.vangoo.mysteries.mixin.client.ZoomFovMixin]; vanilla eases towards it on its own. The Spectator's Sharp Vision
 * sets it (Visionary plan, §6.3).
 */
object Zoom {
    @JvmStatic
    var factor = 1f
}
