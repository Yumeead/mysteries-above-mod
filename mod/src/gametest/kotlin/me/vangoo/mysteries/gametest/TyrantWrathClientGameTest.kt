package me.vangoo.mysteries.gametest

import com.mojang.authlib.GameProfile
import io.netty.channel.embedded.EmbeddedChannel
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.CastReport
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.client.render.Rages
import me.vangoo.mysteries.client.render.Tides
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.tyrant.Anger
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.minecraft.network.Connection
import net.minecraft.network.protocol.PacketFlow
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.network.CommonListenerCookie
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.MoverType
import net.minecraft.world.entity.monster.zombie.Husk
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.GameType
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.UUID

/** Anger on a body (Tyrant, Seq. 8): its three stages, how it is let out, the water on the fist. */
class TyrantWrathClientGameTest : WrathScenes(blows = false)

/** The Raging Blow, tick by tick, from aside, from before and through one's own eyes. */
class TyrantBlowClientGameTest : WrathScenes(blows = true)

/** The water in one's own hand: how it gathers, runs and goes with the arm. */
class TyrantFistClientGameTest : WrathScenes(blows = false, hand = true)

@Suppress("UnstableApiUsage")
abstract class WrathScenes(private val blows: Boolean, private val hand: Boolean = false) : FabricClientGameTest {

