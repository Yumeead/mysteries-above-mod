package me.vangoo.mysteries.gametest

import com.mojang.authlib.GameProfile
import io.netty.channel.embedded.EmbeddedChannel
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.Ability
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.CastReport
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.client.render.Billows
import me.vangoo.mysteries.client.render.Films
import me.vangoo.mysteries.client.render.Guides
import me.vangoo.mysteries.client.render.Streams
import me.vangoo.mysteries.client.render.Tides
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.tyrant.Film
import me.vangoo.mysteries.pathways.tyrant.abilities.WaterControl
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions
import net.minecraft.client.CameraType
import net.minecraft.network.Connection
import net.minecraft.network.protocol.PacketFlow
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.network.CommonListenerCookie
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.GameType
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.UUID

/**
 * The Seafarer (Tyrant, Seq. 7) as others and as they themselves see it. Every frame of the wave is a wave of its own, for the
 * server does not wait while a frame is taken. The one seen from aside is a second player made on the server.
 */
class TyrantBillowClientGameTest : SeafarerScenes({ billow() })

/** A film of water on heads of all kinds, how it gets there, and the world through it. */
class TyrantFilmClientGameTest : SeafarerScenes({ film() })

/** Living water on a body and on the ground, the wind that guides, and the drop where a thing will fall. */
class TyrantGuideClientGameTest : SeafarerScenes({ living(); drop() })

/** The wind that shows the way, over a place with grass, trees, sand and water. */
class TyrantBreezeClientGameTest : SeafarerScenes({ breeze() })

@Suppress("UnstableApiUsage")
abstract class TyrantScenes<S : SeafarerStage>(private val stage: (ClientGameTestContext, TestSingleplayerContext) -> S, private val scenes: S.() -> Unit) : FabricClientGameTest {
    override fun runTest(context: ClientGameTestContext) {
        if (skipped()) return
        context.worldBuilder().create().use { world ->
            world.connection.waitForChunksRender()
            stage(context, world).run {
                set()
                scenes()
                hud(true)
                context.runOnClient<Throwable> { it.options.cameraType = CameraType.FIRST_PERSON }
            }
        }
    }
}

abstract class SeafarerScenes(scenes: SeafarerStage.() -> Unit) : TyrantScenes<SeafarerStage>({ context, world -> SeafarerStage(context, world) }, scenes)

/** [frames]: what the pictures are called by; [level]: the Sequence of whoever acts in them. */
@Suppress("UnstableApiUsage")
open class SeafarerStage(protected val context: ClientGameTestContext, world: TestSingleplayerContext, private val frames: String = "seafarer", private val level: Int = 7) {

    protected val server = world.server
    protected var y = 0

    fun set() {
        for (line in listOf("gamerule advance_time false", "gamerule spawn_mobs false", "weather clear", "time set 4000", "difficulty normal", "gamemode spectator @a")) run(line)
        y = server.computeOnServer<Int, Throwable> { srv -> srv.overworld().getHeight(Heightmap.Types.MOTION_BLOCKING, 0, 0) }
        context.waitTicks(15)
        hud(false)
    }

    protected fun run(line: String) = server.runCommand(line)
    private var shown = true
    fun hud(show: Boolean) {
        if (show != shown) context.runOnClient<Throwable> { it.gui.hud.toggle() }
        shown = show
    }
    protected fun at(what: (MinecraftServer) -> Unit) = server.runOnServer<Throwable> { what(it) }

    protected fun look(x: Double, up: Double, z: Double, yaw: Float, pitch: Float) {
        at { it.me().connection.teleport(x, y + up, z, yaw, pitch) }
        context.waitTicks(6)
    }

    protected fun shot(name: String) {
        val partial = context.computeOnClient<Float, Throwable> { it.deltaTracker.getGameTimeDeltaPartialTick(false) }
        context.takeScreenshot(TestScreenshotOptions.of("$frames-$name").withDeltaTicks(partial))
    }

    protected fun other(x: Double, up: Double, z: Double, yaw: Float, pitch: Float = 0f) = at { srv ->
        val sailor = srv.playerList.players.find { it.gameProfile.name == SAILOR } ?: second(srv, SAILOR)
        AbilityServices.scheduling.stopAll(sailor.uuid)
        Ascension.bestow(sailor, ModPathways.byName("Tyrant")!!, Sequence(level))
        sailor.deltaMovement = Vec3.ZERO
        sailor.snapTo(x, y + up, z, yaw, pitch)
        turn(sailor, yaw, pitch)
        sailor.setOnGround(true)
        sailor.health = sailor.maxHealth
    }

