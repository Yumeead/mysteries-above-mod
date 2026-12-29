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
import me.vangoo.mysteries.client.render.FishScales
import me.vangoo.mysteries.client.render.Tides
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.tyrant.Soaked
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.minecraft.client.CameraType
import net.minecraft.network.Connection
import net.minecraft.network.protocol.PacketFlow
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.network.CommonListenerCookie
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.MoverType
import net.minecraft.world.entity.monster.zombie.Husk
import net.minecraft.world.level.GameType
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.UUID

/**
 * The Sailor (Tyrant, Seq. 9) as others and as they themselves see it: the ridden swell, on open ground, against a wall, at
 * night; the spin in water; the scales where a blow lands and how they crack; wet bodies; the wake.
 *
 * The one seen from aside is a second player made on the server: it has no client, so [step] moves it as one would.
 * Every frame of a lunge is a lunge of its own, for the server does not wait while a frame is taken.
 */
class TyrantSwellClientGameTest : SailorScenes(Part.SWELL)

/** What a wave leaves behind: wet ground, till it is dry. */
class TyrantTraceClientGameTest : SailorScenes(Part.TRACE)

/** The other half of the same: what is looked at from near by. */
class TyrantScalesClientGameTest : SailorScenes(Part.NEAR)

@Suppress("UnstableApiUsage")
abstract class SailorScenes(private val part: Part) : FabricClientGameTest {

    enum class Part { SWELL, TRACE, NEAR }

    private val near = part == Part.NEAR

    @Volatile private var swims = Vec3.ZERO

