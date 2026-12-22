package me.vangoo.mysteries.gametest

import me.vangoo.mysteries.client.render.DoorSpike
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.world.SpiritWorld
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.Registries
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.PositionMoveRotation
import net.minecraft.world.entity.ai.attributes.AttributeModifier
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.levelgen.structure.BuiltinStructureSets
import net.minecraft.world.level.levelgen.structure.StructureCheckResult
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement
import net.minecraft.world.phys.Vec3

/**
 * Phase 0 of the Door plan (`docs/pathways/door-rework-plan.md`, §8): spikes, each a yes or a no with a frame. Throwaway.
 * Frames: `mod/build/run/clientGameTest/screenshots/door-spike-*`; the numbers are printed as `DOOR SPIKE`.
 */
@Suppress("UnstableApiUsage")
abstract class DoorSpike_(private val parts: String) : FabricClientGameTest {

    override fun runTest(context: ClientGameTestContext) {
        if (skipped()) return
        context.worldBuilder().create().use { world ->
            world.connection.waitForChunksRender()
            val server = world.server
            server.runCommand("gamerule doDaylightCycle false")
            server.runCommand("weather clear")
            server.runCommand("gamemode creative @a")
            server.runCommand("time set noon")
            context.runOnClient<Throwable> { if (!it.gui.hud.isHidden()) it.gui.hud.toggle(); it.options.cloudStatus().set(net.minecraft.client.CloudStatus.FANCY) }
            val o = server.computeOnServer<BlockPos, Throwable> { srv -> srv.playerList.players.first().blockPosition() }
            fun stand(x: Double, y: Double, z: Double, yaw: Float, pitch: Float, settle: Int = 8) {
                server.on { _, me -> me.connection.teleport(PositionMoveRotation(Vec3(o.x + x, o.y + y, o.z + z), Vec3.ZERO, yaw, pitch), emptySet()) }
                context.waitTicks(settle)
            }

            if ('a' in parts) {
            // (a) A closed room behind a wall three thick, lit by its own torch, somebody in it; a window only I see.
            server.on { srv, _ ->
                val level = srv.overworld()
                for (x in -4..4) for (y in -1..4) for (z in 2..12) {
                    val shell = y == -1 || y == 4 || x == -4 || x == 4 || z <= 4 || z == 12
                    level.setBlockAndUpdate(o.offset(x, y, z), (if (shell) Blocks.STONE_BRICKS else Blocks.AIR).defaultBlockState())
                }
                level.setBlockAndUpdate(o.offset(2, 0, 10), Blocks.TORCH.defaultBlockState())
                level.setBlockAndUpdate(o.offset(-2, 0, 10), Blocks.BOOKSHELF.defaultBlockState())
            }
            server.runCommand("summon minecraft:villager ${o.x + 0.5} ${o.y} ${o.z + 8.5} {NoAI:1b,Rotation:[180f,0f]}")
            stand(0.5, 0.0, 0.6, 0f, 0f, 20)
            context.takeScreenshot("door-spike-a1-wall")
            val hole = (2..4).map { o.offset(0, 1, it) }
            server.on { _, me -> for (at in hole) me.connection.send(ClientboundBlockUpdatePacket(at, Blocks.AIR.defaultBlockState())) }
            context.waitTicks(1)
            context.takeScreenshot("door-spike-a2-open-first")
            context.waitTicks(10)
            context.takeScreenshot("door-spike-a3-open")
            println("DOOR SPIKE (a) open: client " + hole.map { at -> context.computeOnClient<String, Throwable> { mc -> mc.level!!.getBlockState(at).block.descriptionId } } +
                ", server " + server.computeOnServer<String, Throwable> { srv -> hole.map { srv.overworld().getBlockState(it).block.descriptionId }.toString() })
            server.on { srv, me -> for (at in hole) me.connection.send(ClientboundBlockUpdatePacket(srv.overworld(), at)) }
            context.waitTicks(1)
            context.takeScreenshot("door-spike-a4-shut-first")
            context.waitTicks(10)
            context.takeScreenshot("door-spike-a5-shut")
            }

            if ('d' in parts) {
            // (d) The cloth, by its age.
            stand(-12.5, 0.0, 0.5, 0f, 4f)
            server.on { srv, _ -> for (z in 7..9) srv.overworld().setBlockAndUpdate(o.offset(-13, 0, z), Blocks.GOLD_BLOCK.defaultBlockState()) }
            context.runOnClient<Throwable> {
                DoorSpike.fist = Vec3(o.x - 11.6, o.y + 1.2, o.z + 1.6)
                DoorSpike.cloth = Vec3(o.x - 12.5, o.y.toDouble(), o.z + 5.0)
            }
            for (age in listOf(2, 5, 8, 11, 30, 45, 64, 68, 74)) {
                context.runOnClient<Throwable> { DoorSpike.clothAge = age.toFloat() }
                context.waitTicks(1)
                context.takeScreenshot("door-spike-d-cloth-%02d".format(age))
            }
            context.runOnClient<Throwable> { DoorSpike.cloth = null }
            }

            if ('c' in parts) {
            // (c) The fog: from outside, at its rim, inside, and at night.
            server.on { srv, _ -> for ((dx, dz) in listOf(0 to 3, 3 to 6, -2 to 9)) srv.overworld().setBlockAndUpdate(o.offset(-30 + dx, 0, 14 + dz), Blocks.GOLD_BLOCK.defaultBlockState()) }
            context.runOnClient<Throwable> { DoorSpike.fog = Vec3(o.x - 29.5, o.y.toDouble(), o.z + 18.0) }
            stand(-29.5, 2.0, -1.0, 0f, 8f)
            for (grown in listOf(0.35f, 0.7f, 1f)) {
                context.runOnClient<Throwable> { DoorSpike.fogGrown = grown }
                context.waitTicks(1)
                context.takeScreenshot("door-spike-c1-outside-${(grown * 100).toInt()}")
            }
            stand(-29.5, 0.0, 9.0, 0f, 0f)
            context.takeScreenshot("door-spike-c2-rim")
            stand(-29.5, 0.0, 15.0, 0f, 0f)
            context.takeScreenshot("door-spike-c3-inside")
            server.runCommand("time set midnight")
            stand(-29.5, 2.0, -1.0, 0f, 8f, 20)
            context.takeScreenshot("door-spike-c4-night")
            context.runOnClient<Throwable> { DoorSpike.fog = null }
            }

            if ('e' in parts) {
            // (e) Slipping: the same shove on stone, on stone with the attribute, on blue ice; my own client moves me.
            server.runCommand("gamemode survival @a")
            fun slide(label: String, modifier: Double?, floor: net.minecraft.world.level.block.Block) {
                server.on { srv, me ->
                    for (x in -1..1) for (z in 0..40) srv.overworld().setBlockAndUpdate(o.offset(30 + x, -1, z), floor.defaultBlockState())
                    val slip = me.getAttribute(Attributes.FRICTION_MODIFIER)!!
                    slip.removeModifier(modId("slip"))
                    modifier?.let { slip.addTransientModifier(AttributeModifier(modId("slip"), it, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL)) }
                }
                stand(30.5, 0.0, 1.5, 0f, 0f, 10)
                context.runOnClient<Throwable> { it.player!!.setDeltaMovement(0.0, 0.0, 0.4) }
                context.waitTicks(40)
                val (mine, theirs) = context.computeOnClient<Double, Throwable> { it.player!!.z } to
                    server.computeOnServer<Double, Throwable> { srv -> srv.playerList.players.first().z }
                println("DOOR SPIKE (e) $label: client slid %.2f, server %.2f".format(mine - o.z - 1.5, theirs - o.z - 1.5))
            }
            slide("stone", null, Blocks.STONE)
            slide("stone, friction x0.05", -0.95, Blocks.STONE)
            slide("blue ice", null, Blocks.BLUE_ICE)
            server.on { _, me -> me.getAttribute(Attributes.FRICTION_MODIFIER)!!.removeModifier(modId("slip")) }

            server.runCommand("gamemode creative @a")
            }

            if ('g' in parts) {
            // (g) The star: by night, by day, behind a wall, against the clouds.
            context.runOnClient<Throwable> { DoorSpike.star = Vec3(0.12, 0.42, 1.0) }
            stand(-50.5, 0.0, 0.5, 0f, -18f, 15)
            context.takeScreenshot("door-spike-g1-star-night")
            server.runCommand("time set noon")
            context.waitTicks(20)
            context.takeScreenshot("door-spike-g2-star-day")
            server.on { srv, _ -> for (x in -4..4) for (y in 0..7) srv.overworld().setBlockAndUpdate(o.offset(-51 + x, y, 6), Blocks.STONE.defaultBlockState()) }
            context.waitTicks(20)
            context.takeScreenshot("door-spike-g3-star-hidden")
            server.on { _, me -> me.abilities.flying = true; me.onUpdateAbilities() }
            stand(-50.5, 330.0, 20.5, 0f, 50f, 20)
            context.runOnClient<Throwable> { DoorSpike.star = Vec3(0.0, -1.0, 0.9) }
            context.waitTicks(15)
            context.takeScreenshot("door-spike-g4-star-clouds")
            context.runOnClient<Throwable> { DoorSpike.star = null }
            }

            if ('b' in parts) {
            // (b) The Spirit World: no ground, the sea on every side, an island of real blocks to measure it by.
            server.runCommand("gamemode creative @a")
            server.on { srv, me ->
                val level = SpiritWorld.of(srv)!!
                me.teleportTo(level, 0.5, 400.0, 0.5, emptySet(), 0f, 0f, true)
                me.abilities.flying = true
                me.onUpdateAbilities()
                me.addEffect(net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.NIGHT_VISION, -1, 0, true, false, false))
                for (x in -6..6) for (z in -6..6) for (y in 0..5) {
                    if (x * x + z * z > (y + 1.5) * (y + 1.5)) continue
                    level.setBlockAndUpdate(BlockPos(x, 391 + y, 24 + z), (if (y == 5) Blocks.GRASS_BLOCK else if (y > 2) Blocks.DIRT else Blocks.STONE).defaultBlockState())
                }
                for (y in 0..3) level.setBlockAndUpdate(BlockPos(2, 397 + y, 25), Blocks.OAK_LOG.defaultBlockState())
                for (x in 0..4) for (z in 23..27) level.setBlockAndUpdate(BlockPos(x, 401, z), Blocks.OAK_LEAVES.defaultBlockState())
            }
            context.waitTicks(60)
            fun look(name: String, at: Vec3, yaw: Float, pitch: Float, settle: Int = 14) {
                server.on { _, me -> me.connection.teleport(PositionMoveRotation(at, Vec3.ZERO, yaw, pitch), emptySet()) }
                context.waitTicks(settle)
                context.takeScreenshot("door-spike-b-$name")
            }
            val spot = Vec3(0.5, 400.0, 0.5)
            look("1-level", spot, 0f, 6f)
            look("2-left", spot, 90f, 0f)
            look("3-behind", spot, 180f, 0f)
            look("4-up", spot, 0f, -80f)
            look("5-down", spot, 0f, 80f)
            look("6-level-later", spot, 0f, 6f, 100)
            look("7-far-on", spot.add(120.0, 0.0, 0.0), 0f, 6f)
            // Flying on through it, a step at a time, and the same place a second apart: how it moves.
            for (i in 0..5) look("8-fly-$i", spot.add(200.0, 30.0 * i, 40.0 * i), 20f, 0f, 4)
            for (i in 0..3) look("9-second-$i", spot.add(200.0, 0.0, 0.0), 20f, 0f, 20)
            context.runOnClient<Throwable> { it.options.framerateLimit().set(260); it.options.enableVsync().set(false) }
            for ((name, pitch) in listOf("level" to 0f, "up" to -80f, "island" to 6f)) {
                server.on { _, me -> me.connection.teleport(PositionMoveRotation(if (name == "island") Vec3(0.5, 398.0, 12.0) else spot, Vec3.ZERO, 0f, pitch), emptySet()) }
                context.waitTicks(50)
                context.runOnClient<Throwable> { println("DOOR SPIKE (b) fps looking $name: ${it.fps} at ${it.window.width}x${it.window.height}") }
            }
            }

        }
        context.runOnClient<Throwable> { if (it.gui.hud.isHidden()) it.gui.hud.toggle() }
    }

    private fun TestServerContext.on(block: (MinecraftServer, ServerPlayer) -> Unit) =
        runOnServer<Throwable> { srv -> block(srv, srv.playerList.players.first()) }
}