    protected fun mobs(vararg what: Pair<String, Vec3>, yaw: Int = 90) {
        at { srv -> srv.overworld().getEntities(null, all()) { it !is ServerPlayer }.forEach { it.discard() } }
        for ((kind, p) in what) run("summon $kind ${p.x} ${y + p.y} ${p.z} {Silent:1b,Rotation:[${yaw}f,0f],PersistenceRequired:1b,Attributes:[{id:\"minecraft:movement_speed\",base:0.0d}]}")
    }

    protected open fun clean() = context.runOnClient<Throwable> { Billows.clear(); Tides.clear(); Films.clear(); Streams.clear(); Guides.clear() }

    private fun wave(name: String, ages: List<Int>, own: Boolean = false, set: () -> Unit) {
        for (age in ages) {
            set()
            context.waitTicks(4)
            at { cast(if (own) it.me() else it.other(), WATER, WaterControl.WAVE) }
            context.waitTicks(age)
            shot("$name-%03d".format(age))
            context.waitTicks(3)
            at { srv -> AbilityServices.scheduling.stop((if (own) srv.me() else srv.other()).uuid, WATER) }
            context.waitTicks(2)
            clean()
        }
    }

    fun billow() {
        // Open ground; steps down; a lane with a wall; a pond by the way; a pillar.
        run("fill -3 $y -24 5 ${y + 2} -16 stone")
        run("fill 6 $y -24 8 ${y + 1} -16 stone")
        run("fill 9 $y -24 11 $y -16 stone")
        run("fill 10 $y 36 11 ${y + 5} 46 stone_bricks")
        run("fill -2 ${y - 1} 63 3 ${y - 1} 66 water")
        run("fill 7 $y 59 7 ${y + 3} 59 stone_bricks")
        context.waitTicks(10)

        look(6.5, 2.4, 12.0, 180f, 10f)
        wave("wave-side", listOf(4, 8, 12, 16, 22, 28, 34, 40, 46, 54, 66, 84)) { other(0.5, 0.0, 0.5, -90f); mobs("husk" to Vec3(6.5, 0.0, 0.2), "sheep" to Vec3(8.0, 0.0, 1.6)) }
        look(18.0, 1.0, 3.0, 98f, 2f)
        wave("wave-front", listOf(10, 18, 26, 36)) { other(0.5, 0.0, 0.5, -90f); mobs() }
        look(6.5, 5.0, -8.0, 160f, 26f)
        wave("steps", listOf(24, 32, 40, 50, 64, 84)) { other(-1.5, 3.0, -20.0, -90f); mobs() }
        look(3.0, 3.6, 52.5, -145f, 14f)
        wave("wall", listOf(30, 34, 38, 42, 48, 60)) { other(0.5, 0.0, 41.0, -90f); mobs("husk" to Vec3(6.5, 0.0, 41.0)) }
        look(9.0, 4.0, 72.0, 165f, 16f)
        wave("full", listOf(5, 10, 16, 26, 38, 52)) { other(0.5, 0.0, 59.5, -90f); mobs() }
        look(11.0, 5.0, 66.0, 145f, 34f)
        wave("pillar", listOf(28)) { other(0.5, 0.0, 59.5, -90f); mobs() }
        run("time set 18000")
        look(6.5, 2.4, 12.0, 180f, 10f)
        wave("night", listOf(6, 26)) { other(0.5, 0.0, 0.5, -90f); mobs() }
        run("time set 4000")

        // One's own.
        mine()
        val here = { look(0.5, 0.0, 0.5, -90f, 4f); at { it.other().snapTo(0.5, y + 0.0, -40.0) } }
        wave("own", listOf(3, 7, 11, 15, 20, 28, 40, 60), own = true, set = here)
        context.runOnClient<Throwable> { it.options.cameraType = CameraType.THIRD_PERSON_BACK }
        wave("own-back", listOf(8, 20), own = true, set = here)
    }

    protected fun mine() {
        mobs()
        run("gamemode survival @a")
        run("mysteries become Tyrant $level @a[name=!$SAILOR]")
        hud(true)
        context.waitTicks(5)
    }

