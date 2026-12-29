package me.vangoo.mysteries.client.render

import me.vangoo.mysteries.client.render.Waters.Companion.ease
import me.vangoo.mysteries.net.payload.TyrantShape.Break
import me.vangoo.mysteries.net.payload.TyrantShape.Caught
import me.vangoo.mysteries.net.payload.TyrantShape.Lunge
import me.vangoo.mysteries.pathways.tyrant.abilities.SailorBody
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.model.Model
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.tags.FluidTags
import net.minecraft.util.LightCoordsUtil
import net.minecraft.util.Mth
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.vehicle.boat.AbstractBoat
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.CollisionContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * The Tyrant's sea about the bodies it carries: the swell of the Sea Lunge, the strands that wind round one who darts through
 * water or air, and the wake of a Sailor who swims. Each follows the body as this client sees it, so none of them lags.
 *
 * [steer] is the part of the Sailor's body only their own client can do: players and boats are moved by whoever steers them.
 */
object Tides {

    private class Ride(val body: Int, val way: Vec3, val kind: Lunge.Kind, val seed: Int, var at: Vec3) {
        var age = 0
        /** Its age when the sea let go; -1: it still carries. */
        var broke = -1
        var wall = false
        /** How far off the wall was that it broke upon. */
        var short = 0.0
        /** Where it has been, a place a tick, the newest last. */
        val path = ArrayList<Vec3>()
        /** The age at which the ground under it was last made wet. */
        var damp = -1
        val from = at
        var struck = false
        /** Whom the water has taken along, and how far to its side each was. */
        val prey = HashMap<Entity, Double>()
    }

    /** A drop: thrown up where the water struck a wall, or running off a wet body. */
    private class Drop(var at: Vec3, var way: Vec3, val floor: Double, val size: Double, val rgb: Int = 0xFFFFFF) { var age = 0; var was = at }

    /** Foam left on the face of the water by a swimmer. */
    private class Foam(val at: Vec3, val side: Vec3, val much: Double) { var age = 0 }

    private val rides = ArrayList<Ride>()
    private val drops = ArrayList<Drop>()
    private val wakes = HashMap<Int, ArrayDeque<Foam>>()

    fun accept(payload: Lunge) {
        val level = Minecraft.getInstance().level ?: return
        val body = level.getEntity(payload.body) ?: return
        // One body rides one wave: the first of two falls where the second begins.
        rides.filter { it.body == payload.body && it.broke < 0 }.forEach { it.broke = it.age }
        rides += Ride(payload.body, payload.way, payload.kind, payload.body * 31 + rides.size, body.position())
    }

    fun accept(payload: Caught) {
        val level = Minecraft.getInstance().level ?: return
        val ride = rides.lastOrNull { it.body == payload.body && it.broke < 0 } ?: return
        val prey = level.getEntity(payload.prey)?.takeIf { it !== Minecraft.getInstance().player } ?: return
        ride.prey[prey] = prey.position().subtract(ride.at).dot(aside(ride)).coerceIn(-0.9, 0.9)
    }

    fun accept(payload: Break) = rides.filter { it.body == payload.body && it.broke < 0 }.forEach {
        it.broke = it.age
        it.wall = payload.wall
        if (payload.wall) reach(it)
    }

    private fun aside(ride: Ride) = Vec3(-ride.way.z, 0.0, ride.way.x)

    /** How far the wall is that it broke on. */
    private fun reach(ride: Ride) {
        val level = Minecraft.getInstance().level ?: return
        // This client sees the body a little behind where it struck.
        val eye = ride.at.add(0.0, 0.3, 0.0)
        val hit = level.clip(ClipContext(eye, eye.add(ride.way.scale(4.0)), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()))
        ride.short = if (hit.type == HitResult.Type.MISS) 0.7 else (eye.distanceTo(hit.location) - 0.15).coerceAtLeast(0.2)
        ride.struck = hit.type != HitResult.Type.MISS
    }

    /** Against a wall the water goes up it, and comes down as rain. */
    private fun splash(ride: Ride) {
        val level = Minecraft.getInstance().level ?: return
        val from = ride.at.add(ride.way.scale(ride.short))
        if (ride.struck) Damp.wall(level, from, ride.way, Ground(level, ride.at.y).at(ride.at.x, ride.at.z))
        fun r() = level.random.nextDouble()
        repeat(90) {
            val off = (r() - 0.5) * 2.6
            val up = (0.16 + 0.42 * r() * r()) * (1 - 0.18 * off * off)
            drops += Drop(from.add(aside(ride).scale(off)).add(0.0, r() * 0.9 - 0.4, 0.0), ride.way.scale(-0.02 - 0.12 * r()).add(aside(ride).scale(off * 0.05 + (r() - 0.5) * 0.1)).add(0.0, up, 0.0), ride.at.y - 1.2, 0.07 + 0.05 * r())
        }
    }

