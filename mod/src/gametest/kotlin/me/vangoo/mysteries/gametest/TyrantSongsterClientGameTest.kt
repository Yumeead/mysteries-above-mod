package me.vangoo.mysteries.gametest

import com.mojang.datafixers.util.Pair
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.client.render.Deluges
import me.vangoo.mysteries.client.render.Rages
import me.vangoo.mysteries.client.render.Songs
import me.vangoo.mysteries.client.render.Thunders
import me.vangoo.mysteries.client.render.Whirls
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.TyrantShape
import me.vangoo.mysteries.pathways.tyrant.Charge
import me.vangoo.mysteries.pathways.tyrant.Song
import me.vangoo.mysteries.pathways.tyrant.Thunder
import me.vangoo.mysteries.pathways.tyrant.abilities.LightningStrike
import me.vangoo.mysteries.pathways.tyrant.abilities.WaterControl
import me.vangoo.mysteries.pathways.tyrant.abilities.WindControl
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.projectile.arrow.Arrow
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.phys.Vec3

/** The Ocean Songster (Tyrant, Seq. 5): each class a part of it, so that one can be filmed without the rest. */
class TyrantSongBoltClientGameTest : SongScenes({ bolt() })
class TyrantSongArrowClientGameTest : SongScenes({ arrow() })
class TyrantSongHandClientGameTest : SongScenes({ hands() })
class TyrantSongVoiceClientGameTest : SongScenes({ voice() })
class TyrantSongSurfClientGameTest : SongScenes({ surf() })
class TyrantSongVictimClientGameTest : SongScenes({ victim() })
class TyrantSongDelugeClientGameTest : SongScenes({ deluge() })
class TyrantSongBondsClientGameTest : SongScenes({ bonds() })

abstract class SongScenes(scenes: SongStage.() -> Unit) : TyrantScenes<SongStage>({ context, world -> SongStage(context, world) }, scenes)

@Suppress("UnstableApiUsage")
class SongStage(context: ClientGameTestContext, world: TestSingleplayerContext) : SeafarerStage(context, world, "song", 5) {

    override fun clean() {
        super.clean()
        context.runOnClient<Throwable> { Thunders.clear(); Songs.clear(); Deluges.clear(); Whirls.clear(); Rages.clear() }
    }

    private fun each(name: String, ages: List<Int>, set: () -> Unit, act: () -> Unit) {
        for (age in ages) {
            set()
            context.waitTicks(4)
            act()
            context.waitTicks(age)
            shot("$name-%03d".format(age))
            at { srv -> srv.playerList.players.forEach { AbilityServices.scheduling.stopAll(it.uuid) } }
            // Lightning once called falls whatever comes: it is let fall before the next picture.
            context.waitTicks(16)
            clean()
        }
    }

    private fun away() = at { it.other().snapTo(0.5, y + 0.0, -60.0) }
    /** The second player has no real connection, and does not tell of what it holds by itself. */
    private fun hold(own: Boolean, item: ItemStack) = at {
        val who = if (own) it.me() else it.other()
        who.setItemInHand(InteractionHand.MAIN_HAND, item)
        if (!own) it.playerList.broadcastAll(ClientboundSetEquipmentPacket(who.id, listOf(Pair.of(EquipmentSlot.MAINHAND, item))))
    }

    private fun crowd() {
        mobs("husk" to Vec3(8.5, 0.0, 0.5), "cow" to Vec3(11.5, 0.0, 2.5), "villager" to Vec3(9.5, 0.0, 4.0), "pig" to Vec3(12.5, 0.0, -1.0), "sheep" to Vec3(6.5, 0.0, 6.0))
        at { srv -> srv.overworld().getEntities(null, all()) { it is net.minecraft.world.entity.Mob }.forEach { me.vangoo.mysteries.pathways.tyrant.Soaked.soak(it as net.minecraft.world.entity.LivingEntity) } }
    }