    fun film() {
        look(3.6, 0.6, 5.0, 140f, 8f)
        // How it gets there.
        for (age in listOf(4, 8, 11, 14, 18, 22, 27)) {
            other(-3.5, 0.0, 0.5, -90f)
            mobs("villager" to Vec3(1.5, 0.0, 0.5), yaw = 40)
            context.waitTicks(5)
            at { cast(it.other(), WATER, WaterControl.FILM) }
            context.waitTicks(age)
            shot("film-%03d".format(age))
            at { srv -> AbilityServices.scheduling.stop(srv.other().uuid, WATER) }
            context.waitTicks(3)
            clean()
        }
        // On heads of every kind, turned and bowed.
        mobs("villager" to Vec3(0.5, 0.0, 0.5), "cow" to Vec3(2.7, 0.0, 0.5), "sheep" to Vec3(4.7, 0.0, 0.5), "creeper" to Vec3(6.4, 0.0, 0.5), "spider" to Vec3(8.6, 0.0, 0.5), "slime" to Vec3(11.0, 0.0, 0.5), "enderman" to Vec3(13.0, 0.0, 0.5), yaw = 20)
        other(-1.2, 0.0, 0.5, 15f, 10f)
        context.waitTicks(6)
        wrap()
        look(1.6, 0.4, 4.4, 172f, 6f)
        context.waitTicks(26)
        shot("heads-a")
        context.waitTicks(7)
        shot("heads-a2")
        look(8.2, 0.8, 5.4, 178f, 8f)
        shot("heads-b")
        look(-1.4, 0.3, 2.3, 176f, 4f)
        for (k in 0..2) { shot("head-near-$k"); context.waitTicks(4) }
        at { srv -> srv.overworld().getEntitiesOfClass(LivingEntity::class.java, all()).forEach { Film.takeOff(it) } }
        context.waitTicks(3)
        shot("head-falls")
        // The world through it.
        mobs("cow" to Vec3(5.5, 0.0, -1.0), "villager" to Vec3(4.5, 0.0, 1.8))
        run("fill 9 $y -3 9 ${y + 3} 3 bricks")
        mine()
        mobs("cow" to Vec3(5.5, 0.0, -1.0), "villager" to Vec3(4.5, 0.0, 1.8))
        other(0.5, 0.0, 6.5, 180f)
        look(0.5, 0.0, 0.5, -90f, 4f)
        at { srv -> Film.wrap(srv.me(), srv.other(), 200, 0f) }
        for (k in listOf(2, 5, 12, 20, 28)) { context.waitTicks(4); shot("eyes-%02d".format(k)) }
        at { srv -> Film.takeOff(srv.me()) }
        context.waitTicks(4)
        shot("eyes-falls")
        hud(false)
        run("gamemode spectator @a[name=!$SAILOR]")
        clean()
    }

    protected fun all() = AABB(-80.0, y - 5.0, -80.0, 80.0, y + 20.0, 80.0)
    private fun wrap() = at { srv -> srv.overworld().getEntitiesOfClass(LivingEntity::class.java, all()).filter { it !== srv.me() }.forEach { Film.wrap(it, srv.other(), 400, 0f) } }

    fun living() {
        look(2.5, 0.3, 2.3, 132f, 8f)
        for (age in listOf(3, 6, 10, 14, 18, 24, 40)) {
            other(0.5, 0.0, 0.5, -50f)
            at { it.other().health = 8f }
            context.waitTicks(5)
            at { cast(it.other(), LIVING) }
            context.waitTicks(age)
            shot("living-%03d".format(age))
            context.waitTicks(4)
            clean()
        }
        run("fill -3 $y -14 4 ${y + 4} -14 stone_bricks")
        look(4.5, 2.6, -7.5, 145f, 24f)
        for (age in listOf(4, 9, 15, 24, 50)) {
            other(0.5, 0.0, -9.5, 180f, 42f)
            run("setblock 1 $y -11 fire")
            context.waitTicks(5)
            at { cast(it.other(), LIVING) }
            context.waitTicks(age)
            shot("wash-%03d".format(age))
            clean()
        }
        other(0.5, 0.0, -11.0, 180f, 5f)
        context.waitTicks(5)
        at { cast(it.other(), LIVING) }
        for (age in listOf(6, 14, 30)) { context.waitTicks(7); shot("wash-wall-%03d".format(age)) }
        clean()
        mine()
        look(0.5, 0.0, 0.5, -90f, 10f)
        at { it.me().health = 10f; cast(it.me(), LIVING) }
        for (age in listOf(5, 10, 15)) { context.waitTicks(3); shot("own-living-%03d".format(age)) }
        hud(false)
        clean()
    }

    /** [goal] is remembered by the compass, and the wind called from [from]. */
    private fun bound(goal: Vec3, from: Vec3, yaw: Float) {
        at { srv ->
            val me = srv.me()
            AbilityServices.scheduling.stopAll(me.uuid)
            me.setItemInHand(InteractionHand.MAIN_HAND, ItemStack(Items.COMPASS))
            me.connection.teleport(goal.x, y + goal.y, goal.z, yaw, 4f)
            cast(me, MEMORY)
        }
        context.waitTicks(4)
        look(from.x, from.y, from.z, yaw, 4f)
        at { cast(it.me(), MEMORY) }
    }

