package me.vangoo.mysteries.gametest

import me.vangoo.mysteries.client.render.WorldEffects
import me.vangoo.mysteries.creature.CreatureRegistries
import me.vangoo.mysteries.creature.Creatures
import me.vangoo.mysteries.creature.release
import me.vangoo.mysteries.modId
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions
import net.minecraft.core.BlockPos
import net.minecraft.resources.ResourceKey
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.PositionMoveRotation
import net.minecraft.world.entity.player.ChatVisiblity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.Vec3

/**
 * The techniques of [pathway]'s creatures, through the eyes of whoever they are aimed at.
 *
 * Frames: `mod/build/run/clientGameTest/screenshots/<pathway>-creature-*`.
 */
@Suppress("UnstableApiUsage")
abstract class CreatureScene(private val pathway: String, private val scene: Stage.() -> Unit) : FabricClientGameTest {

    override fun runTest(context: ClientGameTestContext) {
        if (skipped()) return
        context.worldBuilder().create().use { world ->
            world.connection.waitForChunksRender()
            val server = world.server
            for (line in listOf(
                "gamerule doDaylightCycle false", "gamerule doMobSpawning false", "weather clear", "gamemode survival @a", "time set 4000",
                "effect give @a minecraft:resistance infinite 4 true",
            )) server.runCommand(line)
            context.runOnClient<Throwable> { it.options.chatVisibility().set(ChatVisiblity.HIDDEN) }
            Stage(context, server, pathway).scene()
            context.runOnClient<Throwable> { it.options.chatVisibility().set(ChatVisiblity.FULL) }
        }
    }

    class Stage(val context: ClientGameTestContext, val server: TestServerContext, private val pathway: String) {
        val origin: BlockPos = server.computeOnServer<BlockPos, Throwable> { srv -> srv.playerList.players.first().blockPosition() }
        private var beast = -1

        fun at(x: Double, y: Double, z: Double) = Vec3(origin.x + x, origin.y + y, origin.z + z)

        fun on(block: (MinecraftServer) -> Unit) = server.runOnServer<Throwable> { srv -> block(srv) }

        fun me(server: MinecraftServer): ServerPlayer = server.playerList.players.first()

        fun beast(server: MinecraftServer) = server.overworld().getEntity(beast) as Mob

        fun stand(x: Double, z: Double, yaw: Float, pitch: Float) {
            on { me(it).connection.teleport(PositionMoveRotation(at(x, 0.0, z), Vec3.ZERO, yaw, pitch), emptySet()) }
            context.waitTicks(10)
        }

        fun block(x: Int, y: Int, z: Int, air: Boolean = false) =
            on { it.overworld().setBlockAndUpdate(origin.offset(x, y, z), (if (air) Blocks.AIR else Blocks.STONE_BRICKS).defaultBlockState()) }

        /** The one creature of the scene, without a will: it is the scene that says when. One that is not [still] can be thrown and fall. */
        fun creature(id: String, x: Double, z: Double, yaw: Float, still: Boolean = true) {
            on { srv ->
                if (beast >= 0) srv.overworld().getEntity(beast)?.discard()
                val mob = Creatures.spawn(srv.overworld(), Creatures.creatureKey(modId(id)), at(x, 0.0, z))!!
                mob.isNoAi = still
                mob.goalSelector.removeAllGoals { true }
                mob.targetSelector.removeAllGoals { true }
                mob.snapTo(mob.x, mob.y, mob.z, yaw, 0f)
                mob.setYHeadRot(yaw)
                mob.setYBodyRot(yaw)
                // The Drowned burn in the sun: a hat keeps the fire out of the picture.
                mob.setItemSlot(EquipmentSlot.HEAD, ItemStack(Items.LEATHER_HELMET))
                beast = mob.id
            }
            context.waitTicks(20)
        }

        fun use(name: String) {
            on { srv ->
                val skill = Creatures.skill(srv.overworld(), ResourceKey.create(CreatureRegistries.SKILL, modId("$pathway/$name")))!!
                skill.release(beast(srv), me(srv), me(srv).position(), 1f)
            }
            context.waitTicks(1)
        }

        fun series(name: String, vararg ages: Int) {
            var age = 0
            for (next in ages) {
                if (next > age) context.waitTicks(next - age)
                age = next
                context.runOnClient<Throwable> { WorldEffects.held = true }
                val partial = context.computeOnClient<Float, Throwable> { it.deltaTracker.getGameTimeDeltaPartialTick(false) }
                context.takeScreenshot(TestScreenshotOptions.of("$pathway-creature-$name-%03d".format(next)).withDeltaTicks(partial))
                context.runOnClient<Throwable> { WorldEffects.held = false }
            }
        }
    }
}

/** Seq. 8: ice, grease, wind, a spark, a discharge, a bang with somebody left standing in it, and the flash last. */
class DoorCreatureTricksClientGameTest : CreatureScene("door", {
    stand(0.5, 0.5, 0f, 4f)
    creature("door_spirit_eater_8", 0.5, 7.5, 180f)
    use("frost")
    series("frost", 1, 3, 6, 12)
    context.waitTicks(20)
    stand(0.5, 0.5, 0f, 50f)
    use("slick")
    series("slick", 3, 10, 24)
    stand(0.5, 0.5, 0f, 4f)
    context.waitTicks(130)
    use("escape_trick")
    series("vanish", 1, 3, 8, 30, 66, 74, 82)
    creature("door_spirit_eater_8", 0.5, 3.0, 180f)
    use("burning")
    series("snap", 1, 3, 5)
    context.waitTicks(90)
    use("shock")
    series("shock", 1, 3, 6)
    context.waitTicks(20)
    use("gust")
    series("gust", 1, 4, 8)
    stand(0.5, 0.5, 0f, 4f)
    creature("door_spirit_eater_8", 0.5, 6.0, 180f)
    use("flash")
    series("flash", 1, 3, 5, 30, 50)
})

/** Seq. 9, 6 and 5: through a wall, off a page, round the player, and away by a door. */
class DoorCreatureTravelClientGameTest : CreatureScene("door", {
    // A room of brick with the player inside, looking at the wall the creature is behind.
    for (x in -3..3) for (y in 0..3) for (z in -3..5) if (x == -3 || x == 3 || z == -3 || z == 5) block(x, y, z)
    stand(0.5, -0.5, 0f, 4f)
    creature("door_spirit_eater_8", 0.5, 8.0, 180f)
    use("opening")
    series("wall", 2, 6, 9, 12, 14, 17, 24, 34)
    for (x in -3..3) for (y in 0..3) for (z in -3..5) block(x, y, z, air = true)

    creature("door_asmann_6", 0.5, 6.5, 180f)
    use("page")
    series("page", 2, 5, 9, 12, 16)
    context.waitTicks(30)

    stand(0.5, 0.5, 0f, 4f)
    creature("door_void_drifter_5", 0.5, 9.5, 180f)
    use("blink")
    series("round", 2, 4, 6, 9, 12, 16, 20)
    context.waitTicks(40)

    stand(0.5, 0.5, 0f, 4f)
    creature("door_void_drifter_5", 0.5, 6.5, 180f)
    use("travellers_door")
    series("away", 6, 13, 16, 18, 22, 60, 84)
})