    /** A drop of foam thrown from [at]; under [floor] it is gone. */
    internal fun fling(at: Vec3, way: Vec3, floor: Double, size: Double) { drops += Drop(at, way, floor, size) }

    /** Sea water dripping from [at]. The vanilla drop is of another, far bluer water. */
    fun drip(at: Vec3) { drops += Drop(at, Vec3.ZERO, at.y - 3, 0.06, DRIP) }

    fun clear() {
        rides.clear()
        drops.clear()
        wakes.clear()
        Damp.clear()
    }

    fun tick() {
        val level = Minecraft.getInstance().level ?: return clear()
        Damp.tick()
        rides.removeIf { ride ->
            ride.age++
            val body = level.getEntity(ride.body)
            if (ride.broke < 0 && (body == null || ride.age > LONGEST)) ride.broke = ride.age
            if (ride.broke < 0 && body != null) {
                ride.at = body.position()
                ride.path += if (ride.kind == Lunge.Kind.WAVE) body.position() else body.boundingBox.center
                if (ride.kind == Lunge.Kind.SPIN) repeat(7) { bubble(level, body.boundingBox.center.add(scatter(level, 0.5)), ride.way.scale(-0.1)) }
            }
            if (ride.broke < 0 && body != null) for ((prey, side) in ride.prey) if (prey.isAlive && !prey.isRemoved) {
                val at = body.position().add(ride.way.scale(1.15 + sight(body))).add(aside(ride).scale(side)).add(0.0, -0.45, 0.0)
                prey.setPos(prey.position().lerp(at, if (ride.kind == Lunge.Kind.WAVE) 0.75 else 0.9))
            }
            // Not before the crest is there: it has the last of the way to run yet.
            if (ride.wall && ride.age - ride.broke == 3) splash(ride)
            ride.broke >= 0 && ride.age - ride.broke > (if (ride.kind == Lunge.Kind.WAVE) EBB else TRAIL)
        }
        drops.removeIf {
            it.was = it.at
            it.at = it.at.add(it.way)
            it.way = it.way.scale(0.97).add(0.0, -0.055, 0.0)
            ++it.age > 40 || it.at.y < it.floor || it.age > 1 && !level.getBlockState(BlockPos.containing(it.at)).getCollisionShape(level, BlockPos.containing(it.at)).isEmpty
        }
        for (player in level.players()) if (SailorBody.of(player) != null) swim(level, player)
        wakes.values.removeIf { wake ->
            wake.forEach { it.age++ }
            while (wake.isNotEmpty() && wake.first().age > WAKE) wake.removeFirst()
            wake.isEmpty()
        }
    }

    private fun scatter(level: ClientLevel, by: Double) = Vec3((level.random.nextDouble() - 0.5) * 2 * by, (level.random.nextDouble() - 0.5) * 2 * by, (level.random.nextDouble() - 0.5) * 2 * by)

    private fun bubble(level: ClientLevel, at: Vec3, way: Vec3) {
        if (level.getFluidState(BlockPos.containing(at)).`is`(FluidTags.WATER)) level.addParticle(ParticleTypes.BUBBLE, at.x, at.y, at.z, way.x, way.y, way.z)
    }

    /** A sleeve of bubbles behind one who swims fast, and near the top of the water foam that parts to both sides. */
    private fun swim(level: ClientLevel, player: Player) {
        val went = Vec3(player.x - player.xo, player.y - player.yo, player.z - player.zo)
        val pace = went.length()
        if (!player.isInWater || player.isPassenger || pace < 0.12) return
        val back = went.scale(-1 / pace)
        val much = ((pace - 0.1) / 0.15).coerceIn(0.3, 1.0)
        repeat((1 + 3 * much).toInt()) { bubble(level, player.boundingBox.center.add(back.scale(0.5 + 0.6 * level.random.nextDouble())).add(scatter(level, 0.28)), went.scale(0.12)) }
        val top = surface(level, player) ?: return
        if (top - player.boundingBox.maxY > 1.1 || top < player.y) return
        val side = Vec3(-went.z, 0.0, went.x).let { if (it.lengthSqr() < 1e-5) return else it.normalize() }
        wakes.getOrPut(player.id) { ArrayDeque() } += Foam(Vec3(player.x, top + 0.02, player.z).add(back.scale(0.3).multiply(1.0, 0.0, 1.0)), side, much)
    }

