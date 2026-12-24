package me.vangoo.mysteries.client.render.arts

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import me.vangoo.mysteries.client.render.Casts
import me.vangoo.mysteries.client.render.Mesh
import me.vangoo.mysteries.client.render.Plaster
import me.vangoo.mysteries.client.render.Rents
import me.vangoo.mysteries.client.render.blend
import me.vangoo.mysteries.client.render.smooth
import me.vangoo.mysteries.pathways.whitetower.arts.Core
import me.vangoo.mysteries.pathways.whitetower.arts.Form
import net.minecraft.client.Minecraft
import net.minecraft.client.model.HumanoidModel
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.resources.Identifier
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.Mannequin
import net.minecraft.world.phys.Vec3
import org.joml.Vector3f
import kotlin.math.abs
import kotlin.math.sin

/**
 * The theatre on the open book (Mystic Arts design §2): a plaster wizard and three plaster foes on a tray of moss, playing
 * over and over whatever stands on the skeleton. It is a world of blocks, [SCALE] of the real one, and [Painter] paints in it
 * what it paints in a fight.
 */
internal class Stage {

    private class Doll(val state: LivingEntityRenderState, val x: Float, val z: Float, val wide: Float, val tall: Float)

    private var wizard: Doll? = null
    private var foes: List<Doll> = emptyList()
    private var form: Form? = null
    private var core: Core? = null
    var age = 0
        private set

    /** What is played from now on; anything new starts the show over. */
    fun show(form: Form?, core: Core?) {
        if (form == this.form && core == this.core) return
        this.form = form
        this.core = core
        age = minOf(age, RISE)
        if (age == RISE) age = RISE - 6
    }

    fun tick() {
        if (++age >= LOOP) age = 0
    }

    private fun gather() {
        if (wizard != null) return
        val level = Minecraft.getInstance().level ?: return
        fun doll(body: LivingEntity, x: Float, z: Float): Doll {
            val state = Rents.figure(body, Vec3.ZERO, null) as LivingEntityRenderState
            state.shadowPieces.clear()
            return Doll(state, x, z, body.bbWidth, body.bbHeight)
        }
        fun mob(type: EntityType<out LivingEntity>) = type.create(level, EntitySpawnReason.COMMAND) as LivingEntity
        wizard = doll(Mannequin.create(EntityTypes.MANNEQUIN, level)!!, -3f, 0f)
        foes = listOf(doll(mob(EntityTypes.ZOMBIE), 1.5f, 0.1f), doll(mob(EntityTypes.SKELETON), 3.1f, -0.35f), doll(mob(EntityTypes.PILLAGER), 2.3f, 1.15f))
    }

    /** At the pose's origin lies the middle of the tray; +z looks at whoever stands before the book. [there] 0 → 1: out of the dust. */
    fun draw(poses: PoseStack, collector: SubmitNodeCollector, view: CameraRenderState, light: Int, partial: Float, there: Float) {
        gather()
        val wizard = wizard ?: return
        val now = age + partial
        poses.pushPose()
        // The tray unfolds out of the book like a page, before anybody stands on it.
        poses.scale(SCALE * there.coerceAtLeast(0.02f), SCALE, SCALE)
        tray(poses, collector, light, now)
        val risen = there * smooth(now / RISE) * (1 - smooth((now - END) / (LOOP - END)))
        val since = now - CAST
        val painter = Painter(poses, collector, light)

        // The wizard: draws the arm back, throws it out, and holds it there for as long as a ray lasts.
        val state = wizard.state
        state.lightCoords = light
        state.ageInTicks = now
        state.bodyRot = -90f
        state.yRot = 0f
        state.xRot = 0f
        if (state is ArmedEntityRenderState) {
            val aiming = form == Form.RAY && since in -6f..RAY
            state.rightArmPose = if (aiming) HumanoidModel.ArmPose.CROSSBOW_HOLD else if (form == Form.BALL && since in -9f..0f) HumanoidModel.ArmPose.THROW_TRIDENT else HumanoidModel.ArmPose.EMPTY
            state.attackTime = if (form == Form.BALL && since in 0f..7f) since / 7f else 0f
        }
        place(poses, wizard.x, 0f, wizard.z) {
            Casts.put(poses, collector, view, state, Casts.Look(grown = risen, tall = 1.9f))
            poses.translate(0f, 1.8f, 0f)
            poses.mulPose(Axis.YP.rotationDegrees(180f))
            Details.hat(poses, collector, light, smooth((risen - 0.75f) * 4))
        }
        val palm = Vector3f(wizard.x + 0.75f, 1.35f, 0f)

        val shot = form
        val lands = Vector3f(1.9f, 0.02f, 0.2f)
        if (shot == null) core?.let { if (risen > 0.9f) painter.essence(it, palm, 0.55f, now, 1f) }
        else if (since > -8 && since < 0) core?.let { painter.essence(it, Vector3f(palm).add(if (shot == Form.BALL) -0.5f else 0f, 0.1f, 0f), 0.5f * smooth((since + 8) / 6), now, 1f) }
        if (shot == Form.RAY) painter.ray(core, palm, Vector3f(4.1f, 1.15f, -0.1f), since, RAY)
        if (shot == Form.BALL) {
            if (since in 0f..FLIGHT) {
                val k = since / FLIGHT
                val at = Vector3f(palm).lerp(Vector3f(lands).add(0f, 0.3f, 0f), k).add(0f, 1.1f * 4 * k * (1 - k) * 0.6f, 0f)
                painter.ball(core, at, Vector3f(1f, 0.6f - 1.4f * k, 0f), since)
            }
            painter.burst(core, lands, 1.9f, since - FLIGHT, 34f)
        }

        for ((i, foe) in foes.withIndex()) {
            // A ray takes the line, a ball takes everyone.
            val met = when {
                core == null || shot == null -> Float.MAX_VALUE
                shot == Form.BALL -> CAST + FLIGHT + i * 1.5f
                i == 2 -> Float.MAX_VALUE
                else -> CAST + 6f + i * 2
            }
            val hit = now - met
            val walked = minOf(now, met).coerceAtMost(END.toFloat())
            val s = foe.state
            s.lightCoords = light
            s.ageInTicks = if (core == Core.FROST) minOf(now, met) else now
            s.xRot = 0f
            s.bodyRot = 90f
            s.yRot = 0f
            s.walkAnimationPos = walked * 0.45f + i
            s.walkAnimationSpeed = if (hit > 0 && core == Core.FROST) 0.55f else if (hit > 0) 0f else 0.55f
            s.deathTime = if (core == Core.FIRE) (hit - 22).coerceIn(0f, 20f) else 0f
            var (x, z) = foe.x + 0.6f - walked * 0.013f to foe.z
            if (core == Core.FIRE && hit > 0) {
                // On fire they leap about before they drop.
                val panic = 1 - smooth((hit - 18) / 5)
                x += 0.35f * sin(hit * 0.35f + i) * panic + 0.35f * smooth(hit / 5)
                s.bodyRot = 90f + 70 * sin(hit * 0.5f + i * 2) * panic
                s.walkAnimationPos = hit * 1.6f
                s.walkAnimationSpeed = panic
            }
            val shattered = if (core == Core.FROST) 1 - smooth((hit - 40) / 7) else 1 - smooth((hit - 42) / 8)
            val tint = if (core == Core.FROST && hit > 0) blend(0xFFFFFF, 0xB9C6CA, smooth(hit / 12)) else if (core == Core.FIRE && hit > 0) blend(0xFFFFFF, 0x7A5F50, smooth(hit / 24)) else 0xFFFFFF
            val hop = if (core == Core.FIRE && hit in 0f..18f) abs(sin(hit * 0.5f)) * 0.22f else 0f
            place(poses, x, hop, z) { Casts.put(poses, collector, view, s, Casts.Look(grown = risen * shattered, tall = foe.tall, tint = tint)) }
            if (risen > 0.5f && s.deathTime <= 0f) painter.body(core, Vector3f(x, hop, z), foe.wide, foe.tall, hit, if (core == Core.FROST) 38f else 24f)
        }
        painter.submit()
        poses.popPose()
    }

