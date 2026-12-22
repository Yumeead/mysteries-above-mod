package me.vangoo.mysteries.gametest

import com.mojang.authlib.GameProfile
import io.netty.channel.embedded.EmbeddedChannel
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.client.render.WorldEffects
import me.vangoo.mysteries.client.render.Zoom
import me.vangoo.mysteries.pathways.ModPathways
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext
import net.minecraft.commands.arguments.EntityAnchorArgument
import net.minecraft.network.Connection
import net.minecraft.network.protocol.PacketFlow
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.network.CommonListenerCookie
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.monster.zombie.Husk
import net.minecraft.world.entity.npc.villager.Villager
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.GameType
import java.util.UUID

/**
 * Phase 2 of the Visionary plan (`docs/pathways/visionary-rework-plan.md`, §6.1–6.4): the Spectator's and the
 * Telepathist's powers cast for real, through the request a key press sends.
 *
 * Body Language on a hurt villager (the gaze held, then the tells), the aura of a Sun Beyonder at Seq. 8, Good Memory
 * replaying the villager's walk, Mind Reading over a husk set on the caster and a player with a sword (and the
 * husk's double ahead of it), Sharp Vision narrowed by crouching with a moving husk's trail, and Seq. 7 sight in the
 * dark. Run with `-Ponly=visionary`; frames: `mod/build/run/clientGameTest/screenshots/visionary-spectator-*`.
 */
@Suppress("UnstableApiUsage")
class VisionarySpectatorClientGameTest : FabricClientGameTest {

