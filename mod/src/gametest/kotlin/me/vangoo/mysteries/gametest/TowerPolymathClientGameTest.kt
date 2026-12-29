package me.vangoo.mysteries.gametest

import com.mojang.authlib.GameProfile
import io.netty.channel.embedded.EmbeddedChannel
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.client.screen.AbilityBookScreen
import me.vangoo.mysteries.client.render.Tracing
import me.vangoo.mysteries.item.ModItems
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.common.Notebook
import me.vangoo.mysteries.pathways.whitetower.Library
import me.vangoo.mysteries.pathways.whitetower.Library.Degree
import me.vangoo.mysteries.pathways.whitetower.Mutation
import me.vangoo.mysteries.pathways.whitetower.abilities.Analysis
import me.vangoo.mysteries.pathways.whitetower.abilities.Imitation
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.client.CameraType
import net.minecraft.commands.arguments.EntityAnchorArgument
import net.minecraft.network.Connection
import net.minecraft.network.protocol.PacketFlow
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.network.CommonListenerCookie
import net.minecraft.world.InteractionHand
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.GameType
import net.minecraft.world.phys.Vec3
import org.lwjgl.glfw.GLFW
import java.util.UUID

/** The Polymath at work: a power is followed through the body of its owner, torn, and wound between one's own palms; and all its ways to go wrong. */
@Suppress("UnstableApiUsage")
class TowerPolymathClientGameTest : FabricClientGameTest {

