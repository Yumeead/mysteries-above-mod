package me.vangoo.mysteries.gametest

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.client.beyonder.ClientLibrary
import me.vangoo.mysteries.client.render.Readings
import me.vangoo.mysteries.client.render.WorldEffects
import me.vangoo.mysteries.client.screen.AbilityBookScreen
import me.vangoo.mysteries.item.TreatiseData
import me.vangoo.mysteries.item.Treatises
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.TowerPayload
import me.vangoo.mysteries.net.payload.TowerPayload.Fact.Kind
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.whitetower.Library
import me.vangoo.mysteries.pathways.whitetower.Library.Degree
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.client.CameraType
import net.minecraft.commands.arguments.EntityAnchorArgument
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.item.ItemStack
import net.minecraft.world.phys.Vec3
import org.lwjgl.glfw.GLFW

/**
 * Phase 1 of the White Tower plan (§4, §7.1–7.2): the Reader. A sword, a zombie, a wild Beyonder, ore, an altar, a treatise
 * and one that looks back, read in series of frames; a power learnt by sight; a chest remembered; the enchanting table; the
 * bookcase empty, filling and full. Run with `-Ponly=towerreader`.
 */
@Suppress("UnstableApiUsage")
class TowerReaderClientGameTest : FabricClientGameTest {

