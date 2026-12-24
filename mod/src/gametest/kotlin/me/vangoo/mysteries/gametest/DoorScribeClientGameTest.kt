package me.vangoo.mysteries.gametest

import com.mojang.authlib.GameProfile
import io.netty.channel.embedded.EmbeddedChannel
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.BeyonderStatus
import me.vangoo.mysteries.client.beyonder.ClientAbilityState
import me.vangoo.mysteries.client.render.WheelLayout
import me.vangoo.mysteries.client.render.WorldEffects
import me.vangoo.mysteries.net.payload.WorldEffectPayload
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Page
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Pattern
import me.vangoo.mysteries.pathways.door.abilities.Record
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions
import net.minecraft.client.CameraType
import net.minecraft.core.BlockPos
import net.minecraft.network.Connection
import net.minecraft.network.protocol.PacketFlow
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.network.CommonListenerCookie
import net.minecraft.world.entity.PositionMoveRotation
import net.minecraft.world.phys.Vec3
import org.lwjgl.glfw.GLFW
import java.util.UUID
import kotlin.math.asin
import kotlin.math.atan2

/**
 * Phase 4 of the Door plan: the Scribe by their own eyes, and by others'. The figures are handed to the client directly, so
 * that each frame is at a known age; the wheel gets a real notebook from the server.
 *
 * Frames: `mod/build/run/clientGameTest/screenshots/door-scribe-*`.
 */
@Suppress("UnstableApiUsage")
abstract class DoorScribe(private val part: Char) : FabricClientGameTest {

    private val people = listOf("Klein", "Audrey", "Derrick", "Alger", "Emlyn")
    private fun idOf(name: String): UUID = UUID.nameUUIDFromBytes("door-scribe-$name".toByteArray())

    override fun runTest(context: ClientGameTestContext) {
        if (skipped()) return
        context.worldBuilder().create().use { world ->
            world.connection.waitForChunksRender()
            val server = world.server
            server.runCommand("gamerule doDaylightCycle false")
            server.runCommand("gamerule doMobSpawning false")
            server.runCommand("weather clear")
            server.runCommand("gamemode creative @a")
            server.runCommand("time set 4000")
            server.runCommand("mysteries become Door 6 @a")
            val o = server.computeOnServer<BlockPos, Throwable> { srv -> srv.playerList.players.first().blockPosition() }
            val stage = Stage(context, server, o)
            if (part != 'w') {
                server.on { srv, _ -> people.forEachIndexed { i, name -> join(srv, name, Vec3(o.x + 40.5 + i, o.y.toDouble(), o.z + 0.5)) } }
                val hidden = context.computeOnClient<Boolean, Throwable> { it.gui.hud.isHidden().also { was -> if (!was) it.gui.hud.toggle() } }
                context.waitTicks(20)
                if (part == 'p') stage.write() else stage.use()
                context.runOnClient<Throwable> { it.options.setCameraType(CameraType.FIRST_PERSON) }
                if (!hidden) context.runOnClient<Throwable> { it.gui.hud.toggle() }
            } else stage.wheel()
        }
    }

