package me.vangoo.mysteries.gametest

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.hud.HudSettings
import me.vangoo.domain.hud.InterfaceStyle
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.client.AbilityGroup
import me.vangoo.mysteries.client.ClientOptions
import me.vangoo.mysteries.client.HudMode
import me.vangoo.mysteries.client.beyonder.ClientAbilityState
import me.vangoo.mysteries.client.input.ModKeys
import me.vangoo.mysteries.client.render.BookAbilityIcons
import me.vangoo.mysteries.client.render.WheelSkin
import me.vangoo.mysteries.client.screen.AbilityBookScreen
import me.vangoo.mysteries.client.screen.AbilityWheelScreen
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import org.lwjgl.glfw.GLFW

/**
 * How painted powers sit on the wheel, in the book and on the HUD: two pictures a pathway, and every layout once.
 * That each power has an icon, and its own, is `BookArtTest`, in seconds and without the game.
 */
@Suppress("UnstableApiUsage")
class IconsClientGameTest : FabricClientGameTest {
    override fun runTest(context: ClientGameTestContext) {
        if (skipped()) return
        context.worldBuilder().create().use { world ->
            world.connection.waitForChunksRender()
            val server = world.server
            server.runCommand("time set noon")
            server.runCommand("weather clear")
            for ((index, pathway) in listOf("WhiteTower", "Tyrant", "Error", "Death", "Justiciar", "Sun", "Fool", "Door").withIndex()) {
                server.runCommand("mysteries become $pathway 5 @a")
                context.waitTicks(10)
                // On the wheel, so that both pictures show it: the wheel all of the pathway's cards at once, the book one of them large.
                val identity = context.computeOnClient<String, Throwable> {
                    val wheel = ModKeys.visible().map { card -> card.identity }
                    ClientAbilityState.entries.map { entry -> entry.identity }.last { id -> id in wheel && BookAbilityIcons.texture(id, pathway) != null }
                }
                server.runOnServer<Throwable> { srv -> check(AbilityRequests.select(srv.playerList.players.first(), AbilityIdentity.of(identity))) }
                context.waitTicks(3)
                context.input.holdKey(GLFW.GLFW_KEY_R)
                context.waitTicks(10)
                check(context.computeOnClient<Boolean, Throwable> { it.gui.screen() is AbilityWheelScreen })
                context.takeScreenshot("icons-wheel-${pathway.lowercase()}")
                context.input.releaseKey(GLFW.GLFW_KEY_R)
                context.waitTicks(2)
                context.runOnClient<Throwable> { it.gui.setScreen(AbilityBookScreen(AbilityBookScreen.Page.LIBRARY)) }
                context.waitTicks(5)
                context.takeScreenshot("icons-book-${pathway.lowercase()}")
                context.runOnClient<Throwable> { it.gui.setScreen(null) }
                context.waitTicks(2)
                if (index == 0) reviewLayouts(context, identity)
            }
        }
    }

    private fun reviewLayouts(context: ClientGameTestContext, identity: String) {
        val settings = context.computeOnClient<HudSettings, Throwable> { ClientOptions.hudSettings }
        val hud = context.computeOnClient<HudMode, Throwable> { ClientOptions.hud }
        val skin = context.computeOnClient<WheelSkin, Throwable> { ClientOptions.wheelSkin }
        val group = context.computeOnClient<Int, Throwable> { ClientOptions.activeGroup }
        val preview = AbilityGroup("Icon preview", mutableListOf(identity))
        try {
            for (style in InterfaceStyle.entries) {
                context.runOnClient<Throwable> {
                    ClientOptions.hud = HudMode.ALWAYS
                    ClientOptions.hudSettings = settings.copy(interfaceStyle = style)
                }
                context.waitTicks(8)
                context.takeScreenshot("icons-ui-hud-${style.name.lowercase()}")
            }
            for (look in WheelSkin.entries) {
                context.runOnClient<Throwable> { ClientOptions.wheelSkin = look }
                context.input.holdKey(GLFW.GLFW_KEY_R)
                context.waitTicks(10)
                context.takeScreenshot("icons-ui-wheel-${look.name.lowercase()}")
                context.input.releaseKey(GLFW.GLFW_KEY_R)
                context.waitTicks(2)
            }
            context.runOnClient<Throwable> { it.gui.setScreen(AbilityBookScreen(AbilityBookScreen.Page.KEYS)) }
            context.waitTicks(5)
            context.takeScreenshot("icons-ui-book-keys")
            context.runOnClient<Throwable> { client ->
                ClientOptions.editGroups {
                    ClientOptions.groups.add(preview)
                    ClientOptions.activeGroup = ClientOptions.groups.lastIndex
                }
                client.gui.setScreen(AbilityBookScreen(AbilityBookScreen.Page.GROUPS))
            }
            context.waitTicks(5)
            context.takeScreenshot("icons-ui-book-groups")
        } finally {
            context.runOnClient<Throwable> { client ->
                client.gui.setScreen(null)
                ClientOptions.hudSettings = settings
                ClientOptions.hud = hud
                ClientOptions.wheelSkin = skin
                ClientOptions.editGroups {
                    ClientOptions.groups.remove(preview)
                    ClientOptions.activeGroup = group
                }
            }
        }
    }
}
