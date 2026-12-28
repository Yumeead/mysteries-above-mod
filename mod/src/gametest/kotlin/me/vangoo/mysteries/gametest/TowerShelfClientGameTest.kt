package me.vangoo.mysteries.gametest

import com.mojang.authlib.GameProfile
import io.netty.channel.embedded.EmbeddedChannel
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.client.AbilityGroup
import me.vangoo.mysteries.client.ClientOptions
import me.vangoo.mysteries.client.hud.PracticeHud
import me.vangoo.mysteries.client.render.Tracing
import me.vangoo.mysteries.client.screen.AbilityBookScreen
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.common.Notebook
import me.vangoo.mysteries.pathways.visionary.Slumber
import me.vangoo.mysteries.pathways.whitetower.Library
import me.vangoo.mysteries.pathways.whitetower.Library.Degree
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

/** How far powers are mastered, wherever it is shown; a group of copies on the wheel; and the knife over one who sleeps. */
@Suppress("UnstableApiUsage")
class TowerShelfClientGameTest : FabricClientGameTest {

    override fun runTest(context: ClientGameTestContext) {
        if (skipped()) return
        context.worldBuilder().create().use { world ->
            world.connection.waitForChunksRender()
            val server = world.server
            for (line in listOf(
                "gamerule doDaylightCycle false", "gamerule doMobSpawning false", "time set noon", "gamemode survival @a", "difficulty peaceful", "weather clear",
                "fill ~-12 ~-1 ~-8 ~12 ~-1 ~20 minecraft:grass_block", "fill ~-12 ~ ~-8 ~12 ~6 ~20 minecraft:air",
                "execute as @a at @s align xyz run tp @s ~0.5 ~ ~0.5 0 0",
            )) server.runCommand(line)
            context.waitTicks(20)
            fun shot(name: String) = context.takeScreenshot("tower-shelf-$name")
            fun <T> me(act: (ServerPlayer) -> T): T = server.computeOnServer<T, Throwable> { srv -> act(srv.playerList.players.first()) }
            fun page(page: AbilityBookScreen.Page, name: String) {
                context.runOnClient<Throwable> { it.gui.setScreen(AbilityBookScreen(page)) }
                context.waitTicks(20)
                shot(name)
                context.runOnClient<Throwable> { it.gui.setScreen(null) }
                context.waitTicks(2)
            }
            me { Ascension.bestow(it, ModPathways.byName("WhiteTower")!!, Sequence(6)) }
            context.waitTicks(10)

            // One who sleeps on the bare ground, and is opened there.
            val id = UUID.randomUUID()
            server.runOnServer<Throwable> { srv ->
                val near = srv.playerList.players.first()
                val cookie = CommonListenerCookie.createInitial(GameProfile(id, "Sleeper"), false)
                val player = ServerPlayer(srv, near.level(), cookie.gameProfile(), cookie.clientInformation())
                val connection = Connection(PacketFlow.SERVERBOUND)
                EmbeddedChannel(connection)
                srv.playerList.placeNewPlayer(connection, player, cookie)
                player.connection.handleAcceptPlayerLoad(ServerboundPlayerLoadedPacket())
                player.setGameMode(GameType.SURVIVAL)
                player.snapTo(near.x + 1.0, near.y, near.z + 2.0, 0f, 0f)
                player.yBodyRot = 0f; player.yHeadRot = 0f
                Ascension.bestow(player, ModPathways.byName("Tyrant")!!, Sequence(5))
                Library.learn(near, AbilityServices.beyonders.of(id)!!.abilities.map { it.identity.id }.filter(Imitation::copyable).associateWith { Degree.UNDERSTOOD })
            }
            context.waitTicks(5)
            val breast = server.computeOnServer<Vec3, Throwable> { srv ->
                val player = srv.playerList.getPlayer(id)!!
                Slumber.fallAsleep(player)
                player.position().add(-1.1, 0.2, 0.0)
            }
            context.runOnClient<Throwable> { if (!it.gui.hud.isHidden) it.gui.hud.toggle() }
            fun look(at: Vec3) = me { it.lookAt(EntityAnchorArgument.Anchor.EYES, at) }
            look(breast)
            context.waitTicks(15)
            shot("sleeper")
            println("TOWER SHELF breast $breast, client " + context.computeOnClient<String, Throwable> { mc -> mc.level!!.players().joinToString { "${it.name.string} ${it.position()} ${it.pose} bed=${it.sleepingPos} invisible=${it.isInvisible} yaw=${it.yBodyRot}" } })
            println("TOWER SHELF " + me { me ->
                AbilityServices.beyonders.of(me.uuid)!!.let { it.setSpirituality(Spirituality.full(it.maxSpirituality)) }
                AbilityRequests.cast(me, AbilityIdentity.of("whitetower_analysis"))
            })
            context.waitTicks(12)
            shot("sleeper-cut")
            var shots = 0
            var ticks = 0
            while (true) {
                val at = context.computeOnClient<Vec3?, Throwable> { Tracing.head() } ?: break
                if (ticks % 4 == 0) look(at)
                context.waitTicks(1)
                val passed = context.computeOnClient<Int, Throwable> { Tracing.passed }
                if (passed > shots) { shots = passed; if (passed % 2 == 1) shot("sleeper-knot-$passed") }
                check(++ticks < 300) { "Течія в сплячому не йде за поглядом: вузлів $passed" }
            }
            context.waitTicks(40)
            check(me { Library.worn(it) }.isNotEmpty()) { "Зі сплячого нічого не вийнято" }
            server.runOnServer<Throwable> { srv -> srv.playerList.getPlayer(id)?.let { Slumber.wake(it); srv.playerList.remove(it) } }
            look(me { it.eyePosition.add(0.0, 0.2, 5.0) })

            context.runOnClient<Throwable> { if (it.gui.hud.isHidden) it.gui.hud.toggle() }

            // The Library: every stage of mastery side by side, not one of them whole.
            val storms = ModPathways.byName("Tyrant")!!.let { path -> (9 downTo 0).flatMap(path::abilitiesFor) }.map { it.identity.id }.distinct().filter(Imitation::copyable)
            me { player ->
                Library.ready(player).forEach { Library.hold(player, it) }
                storms.take(8).forEachIndexed { i, power -> Library.set(player, power, i * 13) }
                storms.drop(8).take(4).forEachIndexed { i, power -> Library.set(player, power, 30 + i * 25) }
            }
            context.waitTicks(10)
            page(AbilityBookScreen.Page.LIBRARY, "own")
            page(AbilityBookScreen.Page.SHELF, "learning")
            val passives = ModPathways.all.flatMap { path -> (0..9).flatMap(path::abilitiesFor) }.map { it.identity.id }.distinct().filter(Imitation::wearable)
            me { player -> passives.drop(1).take(3).forEach { Library.set(player, it, 100) }; Library.set(player, passives.first(), 60) }
            context.waitTicks(10)
            page(AbilityBookScreen.Page.SHELF, "settled")
            me { player -> passives.drop(1).forEach { Library.set(player, it, 100) }; storms.take(8).forEach { Library.set(player, it, 100) } }
            context.waitTicks(10)
            page(AbilityBookScreen.Page.SHELF, "mastered")
            me { player -> storms.take(8).forEachIndexed { i, power -> Library.set(player, power, i * 13) } }

            // A group of nothing but copies has a ring as any other has.
            context.waitTicks(10)
            val group = AbilityGroup("Чужі", storms.take(4).map { Notebook.IMITATION_PREFIX + it }.toMutableList())
            context.runOnClient<Throwable> { ClientOptions.editGroups { ClientOptions.groups.add(group); ClientOptions.activeGroup = ClientOptions.groups.lastIndex } }
            context.input.holdKey(GLFW.GLFW_KEY_R)
            context.waitTicks(12)
            shot("wheel-group")
            context.input.scroll(1.0)
            context.waitTicks(4)
            shot("wheel-all")
            check(context.computeOnClient<Int, Throwable> { ClientOptions.activeGroup } == 0) { "Із кола групи не прокрутити на всі сили" }
            context.input.releaseKey(GLFW.GLFW_KEY_R)
            context.runOnClient<Throwable> { ClientOptions.editGroups { ClientOptions.groups.remove(group) } }
            context.waitTicks(4)

            // What a cast has taught.
            for ((name, from, to) in listOf(Triple("first", 0f, 1 / 12f), Triple("more", 5 / 12f, 7 / 12f), Triple("stuck", 0.72f, 0.75f), Triple("whole", 11 / 12f, 1f))) {
                context.runOnClient<Throwable> { PracticeHud.show(storms.first(), from, to) }
                context.waitTicks(16); shot("practice-$name-flash")
                context.waitTicks(16); shot("practice-$name")
                context.waitTicks(50)
            }
        }
    }
}
