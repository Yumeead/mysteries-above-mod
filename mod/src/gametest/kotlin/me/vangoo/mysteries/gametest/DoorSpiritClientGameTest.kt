package me.vangoo.mysteries.gametest

import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.entity.ModEntities
import me.vangoo.mysteries.entity.SpiritDweller
import me.vangoo.mysteries.entity.SpiritDwellers
import me.vangoo.mysteries.world.Otherworlds
import me.vangoo.mysteries.world.SpiritBearings
import me.vangoo.mysteries.world.SpiritWorld
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext
import net.minecraft.core.BlockPos
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.PositionMoveRotation
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.Vec3
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * The Spirit World as a Traveller lives it (Door plan, §4): in by a door, what one steers by, the island of the way out,
 * the rule of the gaze with the Eye and the jellyfish, the castle. The gametest server has no such dimension, so what
 * happens there is checked here too: every `check` is a rule, every frame a look.
 *
 * Frames: `mod/build/run/clientGameTest/screenshots/door-spirit-*`.
 */
@Suppress("UnstableApiUsage")
abstract class DoorSpirit_ : FabricClientGameTest {

    /** A real world, with villages in it; [scene] starts at home, a Door of Sequence 5 with the interface hidden. */
    protected fun scene(context: ClientGameTestContext, flat: Boolean = false, scene: (TestServerContext) -> Unit) {
        if (skipped()) return
        context.worldBuilder().setUseConsistentSettings(flat).create().use { world ->
            world.connection.waitForChunksRender()
            val server = world.server
            server.runCommand("gamerule advance_time false")
            server.runCommand("gamemode survival @a")
            // Nobody comes by on their own while a scene is on.
            server.runCommand("gamerule spawn_mobs false")
            server.runCommand("time set noon")
            server.runCommand("mysteries become Door 5 @a")
            context.runOnClient<Throwable> { if (!it.gui.hud.isHidden()) it.gui.hud.toggle() }
            context.waitTicks(10)
            try { scene(server) } finally { context.runOnClient<Throwable> { if (it.gui.hud.isHidden()) it.gui.hud.toggle() } }
        }
    }

    /** Straight in, no door: for the scenes that are not about it. */
    protected fun plunge(context: ClientGameTestContext, server: TestServerContext) {
        server.on { srv, me -> SpiritWorld.enter(me, srv.spirit) }
        context.waitTicks(40)
        check(server.computeOnServer<Boolean, Throwable> { srv -> srv.me.let { SpiritWorld.holds(it) && it.abilities.flying } }) { "Not afloat in the Spirit World" }
    }

    protected fun cast(server: TestServerContext, identity: String) = server.on { _, me ->
        val beyonder = AbilityServices.beyonders.of(me.uuid)!!
        AbilityServices.cooldowns.forget(me.uuid)
        beyonder.setSpirituality(Spirituality.full(beyonder.maxSpirituality))
        AbilityRequests.cast(me, AbilityIdentity.of(identity))
    }

    protected fun look(server: TestServerContext, at: Vec3, from: Vec3? = null) = server.on { _, me ->
        val place = from ?: me.position()
        val to = at.subtract(place.add(0.0, me.eyeHeight.toDouble(), 0.0))
        val yaw = Math.toDegrees(atan2(-to.x, to.z)).toFloat()
        val pitch = Math.toDegrees(-atan2(to.y, hypot(to.x, to.z))).toFloat()
        me.connection.teleport(PositionMoveRotation(place, Vec3.ZERO, yaw, pitch), emptySet())
    }

    /** One dweller [off] the player, going nowhere in particular; answers its id. */
    protected fun dweller(server: TestServerContext, kind: SpiritDweller.Kind, off: Vec3): Int = server.computeOnServer<Int, Throwable> { srv ->
        val me = srv.me
        srv.spirit.allEntities.filterIsInstance<SpiritDweller>().filter { it.kind != SpiritDweller.Kind.LADY }.forEach { it.discard() }
        SpiritDweller(ModEntities.SPIRIT_DWELLER, srv.spirit).also {
            it.kind = kind
            it.setPos(me.position().add(off))
            srv.spirit.addFreshEntity(it)
        }.id
    }

    protected fun <T> of(server: TestServerContext, id: Int, read: (SpiritDweller) -> T): T? =
        server.computeOnServer<T?, Throwable> { srv -> (srv.spirit.getEntity(id) as? SpiritDweller)?.let(read) }

