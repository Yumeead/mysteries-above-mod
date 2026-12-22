package me.vangoo.mysteries.gametest

import com.mojang.authlib.GameProfile
import io.netty.channel.embedded.EmbeddedChannel
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.client.beyonder.ClientMemory
import me.vangoo.mysteries.client.render.WorldEffects
import me.vangoo.mysteries.client.screen.AbilityBookScreen
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.visionary.Psyche
import me.vangoo.mysteries.pathways.visionary.Recollections
import me.vangoo.mysteries.pathways.visionary.Whereabouts
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext
import net.minecraft.commands.arguments.EntityAnchorArgument
import net.minecraft.core.BlockPos
import net.minecraft.core.GlobalPos
import net.minecraft.network.Connection
import net.minecraft.network.protocol.PacketFlow
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.network.CommonListenerCookie
import net.minecraft.world.entity.Entity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.GameType
import net.minecraft.world.level.storage.LevelData
import java.util.Optional
import java.util.UUID

/**
 * Phase 3 of the Visionary plan (`docs/pathways/visionary-rework-plan.md`, §6.5–6.9): the Psychiatrist's powers, the
 * blows at a mind seen from the victim's side. A server-made second player ("Doctor", Seq. 7) casts at the local one.
 *
 * Frenzy struck at the local player (the ring on its way, then the throbbing screen), Appeasement on oneself (the calm
 * lens and its rings), Awe from the victim's side (the dragon rising, roaring, holding, crumbling) and from the caster's
 * (pale), Telepathy on the Doctor through a candle (the dream's bottom: bed, keepsake, grave) and a cue whispered at a
 * villager. Run with `-Ponly=psychiatrist`; frames: `mod/build/run/clientGameTest/screenshots/visionary-psychiatrist-*`.
 */
@Suppress("UnstableApiUsage")
class VisionaryPsychiatristClientGameTest : FabricClientGameTest {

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
            server.runCommand("summon minecraft:zombie ~-3.5 ~ ~6.5 {NoAI:1b,PersistenceRequired:1b,Tags:[\"struck\"]}")
            server.runCommand("summon minecraft:villager ~3.5 ~ ~5.5 {NoAI:1b,Tags:[\"struck\"]}")
            server.runCommand("summon minecraft:pig ~5.5 ~ ~3.5 {NoAI:1b,Tags:[\"struck\"]}")
            context.waitTicks(10)
            val doctorId = UUID.randomUUID()
            server.runOnServer<Throwable> { srv ->
                val me = me(srv, doctorId)
                stranger(srv, me, doctorId, "Doctor", me.x, me.z + 8.0)
                Ascension.bestow(doctor(srv, doctorId), ModPathways.byName("Visionary")!!, Sequence(7))
                Ascension.bestow(me, ModPathways.byName("Visionary")!!, Sequence(7))
                me.lookAt(EntityAnchorArgument.Anchor.EYES, doctor(srv, doctorId).eyePosition)
            }
            context.waitTicks(20)
            fun doctorFaces(target: (MinecraftServer) -> Entity) = server.runOnServer<Throwable> { srv ->
                doctor(srv, doctorId).lookAt(EntityAnchorArgument.Anchor.EYES, target(srv).boundingBox.center)
            }

            // Frenzy, from the victim's side: the Doctor's pupils widen, the ring comes, the screen throbs.
            doctorFaces { me(it, doctorId) }
            cast(server, doctorId, "visionary_surge_of_insanity") { doctor(it, doctorId) }
            context.waitTicks(10)
            held(context) { context.takeScreenshot("visionary-psychiatrist-10-frenzy-ripple") }
            context.waitTicks(16)
            context.takeScreenshot("visionary-psychiatrist-11-frenzy")
            context.waitTicks(30)
            context.takeScreenshot("visionary-psychiatrist-12-frenzy-late")
            server.runOnServer<Throwable> { srv -> check(Psyche.has(me(srv, doctorId), Psyche.Mark.FRENZY)) { "Шал не влучив" } }

