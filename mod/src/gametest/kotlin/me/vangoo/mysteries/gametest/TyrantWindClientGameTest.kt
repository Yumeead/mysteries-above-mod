package me.vangoo.mysteries.gametest

import me.vangoo.mysteries.creature.CreatureRegistries
import me.vangoo.mysteries.creature.Creatures
import me.vangoo.mysteries.creature.release
import me.vangoo.mysteries.modId
import net.minecraft.resources.ResourceKey
import net.minecraft.world.entity.monster.zombie.Husk
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.client.render.Curtains
import me.vangoo.mysteries.client.render.Gales
import me.vangoo.mysteries.client.render.Hearsay
import me.vangoo.mysteries.client.render.WindFeet
import me.vangoo.mysteries.client.render.WorldEffects
import me.vangoo.mysteries.pathways.tyrant.Blades
import me.vangoo.mysteries.pathways.tyrant.abilities.WaterControl
import me.vangoo.mysteries.pathways.tyrant.abilities.WindControl
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext
import net.minecraft.client.CameraType
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.InteractionHand
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.phys.Vec3

/** The Wind-Blessed (Tyrant, Seq. 6): each class a part of it, so that one can be filmed without the rest. */
class TyrantWindBladesClientGameTest : WindScenes({ blades() })
class TyrantWindSquallClientGameTest : WindScenes({ squall(); call() })
class TyrantWindCurtainClientGameTest : WindScenes({ curtain() })
class TyrantWindDentClientGameTest : WindScenes({ dents() })
class TyrantWindTurnsClientGameTest : WindScenes({ turns() })
class TyrantWindFeetClientGameTest : WindScenes({ feet() })
/** Only how the body bears itself in the air. */
class TyrantFlightClientGameTest : WindScenes({ flight() })
class TyrantFlightOwnClientGameTest : WindScenes({ ownFlight() })
class TyrantWindSightClientGameTest : WindScenes({ sight() })

abstract class WindScenes(scenes: WindStage.() -> Unit) : TyrantScenes<WindStage>({ context, world -> WindStage(context, world) }, scenes)

@Suppress("UnstableApiUsage")
class WindStage(context: ClientGameTestContext, world: TestSingleplayerContext) : SeafarerStage(context, world, "wind", 6) {

    override fun clean() {
        super.clean()
        context.runOnClient<Throwable> { Gales.clear(); WindFeet.clear(); Curtains.clear(); Hearsay.clear() }
    }

    private fun view(type: CameraType) = context.runOnClient<Throwable> { it.options.cameraType = type }
    private fun hold(item: ItemStack) = at { it.me().setItemInHand(InteractionHand.MAIN_HAND, item) }

    /** Every frame is a doing of its own, for the server does not wait while a frame is taken. */
    private fun each(name: String, ages: List<Int>, set: () -> Unit, act: () -> Unit) {
        for (age in ages) {
            set()
            context.waitTicks(4)
            act()
            context.waitTicks(age)
            shot("$name-%03d".format(age))
            at { srv -> srv.playerList.players.forEach { AbilityServices.scheduling.stopAll(it.uuid) } }
            context.waitTicks(2)
            clean()
        }
    }

    private fun meadow() {
        run("fill -6 $y -8 30 $y 8 short_grass")
        run("fill 9 $y -1 11 ${y + 2} 2 oak_leaves[persistent=true]")
    }

