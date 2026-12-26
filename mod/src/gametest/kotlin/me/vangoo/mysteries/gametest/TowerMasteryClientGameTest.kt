package me.vangoo.mysteries.gametest

import com.mojang.authlib.GameProfile
import io.netty.channel.embedded.EmbeddedChannel
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.client.beyonder.ClientLibrary
import me.vangoo.mysteries.client.render.Puzzles
import me.vangoo.mysteries.client.render.WheelLayout
import me.vangoo.mysteries.client.screen.AbilityBookScreen
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.common.Notebook
import me.vangoo.mysteries.pathways.whitetower.Library
import me.vangoo.mysteries.pathways.whitetower.Mutation
import me.vangoo.mysteries.pathways.whitetower.abilities.Imitation
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.commands.arguments.EntityAnchorArgument
import net.minecraft.network.Connection
import net.minecraft.network.protocol.PacketFlow
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.network.CommonListenerCookie
import net.minecraft.world.level.GameType
import net.minecraft.world.phys.Vec3
import org.lwjgl.glfw.GLFW
import java.util.UUID

/** How a Polymath sees what a power is to them: known and to be struck with, half mastered, mastered; in the world, after a cast, in the book and the wheel. */
@Suppress("UnstableApiUsage")
class TowerMasteryClientGameTest : FabricClientGameTest {

