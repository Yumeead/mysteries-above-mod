package me.vangoo.mysteries.gametest

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.client.render.WorldEffects
import me.vangoo.mysteries.client.render.arts.Workshop
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.world.phys.Vec3
import org.lwjgl.glfw.GLFW
import kotlin.math.atan2

/**
 * Phase 0 of the White Tower plan: the first slice of the Mystic Arts played through by hand. A lectern is opened, things
 * are looked at, taken, carried and set, the theatre plays them, the book is shut and the spell thrown.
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
                "fill ~-5 ~ ~5 ~5 ~4 ~5 minecraft:bookshelf",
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
            fun lookAt(label: String) = look(context.computeOnClient<Vec3, Throwable> { Workshop.spot(label) })
            fun click(button: Int) { context.input.pressMouse(button); context.waitTicks(1) }
            fun standing() = context.computeOnClient<String, Throwable> { Workshop.standing() }
            fun take(label: String) { lookAt(label); context.waitTicks(6); click(GLFW.GLFW_MOUSE_BUTTON_RIGHT); check("$label:HELD" in standing()) { "Не взято $label: ${standing()}" } }
            fun set(label: String) { lookAt(""); context.waitTicks(8); click(GLFW.GLFW_MOUSE_BUTTON_RIGHT); check("$label:SET" in standing()) { "Не сіло $label: ${standing()}" } }

            look(context.computeOnClient<Vec3, Throwable> { it.player!!.position() }.add(0.0, 1.0, 1.9))
            context.waitTicks(3)
            cast()
            context.waitTicks(4)
            check(context.computeOnClient<Boolean, Throwable> { Workshop.isOpen }) { "Верстак не відкрився" }
            lookAt("")
            for (n in 1..4) { context.waitTicks(6); shot("open-$n") }
            context.waitTicks(20)
            shot("ready")
            lookAt("Куля")
            context.waitTicks(26)
            shot("gaze-ball")
            take("Куля")
            lookAt("")
            context.waitTicks(2)
            shot("carry")
            context.waitTicks(6)
            click(GLFW.GLFW_MOUSE_BUTTON_RIGHT)
            for (n in 1..3) { context.waitTicks(2); shot("clack-$n") }
            take("Вогонь")
            set("Вогонь")
            for (n in 1..2) { context.waitTicks(3); shot("lit-$n") }
            look(context.computeOnClient<Vec3, Throwable> { Workshop.spot("") }.add(0.0, -0.4, 0.0))
            for (n in 1..9) { context.waitTicks(9); shot("fireball-$n") }
            take("Мороз")
            set("Мороз")
            look(context.computeOnClient<Vec3, Throwable> { Workshop.spot("") }.add(0.0, -0.4, 0.0))
            for (n in 1..8) { context.waitTicks(9); shot("frostball-$n") }
            take("Промінь")
            set("Промінь")
            check("Куля:HOME" in standing()) { "Куля мала б повернутись: ${standing()}" }
            look(context.computeOnClient<Vec3, Throwable> { Workshop.spot("") }.add(0.0, -0.4, 0.0))
            for (n in 1..9) { context.waitTicks(9); shot("frostray-$n") }
            take("Вогонь")
            set("Вогонь")
            for (n in 1..5) { context.waitTicks(9); shot("fireray-$n") }
            cast()
            for (n in 1..6) { context.waitTicks(4); shot("shut-$n") }
            context.waitTicks(15)
            check(!context.computeOnClient<Boolean, Throwable> { Workshop.isOpen }) { "Верстак не згорнувся" }

            // And now for real, at bodies of flesh.
            server.runCommand("fill ~-5 ~ ~2 ~5 ~4 ~5 minecraft:air")
            for ((x, z) in listOf(0 to 6, 2 to 7, -2 to 6, 0 to 9)) server.runCommand("summon minecraft:husk ~$x ~ ~$z {NoAI:1b,Rotation:[180f,0f]}")
            context.runOnClient<Throwable> { it.player!!.yRot = 0f; it.player!!.xRot = 4f }
            context.waitTicks(10)
            cast()
            for (n in 1..9) { context.waitTicks(4); shot("real-fireray-$n") }

            fun compose(vararg labels: String) {
                context.waitTicks(30)
                server.runCommand("setblock ~ ~ ~2 minecraft:lectern[facing=north,has_book=true]{Book:{id:\"minecraft:writable_book\",count:1}}")
                context.runOnClient<Throwable> { it.player!!.yRot = 0f; it.player!!.xRot = 22f }
                context.waitTicks(4)
                cast()
                context.waitTicks(40)
                for (label in labels) { take(label); set(label); context.waitTicks(8) }
                cast()
                context.waitTicks(36)
                server.runCommand("setblock ~ ~ ~2 minecraft:air")
                server.runCommand("tp @e[type=minecraft:husk] ~ ~-300 ~")
                for ((x, z) in listOf(0 to 6, 2 to 7, -2 to 6, 0 to 9)) server.runCommand("summon minecraft:husk ~$x ~ ~$z {NoAI:1b,Rotation:[180f,0f]}")
                context.runOnClient<Throwable> { it.player!!.yRot = 0f; it.player!!.xRot = 0f }
                context.waitTicks(24)
                cast()
            }
            compose("Промінь", "Мороз")
            for (n in 1..10) { context.waitTicks(5); shot("real-frostray-$n") }
            compose("Куля", "Вогонь")
            for (n in 1..11) { context.waitTicks(4); shot("real-fireball-$n") }
            compose("Куля", "Мороз")
            for (n in 1..11) { context.waitTicks(4); shot("real-frostball-$n") }
            context.runOnClient<Throwable> { it.gui.hud.toggle() }
        }
    }
}