    fun blades() {
        meadow()
        val set = { other(0.5, 0.0, 0.5, -90f); mobs("husk" to Vec3(6.5, 0.0, 0.5)) }
        // On the arms.
        look(2.9, 0.1, 1.5, 113f, 6f)
        set()
        at { cast(it.other(), WIND, WindControl.BLADES) }
        context.waitTicks(10)
        for (k in 0..3) { context.waitTicks(1); shot("arms-$k") }
        clean()
        look(5.5, 1.6, 9.5, 172f, 14f)
        each("blade-side", listOf(3, 6, 9, 13, 20), set) { at { cast(it.other(), WIND, WindControl.BLADES); Blades.swing(it.other()) } }
        look(16.0, 0.5, 2.5, 98f, 2f)
        each("blade-front", listOf(5, 10), set) { at { cast(it.other(), WIND, WindControl.BLADES); Blades.swing(it.other()) } }
        // One's own.
        mine()
        at { it.other().snapTo(0.5, y + 0.0, -60.0) }
        look(0.5, 0.0, 0.5, -90f, 4f)
        at { cast(it.me(), WIND, WindControl.BLADES) }
        context.waitTicks(12)
        for (k in 0..3) { context.waitTicks(1); shot("own-hand-$k") }
        hold(ItemStack(Items.IRON_SWORD))
        context.waitTicks(12)
        for (k in 0..3) { context.waitTicks(1); shot("own-sword-$k") }
        hold(ItemStack.EMPTY)
        each("own-blade", listOf(1, 3, 5, 8, 13), { meadow(); look(0.5, 0.0, 0.5, -90f, 4f) }) { at { cast(it.me(), WIND, WindControl.BLADES); Blades.swing(it.me()) } }
    }

    fun squall() {
        meadow()
        run("fill -6 $y -1 30 $y 1 air")
        val set = { other(0.5, 0.0, 0.5, -60f); mobs("husk" to Vec3(3.5, 0.0, 0.5), "sheep" to Vec3(1.0, 0.0, 4.0)) }
        look(6.0, 2.6, 9.5, 150f, 18f)
        each("squall", listOf(3, 6, 9, 11, 13, 15, 18, 24, 34), set) { at { cast(it.other(), WIND, WindControl.SQUALL) } }
        mine()
        at { it.other().snapTo(0.5, y + 0.0, -60.0) }
        each("own-squall", listOf(4, 8, 11, 13, 16, 22), { mobs("husk" to Vec3(4.0, 0.0, 0.5)); look(0.5, 0.0, 0.5, -90f, 4f) }) { at { cast(it.me(), WIND, WindControl.SQUALL) } }
        hud(false)
        run("gamemode spectator @a[name=!$SAILOR]")
    }

    fun call() {
        fun things() { for ((i, item) in listOf("diamond", "iron_sword", "apple", "bread", "arrow").withIndex()) run("summon item ${4.0 + i * 0.7} ${y + 0.1} ${-1.5 + i * 1.1} {Item:{id:\"minecraft:$item\",count:1},PickupDelay:300}") }
        look(4.5, 1.8, 7.0, 160f, 16f)
        each("call", listOf(4, 8, 12, 16, 20, 24), { mobs(); other(0.5, 0.0, 0.5, -90f, -40f); things() }) { at { cast(it.other(), WIND, WindControl.CALL) } }
        mine()
        at { it.other().snapTo(0.5, y + 0.0, -60.0) }
        each("own-call", listOf(6, 12, 17, 21), { mobs(); look(0.5, 0.0, 0.5, -90f, 12f); things() }) { at { cast(it.me(), WIND, WindControl.CALL) } }
    }

    fun curtain() {
        run("fill -3 ${y - 1} 3 -1 ${y - 1} 5 water")
        val set = { other(0.5, 0.0, 0.5, -90f); mobs() }
        look(6.5, 1.6, 6.5, 142f, 10f)
        each("curtain", listOf(5, 8, 11, 15, 30, 60), set) { at { cast(it.other(), WATER, WaterControl.CURTAIN) } }
        look(8.5, 0.6, 0.5, 90f, 2f)
        each("curtain-front", listOf(40, 41, 42), set) { at { cast(it.other(), WATER, WaterControl.CURTAIN) } }
        look(3.0, 2.6, 8.5, 178f, 14f)
        for (age in listOf(3, 6, 9, 13, 20, 30, 42)) {
            set()
            context.waitTicks(4)
            at { cast(it.other(), WATER, WaterControl.CURTAIN) }
            context.waitTicks(24)
            at { AbilityRequests.cast(it.other(), WATER) }
            context.waitTicks(age)
            shot("curtain-tips-%03d".format(age))
            at { srv -> AbilityServices.scheduling.stopAll(srv.other().uuid) }
            context.waitTicks(2)
            clean()
        }
        // What sticks in it.
        look(5.5, 1.0, 4.0, 140f, 6f)
        set()
        at { cast(it.other(), WATER, WaterControl.CURTAIN) }
        context.waitTicks(14)
        for (dz in listOf(-0.8, 0.1, 0.9)) run("summon arrow 9.0 ${y + 1.6} ${0.5 + dz} {Motion:[-1.6d,0.05d,0.0d]}")
        for (k in 0..4) { context.waitTicks(3); shot("curtain-arrows-$k") }
        at { srv -> AbilityServices.scheduling.stopAll(srv.other().uuid) }
        for (k in 0..3) { context.waitTicks(3); shot("curtain-sinks-$k") }
        clean()
        mine()
        at { it.other().snapTo(0.5, y + 0.0, -60.0) }
        look(0.5, 0.0, 0.5, -90f, 4f)
        at { cast(it.me(), WATER, WaterControl.CURTAIN) }
        for (k in 1..6) { context.waitTicks(4); shot("own-curtain-$k") }
    }

