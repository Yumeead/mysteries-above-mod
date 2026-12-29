package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import me.vangoo.mysteries.client.render.Waters.Companion.ease
import me.vangoo.mysteries.net.payload.TyrantShape.Break
import me.vangoo.mysteries.net.payload.TyrantShape.Caught
import me.vangoo.mysteries.net.payload.TyrantShape.Draw
import me.vangoo.mysteries.net.payload.TyrantShape.Wave
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.model.Model
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.util.Mth
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.CollisionContext
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

/**
 * The Seafarer's great water: how it is drawn to the hands out of a pool, the sky or the palms, the two azure lights that cross
 * before the chest, and the wall of water that rises out of them and rolls away by itself. Where the wall is, both sides reckon
 * by [Wave.pace]; the ground under it this client knows better than the server could tell.
 */
object Billows {

    private class Pull(val told: Draw) { var age = 0 }

    private class Roll(val told: Wave) {
        var age = 0
        var gone = 0.0
        var was = 0.0
        var y = told.from.y
        var wasY = y
        /** Its age when it fell; -1: it rolls. */
        var broke = -1
        var wall = false
        var short = 0.0
        var damp = -1
        val prey = HashMap<Entity, Double>()
        val side = Vec3(-told.way.z, 0.0, told.way.x)
        val wide = Wave.wide(told.full)
        val high = Wave.high(told.full)
        /** Its front from side to side: how many blocks each part of it has still to go before it closes, and how much of it there is, now and a tick ago. */
        val parted = DoubleArray(ceil(wide / Wave.LANE).toInt())
        val there = DoubleArray(parted.size) { 1.0 }
        val before = DoubleArray(parted.size) { 1.0 }
        fun off(lane: Int) = wide * ((lane + 0.5) / parted.size - 0.5)
        fun there(x: Double, partial: Float): Double {
            val s = ((x / wide + 0.5) * parted.size - 0.5).coerceIn(0.0, parted.size - 1.0)
            val i = s.toInt().coerceAtMost(parted.size - 2)
            fun now(k: Int) = before[k] + (there[k] - before[k]) * partial
            return Mth.lerp(ease(s - i), now(i), now(i + 1))
        }
        fun at(far: Double, height: Double = y) = Vec3(told.from.x, height, told.from.z).add(told.way.scale(far))
    }

    private val pulls = ArrayList<Pull>()
    private val rolls = ArrayList<Roll>()

    fun accept(payload: Draw) { pulls.removeIf { it.told.body == payload.body }; pulls += Pull(payload) }
    fun accept(payload: Wave) { rolls += Roll(payload) }

    fun accept(payload: Caught) {
        val roll = rolls.lastOrNull { it.told.id == payload.body && it.broke < 0 } ?: return
        val client = Minecraft.getInstance()
        // One's own body is moved by oneself, as the server has pushed it.
        val prey = client.level?.getEntity(payload.prey)?.takeIf { it !== client.player } ?: return
        roll.prey[prey] = prey.position().subtract(roll.told.from).dot(roll.side)
    }

    fun accept(payload: Break) {
        val level = Minecraft.getInstance().level ?: return
        for (roll in rolls) if (roll.told.id == payload.body && roll.broke < 0) {
            roll.broke = roll.age
            roll.wall = payload.wall
            if (!payload.wall) continue
            val eye = roll.at(roll.gone).add(0.0, 1.4, 0.0)
            val hit = level.clip(ClipContext(eye, eye.add(roll.told.way.scale(4.0)), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()))
            roll.short = if (hit.type == HitResult.Type.MISS) 0.7 else (eye.distanceTo(hit.location) - 0.15).coerceAtLeast(0.1)
        }
    }

    fun clear() {
        pulls.clear()
        rolls.clear()
    }

