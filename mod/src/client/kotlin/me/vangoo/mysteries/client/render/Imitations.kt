package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.net.payload.TowerPayload.Made
import me.vangoo.mysteries.net.payload.TowerPayload.Made.End
import me.vangoo.mysteries.net.payload.TowerPayload.Making
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.CameraType
import net.minecraft.client.Minecraft
import net.minecraft.client.model.Model
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.util.LightCoordsUtil
import net.minecraft.util.Mth
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.Mannequin
import net.minecraft.world.phys.Vec3
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * A power put together between a Polymath's palms, as everybody sees it (plan, §7.7; server: `whitetower/abilities/Imitation`).
 *
 * | share of the time | |
 * |---|---|
 * | 0 → [DOLL] | a small cast of whoever it was taken from stands before the brow |
 * | → [Making.WHOLE] | it comes apart into the pieces of the sign; they circle down between the palms and sit one by one, bare plaster |
 * | → 1 | the draft takes on its colour; brass seams stay where the pieces met. A last piece that sits crooked will not lie still |
 * | then | it goes the way it was made to go ([Made.End]), and its seams are the last to fade |
 *
 * Before one's own eyes it all happens low, under the crosshair.
 */
object Imitations {

    private class Work(val told: Making, val doll: LivingEntity?) {
        val part = Dismantle.sign(told.power)
        val n = part.pieces.size
        var age = 0
        /** What came of it, and where it stood then. */
        var made: Made? = null
        var from = Vec3.ZERO
        var since = 0

        /** When the [i]-th piece is in its place. */
        fun arrives(i: Int) = told.ticks * (DOLL + (Making.WHOLE - DOLL) * (i + 1) / n)
    }

    /** How the arms of somebody at it are held this frame. */
    class Held(val much: Float, val time: Float)

    private val HELD: RenderStateDataKey<Held> = RenderStateDataKey.create { "mysteries_above:assembling" }

    private val works = HashMap<Int, Work>()
    /** Those already out of the hands: the next one may be begun meanwhile. */
    private val gone = ArrayList<Work>()

    fun accept(payload: Making) {
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val doll = payload.source.orElse(null)?.let { from ->
            if (from.type == EntityTypes.PLAYER) Mannequin.create(EntityTypes.MANNEQUIN, level) else from.type.create(level, EntitySpawnReason.LOAD) as? LivingEntity
        }
        works[payload.caster] = Work(payload, doll)
        level.getEntity(payload.caster)?.let { Readings.sound(ModSounds.PAGE_RUSTLE, it.eyePosition, 0.7f, 0.8f) }
    }

    fun accept(payload: Made) {
        val work = works.remove(payload.caster) ?: return
        work.made = payload
        val caster = Minecraft.getInstance().level?.getEntity(payload.caster) as? LivingEntity
        work.from = caster?.let { palms(it, 1f) } ?: payload.at
        gone += work
        val (sound, pitch) = when (payload.end) {
            End.OUT, End.OTHER, End.ASKEW, End.INWARD -> ModSounds.BRASS_TOLL to if (work.told.crooked) 0.55f else 1.5f
            End.CRUMBLED, End.STRUCK -> ModSounds.PLASTER_CRACK to 0.9f
            End.LATE -> ModSounds.BRASS_TOLL to 0.4f
            End.BACK -> ModSounds.DUST_RUN to 1.2f
            End.WRITTEN -> ModSounds.PAGE_RUSTLE to 1f
        }
        Readings.sound(sound, work.from, 0.5f, pitch)
    }

    fun clear() {
        works.clear()
        gone.clear()
    }

    fun tick() {
        val mc = Minecraft.getInstance()
        works.entries.removeIf { (id, it) -> ++it.age > it.told.ticks + 20 || mc.level?.getEntity(id) == null }
        for ((id, it) in works) {
            val at = mc.level?.getEntity(id)?.eyePosition ?: continue
            for (i in 0 until it.n) if (it.arrives(i).toInt() == it.age) Readings.sound(ModSounds.PIECE_CLICK, at, 0.7f, if (it.told.crooked && i == it.n - 1) 0.5f else 0.9f + i * 0.09f)
        }
        gone.removeAll { ++it.since > if (it.made?.end == End.LATE) Made.LATE + OUT else OUT }
    }

    // ── The body ────────────────────────────────────────────────────────────