class DoorSpikeRestClientGameTest : DoorSpike_("adeg")
class DoorSpikeFogClientGameTest : DoorSpike_("c")
class DoorSpikeSeaClientGameTest : DoorSpike_("b")

/** Spike (f), in a world of its own: run with `-Ponly=doorvillages`. */
@Suppress("UnstableApiUsage")
class DoorVillagesClientGameTest : FabricClientGameTest {

    override fun runTest(context: ClientGameTestContext) {
        if (skipped()) return
        villages(context)
    }

    /** (f) The villages of a real world within reach, reckoned from the seed and the climate, no chunk touched. */
    private fun villages(context: ClientGameTestContext) {
        context.worldBuilder().setUseConsistentSettings(false).create().use { world ->
            world.connection.waitForChunksRender()
            println("DOOR SPIKE (f) " + world.server.computeOnServer<String, Throwable> { srv ->
                val level = srv.overworld()
                val source = level.chunkSource
                val state = source.generatorState
                val set = srv.registryAccess().lookupOrThrow(Registries.STRUCTURE_SET).getOrThrow(BuiltinStructureSets.VILLAGES).value()
                val placement = set.placement() as RandomSpreadStructurePlacement
                val start = System.nanoTime()
                val here = srv.playerList.players.first().chunkPosition()
                val reach = 1500 / 16
                val spacing = placement.spacing()
                val spots = ArrayList<ChunkPos>()
                for (rx in Math.floorDiv(here.x - reach, spacing)..Math.floorDiv(here.x + reach, spacing))
                    for (rz in Math.floorDiv(here.z - reach, spacing)..Math.floorDiv(here.z + reach, spacing))
                        spots += placement.getPotentialStructureChunk(state.levelSeed, rx * spacing, rz * spacing)
                val sampler = state.randomState().sampler()
                val biomes = source.generator.biomeSource
                val guessed = spots.filter { c ->
                    val y = source.generator.getBaseHeight(c.middleBlockX, c.middleBlockZ, net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE_WG, level, state.randomState())
                    val biome = biomes.getNoiseBiome(c.middleBlockX shr 2, y shr 2, c.middleBlockZ shr 2, sampler)
                    set.structures().any { biome in it.structure().value().biomes() }
                }
                val guess = (System.nanoTime() - start) / 1e6
                val again = System.nanoTime()
                val real = spots.filter { c ->
                    set.structures().any { level.structureManager().checkStructurePresence(c, it.structure().value(), placement, false) != StructureCheckResult.START_NOT_PRESENT }
                }
                "seed=${state.levelSeed} candidates=${spots.size} guessed=${guessed.size} in %.1f ms; vanilla's own check=${real.size} in %.1f ms; both=${guessed.count { it in real }}"
                    .format(guess, (System.nanoTime() - again) / 1e6)
            })
        }
    }
}
