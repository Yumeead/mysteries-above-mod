package me.vangoo.mysteries.client.render

import me.vangoo.mysteries.client.ClientOptions
import me.vangoo.mysteries.client.render.Waters.Companion.ease
import me.vangoo.mysteries.client.render.arts.chance
import me.vangoo.mysteries.client.render.Aloft.of
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.net.payload.TyrantShape
import me.vangoo.mysteries.pathways.tyrant.WindWalk
import me.vangoo.mysteries.pathways.tyrant.WindWalk.State
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance
import net.minecraft.client.resources.sounds.SoundInstance
import net.minecraft.core.BlockPos
import net.minecraft.sounds.SoundSource
import net.minecraft.tags.FluidTags
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * The wind under the feet as it is seen and heard ([WindWalk]). At rest there is next to nothing of it; a run draws it out behind
 * the heels; flight is a whirl from the feet to the waist. How much of it is left can be told from it, from outside and from
 * within: it grows narrow and loses leaves, its hum thins to a whistle, and in its last seconds it lets one sag.
 */
object WindFeet {

    private class Whirl(val body: Int) {
        var state = State.NONE
        /** How much there is of each, 0 → 1. */
        var here = 0f
        var run = 0f
        var fly = 0f
        var glide = 0f
        /** Ticks of flight left, told every now and then and counted here in between. */
        var left = 0
        var told = -1
        /** Whether the feet are on the ground, 0 → 1. */
        var low = 0f
        /** Where the body was, tick by tick; the last is now. */
        val way = ArrayDeque<Vec3>()
        /** Which way it was going at each of those, turning no quicker than air can, and whether it touched the ground. */
        val steps = ArrayDeque<Step>()
        /** Ticks since the wind last failed for a moment. */
        var sag = 99
        /** How the body bears itself upon it. */
        val poise = Aloft.Poise()
        val full: Float get() = (left / WindWalk.FAILING.toFloat()).coerceIn(0f, 1f)
    }

    private class Step(val way: Vec3, val ground: Boolean)

    private val whirls = HashMap<Int, Whirl>()
    private var hum: Hum? = null

    /** How much of one's own wind is gone, for the card of [power], which empties with it; `null`: it is another power, or not called upon. */
    fun spent(power: String): Float? =
        whirls[Minecraft.getInstance().player?.id]?.takeIf { it.state != State.NONE && power == "tyrant_wind_flight" }?.let { 1 - it.left / WindWalk.FULL.toFloat() }

    internal fun bearing(body: Entity, partial: Float): Aloft.Bearing? = whirls[body.id]?.poise?.at(body.tickCount + partial, partial)

    /** How far forwards [body] leans in flight, in radians. */
    fun lean(body: Int): Float = whirls[body]?.poise?.at(0f, 1f)?.lean ?: 0f

    fun clear() {
        whirls.clear()
        hum = null
    }

