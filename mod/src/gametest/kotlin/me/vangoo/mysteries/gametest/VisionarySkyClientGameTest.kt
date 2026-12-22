package me.vangoo.mysteries.gametest

import me.vangoo.mysteries.world.MindWorld
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.PositionMoveRotation
import net.minecraft.world.phys.Vec3

/**
 * The Sky of Spirituality alone (Visionary plan, §4.1): the northern lights over the Mind World from the dream layer, low,
 * high and straight up, and the same look some seconds later to see it move.
 * Run with `-Ponly=sky`; frames: `mod/build/run/clientGameTest/screenshots/visionary-sky-*`.
 */
@Suppress("UnstableApiUsage")
class VisionarySkyClientGameTest : FabricClientGameTest {

    override fun runTest(context: ClientGameTestContext) {
        if (skipped()) return
        context.worldBuilder().create().use { world ->
            world.connection.waitForChunksRender()
            val server = world.server
            server.runOnServer<Throwable> { srv -> 
                val me = srv.playerList.players.first()
                MindWorld.enter(me, MindWorld.of(srv)!!)
                // Every real visitor carries it (Sharp Vision), and it used to blow the night's fog up to bright blue.
                me.addEffect(MobEffectInstance(MobEffects.NIGHT_VISION, -1, 0, true, false, false))
            }
            context.waitTicks(40)
            context.runOnClient<Throwable> { if (!it.gui.hud.isHidden()) it.gui.hud.toggle() }

            fun shot(name: String, at: Vec3, yaw: Float, pitch: Float, settle: Int = 6) {
                server.runOnServer<Throwable> { srv ->
                    srv.playerList.players.first().connection.teleport(PositionMoveRotation(at, Vec3.ZERO, yaw, pitch), emptySet())
                }
                context.waitTicks(settle)
                context.takeScreenshot("visionary-sky-$name")
            }

            val layer = Vec3(0.0, 140.0, 0.0)
            shot("01-low", layer, 0f, -14f)
            shot("02-high", layer, 0f, -38f)
            shot("03-up", layer, 0f, -80f)
            shot("04-aside", layer, 120f, -25f)
            shot("05-level", layer, 240f, 0f)
            shot("06-later", layer, 0f, -38f, settle = 120)
            shot("07-far", Vec3(1500.0, 150.0, 900.0), 30f, -30f, settle = 40)
            shot("08-down", layer, 0f, 35f)

            // What the sky costs: the same empty place looked at up and down, as fast as the client will go.
            context.runOnClient<Throwable> { it.options.framerateLimit().set(260); it.options.enableVsync().set(false) }
            for ((name, pitch) in listOf("down" to 60f, "up" to -45f)) {
                server.runOnServer<Throwable> { srv -> srv.playerList.players.first().connection.teleport(PositionMoveRotation(layer, Vec3.ZERO, 0f, pitch), emptySet()) }
                context.waitTicks(60)
                context.runOnClient<Throwable> { println("SPIRIT-SKY fps looking $name: ${it.fps} at ${it.window.width}x${it.window.height}") }
            }
        }
    }
}
