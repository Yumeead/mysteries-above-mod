package me.vangoo.mysteries.gametest

import com.mojang.authlib.GameProfile
import io.netty.channel.embedded.EmbeddedChannel
import me.vangoo.mysteries.client.render.Zoom
import me.vangoo.mysteries.spike.BedlessSleep
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.core.BlockPos
import net.minecraft.network.Connection
import net.minecraft.network.protocol.PacketFlow
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.network.CommonListenerCookie
import net.minecraft.world.entity.npc.villager.Villager
import net.minecraft.world.phys.Vec3
import java.util.UUID

/**
 * Phase 0 of the Visionary plan (`docs/pathways/visionary-rework-plan.md`, §8): spikes, each a yes or a no with a frame.
 *
 * (a) and (b), the lens and the echoes, grew into the kit and are shot by [VisionaryKitClientGameTest]. Left here:
 * (c) the spyglass FOV hook as a zoom; (d) a player and a villager asleep with no bed, as this
 * client sees them; (e) `mind_world` loads: grey sea, fog and sky from its attributes.
 *
 * Throwaway, like the spike code it drives. Frames: `mod/build/run/clientGameTest/screenshots/visionary-spike-*`.
 */
@Suppress("UnstableApiUsage")
class VisionarySpikeClientGameTest : FabricClientGameTest {