    override fun runTest(context: ClientGameTestContext) {
        if (skipped()) return
        var over = false
        ServerTickEvents.START_SERVER_TICK.register { server -> if (!over) server.playerList.players.find { it.gameProfile.name == RAGING }?.let(::step) }
        context.worldBuilder().create().use { world ->
            world.connection.waitForChunksRender()
            val server = world.server
            for (line in listOf("gamerule advance_time false", "gamerule spawn_mobs false", "weather clear", "time set 4000", "difficulty normal", "gamemode spectator @a")) server.runCommand(line)
            val y = server.computeOnServer<Int, Throwable> { srv -> srv.overworld().getHeight(Heightmap.Types.MOTION_BLOCKING, 0, 0) }
            // A wall for the blow to break on.
            server.runCommand("fill 3 $y 28 3 ${y + 3} 33 stone_bricks")
            // Somebody to be angry with, out of sight.
            server.runCommand("summon husk 0.5 $y -30.5 {Silent:1b,NoAI:1b,Tags:[\"foe\"]}")
            context.runOnClient<Throwable> { it.gui.hud.toggle() }

            fun look(x: Double, up: Double, z: Double, yaw: Float, pitch: Float) {
                server.runOnServer<Throwable> { srv -> srv.me().connection.teleport(x, y + up, z, yaw, pitch) }
                context.waitTicks(5)
            }
            fun shot(name: String) {
                val partial = context.computeOnClient<Float, Throwable> { it.deltaTracker.getGameTimeDeltaPartialTick(false) }
                context.takeScreenshot(TestScreenshotOptions.of("wrath-$name").withDeltaTicks(partial))
            }
            fun clean() = context.runOnClient<Throwable> { Tides.clear(); Rages.clear() }
            /** At a place, with so much anger in them and none of the last. */
            fun angry(player: (MinecraftServer) -> ServerPlayer, wounds: Float, sword: Boolean = false, place: (ServerPlayer) -> Unit = {}) {
                server.runOnServer<Throwable> { srv -> AbilityServices.scheduling.sessionOf(player(srv).uuid, WRATH)?.stop(); Ascension.forget(player(srv)) }
                context.waitTicks(3)
                server.runOnServer<Throwable> { srv ->
                    val body = player(srv)
                    Ascension.bestow(body, ModPathways.byName("Tyrant")!!, Sequence(8))
                    AbilityServices.cooldowns.forget(body.uuid)
                    body.setItemInHand(InteractionHand.MAIN_HAND, if (sword) ItemStack(Items.IRON_SWORD) else ItemStack.EMPTY)
                    body.deltaMovement = Vec3.ZERO
                    place(body)
                }
                context.waitTicks(2)
                server.runOnServer<Throwable> { srv ->
                    val foe = srv.overworld().getEntitiesOfClass(Husk::class.java, AABB.ofSize(Vec3(0.5, y.toDouble(), -30.5), 4.0, 4.0, 4.0)).first()
                    var left = wounds
                    while (left > 0) { foe.health = foe.maxHealth; foe.invulnerableTime = 0; foe.hurtServer(srv.overworld(), srv.overworld().damageSources().playerAttack(player(srv)), minOf(left, 12f)); left -= 11.5f }
                }
            }
            fun other(wounds: Float, sword: Boolean = false, x: Double = 0.5, z: Double = 0.5, yaw: Float = -90f) = angry({ it.other() }, wounds, sword) { it.snapTo(x, y.toDouble(), z, yaw, 0f); turn(it, yaw, 0f) }
            fun husks(vararg at: Vec3) {
                server.runOnServer<Throwable> { srv -> srv.overworld().getEntitiesOfClass(Husk::class.java, AABB.ofSize(Vec3(0.5, y.toDouble(), 16.0), 60.0, 20.0, 60.0)).forEach { it.discard() } }
                for (p in at) server.runCommand("summon husk ${p.x} ${y + p.y} ${p.z} {Silent:1b,Rotation:[90f,0f],Attributes:[{id:\"minecraft:movement_speed\",base:0.0d}]}")
            }
            server.runOnServer<Throwable> { srv -> raging(srv).snapTo(0.5, y.toDouble(), 0.5, -90f, 0f) }

            if (hand) Unit else if (!blows) {
                look(2.9, 0.0, 2.3, 126f, 14f)
                for ((name, wounds, ages) in listOf(Triple("one", 17f, listOf(24, 31)), Triple("two", 36f, listOf(48, 62, 70)), Triple("three", 70f, listOf(52, 55, 58, 66)))) {
                    clean()
                    other(wounds)
                    var now = 0
                    for (age in ages) { context.waitTicks(age - now); now = age + 2; shot("stage-$name-%03d".format(age)) }
                }
                server.runCommand("time set 18000")
                context.waitTicks(12)
                shot("stage-three-night")
                server.runCommand("time set 4000")
                look(3.6, 0.6, 2.7, 124f, 12f)
                for (age in listOf(2, 5, 7, 9, 12, 17, 26)) {
                    clean()
                    other(70f)
                    context.waitTicks(50)
                    server.runOnServer<Throwable> { srv -> cast(srv.other()) }
                    context.waitTicks(age)
                    shot("release-%03d".format(age))
                }
                // The water on the fist, bare and with a sword in it.
                look(2.0, 0.1, 1.9, 135f, 10f)
                for (sword in listOf(false, true)) {
                    clean()
                    other(70f, sword)
                    context.waitTicks(20)
                    server.runOnServer<Throwable> { srv -> cast(srv.other()) }
                    for (age in listOf(6, 24)) { context.waitTicks(age); shot("fist-${if (sword) "sword" else "bare"}-%03d".format(age)) }
                }
            } else {
                fun blow(name: String, ages: List<Int>, set: () -> Unit) {
                    for (age in ages) {
                        clean()
                        set()
                        context.waitTicks(4)
                        server.runOnServer<Throwable> { srv -> cast(srv.other()) }
                        context.waitTicks(16)
                        server.runOnServer<Throwable> { srv -> srv.other().swing(InteractionHand.MAIN_HAND, true); Anger.swing(srv.other()) }
                        context.waitTicks(age)
                        shot("$name-%03d".format(age))
                    }
                }
                look(2.8, 0.6, 5.6, 178f, 12f)
                blow("blow-side", listOf(1, 2, 3, 4, 5, 6, 7, 8, 10, 13, 17, 26)) { other(70f); husks(Vec3(3.3, 0.0, 0.5), Vec3(4.0, 0.0, 1.4)) }
                look(6.8, 0.5, 2.0, 106f, 8f)
                blow("blow-front", listOf(2, 4, 6, 9)) { other(70f); husks() }
                look(-2.2, 0.9, 1.6, -108f, 14f)
                blow("blow-back", listOf(3, 5, 7)) { other(70f, sword = true); husks(Vec3(3.3, 0.0, 0.5)) }
                look(0.8, 1.2, 35.6, -160f, 14f)
                blow("blow-wall", listOf(3, 5, 8, 14)) { other(70f, z = 30.5); husks(Vec3(2.2, 0.0, 30.5)) }
            }

            // Through one's own eyes.
            husks()
            context.runOnClient<Throwable> { it.gui.hud.toggle() }
            server.runOnServer<Throwable> { srv -> srv.other().snapTo(0.5, y + 0.0, -20.0) }
            server.runCommand("gamemode survival @a")
            val me = { srv: MinecraftServer -> srv.me() }
            fun mine(wounds: Float, sword: Boolean = false, pitch: Float = 4f) { angry(me, wounds, sword); look(0.5, 0.0, 0.5, -90f, pitch) }
            if (!blows && !hand) {
                for ((name, wounds) in listOf("one" to 17f, "two" to 36f, "three" to 70f)) { clean(); mine(wounds); context.waitTicks(48); shot("own-$name") }
                clean(); mine(8f); context.waitTicks(4); shot("own-half")
                clean(); mine(70f); context.waitTicks(48)
                server.runOnServer<Throwable> { srv -> cast(srv.me()) }
                for (age in listOf(4, 24, 110, 200)) { context.waitTicks(if (age == 4) 4 else 40); shot("own-raging-%03d".format(age)) }
                clean(); mine(70f, pitch = 60f); context.waitTicks(48); shot("own-three-down")
            }
            if (hand) for ((name, thing) in listOf("bare" to Items.AIR, "sword" to Items.IRON_SWORD, "axe" to Items.DIAMOND_AXE, "stone" to Items.STONE)) {
                clean()
                mine(70f)
                server.runOnServer<Throwable> { srv -> srv.me().setItemInHand(InteractionHand.MAIN_HAND, ItemStack(thing)) }
                context.waitTicks(20)
                server.runOnServer<Throwable> { srv -> cast(srv.me()) }
                var now = 0
                for (age in listOf(3, 5, 7, 14, 16, 18, 20)) { context.waitTicks(age - now); now = age; shot("hand-$name-%03d".format(age)) }
                context.input.pressMouse(0)
                for (age in 1..3) { context.waitTicks(1); shot("hand-$name-swing-$age") }
            } else for (sword in listOf(false, true)) for (age in if (blows) listOf(1, 2, 3, 4, 6, 9) else listOf(-1)) {
                clean()
                mine(70f, sword)
                if (blows) husks(Vec3(3.6, 0.0, 0.5))
                server.runOnServer<Throwable> { srv -> cast(srv.me()) }
                context.waitTicks(20)
                if (age < 0) { shot("own-fist-${if (sword) "sword" else "bare"}"); continue }
                // The key itself, at nobody within reach: the client has to tell the server of it.
                context.input.pressMouse(0)
                context.waitTicks(age)
                shot("own-blow-${if (sword) "sword" else "bare"}-%03d".format(age))
                context.waitTicks(2)
                check(server.computeOnServer<Boolean, Throwable> { srv -> !Anger.of(srv.me()).charged }) { "the blow did not leave the fist" }
            }
            over = true
        }
    }

