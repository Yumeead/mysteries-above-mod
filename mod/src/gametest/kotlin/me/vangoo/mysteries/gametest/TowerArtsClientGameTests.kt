package me.vangoo.mysteries.gametest

import me.vangoo.domain.spells.Essence
import me.vangoo.domain.spells.Form
import me.vangoo.domain.spells.Spell
import me.vangoo.mysteries.client.render.WorldEffects
import me.vangoo.mysteries.pathways.whitetower.arts.Arts
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.phys.Vec3

/**
 * How composed spells look in a fight: a caster on the left, three husks on the right, seen from the side. Every spell has a
 * lane of its own on the flat world, so nothing of the last one is in the frame of the next.
 * The screenshots land in `mod/build/run/clientGameTest/screenshots`.
 */
@Suppress("UnstableApiUsage")
abstract class ArtsScene : FabricClientGameTest {

    protected class Lane(val caster: LivingEntity, val foes: List<Mob>, val friend: LivingEntity, val at: Vec3)

    protected lateinit var context: ClientGameTestContext
    protected lateinit var server: TestServerContext
    private var lanes = 0

    abstract fun play()

    override fun runTest(context: ClientGameTestContext) {
        if (skipped()) return
        this.context = context
        context.worldBuilder().create().use { world ->
            world.connection.waitForChunksRender()
            server = world.server
            for (line in listOf("gamerule doDaylightCycle false", "gamerule doMobSpawning false", "gamerule mobGriefing true", "time set 5000", "gamemode spectator @a")) server.runCommand(line)
            context.waitTicks(5)
            context.runOnClient<Throwable> { it.gui.hud.toggle() }
            play()
            context.runOnClient<Throwable> { it.gui.hud.toggle() }
        }
    }

    protected fun lane(): Lane {
        val z = 12.0 * lanes++
        val lane = server.computeOnServer<Lane, Throwable> { srv ->
            val level = srv.playerList.players.first().level() as ServerLevel
            val ground = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, 0, z.toInt()).toDouble()
            fun mob(type: EntityType<out Mob>, x: Double, dz: Double, yaw: Float): Mob = (type.create(level, EntitySpawnReason.COMMAND) as Mob).also {
                it.setNoAi(true)
                it.setPersistenceRequired()
                it.snapTo(x, ground, z + dz, yaw, 0f)
                it.yHeadRot = yaw; it.yBodyRot = yaw; it.yHeadRotO = yaw; it.yBodyRotO = yaw
                level.addFreshEntity(it)
            }
            val caster = mob(EntityTypes.VINDICATOR, 0.5, 0.5, -90f)
            val foes = listOf(mob(EntityTypes.HUSK, 6.5, 0.5, 90f), mob(EntityTypes.HUSK, 8.5, -0.4, 90f), mob(EntityTypes.PILLAGER, 7.6, 1.7, 90f))
            foes.forEach { it.isSilent = true; it.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH)!!.baseValue = 60.0; it.health = 60f }
            srv.playerList.players.first().connection.teleport(4.3, ground + 1.6, z + 7.2, 180f, 10f)
            Lane(caster, foes, caster, Vec3(0.5, ground, z + 0.5))
        }
        context.waitTicks(7)
        return lane
    }

    protected fun cast(lane: Lane, code: String, who: LivingEntity = lane.caster) = server.runOnServer<Throwable> { srv ->
        Arts.conjure(srv.playerList.players.first().level() as ServerLevel, who, Spell.of(code) ?: error("Немає такого заклинання: $code"), 5)
    }

    protected fun on(what: (ServerLevel) -> Unit) = server.runOnServer<Throwable> { srv -> what(srv.playerList.players.first().level() as ServerLevel) }

    protected fun shot(name: String) {
        context.runOnClient<Throwable> { WorldEffects.held = true }
        context.takeScreenshot(name)
        context.runOnClient<Throwable> { WorldEffects.held = false }
    }

    /** Puts [code] on in whatever way its first form asks for, and takes a frame at each of [ticks]. */
    protected fun show(code: String, name: String, ticks: List<Int>) {
        val lane = lane()
        val form = Spell.of(code)!!.first.form
        if (form == Form.TOUCH) on { (lane.caster as Mob).target = lane.foes[0]; lane.foes[0].snapTo(2.0, lane.at.y, lane.at.z, 90f, 0f) }
        if (form == Form.WALL) on { lane.foes[0].snapTo(4.4, lane.at.y, lane.at.z, 90f, 0f) }
        cast(lane, code)
        var now = 0
        if (form == Form.ARMOUR || form == Form.SEAL) {
            context.waitTicks(12); shot("$name-0")
            on { level ->
                if (form == Form.ARMOUR) { lane.foes[0].snapTo(1.8, lane.at.y, lane.at.z, 90f, 0f); lane.caster.hurtServer(level, level.damageSources().mobAttack(lane.foes[0]), 1f) }
                else lane.foes[0].snapTo(2.5, lane.at.y, lane.at.z, 90f, 0f)
            }
        }
        for ((i, tick) in ticks.withIndex()) { context.waitTicks(tick - now); now = tick; shot("$name-${i + 1}") }
        on { lane.foes.forEach(LivingEntity::discard); lane.caster.discard() }
    }
}

