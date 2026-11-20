package me.vangoo.mysteries.gametest

import com.mojang.authlib.GameProfile
import io.netty.channel.embedded.EmbeddedChannel
import me.vangoo.domain.valueobjects.RgbColor
import me.vangoo.mysteries.client.render.MindLens
import me.vangoo.mysteries.client.render.WorldEffects
import me.vangoo.mysteries.effect.EyeGlow
import me.vangoo.mysteries.effect.Eyes
import me.vangoo.mysteries.effect.ModParticles
import me.vangoo.mysteries.effect.mindEcho
import me.vangoo.mysteries.effect.mindLens
import me.vangoo.mysteries.effect.mindRipple
import me.vangoo.mysteries.effect.mindTells
import me.vangoo.mysteries.effect.mindThought
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Mind
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.client.CameraType
import net.minecraft.network.Connection
import net.minecraft.network.protocol.PacketFlow
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.network.CommonListenerCookie
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.PositionMoveRotation
import net.minecraft.world.entity.monster.zombie.Husk
import net.minecraft.world.entity.npc.villager.Villager
import net.minecraft.world.item.Items
import net.minecraft.world.phys.Vec3
import java.util.UUID

/**
 * Phase 1 of the Visionary plan (`docs/pathways/visionary-rework-plan.md`, §8): every figure of the kit on a frame,
 * sent the way a power will send it — through the server's `effect/Mind.kt` and the real packet.
 *
 * The lens in all seven presets (and its HUD double for two of them), tells on a villager, thought bubbles over five
 * heads, the three kinds of echo, a ripple in four phases, the Visionary's and the glassy eyes at night, thought motes
 * by day and by night. Run with `-Ponly=visionary`; frames: `mod/build/run/clientGameTest/screenshots/visionary-kit-*`.
 */
@Suppress("UnstableApiUsage")
class VisionaryKitClientGameTest : FabricClientGameTest {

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
            server.runCommand("summon minecraft:husk ~2 ~ ~6.5 {NoAI:1b,PersistenceRequired:1b,Rotation:[160f,0f],Tags:[\"armed\"]}")
            server.runCommand("summon minecraft:villager ~4.5 ~ ~8.5 {NoAI:1b,Rotation:[200f,0f],Tags:[\"dreamer\"]}")
            context.waitTicks(10)
            val ids = UUID.randomUUID() to UUID.randomUUID()
            server.runOnServer<Throwable> { srv ->
                val me = me(srv, ids)
                stranger(srv, me, ids.first, "Seer", me.x - 4.0, me.z + 6.5)
                stranger(srv, me, ids.second, "Glass", me.x - 2.6, me.z + 6.5)
            }
            context.waitTicks(20)
            context.takeScreenshot("visionary-kit-00-scene")

            fun reader(srv: MinecraftServer) = tagged<Villager>(srv, ids, "reader")
            fun armed(srv: MinecraftServer) = tagged<Husk>(srv, ids, "armed")
            fun dreamer(srv: MinecraftServer) = tagged<Villager>(srv, ids, "dreamer")

            // The lens, every preset, held on the reader (left of the middle) where it has a focus at all.
            for ((i, lens) in Mind.Lens.entries.withIndex()) {
                server.runOnServer<Throwable> { srv -> mindLens(me(srv, ids), lens, 400, reader(srv)) }
                context.waitTicks(10)
                context.takeScreenshot("visionary-kit-1${i}-lens-${lens.name.lowercase()}")
            }
            // The HUD double, as under a shader pack, for the two that differ most.
            context.runOnClient<Throwable> { MindLens.forceHud = true }
            for (lens in listOf(Mind.Lens.FOCUS, Mind.Lens.FRENZY)) {
                server.runOnServer<Throwable> { srv -> mindLens(me(srv, ids), lens, 400, reader(srv)) }
                context.waitTicks(10)
                context.takeScreenshot("visionary-kit-18-hud-${lens.name.lowercase()}")
            }
            context.runOnClient<Throwable> { MindLens.forceHud = false; MindLens.clear() }

            // Tells: every one of them on the reader, coming up one after another.
            server.runOnServer<Throwable> { srv -> mindTells(me(srv, ids), reader(srv), Mind.Tell.entries.toSet(), 60) }
            context.waitTicks(8)
            context.takeScreenshot("visionary-kit-20-tells-coming")
            context.waitTicks(16)
            context.takeScreenshot("visionary-kit-21-tells")
            context.waitTicks(50)

