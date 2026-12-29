package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.vertex.PoseStack
import me.vangoo.domain.spells.Essence
import me.vangoo.mysteries.client.render.Waters.Companion.ease
import me.vangoo.mysteries.client.render.arts.Painter
import me.vangoo.mysteries.client.render.arts.chance
import me.vangoo.mysteries.client.render.arts.ribbon
import me.vangoo.mysteries.net.payload.TyrantShape
import me.vangoo.mysteries.pathways.tyrant.Blades
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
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
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.world.entity.HumanoidArm
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.phys.Vec3
import org.joml.Matrix4f
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * What a Wind-Blessed does to the air with their hands: the blades that wait round the forearms ([Blades]) and fly off with a
 * swing, the squall that is breathed in and out, the wind that goes to fetch a thing, and the air that takes a fall.
 */
object Gales {

    private class Cut(val told: TyrantShape.Blade, val seed: Int) { var age = 0 }
    private class Gust(val body: Int) { var age = 0; var heart = Vec3.ZERO }
    private class Bring(val told: TyrantShape.Call) { var age = 0; val ways = HashMap<Int, ArrayDeque<Vec3>>() }
    private class Pad(val told: TyrantShape.Cushion) { var age = 0 }

    private val cuts = ArrayList<Cut>()
    private val gusts = ArrayList<Gust>()
    private val brings = ArrayList<Bring>()
    private val pads = ArrayList<Pad>()

    /** How much of each of their blades is wound round the arms of a body, 0 → 1: they come and go by degrees. */
    private val arms = HashMap<Int, FloatArray>()

    val bending: Boolean get() = cuts.isNotEmpty() || gusts.any { it.age >= TyrantShape.Squall.IN - 1 } || pads.isNotEmpty()

    fun accept(payload: TyrantShape.Blade) { cuts += Cut(payload, payload.body * 7 + cuts.size) }
    fun accept(payload: TyrantShape.Squall) { gusts += Gust(payload.body) }
    fun accept(payload: TyrantShape.Call) { brings += Bring(payload) }
    fun accept(payload: TyrantShape.Cushion) { pads += Pad(payload) }

    fun clear() {
        cuts.clear(); gusts.clear(); brings.clear(); pads.clear(); arms.clear()
    }

    fun tick() {
        val level = Minecraft.getInstance().level ?: return clear()
        for (player in level.players()) {
            val left = Blades.of(player)
            if (left == 0 && player.id !in arms) continue
            val mine = arms.getOrPut(player.id) { FloatArray(MOST) }
            for (k in 0 until MOST) mine[k] = (mine[k] + if (k < left) 0.12f else -0.3f).coerceIn(0f, 1f)
        }
        arms.entries.removeIf { (id, mine) -> level.getEntity(id) == null || mine.all { it <= 0f } }
        cuts.removeIf { ++it.age > it.told.reach / TyrantShape.Blade.SPEED + SETTLES }
        gusts.removeIf { gust ->
            if (gust.age <= TyrantShape.Squall.IN) level.getEntity(gust.body)?.let { gust.heart = it.position().add(0.0, 1.0, 0.0) }
            ++gust.age > TyrantShape.Squall.IN + TyrantShape.Squall.OUT + SETTLES
        }
        for (bring in brings) for (id in bring.told.things) {
            val way = bring.ways.getOrPut(id) { ArrayDeque() }
            val thing = level.getEntity(id)
            if (thing != null) way.addLast(thing.boundingBox.center)
            if (way.size > TRAIL || thing == null && way.isNotEmpty()) way.removeFirst()
        }
        brings.removeIf { ++it.age > 4 && it.ways.values.all { way -> way.isEmpty() } || it.age > TyrantShape.Call.TICKS + TRAIL }
        pads.removeIf { ++it.age > PAD }
    }

    // ── On the forearms ──────────────────────────────────────────────────────

    /** The blades on one arm of [player]: the first is on the one that strikes, the next on the other, and so on. */
    private fun on(player: Int, main: Boolean): List<Float> = arms[player]?.filterIndexed { k, much -> (k % 2 == 0) == main && much > 0f } ?: emptyList()