            // Appeasement by the Doctor (a frenzied mind cannot crouch to calm itself): the colours come back, the heart slows.
            server.runOnServer<Throwable> { srv -> doctor(srv, doctorId).teleportTo(me(srv, doctorId).x, me(srv, doctorId).y, me(srv, doctorId).z + 3.0) }
            doctorFaces { me(it, doctorId) }
            cast(server, doctorId, "visionary_appeasement") { doctor(it, doctorId) }
            context.waitTicks(20)
            context.takeScreenshot("visionary-psychiatrist-20-calm")
            context.waitTicks(30)
            server.runOnServer<Throwable> { srv -> check(!Psyche.has(me(srv, doctorId), Psyche.Mark.FRENZY)) { "Умиротворення не зняло шал" } }
            context.takeScreenshot("visionary-psychiatrist-21-calm-after")
            context.waitTicks(40)

            // Awe, from the victim's side: the dragon rears up behind the Doctor.
            server.runOnServer<Throwable> { srv -> doctor(srv, doctorId).teleportTo(me(srv, doctorId).x, me(srv, doctorId).y, me(srv, doctorId).z + 9.0) }
            server.runOnServer<Throwable> { srv -> me(srv, doctorId).lookAt(EntityAnchorArgument.Anchor.EYES, doctor(srv, doctorId).eyePosition.add(0.0, 2.0, 0.0)) }
            context.waitTicks(4)
            cast(server, doctorId, "visionary_awe") { doctor(it, doctorId) }
            context.waitTicks(12)
            held(context) { context.takeScreenshot("visionary-psychiatrist-30-awe-rising") }
            context.waitTicks(16)
            context.takeScreenshot("visionary-psychiatrist-31-awe-roar")
            context.waitTicks(36)
            context.takeScreenshot("visionary-psychiatrist-32-awe-hold")
            context.waitTicks(30)
            held(context) { context.takeScreenshot("visionary-psychiatrist-33-awe-crumble") }
            context.waitTicks(60)

            // Awe, from the caster's side: a pale shape of it over the three mobs.
            server.runOnServer<Throwable> { srv -> me(srv, doctorId).lookAt(EntityAnchorArgument.Anchor.EYES, me(srv, doctorId).position().add(0.0, 1.6, 8.0)) }
            // Facing the camera from the front: the dragon stands behind oneself.
            context.input.pressKey { it.keyTogglePerspective }
            context.input.pressKey { it.keyTogglePerspective }
            context.waitTicks(4)
            cast(server, doctorId, "visionary_awe") { me(it, doctorId) }
            context.waitTicks(30)
            context.takeScreenshot("visionary-psychiatrist-34-awe-pale")
            context.input.pressKey { it.keyTogglePerspective }
            context.waitTicks(80)

            // The Doctor's day, for the Memory: a walk round the field (sampled as the minute's steps would be), and a
            // zombie's blow to be afraid of. Their home is a little house forty blocks off, so its map has something to show.
            server.runOnServer<Throwable> { srv ->
                val doctor = doctor(srv, doctorId)
                val me = me(srv, doctorId)
                for ((dx, dz) in listOf(-30.0 to 10.0, -20.0 to 35.0, 5.0 to 45.0, 25.0 to 30.0, 38.0 to 22.0)) {
                    doctor.teleportTo(me.x + dx, me.y, me.z + dz)
                    Whereabouts.sample(srv)
                }
                val zombie = net.minecraft.world.entity.EntityTypes.ZOMBIE.create(me.level(), net.minecraft.world.entity.EntitySpawnReason.COMMAND)!!
                doctor.hurtServer(me.level(), me.level().damageSources().mobAttack(zombie), 1f)
                doctor.heal(20f)
            }

