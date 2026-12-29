package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import me.vangoo.mysteries.ability.context.Fizzle
import me.vangoo.mysteries.client.hud.HintHud
import me.vangoo.mysteries.client.net.sendToServer
import me.vangoo.mysteries.client.render.Waters.Companion.ease
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.HintPayload
import me.vangoo.mysteries.net.payload.SwingPayload
import me.vangoo.mysteries.net.payload.TyrantShape
import me.vangoo.mysteries.pathways.tyrant.Anger
import me.vangoo.mysteries.pathways.tyrant.Blades
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.fabricmc.fabric.api.event.client.player.ClientPreAttackCallback
import net.fabricmc.fabric.api.event.player.UseItemCallback
import net.minecraft.client.Minecraft
import net.minecraft.client.model.Model
import net.minecraft.client.model.geom.ModelPart
import net.minecraft.client.model.player.PlayerModel
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.AbstractClientPlayer
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.entity.RenderLayerParent
import net.minecraft.client.renderer.entity.layers.RenderLayer
import net.minecraft.client.renderer.entity.state.AvatarRenderState
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.chat.Component
import net.minecraft.util.LightCoordsUtil
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.HumanoidArm
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.player.PlayerModelType
import net.minecraft.world.item.BlockItem
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.EntityHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.CollisionContext
import org.joml.Matrix4f
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * The anger of a Folk of Rage as a body shows it ([Anger]): water winds itself round the body, one coil for every stage of it,
 * for anybody to count. Drops shiver on the ground at the feet; then they go up; then the surf runs round the feet and the eyes burn. Let out, it swells the muscles, and before a crushing blow the water gathers on
 * the fist. Each of these comes and goes by degrees, whatever the server says at once.
 *
 * And the Raging Blow itself: a crest torn from the fist, bent air before it, that comes down, breaks and soaks away.
 */
object Rages {

    /** [heat]: 0 → 3 as the anger goes up; [rage] and [charge]: 0 → 1; [since]: ticks since it was let out. */
    private class Mood(val body: Int) {
        var heat = 0f
        var rage = 0f
        var charge = 0f
        /** Ticks since it last went up a stage. */
        var risen = LONG_AGO
        var stage = 0
        var since = LONG_AGO
        var raging = false
        var charged = false
        var debt = 0f
    }

    /** A drop that has come out of the ground at the feet. [wait]: how long it only shivers; [climb]: how high it goes then, 0: it never does. */
    private class Bead(var at: Vec3, val floor: Double, val body: Int, val size: Double, val wait: Int, val climb: Double, val seed: Int) {
        var was = at
        var age = 0
        var drawn = false
    }

    private class Blow(val told: TyrantShape.Blow, val reach: Double, val wall: Boolean, val floor: Double?, val seed: Int) { var age = 0 }

    private class Shown(val heat: Float, val rage: Float, val since: Float, val time: Float)

    private val moods = HashMap<Int, Mood>()
    private val beads = ArrayList<Bead>()
    private val blows = ArrayList<Blow>()
    private var hinted = 0

    /** Whether any blow bends the air this frame. */
    val bending: Boolean get() = blows.any { it.age <= BENDS }

    fun install() {
        // A crushing blow leaves the fist, and a blade of wind the forearm, whether or not there is anybody within its reach; of one who is, vanilla tells the server.
        ClientPreAttackCallback.EVENT.register { client, player, clicks ->
            if (clicks > 0 && client.hitResult !is EntityHitResult && (Anger.of(player).charged || Blades.of(player) > 0)) ModChannels.SWING.sendToServer(SwingPayload)
            false
        }
        UseItemCallback.EVENT.register { player, level, hand ->
            if (!level.isClientSide || !Anger.tooFine(player, player.getItemInHand(hand))) return@register InteractionResult.PASS
            if (hinted == 0) HintHud.accept(HintPayload(Fizzle.SPARK, Component.literal(Anger.UNSTEADY)))
            hinted = 30
            InteractionResult.FAIL
        }
    }