    override fun runTest(context: ClientGameTestContext) {
        if (skipped()) return
        context.worldBuilder().create().use { world ->
            world.connection.waitForChunksRender()
            val server = world.server
            server.runCommand("gamerule doDaylightCycle false")
            server.runCommand("difficulty easy")
            server.runCommand("weather clear")
            server.runCommand("time set noon")
            server.runCommand("gamemode creative @a")
            server.runCommand("fill ~-10 ~-1 ~-4 ~10 ~-1 ~24 minecraft:grass_block")
            server.runCommand("fill ~-10 ~ ~-4 ~10 ~4 ~24 minecraft:air")
            server.runCommand("tp @a ~0.5 ~ ~0.5 0 8")
            server.runCommand("summon minecraft:villager ~-1 ~ ~5.5 {NoAI:1b,Rotation:[180f,0f],Tags:[\"reader\"]}")
            server.runCommand("summon minecraft:husk ~4.5 ~ ~9.5 {NoAI:1b,PersistenceRequired:1b,Rotation:[180f,0f],Tags:[\"armed\"]}")
            context.waitTicks(10)
            val strangerId = UUID.randomUUID()
            server.runOnServer<Throwable> { srv ->
                val me = me(srv, strangerId)
                stranger(srv, me, strangerId, "Sunny", me.x + 4.5, me.z + 6.5)
                Ascension.bestow(me, ModPathways.byName("Visionary")!!, Sequence(9))
            }
            context.waitTicks(20)
            fun reader(srv: MinecraftServer) = tagged<Villager>(srv, strangerId, "reader")
            fun armed(srv: MinecraftServer) = tagged<Husk>(srv, strangerId, "armed")
            fun sunny(srv: MinecraftServer) = srv.playerList.getPlayer(strangerId)!!
            fun face(target: (MinecraftServer) -> Entity) = server.runOnServer<Throwable> { srv ->
                me(srv, strangerId).lookAt(EntityAnchorArgument.Anchor.EYES, target(srv).eyePosition)
            }

            // Body Language, Seq. 9: a hurt villager, the second of the gaze (the world greys past it), then its tells.
            server.runOnServer<Throwable> { srv -> reader(srv).health = 4f }
            face(::reader)
            context.waitTicks(10)
            cast(server, strangerId, "visionary_scan_gaze")
            context.waitTicks(10)
            context.takeScreenshot("visionary-spectator-10-gaze")
            context.waitTicks(26)
            context.takeScreenshot("visionary-spectator-11-tells")
            context.waitTicks(70)

            // Seq. 8: deeper, to the aura of a Sun Beyonder at Seq. 7.
            server.runOnServer<Throwable> { srv ->
                Ascension.bestow(me(srv, strangerId), ModPathways.byName("Visionary")!!, Sequence(8))
                Ascension.bestow(sunny(srv), ModPathways.byName("Sun")!!, Sequence(7))
            }
            face(::sunny)
            context.waitTicks(10)
            cast(server, strangerId, "visionary_scan_gaze")
            context.waitTicks(30)
            context.takeScreenshot("visionary-spectator-20-aura")
            context.waitTicks(70)
            // The Sun's own passives would outline the undead husk for everyone: not the Visionary's doing.
            server.runOnServer<Throwable> { srv -> Ascension.forget(sunny(srv)) }

            // Good Memory: the villager, kept since it was read, walks three blocks; recalled, its double walks it again.
            face(::reader)
            context.waitTicks(10)
            repeat(12) {
                server.runCommand("execute as @e[tag=reader] at @s run tp @s ~0.25 ~ ~")
                context.waitTick()
            }
            cast(server, strangerId, "visionary_good_memory")
            context.waitTicks(30)
            context.takeScreenshot("visionary-spectator-30-recall")
            context.waitTicks(25)
            context.takeScreenshot("visionary-spectator-31-recall-walk")
            context.waitTicks(18)
            context.takeScreenshot("visionary-spectator-32-recall-crumble")
            context.waitTicks(40)

            // Good Memory of the dead: a trader watched for two seconds walks off and is gone; its double still walks.
            server.runCommand("summon minecraft:wandering_trader ~-3.5 ~ ~5 {NoAI:1b,Rotation:[270f,0f],Tags:[\"lost\"]}")
            context.waitTicks(5)
            server.runOnServer<Throwable> { srv ->
                val lost = me(srv, strangerId).level().getEntities(me(srv, strangerId), me(srv, strangerId).boundingBox.inflate(16.0)) { "lost" in it.entityTags() }.single()
                me(srv, strangerId).lookAt(EntityAnchorArgument.Anchor.EYES, lost.eyePosition)
            }
            // The air shivering over the body as it is kept (two seconds of gaze), then the air left behind while it is still in sight.
            context.waitTicks(36)
            repeat(16) { context.takeScreenshot("visionary-spectator-32b-kept-${it + 10}") }
            context.waitTicks(20)
            repeat(12) {
                server.runCommand("execute as @e[tag=lost] at @s run tp @s ~0.25 ~ ~")
                context.waitTick()
            }
            context.waitTicks(3)
            server.runCommand("execute as @e[tag=lost] at @s run tp @s ~ -200 ~")
            server.runCommand("kill @e[tag=lost]")
            context.waitTicks(30)
            // Nobody there, and the air knows it: it wavers where the memory waits.
            repeat(8) {
                context.takeScreenshot("visionary-spectator-33-gone-$it")
                context.waitTicks(4)
            }
            cast(server, strangerId, "visionary_good_memory")
            context.waitTicks(20)
            context.takeScreenshot("visionary-spectator-34-recall-gone")
            context.waitTicks(7)
            context.takeScreenshot("visionary-spectator-35-recall-gone-walk")
            context.waitTicks(14)
            context.takeScreenshot("visionary-spectator-36-recall-gone-crumble")
            context.waitTicks(50)

            // Mind Reading: a husk set on the reader thinks of them, a player with a sword thinks of using it.
            server.runOnServer<Throwable> { srv ->
                val me = me(srv, strangerId)
                // No mob takes a creative player for a target.
                me.setGameMode(GameType.SURVIVAL)
                armed(srv).target = me
                sunny(srv).setItemInHand(InteractionHand.MAIN_HAND, ItemStack(Items.IRON_SWORD))
                sunny(srv).lookAt(EntityAnchorArgument.Anchor.EYES, me.eyePosition)
            }
            face(::armed)
            context.waitTicks(10)
            cast(server, strangerId, "visionary_intent_reader")
            context.waitTicks(15)
            context.takeScreenshot("visionary-spectator-40-thoughts")
            repeat(8) {
                server.runCommand("execute as @e[tag=armed] at @s run tp @s ~-0.15 ~ ~-0.2")
                context.waitTick()
            }
            held(context) { context.takeScreenshot("visionary-spectator-41-thought-ahead") }
            cast(server, strangerId, "visionary_intent_reader")
            context.waitTicks(20)

            // Sharp Vision: crouched and still for a second, the view narrows; the husk walking sideways drags a trail.
            context.input.holdKey { it.keyShift }
            context.waitTicks(30)
            context.runOnClient<Throwable> { check(Zoom.factor > 1f) { "Гострий зір не наблизив погляд: ${Zoom.factor}" } }
            repeat(10) {
                server.runCommand("execute as @e[tag=armed] at @s run tp @s ~0.15 ~ ~")
                context.waitTick()
            }
            held(context) { context.takeScreenshot("visionary-spectator-50-sharp-trail") }
            context.input.releaseKey { it.keyShift }
            context.waitTicks(20)
            context.runOnClient<Throwable> { check(Zoom.factor == 1f) { "Наближення не відпустило: ${Zoom.factor}" } }

            // Seq. 7: at night the Psychiatrist sees in the dark.
            server.runCommand("time set midnight")
            context.waitTicks(10)
            context.takeScreenshot("visionary-spectator-60-night-seq8")
            server.runOnServer<Throwable> { srv -> Ascension.bestow(me(srv, strangerId), ModPathways.byName("Visionary")!!, Sequence(7)) }
            context.waitTicks(20)
            context.takeScreenshot("visionary-spectator-61-night-seq7")
        }
    }

