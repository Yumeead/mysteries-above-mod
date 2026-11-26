package me.vangoo.mysteries.gametest

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.visionary.Alterations
import me.vangoo.mysteries.pathways.visionary.Slumber
import net.minecraft.core.GlobalPos
import net.minecraft.world.entity.ai.memory.MemoryModuleType
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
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
 * Phases 5 and 6 of the Visionary plan (`docs/pathways/visionary-rework-plan.md`, §4, §6.14–6.16): a village at night, flown from end
 * to end through its dreams. Three villagers sleep in three little houses 28 blocks apart; the local player, a
 * Dreamwalker, comes apart into motes, rises into the dream layer of the Mind World, looks down at the bubbles, flies
 * into the first, sees a far dream as a light on the horizon, flies across to the last, looks up at the Sky of Spirituality, and wakes beside the last sleeper. Before
 * that, a quit-and-join in the Mind World brings the body home (the game-test server has no datapack dimensions). Inside
 * the first dream an Alteration blooms the scene and Guidance goes two levels down; at the end an alteration planted on
 * the player is read back after the world is closed and opened again.
 * Run with `-Ponly=dreamwalker`; frames: `mod/build/run/clientGameTest/screenshots/visionary-dreamwalker-*`.
 */
@Suppress("UnstableApiUsage")
class VisionaryDreamwalkerClientGameTest : FabricClientGameTest {

    override fun runTest(context: ClientGameTestContext) {
        if (skipped()) return
        val save = context.worldBuilder().create().use { world ->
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

            // Phase 6 inside this dream: an affection planted (the scene blooms), then two levels of secrets, then a healing.
            server.runOnServer<Throwable> { srv ->
                val sleeper = villagers(srv).minBy { it.x }
                listOf(Items.EMERALD, Items.BREAD, Items.WHEAT, Items.IRON_INGOT).forEach { sleeper.inventory.addItem(ItemStack(it, 3)) }
                sleeper.brain.setMemory(MemoryModuleType.HOME, GlobalPos.of(srv.overworld().dimension(), sleeper.blockPosition().offset(-40, 0, 30)))
            }
            dreamCast(server, "visionary_alteration", "affection")
            context.waitTicks(15)
            context.takeScreenshot("visionary-dreamwalker-32-affection")
            server.runOnServer<Throwable> { srv ->
                val sleeper = villagers(srv).minBy { it.x }
                check(Alterations.has(sleeper, Alterations.Kind.AFFECTION)) { "Прихильність не посаджено" }
                check(sleeper.getPlayerReputation(me(srv)) > 0) { "Житель не прихильний" }
            }
            dreamCast(server, "visionary_guidance", "secrets")
            context.waitTicks(25)
            context.takeScreenshot("visionary-dreamwalker-33-secrets-carried")
            dreamCast(server, "visionary_guidance", "secrets")
            // The bed lies the way home is: turn to it.
            val home = server.computeOnServer<Vec3, Throwable> { srv -> me(srv).position().add(-40.0, -3.0, 30.0) }
            val here = server.computeOnServer<Vec3, Throwable> { srv -> me(srv).position() }
            place(context, server, here, home)
            context.waitTicks(22)
            context.takeScreenshot("visionary-dreamwalker-34-secrets-home")
            dreamCast(server, "visionary_guidance", "heal")
            context.waitTicks(5)
            server.runOnServer<Throwable> { srv ->
                val sleeper = villagers(srv).minBy { it.x }
                check(MindWorld.dreams(sleeper)) { "Спрямування розбудило смертного на другому рівні" }
                check(!Alterations.has(sleeper, Alterations.Kind.AFFECTION) && sleeper.getPlayerReputation(me(srv)) == 0) { "Лікування не зняло видозміну" }
            }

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
            server.runOnServer<Throwable> { srv ->
                villagers(srv).forEach(Slumber::wake)
                // Planted on the client's own player, to be read back after a real quit and join.
                Alterations.plant(me(srv), Alterations.Kind.DREAD, me(srv).uuid, GlobalPos.of(srv.overworld().dimension(), me(srv).blockPosition()))
            }
            world.worldSave
        }
        // The alteration lies in the player's save: the world closed and opened again, it is still there.
        save.open().use { world ->
            world.server.runOnServer<Throwable> { srv ->
                val dread = Alterations.of(me(srv)).singleOrNull { it.kind == Alterations.Kind.DREAD }
                check(dread != null && dread.place?.pos() == me(srv).blockPosition()) { "Видозміна не пережила перезаходу: ${Alterations.of(me(srv))}" }
                Alterations.clear(me(srv))
            }
        }
    }

    /** A cast from inside the dream with [mode] picked, as the wheel would pick it. */
    private fun dreamCast(server: net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext, identity: String, mode: String) {
        server.runOnServer<Throwable> { srv ->
            val me = me(srv)
            val beyonder = AbilityServices.beyonders.of(me.uuid)!!
            val ability = beyonder.abilities.first { it.identity.id == identity } as me.vangoo.mysteries.ability.Ability
            check(AbilityServices.modes.select(me.uuid, ability, beyonder.sequence, mode)) { "Режиму $mode немає" }
            AbilityServices.cooldowns.forget(me.uuid)
            beyonder.setSpirituality(Spirituality.full(beyonder.maxSpirituality))
            AbilityRequests.cast(me, AbilityIdentity.of(identity))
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
