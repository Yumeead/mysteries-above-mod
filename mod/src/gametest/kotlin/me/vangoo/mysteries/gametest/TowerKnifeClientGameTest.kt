package me.vangoo.mysteries.gametest

import com.mojang.authlib.GameProfile
import io.netty.channel.embedded.EmbeddedChannel
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.client.render.Tracing
import me.vangoo.mysteries.client.screen.AbilityBookScreen
import me.vangoo.mysteries.creature.Creatures
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.whitetower.Library
import me.vangoo.mysteries.pathways.whitetower.Library.Degree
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
import net.minecraft.world.level.GameType
import net.minecraft.world.phys.Vec3
import java.util.UUID

/** A dead Beyonder under a Polymath's knife, and the power out of it put into a body of one's own. */
@Suppress("UnstableApiUsage")
class TowerKnifeClientGameTest : FabricClientGameTest {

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
            fun shot(name: String) = context.takeScreenshot("tower-knife-$name")
            fun series(name: String, vararg steps: Int) { var now = 0; for (at in steps) { context.waitTicks(at - now); now = at; shot("$name-%03d".format(at)) } }
            fun camera(type: CameraType) = context.runOnClient<Throwable> { it.options.cameraType = type }
            fun <T> me(act: (ServerPlayer) -> T): T = server.computeOnServer<T, Throwable> { srv -> act(srv.playerList.players.first()) }
            fun look(at: Vec3) = me { it.lookAt(EntityAnchorArgument.Anchor.EYES, at) }
            val rivals = mutableListOf<UUID>()
            /** Somebody of [pathway], who dies where they stand. */
            fun dead(pathway: String, sequence: Int, away: Double, yaw: Float): Vec3 {
                val id = UUID.randomUUID()
                val at = server.computeOnServer<Vec3, Throwable> { srv ->
                    val near = srv.playerList.players.first()
                    val cookie = CommonListenerCookie.createInitial(GameProfile(id, "Rival"), false)
                    val player = ServerPlayer(srv, near.level(), cookie.gameProfile(), cookie.clientInformation())
                    val connection = Connection(PacketFlow.SERVERBOUND)
                    EmbeddedChannel(connection)
                    srv.playerList.placeNewPlayer(connection, player, cookie)
                    player.connection.handleAcceptPlayerLoad(ServerboundPlayerLoadedPacket())
                    player.setGameMode(GameType.SURVIVAL)
                    player.snapTo(near.x, near.y, near.z + away, yaw, 0f)
                    player.yBodyRot = yaw; player.yHeadRot = yaw
                    Ascension.bestow(player, ModPathways.byName(pathway)!!, Sequence(sequence))
                    player.position()
                }
                context.waitTicks(4)
                server.runOnServer<Throwable> { srv -> srv.playerList.getPlayer(id)!!.let { it.hurtServer(it.level(), it.damageSources().genericKill(), 1e6f) } }
                rivals += id
                return at
            }
            fun dissect(name: String) {
                println("TOWER KNIFE " + me { me ->
                    AbilityServices.beyonders.of(me.uuid)!!.let { it.setSpirituality(Spirituality.full(it.maxSpirituality)) }
                    AbilityServices.cooldowns.forget(me.uuid)
                    AbilityRequests.cast(me, AbilityIdentity.of("whitetower_analysis"))
                })
                series("$name-cut", 4, 8, 12, 16, 21)
                var shots = 0
                var ticks = 0
                while (true) {
                    val at = context.computeOnClient<Vec3?, Throwable> { Tracing.head() } ?: break
                    if (ticks % 4 == 0) look(at)
                    context.waitTicks(1)
                    val passed = context.computeOnClient<Int, Throwable> { Tracing.passed }
                    if (passed > shots) { shots = passed; shot("$name-knot-$passed") }
                    check(++ticks < 200) { "Течія в тілі не йде за поглядом: вузлів $passed" }
                }
            }

