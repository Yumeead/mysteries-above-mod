package me.vangoo.mysteries.gametest

import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.client.render.SoulLight
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.common.soul.Auras
import me.vangoo.mysteries.pathways.common.soul.Contemplation
import me.vangoo.mysteries.pathways.common.soul.Soul
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext
import net.minecraft.client.CameraType
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Pose
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3

/** The soul seen: auras, three pathways' sights of them, contemplation from without and within, a soul struck. */
class SoulAuraClientGameTest : SoulScenes({ auras() })
class SoulSightClientGameTest : SoulScenes({ sights() })
class SoulSittingClientGameTest : SoulScenes({ sitting() })
class SoulKnockClientGameTest : SoulScenes({ knocked() })

abstract class SoulScenes(scenes: SoulStage.() -> Unit) : TyrantScenes<SoulStage>({ context, world -> SoulStage(context, world) }, scenes)

@Suppress("UnstableApiUsage")
class SoulStage(context: ClientGameTestContext, world: TestSingleplayerContext) : SeafarerStage(context, world, "soul", 7) {

    private fun bodies(srv: net.minecraft.server.MinecraftServer): List<LivingEntity> =
        srv.overworld().getEntitiesOfClass(LivingEntity::class.java, AABB(Vec3(0.0, y + 0.0, 0.0), Vec3(0.0, y + 0.0, 0.0)).inflate(30.0)) { it !== srv.me() }

    /** The auras of all that is there, as eyes of [sequence] see them, for as long as [ticks]. */
    private fun shine(ticks: Int, sequence: Int = 5, own: Boolean = true, through: Boolean = false) = repeat(ticks / 10) {
        at { srv -> Auras.show(srv.me(), bodies(srv), Auras.Sight(sequence, own)) { through } }
        context.waitTicks(10)
    }

    /** The same as [mobs], and they do not stir. */
    private fun still(vararg what: Pair<String, Vec3>, yaw: Int = 0) {
        mobs(*what, yaw = yaw)
        context.waitTicks(3)
        at { srv -> bodies(srv).forEach { (it as? net.minecraft.world.entity.Mob)?.isNoAi = true } }
    }

    private fun effect(kind: String, which: Int) = run("effect give @e[type=villager,sort=nearest,limit=1,x=$which.5,y=$y,z=0.5,distance=..0.8] $kind 60 0 true")

    fun auras() {
        // Hale, wounded, dying, poisoned, fallen, hungry, sick in the head.
        val row = (0..6).map { "villager" to Vec3(it * 2 + 0.5, 0.0, 0.5) }.toTypedArray()
        fun set() {
            still(*row)
            context.waitTicks(4)
            at { srv ->
                val all = bodies(srv).filter { it !is ServerPlayer }.sortedBy { it.x }
                all[1].health = all[1].maxHealth * 0.5f
                all[2].health = all[2].maxHealth * 0.15f
            }
            effect("poison", 6)
            effect("slowness", 8)
            effect("hunger", 10)
            effect("nausea", 12)
        }
        for ((time, name) in listOf(4000 to "day", 18000 to "night")) {
            run("time set $time")
            look(3.5, 0.3, 5.6, 180f, 4f)
            set()
            shine(40)
            shot("row-a-$name")
            look(9.5, 0.3, 5.6, 180f, 4f)
            shine(20)
            shot("row-b-$name")
        }
        // How it comes on, one body, and how it goes.
        look(0.5, 0.3, 4.0, 180f, 6f)
        context.waitTicks(40)
        at { srv -> Auras.show(srv.me(), bodies(srv), Auras.Sight(5, true)) }
        for (i in 0..4) { context.waitTicks(1); shot("on-$i") }
        context.waitTicks(22)
        for (i in 0..2) { context.waitTicks(1); shot("off-$i") }
        // Everything that walks, and what is dead, and a thing of the sea.
        run("time set 4000")
        still("cow" to Vec3(0.5, 0.0, 0.5), "sheep" to Vec3(2.7, 0.0, 0.5), "creeper" to Vec3(4.6, 0.0, 0.5), "spider" to Vec3(6.6, 0.0, 0.5), "husk" to Vec3(8.6, 0.0, 0.5), "iron_golem" to Vec3(11.0, 0.0, 0.5), "allay" to Vec3(13.0, 0.4, 0.5), yaw = 40)
        look(6.5, 1.0, 8.0, 180f, 8f)
        shine(40)
        shot("kinds")
        run("effect give @e[type=cow] slowness 60 0 true")
        run("effect give @e[type=cow] nausea 60 0 true")
        look(0.5, 0.3, 4.5, 180f, 8f)
        shine(40)
        shot("cow")
        mobs()
    }

    private fun beyonder(name: String, pathway: String, sequence: Int, x: Double, z: Double): Unit = at { srv ->
        val who = srv.playerList.players.find { it.gameProfile.name == name } ?: second(srv, name)
        Ascension.bestow(who, ModPathways.byName(pathway)!!, Sequence(sequence))
        AbilityServices.beyonders.of(who.uuid)!!.let { it.setSpirituality(me.vangoo.domain.valueobjects.Spirituality.full(it.maxSpirituality)) }
        who.snapTo(x, y + 0.0, z, 0f, 0f)
        turn(who, 0f, 0f)
        who.setOnGround(true)
        who.health = who.maxHealth
    }

