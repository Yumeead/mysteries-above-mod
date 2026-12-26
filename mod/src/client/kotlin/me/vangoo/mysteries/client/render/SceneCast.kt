package me.vangoo.mysteries.client.render

import me.vangoo.mysteries.net.payload.ScenePayload
import me.vangoo.mysteries.pathways.whitetower.Scenes
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState
import net.minecraft.client.renderer.entity.state.HumanoidRenderState
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.core.BlockPos
import net.minecraft.util.LightCoordsUtil
import net.minecraft.util.Mth
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.component.ResolvableProfile
import net.minecraft.world.entity.decoration.Mannequin
import net.minecraft.world.phys.Vec3

/**
 * The bodies of a [ScenePayload], stood in plaster as they stood at any moment of it: whoever plays a scene moves the clock
 * and calls [submit]. Shared by the reconstruction and by the last sight of the dead. [episodes] are the stretches the
 * scene is put together of: between two of them a cast falls and rises again where it is next.
 */
internal class SceneCast(val scene: ScenePayload, level: ClientLevel, private val episodes: List<IntRange> = listOf(0..scene.length)) {

    class Actor(val body: LivingEntity, val told: ScenePayload.Actor) {
        /** How far it had walked by each frame: legs follow the way and not the clock, so they go backwards with it. */
        val walked = FloatArray(told.ticks.size)
        init {
            for (i in 1 until walked.size) walked[i] = walked[i - 1] + told.place(i).subtract(told.place(i - 1)).horizontalDistance().toFloat()
        }
        fun rest(i: Int, k: Int): Byte = told.rest[i * ScenePayload.REST + k]
        fun marked(i: Int, mark: Int) = told.marks(i) and mark != 0
    }

    /**
     * How one cast is to look: [known], how much of its own colour it has got back, with a [face] if it is a person;
     * [held], how far the brass of a gaze has climbed it; [blurred]: it hides from divination.
     */
    class Guise(val known: Float = 0f, val face: ResolvableProfile? = null, val held: Float = 0f, val blurred: Boolean = false, val current: Pair<Currents.Flow, Float>? = null)

    /** A body at one moment: [run] and [frame] of its way, how much of it stands, and where. */
    class Pose(val run: IntRange, val frame: Int, val share: Float, val grown: Float, val at: Vec3)

    val actors: List<Actor?> = scene.actors.map { told ->
        val body = if (told.type == EntityTypes.PLAYER) Mannequin.create(EntityTypes.MANNEQUIN, level) else told.type.create(level, EntitySpawnReason.COMMAND) as? LivingEntity
        if (body == null || told.ticks.isEmpty()) null else Actor(body, told)
    }

    /** Where actor [n] is and looks at [now]: place, turn of the head, pitch. */
    fun eye(n: Int, now: Float): Triple<Vec3, Float, Float>? {
        val actor = actors.getOrNull(n) ?: return null
        val pose = pose(n, now) ?: return null
        fun turn(part: Int) = turn(actor, pose, part)
        return Triple(pose.at, turn(1), turn(2))
    }

    private fun turn(actor: Actor, pose: Pose, part: Int): Float =
        Mth.rotLerp(pose.share, Mth.unpackDegrees(actor.rest(pose.frame, part)), Mth.unpackDegrees(actor.rest(minOf(pose.frame + 1, pose.run.last), part)))

    /** How actor [n] stands at [now], or `null`: not there. */
    fun pose(n: Int, now: Float): Pose? {
        val told = actors.getOrNull(n)?.told ?: return null
        var best: IntRange? = null
        var grown = 0f
        for ((k, run) in told.runs.withIndex()) {
            val (from, to) = told.ticks[run.first] to told.ticks[run.last]
            if (now < from - FALL || now > to + FALL) continue
            /** The neighbour in the next episode: near enough, it does not fall to the ground on the way there. */
            fun floor(other: IntRange?, mine: Int, its: Int) = if (other != null && told.place(mine).distanceTo(told.place(its)) < NEAR) KNEES else 0f
            val rise = if (episodes.any { from - it.first in 0..SLACK }) told.runs.getOrNull(k - 1).let { floor(it, run.first, it?.last ?: 0) }.let { it + (1 - it) * smooth((now - from + FALL) / FALL) } else smooth((now - from) / 6f)
            val fall = if (episodes.any { it.last - to in 0..SLACK }) told.runs.getOrNull(k + 1).let { floor(it, run.last, it?.first ?: 0) }.let { it + (1 - it) * smooth((to + FALL - now) / FALL) } else smooth((to - now) / 6f)
            val both = minOf(rise, fall)
            if (both > grown) { grown = both; best = run }
        }
        val run = best ?: return null
        val time = now.coerceIn(told.ticks[run.first].toFloat(), told.ticks[run.last].toFloat())
        val i = told.frame(run, time)
        val j = minOf(i + 1, run.last)
        val share = if (i == j) 0f else ((time - told.ticks[i]) / (told.ticks[j] - told.ticks[i])).coerceIn(0f, 1f)
        return Pose(run, i, share, grown, scene.at.add(told.place(i).lerp(told.place(j), share.toDouble())))
    }

