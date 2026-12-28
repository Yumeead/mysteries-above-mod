package me.vangoo.mysteries.gametest

import com.mojang.authlib.GameProfile
import io.netty.channel.embedded.EmbeddedChannel
import me.vangoo.domain.rituals.RiteDomain
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.client.render.WorldEffects
import me.vangoo.mysteries.client.screen.AbilityBookScreen
import me.vangoo.mysteries.item.Charms
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.RitePayload
import me.vangoo.mysteries.net.payload.RitePayload.Stage
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.common.rite.Ceremonies
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.commands.arguments.EntityAnchorArgument
import net.minecraft.core.BlockPos
import net.minecraft.network.Connection
import net.minecraft.network.protocol.PacketFlow
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.network.CommonListenerCookie
import net.minecraft.world.InteractionHand
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.ResolvableProfile
import net.minecraft.world.level.block.AbstractCandleBlock
import net.minecraft.world.phys.Vec3
import java.util.UUID

/**
 * Phase 2 of the White Tower plan (§5): rites. Somebody else's seen from afar, one's own from within, all five realms
 * answering, a rite torn, an altar left with its listener, the last sight of the dead, the mirror, a soul from afar, a wall
 * left standing and every charm. Run with `-Ponly=towerrite`; `RITE_PART=<part>` in the environment leaves only the scenes named so.
 */
@Suppress("UnstableApiUsage")
class TowerRiteClientGameTest : FabricClientGameTest {