    fun tick() {
        val level = Minecraft.getInstance().level ?: return clear()
        pulls.removeIf { ++it.age > it.told.ticks + LOWERS }
        rolls.removeIf { roll ->
            roll.age++
            roll.was = roll.gone
            roll.wasY = roll.y
            for (k in roll.there.indices) { roll.before[k] = roll.there[k]; roll.there[k] += if (roll.parted[k] > 0 && roll.broke < 0) -0.4 * roll.there[k] else 0.22 * (1 - roll.there[k]) }
            if (roll.broke < 0 && roll.age > Wave.GATHER) {
                val pace = Wave.pace(roll.age - Wave.GATHER - 1, roll.gone, roll.told.full)
                roll.gone += pace
                for (k in roll.parted.indices) roll.parted[k] = if (Wave.parts(level, roll.at(roll.gone + LEADS).add(roll.side.scale(roll.off(k))))) Wave.SHELTER + LEADS else roll.parted[k] - pace
                // It pours down a step, it does not drop from it.
                roll.y = Mth.lerp(0.4, roll.y, Tides.Ground(level, roll.y, wall = 0.0).at(roll.at(roll.gone).x, roll.at(roll.gone).z))
                if (roll.age > Wave.GATHER + LONGEST) roll.broke = roll.age
                for ((prey, side) in roll.prey) if (prey.isAlive && !prey.isRemoved) {
                    val at = roll.at(roll.gone + 0.35).add(roll.side.scale(side)).add(0.0, 0.3 + 0.12 * sin(roll.age * 0.5 + side), 0.0)
                    prey.setPos(prey.position().lerp(at, 0.6))
                }
                crumble(level, roll)
            }
            if (roll.wall && roll.age - roll.broke == 3) splash(level, roll)
            roll.broke >= 0 && roll.age - roll.broke > EBB
        }
    }

    /** What the crest loses on the way. */
    private fun crumble(level: ClientLevel, roll: Roll) {
        val r = level.random
        repeat(if (roll.told.full) 5 else 3) {
            val off = (r.nextDouble() - 0.5) * roll.wide * 0.9
            Tides.fling(roll.at(roll.gone).add(roll.side.scale(off)).add(0.0, roll.high * (0.8 + 0.25 * r.nextDouble()), 0.0), roll.told.way.scale(0.15 + 0.25 * r.nextDouble()).add(0.0, 0.08 + 0.14 * r.nextDouble(), 0.0), roll.y - 1, 0.06 + 0.06 * r.nextDouble())
        }
    }

    /** Against a wall it goes up as high again as it was, and comes down as rain. */
    private fun splash(level: ClientLevel, roll: Roll) {
        val r = level.random
        val from = roll.at(roll.gone + roll.short)
        Damp.wall(level, from, roll.told.way, roll.y, roll.wide / 2 + 0.4, roll.high * 1.35)
        repeat((roll.wide * 45).toInt()) {
            val off = (r.nextDouble() - 0.5) * roll.wide
            val up = (0.2 + 0.5 * r.nextDouble() * r.nextDouble()) * (1 - 0.1 * off * off / roll.wide)
            Tides.fling(from.add(roll.side.scale(off)).add(0.0, 0.3 + roll.high * 0.7 * r.nextDouble(), 0.0), roll.told.way.scale(-0.03 - 0.18 * r.nextDouble()).add(roll.side.scale((r.nextDouble() - 0.5) * 0.14)).add(0.0, up, 0.0), roll.y - 1, 0.07 + 0.07 * r.nextDouble())
        }
    }

    // ── The hands ───────────────────────────────────────────────────────────

    /** Both arms: how far up before the chest, and how far flung out. */
    private class Arms(val up: Float, val out: Float)

    private val ARMS: RenderStateDataKey<Arms> = RenderStateDataKey.create { "mysteries_above:draws_water" }

    private fun arms(body: Int, partial: Float): Arms? {
        val pull = pulls.lastOrNull { it.told.body == body } ?: return null
        val age = (pull.age + partial).toDouble()
        return Arms((ease(age / 5) * (1 - ease((age - pull.told.ticks - 3) / (LOWERS - 3)))).toFloat(), (ease((age - pull.told.ticks + 2) / 4)).toFloat())
    }

    @JvmStatic
    fun extract(entity: LivingEntity, state: LivingEntityRenderState, partial: Float) = state.setData(ARMS, arms(entity.id, partial))