    override fun runTest(context: ClientGameTestContext) {
        if (skipped()) return
        context.worldBuilder().create().use { world ->
            world.connection.waitForChunksRender()
            val server = world.server
            for (line in listOf(
                "gamerule doDaylightCycle false", "gamerule doMobSpawning false", "time set noon", "gamemode survival @a", "difficulty easy", "weather clear",
                "fill ~-12 ~-1 ~-8 ~12 ~-1 ~20 minecraft:grass_block", "fill ~-12 ~ ~-8 ~12 ~6 ~20 minecraft:air",
                "fill ~-9 ~ ~12 ~9 ~4 ~12 minecraft:stone_bricks",
                "execute as @a at @s align xyz run tp @s ~0.5 ~ ~0.5 0 0",
            )) server.runCommand(line)
            context.waitTicks(20)
            fun hud(shown: Boolean) = context.runOnClient<Throwable> { if (it.gui.hud.isHidden == shown) it.gui.hud.toggle() }
            hud(false)
            fun shot(name: String) = context.takeScreenshot("tower-polymath-$name")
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
            fun fill(player: ServerPlayer) = AbilityServices.beyonders.of(player.uuid)!!.let { it.setSpirituality(Spirituality.full(it.maxSpirituality)); player.health = player.maxHealth; AbilityServices.cooldowns.forget(player.uuid) }
            fun look(at: Vec3) = on { me, _ -> me.lookAt(EntityAnchorArgument.Anchor.EYES, at) }
            fun cast(mine: Boolean, power: String) = on { me, rival ->
                val who = if (mine) me else rival
                fill(who)
                if (!mine) { who.lookAt(EntityAnchorArgument.Anchor.EYES, me.position().add(0.0, 0.0, 1.5)); who.yHeadRot = who.yRot; who.yHeadRotO = who.yRot; who.yBodyRot = who.yRot }
                println("TOWER POLYMATH $power ${AbilityRequests.cast(who, AbilityIdentity.of(power))}")
            }
            fun series(name: String, vararg steps: Int) { var now = 0; for (at in steps) { context.waitTicks(at - now); now = at; shot("$name-%03d".format(at)) } }
            /** Follows the light to its end, as a player would. */
            fun follow(name: String) {
                var shots = 0
                var ticks = 0
                while (true) {
                    val at = context.computeOnClient<Vec3?, Throwable> { Tracing.head() } ?: break
                    // Within the body or, for a potion, before the eyes: a pack's shadow pass once threw it to the ground.
                    val off = context.computeOnClient<Double, Throwable> { mc -> mc.player!!.eyePosition.let { eye -> (at.y - eye.y) / maxOf(at.distanceTo(eye), 0.01) } }
                    check(off > -0.6) { "Вогник не на тілі: $at" }
                    // A hand is behind the light, and not quite on it.
                    if (ticks % 5 == 0) look(at.add(0.12, 0.1, 0.0))
                    context.waitTicks(1)
                    val passed = context.computeOnClient<Int, Throwable> { Tracing.passed }
                    if (passed > shots) { shots = passed; shot("$name-knot-$passed") }
                    check(++ticks < 180) { "Течія не йде за поглядом: вузлів $passed" }
                }
            }

            // Nothing to repeat: it is said why.
            hud(true)
            cast(true, "whitetower_imitation")
            series("nothing", 8)
            context.waitTicks(90)
            // Foreign, familiar and high: taken apart before the eyes.
            on { me, rival -> me.lookAt(EntityAnchorArgument.Anchor.EYES, rival.eyePosition) }
            context.waitTicks(3)
            cast(false, "sun_holy_light_summoning")
            series("used", 3, 6, 10, 16, 26)
            cast(true, "whitetower_analysis")
            // Eyes over the head: nothing goes, but the light beats on the breast and shows where to look.
            on { me, rival -> me.lookAt(EntityAnchorArgument.Anchor.EYES, rival.eyePosition.add(0.0, 1.3, 0.0)) }
            series("open", 3, 6, 9, 13, 16, 20)
            series("waits", 4, 8, 12, 16, 40)
            // Far aside, and behind one's back: the sparks show which way to turn.
            on { me, rival -> me.lookAt(EntityAnchorArgument.Anchor.EYES, rival.eyePosition.add(-4.0, 0.6, 0.0)) }
            series("aside", 4)
            on { me, rival -> me.lookAt(EntityAnchorArgument.Anchor.EYES, me.eyePosition.add(3.0, 0.0, -4.0)) }
            series("behind", 4)
            check(context.computeOnClient<Int, Throwable> { Tracing.passed } == 0) { "Вогник рушив без погляду" }
            follow("follow")
            series("solved", 2, 5, 10, 16, 24)
            on { me, rival -> me.lookAt(EntityAnchorArgument.Anchor.EYES, rival.eyePosition) }
            context.waitTicks(20)
            shot("undone")
            check(on { me, _ -> Library.of(me)["sun_holy_light_summoning"] == Degree.UNDERSTOOD }) { "Силу не зрозуміли" }

            val part = System.getenv("TOWER_PART").orEmpty()
            // Of the brief ones the shortest: a power much above one, and nothing else.
            val high = "high" in part
            val brief = high || "trace" in part
            hud(brief)

            if (!high) {
                // Out of a potion rises the shade of a body, and the same runs in it.
                on { me, _ -> fill(me); me.setItemInHand(InteractionHand.MAIN_HAND, ModItems.potionOf(ModPathways.byName("Sun")!!, Sequence(9))); me.lookAt(EntityAnchorArgument.Anchor.EYES, me.eyePosition.add(2.0, 0.0, 6.0)) }
                context.waitTicks(4)
                cast(true, "whitetower_analysis")
                series("shade", 4, 10, 18)
                follow("shade")
                series("shade-torn", 3, 8, 16, 30)
            }
            if (brief) {
                val light = "sun_holy_light_summoning"
                fun stand(away: Double) = on { me, rival ->
                    AbilityServices.scheduling.stopAll(rival.uuid)
                    rival.snapTo(me.x, me.y, me.z + away, 180f, 0f)
                    me.removeAllEffects()
                    Library.set(me, light, 0)
                    me.lookAt(EntityAnchorArgument.Anchor.EYES, rival.eyePosition)
                }
                if (!high) {
                    on { me, _ -> me.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY) }
                    // Left alone it frays, and snaps.
                    stand(11.0)
                    context.waitTicks(30)
                    cast(false, light)
                    context.waitTicks(12)
                    cast(true, "whitetower_analysis")
                    on { me, rival -> me.lookAt(EntityAnchorArgument.Anchor.EYES, rival.eyePosition.add(-2.5, 0.8, 0.0)) }
                    series("frays", 30, 150, 190, 205, 220, 222, 224, 226, 228, 230, 232, 235, 240)
                    // As far as it can be seen at all, and by night.
                    server.runCommand("fill ~-9 ~ ~12 ~9 ~4 ~12 minecraft:air")
                    server.runCommand("time set midnight")
                    stand(27.0)
                    context.waitTicks(30)
                    // It strikes a surface, and no farther than twenty blocks.
                    on { _, rival -> fill(rival); rival.lookAt(EntityAnchorArgument.Anchor.EYES, rival.position().add(0.0, 0.0, -5.0)); AbilityRequests.cast(rival, AbilityIdentity.of(light)) }
                    context.waitTicks(12)
                    cast(true, "whitetower_analysis")
                    on { me, rival -> me.lookAt(EntityAnchorArgument.Anchor.EYES, rival.eyePosition.add(-6.0, 1.0, 0.0)) }
                    series("far", 28)
                    follow("far")
                    series("far-solved", 2, 5, 8, 11)
                    server.runCommand("time set noon")
                    // Drawn out of oneself by somebody else, as one sees it and as it is seen from aside.
                    on { me, rival ->
                        for ((who, pathway) in listOf(me to "Sun", rival to "WhiteTower")) { Ascension.forget(who); Ascension.bestow(who, ModPathways.byName(pathway)!!, Sequence(6)) }
                        rival.snapTo(me.x, me.y, me.z + 5, 180f, 0f)
                    }
                    for ((name, camera) in listOf("victim" to CameraType.FIRST_PERSON, "beside" to CameraType.THIRD_PERSON_BACK)) {
                        context.runOnClient<Throwable> { it.options.cameraType = camera }
                        context.waitTicks(30)
                        if (name == "beside") on { me, rival -> rival.snapTo(me.x - 3.6, me.y, me.z + 1.6, -115f, 0f) }
                        context.waitTicks(4)
                        on { me, rival -> me.lookAt(EntityAnchorArgument.Anchor.EYES, if (name == "beside") me.position().add(-1.0, 0.0, 6.0) else rival.position().add(0.0, 0.6, 0.0)); rival.lookAt(EntityAnchorArgument.Anchor.EYES, me.eyePosition); rival.yBodyRot = rival.yRot; rival.yHeadRot = rival.yRot }
                        cast(true, light)
                        context.waitTicks(10)
                        on { _, rival -> fill(rival); println("TOWER POLYMATH rival analysis ${AbilityRequests.cast(rival, AbilityIdentity.of("whitetower_analysis"))}") }
                        series("$name-open", 6, 12, 24)
                        for (knot in 0 until 5) { on { _, rival -> Analysis.place(rival, knot) }; context.waitTicks(if (knot == 4) 2 else 9); if (knot % 2 == 1) shot("$name-knot-$knot") }
                        series("$name-solved", 1, 3, 5, 8, 12)
                    }
                    context.runOnClient<Throwable> { it.options.cameraType = CameraType.FIRST_PERSON }
                }
                // One much above draws back, and comes no nearer once the eyes are averted.
                on { me, rival ->
                    for ((who, pathway) in listOf(me to "WhiteTower", rival to "Sun")) { Ascension.forget(who); Ascension.bestow(who, ModPathways.byName(pathway)!!, Sequence(if (who === me) 6 else 3)) }
                    rival.snapTo(me.x, me.y, me.z + 8, 180f, 0f)
                    me.lookAt(EntityAnchorArgument.Anchor.EYES, rival.eyePosition)
                }
                context.waitTicks(20)
                cast(false, "sun_singing")
                context.waitTicks(8)
                cast(true, "whitetower_analysis")
                val stood = on { me, _ -> me.z }
                series("danger", 12, 20)
                repeat(12) { tick -> context.computeOnClient<Vec3?, Throwable> { Tracing.head() }?.let(::look); context.waitTicks(1); if (tick % 4 == 3) shot("danger-pulls-$tick") }
                val drawn = on { me, _ -> me.z } - stood
                println("TOWER POLYMATH drawn by $drawn")
                check(drawn > 0.1) { "Нитка не тягне: $drawn" }
                on { me, _ -> me.lookAt(EntityAnchorArgument.Anchor.EYES, me.eyePosition.add(5.0, 0.0, 1.0)) }
                series("danger-averted", 2, 5, 8, 12)
                check(context.computeOnClient<Int, Throwable> { Tracing.passed } < 0) { "Очі відведено, а розбір триває" }
                return@use
            }
            on { me, _ -> me.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY) }
            context.waitTicks(20)

