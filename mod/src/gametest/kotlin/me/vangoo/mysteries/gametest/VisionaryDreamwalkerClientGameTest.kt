package me.vangoo.mysteries.gametest

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.visionary.Slumber
import me.vangoo.mysteries.world.MindWorld
import me.vangoo.mysteries.world.Otherworlds
import net.minecraft.world.level.GameType
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.client.CameraType
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.npc.villager.Villager
import net.minecraft.world.phys.Vec3

/**
 * Phase 5 of the Visionary plan (`docs/pathways/visionary-rework-plan.md`, §4, §6.14): a village at night, flown from end
 * to end through its dreams. Three villagers sleep in three little houses 28 blocks apart; the local player, a
 * Dreamwalker, comes apart into motes, rises into the dream layer of the Mind World, looks down at the bubbles, flies
 * into the first, sees a far dream as a light on the horizon, flies across to the last, looks up at the Sky of Spirituality, and wakes beside the last sleeper. Before
 * that, a quit-and-join in the Mind World brings the body home (the game-test server has no datapack dimensions).
 * Run with `-Ponly=dreamwalker`; frames: `mod/build/run/clientGameTest/screenshots/visionary-dreamwalker-*`.
 */
@Suppress("UnstableApiUsage")
class VisionaryDreamwalkerClientGameTest : FabricClientGameTest {