    /** Turns the player's back on it. */
    protected fun away(server: TestServerContext, id: Int) {
        val (eye, it) = server.computeOnServer<Pair<Vec3, Vec3>, Throwable> { srv -> srv.me.eyePosition to srv.spirit.getEntity(id)!!.position() }
        look(server, eye.add(eye.subtract(it)))
    }

    protected fun loss(server: TestServerContext): Int = server.computeOnServer<Int, Throwable> { srv -> AbilityServices.beyonders.of(srv.me.uuid)!!.sanityLoss.scale }

    protected val MinecraftServer.me: ServerPlayer get() = playerList.players.first()
    protected val MinecraftServer.spirit: ServerLevel get() = SpiritWorld.of(this)!!

    protected fun TestServerContext.on(block: (MinecraftServer, ServerPlayer) -> Unit) = runOnServer<Throwable> { srv -> block(srv, srv.me) }
}

/** In by the door, the thread, a village and a lodestone, the lights at rest, and out by an island. */
class DoorSpiritSeaClientGameTest : DoorSpirit_() {

    override fun runTest(context: ClientGameTestContext) = scene(context) { server ->
        // Beside a village, so it is there to be seen; and a lodestone not far from it.
        val village = server.computeOnServer<Vec3?, Throwable> { srv ->
            val home = srv.overworld()
            SpiritBearings.villageSpots(home, srv.me.x, srv.me.z, 3000.0).sortedBy { hypot(it.middleBlockX - srv.me.x, it.middleBlockZ - srv.me.z) }
                .firstNotNullOfOrNull { SpiritBearings.lay(home, it) }?.at?.let(Vec3::atLowerCornerOf)
        } ?: error("No village within three thousand blocks")
        server.on { srv, me ->
            val (x, z) = village.x - 60 to village.z - 40
            val home = srv.overworld()
            me.teleportTo(x, Otherworlds.surface(home, x, z), z)
        }
        context.waitTicks(60)
        server.on { srv, me ->
            val at = me.blockPosition().offset(-30, 0, 24)
            srv.overworld().setBlockAndUpdate(BlockPos(at.x, Otherworlds.surface(srv.overworld(), at.x.toDouble(), at.z.toDouble()).toInt(), at.z), Blocks.LODESTONE.defaultBlockState())
            // Level ground to set a door on.
            for (dx in -3..3) for (dz in -3..3) for (y in 0..3) srv.overworld().setBlockAndUpdate(me.blockPosition().offset(dx, y, dz), Blocks.AIR.defaultBlockState())
            for (dx in -3..3) for (dz in -3..3) srv.overworld().setBlockAndUpdate(me.blockPosition().offset(dx, -1, dz), Blocks.STONE.defaultBlockState())
        }
        context.waitTicks(10)
        cast(server, "door_travellers_door")
        context.waitTicks(30)
        context.takeScreenshot("door-spirit-01-door")
        server.on { _, me -> me.teleportTo(me.x + me.lookAngle.x * 2.2, me.y, me.z + me.lookAngle.z * 2.2) }
        context.waitTicks(50)
        check(server.computeOnServer<Boolean, Throwable> { srv -> SpiritWorld.holds(srv.me) }) { "The door led nowhere" }
        context.takeScreenshot("door-spirit-02-in")

        context.waitTicks(60)
        look(server, village)
        context.waitTicks(20)
        context.takeScreenshot("door-spirit-03-village")
        look(server, village, village.add(-34.0, 26.0, -22.0))
        context.waitTicks(20)
        context.takeScreenshot("door-spirit-04-village-near")
        look(server, village, village.add(-240.0, 40.0, -160.0))
        context.waitTicks(60)
        context.takeScreenshot("door-spirit-05-village-far")
        val entry = server.computeOnServer<Vec3, Throwable> { srv -> Otherworlds.homeOf(srv.me)!!.second }
        look(server, Vec3(entry.x, SpiritWorld.HEIGHT, entry.z))
        context.waitTicks(10)
        context.takeScreenshot("door-spirit-06-thread")
        look(server, Vec3(entry.x - 30, SpiritWorld.HEIGHT - 4, entry.z + 24), Vec3(entry.x + 10, SpiritWorld.HEIGHT, entry.z))
        context.waitTicks(10)
        context.takeScreenshot("door-spirit-07-lodestone")

        // Out: a punch brings the door and the island round it.
        server.on { _, me -> me.connection.teleport(PositionMoveRotation(Vec3(entry.x + 5, SpiritWorld.HEIGHT + 20, entry.z + 5), Vec3.ZERO, 40f, 10f), emptySet()) }
        context.waitTicks(40)
        // The castle may stand here by the world's own chance: what counts is that nothing is added to what there was.
        val bare = blocks(server, server.at(Vec3.ZERO))
        // Everything on the island that grows is made to try at once, by a pond at its rim.
        server.on { srv, me ->
            val home = srv.overworld()
            for (dx in 38..41) for (dz in -2..2) {
                val (x, z) = me.blockX + dx to me.blockZ + dz
                val top = Otherworlds.surface(home, x.toDouble(), z.toDouble()).toInt() - 1
                home.setBlockAndUpdate(BlockPos(x, top, z), if (dz in -1..1) Blocks.WATER.defaultBlockState() else Blocks.GRASS_BLOCK.defaultBlockState())
            }
        }
        server.runCommand("gamerule random_tick_speed 400")
        server.on { _, me -> me.swing(InteractionHand.MAIN_HAND, true) }
        context.waitTicks(45)
        context.takeScreenshot("door-spirit-08-island-on-it")
        val door = server.computeOnServer<Vec3, Throwable> { srv -> srv.me.position() }
        look(server, door.add(0.0, -6.0, 0.0), door.add(-52.0, 16.0, -52.0))
        context.waitTicks(20)
        context.takeScreenshot("door-spirit-09-island")
        look(server, door.add(0.0, -6.0, 0.0), door.add(-46.0, -30.0, 40.0))
        context.waitTicks(20)
        context.takeScreenshot("door-spirit-10-island-under")
        val island = blocks(server, door)
        check(island.values.sum() > bare.values.sum() + 1000) { "No island: $island" }
        // It stands fifteen seconds and goes back from the rim inwards.
        context.waitTicks(230)
        context.takeScreenshot("door-spirit-11-island-going")
        context.waitTicks(60)
        val left = blocks(server, door)
        check(left == bare) { "The island left something behind: $bare -> $left" }
        check(server.computeOnServer<Boolean, Throwable> { srv -> SpiritWorld.holds(srv.me) }) { "Thrown out long before the spirituality ran out" }
        // The end of it: the sea goes dark first, and only then lets go.
        val beyonder = server.computeOnServer<me.vangoo.domain.entities.Beyonder, Throwable> { srv -> AbilityServices.beyonders.of(srv.me.uuid)!! }
        look(server, village)
        server.on { _, _ -> beyonder.setSpirituality(Spirituality.of(130, beyonder.maxSpirituality)) }
        for ((ticks, name) in listOf(150 to "half", 100 to "late")) {
            context.waitTicks(ticks)
            check(server.computeOnServer<Boolean, Throwable> { srv -> SpiritWorld.holds(srv.me) }) { "Let go of too early" }
            context.takeScreenshot("door-spirit-12-ebb-$name")
        }
        context.waitTicks(110)
        check(server.computeOnServer<Boolean, Throwable> { srv -> srv.me.level() === srv.overworld() && !srv.me.abilities.flying }) { "Not home" }
    }
}