/** The sheet of 42: six forms by seven essences. On a grey frame both have to be guessed. */
class TowerSheetClientGameTest : ArtsScene() {
    override fun play() = Form.entries.forEach { form -> Essence.plain.forEach { e -> show("${form.id}.${e.id}", "sheet-${form.id}-${e.id}", if (form == Form.BALL) listOf(6, 16) else listOf(9, 20)) } }
}

/** How they move: a few of them, frame after frame. */
class TowerFlowClientGameTest : ArtsScene() {
    override fun play() {
        for (e in listOf("fire", "frost", "wind", "lightning")) show("ray.$e", "flow-ray-$e", listOf(1, 3, 5, 8, 12, 18, 30, 34, 38, 42))
        for (e in listOf("fire", "frost", "dark".let { "light.invert" })) show("ball.$e", "flow-ball-$e", listOf(1, 3, 5, 7, 8, 10, 13, 18, 26, 40))
        show("wall.fire", "flow-wall-fire", listOf(2, 5, 9, 16, 23))
        show("armour.fire", "flow-armour-fire", listOf(1, 4, 9))
    }
}

/** What is turned inside out, and the alloys: a ray, a ball and what a ball leaves in the air. */
class TowerAlloysClientGameTest : ArtsScene() {
    override fun play() {
        for (e in Essence.plain) for (form in listOf(Form.RAY, Form.BALL)) show("${form.id}.${e.id}.invert", "inside-${form.id}-${e.inside!!.id}", listOf(if (form == Form.BALL) 5 else 9, 17))
        for (e in Essence.alloys) for (form in listOf(Form.RAY, Form.BALL)) show("${form.id}.${e.id}", "alloy-${form.id}-${e.id}", listOf(if (form == Form.BALL) 5 else 9, 20, 40))
    }
}

/** The six examples of §9 of the design, and the rings. */
class TowerExamplesClientGameTest : ArtsScene() {
    override fun play() {
        for ((name, code) in listOf(
            "snowtrap" to "seal.frost-struck-wall.stone", "pandora" to "ball.steam.quiet-click-ball.storm", "lastword" to "touch.stone.invert-later-touch.stone",
            "struckball" to "ray.fire-struck-ball.frost", "hurtcloak" to "armour.wind-hurt-ball.lightning", "later" to "ball.fire-later-seal.roots",
            "echo" to "ball.fire.echo", "split" to "ray.lightning.split", "leap" to "ray.lightning.leap", "back" to "ball.wind.return", "quiet" to "ball.fire.quiet",
        )) show(code, "example-$name", listOf(8, 14, 20, 28, 46, 60))
    }
}
