package me.vangoo.mysteries.gametest

import me.vangoo.domain.spells.Detail
import me.vangoo.domain.spells.Essence
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.client.render.WorldEffects
import me.vangoo.mysteries.client.render.arts.Workshop
import me.vangoo.mysteries.client.screen.NameSpellScreen
import me.vangoo.mysteries.pathways.whitetower.arts.Repertoire
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.world.phys.Vec3
import org.lwjgl.glfw.GLFW
import kotlin.math.atan2

/**
 * The workshop of the Mystic Arts played through by hand: a lectern is opened, details are looked at, taken, carried and set,
 * pressed into an alloy and joined by a knee; the theatre plays whatever stands there, and the book is shut on it.
 * The screenshots land in `mod/build/run/clientGameTest/screenshots`.
 */
@Suppress("UnstableApiUsage")
class TowerWorkshopClientGameTest : FabricClientGameTest {

    override fun runTest(context: ClientGameTestContext) {
        if (skipped()) return
        context.worldBuilder().create().use { world ->
            world.connection.waitForChunksRender()
            val server = world.server
            for (line in listOf(
                "gamerule doDaylightCycle false", "gamerule doMobSpawning false", "time set noon", "gamemode creative @a",
                "fill ~-12 ~-1 ~-8 ~12 ~-1 ~20 minecraft:spruce_planks", "fill ~-12 ~ ~-8 ~12 ~6 ~20 minecraft:air",
                "fill ~-5 ~ ~5 ~5 ~4 ~5 minecraft:stripped_spruce_wood",
                "setblock ~ ~ ~2 minecraft:lectern[facing=north,has_book=true]{Book:{id:\"minecraft:writable_book\",count:1}}",
                "execute as @a at @s align xyz run tp @s ~0.5 ~ ~0.6 0 8", "mysteries become WhiteTower 5 @a", "mysteries mastery 100 @a",
            )) server.runCommand(line)
            context.waitTicks(20)
            context.runOnClient<Throwable> { it.gui.hud.toggle() }

            fun shot(name: String) {
                context.runOnClient<Throwable> { WorldEffects.held = true }
                context.takeScreenshot("tower-shop-$name")
                context.runOnClient<Throwable> { WorldEffects.held = false }
            }
            fun cast() = server.runOnServer<Throwable> { srv ->
                val player = srv.playerList.players.first()
                val beyonder = AbilityServices.beyonders.of(player.uuid)!!
                beyonder.setSpirituality(Spirituality.full(beyonder.maxSpirituality))
                AbilityServices.cooldowns.forget(player.uuid)
                println("TOWER CAST ${AbilityRequests.cast(player, AbilityIdentity.of("whitetower_spellcasting"))}")
            }
            fun look(at: Vec3) = context.runOnClient<Throwable> { mc ->
                val to = at.subtract(mc.player!!.eyePosition)
                mc.player!!.yRot = Math.toDegrees(atan2(-to.x, to.z)).toFloat()
                mc.player!!.xRot = Math.toDegrees(-atan2(to.y, to.horizontalDistance())).toFloat()
            }
            fun lookAt(id: String) = look(context.computeOnClient<Vec3, Throwable> { Workshop.spot(id) })
            fun click(button: Int) { context.input.pressMouse(button); context.waitTicks(1) }
            fun standing() = context.computeOnClient<String, Throwable> { Workshop.standing() }
            fun take(id: String) { lookAt(id); context.waitTicks(6); click(GLFW.GLFW_MOUSE_BUTTON_RIGHT); context.waitTicks(2); check(standing().endsWith("|$id")) { "Не взято $id: ${standing()}" } }
            fun put(link: Int = 0) { lookAt("$link"); context.waitTicks(8); click(GLFW.GLFW_MOUSE_BUTTON_RIGHT); context.waitTicks(3) }
            fun set(id: String, link: Int = 0) { take(id); put(link); check(standing().endsWith("|") && id in standing()) { "Не сіло $id: ${standing()}" } }
            /** Down at the page, where the theatre is. */
            fun watch(name: String, frames: Int, every: Int = 8) {
                look(context.computeOnClient<Vec3, Throwable> { Workshop.spot("0") }.add(0.0, -0.45, 0.0))
                for (n in 1..frames) { context.waitTicks(every); shot("$name-$n") }
            }
            server.runOnServer<Throwable> { srv -> srv.playerList.players.first().let { p -> Detail.all.filter { it !is Essence || it.isPlain }.forEach { Repertoire.find(p, it) } } }

            look(context.computeOnClient<Vec3, Throwable> { it.player!!.position() }.add(0.0, 1.0, 1.9))
            context.waitTicks(3)
            cast()
            context.waitTicks(4)
            check(context.computeOnClient<Boolean, Throwable> { Workshop.isOpen }) { "Верстак не відкрився" }
            lookAt("0")
            for (n in 1..5) { context.waitTicks(6); shot("open-$n") }
            context.waitTicks(20)
            shot("ready")
            for (id in listOf("wall", "seal", "touch", "echo", "return", "stone", "life", "struck")) { lookAt(id); context.waitTicks(22); shot("gaze-$id") }
            take("ball")
            lookAt("0")
            context.waitTicks(2)
            shot("carry")
            put()
            for (n in 1..3) { context.waitTicks(1); shot("clack-$n") }
            set("life")
            for (n in 1..2) { context.waitTicks(3); shot("lit-$n") }
            watch("life", 9)
            // Two that do not hold together blow up in one's face; fire and wind make a third thing.
            take("fire"); lookAt("0"); context.waitTicks(8); click(GLFW.GLFW_MOUSE_BUTTON_RIGHT)
            for (n in 1..5) { context.waitTicks(7); shot("burst-$n") }
            context.waitTicks(25)
            set("fire")
            take("wind"); lookAt("0"); context.waitTicks(8); click(GLFW.GLFW_MOUSE_BUTTON_RIGHT)
            for (n in 1..5) { context.waitTicks(7); shot("press-$n") }
            check("whirl" in standing()) { "Сплаву немає: ${standing()}" }
            context.waitTicks(25)
            watch("whirl", 9)
            // The first ring, the knee, and the second frame behind it.
            lookAt("0"); context.waitTicks(4)
            for (k in 1..3) { click(GLFW.GLFW_MOUSE_BUTTON_LEFT); context.waitTicks(6) }
            set("seal"); set("frost"); set("struck"); shot("knee"); set("wall", 1); set("stone", 1)
            context.waitTicks(12)
            lookAt("0"); context.waitTicks(10); shot("two")
            watch("snowtrap", 12)
            for (form in listOf("ray", "armour", "touch", "wall")) { lookAt("0"); context.waitTicks(4); set(form); watch("stage-$form", 7, 9) }
            cast()
            for (n in 1..8) { context.waitTicks(3); shot("shut-$n") }
            context.waitTicks(15)
            check(!context.computeOnClient<Boolean, Throwable> { Workshop.isOpen }) { "Верстак не згорнувся" }
            context.waitForScreen(NameSpellScreen::class.java)
            context.input.pressKey(GLFW.GLFW_KEY_ESCAPE)
            context.waitTicks(2)
            context.runOnClient<Throwable> { it.gui.hud.toggle() }
        }
    }
}

