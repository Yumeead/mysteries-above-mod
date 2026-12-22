package me.vangoo.mysteries.gametest

import com.mojang.authlib.GameProfile
import io.netty.channel.embedded.EmbeddedChannel
import me.vangoo.mysteries.client.render.MindDragon
import me.vangoo.mysteries.client.render.WorldEffects
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Mind
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.network.Connection
import net.minecraft.network.protocol.PacketFlow
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.network.CommonListenerCookie
import net.minecraft.world.entity.PositionMoveRotation
import net.minecraft.world.level.GameType
import net.minecraft.world.phys.Vec3
import java.util.UUID
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * The Mental Dragon of Awe alone (Visionary plan, §6.6): every phase of it behind a server-made caster, as its victim
 * sees it, close, from the side and from behind, by day and by night. The loom is handed to the client directly, and
 * held still for each shot.
 * Run with `-Ponly=minddragon`; frames: `mod/build/run/clientGameTest/screenshots/visionary-dragon-*`.
 */
@Suppress("UnstableApiUsage")
class VisionaryMindDragonClientGameTest : FabricClientGameTest {

    override fun runTest(context: ClientGameTestContext) {
        if (skipped()) return
        context.worldBuilder().create().use { world ->
            world.connection.waitForChunksRender()
            val server = world.server
            server.runCommand("gamerule doDaylightCycle false")
            server.runCommand("weather clear")
            server.runCommand("time set noon")
            server.runCommand("fill ~-30 ~-1 ~-6 ~30 ~-1 ~50 minecraft:grass_block")
            server.runCommand("fill ~-30 ~ ~-6 ~30 ~8 ~50 minecraft:air")
            server.runCommand("tp @a ~0.5 ~ ~0.5 0 -12")
            context.waitTicks(10)
            val casterId = UUID.randomUUID()
            server.runOnServer<Throwable> { srv ->
                val me = srv.playerList.players.first()
                val level = me.level()
                val cookie = CommonListenerCookie.createInitial(GameProfile(casterId, "Caster"), false)
                val caster = ServerPlayer(srv, level, cookie.gameProfile(), cookie.clientInformation())
                val connection = Connection(PacketFlow.SERVERBOUND)
                EmbeddedChannel(connection)
                srv.playerList.placeNewPlayer(connection, caster, cookie)
                caster.connection.handleAcceptPlayerLoad(ServerboundPlayerLoadedPacket())
                caster.setGameMode(GameType.CREATIVE)
                // Facing the camera: the dragon rises behind them, facing the camera too.
                caster.teleportTo(level, me.x, me.y, me.z + 14.0, emptySet(), 180f, 0f, false)
                caster.yBodyRot = 180f
                caster.yHeadRot = 180f
            }
            context.waitTicks(20)

            context.runOnClient<Throwable> { if (!it.gui.hud.isHidden()) it.gui.hud.toggle() }

            /**
             * The camera [reach] blocks off the caster towards [turn] degrees from where the caster's body faces, looking back
             * at a point [aim] blocks over their feet and [past] blocks beyond them.
             */
            fun view(turn: Float, reach: Double, rise: Double, aim: Double, past: Double = 0.0) {
                var yaw = 0f
                context.runOnClient<Throwable> { mc -> yaw = mc.level!!.players().first { it.uuid == casterId }.yBodyRot }
                server.runOnServer<Throwable> { srv ->
                    val caster = srv.playerList.getPlayer(casterId)!!
                    val me = srv.playerList.players.first { it.uuid != casterId }
                    val r = Math.toRadians((yaw + turn).toDouble())
                    val face = Math.toRadians(yaw.toDouble())
                    val at = Vec3(caster.x - sin(r) * reach, caster.y + rise, caster.z + cos(r) * reach)
                    val look = Vec3(caster.x + sin(face) * past, caster.y + aim, caster.z - cos(face) * past).subtract(at.add(0.0, 1.62, 0.0))
                    val toYaw = Math.toDegrees(atan2(-look.x, look.z)).toFloat()
                    val toPitch = -Math.toDegrees(atan2(look.y, look.horizontalDistance())).toFloat()
                    me.abilities.flying = true
                    me.onUpdateAbilities()
                    me.connection.teleport(PositionMoveRotation(at, Vec3.ZERO, toYaw, toPitch), emptySet())
                }
                context.waitTicks(5)
            }

            /** One dragon, shot at each of [ages]; [then] moves the camera once it stands, so it can be seen from aside. */
            fun run(label: String, ages: List<Pair<Int, String>>, then: (() -> Unit)? = null) {
                context.runOnClient<Throwable> { mc ->
                    val caster = mc.level!!.players().first { it.uuid == casterId }.id
                    MindDragon.accept(Mind(Mind.Kind.LOOM, caster, caster, LOOM_TICKS))
                }
                var at = 0
                if (then != null) {
                    context.waitTicks(2)
                    then()
                    at = 7
                }
                for ((age, name) in ages) {
                    context.waitTicks(age - at)
                    at = age
                    context.runOnClient<Throwable> { WorldEffects.held = true }
                    context.takeScreenshot("visionary-dragon-$label-$name")
                    context.runOnClient<Throwable> { WorldEffects.held = false }
                }
                context.runOnClient<Throwable> { MindDragon.clear() }
                context.waitTicks(3)
            }

            // As the one it strikes sees it, eight blocks from the caster.
            view(0f, 8.0, 0.0, 4.5)
            run("front", listOf(
                3 to "01-eyes", 8 to "02-scales", 13 to "03-rising", 20 to "04-reared", 24 to "05-breath", 27 to "06-landed", 32 to "07-roar",
                40 to "08-roar-late", 66 to "09-stare", 94 to "10-going", 103 to "11-eyes-last",
            ))
            // The face, close: the stare from where a victim frozen before it would see it.
            view(20f, 5.0, 0.0, 4.6)
            run("face", listOf(31 to "roar", 66 to "stare"))
            // From aside: on the ground, all four feet.
            view(0f, 8.0, 0.0, 4.5)
            run("side", listOf(14 to "rising", 21 to "reared", 32 to "roar", 66 to "stare")) { view(75f, 19.0, 2.0, 3.5, past = 5.0) }
            view(0f, 8.0, 0.0, 4.5)
            run("back", listOf(66 to "stare")) { view(150f, 26.0, 9.0, 3.5, past = 7.0) }
            server.runCommand("time set midnight")
            view(0f, 10.0, 0.0, 4.5)
            run("night", listOf(4 to "eyes", 12 to "rising", 32 to "roar", 66 to "stare"))
        }
    }

    private companion object {
        const val LOOM_TICKS = 110
    }
}