    /** Every effect stands at its age for the shot: a screenshot takes longer than a short figure lives. */
    private fun held(context: ClientGameTestContext, shot: () -> Unit) {
        context.runOnClient<Throwable> { WorldEffects.held = true }
        try {
            shot()
        } finally {
            context.runOnClient<Throwable> { WorldEffects.held = false }
        }
    }

    /** The request a key press sends, with a full tank and no cooldown in the way. */
    private fun cast(server: TestServerContext, stranger: UUID, identity: String) = server.runOnServer<Throwable> { srv ->
        val player = me(srv, stranger)
        val beyonder = AbilityServices.beyonders.of(player.uuid) ?: error("Гравець не Потойбічний")
        AbilityServices.cooldowns.forget(player.uuid)
        beyonder.setSpirituality(Spirituality.full(beyonder.maxSpirituality))
        AbilityRequests.cast(player, AbilityIdentity.of(identity))
    }

    private fun me(server: MinecraftServer, stranger: UUID): ServerPlayer = server.playerList.players.first { it.uuid != stranger }

    private inline fun <reified T : LivingEntity> tagged(server: MinecraftServer, stranger: UUID, tag: String): T {
        val me = me(server, stranger)
        return me.level().getEntitiesOfClass(T::class.java, me.boundingBox.inflate(24.0)) { tag in it.entityTags() }.first()
    }

    /** A second player in the world, facing the camera: a server-made one, as in the kit's test. */
    private fun stranger(server: MinecraftServer, near: ServerPlayer, id: UUID, name: String, x: Double, z: Double) {
        val level = near.level()
        val cookie = CommonListenerCookie.createInitial(GameProfile(id, name), false)
        val player = ServerPlayer(server, level, cookie.gameProfile(), cookie.clientInformation())
        val connection = Connection(PacketFlow.SERVERBOUND)
        EmbeddedChannel(connection)
        server.playerList.placeNewPlayer(connection, player, cookie)
        player.connection.handleAcceptPlayerLoad(ServerboundPlayerLoadedPacket())
        player.teleportTo(level, x, near.y, z, emptySet(), 180f, 0f, false)
    }
}