/** What stands within an island's reach of [middle], by kind. */
@Suppress("UnstableApiUsage")
private fun blocks(server: TestServerContext, middle: Vec3): Map<String, Int> = server.computeOnServer<Map<String, Int>, Throwable> { srv ->
    val at = BlockPos.containing(middle)
    BlockPos.betweenClosed(at.offset(-54, -45, -54), at.offset(54, 45, 54)).map { SpiritWorld.of(srv)!!.getBlockState(it) }
        .filter { !it.isAir }.groupingBy { it.block.descriptionId }.eachCount()
}

/** Looked at for three seconds it looks back; looked away from it goes. */
class DoorSpiritEyeClientGameTest : DoorSpirit_() {

    override fun runTest(context: ClientGameTestContext) = scene(context, flat = true) { server ->
        plunge(context, server)
        val eye = dweller(server, SpiritDweller.Kind.EYE, Vec3(3.0, 2.0, 24.0))
        // Beside it, not at it: it is only passing.
        look(server, server.at(Vec3(40.0, 0.0, 6.0)))
        context.waitTicks(70)
        check(of(server, eye) { it.interest } == 0f) { "It noticed one who was not looking" }
        follow(context, server, eye, 20)
        context.takeScreenshot("door-spirit-eye-1-passing")
        follow(context, server, eye, 28)
        context.takeScreenshot("door-spirit-eye-2-noticing")
        check(of(server, eye) { !it.hunting && it.interest > 0.5f } == true) { "Two seconds and a half: ${of(server, eye) { it.interest }}" }
        val before = loss(server)
        follow(context, server, eye, 24)
        check(of(server, eye) { it.hunting } == true) { "Stared at for three seconds, it did not come" }
        follow(context, server, eye, 60)
        context.takeScreenshot("door-spirit-eye-3-come")
        check(loss(server) > before) { "It did not press on the mind" }
        // The way out: turn away and keep turned away.
        away(server, eye)
        context.waitTicks(40)
        check(of(server, eye) { it.leaving } != false) { "Turned away from, it stayed" }
        context.waitTicks(60)
        check(of(server, eye) { true } == null) { "It did not melt away" }
    }
}