            // The making, from one's own eyes and from beside.
            val copy = Notebook.IMITATION_PREFIX + "sun_holy_light_summoning"
            fun make(name: String, mutation: Mutation?, vararg steps: Int) {
                on { me, rival -> me.lookAt(EntityAnchorArgument.Anchor.EYES, rival.position()); Imitation.fate(me, mutation) }
                context.waitTicks(2)
                cast(true, copy)
                series(name, *steps)
                context.waitTicks(30)
            }
            hud(true)
            make("own", null, 3, 7, 12, 18, 24, 29, 33, 36, 39, 42, 46)
            make("own-inward", Mutation.INWARD, 30, 36, 38, 41, 44, 47)
            make("own-crumbled", Mutation.CRUMBLED, 32, 38, 42, 48, 56)
            hud(false)
            context.runOnClient<Throwable> { it.options.cameraType = CameraType.THIRD_PERSON_FRONT }
            make("front", null, 3, 7, 12, 18, 24, 29, 33, 36, 39, 42)
            make("front-inward", Mutation.INWARD, 30, 36, 39, 42, 45, 48)
            make("front-late", Mutation.LATE, 36, 44, 60, 74, 80)
            context.runOnClient<Throwable> { it.options.cameraType = CameraType.THIRD_PERSON_BACK }
            // Knocked out by a blow.
            on { me, rival -> me.lookAt(EntityAnchorArgument.Anchor.EYES, rival.position()) }
            cast(true, copy)
            context.waitTicks(24)
            on { me, rival -> me.invulnerableTime = 0; me.hurtServer(me.level(), me.damageSources().playerAttack(rival), 1f) }
            series("back-struck", 2, 4, 7, 11)
            // The rival does the same, as another player sees it: hardly known, and a master's.
            context.runOnClient<Throwable> { it.options.cameraType = CameraType.FIRST_PERSON }
            context.waitTicks(20)
            on { me, rival ->
                Ascension.forget(rival)
                Ascension.bestow(rival, ModPathways.byName("WhiteTower")!!, Sequence(6))
                Library.learn(rival, mapOf("tyrant_lightning_strike" to Degree.UNDERSTOOD))
                rival.snapTo(me.x + 0.6, me.y, me.z + 2.6, 150f, 0f)
                me.lookAt(EntityAnchorArgument.Anchor.EYES, rival.eyePosition.add(0.0, -0.4, 0.0))
                Imitation.fate(rival, null)
            }
            context.waitTicks(6)
            cast(false, Notebook.IMITATION_PREFIX + "tyrant_lightning_strike")
            series("rival", 3, 8, 14, 20, 26, 31, 35, 39)
            context.waitTicks(40)
            on { _, rival -> Library.learn(rival, mapOf("tyrant_water_control" to Degree.SEEN)) }
            for ((mutation, steps) in listOf(
                Mutation.ASKEW to intArrayOf(38, 45, 48, 51, 55), Mutation.INWARD to intArrayOf(45, 49, 52, 55), Mutation.CRUMBLED to intArrayOf(45, 48, 52, 58, 64),
                Mutation.OTHER to intArrayOf(45, 48, 50, 53, 57), Mutation.LATE to intArrayOf(60, 84, 90),
            )) {
                on { me, rival -> AbilityServices.scheduling.stopAll(rival.uuid); fill(me); me.removeAllEffects(); Imitation.fate(rival, mutation) }
                context.waitTicks(3)
                cast(false, Notebook.IMITATION_PREFIX + "tyrant_lightning_strike")
                series("rival-" + mutation.name.lowercase(), *steps)
                context.waitTicks(30)
            }
            on { me, _ -> me.removeAllEffects(); me.clearFire(); fill(me) }
            // Into the book.
            on { me, rival ->
                fill(me)
                Library.learn(rival, mapOf("tyrant_lightning_strike" to Degree.MASTERED))
                rival.setItemInHand(InteractionHand.MAIN_HAND, ItemStack(Items.WRITABLE_BOOK))
                rival.snapTo(me.x + 0.6, me.y, me.z + 2.6, 150f, 0f)
                me.lookAt(EntityAnchorArgument.Anchor.EYES, rival.eyePosition.add(0.0, -0.4, 0.0))
            }
            context.waitTicks(4)
            cast(false, Notebook.IMITATION_PREFIX + "tyrant_lightning_strike")
            series("written", 12, 20, 26, 30, 34, 40, 46)
            context.waitTicks(20)