    /**
     * Each of them is a sickle of dust running round the arm, at a height of its own, in the space [pose] is in: [at] says where
     * that is for a share of the way down the forearm and an angle.
     */
    private fun wind(pose: PoseStack, collector: SubmitNodeCollector, light: Int, age: Double, blades: List<Float>, wide: Float, flat: Vector3f? = null, at: (Double, Double) -> Vec3) {
        val painter = Painter(pose, collector, light)
        val dust = Mesh()
        val sky = Matrix4f(pose.last().pose()).invert().transformDirection(Vector3f(0f, 1f, 0f)).normalize()
        fun v(q: Double, a: Double) = at(q, a).let { Vector3f(it.x.toFloat(), it.y.toFloat(), it.z.toFloat()) }
        for ((k, much) in blades.withIndex()) {
            val low = (k + 0.5) / blades.size
            val hand = if (k % 2 == 0) 1 else -1
            val turn = hand * (age * (0.5 + 0.06 * k) + k * 2.1)
            // It comes from the elbow, wide and slack, and draws tight.
            val slack = 1 - ease(much.toDouble())
            for (strand in 0..2) {
                val points = List(15) { i -> val q = i / 14.0; v(low + (strand - 1) * 0.16 + 0.1 * (q - 0.5) - 0.5 * slack, turn - hand * (strand * 0.5 + q * (5.2 - 0.9 * strand))) }
                val full = wide * much * if (strand == 0) 1f else 0.5f
                // Sharp before, drawn out behind.
                painter.ribbon(Essence.WIND, points, (age * 0.4).toFloat(), 0.05f, flat, sky, wide = { q -> full * sin(PI * (1 - q).toDouble().pow(1.4)).coerceAtLeast(0.0).pow(0.7).toFloat() }, worn = { q -> if (strand == 0) 0.4f * q * q else 0.1f + 0.5f * q })
            }
            // What it has swept up goes round with it.
            for (i in 0 until GRAINS) {
                val a = turn - hand * (0.4 + 4.5 * chance(i, k, 1)) - hand * age * 0.12 * chance(i, k, 2)
                val p = v(low + 0.5 * (chance(i, k, 3) - 0.5) + 0.06 * sin(age * 0.3 + i), a)
                dust.speck(p.x, p.y, p.z, (0.011f + 0.012f * chance(i, k, 4)) * much, DUST[i % DUST.size], glow = true)
            }
        }
        painter.submit()
        dust.submit(pose, collector, RenderTypes.entityCutout(Plaster.PLAIN), light)
    }

    private fun time(player: Player) = player.tickCount + Minecraft.getInstance().deltaTracker.getGameTimeDeltaPartialTick(false).toDouble()

    /** Round one's own bare arm, before one's own eyes. */
    @JvmStatic
    fun hand(pose: PoseStack, collector: SubmitNodeCollector, light: Int, arm: ModelPart) {
        val player = Minecraft.getInstance().player ?: return
        val right = arm.x < 0
        val blades = on(player.id, right == (player.mainArm == HumanoidArm.RIGHT))
        if (blades.isEmpty()) return
        pose.pushPose()
        arm.translateAndRotate(pose)
        val round = Rages.onArm(player, right)
        wind(pose, collector, light, time(player), blades, 0.36f) { q, a -> round(0.3 + 0.55 * q, a, 1.35) }
        pose.popPose()
    }

    /** And along a [thing] held in it. */
    @JvmStatic
    fun grip(pose: PoseStack, collector: SubmitNodeCollector, light: Int, player: AbstractClientPlayer, thing: ItemStack) {
        val blades = on(player.id, true)
        if (blades.isEmpty()) return
        val round = Rages.onThing(thing)
        wind(pose, collector, light, time(player), blades, 0.36f) { q, a -> round(0.15 + 0.85 * q, a, 1.9) }
    }