    /** What powers do to it: a bullet and blades from a beast, from aside and through the eyes of the one behind it. */
    fun dents() {
        fun send(skill: String) = at { srv ->
            val level = srv.overworld()
            val beast = level.getEntities(null, all()) { it is Husk }.first() as Husk
            Creatures.skill(level, ResourceKey.create(CreatureRegistries.SKILL, modId(skill)))!!.release(beast, srv.other(), srv.other().position(), 1f)
        }
        look(6.0, 1.4, 5.0, 140f, 10f)
        for (skill in listOf("fool/air_bullet", "tyrant/windblades")) {
            other(0.5, 0.0, 0.5, -90f)
            mobs("husk" to Vec3(9.5, 0.0, 0.5))
            at { cast(it.other(), WATER, WaterControl.CURTAIN) }
            context.waitTicks(16)
            send(skill)
            for (k in 1..12) { context.waitTicks(1); shot("dent-${skill.substringAfter('/')}-%02d".format(k)) }
            at { srv -> AbilityServices.scheduling.stopAll(srv.other().uuid) }
            context.waitTicks(20)
            clean()
        }
        look(8.0, 0.4, 0.5, 90f, 0f)
        other(0.5, 0.0, 0.5, -90f)
        mobs("husk" to Vec3(9.5, 0.0, 1.5))
        at { cast(it.other(), WATER, WaterControl.CURTAIN) }
        context.waitTicks(16)
        send("fool/air_bullet")
        for (k in 1..10) { context.waitTicks(1); shot("dent-front-%02d".format(k)) }
    }

    /** A run with sharp turns in it: round corners, back upon itself, and stopping. */
    fun turns() {
        run("fill -6 $y -8 30 $y 12 short_grass")
        mobs()
        other(0.5, 0.0, 0.5, -90f)
        at { cast(it.other(), FEET); it.other().isSprinting = true }
        context.waitTicks(12)
        look(5.5, 2.6, 8.6, 178f, 26f)
        val way = ArrayList<Vec3>().apply {
            var p = Vec3(-3.0, 0.0, 0.5)
            for ((dx, dz, n) in listOf(Triple(1.0, 0.0, 16), Triple(0.0, 1.0, 8), Triple(1.0, 0.0, 7), Triple(-0.7, -0.7, 9), Triple(0.0, 0.0, 12))) repeat(n) { add(p); p = p.add(dx * 0.5, 0.0, dz * 0.5) }
        }
        moves("turns", way.size - 1, 13, 1) { way[it] }
    }

    /** [step] is where the other body is at each tick of it. */
    private fun moves(name: String, ticks: Int, from: Int, every: Int, step: (Int) -> Vec3) {
        for (k in 0..ticks) {
            at { srv -> srv.other().let { val p = step(k); it.setDeltaMovement(p.subtract(it.position()).x, 0.0, 0.0); it.setPos(p.x, y + p.y, p.z); it.setOnGround(p.y < 0.01); it.hurtMarked = false } }
            context.waitTicks(1)
            if (k >= from && (k - from) % every == 0) shot("$name-%03d".format(k))
        }
    }