    /** The same foam from under the feet of one who runs over water. */
    internal fun whisker(body: Int, at: Vec3, side: Vec3, much: Double) { wakes.getOrPut(body) { ArrayDeque() } += Foam(at, side, much) }

    /** How high the open face of the water over [player] is. */
    private fun surface(level: ClientLevel, player: Player): Double? {
        val pos = BlockPos.containing(player.x, player.y + 0.1, player.z).mutable()
        var top: Double? = null
        for (i in 0..3) {
            val fluid = level.getFluidState(pos)
            if (!fluid.`is`(FluidTags.WATER)) return top
            top = pos.y + fluid.getHeight(level, pos).toDouble()
            pos.move(0, 1, 0)
        }
        return null
    }

    // ── Steering ────────────────────────────────────────────────────────────

    /** After the player's own move of this tick: the water holds a Sailor back less, and a boat with a Seafarer in it runs faster. */
    fun steer() {
        val client = Minecraft.getInstance()
        if (client.isPaused) return
        val player = client.player ?: return
        val boat = player.vehicle as? AbstractBoat
        if (boat != null) {
            if (boat.controllingPassenger !== player || !boat.isInWater || !player.input.keyPresses.forward()) return
            if (boat.passengers.none { (SailorBody.of(it) ?: 10) <= 7 }) return
            // Half as much again as vanilla's own push (0.04), and so half as much again of its top speed.
            val turn = Math.toRadians(boat.yRot.toDouble())
            boat.deltaMovement = boat.deltaMovement.add(-sin(turn) * 0.02, 0.0, cos(turn) * 0.02)
            return
        }
        if (SailorBody.of(player) == null || !player.isInWater || player.isPassenger || player.abilities.flying || player.hasEffect(MobEffects.DOLPHINS_GRACE)) return
        // Vanilla has just taken this much of the speed; a dolphin's friend keeps 0.96 of it.
        val less = GRACE / if (player.isSprinting) 0.9 else 0.8
        player.deltaMovement = player.deltaMovement.multiply(less, 1.0, less)
    }

    // ── The rider ───────────────────────────────────────────────────────────

    private val STANDS: RenderStateDataKey<Float> = RenderStateDataKey.create { "mysteries_above:swell_rider" }

    /** One who rides a wave does not run on it. */
    @JvmStatic
    fun extract(entity: LivingEntity, state: LivingEntityRenderState, partial: Float) {
        val ride = rides.lastOrNull { it.body == entity.id && it.kind != Lunge.Kind.SPIN }
        val up = if (ride == null) 0.0 else ease((ride.age + partial) / 8.0) * if (ride.broke < 0) 1.0 else 1 - ease((ride.age - ride.broke + partial) / 6.0)
        state.setData(STANDS, up.toFloat().takeIf { it > 0f })
        state.walkAnimationSpeed *= 1 - up.toFloat()
        if (up <= 0) return
        // Side on to where it goes, as one stands on a board, and looking there still.
        val turn = (up * (52 + 7 * sin(state.ageInTicks * 0.31))).toFloat()
        state.bodyRot += turn
        state.yRot -= turn
    }

    /** Legs wide, and arms out before and behind to keep the balance: they go up and down in turn as the water rocks. */
    internal fun bend(model: Model<*>, state: Any?) {
        val up = (state as? LivingEntityRenderState)?.getData(STANDS) ?: return
        val root = model.root()
        val rock = sin(state.ageInTicks * 0.45f)
        val sway = 0.26f * rock + 0.08f * sin(state.ageInTicks * 1.1f)
        fun part(name: String, x: Float, z: Float) {
            if (!root.hasChild(name)) return
            val part = root.getChild(name)
            part.xRot = Mth.lerp(up, part.xRot, x)
            part.zRot = Mth.lerp(up, part.zRot, z)
        }
        part("right_leg", -0.12f, 0.42f + 0.1f * rock)
        part("left_leg", 0.1f, -0.42f + 0.1f * rock)
        part("right_arm", -0.2f, 1.15f + sway)
        part("left_arm", -0.3f, -1.15f + sway)
    }

    // ── Drawing ─────────────────────────────────────────────────────────────

