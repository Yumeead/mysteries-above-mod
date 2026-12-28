package me.vangoo.mysteries.gametest

import me.vangoo.domain.PathwayBranding
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.client.render.WorldEffects
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.DoorEnd
import me.vangoo.mysteries.net.payload.DoorKind
import me.vangoo.mysteries.net.payload.EdictKind
import me.vangoo.mysteries.net.payload.JusticiarShape
import me.vangoo.mysteries.net.payload.DoorShape
import me.vangoo.mysteries.net.payload.WorldEffectPayload
import me.vangoo.mysteries.net.payload.DoorShape.Peephole
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext
import net.minecraft.client.CameraType
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.PositionMoveRotation
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.DoorBlock
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf
import net.minecraft.world.phys.Vec3
import kotlin.math.PI

/**
 * Phase 1 of the Door plan: the doors with their air, dust and ends, the rusted leaf, a lock, bonds, and the peephole from
 * both sides. Figures whose look alone is in question are handed straight to the client; the rest are cast for real.
 *
 * Frames: `mod/build/run/clientGameTest/screenshots/door-kit-*`.
 */
@Suppress("UnstableApiUsage")
abstract class DoorKit(private val parts: String) : FabricClientGameTest {

    override fun runTest(context: ClientGameTestContext) {
        if (skipped()) return
        context.worldBuilder().create().use { world ->
            world.connection.waitForChunksRender()
            val server = world.server
            server.runCommand("gamerule doDaylightCycle false")
            server.runCommand("weather clear")
            server.runCommand("gamemode creative @a")
            server.runCommand("time set noon")
            server.runCommand("mysteries become Door 7 @a")
            val hidden = context.computeOnClient<Boolean, Throwable> { it.gui.hud.isHidden().also { was -> if (!was) it.gui.hud.toggle() } }
            val o = server.computeOnServer<BlockPos, Throwable> { srv -> srv.playerList.players.first().blockPosition() }
            val color = PathwayBranding.liquidOf("Door").packed
            fun at(x: Double, y: Double, z: Double) = Vec3(o.x + x, o.y + y, o.z + z)
            fun stand(x: Double, y: Double, z: Double, yaw: Float, pitch: Float, settle: Int = 8) {
                server.on { _, me -> me.connection.teleport(PositionMoveRotation(at(x, y, z), Vec3.ZERO, yaw, pitch), emptySet()) }
                context.waitTicks(settle)
            }
            fun wipe() = context.runOnClient<Throwable> { WorldEffects.clear() }
            fun show(payload: WorldEffectPayload) = context.runOnClient<Throwable> { WorldEffects.accept(payload) }
            /** Frames at the given ages of what has just been shown. */
            fun series(name: String, vararg ages: Int, at: (Int) -> Unit = {}) {
                var age = 0
                for (next in ages) {
                    if (next > age) context.waitTicks(next - age)
                    age = next
                    context.runOnClient<Throwable> { WorldEffects.held = true }
                    context.takeScreenshot("door-kit-$name-%03d".format(next))
                    context.runOnClient<Throwable> { WorldEffects.held = false }
                    at(next)
                }
            }

            // ── A wall of two bricks, three thick; and a room behind another one ──
            server.on { srv, _ ->
                val level = srv.overworld()
                for (x in -4..4) for (y in 0..3) for (z in 3..5) {
                    level.setBlockAndUpdate(o.offset(x, y, z), (if ((x + y) % 2 == 0) Blocks.STONE_BRICKS else Blocks.MOSSY_STONE_BRICKS).defaultBlockState())
                }
                for (x in 16..24) for (y in -1..4) for (z in 3..12) {
                    val shell = y == -1 || y == 4 || x == 16 || x == 24 || z <= 4 || z == 12
                    level.setBlockAndUpdate(o.offset(x, y, z), (if (shell) Blocks.STONE_BRICKS else Blocks.AIR).defaultBlockState())
                }
                level.setBlockAndUpdate(o.offset(22, 0, 10), Blocks.TORCH.defaultBlockState())
                level.setBlockAndUpdate(o.offset(18, 0, 10), Blocks.BOOKSHELF.defaultBlockState())
                level.setBlockAndUpdate(o.offset(18, 1, 10), Blocks.BOOKSHELF.defaultBlockState())
            }
            server.runCommand("summon minecraft:villager ${o.x + 20.5} ${o.y} ${o.z + 9.5} {NoAI:1b,Rotation:[180f,0f]}")
            context.waitTicks(20)

            val south = (PI / 2).toFloat()
            fun wall(end: DoorEnd) = DoorShape.Door(at(0.5, 0.0, 3.0), south, DoorKind.WALL, 50, 3.75f, color, 0x3F8A94, end)

            if ('d' in parts) {
            // Slightly from the side: the leaves, the bent bricks and the depth of the corridor all show.
            stand(1.5, 0.0, 0.7, 22f, 8f)
            show(wall(DoorEnd.STARS))
            series("wall-stars", 3, 7, 12, 30, 46) { if (it == 30) show(DoorShape.Jolt(at(0.5, 0.0, 3.0))) }
            wipe()
            stand(0.5, 0.0, 1.2, 0f, 4f)
            show(wall(DoorEnd.STARS))
            context.waitTicks(20)
            context.takeScreenshot("door-kit-wall-stars-front")
            wipe()
            show(wall(DoorEnd.GLOW))
            context.waitTicks(20)
            context.takeScreenshot("door-kit-wall-glow-front")
            wipe()

            // The shudder, tick by tick.
            stand(1.5, 0.0, 0.7, 22f, 8f)
            show(wall(DoorEnd.STARS))
            context.waitTicks(20)
            show(DoorShape.Jolt(at(0.5, 0.0, 3.0)))
            series("shudder", 0, 1, 3, 5, 8)
            wipe()

            // A door in the air, into the Spirit World.
            stand(-10.5, 0.0, 0.5, 0f, 6f)
            val spirit = DoorShape.Door(at(-10.5, 0.0, 3.4), south, DoorKind.FREE, 60, 3f, color, 0xB2A0FF, DoorEnd.SPIRIT)
            show(spirit)
            series("spirit", 5, 10, 30)
            stand(-9.0, 0.0, 1.4, 40f, 4f, 3)
            context.takeScreenshot("door-kit-spirit-near")
            wipe()

            // The rusted leaf.
            stand(-10.5, 0.0, 0.5, 0f, 6f)
            show(DoorShape.Door(at(-10.5, 0.0, 3.0), south, DoorKind.RUSTED, 44, 0f, color, color))
            series("rusted", 3, 5, 7, 8, 12, 30, 54, 60, 66)
            context.waitTicks(30)

            }
            if ('k' in parts) {
            // A lock: an iron door in a wall of its own.
            server.on { srv, _ ->
                val level = srv.overworld()
                for (x in 29..33) for (y in 0..3) level.setBlockAndUpdate(o.offset(x, y, 3), Blocks.STONE_BRICKS.defaultBlockState())
                val door = Blocks.IRON_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.SOUTH)
                level.setBlock(o.offset(31, 0, 3), door, 2)
                level.setBlock(o.offset(31, 1, 3), door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER), 2)
            }
            stand(31.5, 0.0, 1.4, 0f, 12f, 20)
            cast(server)
            context.waitTicks(1)
            series("lock", 0, 2, 5, 8, 11, 20)
            context.waitTicks(20)

            // Bonds, from the front.
            stand(-20.5, 0.0, 0.5, 0f, 0f)
            context.runOnClient<Throwable> { it.options.setCameraType(CameraType.THIRD_PERSON_FRONT) }
            server.on { _, me ->
                Restraints.hold(me, 160, me)
                ModChannels.WORLD_EFFECT.sendTo(me, JusticiarShape.Edict(EdictKind.BONDS, me.id, 0xEBC38E, 160))
            }
            context.waitTicks(40)
            context.takeScreenshot("door-kit-bonds-before")
            cast(server)
            context.waitTicks(1)
            series("bonds", 2, 6, 9, 14, 30)
            context.waitTicks(20)
            context.runOnClient<Throwable> { it.options.setCameraType(CameraType.FIRST_PERSON) }
            context.waitTicks(60)

            }
            if ('h' in parts) {
            // The peephole, by the one who looks.
            stand(20.3, 0.0, 2.45, 0f, 0f, 10)
            context.takeScreenshot("door-kit-hole-before")
            context.input.holdKey { it.keyShift }
            context.waitTicks(8)
            cast(server)
            context.waitTicks(1)
            series("hole", 0, 2, 5, 7, 14, 40)
            // Two pixels to the side: another part of the room.
            server.runCommand("execute as @a at @s run tp @s ~0.12 ~ ~-0.1")
            context.waitTicks(4)
            context.takeScreenshot("door-kit-hole-aside")
            server.runCommand("execute as @a at @s run tp @s ~-0.12 ~ ~0.3")
            context.waitTicks(4)
            context.takeScreenshot("door-kit-hole-close")
            context.input.releaseKey { it.keyShift }
            // Stepping away shuts it.
            stand(20.3, 0.0, 0.2, 0f, 0f, 1)
            series("hole-shut", 0, 2, 4, 6, 12)
            context.waitTicks(20)
            context.takeScreenshot("door-kit-hole-after")

            // What somebody beside them sees, and somebody in the room.
            stand(21.4, 0.0, 1.0, 20f, 0f)
            show(Peephole(at(20.3125, 1.5, 3.0), Vec3(0.0, 0.0, 1.0), Peephole.Kind.SEEN, 60, color))
            series("hole-seen", 3, 6, 14)
            stand(20.5, 0.0, 8.0, 180f, 0f, 3)
            show(Peephole(at(20.3125, 1.5, 5.0), Vec3(0.0, 0.0, -1.0), Peephole.Kind.SPECK, 60, color))
            series("hole-speck", 5, 8, 20)
            }
            if (!hidden) context.runOnClient<Throwable> { it.gui.hud.toggle() }
        }
    }

    /** The request a key press sends, with a full tank and no cooldown in the way. */
    private fun cast(server: TestServerContext) = server.on { _, player ->
        val beyonder = AbilityServices.beyonders.of(player.uuid) ?: error("Гравець не Потойбічний")
        AbilityServices.cooldowns.forget(player.uuid)
        beyonder.setSpirituality(Spirituality.full(beyonder.maxSpirituality))
        println("DOOR KIT cast: " + AbilityRequests.cast(player, AbilityIdentity.of("door_opening")))
    }

    private fun TestServerContext.on(block: (MinecraftServer, ServerPlayer) -> Unit) =
        runOnServer<Throwable> { srv -> block(srv, srv.playerList.players.first()) }
}

/** The big doors and the rusted leaf. */
class DoorKitDoorsClientGameTest : DoorKit("d")

/** Locks, bonds and the peephole. */
class DoorKitHolesClientGameTest : DoorKit("kh")
