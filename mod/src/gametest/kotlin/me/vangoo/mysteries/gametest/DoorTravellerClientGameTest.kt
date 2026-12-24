package me.vangoo.mysteries.gametest

import com.mojang.authlib.GameProfile
import io.netty.channel.embedded.EmbeddedChannel
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.RgbColor
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.client.render.WorldEffects
import me.vangoo.mysteries.net.payload.ProhibitionSign
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.justiciar.Prohibitions
import me.vangoo.mysteries.world.SpiritWorld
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
import net.minecraft.world.entity.player.ChatVisiblity
import net.minecraft.world.entity.PositionMoveRotation
import net.minecraft.world.entity.projectile.arrow.AbstractArrow
import net.minecraft.world.entity.projectile.arrow.Arrow
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.Vec3
import java.util.UUID

/**
 * Phase 6 of the Door plan: the Traveller in a fight. Everything is cast for real, by this client's own player and by a second
 * one this client looks at.
 *
 * Frames: `mod/build/run/clientGameTest/screenshots/door-traveller-*`.
 */
@Suppress("UnstableApiUsage")
abstract class DoorTraveller(private val scene: Stage.() -> Unit) : FabricClientGameTest {

    override fun runTest(context: ClientGameTestContext) {
        if (skipped()) return
        context.worldBuilder().create().use { world ->
            world.connection.waitForChunksRender()
            val server = world.server
            for (line in listOf(
                "gamerule doDaylightCycle false", "gamerule doMobSpawning false", "weather clear", "gamemode creative @a", "time set 4000", "mysteries become Door 5 @a",
            )) server.runCommand(line)
            context.runOnClient<Throwable> { it.options.chatVisibility().set(ChatVisiblity.HIDDEN) }
            Stage(context, server).run {
                join()
                context.waitTicks(10)
                scene()
            }
            context.runOnClient<Throwable> {
                it.options.setCameraType(CameraType.FIRST_PERSON)
                it.options.chatVisibility().set(ChatVisiblity.FULL)
            }
        }
    }

    class Stage(val context: ClientGameTestContext, val server: TestServerContext) {
        val origin: BlockPos = server.computeOnServer<BlockPos, Throwable> { srv -> srv.playerList.players.first().blockPosition() }

        fun at(x: Double, y: Double, z: Double) = Vec3(origin.x + x, origin.y + y, origin.z + z)

        fun on(block: (MinecraftServer) -> Unit) = server.runOnServer<Throwable> { srv -> block(srv) }

        fun me(server: MinecraftServer): ServerPlayer = server.playerList.players.first { it.uuid != OTHER }

        fun them(server: MinecraftServer): ServerPlayer = server.playerList.getPlayer(OTHER)!!

        /** This client's own player: their camera, their body when it is they who cast. */
        fun stand(x: Double, z: Double, yaw: Float, pitch: Float, settle: Int = 10) {
            on { me(it).connection.teleport(PositionMoveRotation(at(x, 0.0, z), Vec3.ZERO, yaw, pitch), emptySet()) }
            context.waitTicks(settle)
        }

        fun other(x: Double, z: Double, yaw: Float, pitch: Float = 0f) {
            on {
                val body = them(it)
                val spot = at(x, 0.0, z)
                body.snapTo(spot.x, spot.y, spot.z, yaw, pitch)
                body.setYHeadRot(yaw)
                body.yHeadRotO = yaw
                body.setYBodyRot(yaw)
            }
            context.waitTicks(6)
        }

        fun view(type: CameraType) = context.runOnClient<Throwable> { it.options.setCameraType(type) }

        fun series(name: String, vararg ages: Int) {
            var age = 0
            for (next in ages) {
                if (next > age) context.waitTicks(next - age)
                age = next
                context.runOnClient<Throwable> { WorldEffects.held = true }
                val partial = context.computeOnClient<Float, Throwable> { it.deltaTracker.getGameTimeDeltaPartialTick(false) }
                context.takeScreenshot(TestScreenshotOptions.of("door-traveller-$name-%03d".format(next)).withDeltaTicks(partial))
                context.runOnClient<Throwable> { WorldEffects.held = false }
            }
        }

        fun cast(ability: String, mine: Boolean) {
            on { srv ->
                val player = if (mine) me(srv) else them(srv)
                val beyonder = AbilityServices.beyonders.of(player.uuid)!!
                if (ability != "door_blink") AbilityServices.cooldowns.forget(player.uuid)
                beyonder.setSpirituality(Spirituality.full(beyonder.maxSpirituality))
                println("DOOR TRAVELLER $ability: " + AbilityRequests.cast(player, AbilityIdentity.of(ability)))
            }
            context.waitTicks(1)
        }

        fun summon(what: String, x: Double, z: Double, more: String = "") =
            server.runCommand("summon minecraft:$what ${origin.x + x} ${origin.y} ${origin.z + z} {NoAI:1b,OnGround:1b,PersistenceRequired:1b$more}")

