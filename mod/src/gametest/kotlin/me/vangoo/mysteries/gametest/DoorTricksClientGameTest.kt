package me.vangoo.mysteries.gametest

import com.mojang.authlib.GameProfile
import io.netty.channel.embedded.EmbeddedChannel
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.Ability
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.client.render.Tricks
import me.vangoo.mysteries.client.render.WorldEffects
import me.vangoo.mysteries.net.payload.WorldEffectPayload
import me.vangoo.mysteries.pathways.ModPathways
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
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.PositionMoveRotation
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.Vec3
import java.util.UUID

/**
 * Phase 2 of the Door plan: every trick of the Trickmaster, cast for real by a second player and seen by this client, and
 * the same from the Trickmaster's own eyes where it differs.
 *
 * Frames: `mod/build/run/clientGameTest/screenshots/door-tricks-*`.
 */
@Suppress("UnstableApiUsage")
abstract class DoorTricks(private val parts: String) : FabricClientGameTest {

    private val trickster: UUID = UUID.fromString("7a0c1b7e-1111-4222-8333-944455556666")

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
            server.runCommand("mysteries become Door 8 @a")
            val hidden = context.computeOnClient<Boolean, Throwable> { it.gui.hud.isHidden().also { was -> if (!was) it.gui.hud.toggle() } }
            val o = server.computeOnServer<BlockPos, Throwable> { srv -> srv.playerList.players.first().blockPosition() }
            fun at(x: Double, y: Double, z: Double) = Vec3(o.x + x, o.y + y, o.z + z)
            var perch: BlockPos? = null
            fun stand(x: Double, y: Double, z: Double, yaw: Float, pitch: Float, settle: Int = 10) {
                // Nobody flies here: a raised camera stands on a barrier.
                server.on { srv, _ ->
                    perch?.let { srv.overworld().removeBlock(it, false) }
                    perch = if (y < 1) null else BlockPos.containing(at(x, y - 1, z)).also { srv.overworld().setBlockAndUpdate(it, Blocks.BARRIER.defaultBlockState()) }
                }
                server.on { srv, _ -> me(srv).connection.teleport(PositionMoveRotation(at(x, y, z), Vec3.ZERO, yaw, pitch), emptySet()) }
                context.waitTicks(settle)
            }
            /** Puts the other one [x], [z] looking [yaw]; they face the camera at 180. */
            fun other(x: Double, z: Double, yaw: Float, pitch: Float = 0f, y: Double = 0.0) {
                server.on { srv, _ ->
                    val it = srv.playerList.getPlayer(trickster)!!
                    val spot = at(x, y, z)
                    it.snapTo(spot.x, spot.y, spot.z, yaw, pitch)
                    it.setYHeadRot(yaw)
                    // Nobody ticks this one, and a gaze is measured from where the head was a tick ago.
                    it.yHeadRotO = yaw
                    it.setYBodyRot(yaw)
                }
                context.waitTicks(6)
            }
            /** The flash and the fold are drawn with the HUD, and go with it when it is hidden. */
            fun hud() = context.runOnClient<Throwable> { it.gui.hud.toggle() }
            fun wipe() = context.runOnClient<Throwable> { WorldEffects.clear() }
            fun series(name: String, vararg ages: Int, at: (Int) -> Unit = {}) {
                var age = 0
                for (next in ages) {
                    if (next > age) context.waitTicks(next - age)
                    age = next
                    context.runOnClient<Throwable> { WorldEffects.held = true }
                    // The frame's own tick share, or what hangs on a moving body is drawn a tick away from it.
                    val partial = context.computeOnClient<Float, Throwable> { it.deltaTracker.getGameTimeDeltaPartialTick(false) }
                    context.takeScreenshot(TestScreenshotOptions.of("door-tricks-$name-%03d".format(next)).withDeltaTicks(partial))
                    context.runOnClient<Throwable> { WorldEffects.held = false }
                    at(next)
                }
            }
            fun cast(ability: String, mode: String? = null, who: UUID? = trickster) {
                server.on { srv, _ -> println("DOOR TRICKS $ability $mode: " + cast(if (who == null) me(srv) else srv.playerList.getPlayer(who)!!, ability, mode)) }
                context.waitTicks(1)
            }
            server.on { srv, _ -> join(srv, at(0.5, 0.0, 5.5)) }
            context.waitTicks(10)

