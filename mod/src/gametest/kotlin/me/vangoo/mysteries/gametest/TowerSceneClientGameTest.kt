package me.vangoo.mysteries.gametest

import com.mojang.authlib.GameProfile
import io.netty.channel.embedded.EmbeddedChannel
import java.util.UUID
import kotlin.math.atan2
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.client.render.Crimes
import me.vangoo.mysteries.client.render.Observations
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.whitetower.Scenes
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.commands.arguments.EntityAnchorArgument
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
import org.lwjgl.glfw.GLFW

/**
 * A killing and a theft really happen on the server, and the Detective comes after: the wheel walks the plaster casts to and
 * fro through it, the gaze finds the way the thief left by, and the robbed barrel shows what lay in it.
 */
@Suppress("UnstableApiUsage")
class TowerSceneClientGameTest : FabricClientGameTest {

    override fun runTest(context: ClientGameTestContext) {
        if (skipped()) return
        context.worldBuilder().create().use { world ->
            world.connection.waitForChunksRender()
            val server = world.server
            for (line in listOf(
                "gamerule doDaylightCycle false", "gamerule doMobSpawning false", "time set noon", "gamemode survival @a",
                "fill ~-12 ~-1 ~-8 ~12 ~-1 ~16 minecraft:spruce_planks", "fill ~-12 ~ ~-8 ~12 ~6 ~16 minecraft:air",
                "fill ~-7 ~ ~9 ~7 ~4 ~9 minecraft:stone_bricks", "setblock ~2 ~ ~8 minecraft:barrel[facing=up]", "setblock ~-1 ~ ~8 minecraft:decorated_pot",
                "item replace block ~2 ~ ~8 container.0 with minecraft:diamond 5", *LOOT.mapIndexed { i, it -> "item replace block ~2 ~ ~8 container.${i + 1} with minecraft:$it" }.toTypedArray(), "tp @a ~ ~ ~ 0 10",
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
                            p.setPos(at.x, home.y, at.z); p.setOnGround(true)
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
            on { _, p -> for (n in 0..LOOT.size) p.containerMenu.clicked(n, 0, ContainerInput.QUICK_MOVE, p) }
            context.waitTicks(10)
            on { _, p -> p.closeContainer(); p.xRot = 0f }
            walk(-0.4, 7.4)
            on { _, p -> p.swing(InteractionHand.MAIN_HAND); check(p.gameMode.destroyBlock(BlockPos.containing(home.add(-1.0, 0.2, 8.0)))) { "Глечик цілий" } }
            context.waitTicks(8)
            // A power, too: its current is to run in the very cast.
            on { _, p ->
                Ascension.bestow(p, ModPathways.byName("Sun")!!, Sequence(9))
                AbilityServices.beyonders.of(p.uuid)!!.let { b -> b.setSpirituality(Spirituality.full(b.maxSpirituality)) }
                p.yRot = 180f; p.yBodyRot = 180f; p.yHeadRot = 180f
                println("TOWER SCENE SINGS ${AbilityRequests.cast(p, AbilityIdentity.of("sun_singing"))}")
            }
            context.waitTicks(50)
            walk(6.0, 5.0)
            // No client stands behind this one, so what its going away would have said is said here.
            on { srv, p -> net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.DISCONNECT.invoker().onPlayDisconnect(p.connection, srv); srv.playerList.remove(p) }
            context.waitTicks(4)
            context.runOnClient<Throwable> { it.gui.hud.toggle(); it.options.languageCode = "uk_ua"; it.languageManager.setSelected("uk_ua"); it.reloadResourcePacks() }
            context.waitTicks(60)
            fun <T> me(act: (ServerPlayer) -> T): T = server.computeOnServer<T, Throwable> { act(it.playerList.players.first()) }
            fun shot(name: String) = context.takeScreenshot("tower-scene-$name")
            fun look(at: Vec3) { me { it.lookAt(EntityAnchorArgument.Anchor.EYES, at) }; context.waitTicks(3) }
            fun clock() = context.computeOnClient<Float, Throwable> { Crimes.clock }
            fun stand(at: Float) { context.runOnClient<Throwable> { Crimes.stand(at) }; context.waitTicks(3) }
            fun moment(kind: Scenes.Kind) = context.computeOnClient<Float, Throwable> { Crimes.moments().last { m -> m.kind == kind.ordinal }.tick.toFloat() }
            me {
                Ascension.bestow(it, ModPathways.byName("WhiteTower")!!, Sequence(7))
                AbilityServices.beyonders.of(it.uuid)!!.let { b -> b.setSpirituality(Spirituality.full(b.maxSpirituality)) }
            }
            context.waitTicks(5)
            look(home.add(0.0, 1.1, 7.0))
            me { println("TOWER SCENE ${AbilityRequests.cast(it, AbilityIdentity.of("whitetower_crime_reconstruction"))}") }
            var age = 0
            for (at in listOf(8, 14, 20, 26, 32, 40)) { context.waitTicks(at - age); age = at; shot("rise-%02d".format(at)) }
            context.waitTicks(20)
            check(clock() >= 0f) { "Сцени немає" }

            // The wheel, a notch at a time, both ways; the hotbar must stay where it was.
            val slot = context.computeOnClient<Int, Throwable> { it.player!!.inventory.selectedSlot }
            context.runOnClient<Throwable> { it.gui.hud.toggle() }
            val before = clock()
            context.input.scroll(3.0)
            context.waitTicks(12)
            val on = clock()
            shot("ruler")
            context.input.scroll(-2.0)
            context.waitTicks(12)
            val back = clock()
            println("TOWER WHEEL $before $on $back")
            check(on > before + 14 && back < on - 8) { "Коліщатко не крутить часу: $before, $on, $back" }
            check(context.computeOnClient<Int, Throwable> { it.player!!.inventory.selectedSlot } == slot) { "Коліщатко смикнуло панель" }
            // Spun, it goes to the next thing that happened.
            repeat(3) { context.input.scroll(-1.0); context.waitTicks(1) }
            context.waitTicks(25)
            println("TOWER SPIN ${clock()} of ${context.computeOnClient<List<Int>, Throwable> { Crimes.moments().map { it.tick } }}")
            shot("spin")
            context.runOnClient<Throwable> { it.gui.hud.toggle() }

            fun series(name: String, middle: Float, vararg off: Int) { for (o in off) { stand((middle + o).coerceAtLeast(0f)); shot("$name-%+03d".format(o)) } }
            series("kill", moment(Scenes.Kind.DEATH), -26, -12, -4, 2, 6, 10, 16, 24, 40)
            series("theft", moment(Scenes.Kind.TOOK), -14, -9, -5, 0, 5, 9, 12, 20)
            series("broke", moment(Scenes.Kind.BROKE), -10, 2, 5, 9, 14)
            series("power", moment(Scenes.Kind.POWER), -8, 4, 12, 24, 40, 56)
            series("leave", moment(Scenes.Kind.LEFT), -20, -8, -2, 4)

            // The gaze upon the thief: brass climbs, an unknown one stays a cast, and the way they left by comes out of the floor.
            stand(moment(Scenes.Kind.TOOK) + 10)
            val n = context.computeOnClient<Int, Throwable> { Crimes.moments().last { m -> m.kind == Scenes.Kind.TOOK.ordinal }.actor }
            look(context.computeOnClient<Vec3, Throwable> { Crimes.whereabouts(n)!! }.add(0.0, 1.08, 0.0))
            for (at in listOf(4, 6, 6, 5, 4, 8)) { context.waitTicks(at); shot("gaze-%02d".format(at.also { age += it }.let { age })) }
            context.waitTicks(40)
            check(context.computeOnClient<Int, Throwable> { Crimes.steps() } > 4) { "Слідів немає" }
            look(home.add(2.6, 0.0, 6.2)); shot("steps")
            look(home.add(5.0, 0.0, 5.3)); shot("steps-2")

            // The villager is no stranger: colours come back.
            val dead = context.computeOnClient<Int, Throwable> { Crimes.moments().last { m -> m.kind == Scenes.Kind.DEATH.ordinal }.victim }
            stand(moment(Scenes.Kind.DEATH) - 30)
            look(context.computeOnClient<Vec3, Throwable> { Crimes.whereabouts(dead)!! }.add(0.0, 1.15, 0.0))
            context.waitTicks(16); shot("known-1"); context.waitTicks(10); shot("known-2"); context.waitTicks(12); shot("known-3")

            // The end: it crumbles and leaves patches.
            stand(moment(Scenes.Kind.TOOK))
            look(home.add(0.5, 0.6, 6.0))
            me { AbilityServices.cooldowns.forget(it.uuid); AbilityRequests.cast(it, AbilityIdentity.of("whitetower_crime_reconstruction")) }
            context.waitTicks(3); shot("end-1"); context.waitTicks(6); shot("end-2"); context.waitTicks(6); shot("end-3"); context.waitTicks(20); shot("end-4")
            check(clock() < 0f) { "Сцена не згасла" }

            // The robbed barrel says what lay in it.
            context.runOnClient<Throwable> { it.gui.hud.toggle() }
            server.runCommand("tp @p ~2 ~ ~5.5 0 35")
            context.waitTicks(5)
            look(home.add(2.0, 0.8, 8.0))
            context.input.pressMouse(GLFW.GLFW_MOUSE_BUTTON_RIGHT)
            context.waitTicks(12)
            check(context.computeOnClient<Int, Throwable> { Observations.imprints } == LOOT.size + 1) { "Відбитка немає" }
            shot("imprint")
            context.runOnClient<Throwable> { it.player!!.closeContainer(); it.gui.hud.toggle() }
        }
    }

    private companion object {
        /** Things drawn in every way the game has: flat, a block, a model of its own, a picture that moves, layers with a dye. */
        val LOOT = listOf("shield", "chest", "clock", "potion[potion_contents={potion:\"minecraft:strength\"}]", "enchanted_golden_apple 3", "oak_log 12", "leather_chestplate", "player_head", "iron_ingot 9")
    }
}