        fun join() = on { srv ->
            val level = srv.overworld()
            val cookie = CommonListenerCookie.createInitial(GameProfile(OTHER, "Traveller"), false)
            val player = ServerPlayer(srv, level, cookie.gameProfile(), cookie.clientInformation())
            val connection = Connection(PacketFlow.SERVERBOUND)
            EmbeddedChannel(connection)
            srv.playerList.placeNewPlayer(connection, player, cookie)
            player.connection.handleAcceptPlayerLoad(ServerboundPlayerLoadedPacket())
            val spot = at(6.5, 0.0, 14.5)
            player.teleportTo(level, spot.x, spot.y, spot.z, emptySet(), 180f, 0f, false)
            player.setItemSlot(EquipmentSlot.HEAD, ItemStack(Items.LEATHER_HELMET))
            player.setItemSlot(EquipmentSlot.CHEST, ItemStack(Items.LEATHER_CHESTPLATE))
            player.setItemSlot(EquipmentSlot.MAINHAND, ItemStack(Items.IRON_SWORD))
            Ascension.bestow(player, ModPathways.byName("Door")!!, Sequence(5))
        }
    }

    private companion object {
        val OTHER: UUID = UUID.fromString("7a0c1b7e-1111-4222-8333-944455556677")
    }
}

/** Steps: past a bystander, round a husk three times, from one's own eyes and from behind. */
class DoorTravellerStepClientGameTest : DoorTraveller({
    // Eleven blocks across the sight of a bystander, and a short one.
    stand(0.5, -2.5, 0f, 4f)
    other(-5.5, 6.5, 270f, 6f)
    cast("door_blink", false)
    series("step-far", 1, 3, 5, 6, 8, 10, 13, 17, 22, 27)
    context.waitTicks(20)
    other(-1.5, 3.5, 270f, 22f)
    cast("door_blink", false)
    series("step-near", 2, 5, 8, 12, 18, 24)
    other(6.5, 24.5, 180f)

    // Round a husk: each step at it is a step behind it.
    summon("husk", 0.5, 8.5, ",Rotation:[180f,0f]")
    stand(0.5, 1.5, 0f, 2f, 200)
    for (round in 1..3) {
        context.takeScreenshot("door-traveller-round-$round-before")
        cast("door_blink", true)
        series("round-$round", 1, 3, 4, 5, 6, 8, 11, 15, 20, 28)
        check(server.computeOnServer<Boolean, Throwable> { srv ->
            val body = me(srv)
            body.position().distanceTo(at(0.5, 0.0, 8.5)) < 3 && body.lookAngle.dot(at(0.5, 1.3, 8.5).subtract(body.eyePosition).normalize()) > 0.95
        }) { "Крок $round не за спину або не обличчям" }
        // The husk turns to whoever stands behind it.
        server.runCommand("execute as @e[type=husk] at @s facing entity @p[distance=..4] feet run rotate @s ~ 0")
        context.waitTicks(4)
    }
    view(CameraType.THIRD_PERSON_BACK)
    stand(0.5, 1.5, 0f, 2f, 200)
    cast("door_blink", true)
    series("behind", 1, 3, 4, 5, 6, 8, 11, 15)
})

/** A fugitive's scar opened again; and under a Prohibition, the glass. */
class DoorTravellerChaseClientGameTest : DoorTraveller({
    stand(0.5, 0.5, 0f, 6f)
    other(0.5, 5.5, 180f)
    on { srv -> them(srv).let { val to = at(9.5, 0.0, 22.5); it.teleportTo(srv.overworld(), to.x, to.y, to.z, emptySet(), 200f, 0f, false) } }
    // Seen from afar, and out of the frame when one comes out there.
    other(16.5, 26.5, 120f)
    cast("door_spiritual_vision", true)
    context.waitTicks(30)
    context.takeScreenshot("door-traveller-chase-scar")
    cast("door_travellers_door", true)
    series("chase", 2, 6, 10, 14, 20)
    context.input.holdKeyFor({ it.keyUp }, 22)
    series("chase-in", 0, 2, 6)
    check(server.computeOnServer<Boolean, Throwable> { srv -> me(srv).position().distanceTo(at(9.5, 0.0, 22.5)) < 4 }) { "Погоня не привела до втікача" }
    // Looking back at the door one came out of, till it shuts.
    on { me(it).connection.teleport(PositionMoveRotation(me(it).position().add(0.0, 0.0, 3.0), Vec3.ZERO, 180f, 6f), emptySet()) }
    series("chase-out", 3, 20, 48, 56, 64, 70)
    cast("door_spiritual_vision", true)

    // The same door as whoever it is opened for sees it: from its far end.
    val law = Prohibitions.Law(
        server.computeOnServer<net.minecraft.server.level.ServerLevel, Throwable> { it.overworld() }, at(0.5, 0.0, 6.5), 4.0,
        ProhibitionSign.TELEPORTATION, UUID.randomUUID(), RgbColor.of(235, 195, 142),
        server.computeOnServer<Int, Throwable> { it.tickCount } + 2000L,
    )
    on { Prohibitions.proclaim(law) }
    stand(0.5, 0.5, 0f, 4f)
    other(0.5, 5.5, 180f)
    context.takeScreenshot("door-traveller-glass-before")
    cast("door_travellers_door", false)
    series("glass", 2, 5, 9, 16, 26, 40, 60, 90, 96, 100, 106)
    other(6.5, 24.5, 180f)
    stand(0.5, 5.5, 0f, 4f)
    cast("door_travellers_door", true)
    series("glass-own", 3, 8, 20, 50)
    view(CameraType.THIRD_PERSON_FRONT)
    series("glass-own-front", 6)
    on { Prohibitions.repeal(law) }
})

