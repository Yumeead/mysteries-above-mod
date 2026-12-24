package me.vangoo.mysteries.client.render

import me.vangoo.mysteries.net.payload.ScenePayload
import me.vangoo.mysteries.pathways.whitetower.Scenes
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.fabricmc.fabric.api.event.client.player.ClientHotbarScrollEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState
import net.minecraft.client.renderer.entity.state.HumanoidRenderState
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.core.BlockPos
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.util.LightCoordsUtil
import net.minecraft.util.Mth
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Pose
import net.minecraft.world.entity.decoration.Mannequin
import net.minecraft.world.level.EmptyBlockGetter
import net.minecraft.world.level.block.Block
import net.minecraft.world.phys.Vec3
import kotlin.math.abs

/**
 * What happened here, walked through by plaster casts, with the mouse wheel for a clock (White Tower plan §7.4). Phase 0:
 * the whole of the last minute at once, no choice of moments, everyone faceless. Left alone it runs on by itself, slowly.
 */
object SceneSpike {

    private class Shown(val scene: ScenePayload, val cast: SceneCast) {
        var age = 0
        var now = 0f
        var was = 0f
        var goal = 0f
        var idle = 100
    }

    private var shown: Shown? = null

    @JvmStatic
    val clock: Float get() = shown?.now ?: -1f

    /** For client game tests: stand at [tick]. */
    @JvmStatic
    fun stand(tick: Float) { shown?.let { it.now = tick; it.was = tick; it.goal = tick; it.idle = 0 } }

    fun install() {
        ClientHotbarScrollEvents.ALLOW.register { _, _, _, _, y ->
            val s = shown ?: return@register true
            s.goal = (s.goal + y.toFloat() * NOTCH).coerceIn(0f, s.scene.length.toFloat())
            s.idle = 0
            Minecraft.getInstance().player?.let { it.level().playLocalSound(it.x, it.eyeY, it.z, SoundEvents.NOTE_BLOCK_HAT.value(), SoundSource.PLAYERS, 0.15f, 1.6f, false) }
            false
        }
    }

    /** The same asked again: the casts fall. */
    fun accept(payload: ScenePayload) {
        if (shown != null) { shown = null; return }
        val level = Minecraft.getInstance().level ?: return
        shown = Shown(payload, SceneCast(payload, level))
    }

    fun clear() { shown = null }

    fun tick() {
        val s = shown ?: return
        s.age++
        s.was = s.now
        if (++s.idle > 30 && s.age > 20) s.goal = (s.goal + 0.5f).let { if (it > s.scene.length) 0f.also { s.now = 0f; s.was = 0f } else it }
        // A clock with a weight in it: it gathers way and runs down.
        s.now += (s.goal - s.now) * 0.28f
    }

    fun submit(context: LevelRenderContext) {
        val s = shown ?: return
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val partial = mc.deltaTracker.getGameTimeDeltaPartialTick(false)
        val now = Mth.lerp(partial, s.was, s.now)
        val open = smooth((s.age + partial) / 16f)
        val view = context.levelState().cameraRenderState
        val poses = context.poseStack()
        val collector = context.submitNodeCollector()
        s.cast.submit(context, now, open)
        for (m in s.scene.moments) {
            val broke = m.kind == Scenes.Kind.BROKE.ordinal
            if (!broke && m.kind != Scenes.Kind.PLACED.ordinal) continue
            // A block that was broken stands in plaster till then; one that was set grows where it went.
            val there = open * if (broke) 1 - smooth((now - m.tick) / 8f) else smooth((now - m.tick + 6) / 8f)
            if (there <= 0.01f || (!broke && abs(now - m.tick) > 60)) continue
            val mesh = Mesh()
            for (box in Block.stateById(m.block).getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).toAabbs()) mesh.box(box.minX.toFloat() - 0.505f, box.minY.toFloat() - 0.505f, box.minZ.toFloat() - 0.505f, box.maxX.toFloat() - 0.495f, box.maxY.toFloat() - 0.495f, box.maxZ.toFloat() - 0.495f, 64f)
            poses.pushPose()
            poses.translate(m.at.x - view.pos.x, m.at.y - view.pos.y, m.at.z - view.pos.z)
            mesh.submit(poses, collector, RenderTypes.entityCutoutDissolve(Plaster.PLAIN, Casts.SHARDS), LightCoordsUtil.getLightCoords(level, BlockPos.containing(m.at).above()), alpha = there)
            poses.popPose()
        }
    }

    private const val NOTCH = 8f
}