    class Layer(parent: RenderLayerParent<AvatarRenderState, PlayerModel>) : RenderLayer<AvatarRenderState, PlayerModel>(parent) {
        override fun submit(pose: PoseStack, collector: SubmitNodeCollector, light: Int, state: AvatarRenderState, yRot: Float, xRot: Float) {
            if (state.id !in arms || state.isInvisible || ShaderPacks.shadowPass) return
            for (right in listOf(true, false)) {
                val blades = on(state.id, right == (state.mainArm == HumanoidArm.RIGHT))
                if (blades.isEmpty()) continue
                pose.pushPose()
                (if (right) parentModel.rightArm else parentModel.leftArm).translateAndRotate(pose)
                val heart = if (right) -0.06 else 0.06
                wind(pose, collector, light, state.ageInTicks.toDouble(), blades, 0.12f, ALONG) { q, a -> Vec3(heart + cos(a) * 0.21, 0.16 + 0.46 * q, sin(a) * 0.21) }
                pose.popPose()
            }
        }
    }

    // ── The breath ───────────────────────────────────────────────────────────

    /** [into]: how full of air the chest is; [out]: how hard it is thrown out. */
    private class Breath(val into: Float, val out: Float)

    private val BREATH: RenderStateDataKey<Breath> = RenderStateDataKey.create { "mysteries_above:squall" }

    private fun breath(body: Int, partial: Float): Breath? {
        val age = ((gusts.lastOrNull { it.body == body } ?: return null).age + partial).toDouble()
        val go = TyrantShape.Squall.IN.toDouble()
        return Breath((ease(age / go) * (1 - ease((age - go) / 2.5))).toFloat(), (ease((age - go + 0.5) / 2.5) * (1 - ease((age - go - 5) / 7))).toFloat())
    }

    @JvmStatic
    fun extract(entity: LivingEntity, state: LivingEntityRenderState, partial: Float) = state.setData(BREATH, breath(entity.id, partial))

    /** The chest fills, the arms go back; then all of it is thrown out, arms wide. */
    internal fun bend(model: Model<*>, state: Any?) {
        val how = (state as? LivingEntityRenderState)?.getData(BREATH) ?: return
        val root = model.root()
        for ((name, side) in listOf("right_arm" to 1f, "left_arm" to -1f)) if (root.hasChild(name)) root.getChild(name).let {
            it.xRot += 0.75f * how.into - 0.35f * how.out
            it.zRot += side * (0.25f * how.into + 1.25f * how.out)
        }
        if (root.hasChild("body")) root.getChild("body").let { it.zScale *= 1 + 0.3f * how.into; it.xScale *= 1 + 0.1f * how.into }
        if (root.hasChild("head")) root.getChild("head").xRot += -0.4f * how.into + 0.25f * how.out
    }

    // ── Drawing ──────────────────────────────────────────────────────────────

    fun submit(context: LevelRenderContext) {
        if (cuts.isEmpty() && gusts.isEmpty() && brings.isEmpty() && pads.isEmpty()) return
        val client = Minecraft.getInstance()
        val level = client.level ?: return
        val partial = client.deltaTracker.getGameTimeDeltaPartialTick(false)
        for (cut in cuts) cut(context, level, cut, cut.age + partial)
        for (gust in gusts) squall(context, level, gust, gust.age + partial)
        for (bring in brings) bring(context, level, bring, partial)
        for (pad in pads) pad(context, level, pad, pad.age + partial)
    }

    /** A thin sickle that opens as it leaves the arm; behind it the grass lies down in a stripe and its bits fly up. */
    private fun cut(context: LevelRenderContext, level: ClientLevel, cut: Cut, age: Float) {
        val told = cut.told
        val run = age * TyrantShape.Blade.SPEED
        val far = run.coerceAtMost(told.reach.toDouble())
        val gone = ease((run - told.reach) / 3.0)
        val at = told.from.add(told.way.scale(far))
        val winds = Winds(context, level, Waters.lit(level, at, told.from, told.from.add(0.0, 0.5, 0.0)))
        val half = TyrantShape.Blade.HALF * (0.45 + 0.75 * ease(age / 4.0)) * (1 + 0.5 * gone)
        winds.blade(at, told.way, told.across, half, age, (1 - gone).toFloat())
        // From its horns and its middle the air is drawn out behind it.
        val long = minOf(far, 3.4)
        if (long > 0.4) for ((k, off) in listOf(-0.8, -0.1, 0.75).withIndex())
            winds.streaks({ q -> told.from.add(told.way.scale(far - long * (1 - q))).add(told.across.scale(off * half * (0.75 + 0.25 * q))) }, 2, 0.07, 0.05f, age, (1 - gone).toFloat(), cut.seed + k)
        val level2 = Vec3(told.way.x, 0.0, told.way.z)
        if (level2.lengthSqr() > 0.2) for ((k, off) in listOf(-0.6, 0.0, 0.6).withIndex())
            winds.litter({ q -> told.from.add(told.way.scale(told.reach * q)).add(told.across.scale(off)) }, level2.normalize(), told.reach.toDouble(), TyrantShape.Blade.SPEED, (told.reach * 1.6).toInt(), age, lift = 0.7, drag = 1.8, seed = cut.seed + k)
        winds.submit()
    }

