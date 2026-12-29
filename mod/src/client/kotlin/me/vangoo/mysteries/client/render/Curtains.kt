package me.vangoo.mysteries.client.render

import me.vangoo.mysteries.client.render.Waters.Companion.ease
import me.vangoo.mysteries.net.payload.TyrantShape
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.world.phys.Vec3

/** The Wind-Blessed's wall of water: it stands up in an arc, runs down its own face as long as it stands, and sinks or tips over into a wave ([Billows]). */
object Curtains {

    private class Wall(val told: TyrantShape.Curtain) {
        var age = 0
        /** Its age when it went; -1: it stands. */
        var broke = -1
        var tips = false
        var damp = -1
        val wide = TyrantShape.Curtain.wide(told.full)
        val high = TyrantShape.Curtain.high(told.full)
    }

    private val walls = ArrayList<Wall>()

    fun accept(payload: TyrantShape.Curtain) { walls += Wall(payload) }

    fun accept(payload: TyrantShape.Break) = walls.filter { it.told.id == payload.body && it.broke < 0 }.forEach {
        it.broke = it.age
        it.tips = payload.wall
    }

    fun clear() = walls.clear()

    fun tick() {
        val level = Minecraft.getInstance().level ?: return clear()
        for (wall in walls) if (wall.broke < 0 && wall.age > 3) lap(level, wall)
        walls.removeIf {
            it.age++
            if (it.broke < 0 && it.age > TyrantShape.Curtain.TICKS + 20) it.broke = it.age
            it.broke >= 0 && it.age - it.broke > EBB
        }
    }

    /** Drops off its lip and at its foot. */
    private fun lap(level: ClientLevel, wall: Wall) {
        val r = level.random
        repeat(if (wall.age < 14) 9 else 3) {
            val at = wall.told.at((r.nextDouble() - 0.5) * wall.wide)
            val hand = if (r.nextBoolean()) 1.0 else -1.0
            if (r.nextInt(3) == 0) Tides.fling(at.add(0.0, wall.high * ease(wall.age / 9.0) + 0.05, 0.0), wall.told.way.scale(hand * (0.02 + 0.05 * r.nextDouble())).add(0.0, 0.05 + 0.08 * r.nextDouble(), 0.0), at.y - 0.5, 0.06 + 0.04 * r.nextDouble())
            else Tides.fling(at.add(0.0, 0.1, 0.0), wall.told.way.scale(hand * (0.04 + 0.08 * r.nextDouble())).add(0.0, 0.08 + 0.12 * r.nextDouble(), 0.0), at.y - 0.5, 0.06 + 0.05 * r.nextDouble())
        }
    }

    fun submit(context: LevelRenderContext) {
        if (walls.isEmpty()) return
        val client = Minecraft.getInstance()
        val level = client.level ?: return
        val camera = context.levelState().cameraRenderState.pos
        val partial = client.deltaTracker.getGameTimeDeltaPartialTick(false)
        for (wall in walls) {
            val told = wall.told
            val age = (wall.age + partial).toDouble()
            val since = if (wall.broke < 0) 0.0 else age - wall.broke
            val ground = Tides.Ground(level, told.from.y, wall = 0.0)
            // Falling into a wave it goes over; let alone it only sinks.
            val sinks = if (wall.tips) ease((since - 2) / 12) else ease(since / 15)
            val over = if (wall.tips) ease(since / 9) else 0.0
            val there = (1 - ease((since - 11) / 8)).toFloat()
            val light = Waters.lit(level, told.from.add(0.0, 1.0, 0.0), told.from.add(told.way.scale(1.0)).add(0.0, 1.5, 0.0), told.from.subtract(told.way).add(0.0, 1.5, 0.0))
            Waters(told.from, camera).apply {
                curtain(told::at, told.way, wall.wide, wall.high, age, TyrantShape.Curtain.RISES, sinks, over, told.id and 63, ground::at)
            }.submit(context.poseStack(), context.submitNodeCollector(), camera, light, there)
            if (wall.damp == wall.age || age < 3) continue
            wall.damp = wall.age
            val half = wall.wide / 2 * ease(age / TyrantShape.Curtain.RISES)
            var off = -half
            while (off <= half) {
                val at = told.at(off)
                val far = 0.35 + 0.9 * ease(age / 60) + 0.8 * sinks
                var d = -far
                while (d <= far) {
                    val p: Vec3 = at.add(told.way.scale(d))
                    Damp.touch(level, p.x, p.z, told.from.y, (1 - 0.6 * kotlin.math.abs(d) / far).toFloat(), wall.broke >= 0)
                    d += 0.2
                }
                off += 0.2
            }
        }
    }

    private const val EBB = 20
}