    internal fun extract(entity: LivingEntity, state: LivingEntityRenderState, partial: Float) {
        val now = works[entity.id]
        val last = if (now == null) gone.lastOrNull { it.told.caster == entity.id } else null
        val much = when {
            now != null -> smooth((now.age + partial) / 6f)
            last != null -> 1 - smooth((last.since + partial) / 7f)
            else -> 0f
        }
        state.setData(HELD, if (much <= 0f) null else Held(much, (now ?: last)!!.let { it.age + it.since } + partial))
    }

    /** Both arms before the chest, palms to each other, busy. */
    internal fun bend(model: Model<*>, state: Any?) {
        val held = (state as? LivingEntityRenderState)?.getData(HELD) ?: return
        val root = model.root()
        for ((name, side) in listOf("right_arm" to -1f, "left_arm" to 1f)) {
            if (!root.hasChild(name)) continue
            val arm = root.getChild(name)
            val busy = 0.09f * sin(held.time * 0.7f + side)
            arm.xRot = Mth.lerp(held.much, arm.xRot, -1.15f + busy)
            arm.yRot = Mth.lerp(held.much, arm.yRot, side * (0.32f + busy * 0.6f))
            arm.zRot = Mth.lerp(held.much, arm.zRot, 0f)
        }
    }

    private fun mine(id: Int): Boolean = Minecraft.getInstance().let { id == it.player?.id && it.options.cameraType == CameraType.FIRST_PERSON }

    /** Between the palms; low before the eyes of whoever they belong to. */
    private fun palms(body: LivingEntity, partial: Float): Vec3 {
        if (mine(body.id)) {
            val look = body.getViewVector(partial)
            val plane = Facing(look, Vec3.ZERO)
            return body.getEyePosition(partial).add(look.scale(1.15)).add(plane.up.scale(-0.44))
        }
        val yaw = Mth.rotLerp(partial, body.yBodyRotO, body.yBodyRot) * Mth.DEG_TO_RAD
        return body.getPosition(partial).add(Vec3(-sin(yaw).toDouble(), 0.0, cos(yaw).toDouble()).scale(0.42 + body.bbWidth * 0.5)).add(0.0, body.bbHeight * 0.7, 0.0)
    }

    private fun size(id: Int) = if (mine(id)) 0.4f else 0.52f

    // ── The look of it ──────────────────────────────────────────────────────

    fun submit(context: LevelRenderContext) {
        if (works.isEmpty() && gone.isEmpty()) return
        val mc = Minecraft.getInstance()
        val partial = mc.deltaTracker.getGameTimeDeltaPartialTick(false)
        for ((id, it) in works) (mc.level?.getEntity(id) as? LivingEntity)?.let { body -> making(context, body, it, partial) }
        for (it in gone) made(context, it, it.made ?: continue, partial)
    }

    private fun making(context: LevelRenderContext, body: LivingEntity, work: Work, partial: Float) {
        val age = work.age + partial
        val ticks = work.told.ticks.toFloat()
        val at = palms(body, partial)
        val own = mine(body.id)
        // Whoever it was taken from comes to mind, right before the brow, and goes to pieces.
        val brow = if (own) at.add(0.0, 0.34, 0.0) else body.getEyePosition(partial).add(body.getViewVector(partial).scale(0.62)).add(0.0, 0.12, 0.0)
        doll(context, work, brow, age, ticks, if (own) 0.3f else 0.46f)
        val size = size(body.id)
        val colour = smooth((age / ticks - Making.WHOLE) / 0.16f)
        val collector = context.submitNodeCollector()
        val offset = brow.subtract(at)
        Readings.facing(context, at, true) { poses, light ->
            poses.scale(size, size, size)
            Dismantle.pieces(poses, collector, work.part, light, { i ->
                val seated = age - work.arrives(i)
                maxOf(0.75f * (1 - colour), 0.9f * (1 - (seated / 5f).coerceIn(0f, 1f)) * (if (seated > 0) 1f else 0f))
            }) { i, m ->
                val set = work.arrives(i)
                val t = ((age - set + FLIGHT) / FLIGHT).coerceIn(0f, 1f)
                val k = t * t * (3 - 2 * t)
                val away = 1 - k
                // Down from the brow and round, ever closer, and in with a small jolt.
                val turn = i * 2.4f + age * 0.22f
                poses.translate(
                    m.x + cos(turn) * 0.95f * away, m.y + (sin(turn) * 0.35f + offset.y.toFloat() / size * 0.8f) * away,
                    sin(turn * 1.3f) * 0.5f * away - 0.06f * sin(((age - set) / 3f).coerceIn(0f, 1f) * 3.1416f),
                )
                poses.mulPose(Axis.ZP.rotationDegrees((150f + i * 40) * away))
                poses.mulPose(Axis.YP.rotationDegrees(220f * away))
                if (work.told.crooked && i == work.n - 1) crooked(poses, age - set)
                // It grows out of what the doll went to.
                val s = smooth(t / 0.25f)
                poses.scale(s, s, s)
            }
            val seamed = smooth((age / ticks - Making.WHOLE + 0.1f) / 0.12f)
            if (seamed > 0f) work.part.seams(work.told.seams * seamed).submit(poses, collector, RenderTypes.entityCutout(Plaster.BRASS), light, white = SHINE)
        }
    }

