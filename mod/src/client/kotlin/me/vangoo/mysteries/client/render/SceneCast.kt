package me.vangoo.mysteries.client.render

import me.vangoo.mysteries.net.payload.ScenePayload
import me.vangoo.mysteries.pathways.whitetower.Scenes
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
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
 * The bodies of a [ScenePayload], stood in plaster as they stood at any moment of it: whoever plays a scene moves the clock
 * and calls [submit]. Shared by the reconstruction and by the last sight of the dead.
 */
internal class SceneCast(val scene: ScenePayload, level: ClientLevel) {

    class Actor(val body: LivingEntity, val told: ScenePayload.Actor) {
        /** How far it had walked by each frame: legs follow the way and not the clock, so they go backwards with it. */
        val walked = FloatArray(told.ticks.size)
        init {
            for (i in 1 until walked.size) walked[i] = walked[i - 1] + Mth.sqrt(sq(told.places[i * 3] - told.places[i * 3 - 3]) + sq(told.places[i * 3 + 2] - told.places[i * 3 - 1])) / ScenePayload.FINE.toFloat()
        }
        private fun sq(d: Int) = (d * d).toFloat()
        fun at(i: Int) = Vec3(told.places[i * 3] / ScenePayload.FINE, told.places[i * 3 + 1] / ScenePayload.FINE, told.places[i * 3 + 2] / ScenePayload.FINE)
        fun rest(i: Int, k: Int): Byte = told.rest[i * ScenePayload.REST + k]
        fun marked(i: Int, mark: Int) = rest(i, 3).toInt() and mark != 0
    }

    val actors: List<Actor?> = scene.actors.map { told ->
        val body = if (told.type == EntityTypes.PLAYER) Mannequin.create(EntityTypes.MANNEQUIN, level) else told.type.create(level, EntitySpawnReason.COMMAND) as? LivingEntity
        if (body == null || told.ticks.isEmpty()) null else Actor(body, told)
    }

    /** Where actor [n] is and looks at [now]: place, turn of the head, pitch. */
    fun eye(n: Int, now: Float): Triple<Vec3, Float, Float>? {
        val actor = actors.getOrNull(n) ?: return null
        val ticks = actor.told.ticks
        val found = ticks.binarySearch(now.toInt())
        val i = (if (found >= 0) found else -found - 2).coerceIn(0, ticks.size - 1)
        val j = minOf(i + 1, ticks.size - 1)
        val k = if (i == j) 0f else ((now - ticks[i]) / (ticks[j] - ticks[i])).coerceIn(0f, 1f)
        fun turn(part: Int) = Mth.rotLerp(k, Mth.unpackDegrees(actor.rest(i, part)), Mth.unpackDegrees(actor.rest(j, part)))
        return Triple(scene.at.add(actor.at(i).lerp(actor.at(j), k.toDouble())), turn(1), turn(2))
    }

    /** [open] 0 → 1 of them all; [skip] is not drawn; [known]: how much of their own colour each has got back. */
    fun submit(context: LevelRenderContext, now: Float, open: Float, skip: Int = -1, known: (Int) -> Float = { 0f }) {
        val level = Minecraft.getInstance().level ?: return
        val view = context.levelState().cameraRenderState
        val poses = context.poseStack()
        val collector = context.submitNodeCollector()
        val thefts = scene.moments.filter { it.kind == Scenes.Kind.TOOK.ordinal }
        for ((n, actor) in actors.withIndex()) {
            if (actor == null || n == skip) continue
            val ticks = actor.told.ticks
            // It walks into the circle out of dust and out of it into dust.
            val there = open * smooth((now - ticks.first()) / 6f + if (ticks.first() < 6) 1f else 0f) * smooth((ticks.last() - now) / 6f + if (ticks.last() > scene.length - 6) 1f else 0f)
            if (there <= 0.01f) continue
            val found = ticks.binarySearch(now.toInt())
            val i = (if (found >= 0) found else -found - 2).coerceIn(0, ticks.size - 1)
            val j = minOf(i + 1, ticks.size - 1)
            val k = if (i == j) 0f else ((now - ticks[i]) / (ticks[j] - ticks[i])).coerceIn(0f, 1f)
            val at = scene.at.add(actor.at(i).lerp(actor.at(j), k.toDouble()))
            fun turn(part: Int) = Mth.rotLerp(k, Mth.unpackDegrees(actor.rest(i, part)), Mth.unpackDegrees(actor.rest(j, part)))
            for ((slot, equipment) in Scenes.SLOTS.withIndex()) {
                val thing = actor.rest(i, 4 + slot).toInt()
                actor.body.setItemSlot(equipment, actor.told.things.getOrNull(thing) ?: net.minecraft.world.item.ItemStack.EMPTY)
            }
            // What was taken is seen as it was, in the hand that took it.
            val loot = thefts.firstOrNull { it.actor == n && now >= it.tick - 14 && now < it.tick + 80 }
            loot?.let { actor.body.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, it.item) }
            val state = Rents.figure(actor.body, at, actor.told.face.orElse(null).takeIf { known(n) > 0f }) as? LivingEntityRenderState ?: continue
            state.bodyRot = turn(0)
            state.yRot = Mth.wrapDegrees(turn(1) - turn(0))
            state.xRot = turn(2)
            state.walkAnimationPos = Mth.lerp(k, actor.walked[i], actor.walked[j]) * 1.6f
            state.walkAnimationSpeed = ((actor.walked[j] - actor.walked[i]) * 3.2f).coerceAtMost(1f)
            state.lightCoords = LightCoordsUtil.getLightCoords(level, BlockPos.containing(at.add(0.0, 0.5, 0.0)))
            var dying = i
            while (dying > 0 && actor.marked(dying, Scenes.DEAD) && actor.marked(dying - 1, Scenes.DEAD)) dying--
            state.deathTime = if (actor.marked(i, Scenes.DEAD)) (now - ticks[dying]).coerceIn(0f, 20f) else 0f
            if (state is HumanoidRenderState) state.isCrouching = actor.marked(i, Scenes.CROUCHED)
            if (actor.marked(i, Scenes.CROUCHED)) state.pose = Pose.CROUCHING
            if (state is ArmedEntityRenderState && actor.marked(i, Scenes.SWUNG)) {
                var from = i
                while (from > 0 && actor.marked(from - 1, Scenes.SWUNG)) from--
                state.attackTime = ((now - ticks[from]) / 6f).mod(1f)
            }
            Casts.draw(poses, collector, view, state, at, Casts.Look(grown = there, known = known(n), tall = actor.body.bbHeight, loot = loot != null))
        }
    }
}