    private fun squall(context: LevelRenderContext, level: ClientLevel, gust: Gust, age: Float) {
        val body = level.getEntity(gust.body)
        val partial = age - gust.age
        val own = body != null && Whips.firstPerson(body)
        val go = TyrantShape.Squall.IN
        val heart = if (body != null && age < go) body.getPosition(partial).add(0.0, 1.0, 0.0) else gust.heart
        val winds = Winds(context, level, Waters.lit(level, heart, heart.add(0.0, 1.0, 0.0)))
        val mouth = if (own) heart.add(body!!.getViewVector(partial).scale(0.7)).add(0.0, 0.2, 0.0) else heart.add(0.0, 0.35, 0.0)
        if (age < go + 2) for (k in 0 until DRAWN) {
            // The air comes from all round, low over the ground, and up into the chest.
            val a = k * 2 * PI / DRAWN + 0.5 * chance(k, gust.body, 1)
            val late = 3.5 * chance(k, gust.body, 2)
            val t = ((age - late) / (go - 2.5)).coerceIn(0.0, 1.0)
            if (t <= 0.02 || t >= 1.0) continue
            fun way(q: Double): Vec3 { val r = 5.6 * (1 - q) * (1 - 0.25 * q); val b = a + 1.1 * q; return heart.add(cos(b) * r, -0.65 * (1 - q * q), sin(b) * r).lerp(mouth, q * q * q) }
            winds.streaks({ q -> way((t * 1.25 - 0.3 + 0.35 * q).coerceIn(0.0, 1.0)) }, 2, 0.14, 0.075f, age, (sin(PI * t) * 1.3).coerceAtMost(1.0).toFloat(), k)
            val inward = Vec3(-cos(a), 0.0, -sin(a))
            winds.litter({ q -> heart.add(cos(a) * 5.4 * (1 - q), 0.0, sin(a) * 5.4 * (1 - q)) }, inward, 4.2, 0.6, 5, age, lift = 0.6, drag = 2.6, seed = k)
        }
        val since = (age - go).toDouble()
        if (since > 0) {
            val front = TyrantShape.Squall.front(since)
            val spent = ease((since - TyrantShape.Squall.OUT + 5) / 6.0)
            winds.ring(heart.add(0.0, -0.95, 0.0), front, 1.5 + 0.5 * spent, age, (1 - spent).toFloat())
            for (k in 0 until RUNS) {
                val a = k * 2 * PI / RUNS + 0.6 * chance(k, gust.body, 6)
                val out = Vec3(cos(a), 0.0, sin(a))
                val high = -0.75 + 1.7 * chance(k, gust.body, 7)
                val long = minOf(front * 0.7, 3.6)
                if (long > 0.5 && !(own && front < 2.0)) winds.streaks({ q -> val r = front - long * (1 - q); heart.add(out.scale(r)).add(-out.z * 0.35 * sin(r * 0.8 + k), high * (0.5 + 0.05 * r), out.x * 0.35 * sin(r * 0.8 + k)) }, 2, 0.16, 0.09f, age, (1 - spent).toFloat(), k)
                winds.litter({ q -> heart.add(out.scale(0.8 + (TyrantShape.Squall.REACH - 1) * q)) }, out, TyrantShape.Squall.REACH - 1, 0.95, 16, since.toFloat(), lift = 1.1, drag = 3.0, seed = k + 40)
            }
        }
        winds.submit()
    }