            // Thoughts over five heads.
            server.runOnServer<Throwable> { srv ->
                val me = me(srv, ids)
                mindThought(me, armed(srv), Items.IRON_SWORD, 120)
                mindThought(me, dreamer(srv), Mind.Thought.TARGET, 120, about = armed(srv))
                mindThought(me, reader(srv), Mind.Thought.HUNGER, 120)
                mindThought(me, srv.playerList.getPlayer(ids.first)!!, Mind.Thought.FLEE, 120)
                mindThought(me, srv.playerList.getPlayer(ids.second)!!, Mind.Thought.TARGET, 120, about = me)
            }
            context.waitTicks(3)
            context.takeScreenshot("visionary-kit-30-thoughts-rising")
            context.waitTicks(10)
            context.takeScreenshot("visionary-kit-31-thoughts")
            server.runOnServer<Throwable> { srv -> mindThought(me(srv, ids), dreamer(srv), Mind.Thought.SLEEP, 60) }
            context.waitTicks(10)
            context.takeScreenshot("visionary-kit-32-thought-sleep")
            context.waitTicks(120)

            // Echoes: a head splitting, a body a breath ahead of itself, a hidden body sliding back into place.
            server.runOnServer<Throwable> { srv -> mindEcho(listOf(me(srv, ids)), reader(srv), Mind.Echo.SPLIT, 30) }
            context.waitTicks(14)
            held(context) { context.takeScreenshot("visionary-kit-40-echo-split") }
            server.runOnServer<Throwable> { srv -> mindEcho(listOf(me(srv, ids)), armed(srv), Mind.Echo.LEAD, 40) }
            repeat(8) {
                server.runCommand("execute as @e[tag=armed] at @s run tp @s ~0.2 ~ ~")
                context.waitTicks(1)
            }
            held(context) { context.takeScreenshot("visionary-kit-41-echo-lead") }
            server.runOnServer<Throwable> { srv -> mindEcho(listOf(me(srv, ids)), srv.playerList.getPlayer(ids.first)!!, Mind.Echo.SETTLE, 20) }
            context.waitTicks(4)
            held(context) { context.takeScreenshot("visionary-kit-42-echo-settle") }
            context.waitTicks(30)

            // A ripple from the Seer's eyes to the dreamer's head, in four phases.
            server.runOnServer<Throwable> { srv -> mindRipple(srv.overworld(), srv.playerList.getPlayer(ids.first)!!, dreamer(srv)) }
            for ((i, wait) in listOf(1, 2, 3, 3).withIndex()) {
                context.waitTicks(wait)
                held(context) { context.takeScreenshot("visionary-kit-5$i-ripple") }
            }
            context.waitTicks(20)

            // Thought motes swimming round the reader, by day.
            fun motes() = server.runOnServer<Throwable> { srv ->
                val at = reader(srv).position().add(0.0, 1.2, 0.0)
                val level = srv.overworld()
                val random = level.random
                repeat(24) {
                    val angle = random.nextDouble() * 2 * Math.PI
                    level.sendParticles(ModParticles.thought(VISIONARY), at.x + (random.nextDouble() - 0.5) * 2.0,
                        at.y + (random.nextDouble() - 0.5) * 1.2, at.z + (random.nextDouble() - 0.5) * 2.0,
                        0, Math.cos(angle), 0.0, Math.sin(angle), 1.0)
                }
            }
            motes()
            context.waitTicks(15)
            context.takeScreenshot("visionary-kit-60-motes-day")

            // Night: motes again, then the eyes up close.
            server.runCommand("time set midnight")
            motes()
            context.waitTicks(15)
            context.takeScreenshot("visionary-kit-61-motes-night")
            server.runOnServer<Throwable> { srv ->
                Eyes.light(srv.playerList.getPlayer(ids.first)!!, EyeGlow.VISIONARY)
                Eyes.light(srv.playerList.getPlayer(ids.second)!!, EyeGlow.GLASSY)
                val me = me(srv, ids)
                val seer = srv.playerList.getPlayer(ids.first)!!
                me.connection.teleport(PositionMoveRotation(Vec3(seer.x + 0.7, seer.y, seer.z - 2.6), Vec3.ZERO, 0f, 8f), emptySet())
            }
            context.runOnClient<Throwable> { it.options.fov().set(30) }
            context.waitTicks(20)
            context.takeScreenshot("visionary-kit-70-eyes-night")
            context.runOnClient<Throwable> { it.options.setCameraType(CameraType.FIRST_PERSON) }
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

    private fun me(server: MinecraftServer, strangers: Pair<UUID, UUID>): ServerPlayer =
        server.playerList.players.first { it.uuid != strangers.first && it.uuid != strangers.second }

    private inline fun <reified T : Entity> tagged(server: MinecraftServer, strangers: Pair<UUID, UUID>, tag: String): T {
        val me = me(server, strangers)
        return me.level().getEntitiesOfClass(T::class.java, me.boundingBox.inflate(24.0)) { tag in it.entityTags() }.first()
    }

    /** A second player in the world, standing facing the camera: a server-made one, as in the spike. */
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
        val VISIONARY: RgbColor = RgbColor.of(143, 181, 241)
    }
}