/** The jellyfish: noticed, grasped, dragged in, bitten; and torn loose from by a blink. */
class DoorSpiritJellyfishClientGameTest : DoorSpirit_() {

    override fun runTest(context: ClientGameTestContext) = scene(context, flat = true) { server ->
        plunge(context, server)
        var jelly = dweller(server, SpiritDweller.Kind.JELLYFISH, Vec3(4.0, 6.0, 30.0))
        context.waitTicks(60)
        look(server, server.at(Vec3(0.0, 2.0, 30.0)))
        context.waitTicks(4)
        context.takeScreenshot("door-spirit-jelly-1-passing")
        // Its edge lights up as it takes notice: that is all the warning there is.
        for (i in 0 until 60) if (of(server, jelly) { it.interest < 0.75f } == true) follow(context, server, jelly, 1)
        context.takeScreenshot("door-spirit-jelly-1-noticing")
        // Three seconds of staring, then it swims within reach.
        for (i in 0 until 140) if (of(server, jelly) { it.hunting } != true) follow(context, server, jelly, 1)
        check(of(server, jelly) { it.hunting } == true) { "It did not take hold: ${of(server, jelly) { it.interest }}" }
        val far = far(server, jelly)
        context.waitTicks(14)
        context.takeScreenshot("door-spirit-jelly-2-grasp")
        check(server.computeOnServer<Boolean, Throwable> { srv -> srv.me.uuid in SpiritDwellers.held }) { "Not in its hold" }
        context.waitTicks(40)
        context.takeScreenshot("door-spirit-jelly-3-drag")
        println("DOOR SPIRIT jelly: $far -> ${far(server, jelly)}")
        check(far(server, jelly) < far - 3) { "It does not drag: $far -> ${far(server, jelly)}" }
        context.runOnClient<Throwable> { it.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK) }
        context.waitTicks(3)
        context.takeScreenshot("door-spirit-jelly-3-drag-behind")
        context.runOnClient<Throwable> { it.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON) }
        // A blink tears one loose.
        away(server, jelly)
        context.waitTicks(3)
        cast(server, "door_blink")
        context.waitTicks(15)
        check(of(server, jelly) { it.leaving } != false) { "A blink did not tear loose" }
        check(server.computeOnServer<Boolean, Throwable> { srv -> srv.me.uuid !in SpiritDwellers.held }) { "Still held" }

        // And once more, to the end of it: it stings, never to death, and it lets go.
        jelly = dweller(server, SpiritDweller.Kind.JELLYFISH, Vec3(2.0, 5.0, 17.0))
        val before = loss(server)
        context.waitTicks(50)
        for (i in 0 until 140) if (of(server, jelly) { it.hunting } != true) follow(context, server, jelly, 1)
        context.waitTicks(60)
        repeat(3) {
            // One turn, not a hold: a teleport a tick would keep the body from being dragged at all.
            follow(context, server, jelly, 1)
            // To the tick the sting is on its way, then to the one it has just landed.
            for ((phase, name) in listOf(17 to "runs", 1 to "lands")) {
                for (i in 0 until SpiritDweller.BITE_TICKS) if (of(server, jelly) { d -> d.huntAge % SpiritDweller.BITE_TICKS } != phase) context.waitTick()
                context.takeScreenshot("door-spirit-jelly-4-sting-${it + 1}-$name")
            }
        }
        context.waitTicks(80)
        check(loss(server) > before) { "It did not sting" }
        check(server.computeOnServer<Boolean, Throwable> { srv -> srv.me.isAlive && srv.me.uuid !in SpiritDwellers.held }) { "It did not let go" }
    }

    private fun far(server: TestServerContext, id: Int): Double =
        server.computeOnServer<Double, Throwable> { srv -> srv.spirit.getEntity(id)?.distanceTo(srv.me)?.toDouble() ?: Double.MAX_VALUE }
}

/** The castle, as the world itself lays it, and the lady on its spire. */
class DoorSpiritCastleClientGameTest : DoorSpirit_() {