    override fun runTest(context: ClientGameTestContext) {
        if (skipped()) return
        context.worldBuilder().create().use { world ->
            world.connection.waitForChunksRender()
            val server = world.server
            server.runCommand("gamerule doDaylightCycle false")
            server.runCommand("weather clear")
            server.runCommand("time set noon")
            server.runCommand("gamemode creative @a")
            server.runCommand("fill ~-10 ~-1 ~-4 ~10 ~-1 ~24 minecraft:grass_block")
            server.runCommand("fill ~-10 ~ ~-4 ~10 ~4 ~24 minecraft:air")
            server.runCommand("tp @a ~0.5 ~ ~0.5 0 12")
            server.runCommand("summon minecraft:villager ~0.5 ~ ~5.5 {NoAI:1b,Rotation:[180f,0f]}")
            context.waitTicks(10)
            val strangerId = UUID.randomUUID()
            val ids = server.computeOnServer<Pair<Int, Int>, Throwable> { srv ->
                val me = srv.playerList.players.first()
                val stranger = stranger(srv, me, strangerId)
                val villager = me.level().getEntitiesOfClass(Villager::class.java, me.boundingBox.inflate(10.0)).first()
                stranger.id to villager.id
            }
            context.waitTicks(20)
            context.takeScreenshot("visionary-spike-0-off")

            // (c) Zoom ×2 and ×3, eased by vanilla.
            Zoom.factor = 2f
            context.waitTicks(15)
            context.takeScreenshot("visionary-spike-c1-zoom2")
            Zoom.factor = 3f
            context.waitTicks(15)
            context.takeScreenshot("visionary-spike-c2-zoom3")
            Zoom.factor = 1f

            // (d) Asleep with no bed. Vanilla first: the villager is woken the next tick.
            fun state(label: String) = println("VISIONARY SPIKE (d) $label: " + server.computeOnServer<String, Throwable> { srv ->
                val me = srv.playerList.players.first { it.uuid != strangerId }
                val villager = me.level().getEntity(ids.second) as Villager
                "me sleeping=${me.isSleeping} pose=${me.pose}; villager sleeping=${villager.isSleeping} pose=${villager.pose}"
            } + "; " + context.computeOnClient<String, Throwable> { mc ->
                "client: stranger pose=${mc.level!!.getEntity(ids.first)!!.pose}, villager pose=${mc.level!!.getEntity(ids.second)!!.pose}, me pose=${mc.player!!.pose}"
            })
            server.runCommand("time set midnight")
            server.runOnServer<Throwable> { srv ->
                val villager = srv.overworld().getEntity(ids.second) as Villager
                villager.startSleeping(villager.blockPosition())
            }
            context.waitTicks(3)
            state("vanilla, 3 ticks")
            // With the spike's hook: the villager, the stranger (never ticked: only how this client draws it) and me.
            server.runOnServer<Throwable> { srv ->
                val me = srv.playerList.players.first { it.uuid != strangerId }
                val stranger = srv.playerList.getPlayer(strangerId)!!
                val villager = me.level().getEntity(ids.second) as Villager
                for (body in listOf(me, stranger, villager)) {
                    BedlessSleep.bodies += body.uuid
                    body.startSleeping(body.blockPosition())
                }
            }
            context.waitTicks(120)
            state("hooked, night, 120 ticks")
            context.runOnClient<Throwable> { it.options.cameraType = net.minecraft.client.CameraType.THIRD_PERSON_FRONT }
            context.waitTicks(5)
            context.takeScreenshot("visionary-spike-d1-asleep-me")
            context.runOnClient<Throwable> { it.options.cameraType = net.minecraft.client.CameraType.FIRST_PERSON }
            server.runOnServer<Throwable> { srv ->
                val me = srv.playerList.players.first { it.uuid != strangerId }
                me.stopSleeping()
                me.connection.teleport(net.minecraft.world.entity.PositionMoveRotation(Vec3(me.x + 4.0, me.y + 1.0, me.z + 4.0), Vec3.ZERO, 90f, 20f), emptySet())
            }
            context.waitTicks(10)
            context.takeScreenshot("visionary-spike-d2-asleep-others")
            server.runOnServer<Throwable> { srv ->
                val me = srv.playerList.players.first { it.uuid != strangerId }
                me.startSleeping(me.blockPosition())
            }
            server.runCommand("time set noon")
            context.waitTicks(5)
            state("hooked, noon, 5 ticks")
            server.runOnServer<Throwable> { srv -> srv.playerList.players.forEach { BedlessSleep.bodies -= it.uuid; it.stopSleeping() } }

            // (e) The Mind World: over the grey sea, then under it.
            server.runOnServer<Throwable> { srv -> srv.playerList.getPlayer(strangerId)?.let { srv.playerList.remove(it) } }
            server.runCommand("execute in mysteries_above:mind_world run tp @a 0.5 70 0.5 0 50")
            server.runOnServer<Throwable> { srv -> srv.playerList.players.forEach { it.abilities.flying = true; it.onUpdateAbilities() } }
            context.waitTicks(40)
            world.connection.waitForChunksRender()
            // Markers, so that a grey frame says "fog" and not "nothing drawn": a white raft on the sea, gold on the floor.
            server.runCommand("execute in mysteries_above:mind_world run fill -1 64 5 2 65 8 minecraft:white_concrete")
            server.runCommand("execute in mysteries_above:mind_world run fill -2 18 3 3 19 8 minecraft:gold_block")
            context.waitTicks(10)
            println("VISIONARY SPIKE (e) client: " + context.computeOnClient<String, Throwable> { mc ->
                val l = mc.level!!
                "dim=${l.dimension()} at=${mc.player!!.position()} raft=${l.getBlockState(BlockPos(0, 64, 6))} sections=${mc.levelRenderer.visibleSections().size} fogEnd=${mc.gameRenderer.mainCamera().attributeProbe().getValue(net.minecraft.world.attribute.EnvironmentAttributes.FOG_END_DISTANCE, 0f)}"
            })
            context.takeScreenshot("visionary-spike-e1-mind-world")
            server.runCommand("execute in mysteries_above:mind_world run tp @a 0.5 120 0.5 0 -90")
            context.waitTicks(10)
            context.takeScreenshot("visionary-spike-e2-mind-sky")
            server.runCommand("execute in mysteries_above:mind_world run tp @a 0.5 30 0.5 0 60")
            context.waitTicks(20)
            context.takeScreenshot("visionary-spike-e3-mind-sea")
            val floor = server.computeOnServer<String, Throwable> { srv ->
                val level = srv.getLevel(net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION, me.vangoo.mysteries.modId("mind_world")))!!
                (0..80).joinToString("") { y -> level.getBlockState(BlockPos(0, y, 0)).block.descriptionId.substringAfterLast('.').take(2) + "," }
            }
            println("VISIONARY SPIKE (e) column at 0,0 from y=0: $floor")
        }
    }

    private fun stranger(server: net.minecraft.server.MinecraftServer, near: ServerPlayer, id: UUID): ServerPlayer {
        val level = near.level()
        val cookie = CommonListenerCookie.createInitial(GameProfile(id, "Sleeper"), false)
        val player = ServerPlayer(server, level, cookie.gameProfile(), cookie.clientInformation())
        val connection = Connection(PacketFlow.SERVERBOUND)
        EmbeddedChannel(connection)
        server.playerList.placeNewPlayer(connection, player, cookie)
        player.connection.handleAcceptPlayerLoad(ServerboundPlayerLoadedPacket())
        player.teleportTo(level, near.x - 1.5, near.y, near.z + 4.0, emptySet(), 200f, 0f, false)
        return player
    }
}
