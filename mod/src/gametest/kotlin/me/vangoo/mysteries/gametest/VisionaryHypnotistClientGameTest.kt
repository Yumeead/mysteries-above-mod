package me.vangoo.mysteries.gametest

import com.mojang.authlib.GameProfile
import io.netty.channel.embedded.EmbeddedChannel
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.Ability
import me.vangoo.mysteries.ability.SelectiveVisibility
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.client.render.WorldEffects
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.visionary.Psyche
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext
import net.minecraft.commands.arguments.EntityAnchorArgument
import net.minecraft.core.BlockPos
import net.minecraft.network.Connection
import net.minecraft.network.protocol.PacketFlow
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.network.CommonListenerCookie
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.npc.villager.Villager
import net.minecraft.world.level.GameType
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.Vec3
import java.util.UUID

/**
 * Phase 4 of the Visionary plan (`docs/pathways/visionary-rework-plan.md`, §6.10–6.13): the Hypnotist's powers from the
 * victim's side. A server-made "Hypnotist" (Seq. 6) works on the local player; a server-made "Friend" stands by as the
 * ally whose face Battle Hypnotism borrows.
 *
 * The watch swinging and the trance it brings, a villager put to sleep with no bed, "friends as foes" (the Hypnotist in
 * the Friend's face and the Friend in the Hypnotist's), "avoid" (the Hypnotist gone from sight), Psychological
 * Invisibility and the Hypnotist coming back when a block breaks beside the local player, and Dragon Scale spreading
 * from a blow. Run with `-Ponly=hypnotist`; frames: `mod/build/run/clientGameTest/screenshots/visionary-hypnotist-*`.
 */
@Suppress("UnstableApiUsage")
class VisionaryHypnotistClientGameTest : FabricClientGameTest {