    override fun runTest(context: ClientGameTestContext) {
        if (skipped()) return
        context.worldBuilder().create().use { world ->
            world.connection.waitForChunksRender()
            val server = world.server
            server.runCommand("gamerule doDaylightCycle false")
            server.runCommand("weather clear")
            server.runCommand("time set midnight")
            server.runCommand("gamemode survival @a")
            server.runCommand("fill ~-8 ~-1 ~-8 ~66 ~-1 ~8 minecraft:grass_block")
            server.runCommand("fill ~-8 ~ ~-8 ~66 ~10 ~8 minecraft:air")
            server.runCommand("tp @a ~0.5 ~ ~0.5 -90 0")
            for (house in 0 until HOUSES) {
                val x = house * SPACING
                // A floor, two walls and a lantern: enough for a dream scene to be recognisable.
                server.runCommand("fill ~${x - 3} ~-1 ~-3 ~${x + 3} ~-1 ~3 minecraft:oak_planks")
                server.runCommand("fill ~${x - 3} ~ ~3 ~${x + 3} ~3 ~3 minecraft:cobblestone")
                server.runCommand("fill ~${x + 3} ~ ~-3 ~${x + 3} ~3 ~3 minecraft:cobblestone")
                server.runCommand("setblock ~${x - 2} ~ ~2 minecraft:lantern")
                server.runCommand("setblock ~${x + 1} ~ ~-2 minecraft:poppy")
                server.runCommand("summon minecraft:villager ~${x + 0.5} ~ ~0.5 {NoAI:1b}")
            }
            // One more sleeper far out of sight but within reach, in a place someone keeps loaded.
            server.runCommand("forceload add ~${FAR - 8} ~-8 ~${FAR + 8} ~8")
            server.runCommand("fill ~${FAR - 2} ~-1 ~-2 ~${FAR + 2} ~-1 ~2 minecraft:oak_planks")
            server.runCommand("summon minecraft:villager ~${FAR + 0.5} ~ ~0.5 {NoAI:1b}")
            context.waitTicks(10)
            server.runOnServer<Throwable> { srv ->
                Ascension.bestow(me(srv), ModPathways.byName("Visionary")!!, Sequence(5))
                villagers(srv).forEach(Slumber::fallAsleep)
            }
            // A quit-and-join in the Mind World: the join brings the body back to where it left, in its own mode.
            server.runOnServer<Throwable> { srv ->
                val me = me(srv)
                val home = me.position()
                MindWorld.enter(me, MindWorld.of(srv)!!)
                check(MindWorld.holds(me) && me.abilities.flying && me.gameMode() == GameType.ADVENTURE) { "Світ Розуму не взяв тіло" }
                Otherworlds.comeHome(me)
                check(me.level() === srv.overworld() && me.position().distanceTo(home) < 0.01) { "Повернуто не туди: ${me.position()}" }
                check(me.gameMode() == GameType.SURVIVAL && !me.abilities.mayfly) { "Режим чи політ не повернуто" }
            }
            context.runOnClient<Throwable> { it.options.cameraType = CameraType.THIRD_PERSON_FRONT }
            context.waitTicks(20)

            // The body comes apart into motes.
            server.runOnServer<Throwable> { srv ->
                val me = me(srv)
                AbilityServices.cooldowns.forget(me.uuid)
                AbilityServices.beyonders.of(me.uuid)!!.let { it.setSpirituality(Spirituality.full(it.maxSpirituality)) }
                AbilityRequests.cast(me, AbilityIdentity.of("visionary_dream_traversal"))
            }
            context.waitTicks(12)
            context.takeScreenshot("visionary-dreamwalker-10-dissolve")
            context.waitTicks(30)
            server.runOnServer<Throwable> { srv -> check(MindWorld.holds(me(srv))) { "Не в Світі Розуму" } }
            context.takeScreenshot("visionary-dreamwalker-15-arrival")
            // The far dream: a light on the horizon in its direction, out past the village.
            context.runOnClient<Throwable> { it.options.cameraType = CameraType.FIRST_PERSON }
            val far = server.computeOnServer<Vec3, Throwable> { srv -> MindWorld.bubbleOf(villagers(srv).maxBy { it.x }) }
            place(context, server, Vec3(far.x - 150.0, far.y + 4.0, far.z), far.add(0.0, 0.0, 25.0))
            context.waitTicks(50)
            context.takeScreenshot("visionary-dreamwalker-16-far")
            context.runOnClient<Throwable> { it.options.cameraType = CameraType.FIRST_PERSON }
            world.connection.waitForChunksRender()

            // The dream layer: the village's dreams glow below in the fog.
            val bubbles = server.computeOnServer<List<Vec3>, Throwable> { srv -> villagers(srv).sortedBy { it.x }.take(HOUSES).map(MindWorld::bubbleOf) }
            place(context, server, bubbles.first().add(-16.0, 10.0, 0.0), bubbles[1])
            context.waitTicks(30)
            context.takeScreenshot("visionary-dreamwalker-20-dream-layer")

            // Up close: the film, and the real blocks of the dream inside it.
            place(context, server, bubbles.first().add(-11.0, 2.0, -6.0), bubbles.first())
            context.waitTicks(20)
            context.takeScreenshot("visionary-dreamwalker-30-bubble")
            place(context, server, bubbles.first().add(-3.0, 1.0, -3.0), bubbles.first().add(0.0, -3.0, 0.0))
            context.waitTicks(20)
            context.takeScreenshot("visionary-dreamwalker-31-inside")

            // Across the village, dream to dream, to the last one.
            place(context, server, bubbles[1].add(0.0, 0.0, -14.0), bubbles.last())
            context.waitTicks(20)
            context.takeScreenshot("visionary-dreamwalker-40-across")
            place(context, server, bubbles.last().add(0.0, 0.0, 0.0), bubbles.last().add(10.0, 60.0, 0.0))
            context.waitTicks(20)
            context.takeScreenshot("visionary-dreamwalker-50-sky")

            // A swing inside the last dream: awake beside its sleeper.
            server.runOnServer<Throwable> { srv -> me(srv).swing(InteractionHand.MAIN_HAND) }
            context.waitTicks(30)
            world.connection.waitForChunksRender()
            server.runOnServer<Throwable> { srv ->
                val me = me(srv)
                val last = villagers(srv).sortedBy { it.x }[HOUSES - 1]
                check(me.level() === srv.overworld()) { "Не прокинувся" }
                check(me.position().distanceTo(last.position()) < 2.0) { "Прокинувся не біля сплячого: ${me.position()}" }
                me.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, last.position())
            }
            context.runOnClient<Throwable> { mc ->
                mc.player!!.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, villagersOnClient(mc).filter { it.x < FAR - 20 }.maxBy { it.x }.position())
            }
            context.waitTicks(10)
            context.takeScreenshot("visionary-dreamwalker-60-awake")
            server.runOnServer<Throwable> { srv -> villagers(srv).forEach(Slumber::wake) }
        }
    }

    /** The Dreamwalker at [at], looking at [look]; both sides agree, the client sends its own rotation every tick. */
    private fun place(context: ClientGameTestContext, server: net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext, at: Vec3, look: Vec3) {
        server.runOnServer<Throwable> { srv ->
            val me = me(srv)
            me.teleportTo(me.level(), at.x, at.y, at.z, emptySet(), me.yRot, me.xRot, false)
            me.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, look)
        }
        context.waitTicks(3)
        context.runOnClient<Throwable> { it.player!!.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, look) }
    }

    private fun me(srv: MinecraftServer): ServerPlayer = srv.playerList.players.first()

    private fun villagers(srv: MinecraftServer): List<Villager> =
        srv.overworld().getEntitiesOfClass(Villager::class.java, net.minecraft.world.phys.AABB.ofSize(Vec3(me(srv).x, me(srv).y, me(srv).z), 1000.0, 1000.0, 1000.0))

    private fun villagersOnClient(mc: net.minecraft.client.Minecraft): List<LivingEntity> =
        mc.level!!.entitiesForRendering().filterIsInstance<Villager>()

    private companion object {
        const val HOUSES = 3
        const val SPACING = 28
        const val FAR = 220
    }
}