    override fun runTest(context: ClientGameTestContext) {
        if (skipped()) return
        context.worldBuilder().create().use { world ->
            world.connection.waitForChunksRender()
            val server = world.server
            for (line in listOf(
                "gamerule doMobSpawning false", "time set noon", "gamemode survival @a", "weather clear", "fill ~-12 ~-1 ~-8 ~12 ~-1 ~20 minecraft:grass_block",
                "fill ~-9 ~ ~12 ~9 ~4 ~12 minecraft:stone_bricks", "execute as @a at @s align xyz run tp @s ~0.5 ~ ~0.5 0 0",
            )) server.runCommand(line)
            context.waitTicks(20)
            val id = UUID.randomUUID()
            fun <T> on(act: (ServerPlayer, ServerPlayer) -> T): T = server.computeOnServer<T, Throwable> { srv -> act(srv.playerList.players.first { it.uuid != id }, srv.playerList.getPlayer(id)!!) }
            server.runOnServer<Throwable> { srv ->
                val near = srv.playerList.players.first()
                val cookie = CommonListenerCookie.createInitial(GameProfile(id, "Rival"), false)
                val player = ServerPlayer(srv, near.level(), cookie.gameProfile(), cookie.clientInformation())
                val connection = Connection(PacketFlow.SERVERBOUND)
                EmbeddedChannel(connection)
                srv.playerList.placeNewPlayer(connection, player, cookie)
                player.connection.handleAcceptPlayerLoad(ServerboundPlayerLoadedPacket())
                player.setGameMode(GameType.SURVIVAL)
                player.snapTo(near.x, near.y, near.z + 6, 180f, 0f)
                player.yBodyRot = 180f; player.yHeadRot = 180f
                Ascension.bestow(near, ModPathways.byName("WhiteTower")!!, Sequence(6))
                Ascension.bestow(player, ModPathways.byName("Sun")!!, Sequence(6))
            }
            context.waitTicks(10)
            fun series(name: String, vararg steps: Int) { var now = 0; for (at in steps) { context.waitTicks(at - now); now = at; context.takeScreenshot("tower-mastery-$name-%03d".format(at)) } }
            fun ahead() = on { me, rival -> me.lookAt(EntityAnchorArgument.Anchor.EYES, rival.eyePosition) }
            fun cast(mine: Boolean, power: String) = on { me, rival ->
                val who = if (mine) me else rival
                AbilityServices.beyonders.of(who.uuid)!!.let { it.setSpirituality(Spirituality.full(it.maxSpirituality)) }
                AbilityServices.cooldowns.forget(who.uuid)
                who.health = who.maxHealth
                // The light has to fall on the ground.
                if (!mine) { who.lookAt(EntityAnchorArgument.Anchor.EYES, me.position().add(0.0, 0.0, 1.5)); who.yHeadRot = who.yRot; who.yBodyRot = who.yRot }
                println("TOWER MASTERY $power ${AbilityRequests.cast(who, AbilityIdentity.of(power))}")
            }

            // Known, and used again: it hangs nearly whole, is pushed together, and breaks on its owner.
            server.runCommand("mysteries imitation $LIGHT 0 @a")
            context.waitTicks(4)
            series("understood", 12, 30)
            context.waitTicks(40)
            ahead()
            cast(false, LIGHT)
            series("known", 3, 8, 14, 26)
            cast(true, "whitetower_analysis")
            check(context.computeOnClient<Int, Throwable> { Puzzles.placed } < 0) { "Розбір почався раніше за знак" }
            series("known-open", 12, 20)
            while (true) {
                val at = context.computeOnClient<Vec3?, Throwable> { Puzzles.loose() } ?: break
                on { me, _ -> me.lookAt(EntityAnchorArgument.Anchor.EYES, at) }
                context.waitTicks(1)
            }
            ahead()
            series("struck", 2, 5, 8, 11, 14, 16, 18, 20, 23, 28, 40)
            context.waitTicks(30)

            // What a cast teaches: a part, two for a mistake, and the last one.
            val copy = Notebook.IMITATION_PREFIX + LIGHT
            for ((name, percent, mutation) in listOf(Triple("good", 34, null), Triple("mistake", 50, Mutation.CRUMBLED), Triple("last", 92, null))) {
                server.runCommand("mysteries imitation $LIGHT $percent @a")
                on { me, rival -> me.lookAt(EntityAnchorArgument.Anchor.EYES, rival.position()); Imitation.fate(me, mutation) }
                val before = on { me, _ -> Library.practice(me, LIGHT) }
                context.waitTicks(75)
                cast(true, copy)
                var ticks = 0
                while (on { me, _ -> Library.practice(me, LIGHT) } == before) { context.waitTicks(1); check(++ticks < 90) { "Спроба нічого не навчила: $name" } }
                series(name, 3, 8, 12, 15, 18, 24, 40, 58)
            }
            check(on { me, _ -> Library.of(me)[LIGHT] == Library.Degree.MASTERED }) { "Рамка не замкнулась" }

            // The book and the wheel say how much there is left.
            for ((power, percent) in listOf("sun_illumination" to 0, "sun_singing" to 42, "tyrant_lightning_strike" to 75, "fool_air_bullet" to 9, "door_blink" to 100)) server.runCommand("mysteries imitation $power $percent @a")
            context.waitTicks(5)
            println("TOWER MASTERY SHELF ${context.computeOnClient<String, Throwable> { "${ClientLibrary.ready} ${ClientLibrary.practice}" }}")
            context.runOnClient<Throwable> { it.gui.setScreen(AbilityBookScreen(AbilityBookScreen.Page.SHELF)) }
            context.waitTicks(12)
            // The volume of the Sun, and under the hand a power half way.
            context.input.setCursorPos(131.0, 217.0)
            context.waitTick()
            context.input.pressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT)
            context.waitTicks(20)
            series("book", 1)
            context.input.setCursorPos(608.0, 210.0)
            series("book-hover", 3)
            context.runOnClient<Throwable> { it.gui.setScreen(null) }
            context.waitTicks(4)
            context.input.holdKey(GLFW.GLFW_KEY_R)
            context.waitTicks(10)
            context.input.pressKey(GLFW.GLFW_KEY_TAB)
            context.waitTicks(6)
            for (card in 0..1) {
                val at = context.computeOnClient<DoubleArray, Throwable> { client ->
                    val (dx, dy) = WheelLayout.offset(card, ClientLibrary.ready.size)
                    doubleArrayOf((client.window.guiScaledWidth / 2 + dx) * client.window.guiScale.toDouble(), (client.window.guiScaledHeight / 2 + dy) * client.window.guiScale.toDouble())
                }
                context.input.setCursorPos(at[0] + 2, at[1] + 2)
                context.waitTick()
                context.input.setCursorPos(at[0], at[1])
                series("wheel-$card", 6)
            }
            context.input.releaseKey(GLFW.GLFW_KEY_R)
            context.waitTicks(4)
        }
    }

    private companion object { const val LIGHT = "sun_holy_light_summoning" }
}