    private inline fun place(poses: PoseStack, x: Float, y: Float, z: Float, draw: () -> Unit) {
        poses.pushPose()
        poses.translate(x, y, z)
        draw()
        poses.popPose()
    }

    /** Moss on a plaster tray with a brass lip, a puddle in front that the cold skins over, a broken column behind. */
    private fun tray(poses: PoseStack, collector: SubmitNodeCollector, light: Int, now: Float) {
        fun put(mesh: Mesh, skin: Identifier, tint: Int = 0xFFFFFF) =
            mesh.submit(poses, collector, RenderTypes.entityCutout(skin), light, tint)
        put(MOSS, Identifier.withDefaultNamespace("textures/block/moss_block.png"))
        put(TRAY, Plaster.PLAIN)
        put(LIP, Plaster.BRASS)
        val frozen = if (core == Core.FROST && form != null) smooth((now - CAST - 8) / 8) * (1 - smooth((now - END) / 8)) else 0f
        put(WATER, Plaster.FROST, blend(0x3E6FA8, 0xF2F6F5, frozen))
    }

    companion object {
        const val SCALE = 0.165f
        private const val W = 4.6f
        private const val D = 1.9f
        private const val RISE = 14
        private const val CAST = 24
        private const val FLIGHT = 11f
        private const val RAY = 26f
        private const val END = 86
        private const val LOOP = 100

        private val MOSS = Mesh().apply { for (x in -5..4) for (z in -2..1) box(x * 0.92f, -0.12f, z * 0.95f, (x + 1) * 0.92f, 0f, (z + 1) * 0.95f, 16f, grain = 15.9f) }
        private val TRAY = Mesh().box(-W, -0.55f, -D, W, -0.12f, D, 64f, grain = 6f)
            .box(-4.1f, 0f, -1.6f, -3.5f, 1.1f, -1.0f, 64f).box(-4.2f, 0f, -1.7f, -3.4f, 0.18f, -0.9f, 64f).box(-4f, 1.1f, -1.5f, -3.6f, 1.35f, -1.25f, 64f)
        private val LIP = Mesh().box(-W - 0.15f, -0.4f, D, W + 0.15f, 0.06f, D + 0.18f, 16f, grain = 6f).box(-W - 0.15f, -0.4f, -D - 0.18f, W + 0.15f, 0.06f, -D, 16f, grain = 6f)
            .box(-W - 0.18f, -0.4f, -D, -W, 0.06f, D, 16f, grain = 6f).box(W, -0.4f, -D, W + 0.18f, 0.06f, D, 16f, grain = 6f)
        private val WATER = Mesh().box(-1.4f, -0.02f, 0.75f, 0.2f, 0.012f, 1.35f, 16f).box(-1.15f, -0.02f, 0.55f, -0.1f, 0.012f, 1.55f, 16f)
    }
}