    override fun runTest(context: ClientGameTestContext) {
        if (skipped()) return
        context.worldBuilder().create().use { world ->
            world.connection.waitForChunksRender()
            val server = world.server
            for (line in listOf(
                "gamerule doDaylightCycle false", "gamerule doMobSpawning false", "time set 12800", "gamemode survival @a", "difficulty normal", "weather clear",
                "fill ~-14 ~-1 ~-14 ~14 ~-1 ~20 minecraft:spruce_planks", "fill ~-14 ~ ~-14 ~14 ~9 ~20 minecraft:air",
                "fill ~-3 ~-1 ~7 ~3 ~-1 ~13 minecraft:polished_deepslate",
                "execute as @a at @s align xyz run tp @s ~0.5 ~ ~0.5 0 0",
            )) server.runCommand(line)
            context.waitTicks(20)
            context.runOnClient<Throwable> { it.gui.hud.toggle(); it.languageManager.setSelected("uk_ua"); it.options.languageCode = "uk_ua"; it.reloadResourcePacks() }
            context.waitTicks(60)

            fun shot(name: String) {
                context.runOnClient<Throwable> { WorldEffects.held = true }
                context.takeScreenshot("tower-rite-$name")
                context.runOnClient<Throwable> { WorldEffects.held = false }
            }
            fun <T> me(act: (ServerPlayer) -> T): T = server.computeOnServer<T, Throwable> { act(it.playerList.players.first { p -> p.gameProfile.name != MATE }) }
            fun here(line: String) = server.runCommand("execute as @a[name=!$MATE] at @s $line")
            val home = me { it.position() }
            val ground = BlockPos.containing(home)
            val part = System.getenv("RITE_PART").orEmpty().split(",").filter { it.isNotEmpty() }
            fun scene(name: String, act: () -> Unit) { if (part.isEmpty() || part.any { it.startsWith(name) }) { println("RITE SCENE $name"); act() } }

            me { Ascension.bestow(it, ModPathways.byName("WhiteTower")!!, Sequence(7)) }
            server.runOnServer<Throwable> { s ->
                val cookie = CommonListenerCookie.createInitial(GameProfile(UUID.randomUUID(), MATE), false)
                val player = ServerPlayer(s, s.overworld(), cookie.gameProfile(), cookie.clientInformation())
                val connection = Connection(PacketFlow.SERVERBOUND)
                EmbeddedChannel(connection)
                s.playerList.placeNewPlayer(connection, player, cookie)
                player.connection.handleAcceptPlayerLoad(ServerboundPlayerLoadedPacket())
                player.snapTo(home.x, home.y, home.z + 11, 180f, 0f)
                Ascension.bestow(player, ModPathways.byName("WhiteTower")!!, Sequence(8))
            }
            context.waitTicks(20)
            fun mate(act: (ServerPlayer) -> Unit) = server.runOnServer<Throwable> { act(it.playerList.getPlayerByName(MATE)!!) }

            /** An altar in front of whoever stands at [z] looking [way] (+1: away from the viewer, −1: to them). */
            class Site(val z: Int, val way: Int, val domain: RiteDomain?, val candles: Int = 3) {
                val wicks: List<BlockPos> = when (candles) {
                    1 -> listOf(ground.offset(0, 0, z + way * 2))
                    2 -> listOf(ground.offset(way, 0, z + way * 3), ground.offset(0, 0, z + way * 2))
                    // From whoever leads it, the left one is first.
                    else -> listOf(ground.offset(way, 0, z + way * 3), ground.offset(-way, 0, z + way * 3), ground.offset(0, 0, z + way * 2))
                }
                fun build(vararg laid: String) {
                    server.runCommand("kill @e[type=item]")
                    val names = if (candles == 3) listOf(domain!!.candles.first + "_candle", domain.candles.second + "_candle", "candle") else List(candles) { "candle" }
                    wicks.zip(names).forEach { (at, name) -> server.runCommand("setblock ${at.x} ${at.y} ${at.z} minecraft:$name") }
                    laid.forEachIndexed { i, what -> server.runCommand("summon minecraft:item ${home.x + (i - (laid.size - 1) / 2.0) * 0.5} ${home.y + 0.05} ${home.z + z + way * 3} {PickupDelay:32767,Age:-32768,Item:{id:\"minecraft:$what\",count:1}}") }
                    context.waitTicks(4)
                }
                fun clear() { wicks.forEach { server.runCommand("setblock ${it.x} ${it.y} ${it.z} minecraft:air") }; server.runCommand("kill @e[type=item]"); context.waitTicks(2) }
            }

            fun ServerPlayer.ready() {
                AbilityServices.beyonders.of(uuid)!!.let { it.setSpirituality(Spirituality.full(it.maxSpirituality)) }
                AbilityServices.cooldowns.forget(uuid)
                setItemInHand(InteractionHand.MAIN_HAND, ItemStack(Items.IRON_SWORD))
            }

            /**
             * Leads the rite of [who] by the server's hand, tick by tick; at every stage frames are taken at [frames] of it (its
             * ticks). [until]: the stage to stop before.
             */
            fun lead(name: String, who: String, site: Site, frames: Map<Stage, List<Int>>, until: Stage? = null, fast: Boolean = false, dawdle: Int = 0, after: (Stage, Int) -> Unit = { _, _ -> }) {
                fun <T> led(act: (ServerPlayer) -> T): T = server.computeOnServer<T, Throwable> { s -> act(s.playerList.players.first { (it.gameProfile.name == MATE) == (who == MATE) }) }
                led { it.ready(); it.yRot = if (site.way > 0) 0f else 180f; println("RITE CAST ${AbilityRequests.cast(it, RITE)}") }
                var stage: Stage? = null
                var age = 0
                for (n in 0 until 1600) {
                    val now = led { player ->
                        val at = Ceremonies.stageOf(player.uuid)
                        val level = player.level()
                        fun lit(pos: BlockPos) = level.getBlockState(pos).let { it.block is AbstractCandleBlock && AbstractCandleBlock.isLit(it) }
                        fun turnTo(pos: BlockPos) = player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atLowerCornerOf(pos).add(0.5, 0.42, 0.5))
                        // Whoever does not know what comes next looks at the altar and waits.
                        if (at == stage && age < dawdle && at != Stage.PRAYER) player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3(home.x, home.y + if (at == Stage.WALL) 1.0 else 0.5, home.z + site.z + site.way * 3))
                        else when (at) {
                            Stage.WALL -> { val yaw = player.yRot + if (fast) 16f else 7f; player.connection.teleport(player.x, player.y, player.z, yaw, 8f); player.yRot = yaw }
                            Stage.CANDLES -> site.wicks.firstOrNull { !lit(it) }?.let(::turnTo)
                            // The eyes stay where the last candle left them, unless a scene leads them elsewhere.
                            Stage.PRAYER -> if (who == "me") Unit else player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3(home.x, home.y + 1.25, home.z + site.z + site.way * 3))
                            Stage.ANSWER -> player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3(home.x, home.y + 1.25, home.z + site.z + site.way * 3))
                            Stage.FAREWELL -> site.wicks.lastOrNull { lit(it) }?.let(::turnTo)
                            else -> Unit
                        }
                        player.yHeadRot = player.yRot
                        player.yBodyRot = player.yRot
                        at
                    }
                    if (now != stage) { stage = now; age = 0; println("RITE STAGE $name $now at $n") }
                    if (now == null || now == until) break
                    context.waitTicks(1)
                    age++
                    if (age in frames[now].orEmpty()) shot("$name-${now.ordinal}${now.name.lowercase()}-%03d".format(age))
                    after(now, age)
                }
            }
            fun series(name: String, vararg at: Int) { var now = 0; for (t in at) { context.waitTicks(t - now); now = t; shot("$name-%03d".format(t)) } }
            fun watch() { me { it.connection.teleport(home.x - 3.0, home.y, home.z + 3.0, -20f, 2f) }; context.waitTicks(5) }

            scene("afar") {
                watch()
                for (domain in RiteDomain.entries.filter { d -> part.none { it.startsWith("afar-") } || "afar-${d.id}" in part }) {
                    val site = Site(11, -1, domain)
                    site.build("diamond", "golden_apple")
                    val first = domain == RiteDomain.NIGHT
                    val frames = if (first) mapOf(Stage.WALL to listOf(8, 20, 34, 46), Stage.CANDLES to listOf(3, 9, 20, 36), Stage.PRAYER to listOf(8, 22, 36, 50, 66), Stage.ANSWER to listOf(8, 16, 30, 46), Stage.FAREWELL to listOf(8, 20))
                        else mapOf(Stage.PRAYER to listOf(40), Stage.ANSWER to listOf(8, 18, 34))
                    lead("afar-${domain.id}", MATE, site, frames, fast = !first)
                    if (first) series("afar-fall", 3, 8, 13, 19) else context.waitTicks(28)
                    site.clear()
                }
            }
            // What the rite shows of its next step to the one who leads it.
            scene("guide") {
                me { it.connection.teleport(home.x, home.y, home.z, 0f, 12f) }
                val site = Site(0, 1, RiteDomain.STORM)
                site.build("diamond")
                context.waitTicks(4)
                lead("guide", "me", site, mapOf(Stage.WALL to listOf(6, 14, 22, 40, 60), Stage.CANDLES to listOf(6, 14, 22, 30, 45), Stage.PRAYER to listOf(10, 24, 29, 34, 46), Stage.FAREWELL to listOf(5, 14, 24, 34, 50)), dawdle = 26) { stage, age ->
                    if (stage == Stage.PRAYER && age in 14..32) me { it.connection.teleport(it.x + if (age % 2 == 0) 0.12 else -0.12, it.y, it.z, it.yRot, it.xRot) }
                }
                context.waitTicks(20)
                site.clear()
            }
            // The prayer: before the eyes, in lines, and after them when they turn away.
            scene("prayer") {
                for ((domain, laid) in listOf(RiteDomain.KNOWLEDGE to "diamond", RiteDomain.NIGHT to "bone")) {
                    me { it.connection.teleport(home.x, home.y, home.z, 0f, 12f) }
                    val site = Site(0, 1, domain)
                    if (laid == "bone") { here("run summon minecraft:villager ${home.x} ${home.y} ${home.z + 3} {Silent:1b}"); context.waitTicks(10); server.runCommand("kill @e[type=villager]"); context.waitTicks(25) }
                    site.build(laid)
                    lead("prayer-${domain.id}", "me", site, mapOf(Stage.PRAYER to listOf(6, 30, 60, 90, 104, 124, 144, 156), Stage.ANSWER to listOf(4, 12, 20)), fast = true, until = Stage.FAREWELL) { stage, age ->
                        if (stage == Stage.PRAYER && age == 92) me { it.connection.teleport(it.x, it.y, it.z, 50f, -5f) }
                    }
                    context.waitTicks(40)
                    site.clear()
                }
                // Broken off, it fades too.
                me { it.connection.teleport(home.x, home.y, home.z, 0f, 12f) }
                val site = Site(0, 1, RiteDomain.SUN)
                site.build("diamond")
                lead("prayer-torn", "me", site, emptyMap(), fast = true) { stage, age -> if (stage == Stage.PRAYER && age == 50) me { it.hurtServer(it.level(), it.level().damageSources().generic(), 1f) } }
                series("prayer-torn", 1, 5, 9)
                context.waitTicks(30)
                site.clear()
            }
            // The flames themselves, close: one to a candle, vanilla's own, in its colour and as large as the rite wants.
            scene("flames") {
                context.runOnClient<Throwable> { it.options.fov().set(40) }
                for (domain in listOf(RiteDomain.NIGHT, RiteDomain.SUN, RiteDomain.STORM, RiteDomain.KNOWLEDGE, RiteDomain.MYSTERY).filter { d -> part.none { it.startsWith("flames-") } || "flames-${d.id}" in part }) {
                    me { it.connection.teleport(home.x, home.y, home.z, 0f, 20f) }
                    val site = Site(0, 1, domain)
                    site.build("diamond")
                    val all = domain == RiteDomain.STORM
                    // A novice lights a wick slowly enough to see it catch.
                    if (all) me { Ascension.bestow(it, ModPathways.byName("WhiteTower")!!, Sequence(9)) }
                    val frames = if (all) mapOf(Stage.CANDLES to listOf(2, 5, 8, 10, 11, 12, 13, 14, 15, 16, 18), Stage.PRAYER to listOf(2, 14, 30), Stage.ANSWER to listOf(30), Stage.FAREWELL to listOf(3, 5, 9)) else mapOf(Stage.PRAYER to listOf(20))
                    lead("flames-${domain.id}", "me", site, frames, fast = true, until = if (all) null else Stage.ANSWER)
                    me { Ascension.bestow(it, ModPathways.byName("WhiteTower")!!, Sequence(7)) }
                    context.waitTicks(28)
                    if (all) shot("flames-after")
                    site.clear()
                }
                context.runOnClient<Throwable> { it.options.fov().set(70) }
            }
            // Why an altar stays silent, over the altar itself: too early, something lacking, and asked twice in a row.
            scene("refused") {
                me { it.connection.teleport(home.x, home.y, home.z, 0f, 12f) }
                val site = Site(0, 1, RiteDomain.NIGHT)
                fun ask(name: String, sequence: Int, vararg laid: String) {
                    site.build(*laid)
                    me { Ascension.bestow(it, ModPathways.byName("WhiteTower")!!, Sequence(sequence)); it.ready() }
                    context.waitTicks(4)
                    me { println("RITE CAST ${AbilityRequests.cast(it, RITE)}") }
                }
                ask("early", 9, "bone"); series("refused-early", 3, 8, 40, 66, 76)
                ask("lacking", 7, "glass"); series("refused-lacking", 20)
                me { AbilityRequests.cast(it, RITE) }; series("refused-twice", 12)
                me { Ascension.bestow(it, ModPathways.byName("WhiteTower")!!, Sequence(7)) }
                context.waitTicks(90)
                site.clear()
            }
            scene("torn") {
                watch()
                val site = Site(11, -1, RiteDomain.SUN)
                site.build("diamond")
                lead("torn", MATE, site, emptyMap(), fast = true) { stage, age -> if (stage == Stage.PRAYER && age == 30) mate { it.hurtServer(it.level(), it.level().damageSources().generic(), 1f) } }
                series("torn", 2, 6, 11, 17)
                site.clear()
            }
            scene("haunted") {
                watch()
                val site = Site(11, -1, RiteDomain.MYSTERY)
                site.build("diamond")
                lead("haunted", MATE, site, emptyMap(), until = Stage.FAREWELL, fast = true)
                mate { it.snapTo(home.x + 9, home.y, home.z + 14) }
                context.waitTicks(60)
                me { it.connection.teleport(home.x - 1.5, home.y, home.z + 5.0, -26f, 14f) }
                context.waitTicks(6)
                shot("haunted")
                mate { it.snapTo(home.x, home.y, home.z + 11, 180f, 0f) }
                site.clear()
            }
            // One's own rites, from within, looking at the altar.
            fun stand() { me { it.connection.teleport(home.x, home.y, home.z + 6, 0f, 10f) }; context.waitTicks(5) }
            scene("self") {
                mate { it.snapTo(home.x + 12, home.y, home.z - 12) }
                stand()
                val site = Site(6, 1, null, 1)
                site.build("iron_ingot")
                server.runCommand("summon minecraft:item ${home.x + 0.5} ${home.y} ${home.z + 9} {PickupDelay:32767,Age:-32768,Item:{id:\"minecraft:diamond_pickaxe\",count:1,components:{\"minecraft:damage\":1200}}}")
                context.waitTicks(4)
                lead("self", "me", site, mapOf(Stage.WALL to listOf(6, 24, 44), Stage.CANDLES to listOf(3), Stage.PRAYER to listOf(4, 14, 26, 32), Stage.ANSWER to listOf(6, 14, 30), Stage.FAREWELL to listOf(4)))
                series("self-fall", 4, 12)
                site.clear()
            }
            scene("medium") {
                mate { it.snapTo(home.x + 1.0, home.y, home.z + 13.0, 160f, 0f); it.setItemInHand(InteractionHand.MAIN_HAND, ItemStack(Items.DIAMOND_AXE)) }
                stand()
                here("run summon minecraft:villager ${home.x} ${home.y} ${home.z + 9} {Silent:1b}")
                // It turns and sees who comes, and is struck down.
                repeat(60) { n ->
                    server.runOnServer<Throwable> { s ->
                        val killer = s.playerList.getPlayerByName(MATE)!!
                        val victim = s.overworld().getEntitiesOfClass(net.minecraft.world.entity.npc.villager.Villager::class.java, net.minecraft.world.phys.AABB.ofSize(home, 40.0, 10.0, 40.0)).firstOrNull() ?: return@runOnServer
                        victim.lookAt(EntityAnchorArgument.Anchor.EYES, killer.eyePosition)
                        victim.yHeadRot = victim.yRot
                        killer.lookAt(EntityAnchorArgument.Anchor.EYES, victim.eyePosition)
                        if (n in 20..45) killer.snapTo(killer.x, killer.y, home.z + 13 - (n - 20) * 0.1, killer.yRot, killer.xRot)
                        if (n == 50 || n == 58) killer.swing(InteractionHand.MAIN_HAND)
                        if (n == 59) victim.hurtServer(s.overworld(), s.overworld().damageSources().playerAttack(killer), 100f)
                    }
                    context.waitTicks(1)
                }
                context.waitTicks(20)
                mate { it.snapTo(home.x + 12, home.y, home.z - 12) }
                val site = Site(6, 1, RiteDomain.NIGHT)
                site.build("bone")
                lead("medium", "me", site, mapOf(Stage.CANDLES to listOf(6, 12, 20), Stage.PRAYER to listOf(12, 26, 40, 46), Stage.ANSWER to listOf(6, 14, 22, 40, 60, 80, 96, 108, 116, 124, 136, 150, 160), Stage.FAREWELL to listOf(6)), fast = true)
                context.waitTicks(28)
                site.clear()
            }
            scene("mirror") {
                mate { it.snapTo(home.x + 2.0, home.y, home.z + 12.0, 160f, 0f); it.setItemInHand(InteractionHand.MAIN_HAND, ItemStack(Items.DIAMOND_AXE)) }
                stand()
                here("run summon minecraft:villager ${home.x + 2} ${home.y} ${home.z + 9} {Silent:1b,NoAI:1b,Tags:[\"passer\"]}")
                context.waitTicks(30)
                server.runCommand("tp @e[tag=passer] ~ -200 ~")
                val site = Site(6, 1, RiteDomain.KNOWLEDGE)
                site.build("glass", "amethyst_shard")
                lead("mirror", "me", site, mapOf(Stage.PRAYER to listOf(20), Stage.ANSWER to listOf(5, 10, 15, 24, 34, 46, 56, 68, 84, 92)), fast = true)
                context.waitTicks(28)
                site.clear()
            }
            scene("wall") {
                mate { it.snapTo(home.x + 12, home.y, home.z - 12) }
                stand()
                val site = Site(6, 1, null, 1)
                site.build("lapis_lazuli")
                lead("wall", "me", site, emptyMap(), fast = true)
                here("run summon minecraft:husk ${home.x + 1} ${home.y} ${home.z + 16} {Silent:1b}")
                context.waitTicks(60)
                shot("wall-within")
                me { it.connection.teleport(home.x - 6, home.y, home.z - 1.5, -32f, 0f) }
                context.waitTicks(10)
                shot("wall-without")
                server.runCommand("tp @e[type=husk] ~ -200 ~")
                site.clear()
            }
            scene("guest") {
                me { it.connection.teleport(home.x, home.y, home.z + 6, 0f, 4f) }
                context.waitTicks(5)
                fun guest(there: Boolean, age: Int) = server.runOnServer<Throwable> { s ->
                    val to = s.playerList.players.first { it.gameProfile.name != MATE }
                    val mate = s.playerList.getPlayerByName(MATE)!!
                    ModChannels.RITE.sendTo(listOf(to), RitePayload.Guest(
                        9001, Vec3(home.x, home.y, home.z + 9.5), ResolvableProfile.createResolved(mate.gameProfile), listOf(ItemStack(Items.IRON_SWORD), ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY, ItemStack(Items.IRON_CHESTPLATE)),
                        180f, 180f + 25f * kotlin.math.sin(age * 0.1f), 5f, age in 44..60, there,
                    ))
                }
                for (n in 0..70 step 2) { guest(true, n); context.waitTicks(2); if (n in listOf(4, 10, 18, 30, 50)) shot("guest-%03d".format(n)) }
                guest(false, 72); series("guest-leaves", 8, 14)
            }
            scene("charm") {
                context.runOnClient<Throwable> { it.gui.hud.toggle() }
                me { it.connection.teleport(home.x, home.y, home.z + 3.5, 0f, 2f) }
                here("run summon minecraft:husk ${home.x} ${home.y} ${home.z + 9} {NoAI:1b,Silent:1b,Rotation:[180f,0f]}")
                context.waitTicks(20)
                for (domain in RiteDomain.entries) {
                    me { it.setItemInHand(InteractionHand.MAIN_HAND, Charms.of(domain, 2)); it.cooldowns.removeCooldown(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(it.mainHandItem.item)) }
                    context.waitTicks(8)
                    shot("charm-${domain.id}-hand")
                    me { it.mainHandItem.use(it.level(), it, InteractionHand.MAIN_HAND) }
                    series("charm-${domain.id}", 4, 8, 12, 16, 22, 30)
                    context.waitTicks(if (domain == RiteDomain.SUN) 60 else 30)
                    if (domain == RiteDomain.SUN || domain == RiteDomain.STORM) { server.runCommand("kill @e[type=husk]"); here("run summon minecraft:husk ${home.x} ${home.y} ${home.z + 9} {NoAI:1b,Silent:1b,Rotation:[180f,0f]}") }
                }
                server.runCommand("kill @e[type=husk]")
                context.runOnClient<Throwable> { it.gui.hud.toggle() }
            }
            scene("book") {
                me { Ascension.bestow(it, ModPathways.byName("WhiteTower")!!, Sequence(6)) }
                context.runOnClient<Throwable> { if (it.gui.hud.isHidden) it.gui.hud.toggle() }
                for (power in listOf("whitetower_ritual_magic", "whitetower_analysis")) {
                    me { it.level().server.commands.performPrefixedCommand(it.createCommandSourceStack(), "mysteries select $power") }
                    context.waitTicks(6)
                    context.runOnClient<Throwable> { it.gui.setScreen(AbilityBookScreen()) }
                    context.waitTicks(15)
                    // The whole of the description, a page at a time.
                    for (page in 0..5) {
                        shot("book-$power-$page")
                        context.runOnClient<Throwable> { mc -> repeat(9) { mc.gui.screen()!!.let { s -> s.mouseScrolled(s.width * 0.75, s.height * 0.7, 0.0, -1.0) } } }
                        context.waitTicks(2)
                    }
                    context.runOnClient<Throwable> { it.gui.setScreen(null) }
                    context.waitTicks(4)
                }
                context.input.holdKey(org.lwjgl.glfw.GLFW.GLFW_KEY_R)
                context.waitTicks(12)
                for (n in 0..7) { shot("book-wheel-$n"); context.input.pressKey(org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT); context.waitTicks(8) }
                context.input.releaseKey(org.lwjgl.glfw.GLFW.GLFW_KEY_R)
                context.waitTicks(4)
            }
        }
    }

    private companion object {
        const val MATE = "Celebrant"
        val RITE: AbilityIdentity = AbilityIdentity.of("whitetower_ritual_magic")
    }
}