            me { Ascension.bestow(it, ModPathways.byName("WhiteTower")!!, Sequence(6)) }
            hud(false)
            context.waitTicks(10)
            // A heart, a little aside so that the whole of the body is seen.
            val storm = dead("Tyrant", 5, 2.2, 0f)
            look(storm)
            series("falls", 6, 14, 19)
            // Nobody ticks a player without a client: a body of vanilla's is gone by now.
            server.runOnServer<Throwable> { srv -> rivals.mapNotNull(srv.playerList::getPlayer).forEach(srv.playerList::remove) }
            series("cast", 3, 9, 15, 22, 40)
            look(storm.add(0.8, 0.2, 0.0))
            dissect("heart")
            series("heart-out", 3, 8, 14, 24)
            check(me { Library.worn(it) }.isNotEmpty()) { "Нічого не вживлено" }
            // A wild one, whose power is in the eyes; it falls and is gone by itself.
            val seer = server.computeOnServer<Vec3, Throwable> { srv ->
                val near = srv.playerList.players.first()
                fun roll() = Creatures.spawn(near.level(), Creatures.creatureKey(modId("wild_beyonder")), near.position().add(0.0, 0.0, 2.2))!!
                var wild = roll()
                var tries = 0
                while (wild.getAttached(Creatures.PERSONA)!!.let { it.pathway != "Visionary" } && tries++ < 600) { wild.discard(); wild = roll() }
                wild.isNoAi = true
                wild.snapTo(near.x - 1.5, near.y, near.z + 2.2, 0f, 0f)
                wild.yBodyRot = 0f; wild.yHeadRot = 0f
                wild.position().also { wild.addTag("knife") }
            }
            look(seer.add(0.8, 0.2, 0.0))
            context.waitTicks(4)
            server.runCommand("kill @e[tag=knife]")
            series("wild", 8, 18, 24, 32, 44)
            dissect("wild")
            series("wild-out", 3, 14)
            hud(true)
            look(me { it.eyePosition.add(0.0, 0.0, 5.0) })
            series("sets-own", 20, 34, 50, 70)
            hud(false)
            // The same from outside: put in, slipping, taken out.
            camera(CameraType.THIRD_PERSON_FRONT)
            me { Library.set(it, "tyrant_illusory_scales", 30) }
            series("sets", 12, 24, 40, 60, 90)
            me { Imitation.slip(it) }
            series("slips", 8, 14, 20, 26, 32, 38, 44, 50)
            context.waitTicks(150)
            series("wakes", 6, 12, 18, 24, 30, 36, 42, 48)
            me { Library.set(it, "visionary_sharp_vision", 60) }
            series("eyes", 24, 44, 70)
            context.waitTicks(40)
            me { Library.hold(it, "visionary_sharp_vision") }
            series("leaves", 8, 16, 24, 32, 40)
            me { Library.hold(it, "visionary_sharp_vision") }
            camera(CameraType.FIRST_PERSON)
            context.runOnClient<Throwable> { it.gui.setScreen(AbilityBookScreen(AbilityBookScreen.Page.SHELF)) }
            context.waitTicks(20)
            shot("shelf")
            // Those mastered stand below, and the bookcase makes room.
            me { player -> listOf("tyrant_illusory_scales", "fool_agility").forEach { Library.set(player, it, 100) } }
            context.waitTicks(10)
            shot("shelf-settled")
            me { player -> ModPathways.all.flatMap { path -> (0..9).flatMap(path::abilitiesFor) }.map { it.identity.id }.distinct().filter(Imitation::wearable).forEach { if (it != "visionary_sharp_vision") Library.set(player, it, 100) } }
            context.waitTicks(10)
            shot("shelf-all")
            context.runOnClient<Throwable> { it.gui.setScreen(null) }
            check(me { Library.of(it).count { (id, degree) -> degree >= Degree.UNDERSTOOD && Imitation.wearable(id) } } >= 3) { "Сил у Бібліотеці замало" }
        }
    }
}