/** A spell is given its name over the lectern, and is one's own at once; the book lies there signed. */
@Suppress("UnstableApiUsage")
class TowerNameClientGameTest : FabricClientGameTest {

    override fun runTest(context: ClientGameTestContext) {
        if (skipped()) return
        context.worldBuilder().create().use { world ->
            world.connection.waitForChunksRender()
            val server = world.server
            for (line in listOf(
                "gamerule doDaylightCycle false", "gamerule doMobSpawning false", "time set noon", "gamemode creative @a", "fill ~-12 ~-1 ~-8 ~12 ~-1 ~20 minecraft:spruce_planks",
                "setblock ~ ~ ~2 minecraft:lectern[facing=north,has_book=true]{Book:{id:\"minecraft:writable_book\",count:1,components:{\"mysteries_above:spell\":\"seal.fire-later-ball.wind\"}}}",
                "execute as @a at @s align xyz run tp @s ~0.5 ~ ~0.6 0 22", "mysteries become WhiteTower 5 @a",
            )) server.runCommand(line)
            context.waitTicks(20)
            fun cast() = server.runOnServer<Throwable> { srv -> srv.playerList.players.first().let { AbilityServices.cooldowns.forget(it.uuid); AbilityRequests.cast(it, AbilityIdentity.of("whitetower_spellcasting")) } }
            fun known() = server.computeOnServer<String?, Throwable> { srv -> Repertoire.art(srv.playerList.players.first(), "seal.fire-later-ball.wind")?.name }
            cast()
            context.waitTicks(50)
            cast()
            for (n in 1..7) { context.waitTicks(4); context.takeScreenshot("tower-name-in-$n") }
            context.waitForScreen(NameSpellScreen::class.java)
            context.waitTicks(20)
            context.takeScreenshot("tower-name-blank")
            context.input.pressKey(GLFW.GLFW_KEY_ENTER)
            context.waitTicks(3)
            check(known() == null) { "Порожня назва підписала книгу" }
            context.input.typeChars("Подих дракона під ногами")
            context.waitTicks(3)
            context.takeScreenshot("tower-name-typed")
            context.input.pressKey(GLFW.GLFW_KEY_ENTER)
            for (n in 1..7) { context.waitTicks(4); context.takeScreenshot("tower-name-out-$n") }
            check(known() == "Подих дракона під ногами") { "Закляття не вивчено: ${known()}" }
        }
    }
}