    /** They draw the water up to them with the palms turned to each other, and throw it off. */
    internal fun bend(model: Model<*>, state: Any?) {
        val how = (state as? LivingEntityRenderState)?.getData(ARMS) ?: return
        val root = model.root()
        fun arm(name: String, hand: Float) {
            if (!root.hasChild(name)) return
            val arm = root.getChild(name)
            arm.xRot = Mth.lerp(how.up, arm.xRot, -0.95f - 0.75f * how.out)
            arm.yRot = Mth.lerp(how.up, arm.yRot, hand * (-0.5f + 0.35f * how.out))
            arm.zRot = Mth.lerp(how.up, arm.zRot, 0f)
        }
        arm("right_arm", 1f)
        arm("left_arm", -1f)
    }

    /** One's own hand, before one's own eyes. */
    @JvmStatic
    fun thrust(poses: PoseStack) {
        val client = Minecraft.getInstance()
        val how = arms(client.player?.id ?: return, client.deltaTracker.getGameTimeDeltaPartialTick(false)) ?: return
        poses.translate(-0.1f * how.up, 0.06f * how.up + 0.06f * how.up * how.out, -0.22f * how.up * how.out)
        poses.mulPose(Axis.XP.rotationDegrees(how.up * (8f - 18f * how.out)))
    }

    /** Where the water comes together: before the chest, or, for one who looks out of these eyes, under the crosshair a little further off. */
    internal fun gathering(body: Entity, partial: Float): Vec3 {
        val look = body.getViewVector(partial)
        return if (Whips.firstPerson(body)) body.getEyePosition(partial).add(look.scale(1.7)).add(0.0, -0.55, 0.0)
        else body.getPosition(partial).add(0.0, body.bbHeight * 0.68, 0.0).add(look.multiply(1.0, 0.4, 1.0).normalize().scale(0.45 + body.bbWidth * 0.5))
    }

    // ── Drawing ─────────────────────────────────────────────────────────────

    fun submit(context: LevelRenderContext) {
        if (pulls.isEmpty() && rolls.isEmpty()) return
        val client = Minecraft.getInstance()
        val level = client.level ?: return
        val camera = context.levelState().cameraRenderState.pos
        val partial = client.deltaTracker.getGameTimeDeltaPartialTick(false)
        for (pull in pulls) level.getEntity(pull.told.body)?.let { draw(context, level, camera, pull, it, partial) }
        for (roll in rolls) roll(context, level, camera, roll, partial)
    }

    private fun draw(context: LevelRenderContext, level: ClientLevel, camera: Vec3, pull: Pull, body: Entity, partial: Float) {
        val age = (pull.age + partial).toDouble()
        val t = age / pull.told.ticks
        val chest = gathering(body, partial)
        // For a wave it is not held: it runs on through the hands to where the wave stands up.
        val to = rolls.lastOrNull { it.age == pull.age && pull.told.lights }?.told?.from?.add(0.0, 0.15, 0.0) ?: chest
        val look = body.getViewVector(partial)
        val side = look.cross(Vec3(0.0, 1.0, 0.0)).let { if (it.lengthSqr() < 1e-6) Vec3(1.0, 0.0, 0.0) else it.normalize() }
        val own = Whips.firstPerson(body)
        val light = Waters.lit(level, chest, to)
        val waters = Waters(chest, camera)
        val source = pull.told.source
        // The front of each strand gets there in two thirds of the time; its end leaves the source, and follows.
        val (head, tail) = ease(t / 0.65) to ease((t - 0.5) / 0.6)
        if (tail < 0.98) for (k in 0 until STRANDS) {
            val hand = if (k % 2 == 0) 1.0 else -1.0
            val from = source?.add(side.scale(0.5 * (k - (STRANDS - 1) / 2.0)))
            val path = List(14) { i ->
                val q = tail + (head - tail) * i / 13.0
                if (from == null) {
                    // Out of the palms: a jet from each, in an arc, and the two of each hand about one another.
                    val palm = (if (own) body.getEyePosition(partial).add(look.scale(0.95)).add(0.0, -0.42, 0.0) else chest.add(0.0, 0.12, 0.0)).add(side.scale(hand * if (own) 0.5 else 0.3))
                    val a = q * 9 + (k / 2) * PI
                    palm.lerp(to, q).add(0.0, 0.42 * sin(PI * q), 0.0).add(side.scale(0.07 * cos(a) * sin(PI * q) + hand * 0.16 * sin(PI * q))).add(0.0, 0.07 * sin(a) * sin(PI * q), 0.0)
                } else {
                    val high = if (from.y > to.y + 2) 0.0 else 0.8 + 0.25 * from.distanceTo(to) / 3
                    val wave = 0.22 * sin(q * 7 + k * 2.1 + age * 0.3) * sin(PI * q)
                    from.lerp(to, q).add(0.0, high * sin(PI * q * 0.9), 0.0).add(side.scale(wave + hand * 0.35 * sin(PI * q)))
                }
            }
            waters.strand(path, age, run = 0.35, froth = { q -> if (from == null) 0.05 + 0.3 * q else 0.2 + 0.5 * q }) { q -> (if (from != null) 0.09 else if (own) 0.04 else 0.06) * minOf(1.0, 0.25 + 5 * q, 0.1 + 4 * (1 - q)) }
        }
        val gathered = ease((t - 0.35) / 0.5) * (1 - ease((age - pull.told.ticks) / 2))
        if (gathered > 0.03 && !pull.told.lights) waters.globe(to, 0.2 * gathered * if (source == null) 0.8 else 1.0, age * 2, thin = 0.5)
        waters.submit(context.poseStack(), context.submitNodeCollector(), camera, light)
        if (pull.told.lights) lights(context, camera, chest, look, side, age, if (own) 0.8 else 1.0)
    }