    fun feet() {
        meadow()
        run("fill 9 $y -1 11 ${y + 2} 2 air")
        run("fill -6 ${y - 1} 14 30 ${y - 1} 20 water")
        // At rest, and running past.
        mobs()
        other(0.5, 0.0, 0.5, -90f)
        look(2.9, 0.1, 2.3, 126f, 14f)
        at { cast(it.other(), FEET) }
        for (k in 0..2) { context.waitTicks(6); shot("rest-$k") }
        look(6.5, 0.9, 5.5, 160f, 12f)
        at { it.other().isSprinting = true }
        moves("run", 22, 10, 3) { Vec3(-3.0 + it * 0.45, 0.0, 0.5) }
        look(6.5, 1.0, 22.5, 170f, 12f)
        moves("water", 22, 10, 3) { Vec3(-3.0 + it * 0.45, -0.1, 17.5) }
        at { it.other().isSprinting = false; it.other().abilities.flying = true }
        // In the air: enough of it, running out, and none.
        look(6.5, 2.0, 7.5, 166f, 2f)
        moves("fly", 24, 12, 4) { Vec3(1.0 + it * 0.2, 2.4, 0.5) }
        look(3.2, 1.8, 3.4, 140f, 4f)
        moves("hover", 14, 8, 2) { Vec3(1.0, 2.0, 0.5) }
        spend(110)
        moves("fails", 14, 6, 2) { spend(110); Vec3(1.0, 2.0, 0.5) }
        look(6.5, 2.0, 7.5, 166f, 2f)
        spend(0)
        moves("glide", 22, 10, 3) { spend(0); Vec3(-2.0 + it * 0.4, 4.0 - it * 0.08, 0.5) }
        at { srv -> AbilityServices.scheduling.stopAll(srv.other().uuid) }
        clean()
        // One's own.
        mine()
        at { it.other().snapTo(0.5, y + 0.0, -60.0) }
        look(-4.5, 0.0, 0.5, -90f, 6f)
        at { cast(it.me(), FEET) }
        context.waitTicks(5)
        context.runOnClient<Throwable> { it.player!!.abilities.flying = true; it.player!!.onUpdateAbilities(); it.player!!.setDeltaMovement(0.0, 0.5, 0.0) }
        context.input.holdKey { it.keyUp }
        for (k in 0..4) { context.waitTicks(4); shot("own-fly-$k") }
        spend(200, own = true)
        for (k in 0..2) { context.waitTicks(4); shot("own-fails-$k") }
        spend(0, own = true)
        for (k in 0..3) { context.waitTicks(5); shot("own-glide-$k") }
        context.input.releaseKey { it.keyUp }
        context.waitTicks(30)
        // The fall is taken: seen from behind.
        view(CameraType.THIRD_PERSON_BACK)
        for (age in listOf(1, 3, 6, 10)) {
            look(0.5, 7.0, 0.5, -90f, 20f)
            context.waitFor { it.player!!.onGround() }
            context.waitTicks(age)
            shot("cushion-%02d".format(age))
        }
    }

    /** The other body goes along [step], and stops in its pose for each of [shots]. */
    private fun flies(name: String, shots: List<Int>, yaw: (Int) -> Float = { -90f }, step: (Int) -> Vec3) {
        for (k in 0..shots.last()) {
            at { srv -> srv.other().let { val p = step(k); it.setPos(p.x, y + p.y, p.z); it.setOnGround(p.y < 0.01); it.hurtMarked = false; turn(it, yaw(k), 0f) } }
            context.waitTicks(1)
            if (k in shots) still("$name-%03d".format(k))
        }
    }

    private fun still(name: String) {
        WorldEffects.held = true
        shot(name)
        WorldEffects.held = false
    }

    private fun lean(own: Boolean = false): Float {
        val id = context.computeOnClient<Int, Throwable> { mc -> if (own) mc.player!!.id else mc.level!!.players().first { it !== mc.player }.id }
        return WindFeet.lean(id)
    }