    fun tick() {
        val client = Minecraft.getInstance()
        val level = client.level ?: return clear()
        for (player in level.players()) {
            val air = WindWalk.of(player)
            if (air.state == State.NONE && player.id !in whirls) continue
            val w = whirls.getOrPut(player.id) { Whirl(player.id) }
            val before = w.left
            if (air.bits != w.told) { w.told = air.bits; w.left = air.left } else if (air.state == State.FLIES) w.left = (w.left - 1).coerceAtLeast(0)
            w.state = air.state
            fun to(at: Float, on: Boolean, up: Float, down: Float) = (at + if (on) up else -down).coerceIn(0f, 1f)
            val went = Vec3(player.x - player.xo, 0.0, player.z - player.zo)
            w.here = to(w.here, air.state != State.NONE, 0.1f, 0.06f)
            w.run = to(w.run, air.state == State.UNDERFOOT && player.isSprinting && went.lengthSqr() > 0.02, 0.12f, 0.07f)
            w.low = to(w.low, player.onGround(), 0.25f, 0.12f)
            w.fly = to(w.fly, air.state == State.FLIES, 0.08f, 0.05f)
            w.glide = to(w.glide, air.state == State.GLIDES, 0.12f, 0.08f)
            w.sag++
            if (air.state == State.FLIES && SAGS.any { it in w.left until before }) {
                w.sag = 0
                if (player === client.player && !ClientOptions.reducedMotion) player.deltaMovement = player.deltaMovement.add(0.0, -0.3, 0.0)
            }
            if (w.poise.tick(player, air.state, w.full, w.sag)) lift(level, player, player === client.player)
            w.way.addLast(player.position())
            while (w.way.size > LINE) w.way.removeFirst()
            val held = w.steps.lastOrNull()?.way ?: Vec3.ZERO
            w.steps.addLast(Step(if (went.lengthSqr() < 4e-4) held else held.lerp(went.normalize(), if (held == Vec3.ZERO) 1.0 else 0.3), player.onGround()))
            while (w.steps.size > LINE) w.steps.removeFirst()
            if (w.run > 0.3f && player.onGround()) foam(level, player, went)
        }
        whirls.values.removeIf { level.getEntity(it.body) == null || it.state == State.NONE && it.here <= 0f && it.fly <= 0f && it.run <= 0f && it.glide <= 0f && it.poise.idle }
        val own = client.player ?: return
        if (whirls[own.id]?.state == State.FLIES && hum?.isStopped != false) hum = Hum(own).also(client.soundManager::play)
    }

    /** The wind throws the body up, and goes out over the ground from under it. */
    private fun lift(level: ClientLevel, player: Player, own: Boolean) {
        val floor = floor(level, player.position())
        val near = player.y - floor < 3
        Gales.accept(TyrantShape.Cushion(if (near) Vec3(player.x, floor, player.z) else player.position(), if (near) 0.6f else 0.2f))
        level.playLocalSound(player.x, player.y, player.z, ModSounds.WIND_CUSHION, SoundSource.PLAYERS, 0.7f, 1.35f, false)
        if (own) player.deltaMovement = player.deltaMovement.add(0.0, LIFT, 0.0)
    }

    private fun floor(level: ClientLevel, feet: Vec3): Double = Tides.Ground(level, feet.y - 3, wall = 0.0).let { ground -> (0..2).map { ground.at(feet.x, feet.z) }.first() }

    /** On water two whiskers of foam run out from the feet. */
    private fun foam(level: ClientLevel, player: Player, went: Vec3) {
        val under = BlockPos.containing(player.x, player.y - 0.2, player.z)
        if (went.lengthSqr() < 0.01 || !level.getFluidState(under).`is`(FluidTags.WATER)) return
        val way = went.normalize()
        val side = Vec3(-way.z, 0.0, way.x)
        Tides.whisker(player.id, Vec3(player.x, player.y + 0.02, player.z), side, 1.0)
        val r = level.random
        repeat(3) { Tides.fling(player.position().add(side.scale((r.nextDouble() - 0.5) * 0.5)), side.scale((r.nextDouble() - 0.5) * 0.3).add(way.scale(0.1)).add(0.0, 0.1 + 0.16 * r.nextDouble(), 0.0), player.y - 0.4, 0.05 + 0.05 * r.nextDouble()) }
    }

    /** What one who flies hears: even while there is enough, then thinner and higher; with a scrap of silence when it fails for a moment. */
    private class Hum(private val player: LocalPlayer) : AbstractTickableSoundInstance(ModSounds.WIND_HUM, SoundSource.PLAYERS, SoundInstance.createUnseededRandom()) {
        init {
            looping = true
            delay = 0
            relative = true
            volume = 0.01f
            pitch = 0.75f
        }

        override fun tick() {
            val w = whirls[player.id]
            if (player.isRemoved || w == null || w.fly <= 0f) return stop()
            val speed = player.deltaMovement.length().toFloat().coerceAtMost(1f)
            val to = if (w.sag < 6) 0f else w.fly * (0.35f + 0.4f * speed) * (0.45f + 0.55f * w.full)
            volume += (to - volume) * if (w.sag < 6) 0.6f else 0.12f
            pitch += (0.75f + 0.15f * speed + 0.85f * (1 - w.full) - pitch) * 0.1f
        }
    }

