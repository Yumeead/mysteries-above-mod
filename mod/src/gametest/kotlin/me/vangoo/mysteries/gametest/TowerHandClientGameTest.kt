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
import net.minecraft.world.entity.Mob
import net.minecraft.world.level.GameType
import net.minecraft.world.phys.Vec3
import me.vangoo.domain.spells.Facet
import me.vangoo.domain.spells.Spell
import me.vangoo.mysteries.pathways.common.Notebook
import me.vangoo.mysteries.pathways.whitetower.arts.Arts
import me.vangoo.mysteries.pathways.whitetower.arts.Repertoire
import me.vangoo.mysteries.client.screen.AbilityBookScreen
import org.lwjgl.glfw.GLFW
import java.util.UUID

/** Mystic Arts as a power in the hand: put together and let go, in the wheel and in the book, drawn out of a thing, and a duel of two Magisters. */
@Suppress("UnstableApiUsage")
class TowerHandClientGameTest : FabricClientGameTest {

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
            fun shot(name: String) = context.takeScreenshot("tower-hand-$name")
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
                for (who in listOf(near, player)) Ascension.bestow(who, ModPathways.byName("WhiteTower")!!, Sequence(5))
                husk = (EntityTypes.HUSK.create(near.level(), EntitySpawnReason.COMMAND) as Mob).also {
                    it.setNoAi(true); it.setPersistenceRequired(); it.isSilent = true
                    it.snapTo(near.x, near.y, near.z + 5, 180f, 0f); it.yBodyRot = 180f; it.yHeadRot = 180f
                    near.level().addFreshEntity(it)
                }
            }
            context.waitTicks(10)
            fun face(who: ServerPlayer, at: Vec3) { who.lookAt(EntityAnchorArgument.Anchor.EYES, at); who.yHeadRot = who.yRot; who.yBodyRot = who.yRot; who.yHeadRotO = who.yRot; who.yRotO = who.yRot; who.xRotO = who.xRot; who.yBodyRotO = who.yRot }
            fun ready(who: ServerPlayer) {
                AbilityServices.cooldowns.forget(who.uuid)
                AbilityServices.beyonders.of(who.uuid)!!.let { it.setSpirituality(Spirituality.full(it.maxSpirituality)) }
                who.health = who.maxHealth; who.invulnerableTime = 0
            }
            fun hud() = context.runOnClient<Throwable> { it.gui.hud.toggle() }
            fun series(name: String, vararg steps: Int) { var now = 0; for (at in steps) { context.waitTicks(at - now); now = at; shot("$name-%03d".format(at)) } }
            fun cast(who: ServerPlayer, code: String) = println("TOWER HAND ${AbilityRequests.cast(who, AbilityIdentity.of(Notebook.ART_PREFIX + code))}")
            on { me, _, mob ->
                for ((code, name, tint) in listOf(Triple("seal.frost-struck-wall.stone", "Снігова пастка", 0x8932B8), Triple("ray.lightning.split", "Вила неба", 0x169C9C), Triple("ball.fire-later-seal.roots", "Пізній гість", 0xF9801D))) Repertoire.learn(me, code, name, tint)
                Repertoire.alter(me, "ball.fire") { it.copy(hits = 400) }
                Repertoire.cut(me, "ball.fire", Facet.WIDE)
                Repertoire.refresh(me, true)
                mob.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH)!!.baseValue = 200.0
                mob.health = 200f
                face(me, mob.boundingBox.center)
            }
            context.waitTicks(10)

            server.runCommand("mysteries details @p")
            on { me, _, _ -> check(Repertoire.details(me).size >= 20) { "details: ${Repertoire.details(me)}" } }

            // The wheel: a ring of their own, each with the sign it has made for itself.
            hud()
            context.input.holdKey(GLFW.GLFW_KEY_R)
            context.waitTicks(10)
            context.input.pressKey(GLFW.GLFW_KEY_TAB)
            context.waitTicks(12)
            shot("wheel")
            for (n in 0..2) { context.input.pressKey(GLFW.GLFW_KEY_RIGHT); context.waitTicks(8); shot("wheel-$n") }
            context.input.releaseKey(GLFW.GLFW_KEY_R)
            context.waitTicks(10)
            context.runOnClient<Throwable> { it.gui.setScreen(AbilityBookScreen()) }
            context.waitTicks(15)
            shot("book")
            context.runOnClient<Throwable> { it.gui.setScreen(null) }
            context.waitTicks(10)

            // In one's own hand, and in front of oneself.
            on { me, _, mob -> ready(me); face(me, mob.boundingBox.center); cast(me, "ball.fire") }
            series("own-fire", 2, 4, 7, 10, 12, 14, 17, 22)
            context.waitTicks(30)
            on { me, _, mob -> ready(me); face(me, mob.boundingBox.center); cast(me, "ray.lightning.split") }
            series("own-split", 4, 8, 12, 14, 18, 24)
            for ((name, code) in listOf("light" to "ray.light", "frost" to "ray.frost")) {
                context.waitTicks(20)
                on { me, _, mob -> Repertoire.learn(me, code, code); Repertoire.refresh(me, true); ready(me); face(me, mob.boundingBox.center); cast(me, code) }
                series("own-$name", 6, 10, 13, 18)
            }
            hud()
            context.runOnClient<Throwable> { it.options.cameraType = CameraType.THIRD_PERSON_FRONT }
            on { me, _, mob -> ready(me); face(me, me.position().add(0.0, 0.3, -6.0)); cast(me, "seal.frost-struck-wall.stone") }
            series("front-trap", 2, 4, 7, 10, 13, 18, 30)
            // Struck while it goes together: it falls apart.
            on { me, _, mob -> ready(me); face(me, me.position().add(0.0, 0.3, -6.0)); cast(me, "ball.fire") }
            context.waitTicks(6)
            on { me, _, mob -> me.hurtServer(me.level(), me.damageSources().mobAttack(mob), 1f) }
            series("front-struck", 1, 3, 6, 10)
            context.runOnClient<Throwable> { it.options.cameraType = CameraType.FIRST_PERSON }

            // Drawn out of a living thing.
            on { me, _, _ -> me.teleportTo(me.x - 40, me.y, me.z) }
            context.waitTicks(40)
            on { me, _, mob ->
                mob.snapTo(me.x + 12, me.y, me.z + 30)
                val slime = EntityTypes.SLIME.create(me.level(), EntitySpawnReason.COMMAND) as Mob
                slime.setNoAi(true); slime.addTag("source"); slime.snapTo(me.x, me.y, me.z + 3.5, 180f, 0f)
                me.level().addFreshEntity(slime)
                ready(me); face(me, slime.boundingBox.center)
                println("TOWER HAND ${AbilityRequests.cast(me, AbilityIdentity.of("whitetower_analysis"))}")
            }
            series("drawn", 10, 30, 60, 85, 98, 104, 110)
            server.runCommand("kill @e[tag=source]")
            context.waitTicks(30)

            // Two Magisters, seen from the side: ice against fire, and a ball thrown back by another's pull.
            fun away() { on { me, _, _ -> me.teleportTo(me.x + 40, me.y, me.z) }; context.waitTicks(40) }
            away()
            fun duel(name: String, mine: String, theirs: String, lead: Int, vararg steps: Int) {
                on { me, other, mob ->
                    other.snapTo(me.x + 5, me.y, me.z + 7, 90f, 0f); mob.snapTo(me.x - 5, me.y, me.z + 7, -90f, 0f)
                    mob.health = 200f; ready(other)
                    face(me, me.eyePosition.add(0.0, -0.6, 7.0)); face(other, mob.eyePosition)
                    mob.yHeadRot = -90f; mob.yBodyRot = -90f
                    Arts.conjure(me.level(), mob, Spell.of(mine)!!, 5)
                }
                context.waitTicks(lead)
                on { me, other, _ -> Arts.conjure(me.level(), other, Spell.of(theirs)!!, 5) }
                series("duel-$name", *steps)
                away()
            }
            // Another casts, seen from the side: the arm gathers, is flung out, and a swung ray lags behind it.
            for ((name, code) in listOf("ray" to "ray.fire", "ball" to "ball.frost", "wall" to "wall.wind")) {
                on { me, other, mob ->
                    mob.snapTo(me.x - 9, me.y, me.z + 4)
                    other.snapTo(me.x + 1.8, me.y, me.z + 3.4, 90f, 0f); face(other, other.eyePosition.add(-6.0, -0.3, 0.0)); face(me, me.eyePosition.add(-0.3, -0.5, 3.4))
                    Repertoire.learn(other, code, code); ready(other); cast(other, code)
                }
                for (n in 1..(if (name == "ray") 20 else 9)) {
                    context.waitTicks(2)
                    if (n > 7) on { _, other, _ -> val up = minOf(n - 7, 5) * 0.13; face(other, other.eyePosition.add(-6 * kotlin.math.cos(up), -0.3 + 6 * kotlin.math.sin(up), 0.0)) }
                    shot("side-$name-%02d".format(n))
                }
                context.waitTicks(10); away()
            }
            duel("steam", "wall.frost", "ray.fire", 14, 3, 7, 12, 20, 32)
            duel("mirror", "ball.wind.invert", "ball.lightning", 8, 3, 6, 9, 12, 16, 22, 30)
            duel("crystal", "wall.crystal", "ray.light", 14, 3, 7, 12, 18)
        }
    }
}