    /** [open] 0 → 1 of them all; [skip] is not drawn; [yields]: what comes too near the eye crumbles before it. */
    fun submit(context: LevelRenderContext, now: Float, open: Float, skip: Int = -1, yields: Boolean = false, guise: (Int) -> Guise = { Guise() }) {
        val level = Minecraft.getInstance().level ?: return
        val view = context.levelState().cameraRenderState
        val poses = context.poseStack()
        val collector = context.submitNodeCollector()
        val thefts = scene.moments.filter { it.kind == Scenes.Kind.TOOK.ordinal }
        for ((n, actor) in actors.withIndex()) {
            if (actor == null || n == skip) continue
            val pose = pose(n, now) ?: continue
            val (i, at) = pose.frame to pose.at
            if (actor.marked(i, Scenes.UNSEEN)) continue
            val look = guise(n)
            var there = open * pose.grown
            if (yields) there *= smooth((at.subtract(view.pos).horizontalDistance().toFloat() - 0.4f) / 0.6f)
            if (look.blurred) there *= 0.66f + 0.07f * kotlin.math.sin(now * 0.11f + n)
            if (there <= 0.01f) continue
            val j = minOf(i + 1, pose.run.last)
            for ((slot, equipment) in Scenes.SLOTS.withIndex()) {
                val thing = actor.rest(i, 4 + slot).toInt()
                actor.body.setItemSlot(equipment, actor.told.things.getOrNull(thing)?.takeIf { !look.blurred } ?: ItemStack.EMPTY)
            }
            // What was taken is seen as it was, in the hand that took it.
            val loot = thefts.firstOrNull { it.actor == n && now >= it.tick + IN_HAND && now < it.tick + 90 && !look.blurred }
            loot?.let { actor.body.setItemSlot(EquipmentSlot.MAINHAND, it.item) }
            val state = Rents.figure(actor.body, at, look.face.takeIf { look.known > 0f }) as? LivingEntityRenderState ?: continue
            state.bodyRot = turn(actor, pose, 0)
            state.yRot = Mth.wrapDegrees(turn(actor, pose, 1) - state.bodyRot)
            state.xRot = turn(actor, pose, 2)
            state.walkAnimationPos = Mth.lerp(pose.share, actor.walked[i], actor.walked[j]) * 1.6f
            state.walkAnimationSpeed = ((actor.walked[j] - actor.walked[i]) * 3.2f).coerceAtMost(1f)
            state.lightCoords = LightCoordsUtil.getLightCoords(level, BlockPos.containing(at.add(0.0, 0.5, 0.0)))
            var dying = i
            while (dying > pose.run.first && actor.marked(dying, Scenes.DEAD) && actor.marked(dying - 1, Scenes.DEAD)) dying--
            state.deathTime = if (actor.marked(i, Scenes.DEAD)) (now - actor.told.ticks[dying]).coerceIn(0f, 20f) else 0f
            if (state is HumanoidRenderState) state.isCrouching = actor.marked(i, Scenes.CROUCHED)
            if (actor.marked(i, Scenes.CROUCHED)) state.pose = net.minecraft.world.entity.Pose.CROUCHING
            if (state is ArmedEntityRenderState && actor.marked(i, Scenes.SWUNG)) {
                var from = i
                while (from > pose.run.first && actor.marked(from - 1, Scenes.SWUNG)) from--
                state.attackTime = ((now - actor.told.ticks[from]) / 6f).mod(1f)
            }
            val tall = actor.body.bbHeight
            look.current?.let { (flow, age) -> Currents.put(state, flow, age) }
            Casts.draw(poses, collector, view, state, at, Casts.Look(grown = there, known = look.known, tall = tall, loot = loot != null && there > 0.5f))
            if (look.held <= 0f) continue
            // A second cast over the first, poured of brass from the feet up.
            poses.pushPose()
            poses.translate(at.x - view.pos.x, at.y - view.pos.y - tall * 0.012, at.z - view.pos.z)
            poses.scale(1.03f, 1.03f, 1.03f)
            Casts.put(poses, collector, view, state, Casts.Look(grown = look.held * there, tall = tall, tint = BRASS))
            poses.popPose()
        }
    }

    companion object {
        /** Plaster under it comes out as brass. */
        const val BRASS = 0xE0A94A
        /** A thing taken is shown over the chest first, and is in the hand this long after. */
        const val IN_HAND = 13
        private const val FALL = 8f
        private const val SLACK = 4
        private const val NEAR = 3.0
        /** How much of a cast is left standing between two episodes it is in. */
        private const val KNEES = 0.3f
    }
}