    override fun runTest(context: ClientGameTestContext) = scene(context) { server ->
        plunge(context, server)
        // Where the seed would lay castles, and how far the nearest village's projection is from each.
        val gaps = server.computeOnServer<List<Double>, Throwable> { srv ->
            val state = srv.spirit.chunkSource.generatorState
            val placement = state.possibleStructureSets().single().value().placement() as RandomSpreadStructurePlacement
            (-12..12).flatMap { x -> (-12..12).map { z -> placement.getPotentialStructureChunk(state.levelSeed, x * placement.spacing(), z * placement.spacing()) } }
                .filter { placement.isStructureChunk(state, it.x, it.z) }
                .map { castle ->
                    SpiritBearings.villageSpots(srv.overworld(), castle.middleBlockX.toDouble(), castle.middleBlockZ.toDouble(), 600.0)
                        .minOfOrNull { hypot((it.x - castle.x) * 16.0, (it.z - castle.z) * 16.0) } ?: 600.0
                }
        }
        println("DOOR SPIRIT castles: ${gaps.size} of 625, the nearest village ${gaps.min()} blocks off")
        check(gaps.size > 150) { "Hardly any castle is left: ${gaps.size}" }
        check(gaps.min() > 160) { "A castle stands in a village: ${gaps.min()}" }
        server.runCommand("execute in mysteries_above:spirit_sea positioned 200 380 200 run forceload add 168 168 232 232")
        context.waitTicks(20)
        server.runCommand("execute in mysteries_above:spirit_sea run place structure mysteries_above:spirit_castle 200 380 200")
        context.waitTicks(20)
        val lady = server.computeOnServer<Vec3?, Throwable> { srv -> srv.spirit.allEntities.firstOrNull { (it as? SpiritDweller)?.kind == SpiritDweller.Kind.LADY }?.position() }
            ?: error("No lady on the spire")
        println("DOOR SPIRIT lady at $lady; the nearest castle: " + server.computeOnServer<String, Throwable> { srv ->
            val set = srv.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.STRUCTURE).listElements().filter { it.key().identifier().path == "spirit_castle" }.toList()
            srv.spirit.chunkSource.generator.findNearestMapStructure(srv.spirit, net.minecraft.core.HolderSet.direct(set), BlockPos.ZERO, 100, false)?.first.toString()
        })
        look(server, lady.add(0.0, -32.0, 0.0), lady.add(-58.0, -26.0, -62.0))
        context.waitTicks(80)
        context.takeScreenshot("door-spirit-castle-1")
        look(server, lady.add(0.0, -46.0, 0.0), lady.add(8.0, -50.0, -40.0))
        context.waitTicks(40)
        context.takeScreenshot("door-spirit-castle-2-gate")
        look(server, lady.add(0.0, -12.0, 0.0), lady.add(14.0, -14.0, -20.0))
        context.waitTicks(40)
        context.takeScreenshot("door-spirit-castle-3-spire")
        look(server, lady.add(0.0, 2.6, 0.0), lady.add(2.5, 1.6, -6.0))
        context.waitTicks(80)
        context.takeScreenshot("door-spirit-castle-4-lady")
        look(server, lady.add(0.0, 2.6, 0.0), lady.add(-3.4, 2.0, 2.4))
        context.waitTicks(70)
        context.takeScreenshot("door-spirit-castle-5-lady-near")
    }
}

/** Keeps the player's eye on the dweller for [ticks], as one who cannot look away would. */
@Suppress("UnstableApiUsage")
private fun follow(context: ClientGameTestContext, server: TestServerContext, id: Int, ticks: Int) = repeat(ticks) {
    server.runOnServer<Throwable> { srv ->
        val me = srv.playerList.players.first()
        val to = (SpiritWorld.of(srv)!!.getEntity(id) ?: return@runOnServer).position().subtract(me.eyePosition)
        val yaw = Math.toDegrees(atan2(-to.x, to.z)).toFloat()
        val pitch = Math.toDegrees(-atan2(to.y, hypot(to.x, to.z))).toFloat()
        me.connection.teleport(PositionMoveRotation(Vec3.ZERO, Vec3.ZERO, yaw, pitch), setOf(net.minecraft.world.entity.Relative.X, net.minecraft.world.entity.Relative.Y, net.minecraft.world.entity.Relative.Z, net.minecraft.world.entity.Relative.DELTA_X, net.minecraft.world.entity.Relative.DELTA_Y, net.minecraft.world.entity.Relative.DELTA_Z))
    }
    context.waitTick()
}

@Suppress("UnstableApiUsage")
private fun TestServerContext.at(off: Vec3): Vec3 = computeOnServer<Vec3, Throwable> { srv -> srv.playerList.players.first().position().add(off) }
