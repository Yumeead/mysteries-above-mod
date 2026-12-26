package me.vangoo.mysteries.client.render.arts

import com.mojang.math.Axis
import me.vangoo.domain.spells.Detail
import me.vangoo.domain.spells.Essence
import me.vangoo.mysteries.client.render.Mesh
import me.vangoo.mysteries.client.render.Plaster
import me.vangoo.mysteries.client.render.smooth
import me.vangoo.mysteries.net.payload.TowerPayload
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.core.BlockPos
import net.minecraft.util.LightCoordsUtil
import net.minecraft.util.RandomSource
import net.minecraft.world.phys.Vec3
import org.joml.Vector3f
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * A detail drawn out of the thing that has it (Mystic Arts design §4.1): white dust comes off the thing and settles, chip by
 * chip, into a shape of ivory and brass that hangs before it; whole, it flies to the reader's brow. Seen by everybody.
 */
internal object Drawings {

    private class Drawing(val told: TowerPayload.Drawn, val detail: Detail) { var age = 0; var ended = -1; var whole = false; var had = 0f }

    private val drawings = ArrayList<Drawing>()

    fun accept(payload: TowerPayload.Drawn) {
        val detail = Detail.of(payload.detail) ?: return
        if (payload.end == 0) { drawings.removeAll { it.told.reader == payload.reader }; drawings += Drawing(payload, detail); return }
        drawings.firstOrNull { it.told.reader == payload.reader && it.ended < 0 }?.let { it.whole = payload.end == 1; it.had = share(it, it.age.toFloat()); it.ended = it.age }
    }

    fun tick() { drawings.removeAll { ++it.age > (if (it.ended < 0) it.told.ticks + 30 else it.ended + 18) } }
    fun clear() = drawings.clear()

    private fun share(d: Drawing, age: Float) = smooth(age / d.told.ticks) * 0.92f + 0.08f * smooth(age / 6f)

    fun submit(context: LevelRenderContext) {
        val level = Minecraft.getInstance().level ?: return
        val partial = Minecraft.getInstance().deltaTracker.getGameTimeDeltaPartialTick(false)
        val camera = context.levelState().cameraRenderState.pos
        val poses = context.poseStack()
        val collector = context.submitNodeCollector()
        for (d in drawings) {
            val age = d.age + partial
            val reader = level.getEntity(d.told.reader) ?: continue
            val brow = reader.getEyePosition(partial)
            val body = if (d.told.body >= 0) level.getEntity(d.told.body) else null
            val from = body?.getPosition(partial)?.add(0.0, body.bbHeight * 0.55, 0.0) ?: d.told.at
            val to = brow.subtract(from)
            // Before the thing and not in it; on a table, in a hand, just over it.
            val out = (body?.bbWidth ?: 0.9f) * 0.5 + 0.35
            val hangs = from.add(to.normalize().scale(out.coerceAtMost(to.length() * 0.5))).add(0.0, 0.25, 0.0)
            val over = if (d.ended < 0) 0f else (age - d.ended) / 14f
            val home = brow.add(reader.getViewVector(partial).scale(0.55)).add(0.0, -0.12, 0.0)
            val at = if (d.whole) hangs.lerp(home, smooth(over).toDouble()) else hangs.add(0.0, -0.35 * over * over, 0.0)
            val there = (if (d.ended < 0) share(d, age) else if (d.whole) 1f else d.had) * (1 - smooth(if (d.whole) (over - 0.7f) / 0.3f else over))
            val size = 0.5f * if (d.whole) 1 - 0.75f * smooth(over) else 1f
            val light = LightCoordsUtil.getLightCoords(level, BlockPos.containing(at))
            poses.pushPose()
            poses.translate(at.x - camera.x, at.y - camera.y, at.z - camera.z)
            if (there > 0.02f) {
                poses.pushPose()
                poses.mulPose(Axis.YP.rotation(atan2((brow.x - at.x), (brow.z - at.z)).toFloat() + 0.35f * sin(age * 0.05f)))
                poses.scale(size, size, size)
                val flash = if (d.whole && over < 0.25f) 0.7f * (1 - over * 4) else 0f
                Shots.piece(poses, collector, d.detail, light, age, 0.5f * (1 - there), there, flash)
                poses.popPose()
            }
            // The dust it is made of: off the thing, round, and into its place.
            if (d.ended < 0) {
                val dust = Mesh()
                val r = RandomSource.create(19)
                for (i in 0 until 46) {
                    val (a, high, late) = Triple(r.nextFloat() * 6.283f, r.nextFloat() - 0.5f, r.nextFloat())
                    val t = (late + age * 0.028f) % 1f
                    val wide = (body?.bbWidth ?: 0.8f) * 0.55f * (1 - t) * (1 - 0.2f * sin(t * 6))
                    val start = local(from.subtract(at)).add(cos(a + t * 3) * wide, high * (body?.bbHeight ?: 0.8f) * (1 - t), sin(a + t * 3) * wide)
                    val p = start.lerp(Vector3f(), smooth(t) * 0.96f)
                    dust.speck(p.x, p.y, p.z, 0.045f * sin(t * 3.14f) * smooth(age / 8f), 0xFFFFFF, 64f)
                }
                dust.submit(poses, collector, RenderTypes.entityCutout(Plaster.PLAIN), light)
            }
            poses.popPose()
        }
    }

    private fun local(at: Vec3) = Vector3f(at.x.toFloat(), at.y.toFloat(), at.z.toFloat())
}