    override fun runTest(context: ClientGameTestContext) {
        if (skipped()) return
        // All the scenes of one run live in one game, and a listener outlives its scene: twice moved is twice as fast.
        var over = false
        ServerTickEvents.START_SERVER_TICK.register { server -> if (!over) server.playerList.players.find { it.gameProfile.name == SAILOR }?.let(::step) }
        context.worldBuilder().create().use { world ->
            world.connection.waitForChunksRender()
            val server = world.server
            for (line in listOf("gamerule advance_time false", "gamerule spawn_mobs false", "weather clear", "time set 4000", "difficulty normal", "gamemode spectator @a")) server.runCommand(line)
            val y = server.computeOnServer<Int, Throwable> { srv -> srv.overworld().getHeight(Heightmap.Types.MOTION_BLOCKING, 0, 0) }
            // Open ground, a lane with a wall, and a deep pool.
            server.runCommand("fill -3 ${y - 1} -3 16 ${y - 1} 3 grass_block")
            // Steps down, and one up, for the water to go over.
            server.runCommand("fill -3 $y -14 3 ${y + 1} -8 stone")
            server.runCommand("fill 4 $y -14 6 $y -8 dirt")
            server.runCommand("fill 7 $y 28 8 ${y + 3} 33 stone_bricks")
            // Above the ground: under it the flat world ends.
            server.runCommand("fill -4 $y 58 24 ${y + 5} 68 sand")
            server.runCommand("fill -3 ${y + 1} 59 23 ${y + 5} 67 water")
            context.waitTicks(15)
            context.runOnClient<Throwable> { it.gui.hud.toggle() }

            fun look(x: Double, up: Double, z: Double, yaw: Float, pitch: Float) {
                server.runOnServer<Throwable> { srv -> srv.me().connection.teleport(x, y + up, z, yaw, pitch) }
                context.waitTicks(5)
            }
            fun shot(name: String) {
                val partial = context.computeOnClient<Float, Throwable> { it.deltaTracker.getGameTimeDeltaPartialTick(false) }
                context.takeScreenshot(TestScreenshotOptions.of("sailor-$name").withDeltaTicks(partial))
            }
            fun other(sequence: Int, x: Double, up: Double, z: Double, yaw: Float, pitch: Float = 0f) = server.runOnServer<Throwable> { srv ->
                swims = Vec3.ZERO
                val sailor = srv.playerList.players.find { it.gameProfile.name == SAILOR } ?: sailor(srv)
                Ascension.bestow(sailor, ModPathways.byName("Tyrant")!!, Sequence(sequence))
                sailor.deltaMovement = Vec3.ZERO
                sailor.snapTo(x, y + up, z, yaw, pitch)
                turn(sailor, yaw, pitch)
                sailor.health = sailor.maxHealth
                sailor.isSprinting = false
            }
            fun husks(vararg at: Vec3) {
                server.runOnServer<Throwable> { srv -> srv.overworld().getEntitiesOfClass(Husk::class.java, AABB.ofSize(Vec3.ZERO, 200.0, 200.0, 200.0).move(0.0, y.toDouble(), 0.0)).forEach { it.discard() } }
                for (p in at) server.runCommand("summon husk ${p.x} ${y + p.y} ${p.z} {Silent:1b,Rotation:[90f,0f],Attributes:[{id:\"minecraft:movement_speed\",base:0.0d}]}")
            }
            /** Nothing of the last frame is left for the next. */
            fun clean() = context.runOnClient<Throwable> { Tides.clear(); FishScales.clear() }
            /** One lunge for every frame, each from the same place. */
            fun lunge(name: String, ages: List<Int>, own: Boolean = false, set: () -> Unit) {
                for (age in ages) {
                    set()
                    context.waitTicks(4)
                    server.runOnServer<Throwable> { srv -> cast(if (own) srv.me() else srv.playerList.players.first { it.gameProfile.name == SAILOR }) }
                    context.waitTicks(age)
                    shot("$name-%03d".format(age))
                    context.waitTicks((38 - age).coerceAtLeast(2))
                    clean()
                }
            }

            if (part == Part.SWELL) {
                look(4.0, 1.6, 9.0, 180f, 10f)
                lunge("wave-side", listOf(3, 7, 11, 15, 19, 23, 27, 31, 36, 42, 52)) { other(9, 0.5, 0.0, 0.5, -90f); husks(Vec3(4.5, 0.0, 0.2), Vec3(5.5, 0.0, 1.0)) }
                // Tick by tick, near by: whether the water itself lives while it carries.
                look(4.2, 0.4, 5.4, 176f, 8f)
                lunge("motion", (16..23).toList()) { other(9, 0.5, 0.0, 0.5, -90f); husks() }
                look(13.5, 0.4, 2.0, 98f, 2f)
                lunge("wave-front", listOf(12, 20, 28)) { other(9, 0.5, 0.0, 0.5, -90f); husks() }
                look(-3.5, 1.2, 3.0, -115f, 8f)
                lunge("wave-back", listOf(9, 16)) { other(9, 0.5, 0.0, 0.5, -90f) }
                look(2.5, 1.8, 37.0, -155f, 10f)
                lunge("wall", listOf(16, 20, 23, 26, 31, 42)) { other(9, 0.5, 0.0, 30.5, -90f); husks(Vec3(3.5, 0.0, 30.5)) }
                server.runCommand("time set 18000")
                look(4.0, 1.6, 9.0, 180f, 10f)
                lunge("night", listOf(20)) { other(9, 0.5, 0.0, 0.5, -90f); husks(Vec3(4.5, 0.0, 0.2)) }
                server.runCommand("time set 4000")
                husks()

                // One more in the air after the first (Seq. 6).
                look(6.0, 2.0, 10.0, 180f, 6f)
                for (age in listOf(3, 6, 9)) {
                    other(6, 0.5, 0.0, 0.5, -90f)
                    context.waitTicks(6)
                    server.runOnServer<Throwable> { srv -> cast(srv.other()) }
                    context.waitTicks(20)
                    server.runOnServer<Throwable> { srv -> srv.other().let { turn(it, -90f, -30f); cast(it) } }
                    context.waitTicks(age)
                    shot("leap-%03d".format(age))
                    context.waitTicks(30)
                    clean()
                }

                // Water: from aside, under it.
                look(7.0, 3.6, 66.0, 180f, 4f)
                lunge("spin", listOf(2, 5, 8, 11, 15, 20, 26)) { other(9, 1.5, 2.5, 61.5, -90f) }
                look(8.0, 9.2, 66.5, 180f, 42f)
                other(9, 0.5, 4.8, 62.5, -90f)
                server.runOnServer<Throwable> { srv -> srv.other().isSprinting = true; swims = Vec3(0.3, 0.0, 0.0) }
                for (age in listOf(16, 28)) { context.waitTicks(12); shot("wake-$age") }
                // Dark water, and the eyes of a Seafarer in it.
                server.runCommand("time set 18000")
                look(5.4, 1.5, 62.5, 90f, 4f)
                other(7, 3.0, 1.5, 62.5, -90f)
                context.waitTicks(25)
                shot("eyes")
                server.runCommand("time set 4000")
            }
            if (part == Part.TRACE) {
                // What it leaves behind, till it is dry: on the level, against the wall, down the steps.
                look(4.5, 4.2, 6.5, 180f, 38f)
                lunge("trace", listOf(44, 74, 134, 184)) { other(9, 0.5, 0.0, 0.5, -90f); husks() }
                look(6.0, 0.6, 3.5, 160f, 22f)
                lunge("trace-near", listOf(32, 60, 100)) { other(9, 0.5, 0.0, 0.5, -90f) }
                look(1.5, 2.6, 35.5, -150f, 20f)
                lunge("trace-wall", listOf(36, 62, 120)) { other(9, 0.5, 0.0, 30.5, -90f) }
                look(6.5, 4.0, -4.5, 155f, 34f)
                server.runOnServer<Throwable> { it.me().connection.teleport(8.5, y + 0.4, -7.5, 140f, 8f) }
                lunge("trace-face", listOf(40, 74)) { other(9, -1.5, 2.0, -10.5, -90f) }
                look(6.5, 4.0, -4.5, 155f, 34f)
                lunge("trace-steps", listOf(22, 44, 74, 120)) { other(9, -1.5, 2.0, -10.5, -90f) }
                context.runOnClient<Throwable> { it.gui.hud.toggle() }
                over = true
                return@use
            }
            if (near) {
                // Scales, near by.
                fun blow(share: Float) = server.runOnServer<Throwable> { srv ->
                    val sailor = srv.other()
                    sailor.invulnerableTime = 0
                    val husk = srv.overworld().getEntitiesOfClass(Husk::class.java, AABB.ofSize(sailor.position(), 8.0, 4.0, 8.0)).first()
                    husk.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, sailor.position().add(0.0, 1.1, 0.0))
                    sailor.hurtServer(srv.overworld(), srv.overworld().damageSources().mobAttack(husk), sailor.maxHealth * share)
                    sailor.deltaMovement = Vec3.ZERO
                }
                look(2.7, -0.1, 1.5, 114f, 4f)
                for (age in listOf(1, 3, 5, 8, 11, 14)) {
                    other(9, 0.5, 0.0, 0.5, -90f); husks(Vec3(2.0, 0.0, -0.6)); server.runCommand("data merge entity @e[type=husk,limit=1] {NoAI:1b}")
                    clean()
                    context.waitTicks(8)
                    blow(0.1f)
                    context.waitTicks(age)
                    shot("scales-%03d".format(age))
                }
                for (age in listOf(1, 3, 5, 8, 14, 30, 55)) {
                    other(5, 0.5, 0.0, 0.5, -90f)
                    server.runOnServer<Throwable> { srv -> AbilityServices.cooldowns.forget(srv.other().uuid) }
                    clean()
                    context.waitTicks(4)
                    blow(0.6f)
                    context.waitTicks(age)
                    shot("crack-%03d".format(age))
                }

                // The left one is dry.
                other(9, 0.5, 0.0, 2.0, -90f)
                husks(Vec3(0.5, 0.0, -1.0), Vec3(0.5, 0.0, 0.5))
                look(4.0, 0.2, 0.7, 90f, 4f)
                server.runOnServer<Throwable> { srv -> srv.overworld().getEntitiesOfClass(LivingEntity::class.java, AABB(-1.0, y - 1.0, 0.1, 2.0, y + 3.0, 3.0)).forEach { Soaked.soak(it) } }
                for (age in listOf(2, 10, 24)) { context.waitTicks(if (age == 2) 2 else 10); shot("wet-%03d".format(age)) }
            }
            // Through one's own eyes and over one's own shoulder.
            husks()
            context.runOnClient<Throwable> { it.gui.hud.toggle() }
            server.runOnServer<Throwable> { srv -> srv.other().snapTo(0.5, y + 0.0, -20.0); swims = Vec3.ZERO }
            server.runCommand("gamemode survival @a")
            server.runCommand("mysteries become Tyrant 9 @a[name=!$SAILOR]")
            val mine = { look(0.5, 0.0, 0.5, -90f, 4f) }
            if (!near) lunge("own", listOf(6, 12, 18, 24, 34), own = true, set = mine)
            if (near) for (age in listOf(1, 4, 8)) {
                mine()
                clean()
                context.waitTicks(4)
                server.runOnServer<Throwable> { srv -> srv.me().let { it.invulnerableTime = 0; it.hurtServer(srv.overworld(), srv.overworld().damageSources().generic(), 2f) } }
                context.waitTicks(age)
                shot("own-scales-%03d".format(age))
            }
            if (!near) {
                context.runOnClient<Throwable> { it.options.cameraType = CameraType.THIRD_PERSON_BACK }
                lunge("own-back", listOf(9, 16, 23), own = true, set = mine)
                // The rider stays on the back of the wave, and is not thrown over it and drowned in it by turns.
                mine()
                context.waitTicks(4)
                server.runOnServer<Throwable> { srv -> cast(srv.me()) }
                val heights = (1..30).map { context.waitTicks(1); context.computeOnClient<Double, Throwable> { it.player!!.y - y } }
                println("own ride: " + heights.joinToString(" ") { "%.2f".format(java.util.Locale.ROOT, it) })
                val ridden = heights.subList(15, 26)
                check(ridden.max() - ridden.min() < 0.45) { "the rider is tossed: $ridden" }
                clean()
                context.runOnClient<Throwable> { it.options.cameraType = CameraType.FIRST_PERSON }
                lunge("own-spin", listOf(5, 10), own = true) { look(1.5, 2.5, 62.5, -90f, 0f) }
            }
            over = true
        }
    }

    private fun MinecraftServer.me(): ServerPlayer = playerList.players.first { it.gameProfile.name != SAILOR }
    private fun MinecraftServer.other(): ServerPlayer = playerList.players.first { it.gameProfile.name == SAILOR }

    private fun turn(sailor: ServerPlayer, yaw: Float, pitch: Float) {
        sailor.yRot = yaw; sailor.yRotO = yaw; sailor.yHeadRot = yaw; sailor.yHeadRotO = yaw; sailor.yBodyRot = yaw
        sailor.xRot = pitch; sailor.xRotO = pitch
    }

    /** What the sailor's own client would do each tick with the speed it is given. */
    private fun step(sailor: ServerPlayer) {
        sailor.doTick()
        if (swims != Vec3.ZERO) return sailor.move(MoverType.SELF, swims)
        sailor.move(MoverType.SELF, sailor.deltaMovement)
        val drag = if (sailor.isInWater) 0.8 else if (sailor.onGround()) 0.55 else 0.91
        sailor.deltaMovement = sailor.deltaMovement.multiply(drag, if (sailor.isInWater) 0.8 else 0.98, drag).add(0.0, if (sailor.isInWater) 0.0 else -0.08, 0.0)
    }

    private fun sailor(server: MinecraftServer): ServerPlayer {
        val cookie = CommonListenerCookie.createInitial(GameProfile(UUID.nameUUIDFromBytes(SAILOR.toByteArray()), SAILOR), false)
        val player = ServerPlayer(server, server.overworld(), cookie.gameProfile(), cookie.clientInformation())
        val connection = Connection(PacketFlow.SERVERBOUND)
        EmbeddedChannel(connection)
        server.playerList.placeNewPlayer(connection, player, cookie)
        player.connection.handleAcceptPlayerLoad(ServerboundPlayerLoadedPacket())
        player.setGameMode(GameType.SURVIVAL)
        return player
    }

    private fun cast(caster: ServerPlayer) {
        val beyonder = AbilityServices.beyonders.of(caster.uuid) ?: error("Гравець не Потойбічний")
        beyonder.setSpirituality(Spirituality.full(beyonder.maxSpirituality))
        AbilityServices.cooldowns.forget(caster.uuid)
        val report = AbilityRequests.cast(caster, AbilityIdentity.of("tyrant_sea_lunge"))
        check(report is CastReport.Performed && report.outcome is AbilityOutcome.Done) { "Ривок не вдався: $report" }
    }

    private companion object {
        const val SAILOR = "Alger"
    }
}
