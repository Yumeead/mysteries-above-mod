package me.vangoo.mysteries.gametest

import com.mojang.authlib.GameProfile
import io.netty.channel.embedded.EmbeddedChannel
import me.vangoo.domain.valueobjects.RgbColor
import me.vangoo.mysteries.client.render.WorldEffects
import me.vangoo.mysteries.effect.mindEcho
import me.vangoo.mysteries.effect.mindHalo
import me.vangoo.mysteries.effect.mindIntent
import me.vangoo.mysteries.effect.mindTells
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Mind
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.network.Connection
import net.minecraft.network.protocol.PacketFlow
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.network.CommonListenerCookie
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import java.util.UUID

/**
 * What a Visionary reads, shown by the body itself (`client/render/MindBody`): every tell, the aura at five
 * strengths, every intent and every forerunning double, on five players with skins of their own, a villager and a husk.
 * Run with `-Ponly=body`; frames: `mod/build/run/clientGameTest/screenshots/visionary-body-*`.
 */
@Suppress("UnstableApiUsage")
class VisionaryBodyClientGameTest : FabricClientGameTest {

    private val ids = List(5) { UUID(0x5EE_D000L, 7919L * (it + 1)) }

    override fun runTest(context: ClientGameTestContext) {
        if (skipped()) return
        context.worldBuilder().create().use { world ->
            world.connection.waitForChunksRender()
            val server = world.server
            server.runCommand("gamerule doDaylightCycle false")
            server.runCommand("weather clear")
            server.runCommand("time set noon")
            server.runCommand("gamemode creative @a")
            server.runCommand("fill ~-10 ~-1 ~-4 ~10 ~-1 ~24 minecraft:grass_block")
            server.runCommand("fill ~-10 ~ ~-4 ~10 ~4 ~24 minecraft:air")
            server.runCommand("tp @a ~0.5 ~ ~0.5 0 4")
            server.runCommand("summon minecraft:villager ~-0.8 ~ ~4.5 {NoAI:1b,Rotation:[180f,0f]}")
            server.runCommand("summon minecraft:husk ~0.8 ~ ~4.5 {NoAI:1b,PersistenceRequired:1b,Rotation:[180f,0f]}")
            context.waitTicks(5)
            server.runOnServer<Throwable> { srv ->
                val me = me(srv)
                for ((i, id) in ids.withIndex()) stranger(srv, me, id, "Body$i", me.x - 3.6 + i * 1.8, me.z + 7.5)
                mobs(srv).forEach { it.teleportTo(it.x, it.y, it.z - 40) }
            }
            context.runOnClient<Throwable> { it.options.fov().set(40); if (!it.gui.hud.isHidden()) it.gui.hud.toggle() }
            context.waitTicks(20)
            context.takeScreenshot("visionary-body-00-scene")
            fun act(what: (ServerPlayer, List<ServerPlayer>) -> Unit) =
                server.runOnServer<Throwable> { srv -> what(me(srv), ids.map { srv.playerList.getPlayer(it)!! }) }

            // One tell on each: wounded, barely alive, hungry, afraid, hiding something.
            act { me, five -> Mind.Tell.entries.forEachIndexed { i, tell -> mindTells(me, five[i], setOf(tell), 60) } }
            context.waitTicks(5)
            context.takeScreenshot("visionary-body-10-tells-coming")
            context.waitTicks(10)
            repeat(7) {
                held(context) { context.takeScreenshot("visionary-body-11-tells-$it") }
                context.waitTicks(4)
            }
            context.waitTicks(50)

            // The aura: a Sun at Seq. 9, 7 and 4, a Visionary at 5, an Error at 0 (the dullest colour, the widest light).
            act { me, five ->
                listOf(GOLD to 1, GOLD to 3, GOLD to 6, BLUE to 5, DULL to 10).forEachIndexed { i, (color, strength) -> mindHalo(me, five[i], color, strength, 60) }
            }
            context.waitTicks(16)
            repeat(3) {
                context.takeScreenshot("visionary-body-20-aura-$it")
                context.waitTicks(5)
            }
            context.waitTicks(50)

            // Intents: attack at the reader, attack at the neighbour, a gaze at the reader, at the neighbour, a power ready.
            act { me, five ->
                mindIntent(me, five[0], setOf(Mind.Intent.ATTACK), 60, about = me)
                mindIntent(me, five[1], setOf(Mind.Intent.ATTACK), 60, about = five[0])
                mindIntent(me, five[2], setOf(Mind.Intent.GAZE), 60, about = me)
                mindIntent(me, five[3], setOf(Mind.Intent.GAZE), 60, about = five[4])
                mindIntent(me, five[4], setOf(Mind.Intent.GAZE, Mind.Intent.CAST), 60, about = me, power = VIOLET)
            }
            context.waitTicks(16)
            context.takeScreenshot("visionary-body-30-intents")
            context.waitTicks(60)

            // The doubles that go first.
            act { me, five ->
                listOf(Mind.Echo.STRIKE, Mind.Echo.SHOOT, Mind.Echo.EAT, Mind.Echo.FLEE, Mind.Echo.STRIKE).forEachIndexed { i, echo -> mindEcho(listOf(me), five[i], echo, Mind.ACT_TICKS) }
            }
            repeat(5) {
                context.waitTicks(4)
                held(context) { context.takeScreenshot("visionary-body-40-doubles-$it") }
            }
            context.waitTicks(20)

            // The villager and the husk, near: wounded and barely alive, then hungry and afraid, then what they want.
            server.runOnServer<Throwable> { srv -> mobs(srv).forEach { it.teleportTo(it.x, it.y, it.z + 40) } }
            context.waitTicks(10)
            fun mobs(name: String, what: (ServerPlayer, LivingEntity) -> Unit) {
                server.runOnServer<Throwable> { srv -> mobs(srv).forEach { what(me(srv), it) } }
                context.waitTicks(16)
                context.takeScreenshot(name)
                context.waitTicks(40)
            }
            mobs("visionary-body-50-mobs-wounded") { me, it -> mindTells(me, it, setOf(Mind.Tell.TREMBLE, Mind.Tell.LIMP), 30) }
            mobs("visionary-body-51-mobs-afraid") { me, it -> mindTells(me, it, setOf(Mind.Tell.FEAR, Mind.Tell.HUNGER), 30) }
            mobs("visionary-body-52-mobs-attack") { me, it -> mindIntent(me, it, setOf(Mind.Intent.ATTACK), 30, about = me) }
            mobs("visionary-body-53-mobs-gaze") { me, it -> mindIntent(me, it, setOf(Mind.Intent.GAZE), 30, about = me) }
            // The tests after this one run in the same game, and some of them shoot the HUD.
            context.runOnClient<Throwable> { it.options.fov().set(70); it.gui.hud.toggle() }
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

    private fun me(server: MinecraftServer): ServerPlayer = server.playerList.players.first { it.uuid !in ids }

    private fun mobs(server: MinecraftServer): List<Mob> = me(server).let { me -> me.level().getEntitiesOfClass(Mob::class.java, me.boundingBox.inflate(60.0)) { it.isNoAi } }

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

    private companion object {
        val GOLD: RgbColor = RgbColor.of(255, 190, 60)
        val BLUE: RgbColor = RgbColor.of(143, 181, 241)
        val DULL: RgbColor = RgbColor.of(102, 153, 161)
        val VIOLET: RgbColor = RgbColor.of(150, 90, 230)
    }
}