    private fun MinecraftServer.me(): ServerPlayer = playerList.players.first { it.gameProfile.name != RAGING }
    private fun MinecraftServer.other(): ServerPlayer = playerList.players.first { it.gameProfile.name == RAGING }

    private fun turn(body: ServerPlayer, yaw: Float, pitch: Float) {
        body.yRot = yaw; body.yRotO = yaw; body.yHeadRot = yaw; body.yHeadRotO = yaw; body.yBodyRot = yaw
        body.xRot = pitch; body.xRotO = pitch
    }

    private fun step(body: ServerPlayer) {
        body.doTick()
        body.move(MoverType.SELF, body.deltaMovement)
        body.deltaMovement = body.deltaMovement.multiply(0.55, 0.98, 0.55).add(0.0, -0.08, 0.0)
    }

    private fun raging(server: MinecraftServer): ServerPlayer {
        val cookie = CommonListenerCookie.createInitial(GameProfile(UUID.nameUUIDFromBytes(RAGING.toByteArray()), RAGING), false)
        val player = ServerPlayer(server, server.overworld(), cookie.gameProfile(), cookie.clientInformation())
        val connection = Connection(PacketFlow.SERVERBOUND)
        EmbeddedChannel(connection)
        server.playerList.placeNewPlayer(connection, player, cookie)
        player.connection.handleAcceptPlayerLoad(ServerboundPlayerLoadedPacket())
        player.setGameMode(GameType.SURVIVAL)
        return player
    }

    private fun cast(caster: ServerPlayer) {
        val beyonder = AbilityServices.beyonders.of(caster.uuid)!!
        beyonder.setSpirituality(Spirituality.full(beyonder.maxSpirituality))
        AbilityServices.cooldowns.forget(caster.uuid)
        val report = AbilityRequests.cast(caster, WRATH)
        check(report is CastReport.Performed && report.outcome is AbilityOutcome.Done) { "wrath: $report" }
    }

    private companion object {
        const val RAGING = "Danitz"
        val WRATH: AbilityIdentity = AbilityIdentity.of("tyrant_wrath")
    }
}