    fun breeze() {
        run("fill -30 $y -30 50 $y 30 short_grass")
        for ((x, z) in listOf(12 to -9, 18 to 8, -8 to -7, 26 to -4, 8 to 14)) run("place feature oak $x $y $z")
        for ((x, z) in listOf(4 to 3, 6 to -3, 9 to 2, 3 to -2, 7 to 5)) { run("setblock $x $y $z poppy"); run("setblock ${x + 1} $y $z tall_grass[half=lower]"); run("setblock ${x + 1} ${y + 1} $z tall_grass[half=upper]") }
        run("fill 14 ${y - 1} 12 30 ${y - 1} 26 water")
        run("fill 14 $y 12 30 $y 26 air")
        mine()
        hud(false)
        look(0.5, 0.0, 0.5, -90f, 4f)
        context.waitTicks(20)
        shot("breeze-none")
        bound(Vec3(48.5, 0.0, 0.5), Vec3(0.5, 0.0, 0.5), -90f)
        for (k in 0..11) { context.waitTicks(8); shot("breeze-%02d".format(k)) }
        // The same wind seen across it, and with the back to the goal.
        look(0.5, 0.0, 0.5, 0f, 6f)
        for (k in 0..3) { context.waitTicks(3); shot("breeze-aside-$k") }
        look(0.5, 0.0, 0.5, 90f, 2f)
        shot("breeze-back")
        look(12.5, 0.3, 16.0, -80f, 10f)
        for (k in 0..2) { context.waitTicks(8); shot("breeze-water-$k") }
        // Where one is bound, the goal in sight.
        bound(Vec3(12.5, 0.0, 0.5), Vec3(0.5, 0.0, 0.5), -90f)
        context.waitTicks(80)
        for (k in 0..3) { context.waitTicks(6); shot("breeze-goal-$k") }
        at { srv -> AbilityServices.scheduling.stop(srv.me().uuid, MEMORY) }
        for (k in 0..3) { context.waitTicks(14); shot("breeze-dies-$k") }
        hud(true)
        clean()
    }

    fun drop() {
        mine()
        // The drop.
        mobs("villager" to Vec3(9.5, 0.0, 3.0))
        at { it.me().setItemInHand(InteractionHand.MAIN_HAND, ItemStack(Items.SNOWBALL)) }
        look(0.5, 0.0, 0.5, -90f, 9f)
        context.waitTicks(10)
        shot("drop-near")
        look(0.5, 0.0, 0.5, -90f, -4f)
        context.waitTicks(6)
        shot("drop-far")
        look(0.5, 0.0, 0.5, -74f, 3f)
        context.waitTicks(6)
        shot("drop-mark")
        at { it.other().snapTo(0.5, y + 0.0, -60.0) }
        look(0.5, 0.0, -8.5, 180f, 0f)
        context.waitTicks(6)
        shot("drop-wall")
        clean()
    }

    protected fun MinecraftServer.me(): ServerPlayer = playerList.players.first { it.gameProfile.name != SAILOR }
    protected fun MinecraftServer.other(): ServerPlayer = playerList.players.first { it.gameProfile.name == SAILOR }

    protected fun turn(sailor: ServerPlayer, yaw: Float, pitch: Float) {
        sailor.yRot = yaw; sailor.yRotO = yaw; sailor.yHeadRot = yaw; sailor.yHeadRotO = yaw; sailor.yBodyRot = yaw
        sailor.xRot = pitch; sailor.xRotO = pitch
    }

    protected fun second(server: MinecraftServer, name: String): ServerPlayer {
        val cookie = CommonListenerCookie.createInitial(GameProfile(UUID.nameUUIDFromBytes(name.toByteArray()), name), false)
        val player = ServerPlayer(server, server.overworld(), cookie.gameProfile(), cookie.clientInformation())
        val connection = Connection(PacketFlow.SERVERBOUND)
        EmbeddedChannel(connection)
        server.playerList.placeNewPlayer(connection, player, cookie)
        player.connection.handleAcceptPlayerLoad(ServerboundPlayerLoadedPacket())
        player.setGameMode(GameType.SURVIVAL)
        return player
    }

    protected fun cast(caster: ServerPlayer, power: AbilityIdentity, mode: String? = null) {
        val beyonder = AbilityServices.beyonders.of(caster.uuid) ?: error("Гравець не Потойбічний")
        beyonder.setSpirituality(Spirituality.full(beyonder.maxSpirituality))
        AbilityServices.cooldowns.forget(caster.uuid)
        if (mode != null) AbilityServices.modes.select(caster.uuid, beyonder.abilities.first { it.identity == power } as Ability, beyonder.sequence, mode)
        val report = AbilityRequests.cast(caster, power)
        if (report !is CastReport.Performed || report.outcome !is AbilityOutcome.Done) println("SEAFARER: $power не вдалось: $report ${(report as? CastReport.Performed)?.outcome}")
    }

    protected companion object {
        const val SAILOR = "Alger"
        val WATER = AbilityIdentity.of("tyrant_water_control")
        val LIVING = AbilityIdentity.of("tyrant_restorative_water")
        val MEMORY = AbilityIdentity.of("tyrant_sea_memory")
    }
}
