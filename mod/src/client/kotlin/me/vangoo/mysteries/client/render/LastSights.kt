package me.vangoo.mysteries.client.render

import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.payload.RitePayload
import me.vangoo.mysteries.pathways.whitetower.Scenes
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.CameraType
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.decoration.Mannequin

/**
 * The last a dead one saw, through their own eyes (Mediumship): the medium's sight is put into a body that is nowhere, led
 * along the way the dead one went; everyone round them is plaster, and only the last of them, whoever struck, gets their
 * colour back a moment before the dark.
 */
object LastSights {

    private class Shown(val cast: SceneCast, val who: Int, val head: Mannequin, val kept: CameraType) {
        var age = 0
        /** Whoever dealt the last blow. */
        val slayer: Int = cast.scene.moments.lastOrNull { it.kind == Scenes.Kind.DEATH.ordinal && it.victim == who }?.actor ?: -1
        val length: Int get() = cast.scene.length
    }

    private var shown: Shown? = null

    val isShown: Boolean get() = shown != null

    fun install() = HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, modId("last_sight"), ::lids)

    fun accept(payload: RitePayload.LastSight) {
        clear()
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val head = Mannequin.create(EntityTypes.MANNEQUIN, level) ?: return
        head.id = -1
        shown = Shown(SceneCast(payload.scene, level), payload.who, head, mc.options.cameraType)
        follow(shown!!, 0f)
        head.setOldPosAndRot()
        mc.options.cameraType = CameraType.FIRST_PERSON
        mc.setCameraEntity(head)
    }

    fun clear() {
        val was = shown ?: return
        shown = null
        val mc = Minecraft.getInstance()
        mc.player?.let(mc::setCameraEntity)
        mc.options.cameraType = was.kept
    }

    fun tick() {
        val s = shown ?: return
        val mc = Minecraft.getInstance()
        s.age++
        // Whatever takes the medium's own body away takes them back into it.
        if (s.age > DARK + s.length + DARK || mc.player?.isAlive != true) return clear()
        s.head.setOldPosAndRot()
        s.head.yHeadRotO = s.head.yHeadRot
        follow(s, (s.age - DARK / 2f).coerceIn(0f, s.length.toFloat()))
        if (s.age % (if (s.age > s.length * 2 / 3) 12 else 20) == 1) mc.player?.let { it.level().playLocalSound(s.head.x, s.head.eyeY, s.head.z, ModSounds.HEARTBEAT, SoundSource.PLAYERS, 0.9f, 0.9f, false) }
    }

    private fun follow(s: Shown, now: Float) {
        val (at, turn, pitch) = s.cast.eye(s.who, now) ?: return
        val body = s.cast.actors[s.who]!!.body
        // Their eyes, not the borrowed body's; and at the end the ground comes up.
        val fall = smooth((now - (s.length - 7)) / 7f)
        s.head.setPos(at.x, at.y + body.eyeHeight * (1 - 0.82f * fall) - s.head.eyeHeight, at.z)
        s.head.yRot = turn
        s.head.yHeadRot = turn
        s.head.xRot = pitch * (1 - fall) - 44f * fall
    }

    fun submit(context: LevelRenderContext) {
        val s = shown ?: return
        val partial = Minecraft.getInstance().deltaTracker.getGameTimeDeltaPartialTick(false)
        val now = (s.age + partial - DARK / 2f).coerceIn(0f, s.length.toFloat())
        s.cast.submit(context, now, 1f, skip = s.who) { n -> SceneCast.Guise(if (n == s.slayer) smooth((now - (s.length - 46)) / 22f) else 0f, s.cast.scene.actors[n].face.orElse(null)) }
    }

    /** The lids: they open on it, tremble, and shut for good. */
    private fun lids(graphics: GuiGraphicsExtractor, delta: net.minecraft.client.DeltaTracker) {
        val s = shown ?: return
        val time = s.age + delta.getGameTimeDeltaPartialTick(false)
        val end = time - DARK / 2f - s.length
        val open = smooth((time - 4) / 12f) * (1 - smooth((end + 3) / 9f)) * (1 - 0.35f * smooth(1 - kotlin.math.abs(end + 26) / 4f))
        val (w, h) = graphics.guiWidth() to graphics.guiHeight()
        val step = maxOf(4, h / 45)
        // Whole steps, so that the edge of a lid is a stair of pixels and bows as a lid does.
        for (x in 0 until w step step) {
            val side = (x + step / 2f) / w * 2 - 1
            val shut = ((1 - open) * h / 2 + open * h * 0.10f * side * side * 1.6f).let { (it / step).toInt() * step }
            graphics.fill(x, 0, x + step, shut, BLACK)
            graphics.fill(x, h - shut, x + step, h, BLACK)
            graphics.fill(x, shut, x + step, shut + step, 0x88000000.toInt())
            graphics.fill(x, h - shut - step, x + step, h - shut, 0x88000000.toInt())
        }
    }

    private const val DARK = RitePayload.LastSight.DARK
    private const val BLACK = 0xFF000000.toInt()
}