            // Telepathy on the Doctor: a candle burns by them, they watch it, the bottom of their dream comes up.
            server.runOnServer<Throwable> { srv ->
                val doctor = doctor(srv, doctorId)
                val me = me(srv, doctorId)
                doctor.teleportTo(me.x, me.y, me.z + 5.0)
                AbilityServices.cooldowns.forget(me.uuid)
                me.inventory.add(ItemStack(Items.GLOWSTONE_DUST, 4))
                doctor.inventory.add(ItemStack(Items.TOTEM_OF_UNDYING))
                val home = BlockPos.containing(me.x + 40, me.y, me.z + 25)
                // A small house round the bed and a gravel patch where they fell, so the maps have something to show.
                val world = srv.overworld()
                for (p in BlockPos.betweenClosed(home.offset(-5, 0, -5), home.offset(5, 3, 5))) {
                    val edge = p.x == home.x - 5 || p.x == home.x + 5 || p.z == home.z - 5 || p.z == home.z + 5
                    val block = when {
                        p.y == home.y + 3 -> net.minecraft.world.level.block.Blocks.DARK_OAK_PLANKS
                        edge -> net.minecraft.world.level.block.Blocks.COBBLESTONE
                        else -> net.minecraft.world.level.block.Blocks.AIR
                    }
                    world.setBlockAndUpdate(p, block.defaultBlockState())
                }
                // Inside: the bed itself, a table and a lamp — what the globe shows through its missing roof.
                world.setBlockAndUpdate(home, net.minecraft.world.level.block.Blocks.BED.red().defaultBlockState())
                world.setBlockAndUpdate(home.offset(2, 0, -2), net.minecraft.world.level.block.Blocks.CRAFTING_TABLE.defaultBlockState())
                world.setBlockAndUpdate(home.offset(-3, 0, 3), net.minecraft.world.level.block.Blocks.BOOKSHELF.defaultBlockState())
                world.setBlockAndUpdate(home.offset(-3, 0, -3), net.minecraft.world.level.block.Blocks.LANTERN.defaultBlockState())
                for (p in BlockPos.betweenClosed(home.offset(-4, -1, -4), home.offset(4, -1, 4))) {
                    world.setBlockAndUpdate(p, net.minecraft.world.level.block.Blocks.OAK_PLANKS.defaultBlockState())
                }
                for (p in BlockPos.betweenClosed(home.offset(12, -1, -3), home.offset(18, -1, 3))) {
                    world.setBlockAndUpdate(p, net.minecraft.world.level.block.Blocks.DIRT_PATH.defaultBlockState())
                }
                val grave = BlockPos.containing(me.x - 60, me.y, me.z + 10)
                for (p in BlockPos.betweenClosed(grave.offset(-3, -1, -3), grave.offset(3, -1, 3))) {
                    world.setBlockAndUpdate(p, net.minecraft.world.level.block.Blocks.GRAVEL.defaultBlockState())
                }
                doctor.setRespawnPosition(ServerPlayer.RespawnConfig(LevelData.RespawnData.of(doctor.level().dimension(), home, 0f, 0f), true), false)
                doctor.lastDeathLocation = Optional.of(GlobalPos.of(doctor.level().dimension(), grave))
                val candle = BlockPos.containing(doctor.x + 1.5, doctor.y, doctor.z - 1.5)
                srv.overworld().setBlockAndUpdate(candle, net.minecraft.world.level.block.Blocks.CANDLE.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.CandleBlock.LIT, true))
                doctor.lookAt(EntityAnchorArgument.Anchor.EYES, net.minecraft.world.phys.Vec3.atBottomCenterOf(candle).add(0.0, 0.55, 0.0))
                me.lookAt(EntityAnchorArgument.Anchor.EYES, doctor.boundingBox.center)
            }
            cast(server, doctorId, "visionary_telepathy") { me(it, doctorId) }
            context.waitTicks(25)
            context.takeScreenshot("visionary-psychiatrist-40-telepathy-flame")
            context.waitTicks(30)
            context.takeScreenshot("visionary-psychiatrist-41-telepathy-trance")
            context.waitTicks(110)
            context.takeScreenshot("visionary-psychiatrist-42-telepathy-dream")
            context.waitTicks(30)
            context.takeScreenshot("visionary-psychiatrist-43-telepathy-globe")
            context.waitTicks(68)
            context.takeScreenshot("visionary-psychiatrist-44-telepathy-carried")
            context.waitTicks(32)

            // The Memory: what the dream gave up is kept in the book, on a compass round the reader and on the torn maps
            // of the Doctor's home and grave; pinned, the home draws a thread of motes in the world.
            server.runOnServer<Throwable> { srv ->
                val card = Recollections.of(me(srv, doctorId)).firstOrNull { it.id == doctorId } ?: error("Телепатія не завела картку в Пам'яті")
                check(card.dream?.home != null && card.dream?.fear != null && card.dream!!.trail.size >= 3) { "Сон записано не весь: ${card.dream}" }
            }
            context.waitTicks(20)
            for ((shown, shot) in listOf("COMPASS" to "60-memory-compass", "HOME" to "61-memory-home", "GRAVE" to "62-memory-grave")) {
                context.runOnClient<Throwable> {
                    ClientMemory.shown = shown
                    it.gui.setScreen(AbilityBookScreen(AbilityBookScreen.Page.MEMORY))
                }
                context.waitTicks(6)
                context.takeScreenshot("visionary-psychiatrist-$shot")
            }
            context.runOnClient<Throwable> {
                it.gui.setScreen(null)
                ClientMemory.pinned = ClientMemory.entries.first { e -> e.card.id == doctorId }.card.dream!!.home
            }
            server.runOnServer<Throwable> { srv ->
                val me = me(srv, doctorId)
                me.lookAt(EntityAnchorArgument.Anchor.EYES, net.minecraft.world.phys.Vec3(me.x + 40, me.eyeY - 0.4, me.z + 25))
            }
            context.waitTicks(40)
            context.takeScreenshot("visionary-psychiatrist-63-memory-thread")
            context.runOnClient<Throwable> { ClientMemory.pinned = null }

            // A cue whispered at the villager: one thin ring and a seed sinking into the head.
            server.runOnServer<Throwable> { srv ->
                val me = me(srv, doctorId)
                val villager = me.level().getEntitiesOfClass(net.minecraft.world.entity.npc.villager.Villager::class.java, me.boundingBox.inflate(24.0)).first()
                villager.teleportTo(me.x + 1.5, me.y, me.z + 4.0)
                me.lookAt(EntityAnchorArgument.Anchor.EYES, villager.boundingBox.center)
            }
            context.waitTicks(4)
            cast(server, doctorId, "visionary_psychic_cue") { me(it, doctorId) }
            context.waitTicks(3)
            held(context) { context.takeScreenshot("visionary-psychiatrist-50-cue-whisper") }
            context.waitTicks(6)
            held(context) { context.takeScreenshot("visionary-psychiatrist-51-cue-seed") }
            context.waitTicks(20)

            // Go, at the local player: the Doctor beside them looks at a spot eight blocks off, and with no key pressed
            // the game walks them there itself.
            var start = net.minecraft.world.phys.Vec3.ZERO
            var spot = BlockPos.ZERO
            server.runOnServer<Throwable> { srv ->
                val me = me(srv, doctorId)
                val doctor = doctor(srv, doctorId)
                doctor.teleportTo(me.x + 1.0, me.y, me.z)
                spot = BlockPos.containing(me.x - 6.0, me.y - 1, me.z + 6.0)
                doctor.lookAt(EntityAnchorArgument.Anchor.EYES, net.minecraft.world.phys.Vec3.atCenterOf(spot))
                val cue = AbilityServices.beyonders.of(doctor.uuid)!!.abilities.first { it.identity.id == "visionary_psychic_cue" } as me.vangoo.mysteries.ability.Ability
                AbilityServices.modes.select(doctor.uuid, cue, Sequence(7), "go")
                start = me.position()
            }
            cast(server, doctorId, "visionary_psychic_cue") { doctor(it, doctorId) }
            context.waitTicks(10)
            // Where the Doctor's gaze actually landed: the cue's own place, not the spot aimed at.
            server.runOnServer<Throwable> { srv -> spot = me(srv, doctorId).getAttached(Psyche.SWAY)?.at?.below() ?: error("Підказку «Іди» не посаджено") }
            context.waitTicks(20)
            context.takeScreenshot("visionary-psychiatrist-52-cue-walk")
            context.waitTicks(40)
            server.runOnServer<Throwable> { srv ->
                val me = me(srv, doctorId)
                val left = me.position().distanceTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(spot.above()))
                check(left < 2.5) { "Гравець не дійшов: ${"%.1f".format(left)} бл. до точки, зрушив на ${"%.1f".format(me.position().distanceTo(start))}" }
            }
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

    /** The request a key press sends, by [who], with a full tank and no cooldown in the way. */
    private fun cast(server: TestServerContext, doctorId: UUID, identity: String, who: (MinecraftServer) -> ServerPlayer) =
        server.runOnServer<Throwable> { srv ->
            val player = who(srv)
            val beyonder = AbilityServices.beyonders.of(player.uuid) ?: error("Гравець не Потойбічний")
            AbilityServices.cooldowns.forget(player.uuid)
            beyonder.setSpirituality(Spirituality.full(beyonder.maxSpirituality))
            AbilityRequests.cast(player, AbilityIdentity.of(identity))
        }

    private fun me(server: MinecraftServer, doctor: UUID): ServerPlayer = server.playerList.players.first { it.uuid != doctor }

    private fun doctor(server: MinecraftServer, doctor: UUID): ServerPlayer = server.playerList.getPlayer(doctor)!!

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