    // ── Drawing ──────────────────────────────────────────────────────────────

    fun submit(context: LevelRenderContext) {
        if (whirls.isEmpty()) return
        val client = Minecraft.getInstance()
        val level = client.level ?: return
        val partial = client.deltaTracker.getGameTimeDeltaPartialTick(false)
        for (w in whirls.values) {
            val body = level.getEntity(w.body) as? Player ?: continue
            if (body.isInvisible || body.isSpectator) continue
            val feet = body.getPosition(partial)
            val age = body.tickCount + partial
            val winds = Winds(context, level, Waters.lit(level, feet.add(0.0, 0.3, 0.0), feet.add(0.0, 1.2, 0.0)))
            val own = Whips.firstPerson(body)
            if (w.here > 0.02f && w.fly < 0.9f && w.glide < 0.5f) ankles(winds, w, feet, age, partial)
            if (w.fly > 0.02f) {
                if (own) edges(winds, body, w, age, partial) else whirl(winds, w, body, feet, age, partial)
                below(winds, level, w, feet, age)
            }
            if (w.glide > 0.02f) trail(winds, w, body, age, partial, own)
            winds.submit()
        }
    }

    /**
     * A curl about the ankles; at a run it is drawn out behind the heels, and takes what lies there with it. It lies along the way
     * the feet have really gone, so a turn bends it and nothing in it jumps: air stirred at a place stays at that place.
     */
    private fun ankles(winds: Winds, w: Whirl, feet: Vec3, age: Float, partial: Float) {
        val still = w.here * (1 - w.fly) * (1 - w.run) * w.low
        if (still > 0.05f) for (k in 0..1) {
            val turn = age * 0.21 + k * PI
            winds.streaks({ q -> val a = turn + q * 2.4; val r = 0.42 + 0.1 * sin(a * 2 + k); feet.add(cos(a) * r, 0.14 + 0.13 * k + 0.05 * sin(q * 5 + age * 0.1), sin(a) * r) }, 1, 0.0, 0.08f, age, still * 0.85f, k)
        }
        if (w.run < 0.05f || w.way.size < 5) return
        val long = minOf(DRAWN, w.way.size - 2.0)
        /** So many ticks ago: where the feet were, and to the side of where they went. */
        fun past(ago: Double, hand: Double, off: Double): Vec3 {
            val s = (w.way.size - 2 + partial - ago).coerceIn(0.0, w.way.size - 1.0)
            val i = s.toInt().coerceAtMost(w.way.size - 2)
            val way = w.steps[i].way.lerp(w.steps[i + 1].way, s - i)
            return w.way[i].lerp(w.way[i + 1], s - i).add(-way.z * hand * off, 0.0, way.x * hand * off)
        }
        for (hand in listOf(-1.0, 1.0)) winds.streaks({ q ->
            val ago = long * (1 - q)
            // Each heel in its turn, and what it has thrown up goes on rising where it was.
            val beat = 0.5 + 0.5 * sin((age - ago) * 0.55 + hand * PI / 2)
            past(ago, hand, 0.16 + 0.35 * (1 - q)).add(0.0, 0.14 + 0.1 * beat + (0.18 + 0.2 * beat) * (1 - q), 0.0)
        }, 4, 0.2, 0.13f, age, w.run, w.body + hand.toInt(), points = 22)
        drift(winds, w, age, 1.6, 15, 0.8)
    }

    /** What the last steps have stirred up: each place of the way gives its own, and they stay where they were as the body goes on. */
    private fun drift(winds: Winds, w: Whirl, age: Float, drag: Double, many: Int, lift: Double) {
        for ((i, p) in w.way.withIndex()) if ((age.toInt() - (w.way.size - 1 - i)) % 2 == 0) {
            val born = age.toInt() - (w.way.size - 1 - i)
            val step = w.steps[i]
            val way = if (step.ground && step.way.lengthSqr() > 0.1) step.way.normalize() else continue
            winds.litter({ q -> p.add(way.scale(0.6 * q)).add(0.0, 0.2, 0.0) }, way.scale(-1.0), 0.6, 2.0, many / 3, age - born, lift, drag, seed = born)
        }
    }