    private inner class Stage(val context: ClientGameTestContext, val server: TestServerContext, val o: BlockPos) {

        fun at(x: Double, y: Double, z: Double) = Vec3(o.x + x, o.y + y, o.z + z)

        fun stand(x: Double, z: Double, yaw: Float, pitch: Float, settle: Int = 10) {
            server.on { _, me -> me.connection.teleport(PositionMoveRotation(at(x, 0.0, z), Vec3.ZERO, yaw, pitch), emptySet()) }
            context.waitTicks(settle)
        }

        fun put(name: String, x: Double, z: Double, yaw: Float) = server.on { srv, _ ->
            val it = srv.playerList.getPlayer(idOf(name))!!
            val spot = at(x, 0.0, z)
            it.snapTo(spot.x, spot.y, spot.z, yaw, 0f)
            it.setYHeadRot(yaw)
            it.yHeadRotO = yaw
            it.setYBodyRot(yaw)
        }

        fun look(target: Vec3) = context.runOnClient<Throwable> {
            val me = it.player!!
            val way = target.subtract(me.eyePosition).normalize()
            me.yRot = Math.toDegrees(atan2(-way.x, way.z)).toFloat()
            me.xRot = Math.toDegrees(-asin(way.y)).toFloat()
        }

        /** Straight to this client's own renderer. */
        fun show(vararg payloads: WorldEffectPayload) = context.runOnClient<Throwable> { payloads.forEach(WorldEffects::accept) }

        fun entity(name: String): Int = context.computeOnClient<Int, Throwable> { it.level!!.getPlayerByUUID(idOf(name))!!.id }
        fun me(): Int = context.computeOnClient<Int, Throwable> { it.player!!.id }

        fun frame(name: String) {
            context.runOnClient<Throwable> { WorldEffects.held = true }
            val partial = context.computeOnClient<Float, Throwable> { it.deltaTracker.getGameTimeDeltaPartialTick(false) }
            context.takeScreenshot(TestScreenshotOptions.of("door-scribe-$name").withDeltaTicks(partial))
            context.runOnClient<Throwable> { WorldEffects.held = false }
        }

        fun series(name: String, vararg ages: Int) {
            var age = 0
            for (next in ages) {
                if (next > age) context.waitTicks(next - age)
                age = next
                frame("$name-%03d".format(next))
            }
        }

        fun wipe() = context.runOnClient<Throwable> { WorldEffects.clear() }

        // ── Patterns, and writing them down ──────────────────────────────────────

        fun write() {
            stand(0.5, 0.5, 0f, -6f, 20)
            put("Klein", 2.6, 5.5, 180f)
            put("Audrey", 0.4, 7.5, 180f)
            put("Derrick", -2.4, 7.0, 180f)
            put("Alger", 5.5, 8.5, 180f)
            put("Emlyn", -7.5, 27.5, 180f)
            context.waitTicks(10)
            val powers = mapOf(
                "Klein" to ("fool_air_bullet" to 1f), "Audrey" to ("visionary_telepathy" to 1f), "Derrick" to ("sun_fire_of_light" to 0.5f),
                "Alger" to ("tyrant_azure_wave" to 0.1f), "Emlyn" to ("sun_holy_wave" to 1f),
            )
            fun patterns() = powers.entries.forEachIndexed { i, (name, power) -> show(Pattern(i, entity(name), power.first, power.second)) }
            patterns()
            series("patterns", 1, 3, 5, 8, 20, 34, 50, 53, 56, 58)
            context.waitTicks(5)
            server.runCommand("time set midnight")
            context.waitTicks(25)
            patterns()
            series("patterns-night", 4, 20)
            wipe()
            server.runCommand("time set 4000")

            for (name in people - "Klein" - "Emlyn") put(name, 60.5, 0.5, 0f)
            put("Klein", 0.5, 7.0, 180f)
            put("Emlyn", -30.5, 27.5, 180f)
            context.waitTicks(10)
            val klein = entity("Klein")
            fun aim() = context.computeOnClient<Vec3, Throwable> { mc -> mc.level!!.getEntity(klein)!!.let { Pattern.spot(it.position(), it.bbHeight.toDouble(), mc.player!!.eyePosition) } }.let(::look)
            fun seen(power: String, kind: Page.Kind, name: String, vararg ages: Int) {
                show(Pattern(9, klein, power, 1f))
                aim()
                context.waitTicks(14)
                frame("$name-000")
                show(Page(kind, me(), power, 9))
                series(name, *ages)
                wipe()
            }
            seen("fool_air_bullet", Page.Kind.WRITE, "write", 1, 3, 5, 7, 9, 12, 15, 19, 23, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 38, 40, 41, 42, 43, 44, 45)
            seen("sun_fire_of_light", Page.Kind.SMUDGE, "smudge", 5, 9, 12, 16, 20, 23, 26, 30, 34)

            // The same, by a bystander: from the side, and from in front.
            context.runOnClient<Throwable> { it.player!!.xRot = 8f; it.player!!.yRot = 0f }
            put("Klein", 0.5, 3.4, 215f)
            context.waitTicks(10)
            show(Page(Page.Kind.WRITE, klein, "door_blink"))
            series("write-seen", 3, 6, 10, 16, 22, 28, 30, 32, 34, 37, 40, 42, 43, 44, 45)
            wipe()
        }

        // ── Using a page ─────────────────────────────────────────────────────────

        fun use() {
            stand(0.5, 0.5, 0f, 0f, 20)
            val klein = entity("Klein")
            put("Klein", 0.5, 9.0, 180f)
            context.waitTicks(8)
            show(Page(Page.Kind.CAST, me(), "tyrant_azure_wave"))
            series("use", 1, 2, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 15, 17, 20, 22)
            wipe()
            show(Page(Page.Kind.CAST, me(), "sun_fire_of_light"))
            context.waitTicks(12)
            show(Page(Page.Kind.RETURN, me(), "sun_fire_of_light"))
            series("return", 1, 4, 7, 10, 12)
            wipe()
            put("Klein", 0.5, 3.4, 215f)
            context.runOnClient<Throwable> { it.player!!.xRot = 8f }
            context.waitTicks(10)
            show(Page(Page.Kind.CAST, klein, "door_travellers_door"))
            series("use-seen", 2, 5, 7, 9, 11, 12, 14, 17, 20)
            wipe()
            server.runCommand("time set midnight")
            context.waitTicks(25)
            show(Page(Page.Kind.CAST, klein, "fool_flame_jump"))
            series("use-night", 3, 6, 9, 12, 15)
            wipe()
        }

        // ── The notebook ─────────────────────────────────────────────────────────

        fun wheel() {
            server.on { _, me ->
                val mine = AbilityServices.beyonders.of(me.uuid)!!
                for (power in PAGES) check(mine.grantOffPathway(Record.page(AbilityIdentity.of("door_recorded_$power"))!!)) { power }
                mine.setSpirituality(Spirituality.full(mine.maxSpirituality))
                BeyonderStatus.pushRoster(me)
            }
            context.waitTicks(10)
            context.input.holdKey(GLFW.GLFW_KEY_R)
            context.waitTicks(12)
            frame("wheel-abilities")
            context.input.pressKey(GLFW.GLFW_KEY_TAB)
            context.waitTicks(5)
            frame("wheel-notebook")
            val card = context.computeOnClient<DoubleArray, Throwable> { client ->
                val scale = client.window.guiScale
                val (dx, dy) = WheelLayout.offset(PICKED, PAGES.size)
                doubleArrayOf(client.window.screenWidth / 2.0 + dx * scale, client.window.screenHeight / 2.0 + dy * scale)
            }
            context.input.setCursorPos(card[0] + 2, card[1] + 2)
            context.waitTicks(1)
            context.input.setCursorPos(card[0], card[1])
            context.waitTicks(5)
            frame("wheel-page")
            context.input.releaseKey(GLFW.GLFW_KEY_R)
            context.waitTicks(10)
            val picked = "door_recorded_" + PAGES[PICKED]
            context.runOnClient<Throwable> { check(ClientAbilityState.selected == picked) { "обрано не сторінку: ${ClientAbilityState.selected}" } }
            frame("hud-page")
            // Off the page by the cast key: it burns, and the pen comes back into the hand.
            context.input.holdKey(GLFW.GLFW_KEY_R)
            context.waitTicks(2)
            context.input.releaseKey(GLFW.GLFW_KEY_R)
            context.waitTicks(40)
            context.runOnClient<Throwable> {
                check(ClientAbilityState.entry(picked) == null) { "сторінка не згоріла" }
                check(ClientAbilityState.selected == "door_record") { "після сторінки в руці: ${ClientAbilityState.selected}" }
            }
            context.input.holdKey(GLFW.GLFW_KEY_R)
            context.waitTicks(8)
            context.input.pressKey(GLFW.GLFW_KEY_TAB)
            context.waitTicks(5)
            frame("wheel-after")
            context.input.releaseKey(GLFW.GLFW_KEY_R)
            context.waitTicks(3)
        }
    }