    fun bolt() {
        val set = { other(0.5, 0.0, 0.5, -90f, 5f); crowd() }
        look(5.0, 4.5, 15.5, -166f, 2f)
        each("bolt", listOf(4, 8, 11, 13, 15, 16, 18, 20, 23, 28, 40, 66), set) { at { cast(it.other(), BOLT, LightningStrike.STRIKE) } }
        look(5.5, 1.2, 5.0, -130f, 4f)
        each("bolt-near", listOf(9, 12, 15, 17, 19, 25), set) { at { cast(it.other(), BOLT, LightningStrike.STRIKE) } }
        look(3.4, 0.4, 2.2, 125f, -2f)
        each("caster", listOf(5, 10), set) { at { cast(it.other(), BOLT, LightningStrike.STRIKE) } }
        run("time set 18000")
        look(5.0, 4.5, 15.5, -166f, 2f)
        each("bolt-night", listOf(12, 15, 18), set) { at { cast(it.other(), BOLT, LightningStrike.STRIKE) } }
        run("time set 4000")
        mine()
        away()
        each("own-bolt", listOf(5, 10, 13, 15, 17, 22), { crowd(); look(0.5, 0.0, 0.5, -90f, 5f) }) { at { cast(it.me(), BOLT, LightningStrike.STRIKE) } }
        // Struck oneself.
        each("struck", listOf(8, 13, 15, 18), { mobs(); other(8.5, 0.0, 0.5, 90f); look(0.5, 0.0, 0.5, -90f, 0f) }) { at { srv -> srv.me().let { it.health = it.maxHealth }; cast(srv.other(), BOLT, LightningStrike.STRIKE) } }
    }

    private fun shoot(own: Boolean) = at { srv ->
        val by = if (own) srv.me() else srv.other()
        val way = Vec3.directionFromRotation(by.xRot, by.yRot)
        srv.overworld().addFreshEntity(Arrow(srv.overworld(), by, ItemStack(Items.ARROW), ItemStack(Items.BOW)).also { it.setPos(by.eyePosition.add(0.0, -0.1, 0.0).add(way.scale(0.5))); it.deltaMovement = way.scale(3.0) })
    }

    fun arrow() {
        val line = { mobs("husk" to Vec3(8.5, 0.0, 0.5), "cow" to Vec3(13.5, 0.0, 0.7), "villager" to Vec3(18.5, 0.0, 0.3), "pig" to Vec3(23.0, 0.0, 0.5)) }
        // Kept in a hand, in a blade, in a bow that is drawn.
        look(3.3, 0.3, 1.9, 120f, 2f)
        for ((name, item) in listOf("fist" to ItemStack.EMPTY, "sword" to ItemStack(Items.IRON_SWORD))) {
            other(0.5, 0.0, 0.5, -60f); mobs(); hold(false, item)
            at { cast(it.other(), BOLT, LightningStrike.INFUSE) }
            context.waitTicks(14)
            shot("infused-$name")
            context.waitTicks(3)
            clean()
        }
        look(6.5, 2.0, 9.0, 150f, -8f)
        other(0.5, 0.0, 0.5, -60f); hold(false, ItemStack(Items.BOW))
        at { cast(it.other(), BOLT, LightningStrike.INFUSE); it.other().startUsingItem(InteractionHand.MAIN_HAND) }
        context.waitTicks(24)
        shot("drawn")
        clean()
        look(12.0, 3.2, 17.0, 180f, 8f)
        each("arrow", listOf(1, 2, 3, 4, 5, 6, 8, 11, 15), { other(0.5, 0.0, 0.5, -90f, 1f); line(); hold(false, ItemStack(Items.BOW)); at { cast(it.other(), BOLT, LightningStrike.INFUSE) } }) { shoot(false) }
        mine()
        away()
        hold(true, ItemStack(Items.BOW))
        each("own-arrow", listOf(1, 3, 4, 5, 7, 10), { line(); look(0.5, 0.0, 0.5, -90f, 1f); at { cast(it.me(), BOLT, LightningStrike.INFUSE) }; context.waitTicks(10) }) { shoot(true) }
    }

    /** What is kept in one's own hand. */
    fun hands() {
        mine()
        look(0.5, 0.0, 0.5, -90f, 1f)
        for ((name, item) in listOf("sword" to ItemStack(Items.IRON_SWORD), "fist" to ItemStack.EMPTY, "trident" to ItemStack(Items.TRIDENT))) {
            hold(true, item)
            context.waitTicks(10)
            at { cast(it.me(), BOLT, LightningStrike.INFUSE) }
            context.waitTicks(12)
            println("SEAFARER: $name ${server.computeOnServer<Any?, Throwable> { srv -> Charge.of(srv.me()) }} ${context.computeOnClient<Any?, Throwable> { Charge.of(it.player!!) }}")
            for (k in 0..3) { context.waitTicks(1); shot("own-hand-$name-$k") }
            clean()
        }
        hold(true, ItemStack.EMPTY)
    }