/** The long hand: an arrow, a hen, a husk, and the same with one's own. */
class DoorTravellerHandClientGameTest : DoorTraveller({
    fun shoot(from: Vec3, towards: Vec3) = on { srv ->
        val level = srv.overworld()
        val arrow = Arrow(level, from.x, from.y, from.z, ItemStack(Items.ARROW), null)
        arrow.pickup = AbstractArrow.Pickup.ALLOWED
        val way = towards.subtract(from)
        arrow.shoot(way.x, way.y, way.z, 1.0f, 0f)
        level.addFreshEntity(arrow)
    }
    stand(0.5, -2.5, 0f, 4f)
    other(-5.5, 6.5, 270f, 2f)
    shoot(at(5.5, 1.6, 6.5), at(-5.5, 1.8, 6.5))
    context.waitTicks(3)
    cast("door_invisible_hand", false)
    series("arrow", 0, 2, 4, 7, 10, 13, 16, 20)
    server.runCommand("kill @e[type=item]")

    summon("chicken", 5.5, 6.5)
    server.runCommand("data merge entity @e[type=chicken,limit=1] {NoAI:0b}")
    other(-5.5, 6.5, 270f, 7f)
    cast("door_invisible_hand", false)
    series("hen", 1, 3, 5, 8, 12, 18, 26)
    server.runCommand("kill @e[type=chicken]")

    // One's own: an arrow at one's face, sent back; then to a husk far off.
    other(6.5, 24.5, 180f)
    stand(0.5, -2.5, 0f, 0f)
    shoot(at(0.5, 1.6, 12.5), at(0.5, 1.6, -2.5))
    context.waitTicks(3)
    cast("door_invisible_hand", true)
    series("own-arrow", 0, 2, 4, 7, 10, 14, 20)
    context.waitTicks(20)
    summon("husk", 0.5, 14.5, ",Rotation:[180f,0f]")
    context.waitTicks(10)
    cast("door_invisible_hand", true)
    series("own-husk", 1, 3, 5, 8, 12, 18, 26, 34)
    check(server.computeOnServer<Boolean, Throwable> { srv -> me(srv).position().distanceTo(at(0.5, 0.0, 14.5)) < 4 }) { "Рука не притягла до істоти" }
})

/** Whoever walks into the door to the Spirit World behind the Traveller is there with them, and goes home when they do. */
class DoorTravellerFollowClientGameTest : DoorTraveller({
    fun step(who: (MinecraftServer) -> ServerPlayer) = on { srv ->
        who(srv).connection.teleport(PositionMoveRotation(at(0.5, 0.0, 2.1), Vec3.ZERO, 0f, 6f), emptySet())
    }
    fun inside(who: (MinecraftServer) -> ServerPlayer) = server.computeOnServer<Boolean, Throwable> { srv -> SpiritWorld.holds(who(srv)) }
    stand(0.5, 0.5, 0f, 6f)
    other(4.5, 2.0, 90f)
    cast("door_travellers_door", true)
    context.waitTicks(20)
    step(::me)
    context.waitTicks(15)
    step(::them)
    context.waitTicks(20)
    check(inside(::me)) { "Мандрівник не пройшов" }
    check(inside(::them)) { "Хто зайшов слідом, лишився" }
    on { srv ->
        val leader = me(srv)
        them(srv).let { it.setPos(leader.x + leader.lookAngle.x * 5, leader.y, leader.z + leader.lookAngle.z * 5) }
    }
    context.waitTicks(40)
    context.takeScreenshot("door-traveller-follow-001")
    // The door back lets out whoever steps into it; the Traveller stays until they do.
    on { srv -> me(srv).swing(InteractionHand.MAIN_HAND, true) }
    context.waitTicks(30)
    on { srv ->
        val leader = me(srv)
        val ahead = leader.lookAngle.multiply(1.0, 0.0, 1.0).normalize().scale(3.0)
        them(srv).setPos(leader.x + ahead.x, leader.y, leader.z + ahead.z)
    }
    context.waitTicks(10)
    check(!inside(::them) && inside(::me)) { "Пасажир не вийшов сам" }
    // A second cast shuts the journey.
    cast("door_travellers_door", true)
    context.waitTicks(60)
    check(!inside(::me)) { "Кінець подорожі не повернув Мандрівника" }
})
