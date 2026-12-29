package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.vertex.PoseStack
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey
import net.minecraft.client.model.EntityModel
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.entity.LivingEntityRenderer
import net.minecraft.client.renderer.entity.RenderLayerParent
import net.minecraft.client.renderer.entity.layers.RenderLayer
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.Vec3
import org.joml.Matrix4f
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/** Every living body the client knows of, whoever it is: a creature of the sea has the same powers as a player. */
internal fun ClientLevel.bodies(): Sequence<LivingEntity> = entitiesForRendering().asSequence().filterIsInstance<LivingEntity>()

/**
 * What a creature holds gathered in its limbs: the blades of a wind wound round them, the sea in a fist before a Raging Blow. A
 * player's arms are known to a texel and have layers of their own ([Gales.Layer], [Rages.Layer]); here a limb is looked for by
 * its name in whatever model there is, and a body without any has it round the whole of itself.
 */
object BeastArms {

    private class Held(val blades: FloatArray?, val charge: Float, val wide: Double, val tall: Double)

    private val HELD: RenderStateDataKey<Held> = RenderStateDataKey.create { "mysteries_above:beast_arms" }

    fun extract(entity: LivingEntity, state: LivingEntityRenderState, blades: FloatArray?, charge: Float) =
        state.setData(HELD, if (entity is Player || blades == null && charge <= 0f) null else Held(blades, charge, entity.bbWidth.toDouble(), entity.bbHeight.toDouble()))

    class Layer<S : LivingEntityRenderState, M : EntityModel<in S>>(renderer: LivingEntityRenderer<*, S, M>) :
        @Suppress("UNCHECKED_CAST") RenderLayer<S, M>(renderer as RenderLayerParent<S, M>) {

        override fun submit(pose: PoseStack, collector: SubmitNodeCollector, light: Int, state: S, yRot: Float, xRot: Float) {
            val held = state.getData(HELD) ?: return
            if (state.isInvisible || ShaderPacks.shadowPass) return
            val arms = listOf(true to "right_arm", false to "left_arm").map { (right, name) -> right to limb(pose, name) }
            val trunk = if (arms.any { it.second == null }) limb(pose, "body") else null
            val age = state.ageInTicks.toDouble()
            for ((right, limb) in arms) {
                val blades = held.blades?.filterIndexed { k, much -> (k % 2 == 0) == right && much > 0f }?.ifEmpty { null }
                val poses = PoseStack().also { it.last().set(limb?.pose ?: pose.last()) }
                if (limb != null) {
                    if (blades != null) Gales.wind(poses, collector, light, age, blades, 0.12f, Vec3(0.0, 1.0, 0.0).toVector3f()) { q, a -> limb.middle.add(cos(a) * limb.round, limb.long * (q - 0.3), sin(a) * limb.round) }
                    if (right && held.charge > 0f) Rages.gather(poses, collector, light, age, held.charge, limb.middle.add(0.0, -limb.long * 0.2, 0.0), limb.middle.add(0.0, limb.long * 0.5, 0.0), limb.round)
                } else {
                    // Round the trunk wherever that is now; a model with none hangs head down from a point one and a half blocks up.
                    val round = held.wide * 0.62
                    val heart = trunk?.let { val at = pose.last().pose().invert(Matrix4f()).mul(it.pose.pose()).transformPosition(it.middle.toVector3f()); Vec3(at.x.toDouble(), at.y.toDouble(), at.z.toDouble()) } ?: Vec3(0.0, 1.5 - held.tall * 0.5, 0.0)
                    if (blades != null) Gales.wind(poses, collector, light, age, blades, 0.16f, Vec3(0.0, 1.0, 0.0).toVector3f()) { q, a -> heart.add(cos(a) * round, held.tall * 0.5 * (0.5 - q), sin(a) * round) }
                    if (right && held.charge > 0f) Rages.gather(poses, collector, light, age, held.charge, heart.add(0.0, 0.0, -held.wide * 0.35), heart.add(0.0, 0.0, -held.wide * 0.8), 0.3)
                }
            }
        }

        /** A limb where it is now: its [middle] and its length in blocks, down from the shoulder, and how far round it the water or the wind goes. */
        private inner class Limb(val pose: PoseStack.Pose, val middle: Vec3, val long: Double, val round: Double)

        private fun limb(pose: PoseStack, name: String): Limb? {
            var found: Limb? = null
            parentModel.root().visit(pose) { here, path, _, cube ->
                if (found != null || !path.endsWith("/$name")) return@visit
                val middle = Vec3((cube.minX + cube.maxX) / 32.0, (cube.minY + cube.maxY) / 32.0, (cube.minZ + cube.maxZ) / 32.0)
                found = Limb(here.copy(), middle, (cube.maxY - cube.minY) / 16.0, max(cube.maxX - cube.minX, cube.maxZ - cube.minZ) / 32.0 + OVER)
            }
            return found
        }
    }

    private const val OVER = 0.085
}