    private fun join(server: MinecraftServer, name: String, spot: Vec3) {
        val level = server.overworld()
        val cookie = CommonListenerCookie.createInitial(GameProfile(idOf(name), name), false)
        val player = ServerPlayer(server, level, cookie.gameProfile(), cookie.clientInformation())
        val connection = Connection(PacketFlow.SERVERBOUND)
        EmbeddedChannel(connection)
        server.playerList.placeNewPlayer(connection, player, cookie)
        player.connection.handleAcceptPlayerLoad(ServerboundPlayerLoadedPacket())
        player.teleportTo(level, spot.x, spot.y, spot.z, emptySet(), 180f, 0f, false)
    }

    private fun TestServerContext.on(block: (MinecraftServer, ServerPlayer) -> Unit) =
        runOnServer<Throwable> { srv -> block(srv, srv.playerList.players.first()) }

    private companion object {
        val PAGES = listOf("tyrant_wrath", "sun_singing", "visionary_telepathy", "fool_air_bullet", "door_blink", "justiciar_whip_of_pain")
        const val PICKED = 0
    }
}

/** Patterns over people, one written down, one blotted. */
class DoorScribeWriteClientGameTest : DoorScribe('p')

/** A page used, by one's own eyes and by a bystander's. */
class DoorScribeUseClientGameTest : DoorScribe('u')

/** The notebook on the wheel, and a page spent off it by the cast key. */
class DoorScribeWheelClientGameTest : DoorScribe('w')
