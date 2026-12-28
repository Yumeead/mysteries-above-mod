package me.vangoo.mysteries.gametest

import me.vangoo.mysteries.pathways.fool.abilities.Dreams
import me.vangoo.mysteries.world.SpiritWorld
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.Level
import net.minecraft.world.phys.Vec3

/**
 * The game left in another world and joined again: the join brings the body home, and it must be in one world only
 * afterwards. In two at once, the next step into another world threw and the player was lost to the server.
 */
@Suppress("UnstableApiUsage")
class DoorRejoinClientGameTest : FabricClientGameTest {

    override fun runTest(context: ClientGameTestContext) {
        if (skipped()) return
        val world = context.worldBuilder().create()
        val save = world.worldSave
        var home = Vec3.ZERO
        world.use {
            it.connection.waitForChunksRender()
            it.server.on { me -> home = me.position(); SpiritWorld.enter(me, spirit(me)) }
            context.waitTicks(20)
        }
        save.open().use {
            it.connection.waitForChunksRender()
            it.server.on { me -> settled(me, home); SpiritWorld.enter(me, spirit(me)) }
            context.waitTicks(20)
            it.server.on { me ->
                check(SpiritWorld.holds(me) && !me.isRemoved) { "Другий перехід не вдався" }
                SpiritWorld.leave(me, me.level().server.overworld())
                // A dream left from the wrong world is the same join by another road.
                Dreams.enter(me, me.position(), me.position().add(0.0, 0.0, 3.0))
                hop(me, me.level().server.getLevel(Level.NETHER)!!)
            }
            context.waitTicks(20)
        }
        save.open().use {
            it.connection.waitForChunksRender()
            it.server.on { me -> settled(me, home); hop(me, me.level().server.getLevel(Level.NETHER)!!) }
            context.waitTicks(20)
            it.server.on { me -> check(me.level().dimension() == Level.NETHER && !me.isRemoved) { "Після сну перехід не вдався" } }
        }
    }

    private fun settled(me: ServerPlayer, home: Vec3) {
        val server = me.level().server
        val worlds = server.allLevels.filter { me in it.players() }.map { it.dimension().identifier().path }
        check(worlds == listOf("overworld") && me.level() === server.overworld()) { "Гравець у світах: $worlds" }
        check(me.position().distanceTo(home) < 1.0) { "Повернуто не туди: ${me.position()}" }
    }

    private fun hop(me: ServerPlayer, into: ServerLevel) {
        me.teleportTo(into, 0.5, 100.0, 0.5, emptySet(), 0f, 0f, true)
    }

    private fun spirit(me: ServerPlayer): ServerLevel = SpiritWorld.of(me.level().server)!!

    private fun TestServerContext.on(act: (ServerPlayer) -> Unit) = runOnServer<Throwable> { act(it.playerList.players.first()) }
}