    /** It is in, and it is not right: it stands off its place and jerks. */
    private fun crooked(poses: PoseStack, since: Float) {
        val off = smooth(since / 3f)
        val jerk = if ((since * 0.5f).toInt() % 3 == 0) sin(since * 4f) else 0f
        poses.translate(0.09f * off, 0.07f * off, 0.06f * off)
        poses.mulPose(Axis.ZP.rotationDegrees((24f + 7f * jerk) * off))
        poses.mulPose(Axis.YP.rotationDegrees(20f * off))
    }

    private fun doll(context: LevelRenderContext, work: Work, at: Vec3, age: Float, ticks: Float, tall: Float) {
        val body = work.doll ?: return
        val here = Dismantle.back(age / 4f) * (1 - smooth((age - ticks * DOLL) / 5f))
        if (here <= 0.02f) return
        val state = Rents.figure(body, at, work.told.source.flatMap { it.face }.orElse(null)) as? LivingEntityRenderState ?: return
        state.lightCoords = LightCoordsUtil.FULL_BRIGHT
        state.bodyRot = 0f
        state.yRot = 0f
        state.xRot = 0f
        val height = maxOf(body.bbHeight, body.bbWidth)
        val fit = tall / height * here
        val view = context.levelState().cameraRenderState
        val to = view.pos.subtract(at)
        val poses = context.poseStack()
        poses.pushPose()
        poses.translate(-to.x, -to.y, -to.z)
        poses.mulPose(Axis.YP.rotation(atan2(to.x, to.z).toFloat() + 0.5f * sin(age * 0.12f)))
        poses.translate(0f, -tall * 0.5f, 0f)
        poses.scale(fit, fit, fit)
        Casts.put(poses, context.submitNodeCollector(), view, state, Casts.Look(grown = 1f, known = 0f, tall = height))
        poses.popPose()
    }