    fun flight() {
        meadow()
        run("fill 9 $y -1 11 ${y + 2} 2 air")
        mobs()
        fun begin(x: Double, up: Double) {
            other(x, up, 0.5, -90f)
            // The wind called before goes a tick later.
            context.waitTicks(3)
            at { cast(it.other(), FEET); it.other().abilities.flying = up > 0.5 }
        }
        // Up from the ground: what the client of the one who flies does with it is played here by hand.
        look(2.7, 0.6, 3.6, 145f, 0f)
        begin(0.5, 0.0)
        flies("up", listOf(6, 7, 8, 10, 11, 12, 14, 17, 21, 26, 32)) { k ->
            if (k == 4) at { it.other().abilities.flying = true }
            Vec3(0.5, if (k < 4) 0.0 else if (k < 10) 0.4 else 0.4 + 1.5 * (1 - Math.pow(0.6, k - 9.0)), 0.5)
        }
        // At a place, from the side and from the front.
        look(3.2, 1.6, 3.4, 140f, 4f)
        flies("hover", listOf(20, 32, 44)) { Vec3(0.5, 1.9, 0.5) }
        check(kotlin.math.abs(lean()) < 0.15f) { "У повітрі на місці тіло лежить: ${lean()}" }
        look(4.4, 1.7, 0.9, 94f, 2f)
        flies("hover-front", listOf(10, 22)) { Vec3(0.5, 1.9, 0.5) }
        // Slowly, then as fast as it can: by the side, at the camera, from behind.
        // The body is seen some three blocks behind where the server has it.
        look(4.0, 1.7, 3.6, 180f, 0f)
        begin(-8.0, 2.4)
        flies("slow", listOf(22)) { Vec3(5.2 - (22 - it) * 0.54, 2.4, 0.5) }
        begin(-20.0, 2.4)
        flies("fast-side", listOf(22)) { Vec3(6.4 - (22 - it) * 1.08, 2.4, 0.5) }
        check(lean() > 1.1f) { "У швидкому польоті тіло не лягло: ${lean()}" }
        // It stops short.
        flies("stops", listOf(3, 6, 9, 13, 18)) { Vec3(6.4, 2.4, 0.5) }
        look(8.0, 1.8, 2.6, 118f, 0f)
        begin(-20.0, 2.4)
        flies("fast-front", listOf(22)) { Vec3(8.0 - (22 - it) * 1.08, 2.4, 0.5) }
        look(-1.0, 3.4, 2.6, -118f, 12f)
        begin(-20.0, 2.4)
        flies("fast-back", listOf(24)) { Vec3(6.0 - (24 - it) * 1.08, 2.4, 0.5) }
        // Round in a ring, backwards, down and to the ground.
        look(1.0, 2.0, 4.6, 180f, 0f)
        begin(8.0, 2.4)
        fun ring(k: Int) = (k - 30) * 0.11
        flies("turn", listOf(30, 36), { k -> Math.toDegrees(ring(k)).toFloat() - 90f }) { k -> val a = ring(k); Vec3(0.5 + 8 * kotlin.math.sin(a), 2.6, 8.5 - 8 * kotlin.math.cos(a)) }
        look(4.0, 2.0, 5.0, 180f, 2f)
        begin(8.0, 2.4)
        flies("back", listOf(14)) { Vec3(4.0 + (14 - it) * 0.4, 2.4, 0.5) }
        look(2.7, 0.3, 3.6, 145f, 0f)
        begin(0.5, 5.0)
        context.waitTicks(25)
        flies("down", listOf(12, 15, 16, 17, 18, 20, 23, 27)) { k ->
            if (k == 14) at { it.other().abilities.flying = false }
            Vec3(0.5, (4.55 - k * 0.35).coerceAtLeast(0.0), 0.5)
        }
        // The wind gives out: from flight into gliding.
        look(4.0, 2.4, 5.4, 180f, 0f)
        begin(-9.0, 4.0)
        flies("glide", listOf(16, 20, 24, 30)) { if (it > 12) spend(0); Vec3(-9.0 + it * 0.5, 4.0 - (it - 12).coerceAtLeast(0) * 0.06, 0.5) }
        at { srv -> AbilityServices.scheduling.stopAll(srv.other().uuid) }
        clean()
    }

