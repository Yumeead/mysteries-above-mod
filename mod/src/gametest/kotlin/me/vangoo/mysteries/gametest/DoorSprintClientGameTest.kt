package me.vangoo.mysteries.gametest

import me.vangoo.mysteries.pathways.visionary.Slumber
import me.vangoo.mysteries.world.MindWorld
import me.vangoo.mysteries.world.SpiritWorld
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.world.phys.Vec3
import kotlin.math.hypot

/**
 * Flying with the sprint key down, in both worlds one flies through. Single-player is spared the server's own limit of ten
 * blocks a tick, so the speed is checked against it here; what is measured besides is whether the chunks keep up.
 */
class DoorSprintClientGameTest : DoorSpirit_() {

    override fun runTest(context: ClientGameTestContext) = scene(context) { server ->
        plunge(context, server)
        fly(context, server, "spirit", 8)
        server.on { srv, me -> SpiritWorld.leave(me, srv.overworld()) }
        context.waitTicks(20)
        // The Mind World by the power itself: it keeps the real land under the flier loaded, and that is what weighs.
        server.runCommand("mysteries become Visionary 5 @a")
        context.waitTicks(10)
        server.runCommand("execute as @a at @s run summon minecraft:villager ~2 ~ ~2 {NoAI:1b}")
        context.waitTicks(5)
        server.on { srv, _ -> srv.overworld().allEntities.filterIsInstance<net.minecraft.world.entity.npc.villager.Villager>().forEach(Slumber::fallAsleep) }
        context.waitTicks(3)
        cast(server, "visionary_dream_traversal")
        context.waitTicks(60)
        check(server.computeOnServer<Boolean, Throwable> { srv -> MindWorld.holds(srv.playerList.players.first()) }) { "Not in the Mind World" }
        fly(context, server, "mind", 8)
    }

    private fun fly(context: ClientGameTestContext, server: net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext, world: String, notch: Int) {
        context.runOnClient<Throwable> { it.player!!.inventory.selectedSlot = notch }
        context.input.lookAt(-90f, 0f)
        context.waitTicks(10)
        context.input.holdKey { it.keySprint }
        context.input.holdKey { it.keyUp }
        var fastest = 0.0
        var missing = 0
        var slowest = 0L
        var frames = Int.MAX_VALUE
        var total = 0L
        var was = context.computeOnClient<Vec3, Throwable> { it.player!!.position() }
        val from = was
        val began = System.nanoTime()
        repeat(TICKS) {
            context.waitTick()
            val now = context.computeOnClient<Vec3, Throwable> { mc ->
                val at = mc.player!!.chunkPosition()
                if (!mc.level!!.chunkSource.hasChunk(at.x, at.z)) missing++
                frames = minOf(frames, mc.fps)
                mc.player!!.position()
            }
            fastest = maxOf(fastest, hypot(now.x - was.x, now.z - was.z))
            was = now
            val tick = server.computeOnServer<Long, Throwable> { srv -> srv.tickTimesNanos[srv.tickCount % 100].let { t -> if (t == 0L) srv.averageTickTimeNanos else t } }
            slowest = maxOf(slowest, tick)
            total += tick
        }
        val took = (System.nanoTime() - began) / 1_000_000
        context.input.releaseKey { it.keyUp }
        context.input.releaseKey { it.keySprint }
        println("SPRINT $world notch=$notch: ${from.distanceTo(was).toInt()} blocks in $TICKS ticks ($took ms), fastest %.2f a tick, $missing ticks over no chunk, server tick avg %.2f ms, worst %.2f ms, at least $frames fps".format(fastest, total / 1e6 / TICKS, slowest / 1e6))
        // Two of the client's packets may reach the server in one tick, and it then allows only seven blocks each.
        check(fastest < 7) { "The server would throw such a flier back: $fastest a tick" }
        context.waitTicks(20)
    }

    private companion object { const val TICKS = 120 }
}