    fun voice() {
        run("fill 5 ${y - 3} -5 12 ${y - 1} -1 water")
        val set = { other(0.5, 0.0, 0.5, -90f); mobs("villager" to Vec3(5.5, 0.0, 2.5), "pig" to Vec3(3.0, 0.0, 5.0)) }
        for ((voice, ages) in listOf("charm" to listOf(11, 15, 20, 26, 52, 110), "discord" to listOf(12, 16, 22, 55), "thunder" to listOf(6, 12, 19, 22, 24, 27, 32), "sea" to listOf(14, 24, 40, 62, 130))) {
            look(6.5, 3.0, 10.0, 155f, 17f)
            each(voice, ages, set) { at { cast(it.other(), SONG, voice) } }
        }
        look(3.4, 0.3, 1.9, 122f, 2f)
        for (voice in listOf("charm", "discord", "thunder", "sea")) each("singer-$voice", listOf(14, 22), set) { at { cast(it.other(), SONG, voice) } }
        mine()
        away()
        for (voice in listOf("charm", "thunder")) each("own-$voice", listOf(13, 18, 23, 28), { mobs("villager" to Vec3(6.5, 0.0, 1.5)); look(0.5, 0.0, 0.5, -90f, 8f) }) { at { cast(it.me(), SONG, voice) } }
    }

    /** What the singer does to those who come on, wave after wave, and what it is to come on oneself. */
    fun surf() {
        other(0.5, 0.0, 0.5, -90f)
        mobs("husk" to Vec3(4.5, 0.0, 0.5), "pig" to Vec3(2.5, 0.0, 3.0))
        look(4.0, 2.0, 8.5, 172f, 14f)
        at { cast(it.other(), SONG, "charm") }
        context.waitTicks(16)
        for (k in 0..15) { context.waitTicks(1); shot("surf-%02d".format(k)) }
        at { srv -> srv.playerList.players.forEach { AbilityServices.scheduling.stopAll(it.uuid) } }
        context.waitTicks(16)
        clean()
        mine()
        other(4.5, 0.0, 0.5, 90f)
        mobs()
        look(0.5, 0.0, 0.5, -90f, 8f)
        at { cast(it.other(), SONG, "charm") }
        context.waitTicks(16)
        val from = context.computeOnClient<Double, Throwable> { it.player!!.x }
        for (k in 0..15) { context.waitTicks(1); shot("surf-own-%02d".format(k)) }
        val to = context.computeOnClient<Double, Throwable> { it.player!!.x }
        check(to < 0.0 && to < from + 0.1) { "гравця не відкинуло: 0.5, $from, $to" }
    }

    /** The song through the eyes of whoever it is sung to. */
    fun victim() {
        val set = { other(11.5, 0.0, 0.5, 90f); mobs("villager" to Vec3(7.5, 0.0, 4.5), "husk" to Vec3(6.5, 0.0, -3.5), "cow" to Vec3(9.5, 0.0, -5.0)) }
        mine()
        run("mysteries become Door 5 @a[name=!$SAILOR]")
        for (voice in listOf("charm", "discord")) {
            set()
            // They look aside when it begins.
            look(0.5, 0.0, 0.5, -150f, 6f)
            at { srv -> full(srv.me()); full(srv.other()); cast(srv.other(), SONG, voice) }
            for (age in listOf(8, 14, 20, 32, 55, 75, 100, 112, 125, 140, 152)) {
                // Taking a picture takes ticks of its own.
                val now = Math.toIntExact(server.computeOnServer<Long, Throwable> { AbilityServices.scheduling.live.firstOrNull { one -> one.ability == SONG }?.let { one -> AbilityServices.scheduling.tick - one.since } ?: 999L })
                if (now == 999) break
                if (age > now) context.waitTicks(age - now)
                shot("victim-$voice-%03d".format(age))
            }
            at { srv -> srv.playerList.players.forEach { AbilityServices.scheduling.stopAll(it.uuid) } }
            context.waitTicks(30)
            clean()
        }
        // Who heard it stands where the feet have brought them.
        val at = context.computeOnClient<Double, Throwable> { it.player!!.x }
        check(at > -30) { "світ загублено: $at" }
    }