    /** Two crescents of azure light run across each other and are gone. */
    private fun lights(context: LevelRenderContext, camera: Vec3, at: Vec3, look: Vec3, side: Vec3, age: Double, size: Double) {
        val up = side.cross(look)
        val arcs = listOf(1.0, -1.0).mapNotNull { hand ->
            val late = if (hand < 0) 1.5 else 0.0
            val (head, tail) = ease((age - late) / 6) to ease((age - late - 5) / 7)
            if (head - tail < 0.02) return@mapNotNull null
            List(ARCS + 1) { i ->
                val q = tail + (head - tail) * i / ARCS
                val x = hand * (2 * q - 1)
                at.add(side.scale(x * 1.05 * size)).add(up.scale((-0.62 + 1.3 * q + 0.34 * sin(PI * q)) * size)).add(look.scale(0.3 * sin(PI * q) + 0.05 * hand)).subtract(camera)
            }
        }
        if (arcs.isEmpty()) return
        context.submitNodeCollector().submitCustomGeometry(context.poseStack(), RenderTypes.lightning()) { pose, buffer ->
            fun put(p: Vec3, argb: Int) { buffer.addVertex(pose, p.x.toFloat(), p.y.toFloat(), p.z.toFloat()).setColor(argb) }
            // Its heart first: light writes its depth, and the glow round it would hide it.
            for ((width, rgb, glow) in listOf(Triple(0.02, PALE, 1f), Triple(0.15, AZURE, 0.75f))) for (arc in arcs) {
                fun body(i: Int) = sin(PI * (0.03 + 0.94 * i / ARCS))
                fun across(i: Int): Vec3 = arc[minOf(i + 1, ARCS)].subtract(arc[maxOf(i - 1, 0)]).cross(arc[i]).normalize().scale(width * body(i))
                for (i in 0 until ARCS) {
                    // One ribbon whose neighbours share their edge: laid piece on piece, light shows every seam.
                    val (a, b) = arc[i] to arc[i + 1]
                    val (ca, cb) = argbOf(rgb, (glow * body(i)).toFloat()) to argbOf(rgb, (glow * body(i + 1)).toFloat())
                    val (ea, eb) = if (width < 0.05) ca to cb else argbOf(rgb, 0f) to argbOf(rgb, 0f)
                    for (hand in listOf(1.0, -1.0)) {
                        val (oa, ob) = a.add(across(i).scale(hand)) to b.add(across(i + 1).scale(hand))
                        val quad = listOf(a to ca, b to cb, ob to eb, oa to ea)
                        // Both ways round, for it is seen from either side.
                        val faces = b.subtract(a).cross(oa.subtract(a)).dot(a) < 0
                        for ((p, c) in if (faces) quad else quad.reversed()) put(p, c)
                    }
                }
            }
        }
    }

