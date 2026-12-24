package me.vangoo.mysteries.client.render.arts

import com.mojang.math.Axis
import me.vangoo.mysteries.client.render.Whips
import me.vangoo.mysteries.client.render.smooth
import me.vangoo.mysteries.net.payload.ArtPayload
import me.vangoo.mysteries.pathways.whitetower.arts.Form
import me.vangoo.mysteries.pathways.whitetower.arts.Motion
import me.vangoo.mysteries.pathways.whitetower.arts.Spell
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.util.LightCoordsUtil
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.Vec3
import org.joml.Vector3f
import kotlin.math.sin

/** A composed spell in a fight (Mystic Arts design §10): the mechanism goes together in the palm, and then only the essence flies. */
internal object Shots {

    private class Shot(val caster: Int, val spell: Spell, val stage: Int, val at: Vec3, val way: Vec3, val body: Int = -1) { var age = 0 }

    private val shots = ArrayList<Shot>()

    fun accept(payload: ArtPayload) {
        val spell = Spell.of(payload.spell) ?: return
        when (payload.stage) {
            ArtPayload.LOOSE, ArtPayload.BREAK -> shots.removeAll { it.caster == payload.caster && it.stage == ArtPayload.ASSEMBLE }
            // The ball is where it burst, wherever this client had got it to.
            ArtPayload.MEET -> if (spell.form == Form.BALL) shots.removeAll { it.caster == payload.caster && it.stage == ArtPayload.LOOSE && it.spell == spell }
        }
        if (payload.stage != ArtPayload.MEET || spell.form == Form.BALL) shots += Shot(payload.caster, spell, payload.stage, payload.at, payload.way)
        for (body in payload.met) {
            shots.removeAll { it.body == body }
            shots += Shot(payload.caster, spell, payload.stage, payload.at, payload.way, body)
        }
    }

    fun tick() {
        shots.removeAll { ++it.age > life(it) }
    }

    private fun life(shot: Shot): Int = when {
        shot.body >= 0 -> HELD + 10
        shot.stage == ArtPayload.ASSEMBLE -> Motion.ASSEMBLY + 10
        shot.stage == ArtPayload.LOOSE -> if (shot.spell.form == Form.RAY) Motion.RAY_TICKS + 20 else Motion.BALL_TICKS + 5
        shot.stage == ArtPayload.MEET -> STAYS + 34
        else -> 14
    }

    fun clear() = shots.clear()

    fun submit(context: LevelRenderContext) {
        if (shots.isEmpty()) return
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val partial = mc.deltaTracker.getGameTimeDeltaPartialTick(false)
        val camera = context.levelState().cameraRenderState.pos
        val poses = context.poseStack()
        val collector = context.submitNodeCollector()
        for (shot in shots) {
            val age = shot.age + partial
            val caster = level.getEntity(shot.caster)
            val body = if (shot.body >= 0) level.getEntity(shot.body) ?: continue else null
            val origin = when {
                body != null -> body.getPosition(partial)
                shot.stage == ArtPayload.MEET -> shot.at
                shot.stage == ArtPayload.LOOSE && shot.spell.form == Form.BALL -> shot.at
                else -> Whips.grip(caster ?: continue, partial)
            }
            poses.pushPose()
            poses.translate(origin.x - camera.x, origin.y - camera.y, origin.z - camera.z)
            val light = LightCoordsUtil.getLightCoords(level, BlockPos.containing(origin.add(0.0, 0.3, 0.0)))
            val painter = Painter(poses, collector, light)
            when {
                body != null -> painter.body(shot.spell.core, Vector3f(), body.bbWidth, body.bbHeight, age, HELD.toFloat())
                shot.stage == ArtPayload.ASSEMBLE -> {
                    // Two halves come from both sides and shut on the core.
                    val shutting = 1 - smooth((age - 3) / 5f)
                    val size = 0.17f * smooth(age / 3f)
                    poses.pushPose()
                    poses.mulPose(Axis.YP.rotationDegrees(-90 - (caster?.getViewYRot(partial) ?: 0f)))
                    poses.mulPose(Axis.YP.rotationDegrees(if (shot.spell.form == Form.BALL) age * 14 else 0f))
                    poses.scale(size, size, size)
                    Details.form(poses, collector, shot.spell.form, light, shutting * 1.6f, 1f, if (age in 7f..10f) 0.5f else 0f)
                    poses.popPose()
                    painter.essence(shot.spell.core, Vector3f(), 0.12f * smooth((age - 2) / 3f), age, 1f)
                }
                shot.stage == ArtPayload.BREAK -> painter.burst(null, Vector3f(), 0.7f, age, 0f)
                shot.stage == ArtPayload.MEET -> painter.burst(shot.spell.core, Vector3f(), Motion.BURST.toFloat(), age, STAYS.toFloat())
                shot.spell.form == Form.BALL -> {
                    val here = Motion.ball(Vec3.ZERO, shot.way, age.toDouble())
                    val next = Motion.ball(Vec3.ZERO, shot.way, age + 0.5).subtract(here)
                    // Out of the palm, not out of the eye.
                    val palm = caster?.let { Whips.grip(it, partial).subtract(shot.at) } ?: Vec3.ZERO
                    val k = 1 - smooth(age / 5f)
                    painter.ball(shot.spell.core, local(here.add(palm.scale(k.toDouble()))), local(next), age)
                }
                else -> {
                    val eye = caster!!.getEyePosition(partial)
                    val look = caster.getViewVector(partial)
                    val end = level.clip(ClipContext(eye, eye.add(look.scale(Motion.RAY_REACH)), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, caster)).location
                    painter.ray(shot.spell.core, Vector3f(), local(end.subtract(origin)), age, Motion.RAY_TICKS.toFloat())
                }
            }
            painter.submit()
            poses.popPose()
        }
    }

    private fun local(at: Vec3) = Vector3f(at.x.toFloat(), at.y.toFloat(), at.z.toFloat())

    private const val HELD = 60
    private const val STAYS = 46
}