    /** A funnel that stands under the feet and opens to the waist, and lies down behind the body when that does; failing it draws in, and the leaves it held fall out of it. */
    private fun whirl(winds: Winds, w: Whirl, body: Player, feet: Vec3, age: Float, partial: Float) {
        val full = 0.3 + 0.7 * w.full
        // Behind one who lies upon it, it is a narrow tail from the feet: about the waist it would hide the body from behind.
        val how = w.poise.at(age, partial)
        val tail = how.fast
        val there = w.fly * (if (w.sag < 7) 0.3f else 1f) * (1 - 0.35f * tail)
        val turn = Aloft.turn(how, body, partial)
        val along = turn.of(0f, 1f, 0f)
        val side = turn.of(1f, 0f, 0f)
        val out = turn.of(0f, 0f, 1f)
        val upright = cos(how.lean.toDouble()).coerceAtLeast(0.0)
        val middle = feet.add(0.0, Aloft.HEART + how.height, 0.0)
        fun round(a: Double, r: Double) = side.scale(cos(a) * r).add(out.scale(sin(a) * r))
        val back = w.way.first().subtract(w.way.last()).let { if (it.length() > 2) it.normalize().scale(2.0) else it }
        /** Where its axis is, and how wide it is there: [up] 0 its point, 1 the waist. The point is a little behind the body. */
        fun heart(up: Double) = middle.add(along.scale(-0.75 - tail * (0.65 + 1.0 * (1 - up)) + 1.65 * up - Aloft.HEART))
            .add(back.scale((1 - up) * 0.32 * upright)).add(side.scale(0.12 * (1 - up) * sin(age * 0.31))).add(out.scale(0.12 * (1 - up) * cos(age * 0.27)))
        fun wide(up: Double) = (0.1 + 0.68 * up * (0.6 + 0.4 * up)) * full * (1 - 0.45 * tail)
        for (k in 0 until (5 + 6 * w.full).toInt()) {
            val from = age * (0.62 - 0.05 * (k % 3)) + k * 2.4
            val low = 0.5 * chance(k, 3, 9)
            winds.streaks({ q ->
                val up = low + (1 - low) * (0.35 + 0.65 * chance(k, 4, 9)) * q
                heart(up).add(round(from + q * 5.6, wide(up)))
            }, 1, 0.0, (0.09 + 0.06 * chance(k, 5, 9)).toFloat() * (0.6f + 0.4f * w.full), age, there, k, points = 30)
        }
        for (i in 0 until LEAVES) {
            // Each goes round for a while and up; the less wind there is, the more of them drop out.
            val span = 22f + 10 * chance(i, 1, 6)
            val beat = age / span + chance(i, 2, 6)
            val n = beat.toInt()
            val t = (beat - n).toDouble()
            val falls = chance(i, n, 7) > 0.15 + 0.85 * w.full
            val up = if (falls) 0.55 - 0.1 * t else 0.1 + 0.85 * t
            val a = age * 0.45 + i * 2.1
            val r = wide(up) * (1.05 + 0.25 * chance(i, n, 8)) + if (falls) 0.5 * t else 0.0
            winds.leaf(heart(up).add(round(a.toDouble(), r)).add(0.0, if (falls) -2.6 * t * t else 0.0, 0.0), 0.13f * there * sin(PI * (0.08 + 0.9 * t)).toFloat(), age * 0.4f + i, i)
        }
    }

