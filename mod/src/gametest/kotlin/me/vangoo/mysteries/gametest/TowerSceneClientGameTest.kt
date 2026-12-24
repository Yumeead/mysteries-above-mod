package me.vangoo.mysteries.gametest

import com.mojang.authlib.GameProfile
import io.netty.channel.embedded.EmbeddedChannel
import me.vangoo.mysteries.client.render.SceneSpike
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.network.Connection
import net.minecraft.network.protocol.PacketFlow
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.network.CommonListenerCookie
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.Vec3
import java.util.UUID
import kotlin.math.atan2

/**
 * Phase 0 of the White Tower plan: a killing and a theft really happen on the server, the record is sent, and the mouse
 * wheel walks the plaster casts to and fro through it.
 */
@Suppress("UnstableApiUsage")
class TowerSceneClientGameTest : FabricClientGameTest {

    override fun runTest(context: ClientGameTestContext) {
        if (skipped()) return
        context.worldBuilder().create().use { world ->
            world.connection.waitForChunksRender()
            val server = world.server
            for (line in listOf(
                "gamerule doDaylightCycle false", "gamerule doMobSpawning false", "time set noon", "gamemode creative @a",
                "fill ~-12 ~-1 ~-8 ~12 ~-1 ~16 minecraft:spruce_planks", "fill ~-12 ~ ~-8 ~12 ~6 ~16 minecraft:air",
                "fill ~-7 ~ ~9 ~7 ~4 ~9 minecraft:stone_bricks", "setblock ~2 ~ ~8 minecraft:barrel[facing=up]", "setblock ~-1 ~ ~8 minecraft:decorated_pot",
                "item replace block ~2 ~ ~8 container.0 with minecraft:diamond 5", "tp @a ~ ~ ~ 0 10",
                "summon minecraft:villager ~-1 ~ ~6 {NoAI:1b,Rotation:[90f,0f]}",
            )) server.runCommand(line)
            context.waitTicks(20)
            val home = context.computeOnClient<Vec3, Throwable> { it.player!!.position() }
            val id = UUID.randomUUID()
            fun on(block: (MinecraftServer, ServerPlayer) -> Unit) = server.runOnServer<Throwable> { srv -> block(srv, srv.playerList.getPlayer(id)!!) }
            server.runOnServer<Throwable> { srv ->
                val near = srv.playerList.players.first()
                val cookie = CommonListenerCookie.createInitial(GameProfile(id, "Thief"), false)
                val player = ServerPlayer(srv, near.level(), cookie.gameProfile(), cookie.clientInformation())
                val connection = Connection(PacketFlow.SERVERBOUND)
                EmbeddedChannel(connection)
                srv.playerList.placeNewPlayer(connection, player, cookie)
                player.connection.handleAcceptPlayerLoad(ServerboundPlayerLoadedPacket())
                player.setItemSlot(EquipmentSlot.MAINHAND, ItemStack(Items.IRON_SWORD))
                player.setItemSlot(EquipmentSlot.HEAD, ItemStack(Items.LEATHER_HELMET))
                player.snapTo(home.x - 7, home.y, home.z + 5, -90f, 0f)
            }
            /** Walks where a client would have walked it. */
            fun walk(x: Double, z: Double) {
                var done = false
                while (!done) {
                    on { _, p ->
                        val to = home.add(x, 0.0, z).subtract(p.position())
                        val step = minOf(0.2, to.horizontalDistance())
                        done = to.horizontalDistance() < 0.05
                        if (!done) {
                            val yaw = Math.toDegrees(atan2(-to.x, to.z)).toFloat()
                            val at = p.position().add(to.normalize().scale(step))
                            p.setPos(at.x, home.y, at.z)
                            p.yRot = yaw; p.yBodyRot = yaw; p.yHeadRot = yaw
                        }
                    }
                    context.waitTicks(1)
                }
            }
            val barrel = BlockPos.containing(home.add(2.0, 0.2, 8.0))
            walk(-2.2, 6.0)
            repeat(3) {
                on { srv, p -> p.swing(InteractionHand.MAIN_HAND); p.level().getEntitiesOfClass(net.minecraft.world.entity.npc.villager.Villager::class.java, p.boundingBox.inflate(4.0)).forEach { v -> v.hurtServer(p.level(), p.damageSources().playerAttack(p), 8f) } }
                context.waitTicks(12)
            }
            walk(2.0, 6.8)
            on { _, p -> p.yRot = 0f; p.yBodyRot = 0f; p.yHeadRot = 0f; p.xRot = 40f; p.gameMode.useItemOn(p, p.level(), ItemStack.EMPTY, InteractionHand.MAIN_HAND, BlockHitResult(Vec3.atCenterOf(barrel), Direction.UP, barrel, false)) }
            context.waitTicks(10)
            on { _, p -> p.containerMenu.clicked(0, 0, ContainerInput.QUICK_MOVE, p) }
            context.waitTicks(10)
            on { _, p -> p.closeContainer(); p.xRot = 0f }
            walk(-0.4, 7.4)
            on { _, p -> p.setGameMode(net.minecraft.world.level.GameType.CREATIVE); p.swing(InteractionHand.MAIN_HAND); p.gameMode.destroyBlock(BlockPos.containing(home.add(-1.0, 0.2, 8.0))) }
            context.waitTicks(8)
            walk(8.0, 4.0)
            on { srv, p -> srv.playerList.remove(p) }
            context.waitTicks(20)
            server.runCommand("execute as @p run mysteries scene")
            context.waitTicks(20)
            check(context.computeOnClient<Float, Throwable> { SceneSpike.clock } >= 0f) { "Сцени немає" }
            context.runOnClient<Throwable> { it.gui.hud.toggle() }

            // The wheel, a notch at a time, both ways; the hotbar must stay where it was.
            val slot = context.computeOnClient<Int, Throwable> { it.player!!.inventory.selectedSlot }
            context.runOnClient<Throwable> { SceneSpike.stand(860f) }
            context.input.scroll(3.0)
            context.waitTicks(12)
            val on = context.computeOnClient<Float, Throwable> { SceneSpike.clock }
            context.input.scroll(-2.0)
            context.waitTicks(12)
            val back = context.computeOnClient<Float, Throwable> { SceneSpike.clock }
            println("TOWER WHEEL $on $back")
            check(on > 875 && back < on - 8) { "Коліщатко не крутить часу: $on, $back" }
            check(context.computeOnClient<Int, Throwable> { it.player!!.inventory.selectedSlot } == slot) { "Коліщатко смикнуло панель" }

            for (n in 0 until 24) {
                val at = 1200f - 20 - 230 + n * 10
                context.runOnClient<Throwable> { SceneSpike.stand(at) }
                context.waitTicks(2)
                context.runOnClient<Throwable> { SceneSpike.stand(at) }
                context.takeScreenshot("tower-scene-%04d".format(at.toInt()))
            }
            context.runOnClient<Throwable> { SceneSpike.clear(); it.gui.hud.toggle() }
        }
    }
}
