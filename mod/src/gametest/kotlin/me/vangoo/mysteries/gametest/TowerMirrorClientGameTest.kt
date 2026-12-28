package me.vangoo.mysteries.gametest

import com.mojang.authlib.GameProfile
import io.netty.channel.embedded.EmbeddedChannel
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.pathways.ModPathways
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.client.CameraType
import net.minecraft.commands.arguments.EntityAnchorArgument
import net.minecraft.network.Connection
import net.minecraft.network.protocol.PacketFlow
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.network.CommonListenerCookie
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.level.GameType
import net.minecraft.world.phys.Vec3
import java.util.UUID

/** The Mirror Curse through the eyes of three: whoever holds the mirror, whoever is in it, and whoever stands by. */
@Suppress("UnstableApiUsage")
class TowerMirrorClientGameTest : FabricClientGameTest {

    override fun runTest(context: ClientGameTestContext) {
        if (skipped()) return
        context.worldBuilder().create().use { world ->
            world.connection.waitForChunksRender()
            val server = world.server
            for (line in listOf(
                "gamerule doDaylightCycle false", "gamerule doMobSpawning false", "time set 5000", "gamemode survival @a", "difficulty easy", "weather clear",
                "execute as @a at @s align xyz run tp @s ~0.5 ~ ~0.5 0 0",
            )) server.runCommand(line)
            context.waitTicks(20)
            context.runOnClient<Throwable> { if (!it.gui.hud.isHidden) it.gui.hud.toggle() }
            fun shot(name: String) = context.takeScreenshot("tower-mirror-$name")
            val id = UUID.randomUUID()
            var husk: Mob? = null
            fun on(act: (ServerPlayer, ServerPlayer, Mob) -> Unit) = server.runOnServer<Throwable> { srv -> act(srv.playerList.players.first { it.uuid != id }, srv.playerList.getPlayer(id)!!, husk!!) }
            server.runOnServer<Throwable> { srv ->
                val near = srv.playerList.players.first()
                val cookie = CommonListenerCookie.createInitial(GameProfile(id, "Edwina"), false)
                val player = ServerPlayer(srv, near.level(), cookie.gameProfile(), cookie.clientInformation())
                val connection = Connection(PacketFlow.SERVERBOUND)
                EmbeddedChannel(connection)
                srv.playerList.placeNewPlayer(connection, player, cookie)
                player.connection.handleAcceptPlayerLoad(ServerboundPlayerLoadedPacket())
                player.setGameMode(GameType.SURVIVAL)
                player.snapTo(near.x + 9, near.y, near.z + 9, 180f, 0f)
                near.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_SWORD))
                for (who in listOf(near, player)) Ascension.bestow(who, ModPathways.byName("WhiteTower")!!, Sequence(5))
                husk = (EntityTypes.HUSK.create(near.level(), EntitySpawnReason.COMMAND) as Mob).also {
                    it.setNoAi(true); it.setPersistenceRequired(); it.isSilent = true
                    it.snapTo(near.x, near.y, near.z + 5, 180f, 0f); it.yBodyRot = 180f; it.yHeadRot = 180f
                    near.level().addFreshEntity(it)
                }
            }
            context.waitTicks(10)
            fun face(who: ServerPlayer, at: Vec3) { who.lookAt(EntityAnchorArgument.Anchor.EYES, at); who.yHeadRot = who.yRot; who.yBodyRot = who.yRot; who.yHeadRotO = who.yRot; who.yRotO = who.yRot; who.xRotO = who.xRot; who.yBodyRotO = who.yRot }
            fun blow(who: ServerPlayer, by: LivingEntity) { who.invulnerableTime = 0; who.hurtServer(who.level(), who.level().damageSources().mobAttack(by), 1f); who.deltaMovement = Vec3.ZERO; face(who, by.boundingBox.center) }
            fun ready(who: ServerPlayer, target: LivingEntity) {
                AbilityServices.scheduling.stopAll(who.uuid); AbilityServices.cooldowns.forget(who.uuid)
                AbilityServices.beyonders.of(who.uuid)!!.let { it.setSpirituality(Spirituality.full(it.maxSpirituality)) }
                target.health = target.maxHealth
                target.invulnerableTime = 0
                target.hurtServer(who.level(), who.level().damageSources().playerAttack(who), 6f)
                target.deltaMovement = Vec3.ZERO
                face(who, target.boundingBox.center)
            }
            fun cast(who: ServerPlayer) = println("TOWER MIRROR ${AbilityRequests.cast(who, AbilityIdentity.of("whitetower_mirror_curse"))}")
            fun series(name: String, vararg steps: Int) { var now = 0; for (at in steps) { context.waitTicks(at - now); now = at; shot("$name-%03d".format(at)) } }
            /** The whole of it: the holder and the target by [who]. */
            fun play(name: String, watch: (ServerPlayer, ServerPlayer, Mob) -> Unit = { _, _, _ -> }, who: (ServerPlayer, ServerPlayer, Mob) -> Pair<ServerPlayer, LivingEntity>) {
                on { me, other, mob -> val (holder, target) = who(me, other, mob); ready(holder, target); watch(me, other, mob) }
                context.waitTicks(4)
                on { me, other, mob -> cast(who(me, other, mob).first) }
                series("$name-1show", 2, 5, 9, 16)
                for (crack in 1..2) { on { me, other, mob -> who(me, other, mob).let { (holder, target) -> blow(holder, target) } }; series("$name-2crack$crack", 12) }
                on { me, other, mob -> cast(who(me, other, mob).first) }
                series("$name-3tear", 3, 6, 9, 11, 13, 16, 19, 23, 28, 36, 46, 56)
                context.waitTicks(20)
            }
            // With the HUD away one's own hands are away too.
            context.runOnClient<Throwable> { it.gui.hud.toggle() }
            play("own") { me, _, mob -> me to mob }
            context.runOnClient<Throwable> { it.gui.hud.toggle() }
            context.runOnClient<Throwable> { it.options.cameraType = CameraType.THIRD_PERSON_FRONT }
            play("front") { me, _, mob -> me to mob }
            context.runOnClient<Throwable> { it.options.cameraType = CameraType.FIRST_PERSON }
            // Somebody else holds it, and one stands by.
            on { me, other, mob -> other.snapTo(me.x - 2, me.y, me.z + 3.5, -90f, 0f); mob.snapTo(me.x + 2.2, me.y, me.z + 4.0, 90f, 0f); mob.yBodyRot = 90f; mob.yHeadRot = 90f }
            context.waitTicks(6)
            play("beside", { me, _, _ -> face(me, me.eyePosition.add(0.0, -0.9, 3.7)) }) { _, other, mob -> other to mob }
            // And now one is in it.
            on { me, other, mob -> mob.snapTo(me.x + 9, me.y, me.z - 6); other.snapTo(me.x, me.y, me.z + 3.4, 180f, 0f) }
            context.waitTicks(6)
            play("target", { me, other, _ -> face(me, other.eyePosition.add(0.0, -0.3, 0.0)) }) { me, other, _ -> other to me }
        }
    }
}