    /** One's own, flown in earnest: by one's own eyes and from behind. */
    fun ownFlight() {
        meadow()
        run("fill 9 $y -1 11 ${y + 2} 2 air")
        other(0.5, 0.0, -60.0, 0f)
        mine()
        at { it.other().snapTo(0.5, y + 0.0, -60.0) }
        for (back in listOf(false, true)) {
            look(-4.5, 0.0, 0.5, -90f, 4f)
            view(if (back) CameraType.THIRD_PERSON_BACK else CameraType.FIRST_PERSON)
            val name = if (back) "own-back" else "own-eyes"
            at { cast(it.me(), FEET) }
            context.waitTicks(5)
            context.runOnClient<Throwable> { it.player!!.setDeltaMovement(0.0, 0.42, 0.0) }
            context.waitTicks(3)
            context.runOnClient<Throwable> { it.player!!.abilities.flying = true; it.player!!.onUpdateAbilities() }
            for (k in 0..4) { context.waitTicks(2); still("$name-up-$k") }
            context.waitTicks(14)
            still("$name-hover")
            context.input.holdKey { it.keySprint }
            context.input.holdKey { it.keyUp }
            for (k in 0..7) { context.waitTicks(if (k < 5) 2 else 6); still("$name-fast-$k") }
            if (!back) {
                hold(ItemStack(Items.IRON_SWORD))
                context.waitTicks(30)
                still("$name-sword")
                hold(ItemStack.EMPTY)
                context.waitTicks(12)
            }
            check(lean(own = true) > 1f) { "Гравець летить стоячи: ${lean(own = true)}" }
            context.input.releaseKey { it.keyUp }
            context.input.releaseKey { it.keySprint }
            context.waitTicks(5)
            still("$name-stops")
            at { srv -> AbilityServices.scheduling.stopAll(srv.me().uuid) }
            context.waitTicks(40)
            clean()
        }
        view(CameraType.FIRST_PERSON)
    }

    /** Leaves spirituality for [left] ticks of flight. */
    private fun spend(left: Int, own: Boolean = false) = at { srv -> AbilityServices.beyonders.of((if (own) srv.me() else srv.other()).uuid)!!.let { it.setSpirituality(Spirituality.of(left * 19 / 20, it.maxSpirituality)) } }

    fun sight() {
        run("fill -30 $y -12 30 $y 12 short_grass")
        run("fill 8 $y -4 8 ${y + 4} 5 stone_bricks")
        run("fill 8 $y -4 14 ${y + 4} -4 stone_bricks")
        mine()
        mobs()
        other(11.5, 0.0, -2.0, 0f)
        look(0.5, 0.0, 0.5, -80f, 4f)
        hud(false)
        // The hint of the Sequence hangs before the eyes for a while.
        context.waitTicks(160)
        at { cast(it.me(), EAR) }
        for (k in 0..5) { context.waitTicks(3); shot("listen-$k") }
        context.waitTicks(14)
        shot("eddy-far")
        look(4.8, 0.0, 0.2, -80f, 18f)
        for (k in 0..1) { context.waitTicks(5); shot("eddy-$k") }
        look(0.5, 0.0, 0.5, -80f, 4f)
        fun step(z: Double) { other(11.5, 0.0, z, 50f); at { srv -> srv.overworld().playSound(null, 11.5, y.toDouble(), z, SoundEvents.STONE_STEP, SoundSource.PLAYERS, 0.4f, 1f) } }
        for (k in 0..4) { step(-1.5 + k * 1.0); context.waitTicks(2); shot("heard-$k-a"); context.waitTicks(4); shot("heard-$k-b") }
        for (k in 0..3) { context.waitTicks(6); shot("quiet-$k") }
        at { srv -> srv.overworld().playSound(null, 12.0, y + 1.0, 1.5, SoundEvents.CHEST_OPEN, SoundSource.BLOCKS, 1f, 1f) }
        for (k in 0..4) { context.waitTicks(2); shot("chest-$k") }
        // Far off, with the back to it, after a quiet.
        look(-26.5, 0.0, 0.5, 0f, 8f)
        context.waitTicks(170)
        shot("call-before")
        step(0.5)
        for (k in 0..7) { context.waitTicks(6); shot("call-$k") }
        look(4.8, 0.0, 0.2, -80f, 18f)
        at { cast(it.me(), EAR) }
        for (k in 0..2) { context.waitTicks(5); shot("gone-$k") }
    }

    private companion object {
        val WIND = AbilityIdentity.of("tyrant_wind_control")
        val WATER = AbilityIdentity.of("tyrant_water_control")
        val FEET = AbilityIdentity.of("tyrant_wind_flight")
        val EAR = AbilityIdentity.of("tyrant_eavesdrop")
    }
}