    fun sights() {
        run("fill -2 $y -3 2 ${y + 3} -3 stone_bricks")
        mine()
        hud(false)
        beyonder("spectator", "Visionary", 7, 3.5, 0.5)
        beyonder("reader", "WhiteTower", 7, 5.5, 0.5)
        beyonder("seafarer", "Tyrant", 7, 7.5, 0.5)
        beyonder("walled", "Visionary", 7, -0.1, -7.0)
        fun crowd() {
            still("villager" to Vec3(-3.0, 0.0, 0.5), "husk" to Vec3(-1.0, 0.0, -5.5), "villager" to Vec3(1.0, 0.0, -5.5), "skeleton_horse" to Vec3(-5.0, 0.0, 0.5), yaw = 0)
            context.waitTicks(10)
        }
        for (time in listOf(4000, 18000)) {
            run("time set $time")
            for ((pathway, power) in listOf("Fool" to "fool_spirit_vision", "Death" to "death_spirit_vision")) {
                run("mysteries become $pathway 5 @a[name=!spectator,name=!reader,name=!seafarer,name=!walled]")
                context.waitTicks(5)
                look(2.5, 0.0, 7.5, 180f, 4f)
                crowd()
                at { cast(it.me(), me.vangoo.domain.valueobjects.AbilityIdentity.of(power)) }
                context.waitTicks(45)
                shot("${pathway.lowercase()}-$time")
                look(6.5, 0.0, 4.5, 180f, 4f)
                context.waitTicks(20)
                shot("${pathway.lowercase()}-near-$time")
                at { cast(it.me(), me.vangoo.domain.valueobjects.AbilityIdentity.of(power)) }
                context.waitTicks(20)
            }
            // Contemplation, with the Tyrant's own eyes: nobody's core but a much lower one's, and no walls.
            run("mysteries become Tyrant 5 @a[name=!spectator,name=!reader,name=!seafarer,name=!walled]")
            look(2.5, 0.0, 7.5, 180f, 4f)
            crowd()
            context.input.holdKey { it.keyShift }
            context.waitTicks(Contemplation.SIGHT_TICKS + 40)
            shot("tyrant-$time")
            context.input.releaseKey { it.keyShift }
            context.waitTicks(20)
            shot("tyrant-over-$time")
        }
        run("time set 4000")
    }

    fun sitting() {
        // Another's, seen from without: held by hand, for a made-up player does not tick.
        for ((time, name) in listOf(4000 to "day", 18000 to "night")) {
            run("time set $time")
            look(0.5, 0.2, 3.6, 180f, 8f)
            other(0.5, 0.0, 0.5, 15f, 12f)
            at { it.other().isShiftKeyDown = true; it.other().pose = Pose.CROUCHING }
            context.waitTicks(Contemplation.CALM_TICKS + 10)
            for (i in 0..2) { shot("sits-$name-calm-$i"); context.waitTicks(9) }
            context.waitTicks(Contemplation.SIGHT_TICKS)
            for (i in 0..3) { shot("sits-$name-open-$i"); context.waitTicks(9) }
            at { it.other().isShiftKeyDown = false; it.other().pose = Pose.STANDING }
            context.waitTicks(5)
        }
        run("time set 4000")
        // One's own: the world goes quiet and dims.
        mine()
        at { it.other().snapTo(0.5, y + 0.0, -40.0) }
        still("villager" to Vec3(0.5, 0.0, -4.0), "cow" to Vec3(3.0, 0.0, -5.0), yaw = 0)
        look(0.5, 0.0, 0.5, 180f, 4f)
        context.input.holdKey { it.keyShift }
        for (i in 0..5) { context.waitTicks(if (i == 0) 70 else 18); shot("own-%03d".format(70 + 18 * i)) }
        context.waitTicks(20)
        check(context.computeOnClient<Int, Throwable> { SoulLight.seen() } == 2) { "Споглядання нікого не показало" }
        context.runOnClient<Throwable> { it.options.cameraType = CameraType.THIRD_PERSON_FRONT }
        context.waitTicks(10)
        shot("own-front")
        context.input.releaseKey { it.keyShift }
        context.runOnClient<Throwable> { it.options.cameraType = CameraType.FIRST_PERSON }
        context.waitTicks(30)
    }

    fun knocked() {
        look(0.5, 0.3, 4.6, 180f, 6f)
        for (time in listOf(4000, 18000)) {
            run("time set $time")
            other(-0.7, 0.0, 0.5, 20f)
            still("villager" to Vec3(1.4, 0.0, 0.5), "cow" to Vec3(4.0, 0.0, 0.0), yaw = 0)
            context.waitTicks(6)
            for (age in listOf(1, 2, 4, 6, 9, 12, 14)) {
                at { srv -> bodies(srv).forEach { Soul.strike(it, Soul.Layer.SPIRIT, it.position().add(2.0, 0.0, 0.0)) } }
                context.waitTicks(age)
                shot("knock-$time-%02d".format(age))
                context.waitTicks(20)
            }
        }
        run("time set 4000")
        mine()
        for (age in listOf(3, 7, 12)) {
            at { Soul.strike(it.me(), Soul.Layer.SPIRIT, it.me().position().add(2.0, 0.0, 0.0)) }
            context.waitTicks(age)
            shot("knock-own-%02d".format(age))
            context.waitTicks(30)
        }
    }
}