            if ('f' in parts) {
                // The flash, by a victim who looks, and then the trick: nothing but white, the body still there.
                stand(0.5, 0.0, 0.5, 0f, 4f)
                other(0.5, 6.5, 180f)
                context.takeScreenshot("door-tricks-flash-before")
                hud()
                cast("door_flash", "flash")
                series("flash", 1, 2, 10, 28, 40, 50, 60, 72)
                context.waitTicks(20)
                other(0.5, 6.5, 120f)
                cast("door_flash", "flash")
                series("chain", 3)
                cast("door_escape_trick")
                series("chain-trick", 1, 10, 28, 40, 50, 60, 68, 72, 76, 80, 86, 94)
                // The same decoy struck.
                other(0.5, 5.5, 90f)
                cast("door_flash", "bang")
                cast("door_escape_trick")
                context.waitTicks(6)
                server.runCommand("damage @e[type=mannequin,limit=1] 1")
                context.waitTicks(1)
                series("struck", 0, 2, 5, 12)
                // One's own sight: the paper in one's own hand, and the fold.
                other(6.5, 9.5, 180f)
                stand(0.5, 0.0, -6.5, 0f, 0f)
                cast("door_flash", "flash", null)
                series("own-flash", 0, 1, 2, 4, 6)
                context.waitTicks(10)
                cast("door_escape_trick", null, null)
                series("own-fold", 0, 1, 2, 3, 4, 5)
                hud()
                wipe()
            }
            if ('c' in parts) {
                // The curtain between them, from the front and at an angle; somebody walks through; it is torn; it falls.
                stand(0.5, 0.0, -0.5, 0f, 2f)
                other(0.5, 6.5, 180f)
                cast("door_flash", "curtain")
                series("curtain", 1, 3, 6, 9, 13, 30)
                stand(-3.5, 0.6, 1.0, -35f, 6f, 4)
                context.takeScreenshot("door-tricks-curtain-aside")
                stand(0.5, 0.0, -0.5, 0f, 2f, 2)
                for (step in 0..4) {
                    server.on { srv, _ -> srv.playerList.getPlayer(trickster)!!.let { it.snapTo(it.x, it.y, o.z + 5.6 - step * 0.55, 180f, 0f) } }
                    context.waitTicks(3)
                    context.takeScreenshot("door-tricks-curtain-through-$step")
                }
                other(0.5, 7.0, 180f)
                server.on { srv, _ -> srv.playerList.getPlayer(trickster)!!.swing(InteractionHand.MAIN_HAND, true) }
                context.waitTicks(1)
                wipe()
                cast("door_flash", "curtain")
                context.waitTicks(20)
                server.on { srv, _ -> me(srv).let { it.swing(InteractionHand.MAIN_HAND, true) } }
                stand(0.5, 0.0, 2.2, 0f, 2f, 2)
                server.on { srv, _ -> me(srv).swing(InteractionHand.MAIN_HAND, true) }
                context.waitTicks(2)
                series("curtain-torn", 0, 2, 4, 7, 11, 18, 26)
                context.waitTicks(20)
                stand(0.5, 0.0, -0.5, 0f, 2f)
                other(0.5, 6.5, 180f)
                cast("door_flash", "curtain")
                context.waitTicks(156)
                series("curtain-falls", 4, 8, 12, 16, 22, 30, 36)
                wipe()
            }
            if ('m' in parts) {
                // Fog: poured out, grown, from inside, blown away; and at night.
                stand(0.5, 1.5, -9.5, 0f, 6f)
                other(0.5, 6.5, 180f)
                cast("door_flash", "fog")
                series("fog", 2, 6, 10, 16, 24, 40)
                stand(0.5, 0.0, 3.5, 0f, 0f, 6)
                context.takeScreenshot("door-tricks-fog-inside")
                stand(0.5, 1.5, -9.5, 0f, 6f, 6)
                cast("door_burning", "gust")
                series("fog-blown", 1, 4, 8, 12, 17)
                wipe()
                server.runCommand("time set midnight")
                context.waitTicks(20)
                cast("door_flash", "fog")
                context.waitTicks(30)
                context.takeScreenshot("door-tricks-fog-night")
                server.runCommand("time set 4000")
                wipe()
            }
            if ('p' in parts) {
                // Petty tricks, each from beside it.
                server.on { srv, _ ->
                    val level = srv.overworld()
                    for (z in 4..9) for (y in 0..3) level.setBlockAndUpdate(o.offset(7, y, z), Blocks.STONE_BRICKS.defaultBlockState())
                    level.setBlockAndUpdate(o.offset(-1, 0, 6), Blocks.STONE.defaultBlockState())
                    level.setBlockAndUpdate(o.offset(-1, 1, 6), Blocks.CANDLE.defaultBlockState())
                    for (z in 12..17) level.setBlockAndUpdate(o.offset(3, 0, z), Blocks.IRON_BLOCK.defaultBlockState())
                    for (x in -2..2) level.setBlockAndUpdate(o.offset(x, 0, 17), Blocks.IRON_BLOCK.defaultBlockState())
                }
                stand(-0.5, 0.0, 2.5, 0f, 8f)
                other(1.7, 6.5, 90f, 12f)
                cast("door_burning", "ignite")
                series("ignite", 0, 1, 2, 4, 8)

                // The candle has done its part and stands in the way of the rest.
                server.runCommand("fill ${o.x - 1} ${o.y} ${o.z + 6} ${o.x - 1} ${o.y + 1} ${o.z + 6} minecraft:air")
                stand(2.5, 0.6, 1.0, -20f, 6f)
                other(0.5, 6.5, 270f, 0f)
                cast("door_burning", "cold")
                series("cold", 0, 1, 2, 4, 8, 11, 14, 40, 90)

                stand(0.0, 3.0, 10.0, -15f, 28f)
                server.runCommand("summon minecraft:husk ${o.x + 0.5} ${o.y + 1} ${o.z + 17.5} {NoAI:1b,OnGround:1b,Rotation:[180f,0f]}")
                other(3.5, 10.6, 0f, 45f)
                cast("door_burning", "shock")
                series("shock", 0, 2, 4, 6, 9, 13)

                stand(-3.5, 0.6, 1.0, -30f, 6f)
                other(-2.5, 6.5, 270f, 4f)
                server.runCommand("fill ${o.x + 1} ${o.y} ${o.z + 5} ${o.x + 4} ${o.y} ${o.z + 8} minecraft:leaf_litter")
                cast("door_burning", "gust")
                series("gust", 1, 3, 5, 8, 12)

                server.runCommand("fill ${o.x + 1} ${o.y} ${o.z + 5} ${o.x + 4} ${o.y} ${o.z + 8} minecraft:air")
                server.runCommand("kill @e[type=husk]")
                // From the side: how a body goes down on its back shows only in profile. One that bends, and one that cannot.
                stand(0.5, 1.2, 2.8, 0f, 24f)
                server.runCommand("summon minecraft:husk ${o.x + 1.5} ${o.y} ${o.z + 6.5} {NoAI:1b,OnGround:1b,Rotation:[90f,0f]}")
                server.runCommand("summon minecraft:villager ${o.x + 1.5} ${o.y} ${o.z + 7.7} {NoAI:1b,OnGround:1b,Rotation:[90f,0f]}")
                other(-1.5, 6.5, 270f, 4f)
                cast("door_burning", "slick")
                series("slip-stands", 2, 5, 9, 16)
                server.on { srv, _ -> srv.overworld().getEntitiesOfClass(net.minecraft.world.entity.Mob::class.java, me(srv).boundingBox.inflate(20.0)).forEach { it.setPos(it.x + 0.3, it.y, it.z) } }
                series("slip", 1, 3, 5, 7, 8, 10, 12, 15, 17, 19, 21, 23, 25, 27)
                server.runCommand("kill @e[type=husk]")
                server.runCommand("kill @e[type=villager]")
                server.on { srv, _ -> srv.playerList.getPlayer(trickster)!!.isShiftKeyDown = true }
                other(-1.5, 6.5, 270f, 35f)
                cast("door_burning", "slick")
                series("puddle", 2, 5, 8, 40, 122, 128)
                server.on { srv, _ -> srv.playerList.getPlayer(trickster)!!.isShiftKeyDown = false }
                wipe()
                // A player's fall, from the side: only the picture, for nobody ticks this one.
                stand(0.5, 0.6, 2.8, 0f, 16f)
                other(1.0, 6.5, 90f)
                val faller = server.computeOnServer<Int, Throwable> { srv -> srv.playerList.getPlayer(trickster)!!.id }
                context.runOnClient<Throwable> {
                    Tricks.accept(WorldEffectPayload.Trick(WorldEffectPayload.Trick.Kind.FALL, Vec3.ZERO, entity = faller, ticks = 20))
                }
                series("player-slip", 2, 4, 6, 8, 11, 15, 18, 20, 22, 24, 26, 28)
                // One's own fall, and one's own hand.
                stand(0.5, 0.0, 1.5, 0f, 0f)
                other(0.5, 5.5, 180f)
                cast("door_burning", "slick")
                context.waitTicks(10)
                context.takeScreenshot("door-tricks-own-slip-stands")
                context.input.holdKeyFor({ it.keyUp }, 3)
                series("own-slip", 1, 3, 5, 7, 10, 16, 20, 24, 28)
                context.waitTicks(10)
                stand(2.5, 0.0, 6.5, 270f, 0f)
                cast("door_burning", "cold", null)
                series("own-cold", 0, 1, 2, 5)
                context.waitTicks(20)
                other(-1.5, 12.5, 180f)
                stand(3.5, 0.0, 10.4, 0f, 40f)
                cast("door_burning", "shock", null)
                series("own-shock", 0, 2, 5)
            }
            if ('h' in parts) {
                // Unseen fingers on a thing, a lever, a cart and a cloud.
                stand(0.5, 0.0, 2.5, 0f, 25f)
                other(-3.0, 6.5, 270f, 25f)
                server.on { srv, _ ->
                    val level = srv.overworld()
                    level.addFreshEntity(net.minecraft.world.entity.item.ItemEntity(level, o.x + 0.8, o.y.toDouble(), o.z + 6.5, ItemStack(Items.GOLDEN_APPLE), 0.0, 0.0, 0.0).also { it.setNeverPickUp() })
                }
                context.waitTicks(10)
                cast("door_invisible_hand")
                series("hand-item", 1, 3, 5, 7, 9, 12)
                server.runCommand("kill @e[type=item]")
                server.runCommand("summon minecraft:minecart ${o.x + 0.8} ${o.y} ${o.z + 6.5}")
                context.waitTicks(10)
                cast("door_invisible_hand")
                series("hand-cart", 1, 3, 5, 8, 12)
                server.runCommand("kill @e[type=minecart]")
                stand(0.5, 1.0, -1.5, 0f, 8f)
                other(-3.0, 8.5, 270f, 14f)
                server.runCommand("summon minecraft:area_effect_cloud ${o.x + 0.5} ${o.y} ${o.z + 8.5} {Radius:2f,Duration:400,custom_particle:{type:\"minecraft:dragon_breath\",power:1.0}}")
                context.waitTicks(14)
                cast("door_invisible_hand")
                series("hand-cloud", 1, 4, 8, 12, 18)
                server.runCommand("kill @e[type=area_effect_cloud]")
                stand(0.5, 0.0, 2.5, 0f, 20f)
                other(5.5, 12.5, 180f)
                server.on { srv, _ ->
                    val level = srv.overworld()
                    level.addFreshEntity(net.minecraft.world.entity.item.ItemEntity(level, o.x + 0.5, o.y.toDouble(), o.z + 6.5, ItemStack(Items.EMERALD), 0.0, 0.0, 0.0).also { it.setNeverPickUp() })
                }
                context.waitTicks(10)
                cast("door_invisible_hand", null, null)
                series("own-hand", 1, 3, 5, 8)
                // The bang: air and dust.
                stand(0.5, 0.0, 0.5, 0f, 4f)
                other(-3.0, 4.5, 305f, 12f)
                server.runCommand("summon minecraft:husk ${o.x - 2} ${o.y} ${o.z + 14} {Tags:[\"curious\"]}")
                context.waitTicks(5)
                cast("door_flash", "bang")
                series("bang", 0, 1, 2, 4, 7)
                server.on { srv, _ ->
                    val husk = srv.overworld().getEntitiesOfClass(net.minecraft.world.entity.Mob::class.java, me(srv).boundingBox.inflate(40.0)) { "curious" in it.entityTags() }.single()
                    check(husk.navigation.path != null) { "істота не пішла на гуркіт" }
                }
            }
            context.runOnClient<Throwable> { it.options.setCameraType(CameraType.FIRST_PERSON) }
            if (!hidden) context.runOnClient<Throwable> { it.gui.hud.toggle() }
        }
    }

    private fun me(server: MinecraftServer): ServerPlayer = server.playerList.players.first { it.uuid != trickster }

    private fun join(server: MinecraftServer, spot: Vec3) {
        val level = server.overworld()
        val cookie = CommonListenerCookie.createInitial(GameProfile(trickster, "Trickster"), false)
        val player = ServerPlayer(server, level, cookie.gameProfile(), cookie.clientInformation())
        val connection = Connection(PacketFlow.SERVERBOUND)
        EmbeddedChannel(connection)
        server.playerList.placeNewPlayer(connection, player, cookie)
        player.connection.handleAcceptPlayerLoad(ServerboundPlayerLoadedPacket())
        player.teleportTo(level, spot.x, spot.y, spot.z, emptySet(), 180f, 0f, false)
        player.setItemSlot(EquipmentSlot.HEAD, ItemStack(Items.LEATHER_HELMET))
        player.setItemSlot(EquipmentSlot.CHEST, ItemStack(Items.LEATHER_CHESTPLATE))
        Ascension.bestow(player, ModPathways.byName("Door")!!, Sequence(8))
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
}

/** The flash, the trick and the curtain. */
class DoorTricksVanishClientGameTest : DoorTricks("fc")

/** The fog, the petty tricks, the unseen fingers and the bang. */
class DoorTricksPettyClientGameTest : DoorTricks("mph")