    fun submit(context: LevelRenderContext) {
        Damp.submit(context)
        if (rides.isEmpty() && wakes.isEmpty() && drops.isEmpty()) return
        val client = Minecraft.getInstance()
        val level = client.level ?: return
        val camera = context.levelState().cameraRenderState.pos
        val partial = client.deltaTracker.getGameTimeDeltaPartialTick(false)
        for (ride in rides) {
            val body = if (ride.broke < 0) level.getEntity(ride.body) else null
            val place = body?.getPosition(partial) ?: ride.at
            val light = Waters.lit(level, place.add(0.0, 1.2, 0.0), place.add(0.0, 2.4, 0.0), place.subtract(ride.way))
            if (ride.kind == Lunge.Kind.WAVE) wave(context, level, camera, ride, place, partial, light, sight(level.getEntity(ride.body)))
            else strands(context, camera, ride, body?.let { place.add(0.0, it.bbHeight / 2.0, 0.0) }, partial, light, body === client.player && client.options.cameraType.isFirstPerson)
        }
        if (drops.isNotEmpty()) Waters(drops.first().at, camera).apply {
            for (d in drops) drop(d.was.lerp(d.at, partial.toDouble()), d.size, d.rgb)
        }.submit(context.poseStack(), context.submitNodeCollector(), camera, Waters.lit(level, drops.first().at, drops[drops.size / 2].at, drops.last().at))
        for (wake in wakes.values) {
            if (wake.size < 3) continue
            val waters = Waters(wake.last().at, camera)
            for (hand in listOf(-1.0, 1.0)) waters.froth(wake.size, { i -> val f = wake[i]; val t = f.age + partial; f.at.add(f.side.scale(hand * (0.25 + 0.045 * t))) }, { i -> wake[i].side.scale(0.14 + 0.012 * (wake[i].age + partial)) }) { i ->
                val f = wake[i]
                1.5 * f.much * (1 - (f.age + partial) / WAKE) * ease(i.toDouble()) * ease((wake.size - 1 - i) / 2.0)
            }
            waters.submit(context.poseStack(), context.submitNodeCollector(), camera, LightCoordsUtil.getLightCoords(level, BlockPos.containing(wake.last().at.add(0.0, 0.5, 0.0))))
        }
    }

    /** From one's own eyes the crest under the feet is below the edge of sight: for them it goes further ahead. */
    private fun sight(body: Entity?): Double = Minecraft.getInstance().let { if (body === it.player && it.options.cameraType.isFirstPerson) 2.3 else 0.0 }

    private fun wave(context: LevelRenderContext, level: ClientLevel, camera: Vec3, ride: Ride, place: Vec3, partial: Float, light: Int, sight: Double) {
        val age = (ride.age + partial).toDouble()
        val since = if (ride.broke < 0) -1.0 else age - ride.broke
        val ground = Ground(level, place.y)
        val floor = ground.at(place.x, place.z)
        val risen = along(RISE, if (since < 0) age else ride.broke.toDouble())
        val life = if (since < 0) risen else along(if (ride.wall) DASH else FALL, since).let { risen + (1 - risen) * ((it - 0.5) / 0.5).coerceIn(0.0, 1.0) }
        // It is a hand ahead of its rider, who stands on its back; and falling it runs on a little.
        val here = Vec3(place.x, floor, place.z).add(ride.way.scale(AHEAD + when {
            since < 0 -> sight * ease(age / 9)
            ride.wall -> maxOf(sight, (ride.short - AHEAD - 0.4) * ease(since / 4))
            else -> sight + 0.9 * ease(since / 9)
        }))
        val there = if (since < 0) 1f else 1 - ease((since - 30) / (EBB - 32)).toFloat()
        // The points of the wave stand further apart in places than the squares of the ground: each wets what is round it, or dry holes are left.
        val touch = { x: Double, z: Double, much: Double ->
            for (a in REACHES) for (b in REACHES) Damp.touch(level, x + a, z + b, place.y, (0.4 + 0.6 * much).toFloat(), since < 3)
        }
        // The water it passes through stays where it was; fallen, the water itself runs on.
        val run = place.subtract(ride.from).dot(ride.way) - 0.075 * since.coerceAtLeast(0.0)
        val roll = ease((age - 5) / 6) * if (since < 0) 1.0 else 1 - ease(since / 8)
        Waters(here, camera).apply {
            wave(here, ride.way, WIDE, HIGH, life, age, ride.seed, ground::at, run, roll, touch = touch.takeIf { ride.damp != ride.age && there > 0.5f })
        }.submit(context.poseStack(), context.submitNodeCollector(), camera, light, there)
        ride.damp = ride.age
        // What it ran together from.
        if (age < 17) Waters(here, camera).apply {
            pool(ride.path.firstOrNull() ?: place, 1.5, age, ease(age / 6) * (1 - ease((age - 9) / 8)), ride.seed, ground::at)
        }.submit(context.poseStack(), context.submitNodeCollector(), camera, light, 0.8f)
    }

