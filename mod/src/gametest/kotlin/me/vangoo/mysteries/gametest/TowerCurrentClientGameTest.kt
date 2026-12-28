package me.vangoo.mysteries.gametest

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.mysteries.client.render.Currents
import me.vangoo.mysteries.client.render.Outlet
import me.vangoo.mysteries.pathways.ModPathways
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.client.Minecraft
import net.minecraft.commands.arguments.EntityAnchorArgument
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.phys.Vec3

/** The current of a power in a body: every way out of it and every colour, from before and behind, in armour, in beasts, at night. */
@Suppress("UnstableApiUsage")
class TowerCurrentClientGameTest : FabricClientGameTest {

    override fun runTest(context: ClientGameTestContext) {
        if (skipped()) return
        val lost = Outlet.NAMED.keys.filter { ModPathways.ability(AbilityIdentity.of(it)) == null }
        check(lost.isEmpty()) { "Таких сил нема: $lost" }
        context.worldBuilder().create().use { world ->
            world.connection.waitForChunksRender()
            val server = world.server
            fun mannequin(x: Double, z: Double, turn: Int, more: String = "") = "execute as @p at @s run summon minecraft:mannequin ~$x ~ ~$z {Rotation:[${turn}f,0f],immovable:1b$more}"
            for (line in listOf(
                "gamerule doMobSpawning false", "gamerule doDaylightCycle false", "time set noon", "gamemode creative @a", "weather clear", "fill ~-12 ~-1 ~-8 ~12 ~-1 ~20 minecraft:grass_block",
                "fill ~-9 ~ ~10 ~9 ~5 ~10 minecraft:stone_bricks", "execute as @a at @s align xyz run tp @s ~0.5 ~ ~0.5 0 0",
                mannequin(2.4, 4.0, 170), mannequin(1.2, 4.0, 180), mannequin(0.0, 4.0, 180), mannequin(-1.2, 4.0, 185), mannequin(-2.4, 4.0, 200),
            )) server.runCommand(line)
            context.waitTicks(20)
            context.runOnClient<Throwable> { if (!it.gui.hud.isHidden) it.gui.hud.toggle() }
            fun <T> client(act: (Minecraft) -> T): T = context.computeOnClient<T, Throwable> { act(it) }
            fun bodies() = client { mc -> mc.level!!.entitiesForRendering().filter { it !== mc.player && it.type != EntityTypes.ITEM }.sortedByDescending { it.x }.map { it.id } }
            server.runOnServer<Throwable> { srv -> srv.playerList.players.first().let { it.lookAt(EntityAnchorArgument.Anchor.EYES, it.position().add(0.0, 1.0, 4.0)) } }
            context.waitTicks(4)
            fun shot(name: String) = context.takeScreenshot("tower-current-$name")
            fun show(vararg powers: String, act: Currents.Flow.() -> Unit = {}) { val at = bodies(); client { for ((n, power) in powers.withIndex()) at.getOrNull(n)?.let { body -> Currents.show(body, Currents.Flow(power, 60).apply(act)) } } }

            // Hand, eyes, throat, breast and feet.
            val five = arrayOf("sun_holy_light_summoning", "visionary_awe", "tyrant_thunder_voice", "death_resurrection", "door_blink")
            show(*five)
            for (at in listOf(8, 16, 30, 40)) { context.waitTicks(if (at == 8) 8 else if (at == 16) 8 else if (at == 30) 14 else 10); shot("five-%03d".format(at)) }
            context.waitTicks(30)
            show("fool_air_bullet", "error_mental_disruption", "justiciar_authority", "sun_halo", "tyrant_sea_lunge")
            context.waitTicks(32)
            shot("more")
            context.waitTicks(40)
            // Torn, wherever it was going.
            show(*five)
            context.waitTicks(24)
            client { val at = it.level!!.entitiesForRendering().filter { body -> body.type == EntityTypes.MANNEQUIN }.sortedByDescending { body -> body.x }; for ((n, body) in at.withIndex()) Currents.tear(body.id, five[n], 80) }
            for (at in listOf(3, 9, 20, 40)) { context.waitTicks(if (at == 3) 3 else if (at == 9) 6 else if (at == 20) 11 else 20); shot("torn-%03d".format(at)) }
            context.waitTicks(60)
            // From behind, and in armour.
            server.runCommand("execute as @e[type=minecraft:mannequin] at @s run tp @s ~ ~ ~ 0 0")
            for ((slot, item) in listOf("chest" to "diamond_chestplate", "legs" to "diamond_leggings", "feet" to "iron_boots")) server.runCommand("execute at @p positioned ~2 ~ ~4 run item replace entity @e[type=minecraft:mannequin,distance=..1.3] armor.$slot with minecraft:$item")
            context.waitTicks(10)
            show(*five)
            context.waitTicks(32)
            shot("behind")
            // At night, and in what is not built like a person.
            for (line in listOf("kill @e[type=minecraft:mannequin]", "time set midnight") + listOf("cow" to 3.0, "villager" to 1.4, "creeper" to 0.0, "wolf" to -1.4, "spider" to -3.2).map { (beast, x) -> "execute as @p at @s run summon minecraft:$beast ~$x ~ ~4.5 {Rotation:[150f,0f],NoAI:1b}" }) server.runCommand(line)
            context.waitTicks(30)
            show(*five)
            context.waitTicks(30)
            shot("beasts-night")
            server.runCommand("time set noon")
            context.waitTicks(50)
            show(*five)
            context.waitTicks(30)
            shot("beasts")
            // Before one's own eyes: hands are drawn only with the HUD.
            context.runOnClient<Throwable> { it.gui.hud.toggle() }
            for ((name, crooked) in listOf("own" to false, "own-crooked" to true)) {
                client { Currents.show(it.player!!.id, Currents.Flow("sun_holy_light_summoning", 34, making = true).apply { ticks += 40; this.crooked = crooked; rough = if (crooked) 1f else 0.2f }) }
                context.waitTicks(10)
                shot("$name-010")
                context.waitTicks(20)
                shot("$name-030")
                client { it.player!!.let { me -> Currents.release(me.id) } }
                context.waitTicks(14)
            }
            client { Currents.tear(it.player!!.id, "sun_holy_light_summoning", 80) }
            context.waitTicks(5)
            shot("own-torn")
        }
    }
}
