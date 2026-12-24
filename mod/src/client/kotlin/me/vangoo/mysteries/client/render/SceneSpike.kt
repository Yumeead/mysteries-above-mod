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

    private class Actor(val body: LivingEntity, val told: ScenePayload.Actor) {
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

    private class Shown(val scene: ScenePayload, val actors: List<Actor?>) {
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
        val actors = payload.actors.map { told ->
            val body = if (told.type == EntityTypes.PLAYER) Mannequin.create(EntityTypes.MANNEQUIN, level) else told.type.create(level, EntitySpawnReason.COMMAND) as? LivingEntity
            if (body == null || told.ticks.isEmpty()) null else Actor(body, told)
        }
        shown = Shown(payload, actors)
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
        val thefts = s.scene.moments.filter { it.kind == Scenes.Kind.TOOK.ordinal }
        for ((n, actor) in s.actors.withIndex()) {
            if (actor == null) continue
            val ticks = actor.told.ticks
            // It walks into the circle out of dust and out of it into dust.
            val there = open * smooth((now - ticks.first()) / 6f + if (ticks.first() < 6) 1f else 0f) * smooth((ticks.last() - now) / 6f + if (ticks.last() > s.scene.length - 6) 1f else 0f)
            if (there <= 0.01f) continue
            val found = ticks.binarySearch(now.toInt())
            val i = (if (found >= 0) found else -found - 2).coerceIn(0, ticks.size - 1)
            val j = minOf(i + 1, ticks.size - 1)
            val k = if (i == j) 0f else ((now - ticks[i]) / (ticks[j] - ticks[i])).coerceIn(0f, 1f)
            val at = s.scene.at.add(actor.at(i).lerp(actor.at(j), k.toDouble()))
            fun turn(part: Int) = Mth.rotLerp(k, Mth.unpackDegrees(actor.rest(i, part)), Mth.unpackDegrees(actor.rest(j, part)))
            for ((slot, equipment) in Scenes.SLOTS.withIndex()) {
                val thing = actor.rest(i, 4 + slot).toInt()
                actor.body.setItemSlot(equipment, actor.told.things.getOrNull(thing) ?: net.minecraft.world.item.ItemStack.EMPTY)
            }
            // What was taken is seen as it was, in the hand that took it.
            val loot = thefts.firstOrNull { it.actor == n && now >= it.tick - 14 && now < it.tick + 80 }
            loot?.let { actor.body.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, it.item) }
            val state = Rents.figure(actor.body, at, null) as? LivingEntityRenderState ?: continue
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
            Casts.draw(poses, collector, view, state, at, Casts.Look(grown = there, tall = actor.body.bbHeight, loot = loot != null))
        }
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