    /** Three strands wound round the way one has gone; [head] is where one is now. */
    private fun strands(context: LevelRenderContext, camera: Vec3, ride: Ride, head: Vec3?, partial: Float, light: Int, own: Boolean) {
        val age = (ride.age + partial).toDouble()
        val gone = if (ride.broke < 0) 0.0 else (age - ride.broke) / TRAIL
        val line = ArrayList(ride.path.takeLast(TAIL))
        if (head != null) {
            if (line.isNotEmpty()) line.removeLast()
            line += head
            // Before one's own eyes there would be nothing at all: for them the water runs a little ahead, out along the edges.
            if (own) for (k in 1..2) line += head.add(ride.way.scale(k * 0.9))
        }
        if (line.size < 3) return
        val side = ride.way.cross(if (kotlin.math.abs(ride.way.y) > 0.95) Vec3(1.0, 0.0, 0.0) else Vec3(0.0, 1.0, 0.0)).normalize()
        val rise = side.cross(ride.way)
        val foamy = if (ride.kind == Lunge.Kind.SPIN) 0.75 else 0.3
        val waters = Waters(line.last(), camera)
        for (k in 0..2) {
            val path = line.mapIndexed { i, p ->
                val a = k * 2 * PI / 3 + (ride.path.size - line.size + i) * 0.62
                val r = (if (own) 1.15 else 0.6) * (0.75 + 0.25 * sin(i * 1.3 + k)) + 0.5 * gone
                p.add(side.scale(cos(a) * r)).add(rise.scale(sin(a) * r)).add(0.0, if (ride.kind == Lunge.Kind.SPIN) 0.0 else -0.9 * gone * gone, 0.0)
            }
            waters.strand(path, age, run = 0.3, froth = { q -> foamy * (0.4 + 0.6 * q) }) { q -> (if (own) 0.11 else 0.15) * sin(PI * (0.06 + 0.9 * q)).coerceAtLeast(0.0) * (1 - gone) }
        }
        waters.submit(context.poseStack(), context.submitNodeCollector(), camera, light, (1 - gone).toFloat())
    }

    /** [keys]: at what tick it is how far on; between them it goes evenly. */
    internal fun along(keys: List<Pair<Double, Double>>, t: Double): Double {
        val k = keys.indexOfLast { it.first <= t }.coerceIn(0, keys.size - 2)
        val (a, b) = keys[k] to keys[k + 1]
        return a.second + (b.second - a.second) * ((t - a.first) / (b.first - a.first)).coerceIn(0.0, 1.0)
    }

    /** How high the ground or still water is, asked once for a place in a frame. [wall]: how high over the feet of the water it is taken to be where something stands in the way. */
    internal class Ground(private val level: ClientLevel, private val near: Double, private val wall: Double = -1.0) {
        private val known = HashMap<Long, Double>()
        fun at(x: Double, z: Double): Double {
            val (i, k) = floor(x * 8).toInt() to floor(z * 8).toInt()
            return known.getOrPut(i.toLong() shl 32 or (k.toLong() and 0xFFFFFFFFL)) {
                val hit = level.clip(ClipContext(Vec3(x, near + 1.2, z), Vec3(x, near - 5, z), ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, CollisionContext.empty()))
                if (hit.type == HitResult.Type.MISS) near - 1 else if (hit.isInside) near + wall else hit.location.y
            }
        }
    }

    private const val LONGEST = 60
    private const val EBB = 58
    private const val TRAIL = 12
    private const val TAIL = 9
    private const val WAKE = 26
    private const val GRACE = 0.96
    private const val WIDE = 3.0
    private const val HIGH = 1.45
    private const val AHEAD = 0.45
    private val REACHES = doubleArrayOf(-0.15, 0.15)
    private const val DRIP = 0x86BCC8

    /** The life of a wave ([Waters.wave]) while it carries, and once it has let go. */
    private val RISE = listOf(0.0 to 0.0, 4.0 to 0.1, 8.0 to 0.22, 14.0 to 0.38, 24.0 to 0.48, 34.0 to 0.54)
    internal val FALL = listOf(0.0 to 0.5, 5.0 to 0.61, 11.0 to 0.73, 23.0 to 0.86, 42.0 to 1.0)
    internal val DASH = listOf(0.0 to 0.5, 4.0 to 0.69, 14.0 to 0.86, 32.0 to 1.0)
}
