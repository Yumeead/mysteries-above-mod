package me.vangoo.mysteries.gametest

import com.mojang.authlib.GameProfile
import io.netty.channel.embedded.EmbeddedChannel
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.Ability
import me.vangoo.mysteries.ability.Disguise
import me.vangoo.mysteries.ability.ToggleablePassiveAbility
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.client.render.Rents
import me.vangoo.mysteries.client.render.WorldEffects
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Ball
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Omen
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Scars
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Star
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Trick
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.fool.Faces
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions
import net.minecraft.client.CameraType
import net.minecraft.core.BlockPos
import net.minecraft.core.GlobalPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.Connection
import net.minecraft.network.protocol.PacketFlow
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.network.CommonListenerCookie
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.PositionMoveRotation
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.Vec3
import java.util.Optional
import java.util.UUID
import kotlin.math.asin
import kotlin.math.atan2

/**
 * Phase 3 of the Door plan: the Astrologer by their own eyes. This client is the Astrologer; the others are bodies the
 * server made.
 *
 * Frames: `mod/build/run/clientGameTest/screenshots/door-astrologer-*`.
 */
@Suppress("UnstableApiUsage")
abstract class DoorAstrologer(private val part: Char) : FabricClientGameTest {

    private val people = listOf("Klein" to "Fool", "Audrey" to "Visionary", "Derrick" to "Sun", "Alger" to null, "Emlyn" to null)
    private fun idOf(name: String): UUID = UUID.nameUUIDFromBytes("door-astrologer-$name".toByteArray())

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
            server.runCommand("mysteries become Door 7 @a")
            val hidden = context.computeOnClient<Boolean, Throwable> { it.gui.hud.isHidden().also { was -> if (!was) it.gui.hud.toggle() } }
            val o = server.computeOnServer<BlockPos, Throwable> { srv -> srv.playerList.players.first().blockPosition() }
            val stage = Stage(context, server, o)
            server.on { srv, me ->
                me.setItemInHand(InteractionHand.MAIN_HAND, ItemStack(Items.AMETHYST_CLUSTER))
                people.forEachIndexed { i, (name, pathway) -> join(srv, name, pathway, Vec3(o.x - 3.5 + i * 2, o.y.toDouble(), o.z + 9.5)) }
            }
            // Faces are taken in once a second.
            context.waitTicks(30)
            when (part) {
                'b' -> stage.star()
                'f' -> stage.faces()
                's' -> stage.scars()
                'w' -> stage.wary()
            }
            context.runOnClient<Throwable> { it.options.setCameraType(CameraType.FIRST_PERSON) }
            if (!hidden) context.runOnClient<Throwable> { it.gui.hud.toggle() }
        }
    }

    private inner class Stage(val context: ClientGameTestContext, val server: TestServerContext, val o: BlockPos) {

        fun at(x: Double, y: Double, z: Double) = Vec3(o.x + x, o.y + y, o.z + z)

        fun stand(x: Double, z: Double, yaw: Float, pitch: Float, settle: Int = 10) {
            server.on { _, me -> me.connection.teleport(PositionMoveRotation(at(x, 0.0, z), Vec3.ZERO, yaw, pitch), emptySet()) }
            context.waitTicks(settle)
        }

        fun put(name: String, x: Double, z: Double, yaw: Float) {
            server.on { srv, _ ->
                val it = srv.playerList.getPlayer(idOf(name))!!
                val spot = at(x, 0.0, z)
                it.snapTo(spot.x, spot.y, spot.z, yaw, 0f)
                it.setYHeadRot(yaw)
                it.yHeadRotO = yaw
                it.setYBodyRot(yaw)
            }
            context.waitTicks(4)
        }

        /** Turns this client's own head, as a hand on a mouse does. */
        fun look(target: Vec3) = context.runOnClient<Throwable> {
            val me = it.player!!
            val way = target.subtract(me.eyePosition).normalize()
            me.yRot = Math.toDegrees(atan2(-way.x, way.z)).toFloat()
            me.xRot = Math.toDegrees(-asin(way.y)).toFloat()
        }

        fun eye(): Vec3 = context.computeOnClient<Vec3, Throwable> { it.player!!.eyePosition }

        /** At star [index] of [count] in the ball that hangs before the eyes, [age] ticks from its beginning. */
        fun lookAtStar(index: Int, count: Int, age: Int) = eye().let { look(Ball.spot(it.add(0.0, -0.12, 1.7), it, index, count, age.toFloat())) }

        fun frame(name: String) {
            context.runOnClient<Throwable> { WorldEffects.held = true }
            val partial = context.computeOnClient<Float, Throwable> { it.deltaTracker.getGameTimeDeltaPartialTick(false) }
            context.takeScreenshot(TestScreenshotOptions.of("door-astrologer-$name").withDeltaTicks(partial))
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

        fun cast(ability: String, mode: String? = null) {
            server.on { _, me -> println("DOOR ASTROLOGER $ability $mode: " + cast(me, ability, mode)) }
            context.waitTicks(1)
        }

        fun omen(kind: Omen.Kind) = server.on { _, me -> ModChannels.WORLD_EFFECT.sendTo(me, Omen(me.id, kind)) }

        fun wipe() = context.runOnClient<Throwable> { WorldEffects.clear() }

        // ── The ball and the star ────────────────────────────────────────────────

        fun star() {
            // Somewhere to be found: a hut with a lamp in it, a pond, a tree.
            server.on { srv, _ ->
                val level = srv.overworld()
                for (x in -3..3) for (z in -3..3) for (y in 0..4) {
                    val rim = x == -3 || x == 3 || z == -3 || z == 3
                    val block = when {
                        y == 4 -> Blocks.SPRUCE_PLANKS
                        rim && y == 1 && (x == 0 || z == 0) -> Blocks.GLASS
                        rim -> if ((x == 3 || x == -3) && (z == 3 || z == -3)) Blocks.OAK_LOG else Blocks.COBBLESTONE
                        else -> Blocks.AIR
                    }
                    level.setBlockAndUpdate(o.offset(40 + x, y, 60 + z), block.defaultBlockState())
                }
                level.setBlockAndUpdate(o.offset(38, 0, 58), Blocks.CRAFTING_TABLE.defaultBlockState())
                level.setBlockAndUpdate(o.offset(42, 0, 58), Blocks.BOOKSHELF.defaultBlockState())
                level.setBlockAndUpdate(o.offset(42, 1, 58), Blocks.LANTERN.defaultBlockState())
                level.setBlockAndUpdate(o.offset(38, 0, 62), Blocks.HAY_BLOCK.defaultBlockState())
            }
            stand(0.5, 0.5, 0f, 4f, 30)
            val count = server.computeOnServer<Int, Throwable> { srv -> Faces.seenBy(srv.playerList.players.first()).size }
            println("DOOR ASTROLOGER seen: $count")
            check(count == people.size) { "запам'ятали не всіх: $count" }
            // Out of the way of the ball, and one of them into the hut.
            people.forEachIndexed { i, (name, _) -> put(name, 40.5 + i, 60.5, 180f) }

            cast(BALL, "star")
            series("ball", 1, 3, 5, 8, 11, 14, 20)
            lookAtStar(1, count, 40)
            // The server does not wait for the frames, so there are few of them.
            series("place", 3, 24, 40)
            context.waitTicks(110)
            wipe()
            // The star leaves the ball, the ball goes; sent by hand, for the same reason.
            context.runOnClient<Throwable> { it.player!!.xRot = -18f; it.player!!.yRot = -25f }
            context.waitTicks(4)
            val ball = eye().let { it.add(Vec3(39.5, 0.0, 59.5).normalize().scale(1.7)).add(0.0, -0.12, 0.0) }
            server.on { _, me -> ModChannels.WORLD_EFFECT.sendTo(me, Ball(me.id, ball, emptyList(), 200)) }
            context.waitTicks(20)
            server.on { _, me ->
                val way = Vec3(39.5, 0.0, 59.5).normalize().add(0.0, 0.88, 0.0).normalize()
                ModChannels.WORLD_EFFECT.sendTo(me, Star(way, 0x8FB8F0, Star.Kind.RISE, ball))
                ModChannels.WORLD_EFFECT.sendTo(me, Omen(me.id, Omen.Kind.CRACK))
            }
            context.waitTicks(1)
            series("rise", 2, 6, 10, 14, 18, 22, 25, 30)
            val to = at(40.5, 0.0, 60.5)
            fun sky() = eye().let { e -> look(e.add(Vec3(to.x - e.x, 0.0, to.z - e.z).normalize().add(0.0, 0.88, 0.0))) }
            sky()
            context.waitTicks(10)
            frame("sky-day")
            server.runCommand("time set midnight")
            context.waitTicks(25)
            frame("sky-night")
            server.runCommand("weather rain")
            context.waitTicks(60)
            frame("sky-rain")
            server.runCommand("weather clear")
            server.on { srv, _ -> for (x in 1..9) for (y in 0..12) srv.overworld().setBlockAndUpdate(o.offset(x, y, 11 - x), Blocks.STONE.defaultBlockState()) }
            context.waitTicks(20)
            frame("sky-wall")
            server.on { srv, _ -> for (x in 1..9) for (y in 0..12) srv.overworld().setBlockAndUpdate(o.offset(x, y, 11 - x), Blocks.AIR.defaultBlockState()) }
            context.waitTicks(20)

            // At night, the ball itself; and then no answer but fog.
            stand(0.5, 0.5, 0f, 4f, 10)
            cast(BALL, "star")
            context.waitTicks(24)
            frame("ball-night")
            context.runOnClient<Throwable> { it.player!!.xRot = -20f }
            omen(Omen.Kind.FOG)
            series("fog", 2, 6, 12, 25)
            omen(Omen.Kind.CRACK)
            series("crack", 1, 3, 5, 8, 12, 16)
            context.waitTicks(10)
            // The new star takes the place of the old, which falls.
            server.runCommand("time set 4000")
            server.on { srv, me ->
                me.setRespawnPosition(net.minecraft.server.level.ServerPlayer.RespawnConfig(net.minecraft.world.level.storage.LevelData.RespawnData.of(srv.overworld().dimension(), o.offset(40, 0, 60), 0f, 0f), true), false)
                me.setLastDeathLocation(Optional.of(GlobalPos.of(srv.overworld().dimension(), o.offset(-20, 0, 30))))
            }
            // Cast while the last ball still waits for its question: that one is broken, this one hangs.
            context.runOnClient<Throwable> { it.player!!.xRot = 4f }
            context.waitTicks(4)
            cast(BALL, "past")
            context.waitTicks(26)
            frame("past")
            lookAtStar(0, 2, 40)
            series("past-grave", 8, 16)
            lookAtStar(1, 2, 40)
            context.waitTicks(12)
            frame("past-bed")
            wipe()
        }

        // ── Two faces ────────────────────────────────────────────────────────────

        fun faces() {
            for ((name, _) in people) put(name, 60.5, -40.5, 0f)
            put("Klein", -1.6, 6.5, 180f)
            put("Audrey", 2.6, 6.5, 180f)
            stand(0.5, 0.5, 0f, 4f, 30)
            fun face(name: String) = look(server.computeOnServer<Vec3, Throwable> { srv -> srv.playerList.getPlayer(idOf(name))!!.eyePosition })
            var ahead = Vec3(0.0, 0.0, 1.0)
            fun aim() { ahead = context.computeOnClient<Vec3, Throwable> { it.player!!.lookAngle.let { way -> Vec3(way.x, 0.0, way.z).normalize() } } }
            cast(BALL, "faces")
            context.waitTicks(20)
            frame("faces-ball")
            face("Klein")
            context.waitTicks(13)
            series("faces-first", 1, 4, 8, 14, 20)
            face("Audrey")
            context.waitTicks(13)
            series("faces-others", 1, 6, 14, 22, 26, 32, 42, 56)
            context.waitTicks(40)
            wipe()
            // Klein is masked before anyone looks: their own face comes out of their star.
            server.on { srv, _ -> Disguise.wear(srv.playerList.getPlayer(idOf("Klein"))!!, Disguise.faceOf(srv.playerList.getPlayer(idOf("Audrey"))!!)) }
            context.waitTicks(10)
            var met = emptyList<UUID>()
            fun ring(name: String) = eye().let { look(Ball.spot(it.add(ahead.scale(1.7)).add(0.0, -0.72, 0.0), it, met.indexOf(idOf(name)), met.size, 60f, ring = true)) }
            for (name in listOf("Alger", "Klein")) {
                stand(0.5, 0.5, 0f, 4f, 6)
                face("Klein")
                context.waitTicks(3)
                aim()
                cast(BALL, "faces")
                met = server.computeOnServer<List<UUID>, Throwable> { srv -> Faces.seenBy(srv.playerList.players.first()).map { it.first.id } }
                // The second ball begins with the suspect, whom nobody has to look at again.
                context.waitTicks(if (name == "Alger") 50 else 26)
                ring(name)
                series("ring-$name", 4, 12)
                context.waitTicks(9)
                series("ring-$name-out", 1, 5, 9, 14, 24, 32, 40)
                context.waitTicks(70)
            }
            server.on { srv, _ -> Disguise.remove(srv.playerList.getPlayer(idOf("Klein"))!!) }
            context.waitTicks(10)
            wipe()
            // The same body, and then the mask it puts on.
            face("Klein")
            cast(BALL, "faces")
            context.waitTicks(32)
            server.on { srv, _ -> Disguise.wear(srv.playerList.getPlayer(idOf("Klein"))!!, Disguise.faceOf(srv.playerList.getPlayer(idOf("Audrey"))!!)) }
            context.waitTicks(18)
            series("faces-same", 1, 8, 16, 22, 28, 34, 40, 50)
            server.on { srv, _ -> Disguise.remove(srv.playerList.getPlayer(idOf("Klein"))!!) }
            wipe()
            // One far above the Astrologer hides from divination: their star answers with fog.
            server.on { srv, _ ->
                val hidden = srv.playerList.getPlayer(idOf("Alger"))!!
                Ascension.bestow(hidden, ModPathways.byName("Door")!!, Sequence(1))
                val shield = AbilityServices.beyonders.of(hidden.uuid)!!.abilities.first { it.identity == AbilityIdentity.of("door_anti_divination") }
                AbilityServices.passives.toggle(hidden, shield as ToggleablePassiveAbility)
            }
            stand(0.5, 0.5, 0f, 4f, 6)
            face("Klein")
            context.waitTicks(3)
            aim()
            cast(BALL, "faces")
            context.waitTicks(50)
            ring("Alger")
            context.waitTicks(24)
            series("ring-fog", 6, 14, 24, 34, 48)
            wipe()
        }

        // ── Scars ────────────────────────────────────────────────────────────────

        fun scars() {
            for ((name, _) in people) put(name, 60.5, -40.5, 0f)
            stand(0.5, 0.5, 0f, 4f, 20)
            // Real ones: somebody who goes from the left to the right, and the End's creature.
            server.on { srv, _ ->
                val who = srv.playerList.getPlayer(idOf("Klein"))!!
                val a = at(-3.0, 0.0, 6.5)
                val b = at(3.5, 0.0, 7.5)
                who.snapTo(a.x, a.y, a.z, 0f, 0f)
                who.teleportTo(b.x, b.y, b.z)
                who.snapTo(at(60.0, 0.0, -40.0))
            }
            toggle("door_spiritual_vision")
            series("scars-open", 4, 10, 16, 24, 40)
            stand(-0.5, 4.5, 40f, 4f, 10)
            frame("scars-near")
            wipe()
            // One of each age, and one edge-on.
            stand(0.5, 0.5, 0f, 4f, 10)
            context.runOnClient<Throwable> { mc ->
                val enderman = BuiltInRegistries.ENTITY_TYPE.getId(EntityTypes.ENDERMAN)
                val face = Disguise.profileOf(Disguise.Face(idOf("Audrey"), "Audrey", null))
                val player = BuiltInRegistries.ENTITY_TYPE.getId(EntityTypes.PLAYER)
                Rents.accept(Scars(listOf(
                    Scars.Scar(at(-3.5, 0.0, 6.5), 1.5708f, 0x6FC3E8, 20, false, face, player),
                    Scars.Scar(at(-1.0, 0.0, 6.5), 1.2f, 0xC86BF0, 1500, true, null, enderman),
                    Scars.Scar(at(1.5, 0.0, 6.5), 0.8f, 0x6FC3E8, 3500, true, face, player),
                    Scars.Scar(at(4.0, 0.0, 6.5), 1.5708f, 0x6FC3E8, 5600, false, face, player),
                    Scars.Scar(at(0.4, 0.0, 9.5), 0.0f, 0xF2C14E, 200, false, face, player),
                )))
            }
            context.waitTicks(40)
            frame("scars-ages-day")
            server.runCommand("time set midnight")
            context.waitTicks(25)
            frame("scars-ages-night")
            series("scars-breath", 5, 15, 25)
            server.runCommand("time set 4000")
        }

        // ── Hiding, and doors that warn ──────────────────────────────────────────

        fun wary() {
            for ((name, _) in people) put(name, 60.5, -40.5, 0f)
            put("Klein", 0.5, 4.0, 160f)
            stand(0.5, 1.0, 0f, 0f, 20)
            server.on { srv, me ->
                val klein = srv.playerList.getPlayer(idOf("Klein"))!!
                ModChannels.WORLD_EFFECT.sendTo(me, Trick(Trick.Kind.SEALED, klein.eyePosition, entity = klein.id, ticks = 34))
            }
            context.waitTicks(1)
            series("sealed", 2, 5, 9, 13, 17, 20, 24, 30)
            put("Klein", 60.5, -40.5, 0f)
            toggle("door_anti_divination")
            series("sealed-own", 2, 6, 10, 14, 19, 24, 30)
            context.waitTicks(10)
            server.on { _, me ->
                val eye = me.eyePosition.add(0.0, 1.5, 2.6)
                ModChannels.WORLD_EFFECT.sendTo(me, Trick(Trick.Kind.EYE, eye, me.eyePosition.subtract(eye).normalize(), me.id, 36))
            }
            context.runOnClient<Throwable> { it.player!!.xRot = -14f }
            context.waitTicks(1)
            series("eye", 2, 6, 12, 18, 26, 31, 34)
            context.waitTicks(10)

            // A wall, a passage, and somebody waiting behind it.
            server.on { srv, _ ->
                for (x in -4..5) for (y in 0..4) srv.overworld().setBlockAndUpdate(o.offset(x, y, 5), Blocks.STONE_BRICKS.defaultBlockState())
            }
            server.runCommand("summon minecraft:husk ${o.x + 0.5} ${o.y} ${o.z + 9.5} {NoAI:1b,Rotation:[180f,0f]}")
            stand(0.5, 3.3, 0f, 4f, 15)
            cast("door_opening")
            series("wary-passage", 1, 4, 8, 12, 18, 26, 34)
            server.runCommand("kill @e[type=husk]")
            context.waitTicks(80)
            // A blink towards lava only shows a door.
            server.on { srv, me ->
                Ascension.bestow(me, ModPathways.byName("Door")!!, Sequence(5))
                for (x in -1..1) srv.overworld().setBlockAndUpdate(o.offset(-20 + x, -1, 9), Blocks.LAVA.defaultBlockState())
                srv.overworld().setBlockAndUpdate(o.offset(-20, -1, 9), Blocks.STONE.defaultBlockState())
                for (x in -3..3) for (y in 0..4) srv.overworld().setBlockAndUpdate(o.offset(-20 + x, y, 10), Blocks.STONE_BRICKS.defaultBlockState())
            }
            stand(-19.5, 0.5, 0f, 0f, 15)
            cast("door_blink")
            series("wary-blink", 1, 3, 6, 10, 15, 20)
            cast("door_blink")
            series("wary-blink-again", 1, 3, 6, 10, 16)
        }

        private fun toggle(ability: String) {
            server.on { _, me ->
                val beyonder = AbilityServices.beyonders.of(me.uuid)!!
                beyonder.setSpirituality(Spirituality.full(beyonder.maxSpirituality))
                check(AbilityServices.passives.toggle(me, beyonder.abilities.first { it.identity == AbilityIdentity.of(ability) } as ToggleablePassiveAbility))
            }
            context.waitTicks(1)
        }
    }

    private fun join(server: MinecraftServer, name: String, pathway: String?, spot: Vec3) {
        val level = server.overworld()
        val cookie = CommonListenerCookie.createInitial(GameProfile(idOf(name), name), false)
        val player = ServerPlayer(server, level, cookie.gameProfile(), cookie.clientInformation())
        val connection = Connection(PacketFlow.SERVERBOUND)
        EmbeddedChannel(connection)
        server.playerList.placeNewPlayer(connection, player, cookie)
        player.connection.handleAcceptPlayerLoad(ServerboundPlayerLoadedPacket())
        player.teleportTo(level, spot.x, spot.y, spot.z, emptySet(), 180f, 0f, false)
        if (name == "Klein") player.setItemSlot(EquipmentSlot.CHEST, ItemStack(Items.LEATHER_CHESTPLATE))
        pathway?.let { Ascension.bestow(player, ModPathways.byName(it)!!, Sequence(7)) }
    }

    private fun cast(player: ServerPlayer, ability: String, mode: String?): Any {
        val beyonder = AbilityServices.beyonders.of(player.uuid) ?: error("Гравець не Потойбічний")
        AbilityServices.cooldowns.forget(player.uuid)
        beyonder.setSpirituality(Spirituality.full(beyonder.maxSpirituality))
        val identity = AbilityIdentity.of(ability)
        if (mode != null) AbilityServices.modes.select(player.uuid, beyonder.abilities.first { it.identity == identity } as Ability, beyonder.sequence, mode)
        return AbilityRequests.cast(player, identity)
    }

    private fun TestServerContext.on(block: (MinecraftServer, ServerPlayer) -> Unit) =
        runOnServer<Throwable> { srv -> block(srv, srv.playerList.players.first()) }

    private companion object {
        const val BALL = "door_divination_arts"
    }
}

/** The ball, the place in it, the star in the sky, the fog, the past. */
class DoorAstrologerStarClientGameTest : DoorAstrologer('b')

/** Two likenesses: told apart, and found to be one. */
class DoorAstrologerFacesClientGameTest : DoorAstrologer('f')

/** The scars of passages, fresh and old. */
class DoorAstrologerScarsClientGameTest : DoorAstrologer('s')

/** The five doors of hiding, the diviner's eye, and doors that warn. */
class DoorAstrologerWaryClientGameTest : DoorAstrologer('w')