    /** The grass under one who flies low goes round and lies down. */
    private fun below(winds: Winds, level: ClientLevel, w: Whirl, feet: Vec3, age: Float) {
        val floor = floor(level, feet)
        val high = feet.y - floor
        if (high !in 0.1..5.5) return
        val much = 1 - high / 6
        for (k in 0 until (8 * much).toInt()) {
            val span = 18f
            val beat = age / span + k / 8f
            val n = beat.toInt()
            val a = 2 * PI * chance(k, n, 4) + 1.2 * (beat - n)
            val out = Vec3(cos(a), 0.0, sin(a))
            val round = Vec3(-out.z, 0.0, out.x).add(out.scale(0.7)).normalize()
            val at = Vec3(feet.x, floor + 0.2, feet.z).add(out.scale(0.5 + 0.7 * chance(k, n, 5)))
            winds.litter({ q -> at.add(round.scale(0.4 * q)) }, round, 0.4, 2.0, 3, (beat - n) * span, lift = 0.35, drag = 1.5 * w.fly, seed = n * 8 + k)
        }
    }

    /** For one's own eyes the whirl is out of sight: the wind goes by at the edges of it, and there is less of it as it fails. */
    private fun edges(winds: Winds, body: Player, w: Whirl, age: Float, partial: Float) {
        val eye = body.getEyePosition(partial)
        val look = body.getViewVector(partial)
        val side = look.cross(Vec3(0.0, 1.0, 0.0)).let { if (it.lengthSqr() < 1e-4) return else it.normalize() }
        val up = side.cross(look)
        val speed = body.deltaMovement.length().coerceAtMost(1.2)
        val many = (4 + 10 * w.full).toInt()
        for (k in 0 until many) {
            val span = 13.0 - 6 * speed
            val beat = age / span + chance(k, 1, 1)
            val n = beat.toInt()
            val t = beat - n
            val a = 2 * PI * (k + 0.8 * chance(k, n, 2)) / many
            val r = 2.1 + 1.0 * chance(k, n, 3)
            // Below there is more of it than above: it comes from under the feet.
            val at = side.scale(cos(a) * r * 1.35).add(up.scale(sin(a) * r * 0.95 - 0.35))
            winds.streaks({ q -> eye.add(at.scale(1.12 - 0.12 * q)).add(look.scale(6.6 - 4.4 * t - (1.4 + 1.6 * speed) * (1 - q))) }, 1, 0.0, 0.16f, age, (w.fly * sin(PI * t) * (0.55 + 0.45 * speed) * if (w.sag < 7) 0f else 1f).toFloat(), k + n)
        }
    }

    /** All that is left of it when it cannot lift: two thin threads from the shoulders. */
    private fun trail(winds: Winds, w: Whirl, body: Player, age: Float, partial: Float, own: Boolean) {
        if (w.way.size < 5) return
        val line = w.way.toList()
        val way = line.last().subtract(line[line.size - 3]).let { if (it.lengthSqr() < 1e-3) return else it.normalize() }
        val side = way.cross(Vec3(0.0, 1.0, 0.0)).let { if (it.lengthSqr() < 1e-4) return else it.normalize() }
        val head = body.getPosition(partial).add(0.0, 0.3, 0.0)
        for (hand in listOf(-1.0, 1.0)) winds.streaks({ q ->
            val s = q * (line.size - 1)
            val i = s.toInt().coerceAtMost(line.size - 2)
            val at = line[i].add(0.0, 0.3, 0.0).lerp(if (i == line.size - 2) head else line[i + 1].add(0.0, 0.3, 0.0), s - i)
            // Before one's own eyes it runs on ahead a little, at the sides.
            at.add(side.scale(hand * (if (own) 1.5 else 0.55 + 0.25 * (1 - q)))).add(way.scale(if (own) 2.6 else 0.0)).add(0.0, 0.1 * abs(sin(q * 6 + age * 0.3)), 0.0)
        }, 2, 0.05, if (own) 0.05f else 0.09f, age, w.glide, w.body + hand.toInt())
    }

    private const val LINE = 14
    private const val LEAVES = 7

    /** Flight takes four tenths of it away each tick, so it is a block and a half in all. */
    private const val LIFT = 0.6

    /** The ticks of the way that a run is drawn out over. */
    private const val DRAWN = 11.0
    private val SAGS = intArrayOf(WindWalk.FALTERS, 60, 25)
}