    /** First a gust runs from the hand to each thing; then it comes, and the wind that carries it is wound about its way. */
    private fun bring(context: LevelRenderContext, level: ClientLevel, bring: Bring, partial: Float) {
        val body = level.getEntity(bring.told.body) ?: return
        val age = bring.age + partial
        val palm = if (Whips.firstPerson(body)) body.getEyePosition(partial).add(body.getViewVector(partial).scale(0.8)).add(0.0, -0.4, 0.0) else Whips.grip(body, partial)
        val winds = Winds(context, level, Waters.lit(level, palm, palm.add(0.0, 0.5, 0.0)))
        for ((k, id) in bring.told.things.withIndex()) {
            if (k >= SHOWN) break
            val way = bring.ways[id] ?: continue
            val thing = level.getEntity(id)
            if (thing != null && age < 9) {
                val to = thing.getPosition(partial).add(0.0, 0.1, 0.0)
                val t = (age / 8.0).coerceIn(0.0, 1.0)
                winds.streaks({ q -> val s = (t * 1.35 - 0.35 + 0.35 * q).coerceIn(0.0, 1.0); palm.lerp(to, s).add(0.0, -0.5 * sin(PI * s), 0.0) }, 3, 0.16, 0.09f, age, sin(PI * t).toFloat(), id)
            }
            if (way.size < 4) continue
            val line = way.toList()
            val head = thing?.getPosition(partial)?.add(0.0, thing.bbHeight / 2.0, 0.0) ?: line.last()
            fun at(q: Double): Vec3 { val s = q * (line.size - 1); val i = s.toInt().coerceAtMost(line.size - 2); return line[i].lerp(if (i == line.size - 2) head else line[i + 1], s - i) }
            if (line.first().distanceTo(head) > 0.35) winds.streaks(::at, 3, 0.2, 0.055f, age, 1f, id)
            if (k < 8 && age < 30) {
                val along = palm.subtract(line.first()).multiply(1.0, 0.0, 1.0)
                if (along.lengthSqr() > 0.5) winds.litter({ q -> line.first().add(along.scale(0.3 * q)).add(0.0, 0.3, 0.0) }, along.normalize(), 1.0, 0.3, 3, age - 4, lift = 0.4, drag = 1.2, seed = id)
            }
        }
        winds.submit()
    }

    /** The air presses out from under the feet, and the grass with it. */
    private fun pad(context: LevelRenderContext, level: ClientLevel, pad: Pad, age: Float) {
        val t = age / PAD.toDouble()
        val at = pad.told.at
        val hard = pad.told.hard.toDouble()
        val winds = Winds(context, level, Waters.lit(level, at.add(0.0, 0.5, 0.0)))
        val out = (0.6 + (1.3 + 1.8 * hard) * (1 - (1 - t) * (1 - t)))
        winds.ring(at.add(0.0, 0.02, 0.0), out, 0.45 + 0.5 * hard, age, ((0.6 + 0.4 * hard) * (1 - ease(t * 1.3))).toFloat())
        for (k in 0 until 9) {
            val a = k * 2 * PI / 9 + 0.3
            val way = Vec3(cos(a), 0.0, sin(a))
            // Pressed down, it goes out along the ground and curls up at its end.
            winds.streaks({ q -> val r = out * (0.45 + 0.65 * q); at.add(cos(a + 0.5 * q) * r, 0.12 + (0.3 + 0.5 * hard) * q * q, sin(a + 0.5 * q) * r) }, 2, 0.08, 0.1f, age, (1 - ease(t * 1.2)).toFloat(), k)
            winds.litter({ q -> at.add(way.scale(0.3 + out * q)).add(0.0, 0.2, 0.0) }, way, 1.6 + 1.6 * hard, 0.5, (6 + 9 * hard).toInt(), age, lift = 0.35 + 0.8 * hard, drag = 1.4, seed = k)
        }
        winds.submit()
    }

    private const val MOST = 5
    private const val GRAINS = 9
    private val ALONG = Vector3f(0f, 1f, 0f)
    private val DUST = intArrayOf(0xC8B68E, 0x7E9A57, 0xDDE6E2, 0xA08D66)
    private const val SETTLES = 26
    private const val TRAIL = 9
    private const val SHOWN = 20
    private const val PAD = 26
    private const val DRAWN = 11
    private const val RUNS = 12
}