    private fun made(context: LevelRenderContext, work: Work, made: Made, partial: Float) {
        val mc = Minecraft.getInstance()
        val since = work.since + partial
        val late = made.end == End.LATE
        // A late one hangs where it was made, and then goes as any other.
        val t = if (late) since - Made.LATE else since
        val waiting = late && t < 0
        val way = Vec3.directionFromRotation(made.pitch, made.yaw)
        val caster = mc.level?.getEntity(made.caster) as? LivingEntity
        val flies = made.end == End.OUT || made.end == End.ASKEW || made.end == End.OTHER || late
        val go = if (waiting) 0f else t.coerceAtLeast(0f)
        val swap = if (made.end == End.OTHER) smooth(go / 7f) else 0f
        val fly = if (made.end == End.OTHER) (go - 6).coerceAtLeast(0f) else go
        val collector = context.submitNodeCollector()
        var at = work.from
        var size = size(made.caster)
        var white = 0f
        var turn = 0f
        when {
            flies -> {
                at = at.add(way.scale((1.5 * smooth(fly / 9f) + 0.05 * fly)))
                size *= (1 + 0.5f * smooth(fly / 7f))
                white = 0.7f * smooth((fly - 2) / 5f)
            }
            made.end == End.INWARD -> {
                // It turns about, and there is nobody else before it.
                turn = 180f * smooth(go / 5f)
                val chest = caster?.let { if (mine(it.id)) it.getEyePosition(partial).add(0.0, -0.5, 0.0) else it.getPosition(partial).add(0.0, it.bbHeight * 0.68, 0.0) } ?: at
                val rush = ((go - 5) / 6f).coerceIn(0f, 1f).let { it * it }
                at = at.lerp(chest, rush.toDouble())
                size *= 1 - 0.75f * rush
                if (go > 11) Crimes.chips(context, chest, go - 11, if (caster != null && mine(caster.id)) 0 else 14, made.caster.toLong())
            }
            made.end == End.WRITTEN -> caster?.let {
                val yaw = it.yBodyRot * Mth.DEG_TO_RAD
                val hand = if (mine(it.id)) at.add(Vec3(-cos(yaw).toDouble(), 0.0, -sin(yaw).toDouble()).scale(0.4)).add(0.0, -0.2, 0.0) else at.add(Vec3(-cos(yaw).toDouble(), 0.0, -sin(yaw).toDouble()).scale(0.35)).add(0.0, -0.25, 0.0)
                val k = smooth((go - 3) / 14f)
                at = at.lerp(hand, k.toDouble())
                size *= 1 - 0.8f * k
            }
            made.end == End.BACK -> { size *= 1 - smooth(go / 12f); white = smooth(go / 8f) * 0.8f }
        }
        val left = when {
            flies -> 1 - smooth((fly - 5) / 6f)
            made.end == End.INWARD -> 1 - smooth((go - 10) / 2f)
            made.end == End.WRITTEN -> 1 - smooth((go - 14) / 5f)
            else -> 1f
        }
        // The seams outlast what they held together.
        val seamsLeft = if (flies) 1 - smooth((fly - 9) / 6f) else if (made.end == End.CRUMBLED || made.end == End.STRUCK) 1 - smooth(go / 3f) else left
        val scattered = made.end == End.CRUMBLED || made.end == End.STRUCK
        val part = if (swap > 0.5f && made.other.isNotEmpty()) Dismantle.sign(made.other) else work.part
        val floor = caster?.let { (work.from.y - it.getPosition(partial).y).toFloat() / size } ?: 2f
        Readings.facing(context, at, true) { poses, light ->
            poses.scale(size, size, size)
            if (turn != 0f) poses.mulPose(Axis.YP.rotationDegrees(turn))
            if (swap > 0f && swap < 1f) poses.mulPose(Axis.YP.rotationDegrees(if (swap < 0.5f) 180f * swap else 180f * swap - 180f))
            if (made.end == End.ASKEW) poses.mulPose(Axis.ZP.rotationDegrees(-70f * smooth(fly / 8f)))
            if (waiting) {
                val shake = 0.03f + 0.05f * smooth((since - Made.LATE * 0.5f) / (Made.LATE * 0.5f))
                poses.translate(shake * sin(since * 2.1f), shake * sin(since * 2.7f + 1), 0f)
            }
            if (left > 0.01f) Dismantle.pieces(poses, collector, part, light, { white + if (scattered) 0.45f else 0f }) { i, m ->
                poses.translate(m.x, m.y, m.z)
                if (scattered) {
                    // Out of the hands with a blow, or simply down.
                    val out = if (made.end == End.STRUCK) 0.17f else 0.035f
                    val a = i * 2.4f + 0.6f
                    val down = -0.028f * go * go + (if (made.end == End.STRUCK) 0.12f * go else 0f)
                    val lies = down + m.y < -floor + 0.1f
                    val roll = if (lies) 90f else go * (14f + i * 5)
                    val far = out * minOf(go, 11f)
                    poses.translate(cos(a) * far, maxOf(down, -floor + 0.1f - m.y), sin(a) * far)
                    poses.mulPose(Axis.XP.rotationDegrees(roll))
                    poses.mulPose(Axis.ZP.rotationDegrees(i * 61f * smooth(go / 8f)))
                    val s = 1 - smooth((go - OUT + 9) / 8f)
                    poses.scale(s, s, s)
                } else {
                    if (work.told.crooked && i == work.n - 1 && swap < 0.5f) crooked(poses, 10f + since)
                    poses.scale(left, left, left)
                }
            }
            if (seamsLeft > 0.02f && !scattered) {
                part.seams(work.told.seams * seamsLeft).submit(poses, collector, RenderTypes.entityCutout(Plaster.BRASS), light, white = SHINE)
            }
        }
    }

    /** What share of the time the doll stands. */
    private const val DOLL = 0.18f
    /** Ticks a piece is on its way. */
    private const val FLIGHT = 9f
    private const val OUT = 26
    /** Polished: a seam is thin, and has to be told from what it holds. */
    private const val SHINE = 0.22f
}
