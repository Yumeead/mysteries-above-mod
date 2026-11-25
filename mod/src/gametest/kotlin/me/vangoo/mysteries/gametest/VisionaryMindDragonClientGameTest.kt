package me.vangoo.mysteries.gametest

import com.mojang.authlib.GameProfile
import io.netty.channel.embedded.EmbeddedChannel
import me.vangoo.mysteries.client.render.MindDragon
import me.vangoo.mysteries.client.render.WorldEffects
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Mind
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.network.Connection
import net.minecraft.network.protocol.PacketFlow
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.network.CommonListenerCookie
import net.minecraft.world.level.GameType
import java.util.UUID

/**
 * The Mental Dragon of Awe alone (Visionary plan, §6.6): every phase of it behind a server-made caster, from the front
 * and from the side, by day and by night. The loom is handed to the client directly, and held still for each shot.
 * Run with `-Ponly=minddragon`; frames: `mod/build/run/clientGameTest/screenshots/visionary-dragon-*`.
 */
@Suppress("UnstableApiUsage")
class VisionaryMindDragonClientGameTest : FabricClientGameTest {

    override fun runTest(context: ClientGameTestContext) {
        if (skipped()) return
        context.worldBuilder().create().use { world ->
            world.connection.waitForChunksRender()
            val server = world.server
            server.runCommand("gamerule doDaylightCycle false")
            server.runCommand("weather clear")
            server.runCommand("time set noon")
            server.runCommand("fill ~-20 ~-1 ~-6 ~20 ~-1 ~40 minecraft:grass_block")
            server.runCommand("fill ~-20 ~ ~-6 ~20 ~16 ~40 minecraft:air")
            server.runCommand("tp @a ~0.5 ~ ~0.5 0 -12")
            context.waitTicks(10)
            val casterId = UUID.randomUUID()
            server.runOnServer<Throwable> { srv ->
                val me = srv.playerList.players.first()
                val level = me.level()
                val cookie = CommonListenerCookie.createInitial(GameProfile(casterId, "Caster"), false)
                val caster = ServerPlayer(srv, level, cookie.gameProfile(), cookie.clientInformation())
                val connection = Connection(PacketFlow.SERVERBOUND)
                EmbeddedChannel(connection)
                srv.playerList.placeNewPlayer(connection, caster, cookie)
                caster.connection.handleAcceptPlayerLoad(ServerboundPlayerLoadedPacket())
                caster.setGameMode(GameType.CREATIVE)
                // Facing the camera: the dragon rises behind them, facing the camera too.
                caster.teleportTo(level, me.x, me.y, me.z + 14.0, emptySet(), 180f, 0f, false)
                caster.yBodyRot = 180f
                caster.yHeadRot = 180f
            }
            context.waitTicks(20)

            /** The camera [reach] blocks off the caster towards [turn] degrees from where the caster's body faces, looking back. */
            fun view(turn: Float, reach: Double, rise: Double) {
                var yaw = 0f
                context.runOnClient<Throwable> { mc -> yaw = mc.level!!.players().first { it.uuid == casterId }.yBodyRot }
                server.runOnServer<Throwable> { srv ->
                    val caster = srv.playerList.getPlayer(casterId)!!
                    val me = srv.playerList.players.first { it.uuid != casterId }
                    val r = Math.toRadians((yaw + turn).toDouble())
                    val x = caster.x - Math.sin(r) * reach
                    val z = caster.z + Math.cos(r) * reach
                    me.connection.teleport(
                        net.minecraft.world.entity.PositionMoveRotation(net.minecraft.world.phys.Vec3(x, caster.y + rise, z), net.minecraft.world.phys.Vec3.ZERO, yaw + turn + 180f, -14f),
                        emptySet(),
                    )
                }
                context.waitTicks(5)
            }

            fun run(label: String, ages: List<Pair<Int, String>>) {
                var casterEntity = -1
                context.runOnClient<Throwable> { mc ->
                    casterEntity = mc.level!!.players().first { it.uuid == casterId }.id
                    MindDragon.accept(Mind(Mind.Kind.LOOM, casterEntity, casterEntity, LOOM_TICKS))
                }
                var at = 0
                for ((age, name) in ages) {
                    context.waitTicks(age - at)
                    at = age
                    context.runOnClient<Throwable> { WorldEffects.held = true }
                    context.takeScreenshot("visionary-dragon-$label-$name")
                    context.runOnClient<Throwable> { WorldEffects.held = false }
                }
                context.waitTicks(LOOM_TICKS - at + 5)
            }

            view(0f, 18.0, 0.0)
            run("front", listOf(
                2 to "01-gather", 5 to "02-grow", 8 to "03-draw-back", 11 to "04-roar", 14 to "05-roar-wide",
                24 to "06-hover-up", 37 to "07-hover-down", 72 to "08-apart", 80 to "09-apart-late",
            ))
            // From the side, a little higher: the slant of the body, the neck over the caster, the tail hanging.
            view(90f, 18.0, 2.0)
            run("side", listOf(14 to "04-roar", 30 to "06-hover"))
            server.runCommand("time set midnight")
            view(0f, 18.0, 0.0)
            run("night", listOf(30 to "06-hover"))
        }
    }

    private companion object {
        const val LOOM_TICKS = 90
    }
}