    override fun runTest(context: ClientGameTestContext) {
        if (skipped()) return
        context.worldBuilder().create().use { world ->
            world.connection.waitForChunksRender()
            val server = world.server
            server.runCommand("gamerule doDaylightCycle false")
            server.runCommand("difficulty easy")
            server.runCommand("weather clear")
            server.runCommand("time set noon")
            server.runCommand("gamemode survival @a")
            server.runCommand("fill ~-12 ~-1 ~-6 ~12 ~-1 ~24 minecraft:grass_block")
            server.runCommand("fill ~-12 ~ ~-6 ~12 ~8 ~24 minecraft:air")
            server.runCommand("tp @a ~0.5 ~ ~0.5 0 0")
            server.runCommand("summon minecraft:villager ~-3.0 ~ ~5.5 {NoAI:1b}")
            context.waitTicks(10)
            val hypnotistId = UUID.randomUUID()
            val friendId = UUID.randomUUID()
            val others = setOf(hypnotistId, friendId)
            fun me(srv: MinecraftServer) = srv.playerList.players.first { it.uuid !in others }
            fun hypnotist(srv: MinecraftServer) = srv.playerList.getPlayer(hypnotistId)!!
            fun friend(srv: MinecraftServer) = srv.playerList.getPlayer(friendId)!!
            server.runOnServer<Throwable> { srv ->
                val me = me(srv)
                stranger(srv, me, hypnotistId, "Hypnotist", me.x, me.z + 4.0)
                stranger(srv, me, friendId, "Friend", me.x + 2.5, me.z + 5.0)
                Ascension.bestow(hypnotist(srv), ModPathways.byName("Visionary")!!, Sequence(6))
            }
            context.waitTicks(20)

            /** Both sides agree on where the local player looks: the client sends its own rotation every tick. */
            fun meLooksAt(target: (MinecraftServer) -> Vec3) {
                var at = Vec3.ZERO
                server.runOnServer<Throwable> { srv -> at = target(srv) }
                context.runOnClient<Throwable> { it.player!!.lookAt(EntityAnchorArgument.Anchor.EYES, at) }
                server.runOnServer<Throwable> { srv -> me(srv).lookAt(EntityAnchorArgument.Anchor.EYES, at) }
            }
            fun hypnotistLooksAt(target: (MinecraftServer) -> Entity) = server.runOnServer<Throwable> { srv ->
                hypnotist(srv).lookAt(EntityAnchorArgument.Anchor.EYES, target(srv).boundingBox.center)
            }

            // Hypnosis at the local player: the watch swings ever wider, the view curls towards it, it clicks.
            hypnotistLooksAt { me(it) }
            meLooksAt { hypnotist(it).boundingBox.center }
            server.runOnServer<Throwable> { srv -> mode(hypnotist(srv), "visionary_psychic_cue", "sleep") }
            cast(server, "visionary_psychic_cue") { hypnotist(it) }
            context.waitTicks(15)
            context.takeScreenshot("visionary-hypnotist-10-watch")
            context.waitTicks(30)
            context.takeScreenshot("visionary-hypnotist-11-trance")
            context.waitTicks(17)
            held(context) { context.takeScreenshot("visionary-hypnotist-12-blanch") }
            context.waitTicks(10)
            server.runOnServer<Throwable> { srv -> check(Psyche.by(me(srv), Psyche.Mark.CUE) == hypnotistId) { "Гіпноз не посаджено" } }

            // Sleep at the villager: it lies down where it stands, no bed under it.
            server.runOnServer<Throwable> { srv -> Psyche.cure(me(srv)) }
            hypnotistLooksAt { villager(it) }
            cast(server, "visionary_psychic_cue") { hypnotist(it) }
            meLooksAt { villager(it).boundingBox.center }
            context.waitTicks(75)
            server.runOnServer<Throwable> { srv -> check(villager(srv).isSleeping) { "Житель не заснув" } }
            context.takeScreenshot("visionary-hypnotist-20-sleep")

            // Friends as foes at the local player: the Hypnotist wears the Friend's face, the Friend the Hypnotist's.
            server.runOnServer<Throwable> { srv ->
                Psyche.cure(me(srv))
                mode(hypnotist(srv), "visionary_battle_hypnotism", "turn")
            }
            hypnotistLooksAt { me(it) }
            meLooksAt { hypnotist(it).boundingBox.center.add(1.2, 0.0, 0.0) }
            cast(server, "visionary_battle_hypnotism") { hypnotist(it) }
            context.waitTicks(16)
            context.takeScreenshot("visionary-hypnotist-30-turn")
            server.runOnServer<Throwable> { srv -> check(Psyche.has(me(srv), Psyche.Mark.TRANCE)) { "Бойовий гіпноз не влучив" } }
            context.waitTicks(80)
            context.takeScreenshot("visionary-hypnotist-31-turn-over")
            context.waitTicks(220)

            // Avoid at the local player: the Hypnotist is gone from their sight.
            server.runOnServer<Throwable> { srv -> mode(hypnotist(srv), "visionary_battle_hypnotism", "avoid") }
            hypnotistLooksAt { me(it) }
            meLooksAt { hypnotist(it).boundingBox.center }
            cast(server, "visionary_battle_hypnotism") { hypnotist(it) }
            context.waitTicks(16)
            context.takeScreenshot("visionary-hypnotist-32-avoid")
            context.waitTicks(100)

            // Psychological Invisibility, seen by the local player: nothing; a block broken beside them brings it back.
            cast(server, "visionary_psychological_invisibility") { hypnotist(it) }
            context.waitTicks(10)
            context.takeScreenshot("visionary-hypnotist-40-invisible")
            server.runOnServer<Throwable> { srv ->
                val me = me(srv)
                check(SelectiveVisibility.inBlindSpot(hypnotist(srv), 10)) { "Невидимість не ввімкнулась" }
                val block = BlockPos.containing(me.x + 1.0, me.y, me.z + 1.0)
                srv.overworld().setBlockAndUpdate(block, Blocks.STONE.defaultBlockState())
                hypnotist(srv).gameMode.destroyBlock(block)
            }
            context.waitTicks(3)
            held(context) { context.takeScreenshot("visionary-hypnotist-41-reveal") }
            context.waitTicks(20)
            server.runOnServer<Throwable> { srv -> check(!SelectiveVisibility.inBlindSpot(hypnotist(srv), 10)) { "Невидимість не спала" } }

            // Dragon Scale on the Hypnotist: struck from the front, the patch spreads over the chest, glyphs flashing.
            server.runOnServer<Throwable> { srv ->
                val hypnotist = hypnotist(srv)
                hypnotist.lookAt(EntityAnchorArgument.Anchor.EYES, me(srv).eyePosition)
                hypnotist.yBodyRot = hypnotist.yHeadRot
                fill(hypnotist)
                hypnotist.invulnerableTime = 0
                hypnotist.hurtServer(srv.overworld(), srv.overworld().damageSources().playerAttack(me(srv)), 1f)
            }
            context.waitTicks(5)
            held(context) { context.takeScreenshot("visionary-hypnotist-50-scales") }
            context.waitTicks(16)
            context.takeScreenshot("visionary-hypnotist-51-scales-receding")
        }
    }

    private fun villager(srv: MinecraftServer): Villager =
        srv.overworld().getEntitiesOfClass(Villager::class.java, srv.playerList.players.first().boundingBox.inflate(32.0)).first()

    private fun mode(player: ServerPlayer, identity: String, mode: String) {
        val beyonder = AbilityServices.beyonders.of(player.uuid) ?: error("Гравець не Потойбічний")
        val ability = beyonder.abilities.first { it.identity.id == identity } as Ability
        check(AbilityServices.modes.select(player.uuid, ability, beyonder.sequence, mode)) { "Режиму $mode немає" }
    }

    private fun fill(player: ServerPlayer) {
        val beyonder = AbilityServices.beyonders.of(player.uuid) ?: error("Гравець не Потойбічний")
        beyonder.setSpirituality(Spirituality.full(beyonder.maxSpirituality))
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

    /** The request a key press sends, by [who], with a full tank and no cooldown in the way. */
    private fun cast(server: TestServerContext, identity: String, who: (MinecraftServer) -> ServerPlayer) =
        server.runOnServer<Throwable> { srv ->
            val player = who(srv)
            AbilityServices.cooldowns.forget(player.uuid)
            fill(player)
            AbilityRequests.cast(player, AbilityIdentity.of(identity))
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
        player.setGameMode(GameType.SURVIVAL)
        player.teleportTo(level, x, near.y, z, emptySet(), 180f, 0f, false)
    }
}
