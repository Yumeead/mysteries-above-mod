package me.vangoo.mysteries.client.render

import com.mojang.math.Axis
import me.vangoo.mysteries.net.payload.TowerPayload.Lying
import me.vangoo.mysteries.net.payload.TowerPayload.Remains
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.entity.state.HumanoidRenderState
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.core.BlockPos
import net.minecraft.util.LightCoordsUtil
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.Mannequin
import net.minecraft.world.phys.Vec3
import kotlin.math.cos
import kotlin.math.sin

/**
 * The dead Beyonders a Polymath of the White Tower has not studied yet (server: `whitetower/Remains`): each lies where it fell,
 * in plaster, on its back, till there is nothing new in it. Under the knife its current runs in it as in the living
 * ([Tracing]), and its breast is open.
 */
internal object Fallen {

    class Cast(val told: Lying, val body: LivingEntity) {
        var age = 0
        /** Since the server last told of it. */
        var silence = 0
        var going = 0
        var flow: Currents.Flow? = null
    }

    private val casts = LinkedHashMap<Int, Cast>()

    fun accept(payload: Remains) {
        val level = Minecraft.getInstance().level ?: return
        for (told in payload.bodies) {
            casts[told.id]?.let { it.silence = 0; return@let it } ?: run {
                val body = if (told.type == EntityTypes.PLAYER) Mannequin.create(EntityTypes.MANNEQUIN, level) else told.type.create(level, EntitySpawnReason.LOAD) as? LivingEntity
                if (body != null) casts[told.id] = Cast(told, body)
            }
        }
    }

    /** The one that lies just [at] there. */
    fun at(at: Vec3): Cast? = casts.values.filter { it.told.at.distanceTo(at) < 0.1 }.maxByOrNull { it.told.id }

    fun clear() = casts.clear()

    fun tick() {
        casts.values.removeIf { cast ->
            cast.age++
            cast.silence++
            cast.flow?.let { Currents.step(it); if (it.age > it.ticks) cast.flow = null }
            // What is being worked on does not crumble under the hands.
            cast.going = if (cast.silence > FORGOTTEN && cast.flow == null) cast.going + 1 else 0
            cast.going > GOES
        }
    }

    fun submit(context: LevelRenderContext) {
        if (casts.isEmpty()) return
        val level = Minecraft.getInstance().level ?: return
        val partial = Minecraft.getInstance().deltaTracker.getGameTimeDeltaPartialTick(false)
        val view = context.levelState().cameraRenderState
        val poses = context.poseStack()
        for (cast in casts.values) {
            // The body itself has to fall first.
            val grown = smooth((cast.age + partial - FALLS) / RISES) * if (cast.going == 0) 1f else 1 - smooth((cast.going + partial) / GOES)
            if (grown <= 0.01f) continue
            val at = cast.told.at
            val state = Rents.figure(cast.body, at, cast.told.face.orElse(null)) as? LivingEntityRenderState ?: continue
            state.lightCoords = LightCoordsUtil.getLightCoords(level, BlockPos.containing(at.add(0.0, 0.5, 0.0)))
            state.bodyRot = 0f
            state.yRot = 0f
            state.xRot = 0f
            // Turned on its back with the body, the shadow would stand upright at its feet as a grey disc.
            state.shadowPieces.clear()
            val tall = cast.body.bbHeight
            cast.flow?.let { Currents.put(state, it, it.age + partial, partial) }
            poses.pushPose()
            poses.translate(at.x - view.pos.x, at.y - view.pos.y, at.z - view.pos.z)
            if (state is HumanoidRenderState) {
                // Where it fell, but on its back, for it is the breast that is wanted.
                poses.mulPose(Axis.YP.rotationDegrees(-90f - cast.told.yaw))
                poses.translate(0f, BACK, tall / 2)
                poses.mulPose(Axis.XP.rotationDegrees(-90f))
            } else {
                state.bodyRot = cast.told.yaw
                state.deathTime = 20f
                val yaw = Math.toRadians(cast.told.yaw.toDouble())
                poses.translate(-cos(yaw) * tall / 2, 0.0, -sin(yaw) * tall / 2)
            }
            // Light on white plaster is lost: under the knife it goes dark, as a living body does.
            val dark = cast.flow?.let { smooth((it.age + partial) / 10f) * (1 - smooth((it.age + partial - it.ticks + 12) / 12f)) } ?: 0f
            Casts.put(poses, context.submitNodeCollector(), view, state, Casts.Look(grown = grown, tall = tall, tint = blend(0xFFFFFF, DARK, dark)))
            poses.popPose()
        }
    }

    /** How far the middle of a body lying on its back is over the ground: the head is thicker than the breast. */
    private const val BACK = 0.2f
    private const val DARK = 0x8C8780
    private const val FALLS = 14
    private const val RISES = 26f
    private const val FORGOTTEN = 45
    private const val GOES = 20
}
