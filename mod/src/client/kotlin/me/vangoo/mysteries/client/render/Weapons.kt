package me.vangoo.mysteries.client.render

import com.mojang.math.Axis
import me.vangoo.mysteries.net.payload.TowerPayload.Weapon
import me.vangoo.mysteries.pathways.whitetower.Weakness
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.CameraType
import net.minecraft.client.Minecraft
import net.minecraft.client.model.Model
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.util.LightCoordsUtil
import net.minecraft.util.Mth
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.item.BowItem
import kotlin.math.sin

/**
 * A creature of the White Tower reads a weapon: a cast of it comes apart round the hand that holds it, as a thing does before a
 * Reader's own eyes, and goes together again. From then on a blow with it meets plaster on the creature's hide.
 *
 * And the weapon it apes a blow with goes up over its shoulder first, so that the blow is seen coming.
 */
object Weapons {

    private class Told(val told: Weapon) { var age = 0 }

    private class Raised(val bow: Boolean) { var age = 0; var down = -1 }

    /** How far up the arm with the weapon is, and whether it draws a bow. */
    private class Held(val up: Float, val bow: Boolean, val time: Float)

    private val HELD: RenderStateDataKey<Held> = RenderStateDataKey.create { "mysteries_above:raised" }

    private val told = ArrayList<Told>()
    private val raised = HashMap<Int, Raised>()

    fun accept(payload: Weapon) { if (payload.holder == Weapon.RAISED) raised[payload.reader] = Raised(payload.item.item is BowItem) else told += Told(payload) }

    fun clear() { told.clear(); raised.clear() }

    /** It hangs over the shoulder till the blow falls, and the blow is the game's own. */
    @JvmStatic
    fun extract(entity: LivingEntity, state: LivingEntityRenderState, partial: Float) = state.setData(HELD, raised[entity.id]?.let {
        val age = it.age + partial
        if (it.down < 0 && (it.age > Weapon.UP && entity.swinging || it.age > Weapon.UP + LEAPS)) it.down = it.age
        Held(smooth(age / 9f) * if (it.down < 0) 1f else 1 - smooth((age - it.down) / 4f), it.bow, age)
    })

    internal fun bend(model: Model<*>, state: Any?) {
        val held = (state as? LivingEntityRenderState)?.getData(HELD) ?: return
        val root = model.root()
        val shake = 0.03f * sin(held.time * 1.7f) * smooth((held.time - 8) / 5f)
        fun arm(name: String, x: Float, y: Float, z: Float) {
            if (!root.hasChild(name)) return
            val arm = root.getChild(name)
            arm.xRot = Mth.lerp(held.up, arm.xRot, x)
            arm.yRot = Mth.lerp(held.up, arm.yRot, y)
            arm.zRot = Mth.lerp(held.up, arm.zRot, z)
        }
        if (held.bow) {
            val (x, y) = state.xRot * Mth.DEG_TO_RAD - Mth.HALF_PI to state.yRot * Mth.DEG_TO_RAD
            arm("right_arm", x + shake, y - 0.1f, 0f)
            arm("left_arm", x, y + 0.5f, 0f)
        } else {
            arm("right_arm", -2.75f + shake, -0.1f, 0.12f)
            arm("left_arm", -0.75f, 0.35f, 0f)
        }
    }

    fun tick() {
        raised.values.removeIf { ++it.age; it.down >= 0 && it.age > it.down + 5 }
        told.removeAll { ++it.age > if (it.told.holder == Weapon.TURNED) HEALS else Weapon.READ + 8 }
    }

    fun submit(context: LevelRenderContext) {
        val mc = Minecraft.getInstance()
        val partial = mc.deltaTracker.getGameTimeDeltaPartialTick(false)
        for (it in told) {
            val age = it.age + partial
            val body = mc.level?.getEntity(if (it.told.holder == Weapon.TURNED) it.told.reader else it.told.holder) as? LivingEntity ?: continue
            if (it.told.holder == Weapon.TURNED) turned(context, it.told, body, age, partial) else read(context, it.told, body, age, partial)
        }
    }

    private fun read(context: LevelRenderContext, told: Weapon, body: LivingEntity, age: Float, partial: Float) {
        val thing = Dismantle.item(told.item) ?: return
        val mc = Minecraft.getInstance()
        // It grows out of the weapon itself and sinks back into it.
        val there = Dismantle.back(age / 6f) * (1 - smooth((age - Weapon.READ) / 7f))
        if (there <= 0.02f) return
        val collector = context.submitNodeCollector()
        if (body === mc.player && mc.options.cameraType == CameraType.FIRST_PERSON) {
            val poses = context.poseStack()
            poses.pushPose()
            poses.mulPose(context.levelState().cameraRenderState.orientation)
            poses.translate(0.34f, -0.24f + 0.03f * there, -0.8f)
            poses.scale(0.34f * there, 0.34f * there, 0.34f * there)
            Dismantle.draw(poses, collector, thing, LightCoordsUtil.FULL_BRIGHT, age, HANGS)
            poses.popPose()
            return
        }
        Deductions.facing(context, Weakness.HAND.spot(body, partial).add(0.0, 0.1, 0.0), 0.3) { poses, light ->
            val size = 0.85f * there * body.bbHeight / 1.8f
            poses.scale(size, size, size)
            poses.mulPose(Axis.ZP.rotationDegrees(12f * (1 - there)))
            Dismantle.draw(poses, collector, thing, light, age, HANGS)
        }
    }

    /** The place the blow came down on, in plaster for a while. */
    private fun turned(context: LevelRenderContext, told: Weapon, body: LivingEntity, age: Float, partial: Float) {
        val there = smooth(age / 2f) * (1 - smooth((age - HEALS + 8) / 8f))
        if (there <= 0.02f) return
        val at = told.at.toVector3f()
        val radius = (0.24f * body.bbHeight).coerceIn(0.3f, 0.9f) * (0.5f + 0.5f * there)
        Deductions.cast(context, body, partial, Casts.Look(tall = body.bbHeight, patch = Casts.Patch(at, radius)))
        Crimes.chips(context, body.getPosition(partial).add(told.at), age, 9, 3L)
    }

    /** As long as a leap may take. */
    private const val LEAPS = 11
    private const val HANGS = 18f
    private const val HEALS = 24
}