    fun accept(payload: TyrantShape.Blow) {
        val level = Minecraft.getInstance().level ?: return
        fun hit(to: Vec3, from: Vec3 = payload.from) = level.clip(ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()))
        val hit = hit(payload.from.add(payload.way.scale(TyrantShape.Blow.REACH)))
        val water = Curtains.meets(payload.from, hit.location, payload.body)
        val wall = water == null && hit.type != HitResult.Type.MISS
        val reach = if (water != null || wall) ((water ?: hit.location).distanceTo(payload.from) - 0.25).coerceAtLeast(0.3) else TyrantShape.Blow.REACH + 0.3
        val end = payload.from.add(payload.way.scale(reach))
        val down = hit(end.add(0.0, -4.0, 0.0), end)
        blows += Blow(payload, reach, wall, down.location.y.takeIf { down.type != HitResult.Type.MISS }, payload.body * 7 + blows.size)
        moods[payload.body]?.charge = 0f
    }

    /** The heart strikes once: all the water about leaps up at the same moment, higher the nearer. */
    fun accept(payload: TyrantShape.Heart) {
        val level = Minecraft.getInstance().level ?: return
        val body = level.getEntity(payload.body) as? LivingEntity ?: return
        val r = level.random
        beads.removeIf { it.body == body.id }
        repeat(170) {
            val a = r.nextDouble() * 2 * PI
            val far = 0.5 + 4.5 * Math.sqrt(r.nextDouble())
            val (x, z) = body.x + cos(a) * far to body.z + sin(a) * far
            val floor = floor(level, x, body.y, z) ?: return@repeat
            Tides.fling(Vec3(x, floor + 0.04, z), Vec3(cos(a) * 0.015, 0.2 + 0.4 * (1 - far / 5.5) + 0.08 * r.nextDouble(), sin(a) * 0.015), floor, (1 + r.nextInt(2)) / 16.0)
            Damp.touch(level, x, z, body.y, 0.5f, false)
        }
        hearts += Heart(body.position()).also { it.floor = Tides.Ground(level, body.y) }
    }

    private class Heart(val at: Vec3) { var age = 0; lateinit var floor: Tides.Ground }
    private val hearts = ArrayList<Heart>()

    fun clear() {
        hearts.clear()
        moods.clear()
        beads.clear()
        blows.clear()
    }

    fun tick() {
        val level = Minecraft.getInstance().level ?: return clear()
        if (hinted > 0) hinted--
        for (player in level.bodies()) {
            val temper = Anger.of(player)
            if (temper.bits == 0 && player.id !in moods) continue
            val mood = moods.getOrPut(player.id) { Mood(player.id) }
            if (temper.stage > mood.stage) mood.risen = 0 else mood.risen++
            mood.stage = temper.stage
            mood.heat = toward(mood.heat, temper.stage.toFloat(), 0.07f)
            mood.rage = toward(mood.rage, if (temper.raging) 1f else 0f, if (temper.raging) 0.12f else 0.05f)
            mood.charge = toward(mood.charge, if (temper.charged) 1f else 0f, if (temper.charged) 0.2f else 0.34f)
            if (temper.raging && !mood.raging) mood.since = 0 else mood.since++
            if (temper.charged && !mood.charged) beads.forEach { if (it.body == player.id) it.drawn = true }
            mood.raging = temper.raging
            mood.charged = temper.charged
            if (mood.raging && mood.since == GASP) burst(level, player)
            if (player.isInWater) seethe(level, player, mood) else sweat(level, player, mood)
        }
        moods.values.removeIf { level.getEntity(it.body) == null || it.heat <= 0f && it.rage <= 0f && it.charge <= 0f }
        beads.removeIf { shiver(level, it) }
        for (blow in blows) wash(level, blow)
        blows.removeIf { ++it.age > SPENT }
        hearts.removeIf { ++it.age > 14 }
    }

    private fun toward(at: Float, to: Float, by: Float) = if (at < to) minOf(at + by, to) else maxOf(at - by, to)

    // ── What comes out of the ground ────────────────────────────────────────

    private fun sweat(level: ClientLevel, player: LivingEntity, mood: Mood) {
        val hot = maxOf(mood.heat, mood.rage * 2.4f)
        if (hot < 0.15f || player.isInvisible || player.isSpectator) return
        val own = own(player)
        val r = level.random
        mood.debt += hot * 0.75f + 0.5f
        while (mood.debt >= 1f) {
            mood.debt -= 1f
            val climbs = r.nextFloat() < (hot - 1.1f) * 0.75f
            // From one's own eyes the feet are out of sight: for them some of it goes up further off, before them.
            val ahead = own && climbs && r.nextFloat() < 0.6f
            val turn = if (ahead) Math.toRadians(player.yRot + 90.0) + (r.nextDouble() - 0.5) * 2.0 else r.nextDouble() * 2 * PI
            val far = if (ahead) 1.7 + 1.1 * r.nextDouble() else 0.3 + (0.75 + 0.2 * hot) * girth(player) * Math.sqrt(r.nextDouble())
            val (x, z) = player.x + cos(turn) * far to player.z + sin(turn) * far
            val floor = floor(level, x, player.y, z) ?: continue
            beads += Bead(Vec3(x, floor + 0.03, z), floor, player.id, (if (r.nextFloat() < 0.3f) 2 else 1) / 16.0, 6 + r.nextInt(10), if (climbs) (0.9 + 1.2 * r.nextDouble()) * (0.7 + 0.17 * hot) else 0.0, r.nextInt(1000))
            Damp.touch(level, x, z, player.y, 0.35f, false)
        }
    }

    private fun seethe(level: ClientLevel, player: LivingEntity, mood: Mood) {
        repeat((mood.heat + 2 * mood.rage).toInt()) {
            val turn = level.random.nextDouble() * 2 * PI
            level.addParticle(ParticleTypes.BUBBLE, player.x + cos(turn) * 0.6, player.y + 0.2 + level.random.nextDouble(), player.z + sin(turn) * 0.6, 0.0, 0.08, 0.0)
        }
    }

    private fun floor(level: ClientLevel, x: Double, y: Double, z: Double): Double? =
        level.clip(ClipContext(Vec3(x, y + 0.7, z), Vec3(x, y - 1.6, z), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty())).takeIf { it.type != HitResult.Type.MISS && !it.isInside }?.location?.y

    /** One tick of a drop; `true`: it is gone. */
    private fun shiver(level: ClientLevel, bead: Bead): Boolean {
        val mood = moods[bead.body]
        val body = level.getEntity(bead.body)
        bead.was = bead.at
        bead.age++
        val hot = mood?.let { maxOf(it.heat, 3 * it.rage) } ?: 0f
        if (bead.drawn && body != null) {
            // The water flies together to the fist.
            val to = Whips.grip(body, 1f)
            bead.at = bead.at.lerp(to, (0.18 + 0.12 * bead.age.coerceAtMost(4)).coerceAtMost(0.6))
            return bead.at.distanceTo(to) < 0.25
        }
        if (bead.climb == 0.0 || bead.age < bead.wait) {
            val hop = kotlin.math.abs(sin(bead.age * 1.9 + bead.seed)) * (0.02 + 0.03 * hot)
            bead.at = Vec3(bead.at.x + 0.012 * sin(bead.age * 2.3 + bead.seed), bead.floor + 0.03 + hop, bead.at.z + 0.012 * cos(bead.age * 2.7 + bead.seed))
            return bead.age > bead.wait + 16
        }
        val up = bead.at.y - bead.floor
        // The anger has gone out of it: it falls, as any drop does.
        if (hot < 1.2f) {
            bead.at = bead.at.add(0.0, -0.12 - 0.03 * (bead.age % 5), 0.0)
            return bead.at.y < bead.floor
        }
        val speed = (0.035 + 0.012 * hot) * ease((bead.age - bead.wait) / 8.0) * (1.1 - 0.7 * up / bead.climb)
        val round = body?.let { bead.at.subtract(it.position()) }?.let { Vec3(-it.z, 0.0, it.x).scale(0.012 * hot) } ?: Vec3.ZERO
        bead.at = bead.at.add(round.x, speed, round.z)
        return up > bead.climb
    }

    /** All of it is flung away at once. */
    private fun burst(level: ClientLevel, player: LivingEntity) {
        val r = level.random
        for (bead in beads) if (bead.body == player.id) Tides.fling(bead.at, bead.at.subtract(player.position()).multiply(1.0, 0.0, 1.0).let { if (it.lengthSqr() < 1e-4) Vec3.ZERO else it.normalize() }.scale(0.16 + 0.1 * r.nextDouble()).add(0.0, 0.14 + 0.2 * r.nextDouble(), 0.0), bead.floor, bead.size)
        beads.removeIf { it.body == player.id }
        if (player.isInWater) return
        repeat(60) {
            val a = r.nextDouble() * 2 * PI
            val out = Vec3(cos(a), 0.0, sin(a))
            Tides.fling(player.position().add(out.scale(0.7 * girth(player))).add(0.0, 0.15, 0.0), out.scale(0.08 + 0.16 * r.nextDouble()).add(0.0, 0.12 + 0.3 * r.nextDouble() * r.nextDouble(), 0.0), player.y - 1, 0.06 + 0.05 * r.nextDouble())
        }
        for (i in 0 until 40) for (far in listOf(0.4, 0.7, 1.0, 1.3)) Damp.touch(level, player.x + cos(i * PI / 20) * far, player.z + sin(i * PI / 20) * far, player.y, 0.6f, false)
    }

    // ── The body ────────────────────────────────────────────────────────────

    private val FURY: RenderStateDataKey<Shown> = RenderStateDataKey.create { "mysteries_above:fury" }

    @JvmStatic
    fun extract(entity: LivingEntity, state: LivingEntityRenderState, partial: Float) =
        state.setData(FURY, moods[entity.id]?.let { Shown(it.heat, it.rage, it.since + partial, state.ageInTicks) })

    /** A gasp, then fists flung down; swollen muscles for as long as it lasts, and a chest that heaves already before. */
    internal fun bend(model: Model<*>, state: Any?) {
        val how = (state as? LivingEntityRenderState)?.getData(FURY) ?: return
        val root = model.root()
        if (!root.hasChild("right_arm") || !root.hasChild("left_arm") || !root.hasChild("body")) return
        val hot = maxOf(ease(how.heat - 1.0), how.rage.toDouble()).toFloat()
        val gasp = (ease(how.since / 4.0) * (1 - ease((how.since - GASP) / 3.0))).toFloat() * how.rage.coerceAtLeast(if (how.since < GASP) 1f else 0f)
        val slam = (ease((how.since - GASP) / 3.0) * (1 - ease((how.since - GASP - 5) / 10.0))).toFloat() * how.rage
        val heave = sin(how.time * (0.28f + 0.14f * how.rage)) * 0.045f * hot
        val shake = sin(how.time * 2.6f) * 0.012f * hot
        for ((name, side) in listOf("right_arm" to 1f, "left_arm" to -1f)) root.getChild(name).let {
            it.zRot += side * (0.12f * hot + 0.35f * gasp + 0.45f * slam + heave)
            it.xRot += 0.55f * gasp - 0.25f * slam + side * shake
            it.xScale *= 1 + 0.17f * how.rage
            it.zScale *= 1 + 0.17f * how.rage
        }
        root.getChild("body").let {
            it.xScale *= 1 + 0.06f * how.rage + heave * 0.5f
            it.zScale *= 1 + 0.1f * how.rage + 0.12f * gasp + heave
        }
        if (root.hasChild("head")) root.getChild("head").let { head ->
            head.xRot += -0.5f * gasp + 0.3f * slam
            // Hair as in a wind that blows from below.
            if (head.hasChild("hat")) head.getChild("hat").let {
                it.yScale *= 1 + (0.05f + 0.03f * sin(how.time * 0.9f)) * hot
                it.zRot += 0.03f * hot * sin(how.time * 0.7f)
            }
        }
    }

    /** One's own hand before one's own eyes: it is drawn back with the gasp, and shakes. */
    @JvmStatic
    fun shake(poses: PoseStack) {
        val client = Minecraft.getInstance()
        val mood = moods[client.player?.id ?: return] ?: return
        val partial = client.deltaTracker.getGameTimeDeltaPartialTick(false)
        val since = (mood.since + partial).toDouble()
        val gasp = (ease(since / 4) * (1 - ease((since - GASP) / 4))).toFloat() * if (mood.raging) 1f else 0f
        val hot = maxOf(ease(mood.heat - 2.0).toFloat(), mood.rage)
        val time = (client.player!!.tickCount + partial).toDouble()
        poses.translate(0.004 * hot * sin(time * 2.7), 0.005 * hot * sin(time * 3.3) - 0.05 * gasp, 0.16 * gasp.toDouble())
        poses.mulPose(Axis.XP.rotationDegrees(14 * gasp))
    }

    /**
     * Water in one's own bare hand, in the space of that very [arm]: it runs along the skin, half sunk in it, goes behind the arm
     * and comes out again, and winds itself up on the knuckles. Laid over the picture of the hand it was only a sticker.
     */
    @JvmStatic
    fun hand(pose: PoseStack, collector: SubmitNodeCollector, light: Int, arm: ModelPart) {
        val player = Minecraft.getInstance().player ?: return
        val much = moods[player.id]?.charge?.takeIf { it > 0f } ?: return
        val right = arm.x < 0
        if (right != (player.mainArm == HumanoidArm.RIGHT)) return
        val round = onArm(player, right)
        pose.pushPose()
        arm.translateAndRotate(pose)
        whirl(pose, collector, light, player, much, if (right) 1 else -1, turns = 8.0, thick = 0.034) { q, a ->
            // The arm is four-sided, and so is the way round it; past its end the ring draws together to a point.
            round((q / 0.8).coerceAtMost(1.0), a, 1 - 0.86 * ease((q - 0.74) / 0.26))
        }
        pose.popPose()
    }

    /** With a [thing] in it the hand itself is not to be seen: the water runs from the grip up what it holds, in the space of that. */
    @JvmStatic
    fun grip(pose: PoseStack, collector: SubmitNodeCollector, light: Int, player: AbstractClientPlayer, thing: ItemStack) {
        val much = moods[player.id]?.charge?.takeIf { it > 0f } ?: return
        val turn = if (player.mainArm == HumanoidArm.RIGHT) 1 else -1
        val block = thing.item is BlockItem
        val round = onThing(thing)
        whirl(pose, collector, light, player, much, turn, turns = if (block) 8.0 else 5.5, thick = if (block) 0.034 else 0.021) { q, a -> round(q, a, 1.0) }
    }

    /** The way round one's own bare arm, in the space of it: how far down it (0 → 1), at what angle, how wide of the skin (1: on it). */
    internal fun onArm(player: AbstractClientPlayer, right: Boolean): (Double, Double, Double) -> Vec3 {
        // A slender arm is a pixel narrower, on its outer side.
        val slim = player.skin.model() == PlayerModelType.SLIM
        val heart = (if (slim) 0.03125 else 0.0625) * if (right) -1 else 1
        val lean = if (slim) 0.77 else 1.0
        return { q, a, wide -> (square(a, SKIN) * wide).let { r -> Vec3(heart + cos(a) * r * lean, 0.05 + 0.575 * q, sin(a) * r) } }
    }

    /** The same round a [thing] in the hand, from the grip up, in the space of that. */
    internal fun onThing(thing: ItemStack): (Double, Double, Double) -> Vec3 =
        // A block stands with its edge to the eye.
        if (thing.item is BlockItem) { q, a, wide -> (square(a, BLOCK) * wide).let { r -> Vec3(cos(a + PI / 4) * r, -0.2 + 0.36 * q, sin(a + PI / 4) * r) } }
        // Things are flat: wide across the blade, half sunk in its faces, and drawing together as it goes up.
        else { q, a, wide -> GRIP.add(BLADE.scale(-0.12 + 0.72 * q)).add(cos(a) * 0.026 * wide, 0.0, 0.0).add(ACROSS.scale(sin(a) * 0.1 * wide * (1 - 0.55 * q))) }

    /** How far the side of a square of half the width [half] is at angle [a], its corners rounded. */
    private fun square(a: Double, half: Double) = half / (cos(a).pow(4) + sin(a).pow(4)).pow(0.25)

    /** Three strands chasing one another along [at] (how far along 0 → 1, at what angle), in whatever space [pose] is. */
    private fun whirl(pose: PoseStack, collector: SubmitNodeCollector, light: Int, player: Player, much: Float, turn: Int, turns: Double, thick: Double, at: (Double, Double) -> Vec3) {
        val age = player.tickCount + Minecraft.getInstance().deltaTracker.getGameTimeDeltaPartialTick(false).toDouble()
        val eye = Matrix4f(pose.last().pose()).invert().transformPosition(Vector3f())
        val waters = Waters(Vec3.ZERO, Vec3(eye.x.toDouble(), eye.y.toDouble(), eye.z.toDouble()))
        // It comes up the arm as it gathers.
        val come = ease(much.toDouble())
        for (k in 0..2) waters.strand(List(17) { i ->
            val q = i / 16.0 * (0.25 + 0.75 * come)
            at(q, turn * (k * 2 * PI / 3 + q * turns - age * 0.38))
        }, age + k * 7, run = 0.4, froth = { q -> 0.15 + 0.45 * q }) { q -> thick * come * (0.8 + 0.25 * sin(q * 11 - age * 0.6 + k)) * sin(PI * (0.06 + 0.9 * q)).coerceAtLeast(0.0).pow(0.6) }
        waters.submit(pose, collector, Vec3.ZERO, light)
    }

    /** Water on the fist of another body, in the space of its arm. */
    class Layer(parent: RenderLayerParent<AvatarRenderState, PlayerModel>) : RenderLayer<AvatarRenderState, PlayerModel>(parent) {
        override fun submit(pose: PoseStack, collector: SubmitNodeCollector, light: Int, state: AvatarRenderState, yRot: Float, xRot: Float) {
            val much = moods[state.id]?.charge?.takeIf { it > 0f } ?: return
            if (state.isInvisible || ShaderPacks.shadowPass) return
            pose.pushPose()
            val right = state.mainArm == HumanoidArm.RIGHT
            (if (right) parentModel.rightArm else parentModel.leftArm).translateAndRotate(pose)
            val heart = if (right) -0.06 else 0.06
            val eye = Matrix4f(pose.last().pose()).invert().transformPosition(Vector3f())
            fist(Waters(Vec3.ZERO, Vec3(eye.x.toDouble(), eye.y.toDouble(), eye.z.toDouble())), Vec3(heart, 0.14, 0.0), Vec3(heart, 0.62, 0.0), 0.2, state.ageInTicks.toDouble(), much.toDouble())
                .submit(pose, collector, Vec3.ZERO, light)
            pose.popPose()
        }
    }

    /** Two strands that wind down the arm from [from], and a clot of water round the hand at [to]. */
    private fun fist(waters: Waters, from: Vec3, to: Vec3, wide: Double, age: Double, much: Double): Waters {
        val way = to.subtract(from)
        val along = way.normalize()
        val side = along.cross(if (kotlin.math.abs(along.y) > 0.9) Vec3(1.0, 0.0, 0.0) else Vec3(0.0, 1.0, 0.0)).normalize()
        val rise = side.cross(along)
        for (k in 0..1) waters.strand(List(11) { i ->
            val q = i / 10.0
            val a = k * PI + q * 7.5 - age * 0.45
            val r = wide * (0.95 + 0.15 * sin(q * 9 + age * 0.4))
            from.add(way.scale(q)).add(side.scale(cos(a) * r)).add(rise.scale(sin(a) * r))
        }, age, run = 0.2, froth = { q -> 0.25 + 0.5 * q }) { q -> wide * 0.24 * much * sin(PI * (0.08 + 0.88 * q)).coerceAtLeast(0.0) }
        waters.globe(to, wide * (0.55 + 0.55 * ease(much)), age * 1.6, tall = 0.95, thin = 0.55)
        return waters
    }

    // ── The Raging Blow ─────────────────────────────────────────────────────

    /** How far from the fist its crest is at [age]. */
    private fun gone(blow: Blow, age: Double): Double {
        val run = TyrantShape.Blow.START + TyrantShape.Blow.STEP * age
        // Where it ends it does not stop dead.
        return if (run < blow.reach - 0.5) run else blow.reach - 0.5 * Math.exp(-(run - blow.reach + 0.5) * 2)
    }

    /** How low the crest has come from the height of the fist: it falls to the ground as it goes. */
    private fun heart(blow: Blow, age: Double): Vec3 {
        val far = gone(blow, age)
        val at = blow.told.from.add(blow.told.way.scale(far))
        val low = (blow.floor ?: return at) + 0.42
        return Vec3(at.x, at.y + (low - at.y).coerceAtMost(0.0) * ease(age / 8), at.z)
    }

    private fun aside(way: Vec3): Vec3 = way.cross(Vec3(0.0, 1.0, 0.0)).let { if (it.lengthSqr() < 1e-4) Vec3(1.0, 0.0, 0.0) else it.normalize() }
    private fun half(blow: Blow, age: Double): Double = 0.65 + 0.27 * gone(blow, age)

    /** What it leaves on its way: drops thrown ahead of it, wet ground under it. */
    private fun wash(level: ClientLevel, blow: Blow) {
        val r = level.random
        val at = heart(blow, blow.age.toDouble())
        val way = blow.told.way
        val side = aside(way)
        val half = half(blow, blow.age.toDouble())
        val floor = blow.floor ?: (at.y - 4)
        if (blow.age <= 7) {
            repeat(if (blow.age < 4) 7 else 16) {
                val off = (r.nextDouble() - 0.5) * 2 * half
                Tides.fling(at.add(side.scale(off)).add(0.0, 0.1 + 0.5 * r.nextDouble(), 0.0), way.scale(0.1 + 0.22 * r.nextDouble()).add(side.scale(off * 0.06)).add(0.0, 0.04 + 0.16 * r.nextDouble(), 0.0), floor - 0.5, 0.06 + 0.06 * r.nextDouble())
            }
            if (blow.floor != null) for (i in -8..8) for (k in -3..2) (at.add(side.scale(i / 8.0 * half)).add(way.multiply(1.0, 0.0, 1.0).scale(k * 0.22))).let {
                Damp.touch(level, it.x, it.z, blow.floor, (1 - 0.5f * kotlin.math.abs(i) / 8), blow.age > 3)
            }
        }
        if (blow.wall && blow.age == HITS_WALL) {
            val flat = way.multiply(1.0, 0.0, 1.0)
            if (flat.lengthSqr() > 0.3) Damp.wall(level, at, flat.normalize(), blow.floor ?: (at.y - 1))
            repeat(50) {
                val off = (r.nextDouble() - 0.5) * 2 * half
                Tides.fling(at.add(side.scale(off)), way.scale(-0.04 - 0.14 * r.nextDouble()).add(side.scale(off * 0.12)).add(0.0, 0.1 + 0.35 * r.nextDouble() * r.nextDouble(), 0.0), floor - 0.5, 0.07 + 0.05 * r.nextDouble())
            }
        }
    }

    // ── Drawing ─────────────────────────────────────────────────────────────

    /** How many times as broad as a man [body] is. */
    private fun girth(body: LivingEntity): Double = (body.bbWidth / 0.6).coerceAtLeast(0.7)

    /** How full of the sea the fist of [body] is, 0 → 1. */
    internal fun charge(body: LivingEntity): Float = moods[body.id]?.charge ?: 0f

    /** The sea in the fist of a creature, in the space [pose] is in: it winds from [from] to [to], as wide as [wide]. */
    internal fun gather(pose: PoseStack, collector: SubmitNodeCollector, light: Int, age: Double, much: Float, from: Vec3, to: Vec3, wide: Double) {
        val eye = Matrix4f(pose.last().pose()).invert().transformPosition(Vector3f())
        fist(Waters(Vec3.ZERO, Vec3(eye.x.toDouble(), eye.y.toDouble(), eye.z.toDouble())), from, to, wide, age, much.toDouble()).submit(pose, collector, Vec3.ZERO, light)
    }

    private fun own(body: LivingEntity) = Minecraft.getInstance().let { body === it.player && it.options.cameraType.isFirstPerson }

    fun submit(context: LevelRenderContext) {
        if (moods.isEmpty() && beads.isEmpty() && blows.isEmpty() && hearts.isEmpty()) return
        val client = Minecraft.getInstance()
        val level = client.level ?: return
        val camera = context.levelState().cameraRenderState.pos
        val partial = client.deltaTracker.getGameTimeDeltaPartialTick(false)
        fun light(at: Vec3) = LightCoordsUtil.getLightCoords(level, BlockPos.containing(at))
        fun Waters.show(at: Vec3, there: Float = 1f) = submit(context.poseStack(), context.submitNodeCollector(), camera, light(at), there)

        for (heart in hearts) {
            val age = heart.age + partial.toDouble()
            Waters(heart.at, camera).apply { ripple(heart.at, 0.4 + 0.5 * age, 0.32 * (1 - ease(age / 14)), 0.9, age, 3, 0.2, heart.floor::at) }.show(heart.at.add(0.0, 0.5, 0.0), (1 - ease((age - 6) / 8)).toFloat())
        }
        for ((id, group) in beads.groupBy { it.body }) {
            val origin = group.first().at
            Waters(origin, camera).apply {
                for (bead in group) {
                    val grown = ease((bead.age + partial) / 4.0) * if (bead.climb > 0) 1 - 0.6 * ease(((bead.at.y - bead.floor) / bead.climb - 0.7) / 0.3) else 1 - ease((bead.age + partial - bead.wait - 8) / 8.0)
                    val at = bead.was.lerp(bead.at, partial.toDouble())
                    val tint = TINTS[bead.seed % TINTS.size]
                    drop(at, bead.size * grown, tint)
                    // Going up it is drawn out, and trails a smaller one.
                    if (bead.climb > 0 && bead.age > bead.wait + 4) drop(at.subtract(0.0, bead.size * 1.1, 0.0), bead.size * grown * 0.6, tint)
                }
            }.show(level.getEntity(id)?.position()?.add(0.0, 0.5, 0.0) ?: origin)
        }
        for (mood in moods.values) {
            val body = level.getEntity(mood.body) as? LivingEntity ?: continue
            val feet = body.getPosition(partial)
            val age = body.tickCount + partial.toDouble()
            if (mood.heat > 0.05f && mood.rage < 0.95f && !body.isInWater && !body.isInvisible && !body.isSpectator) Waters(feet, camera).apply {
                coil(feet, mood, age, partial, own(body), girth(body), body.bbHeight / 1.8)
            }.show(feet.add(0.0, 0.8, 0.0))
            val much = maxOf(ease(mood.heat - 2.0), mood.rage.toDouble())
            if (much > 0.02 && !body.isInWater && !body.isInvisible && !body.isSpectator) {
                val since = (mood.since + partial - GASP).toDouble()
                val leap = if (since < 0) 0.0 else ease(since / 4) * (1 - ease((since - 4) / 10))
                val ground = Tides.Ground(level, feet.y)
                // Off the ground there is nothing for it to run on.
                val stands = (1 - ease((feet.y - ground.at(feet.x, feet.z) - 0.3) / 0.9)) * much
                if (stands > 0.02) Waters(feet, camera).apply {
                    surf(feet, 0.72 * girth(body) + 0.12 * mood.rage + 0.75 * leap, (0.36 + 0.16 * mood.rage + 0.25 * leap) * ease(stands), age * (1 + 0.5 * mood.rage), mood.body, ground::at)
                }.show(feet.add(0.0, 0.5, 0.0), ease(stands * 1.6).toFloat())
            }
        }
        val winds = Winds(context, level, light(blows.firstOrNull()?.told?.from ?: return))
        for (blow in blows) {
            val age = (blow.age + partial).toDouble()
            val at = heart(blow, age)
            val way = blow.told.way
            val far = gone(blow, age)
            val half = half(blow, age)
            val fall = ease((age - 5) / 6)
            val caster = level.getEntity(blow.told.body)
            val own = caster is LivingEntity && own(caster)
            // It has hardly left the hand when it is right before the eyes of the one who strikes.
            val tall = (0.6 + 0.85 * ease(age / 4)) * (1 - 0.7 * fall)
            val there = ((1 - ease((age - 9) / 11)) * if (own) ease((far - 0.8) / 1.1) else 1.0).toFloat()
            Waters(at, camera).apply {
                crest(at, way, aside(way), far + BEHIND, asin((half / (far + BEHIND)).coerceAtMost(0.95)), tall, fall, age, blow.seed)
                // While it is near, it is still one with the fist.
                if (age < 4 && caster != null && !own) {
                    val hand = Whips.grip(caster, partial).lerp(blow.told.from.add(way.scale(0.5)), 0.6)
                    strand(listOf(hand, hand.lerp(at, 0.4).add(0.0, 0.08, 0.0), hand.lerp(at, 0.75), at), age, run = 0.4, froth = { 0.6 }) { q -> (0.07 + 0.12 * q) * (1 - ease((age - 1) / 3)) }
                }
            }.show(at.add(0.0, 0.3, 0.0), there)
            val bent = (0.95 * (1 - ease((age - 2) / (BENDS - 2.0)))).toFloat()
            if (bent > 0.02f) winds.blade(at.add(way.scale(0.35)).add(0.0, 0.1, 0.0), way, aside(way), half * 1.35, age.toFloat(), bent)
        }
        winds.submit()
    }

    /**
     * One strand of water wound up the body from the ground: as many turns of it as there are stages, each closed as the stage is
     * reached. A new one comes with a beat; let out, all of it is flung off.
     */
    private fun Waters.coil(feet: Vec3, mood: Mood, age: Double, partial: Float, own: Boolean, wide: Double, tall: Double) {
        val turns = mood.heat.toDouble()
        val gone = ease(mood.rage * 1.4)
        val beat = (1 - ease((mood.risen + partial) / 12.0)).coerceAtLeast(if (mood.heat > 2.9f) 0.35 * (0.5 + 0.5 * sin(age * 0.45)) else 0.0)
        val count = (turns * 13).toInt() + 3
        strand(List(count) { i ->
            val along = turns * i / (count - 1.0)
            val a = -along * 2 * PI + age * (0.13 + 0.035 * turns)
            val r = (0.62 * wide - 0.05 * along + 0.03 * sin(along * 9 - age * 0.3)) * (1 + 0.14 * beat + 0.9 * gone)
            // It does not come before one's own eyes.
            val high = 0.16 + (if (own) 0.27 else 0.5) * tall * along + 0.03 * sin(along * 7 + age * 0.21)
            feet.add(cos(a) * r, high, sin(a) * r)
        }, age, run = 0.12, froth = { q -> 0.18 + 0.5 * beat + 0.75 * ease((q - 0.86) * 9) }) { q ->
            (0.058 + 0.014 * turns + 0.03 * beat) * (1 - gone) * ease(q * 9) * ease((1 - q) * 7) * (1 + 0.55 * ease((q - 0.8) * 6))
        }
    }

    /** The gasp before it is let out, in ticks. */
    private const val GASP = 6
    private const val LONG_AGO = 1000

    /** Half the width of an arm with its sleeve, and of a block in the hand: water that runs there is half sunk in it. */
    private const val SKIN = 0.13
    private const val BLOCK = 0.2

    /** Where a hand holds a thing, and which way that goes from there, in the space vanilla puts it in (`item/handheld`). */
    private val GRIP = Vec3(0.07, -0.117, -0.045)
    private val BLADE = Vec3(0.0, 0.94, 0.342)
    private val ACROSS = Vec3(0.0, -0.342, 0.94)
    private const val BENDS = 8
    private const val SPENT = 22
    private const val HITS_WALL = 4

    /** The crest is an arc round a point this far behind the fist. */
    private const val BEHIND = 0.9
    private val TINTS = intArrayOf(0x86BCC8, 0x6FC4C6, 0xC4E4E6, 0x5A9DB0)
}
