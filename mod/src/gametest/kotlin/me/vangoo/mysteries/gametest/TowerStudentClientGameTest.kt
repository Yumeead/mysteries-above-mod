package me.vangoo.mysteries.gametest

import me.vangoo.mysteries.net.payload.TowerPayload
import me.vangoo.mysteries.net.ModChannels
import net.minecraft.world.item.Items
import net.minecraft.world.item.ItemStack
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket
import io.netty.channel.embedded.EmbeddedChannel
import net.minecraft.network.protocol.PacketFlow
import net.minecraft.network.Connection
import com.mojang.authlib.GameProfile
import net.minecraft.server.network.CommonListenerCookie
import java.util.UUID
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.client.render.Deductions
import me.vangoo.mysteries.client.render.Observations
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.whitetower.Weakness
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.commands.arguments.EntityAnchorArgument
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.LivingEntity

/** The Student at work: clues on a zombie, the conclusion, the blow; and what they notice without asking. */
@Suppress("UnstableApiUsage")
class TowerStudentClientGameTest : FabricClientGameTest {

    override fun runTest(context: ClientGameTestContext) {
        if (skipped()) return
        context.worldBuilder().create().use { world ->
            world.connection.waitForChunksRender()
            val server = world.server
            for (line in listOf(
                "gamerule doDaylightCycle false", "gamerule doMobSpawning false", "time set noon", "gamemode survival @a", "difficulty easy", "weather clear",
                "fill ~-12 ~-1 ~-8 ~12 ~-1 ~20 minecraft:spruce_planks", "fill ~-12 ~ ~-8 ~12 ~6 ~20 minecraft:air",
                "fill ~-6 ~ ~9 ~6 ~4 ~9 minecraft:stone_bricks",
                "execute as @a at @s align xyz run tp @s ~0.5 ~ ~0.5 0 0",
            )) server.runCommand(line)
            context.waitTicks(20)
            // Another test in the same client may have left it either way.
            fun hud(shown: Boolean) = context.runOnClient<Throwable> { if (it.gui.hud.isHidden == shown) it.gui.hud.toggle() }
            hud(false)
            fun shot(name: String) = context.takeScreenshot("tower-student-$name")
            fun <T> me(act: (ServerPlayer) -> T): T = server.computeOnServer<T, Throwable> { act(it.playerList.players.first()) }
            fun here(line: String) = server.runCommand("execute as @a at @s $line")
            val home = me { it.position() }
            me { Ascension.bestow(it, ModPathways.byName("WhiteTower")!!, Sequence(8)) }
            context.waitTicks(10)

            fun body(player: ServerPlayer): LivingEntity = player.level().getEntitiesOfClass(LivingEntity::class.java, player.boundingBox.inflate(10.0)) { it !is ServerPlayer }.first()
            fun watch(part: Weakness) { me { it.lookAt(EntityAnchorArgument.Anchor.EYES, part.spot(body(it))) }; context.waitTicks(1) }
            fun away() { me { it.lookAt(EntityAnchorArgument.Anchor.EYES, home.add(2.4, 1.6, 4.0)) }; context.waitTicks(1) }
            fun study(name: String, mob: String, turn: Int, part: Weakness, far: Double, betray: (LivingEntity) -> Unit) {
                here("run summon minecraft:$mob ~ ~ ~$far {NoAI:1b,Silent:1b,Rotation:[${turn}f,0f],attributes:[{id:\"minecraft:max_health\",base:200}],Health:200f,equipment:{head:{id:\"minecraft:leather_helmet\",count:1}}}")
                context.waitTicks(6)
                me { player ->
                    AbilityServices.beyonders.of(player.uuid)!!.let { it.setSpirituality(Spirituality.full(it.maxSpirituality)) }
                    AbilityServices.cooldowns.forget(player.uuid)
                    player.lookAt(EntityAnchorArgument.Anchor.EYES, body(player).boundingBox.center)
                    println("TOWER STUDY ${AbilityRequests.cast(player, AbilityIdentity.of("whitetower_deduction"))}")
                }
                if (name == "hand") for (at in listOf(4, 5, 5, 6, 8)) { context.waitTicks(at); shot("begin-$at-${me { p -> p.tickCount } % 1000}") }
                away()
                for (n in 0 until 3) {
                    me { betray(body(it)) }
                    context.waitTicks(4)
                    if (n == 0) { shot("$name-clue-1"); context.waitTicks(6); shot("$name-clue-2") }
                    watch(part)
                    if (n == 0) { context.waitTicks(2); shot("$name-held"); context.waitTicks(4); shot("$name-caught-1"); context.waitTicks(4); shot("$name-caught-2") }
                    context.waitTicks(12)
                    away()
                    context.waitTicks(if (n < 2) 24 else 0)
                    if (n == 1) shot("$name-two")
                }
                val id = me { body(it).id }
                check(context.computeOnClient<Weakness?, Throwable> { Deductions.weak(id) } == part) { "Слабке місце $name: ${context.computeOnClient<Weakness?, Throwable> { Deductions.weak(id) }}" }
                context.waitTicks(2); shot("$name-weak-1"); watch(part)
                for (at in listOf(5, 5, 5, 8)) { context.waitTicks(at); shot("$name-weak-${at}-${me { p -> p.tickCount } % 1000}") }
                me { val it2 = body(it); it.swing(InteractionHand.MAIN_HAND); it2.invulnerableTime = 0; it2.hurtServer(it.level(), it.damageSources().playerAttack(it), 2f) }
                for (at in listOf(2, 3, 4, 6, 8)) { context.waitTicks(at); shot("$name-crack-$at") }
                server.runCommand("tp @e[type=$mob] ~ -200 ~")
                context.waitTicks(12)
            }
            study("hand", "zombie", 180, Weakness.HAND, 3.0) { it.swing(InteractionHand.MAIN_HAND) }
            study("head", "pillager", 180, Weakness.HEAD, 3.4) { it.invulnerableTime = 0; it.hurtServer(it.level() as net.minecraft.server.level.ServerLevel, it.damageSources().generic(), 1f) }
            study("back", "cow", 0, Weakness.BACK, 7.0) { }

            // What each blow leaves behind it, on every kind of body, side by side.
            val id = UUID.randomUUID()
            server.runOnServer<Throwable> { srv ->
                val near = srv.playerList.players.first()
                val cookie = CommonListenerCookie.createInitial(GameProfile(id, "Victim"), false)
                val player = ServerPlayer(srv, near.level(), cookie.gameProfile(), cookie.clientInformation())
                val connection = Connection(PacketFlow.SERVERBOUND)
                EmbeddedChannel(connection)
                srv.playerList.placeNewPlayer(connection, player, cookie)
                player.connection.handleAcceptPlayerLoad(ServerboundPlayerLoadedPacket())
                player.setItemSlot(EquipmentSlot.MAINHAND, ItemStack(Items.IRON_SWORD))
                player.snapTo(home.x - 0.7, home.y, home.z + 4, 180f, 0f)
                player.yBodyRot = 180f; player.yHeadRot = 180f
            }
            for ((n, mob) in listOf("zombie", "pillager", "cow", "villager").withIndex()) here("run summon minecraft:$mob ~${listOf(0.9, -2.3, 2.9, -3.9)[n]} ~ ~${if (mob == "cow") 5.2 else 4.2} {NoAI:1b,Silent:1b,Rotation:[${if (mob == "cow") 235 else 180}f,0f],equipment:{head:{id:\"minecraft:leather_helmet\",count:1}}}")
            context.waitTicks(8)
            me { it.lookAt(EntityAnchorArgument.Anchor.EYES, home.add(-0.3, 1.1, 4.0)) }
            fun strike(part: Weakness, ticks: Int, onMe: Boolean) = me { p ->
                val all = if (onMe) listOf(p) else p.level().getEntitiesOfClass(LivingEntity::class.java, p.boundingBox.inflate(10.0)) { it !== p }
                for (body in all) ModChannels.TOWER.sendTo(listOf(p), TowerPayload.Clue(body.id, part, TowerPayload.Clue.Stage.CRACKED, ticks))
            }
            for (part in Weakness.entries) {
                val lasts = if (part == Weakness.BACK) 14 else 40
                strike(part, lasts, false)
                for (at in listOf(3, 5, 6, 12, 12)) { context.waitTicks(at); shot("all-${part.name.lowercase()}-$at-${me { p -> p.tickCount } % 1000}") }
                context.waitTicks(20)
            }
            me { p -> p.setItemSlot(EquipmentSlot.MAINHAND, ItemStack(Items.IRON_SWORD)) }
            context.waitTicks(30)
            hud(true)
            for (part in Weakness.entries) {
                shot("own-${part.name.lowercase()}-0")
                strike(part, if (part == Weakness.BACK) 14 else 24, true)
                for (at in listOf(4, 6, 5)) { context.waitTicks(at); shot("own-${part.name.lowercase()}-$at") }
                context.waitTicks(26)
            }
            hud(false)
            server.runOnServer<Throwable> { srv -> srv.playerList.remove(srv.playerList.getPlayer(id)!!) }
            server.runCommand("kill @e[type=!player]")
            context.waitTicks(30)

            // A corridor with a trap in it, seen once.
            for (line in listOf(
                "run setblock ~-1 ~ ~4 minecraft:tripwire_hook[facing=east,attached=true]", "run setblock ~ ~ ~4 minecraft:tripwire[attached=true,east=true,west=true]", "run setblock ~1 ~ ~4 minecraft:tripwire_hook[facing=west,attached=true]",
                "run setblock ~-2 ~ ~5 minecraft:trapped_chest", "run setblock ~2 ~-1 ~4 minecraft:tnt", "run setblock ~2 ~ ~4 minecraft:stone_pressure_plate", "run setblock ~2 ~1 ~6 minecraft:infested_stone_bricks", "run setblock ~1 ~ ~6 minecraft:suspicious_sand",
            )) here(line)
            me { it.lookAt(EntityAnchorArgument.Anchor.EYES, home.add(0.0, 0.8, 5.0)) }
            var waited = 0
            while (context.computeOnClient<Int, Throwable> { Observations.paled.size } == 0) { context.waitTicks(1); check(++waited < 60) { "Пасток не помічено" } }
            context.waitTicks(4); println("TOWER TRAPS ${context.computeOnClient<String, Throwable> { "${Observations.paled} at ${it.player!!.blockPosition()}" }}"); shot("traps-1"); context.waitTicks(20); shot("traps-2"); context.waitTicks(28); shot("traps-3")
            context.waitTicks(30)
            check(context.computeOnClient<Int, Throwable> { Observations.paled.size } == 0) { "Пастки біліють удруге" }
            hud(true)
        }
    }
}