    private fun full(who: net.minecraft.server.level.ServerPlayer) = AbilityServices.beyonders.of(who.uuid)?.let { it.setSpirituality(Spirituality.full(it.maxSpirituality)) }

    fun deluge() {
        run("fill 10 ${y + 4} -4 13 ${y + 4} -1 oak_planks")
        val set = { other(0.5, 0.0, 0.5, -90f, 7f); mobs("husk" to Vec3(8.5, 0.0, 1.5), "sheep" to Vec3(11.5, 0.0, -2.5)) }
        look(9.5, 4.0, 18.0, 180f, 2f)
        each("deluge", listOf(8, 16, 26, 33, 36, 38, 40, 43, 47, 52, 90, 204), set) { at { cast(it.other(), WATER, WaterControl.DELUGE) } }
        look(9.0, 0.3, 8.0, 178f, -4f)
        each("deluge-near", listOf(30, 39, 43, 48, 100), set) { at { cast(it.other(), WATER, WaterControl.DELUGE) } }
        run("fill 10 ${y + 4} -4 13 ${y + 4} -1 air")
        mine()
        away()
        each("own-deluge", listOf(20, 34, 60), { mobs("husk" to Vec3(10.5, 0.0, 0.5)); look(0.5, 0.0, 0.5, -90f, 5f) }) { at { cast(it.me(), WATER, WaterControl.DELUGE) } }
        // Under it.
        each("under-deluge", listOf(25, 50, 90), { mobs(); other(-9.5, 0.0, 0.5, -90f, 9f); look(0.5, 0.0, 0.5, -90f, -20f) }) { at { srv -> srv.me().let { it.health = it.maxHealth }; cast(srv.other(), WATER, WaterControl.DELUGE) } }
        // What a wave leaves behind it.
        at { it.other().snapTo(0.5, y + 0.0, -60.0) }
        run("gamemode spectator @a[name=!$SAILOR]")
        hud(false)
        look(6.5, 3.4, 12.0, 180f, 20f)
        each("slick", listOf(40, 60, 63, 66, 100), { other(0.5, 0.0, 0.5, -90f); mobs() }) { at { cast(it.other(), WATER, WaterControl.WAVE) } }
    }

    fun bonds() {
        val set = { other(0.5, 0.0, 0.5, -90f); mobs("husk" to Vec3(6.5, 0.0, 0.5)); for ((i, item) in listOf("apple", "iron_sword", "bread", "bone").withIndex()) run("summon item ${5.4 + i * 0.6} ${y + 0.1} 1.5 {Item:{id:\"minecraft:$item\",count:1},PickupDelay:300}") }
        look(9.0, 1.1, 4.5, 136f, 6f)
        each("whirl", listOf(3, 7, 12, 25, 26, 27, 60, 84, 88), set) { at { cast(it.other(), WIND, WindControl.BIND) } }
        // The heart strikes.
        look(4.5, 1.2, 4.5, 137f, 10f)
        each("heart", listOf(2, 5, 8, 12), { other(0.5, 0.0, 0.5, -60f); mobs() }) { at { srv -> srv.other().let { ModChannels.WORLD_EFFECT.sendTo(srv.playerList.players, TyrantShape.Heart(it.id)) } } }
        mine()
        each("own-whirl", listOf(6, 20, 50), { other(8.5, 0.0, 0.5, 90f); look(0.5, 0.0, 0.5, -90f, 4f) }) { at { cast(it.other(), WIND, WindControl.BIND) } }
        // Words of somebody far off.
        val say = { text: String -> at { srv -> srv.me().let { me -> val spot = me.position().add(3.4, 0.0, 0.0); Thunder.herald(me, spot, TyrantShape.Herald(spot, text, SAILOR)) } } }
        each("herald", listOf(4, 9, 12, 18, 30, 70, 126, 134), { mobs(); away(); look(0.5, 0.0, 0.5, -90f, 0f) }) { say("Шторм іде з півночі. Чекаю на старому маяку, не бери нікого з собою") }
        run("time set 18000")
        each("herald-night", listOf(16, 50), { look(0.5, 0.0, 0.5, -90f, 0f) }) { say("") }
        run("time set 4000")
    }

    private companion object {
        val BOLT = AbilityIdentity.of("tyrant_lightning_strike")
        val SONG = Song.SINGING
        val WIND = AbilityIdentity.of("tyrant_wind_control")
        val WATER = AbilityIdentity.of("tyrant_water_control")
    }
}