    override fun runTest(context: ClientGameTestContext) {
        if (skipped()) return
        context.worldBuilder().create().use { world ->
            world.connection.waitForChunksRender()
            val server = world.server
            for (line in listOf(
                "gamerule doDaylightCycle false", "gamerule doMobSpawning false", "time set noon", "gamemode survival @a", "difficulty easy", "weather clear",
                "fill ~-12 ~-1 ~-8 ~12 ~-1 ~20 minecraft:spruce_planks", "fill ~-12 ~ ~-8 ~12 ~6 ~20 minecraft:air",
                "fill ~-6 ~ ~8 ~6 ~4 ~8 minecraft:bookshelf",
                "execute as @a at @s align xyz run tp @s ~0.5 ~ ~0.5 0 0",
            )) server.runCommand(line)
            context.waitTicks(20)
            context.runOnClient<Throwable> { it.gui.hud.toggle() }

            fun shot(name: String) {
                context.runOnClient<Throwable> { WorldEffects.held = true }
                context.takeScreenshot("tower-reader-$name")
                context.runOnClient<Throwable> { WorldEffects.held = false }
            }
            /** Frames at the given ages of what has just begun; the server's clock is kept off by [WorldEffects.held] being short. */
            fun series(name: String, vararg at: Int) {
                var now = 0
                for (t in at) { context.waitTicks(t - now); now = t; shot("$name-%03d".format(t)) }
            }
            fun <T> me(act: (ServerPlayer) -> T): T = server.computeOnServer<T, Throwable> { act(it.playerList.players.first()) }
            fun cast() = me { player ->
                AbilityServices.beyonders.of(player.uuid)!!.let { it.setSpirituality(Spirituality.full(it.maxSpirituality)) }
                AbilityServices.cooldowns.forget(player.uuid)
                println("TOWER READ ${AbilityRequests.cast(player, AbilityIdentity.of("whitetower_reading"))}")
            }
            fun look(at: Vec3) { me { it.lookAt(EntityAnchorArgument.Anchor.EYES, at) }; context.waitTicks(3) }
            val home = me { it.position() }
            /** Whatever is still open goes, and with it the wait for it to close. */
            fun rest() { context.runOnClient<Throwable> { Readings.clear() }; context.waitTicks(4) }
            fun here(line: String) = server.runCommand("execute as @a at @s $line")
            /** The eyes go to the first fact of [kind] that something can be done with. */
            fun gaze(kind: Kind, bad: Boolean = false) {
                val at = checkNotNull(context.computeOnClient<Vec3?, Throwable> { Readings.whereabouts(kind, bad) }) { "Немає на що дивитись: $kind" }
                look(at)
            }
            fun hold(item: String) { server.runCommand("item replace entity @a weapon.mainhand with $item"); context.waitTicks(3) }
            fun book() = context.runOnClient<Throwable> { it.gui.setScreen(AbilityBookScreen(AbilityBookScreen.Page.SHELF)) }
            fun shut() = context.runOnClient<Throwable> { it.gui.setScreen(null) }

            context.runOnClient<Throwable> { it.languageManager.setSelected("uk_ua"); it.options.languageCode = "uk_ua"; it.reloadResourcePacks() }
            context.waitTicks(60)
            me { Ascension.bestow(it, ModPathways.byName("WhiteTower")!!, Sequence(9)) }
            context.waitTicks(10)
            // Own powers alone are on the shelf: the bookcase has one volume.
            book(); context.waitTicks(20); shot("shelf-new"); shut()

            // A sword with a curse on it, lying on the floor.
            here("run summon minecraft:item ~ ~0.1 ~3 {PickupDelay:32767,Age:-32768,NoGravity:1b,Item:{id:\"minecraft:diamond_sword\",count:1,components:{\"minecraft:enchantments\":{\"minecraft:sharpness\":5,\"minecraft:looting\":3,\"minecraft:vanishing_curse\":1}}}}")
            context.waitTicks(5)
            look(home.add(0.0, 0.35, 3.0)); cast(); look(home.add(0.0, 1.1, 3.0))
            series("sword", 4, 9, 14, 18, 24, 34, 60, 92, 96, 100, 106, 112)
            context.waitTicks(20)
            server.runCommand("kill @e[type=item]")

            // In one's own hand, crouching.
            hold("minecraft:crossbow")
            look(home.add(0.0, 1.5, 6.0))
            context.input.holdKey(GLFW.GLFW_KEY_LEFT_SHIFT); context.waitTicks(4); cast(); series("crossbow", 12, 20, 50); context.input.releaseKey(GLFW.GLFW_KEY_LEFT_SHIFT)
            rest()
            hold("minecraft:air")

            // A zombie, a creeper.
            for ((n, mob) in listOf("zombie", "creeper").withIndex()) {
                here("run summon minecraft:$mob ~ ~ ~3 {NoAI:1b,Silent:1b,Rotation:[180f,0f],equipment:{head:{id:\"minecraft:leather_helmet\",count:1}}}")
                context.waitTicks(6)
                look(home.add(0.0, 1.2, 3.0)); cast(); series(mob, 14, 20, 30, 60)
                if (n == 0) { gaze(Kind.FEAR); context.waitTicks(8); shot("zombie-gaze") }
                server.runCommand("tp @e[type=$mob] ~ -200 ~")
                rest()
            }
            // Far off, at arm's length, and one that has run aside: the choice hangs before the reader all the same.
            for ((name, z) in listOf("far" to 7.0, "close" to 1.3)) {
                here("run summon minecraft:zombie ~ ~ ~$z {NoAI:1b,Silent:1b,Rotation:[180f,0f],equipment:{head:{id:\"minecraft:leather_helmet\",count:1}}}")
                context.waitTicks(6)
                look(home.add(0.0, 1.2, z)); cast(); series("zombie-$name", 18, 24, 34)
                if (name == "far") {
                    server.runCommand("execute as @e[type=zombie] at @s run tp @s ~4 ~ ~-2")
                    me { it.connection.teleport(home.x - 1.5, home.y, home.z, it.yRot, it.xRot) }
                    context.waitTicks(4); gaze(Kind.DROP); context.waitTicks(16); shot("zombie-aside")
                    me { it.connection.teleport(home.x, home.y, home.z, 90f, 0f) }
                    context.waitTicks(14); shot("zombie-turned")
                    look(home.add(0.0, 1.2, 3.0))
                }
                server.runCommand("tp @e[type=zombie] ~ -200 ~")
                rest()
            }
            // A wild Beyonder, whose powers are blank until met.
            here("positioned ~ ~ ~4 run mysteries creature spawn mysteries_above:wild_beyonder")
            context.waitTicks(4)
            server.runCommand("execute as @e[type=!player] run data merge entity @s {NoAI:1b,Silent:1b}")
            context.waitTicks(4)
            look(home.add(0.0, 1.2, 4.0)); cast(); series("wild", 24, 50)
            server.runCommand("tp @e[type=!player] ~ -200 ~")
            rest()

            // Ore, and a chest: things with a body.
            here("run setblock ~ ~ ~3 minecraft:iron_ore")
            context.waitTicks(5)
            look(home.add(0.0, 0.5, 3.0)); cast(); series("ore", 14, 60)
            rest()
            here("run setblock ~ ~ ~2 minecraft:enchanting_table")
            context.waitTicks(3)
            look(home.add(0.0, 0.6, 2.0)); cast(); series("table", 30)
            rest()
            here("run setblock ~ ~ ~2 minecraft:air")
            here("run setblock ~ ~ ~3 minecraft:candle[candles=3,lit=true]")
            context.waitTicks(5)
            look(home.add(0.0, 0.2, 3.0)); cast(); look(home.add(0.0, 1.0, 3.0)); series("altar", 30, 50)
            rest()
            here("run setblock ~ ~ ~3 minecraft:air")

            // A treatise: signs take on colour as they go on the shelf.
            me { it.setItemInHand(InteractionHand.MAIN_HAND, Treatises.of(TreatiseData("Sun", listOf("sun_holy_oath", "sun_fire_of_light"), "sun_singing"))) }
            look(home.add(0.0, 1.6, 6.0))
            shot("treatise-hand")
            cast(); series("treatise", 10, 16, 22, 30, 44, 70)
            check(context.computeOnClient<Boolean, Throwable> { ClientLibrary.powers["sun_singing"] == Degree.UNDERSTOOD }) { "Клієнт не знає про прочитане" }
            rest()
            // One that looks back.
            me { it.setItemInHand(InteractionHand.MAIN_HAND, Treatises.of(TreatiseData("Death", listOf("death_eye_of_death", "death_spirit_pact"), "death_internal_underworld"))) }
            cast(); series("danger", 28, 34, 44, 60, 80, 98, 106)
            context.waitTicks(40)
            // And looked away from.
            me { it.setItemInHand(InteractionHand.MAIN_HAND, Treatises.of(TreatiseData("Fool", listOf("fool_shapeshifting"), "fool_marionettist_control"))) }
            cast(); context.waitTicks(56)
            me { it.lookAt(EntityAnchorArgument.Anchor.EYES, home.add(4.0, 1.6, 3.0)) }
            context.waitTicks(4)
            me { it.lookAt(EntityAnchorArgument.Anchor.EYES, home.add(0.0, 1.6, 6.0)) }
            series("averted", 2, 8, 14)
            context.waitTicks(40)
            hold("minecraft:air")

            // The brass in the eyes, from the front.
            here("run summon minecraft:cow ~ ~ ~7 {NoAI:1b}")
            look(home.add(0.0, 0.8, 7.0)); cast()
            context.runOnClient<Throwable> { it.options.cameraType = CameraType.THIRD_PERSON_FRONT }
            context.waitTicks(30); shot("eyes")
            context.runOnClient<Throwable> { it.options.cameraType = CameraType.FIRST_PERSON }
            server.runCommand("tp @e[type=cow] ~ -200 ~")
            rest()

            // What is read is made use of: the gaze turns a fact to brass, and it leaves the row.
            here("run summon minecraft:creeper ~ ~ ~3 {NoAI:1b,Silent:1b,Rotation:[180f,0f]}")
            context.waitTicks(6)
            look(home.add(0.0, 1.0, 3.0)); cast(); context.waitTicks(24); gaze(Kind.FEAR)
            series("use-fear", 6, 14, 22, 30, 34, 38, 42, 46, 52)
            server.runCommand("tp @e[type=creeper] ~ -200 ~"); rest()

            here("run summon minecraft:zombie ~ ~ ~3 {NoAI:1b,Silent:1b,Rotation:[180f,0f],equipment:{head:{id:\"minecraft:leather_helmet\",count:1}}}")
            context.waitTicks(6)
            look(home.add(0.0, 1.2, 3.0)); cast(); context.waitTicks(24); gaze(Kind.DROP)
            series("use-drop", 12, 24, 30, 34, 38, 42, 46, 52)
            server.runCommand("tp @e[type=zombie] ~ -200 ~"); rest()

            fun sword() {
                here("run summon minecraft:item ~ ~0.1 ~3 {PickupDelay:32767,Age:-32768,Item:{id:\"minecraft:diamond_sword\",count:1,components:{\"minecraft:enchantments\":{\"minecraft:sharpness\":5,\"minecraft:vanishing_curse\":1}}}}")
                context.waitTicks(8)
                look(home.add(0.0, 0.3, 3.0)); cast(); look(home.add(0.0, 1.0, 3.0)); context.waitTicks(24)
            }
            sword(); gaze(Kind.MATTER)
            series("use-matter", 20, 40, 50, 54, 58, 62, 66, 72, 80)
            server.runCommand("kill @e[type=item]"); rest()
            sword(); gaze(Kind.RUNE, bad = true)
            series("use-curse", 24, 44, 50, 54, 58, 62, 68, 76)
            server.runCommand("kill @e[type=item]"); rest()
            here("run give @s minecraft:book")
            sword(); gaze(Kind.RUNE)
            series("use-rune", 24, 40, 46, 50, 54, 58, 64, 70)
            server.runCommand("kill @e[type=item]"); rest()

            here("run setblock ~ ~ ~3 minecraft:iron_ore")
            context.waitTicks(3)
            look(home.add(0.0, 0.5, 3.0)); cast(); context.waitTicks(24); gaze(Kind.TOOL)
            series("use-tool", 16, 30, 34, 38, 44)
            rest()
            // And let go of before it is done.
            look(home.add(0.0, 0.5, 3.0)); cast(); context.waitTicks(24); gaze(Kind.TOOL); context.waitTicks(22)
            shot("use-let-1"); look(home.add(0.0, 1.0, 3.0)); context.waitTicks(3); shot("use-let-2"); context.waitTicks(8); shot("use-let-3")
            rest()
            here("run setblock ~ ~ ~3 minecraft:air")
            server.runCommand("clear @a")

            // A power used before one's eyes.
            look(home.add(0.0, 1.6, 6.0))
            me { ModChannels.TOWER.sendTo(listOf(it), TowerPayload.Learned("tyrant_lightning_strike", home.add(1.0, 2.6, 6.0))) }
            series("learned", 6, 16, 26, 32, 36, 40)
            context.waitTicks(20)
            me { ModChannels.TOWER.sendTo(listOf(it), TowerPayload.Learned("tyrant_lightning_strike", home.add(1.0, 2.6, 6.0), spent = true)) }
            series("spent", 6, 16, 26, 32)
            context.waitTicks(20)

            // A chest looked into, and found again behind a wall by a thing like those in it.
            here("run setblock ~ ~ ~2 minecraft:chest[facing=north,type=left]")
            here("run setblock ~1 ~ ~2 minecraft:chest[facing=north,type=right]")
            context.waitTicks(3)
            for ((slot, item) in listOf("diamond 5", "bread 12", "iron_pickaxe", "oak_log 40").withIndex()) here("run item replace block ~ ~ ~2 container.${slot * 2} with minecraft:$item")
            fun peek(at: Vec3) {
                look(at)
                context.input.pressMouse(GLFW.GLFW_MOUSE_BUTTON_RIGHT); context.waitTicks(12)
                check(context.computeOnClient<Boolean, Throwable> { it.gui.screen() != null }) { "Скриня не відкрилась" }
                context.runOnClient<Throwable> { it.player!!.closeContainer() }
                context.waitTicks(6)
            }
            peek(home.add(0.3, 0.6, 2.0))
            here("run setblock ~-2 ~ ~1 minecraft:barrel{Items:[{Slot:0b,id:\"minecraft:diamond\",count:64}]}")
            context.waitTicks(3)
            peek(home.add(-1.6, 0.5, 1.0))
            here("run fill ~-4 ~ ~5 ~4 ~3 ~5 minecraft:stone_bricks")
            here("run tp @s ~1 ~ ~7.5 180 0")
            context.waitTicks(10)
            hold("minecraft:diamond")
            look(home.add(0.4, 1.3, 2.0))
            context.input.holdKey(GLFW.GLFW_KEY_LEFT_SHIFT); context.waitTicks(4); cast()
            series("chests", 24, 30, 36, 50, 90)
            context.input.releaseKey(GLFW.GLFW_KEY_LEFT_SHIFT)
            series("chests-late", 60, 110, 122)
            hold("minecraft:air")
            rest()
            here("run fill ~-6 ~ ~-7 ~5 ~3 ~-1 minecraft:air")
            me { it.connection.teleport(home.x, home.y, home.z, 0f, 0f) }
            context.waitTicks(10)

            // The enchanting table.
            here("run fill ~-2 ~ ~4 ~2 ~1 ~4 minecraft:bookshelf")
            here("run fill ~-2 ~ ~2 ~-2 ~1 ~4 minecraft:bookshelf")
            here("run fill ~2 ~ ~2 ~2 ~1 ~4 minecraft:bookshelf")
            here("run setblock ~ ~ ~2 minecraft:enchanting_table")
            server.runCommand("xp add @a 40 levels")
            look(home.add(0.0, 0.5, 2.0))
            context.input.pressMouse(GLFW.GLFW_MOUSE_BUTTON_RIGHT); context.waitTicks(8)
            me { it.containerMenu.getSlot(0).set(ItemStack(net.minecraft.world.item.Items.DIAMOND_CHESTPLATE)); it.containerMenu.getSlot(1).set(ItemStack(net.minecraft.world.item.Items.LAPIS_LAZULI, 20)) }
            context.waitTicks(5); shot("runes-1")
            context.waitTicks(8); shot("runes-2")
            context.waitTicks(30); shot("runes-3")
            context.runOnClient<Throwable> { it.player!!.closeContainer() }
            context.waitTicks(5)

            // The bookcase as it fills.
            book(); context.waitTicks(20); shot("shelf-some"); shut()
            me { player ->
                val all = ModPathways.all.flatMap { p -> (9 downTo 5).flatMap { p.abilitiesFor(it) } }.filter(Library::shelved).map { it.identity.id }.distinct()
                Library.learn(player, all.withIndex().filter { it.index % 5 != 0 }.associate { (i, id) -> id to Degree.entries[i % 7 / 3] })
            }
            context.waitTicks(5)
            book(); context.waitTicks(20); shot("shelf-full"); shut()
            context.runOnClient<Throwable> { it.gui.hud.toggle() }
        }
    }
}