            // The high one looks back.
            on { me, rival ->
                Ascension.forget(rival)
                Library.keep(me, "sun_singing", 0)
                Ascension.bestow(rival, ModPathways.byName("Sun")!!, Sequence(3))
                rival.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY)
                rival.snapTo(me.x, me.y, me.z + 6, 180f, 0f)
                me.lookAt(EntityAnchorArgument.Anchor.EYES, rival.eyePosition)
            }
            context.waitTicks(4)
            cast(false, "sun_singing")
            context.waitTicks(8)
            on { me, _ -> me.removeAllEffects(); me.lookAt(EntityAnchorArgument.Anchor.EYES, me.eyePosition.add(0.0, 0.0, 6.0)) }
            cast(true, "whitetower_analysis")
            // What it threatens with is told by the edges of the screen, and they go with the rest of the HUD.
            hud(true)
            series("danger", 16, 30)
            follow("danger")
            series("danger-paid", 2, 5, 9, 15, 25)
            context.waitTicks(80)

            // The book and the wheel.
            on { me, _ ->
                Library.learn(me, mapOf("tyrant_lightning_strike" to Degree.UNDERSTOOD, "fool_air_bullet" to Degree.UNDERSTOOD, "door_blink" to Degree.MASTERED, "visionary_awe" to Degree.UNDERSTOOD, "error_power_theft" to Degree.UNDERSTOOD))
                Library.set(me, "tyrant_lightning_strike", 50)
            }
            context.waitTicks(5)
            hud(true)
            context.runOnClient<Throwable> { it.gui.setScreen(AbilityBookScreen(AbilityBookScreen.Page.SHELF)) }
            context.waitTicks(6)
            shot("book")
            context.runOnClient<Throwable> { it.gui.setScreen(null) }
            context.waitTicks(4)
            context.input.holdKey(GLFW.GLFW_KEY_R)
            context.waitTicks(12)
            shot("wheel-own")
            context.input.pressKey(GLFW.GLFW_KEY_TAB)
            context.waitTicks(8)
            shot("wheel-library")
            context.input.releaseKey(GLFW.GLFW_KEY_R)
            context.waitTicks(4)
        }
    }
}