    private fun roll(context: LevelRenderContext, level: ClientLevel, camera: Vec3, roll: Roll, partial: Float) {
        val age = (roll.age + partial).toDouble()
        val since = if (roll.broke < 0) -1.0 else age - roll.broke
        val far = Mth.lerp(partial.toDouble(), roll.was, roll.gone)
        val height = Mth.lerp(partial.toDouble(), roll.wasY, roll.y)
        val ground = Tides.Ground(level, height, wall = 0.0)
        val risen = Tides.along(RISE, if (since < 0) age else roll.broke.toDouble())
        val life = if (since < 0) risen else Tides.along(if (roll.wall) Tides.DASH else FALL, since).let { risen + (1 - risen) * ((it - 0.5) / 0.5).coerceIn(0.0, 1.0) }
        val on = when {
            since < 0 -> 0.0
            roll.wall -> (roll.short - 0.5) * ease(since / 4)
            else -> 1.1 * ease(since / 10)
        }
        val here = roll.at(far + on, height)
        val light = Waters.lit(level, here.add(0.0, roll.high * 0.6, 0.0), here.add(roll.side.scale(2.0)).add(0.0, 1.0, 0.0), here.subtract(roll.side.scale(2.0)).add(0.0, 1.0, 0.0), here.subtract(roll.told.way).add(0.0, 1.0, 0.0))
        val there = if (since < 0) 1f else 1 - ease((since - 34) / (EBB - 36)).toFloat()
        val touch = { x: Double, z: Double, much: Double ->
            for (a in REACHES) for (b in REACHES) Damp.touch(level, x + a, z + b, height, (0.4 + 0.6 * much).toFloat(), since < 3, roll.told.slick)
        }
        val run = far - 0.075 * since.coerceAtLeast(0.0)
        val lapping = ease((age - Wave.GATHER) / 8) * if (since < 0) 1.0 else 1 - ease(since / 8)
        // It stands up out of the ground from its middle outwards.
        val wide = roll.wide * (0.45 + 0.55 * ease((age - 4) / 14))
        Waters(here, camera).apply {
            wave(here, roll.told.way, wide, roll.high, life, age, roll.told.id and 63, ground::at, run, lapping, deep = roll.high * STEEP, there = { roll.there(it, partial) }, touch = touch.takeIf { roll.damp != roll.age && there > 0.5f && age > 5 })
        }.submit(context.poseStack(), context.submitNodeCollector(), camera, light, there)
        roll.damp = roll.age
        if (age < Wave.GATHER + 8) Waters(roll.told.from, camera).apply {
            pool(roll.told.from, roll.wide * 0.42, age, ease((age - 1) / 8) * (1 - ease((age - Wave.GATHER) / 8)), 5, ground::at)
        }.submit(context.poseStack(), context.submitNodeCollector(), camera, light, 0.85f)
        // Leaves and grass that it has torn up go with it.
        val winds = Winds(context, level, light)
        val length = Wave.reach(roll.told.full)
        for (k in 0 until 4) {
            val off = roll.side.scale(roll.wide * (k / 3.0 - 0.5) * 0.8)
            winds.litter({ q -> roll.told.from.add(off).add(roll.told.way.scale(length * q)).let { Vec3(it.x, ground.at(it.x, it.z) + 0.3, it.z) } }, roll.told.way, length, 0.38, 14, (age - Wave.GATHER).toFloat(), lift = roll.high * 0.5, drag = 3.2, seed = k)
        }
        winds.submit()
    }

    private const val STRANDS = 4
    private const val ARCS = 20
    private const val LOWERS = 10
    private const val LONGEST = 70
    private const val EBB = 66
    /** Its foot is so far before the middle of it: that is where it meets what it parts round. */
    private const val LEADS = 0.6
    /** How long the wall is from back to front, by its height: whoever calls it stands right behind it. */
    private const val STEEP = 0.46
    private const val AZURE = 0x1F86FF
    private const val PALE = 0xB4E6FF
    private val REACHES = doubleArrayOf(-0.15, 0.15)
    private val RISE = listOf(0.0 to 0.0, 5.0 to 0.05, 9.0 to 0.16, 14.0 to 0.3, 26.0 to 0.42, 44.0 to 0.52, 60.0 to 0.55)
    private val FALL = listOf(0.0 to 0.5, 6.0 to 0.61, 13.0 to 0.73, 27.0 to 0.86, 50.0 to 1.0)
}
