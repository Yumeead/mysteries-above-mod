package me.vangoo.mysteries.gametest

import me.vangoo.domain.entities.Pathway
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.AbilityMode
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.CastReport
import me.vangoo.mysteries.ability.Potency
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.context.Targeting
import me.vangoo.mysteries.ability.runtime.AbilityModes
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.common.Notebook
import me.vangoo.mysteries.pathways.door.abilities.Record
import me.vangoo.mysteries.pathways.whitetower.Scenes
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.core.BlockPos
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.entity.ChestBlockEntity
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.Vec3
import java.io.File
import java.util.UUID

/**
 * Phase 0 of the White Tower plan (`docs/pathways/whitetower-rework-plan.md`, §9), the server half: every power of every
 * pathway with its cast bent out of shape and with its strength cut, and what the record of scenes costs. Throwaway: the
 * phases that need these things bring tests of their own. The tables land in `mod/build/tower-spike-*.tsv`.
 */
class TowerSpikeGameTests {

    @GameTest(maxTicks = MAX, skyAccess = true, padding = 64) fun towerBentWhiteTower(h: GameTestHelper) = bend(h, "WhiteTower")
    @GameTest(maxTicks = MAX, skyAccess = true, padding = 64) fun towerBentSun(h: GameTestHelper) = bend(h, "Sun")
    @GameTest(maxTicks = MAX, skyAccess = true, padding = 64) fun towerBentDoor(h: GameTestHelper) = bend(h, "Door")
    @GameTest(maxTicks = MAX, skyAccess = true, padding = 64) fun towerBentError(h: GameTestHelper) = bend(h, "Error")
    @GameTest(maxTicks = MAX, skyAccess = true, padding = 64) fun towerBentVisionary(h: GameTestHelper) = bend(h, "Visionary")
    @GameTest(maxTicks = MAX, skyAccess = true, padding = 64) fun towerBentTyrant(h: GameTestHelper) = bend(h, "Tyrant")
    @GameTest(maxTicks = MAX, skyAccess = true, padding = 64) fun towerBentJusticiar(h: GameTestHelper) = bend(h, "Justiciar")
    @GameTest(maxTicks = MAX, skyAccess = true, padding = 64) fun towerBentFool(h: GameTestHelper) = bend(h, "Fool")
    @GameTest(maxTicks = MAX, skyAccess = true, padding = 64) fun towerBentDeath(h: GameTestHelper) = bend(h, "Death")

    /** [CREATURE] and [PLAYER] are the power as it is, at either target; the rest are cast at whichever it did more to. */
    internal enum class Way { CREATURE, PLAYER, INWARD, ASKEW, LATE, WEAK }

    /** Someone else's power put together anew: the same power, told a different world. */
    private class Imitated(private val inner: ActiveAbility, private val way: Way) : ActiveAbility(AbilityIdentity.of("whitetower_imitated_" + inner.identity.id)) {
        private val learnt = Sequence(Notebook.levelOf(inner.identity))
        var outcome: AbilityOutcome? = null
        override val displayName: Component = inner.displayName
        override val spiritualityCost: Int get() = inner.spiritualityCost
        override fun cooldownSeconds(sequence: Sequence): Int = inner.cooldownSeconds(learnt)
        override fun periodicCost(sequence: Sequence): Int = inner.periodicCost(learnt)
        override fun modes(sequence: Sequence): List<AbilityMode> = inner.modes(learnt)
        override fun description(sequence: Sequence): Component = inner.description(learnt)
        override val icon: ItemStack get() = inner.icon
        override fun canCast(context: CastContext): Boolean = inner.canCast(Told(context))

        override fun cast(context: CastContext): AbilityOutcome {
            val caster = context.caster
            val told = Told(context)
            outcome = when (way) {
                Way.CREATURE, Way.PLAYER -> inner.cast(told)
                Way.WEAK -> Potency.at(WEAK) { inner.cast(told) }
                Way.INWARD -> asIf(caster, caster.position(), caster.yRot, 90f) { inner.cast(Told(context, caster)) }
                Way.ASKEW -> asIf(caster, caster.position(), caster.yRot + 40f, caster.xRot) { inner.cast(told) }
                Way.LATE -> {
                    val (at, yaw, pitch) = Triple(caster.position(), caster.yRot, caster.xRot)
                    context.scheduling.after(LATE) { asIf(caster, at, yaw, pitch) { inner.cast(told) } }
                    AbilityOutcome.Awaiting()
                }
            }
            return outcome!!
        }

        /** What a power asks of its caster directly, past the context, is asked of a body that stands so for the length of the call. */
        private fun <T> asIf(caster: ServerPlayer, at: Vec3, yaw: Float, pitch: Float, block: () -> T): T {
            val was = caster.position()
            val (y, x, h) = Triple(caster.yRot, caster.xRot, caster.yHeadRot)
            caster.setPos(at)
            turn(caster, yaw, pitch, yaw)
            try {
                return block()
            } finally {
                // A power that carried its caster off has the last word.
                if (caster.position() == at) caster.setPos(was)
                turn(caster, y, x, h)
            }
        }

        private fun turn(body: ServerPlayer, yaw: Float, pitch: Float, head: Float) {
            body.yRot = yaw
            body.xRot = pitch
            body.yHeadRot = head
            // The gaze is measured from where the head was a tick ago.
            body.yHeadRotO = head
            body.yRotO = yaw
            body.xRotO = pitch
        }

        private inner class Told(base: CastContext, private val self: LivingEntity? = null) : CastContext by base {
            override val sequence: Sequence get() = learnt
            override val modes = AbilityModes()
            override val targeting: Targeting = if (self == null) base.targeting else object : Targeting by base.targeting {
                override fun livingNear(radius: Double) = listOf(self)
                override fun playersNear(radius: Double) = listOf(self as ServerPlayer)
                override fun lookingAt(maxRange: Double) = self
                override fun playerLookingAt(maxRange: Double) = self as ServerPlayer
            }
            override val look: Vec3 get() = caster.getViewVector(1f)
            override val eye: Vec3 get() = caster.eyePosition
            override val origin: Vec3 get() = caster.position()
        }
    }

    /** What one cast did: hurt and lasting effects, on the target and on the caster. */
    private class Mark(val outcome: String, val target: Float, val own: Float, val effects: Int, val ownEffects: Int, val held: Int) {
        val any get() = target + effects + held + own + ownEffects > 0
        val onTarget get() = target + effects + held
    }

    private fun bend(helper: GameTestHelper, name: String) {
        AbilityGameTests.Errors.install()
        listen()
        helper.floor()
        val pathway = ModPathways.byName(name)!!
        val since = AbilityGameTests.Errors.mark()
        val scene = AbilityGameTests.Scene(helper, "bent-" + name.lowercase().take(4))
        val caster = scene.caster
        Ascension.bestow(caster, ModPathways.byName("WhiteTower")!!, Sequence(6))
        val beyonder = AbilityServices.beyonders.of(caster.uuid)!!
        val powers = (0..9).flatMap(pathway::abilitiesFor).filter(Record::isRecordable).distinctBy { it.identity }.map { it as ActiveAbility }
        val marks = LinkedHashMap<String, MutableMap<Way, Mark>>()
        var held = 0

        fun bodies() = listOfNotNull(scene.husk, scene.bystander)
        var at = 1L
        for (power in powers) for (way in Way.entries) {
            var ownBefore = emptySet<Any>()
            helper.runAfterDelay(at) {
                val done = marks.getOrPut(power.identity.id) { mutableMapOf() }
                AbilityServices.scheduling.stopAll(caster.uuid)
                val gaze = if (way == Way.CREATURE) true else if (way == Way.PLAYER) false else (done[Way.CREATURE]?.onTarget ?: 0f) >= (done[Way.PLAYER]?.onTarget ?: 0f)
                scene.reset(if (gaze) AbilityGameTests.Gaze.CREATURE else AbilityGameTests.Gaze.PLAYER, if (power.identity.id.contains("divination")) Items.COMPASS else Items.AIR)
                for (body in bodies() + caster) {
                    body.getAttribute(Attributes.MAX_HEALTH)!!.baseValue = 1000.0
                    body.health = 500f
                    body.invulnerableTime = 0
                    body.clearFire()
                    Restraints.release(body)
                    if (body !== caster) body.removeAllEffects()
                    hurt[body.uuid] = 0f
                }
                ownBefore = caster.activeEffects.map { it.effect to it.amplifier }.toSet()
                held = 0
                AbilityServices.cooldowns.forget(caster.uuid)
                beyonder.setSpirituality(Spirituality.full(beyonder.maxSpirituality))
                val copy = Imitated(power, way)
                beyonder.remove(copy.identity)
                if (!beyonder.grantOffPathway(copy)) helper.fail("${copy.identity} не дано")
                val report = AbilityRequests.cast(caster, copy.identity)
                outcomes[caster.uuid] = ((report as? CastReport.Performed)?.outcome ?: report).let { it::class.simpleName!! }
            }
            for (t in 1 until TURN) helper.runAfterDelay(at + t) { if (bodies().any(Restraints::isRestrained)) held++ }
            helper.runAfterDelay(at + TURN - 1) {
                val left = bodies().flatMap { it.activeEffects }.sumOf { it.duration.coerceIn(0, 6000) }
                val own = caster.activeEffects.filter { it.effect to it.amplifier !in ownBefore }.sumOf { it.duration.coerceIn(0, 6000) }
                marks[power.identity.id]!![way] = Mark(outcomes[caster.uuid]!!, bodies().map { hurt[it.uuid] ?: 0f }.sum(), hurt[caster.uuid] ?: 0f, left, own, held)
                beyonder.remove(AbilityIdentity.of("whitetower_imitated_" + power.identity.id))
            }
            at += TURN
        }
        helper.runAfterDelay(at) { Ascension.forget(caster) }
        helper.runAfterDelay(at + 5) {
            File("../tower-spike-$name.tsv").writeText(marks.entries.joinToString("\n") { (id, ways) ->
                id + "\t" + Way.entries.joinToString("\t") { way -> ways[way]?.let { "${it.outcome};%.1f;%.1f;${it.effects};${it.ownEffects};${it.held}".format(java.util.Locale.ROOT, it.target, it.own) } ?: "-" }
            })
            val ours = AbilityGameTests.Errors.since(since).filter { e -> generateSequence(e.thrown) { it.cause }.flatMap { it.stackTrace.asSequence() }.any { "pathways.${name.lowercase()}." in it.className } }
            for (e in ours) println("TOWER BENT $name ${e.message.formattedMessage}: ${e.thrown} @ ${e.thrown?.stackTrace?.firstOrNull { "me.vangoo" in it.className }}")
            if (ours.isNotEmpty()) helper.fail("$name: ${ours.size} збоїв")
            scene.clear()
            helper.succeed()
        }
    }

    /** Twenty players for ten minutes and a hundred villagers beside them: what a sample costs, and what it all weighs. */
    @GameTest(maxTicks = 200, skyAccess = true, padding = 64)
    fun towerRecordCost(helper: GameTestHelper) {
        helper.floor()
        val players = (0 until 20).map { helper.player(it % 7, it / 7, "witness-$it") }
        val villagers = (0 until 100).map { helper.spawn(EntityTypes.VILLAGER, BlockPos(it % 7, 1, it / 7 % 7)).also { v -> v.setNoAi(true) } }
        helper.runAfterDelay(5) {
            val start = AbilityServices.scheduler.tick + 1_000_000L
            val runtime = Runtime.getRuntime()
            fun used(): Long { repeat(3) { System.gc() }; return runtime.totalMemory() - runtime.freeMemory() }
            val before = used()
            val all = helper.level.server.playerList.players
            var worst = 0L
            var sum = 0L
            for (n in 0 until 6000) {
                val t = System.nanoTime()
                Scenes.sample(all, start + n * Scenes.STEP)
                val took = System.nanoTime() - t
                sum += took
                if (n > 500) worst = maxOf(worst, took)
            }
            val weight = used() - before
            val near = players.first().position()
            val t = System.nanoTime()
            val found = Scenes.passing(helper.level, near, 16.0, start + 6000, start + 6400)
            val ask = System.nanoTime() - t
            println("TOWER RECORD players=${all.size} villagers=${villagers.size} sample avg=${sum / 6000 / 1000} us worst=${worst / 1000} us weight=${weight / 1024} KiB frames=${found.values.sumOf { it.size }} ask=${ask / 1000} us")
            // A minute of that crowd round one spot, as the Detective's client would get it. The clock here is a made-up one, so the frames are counted from it.
            val dense = Scenes.passing(helper.level, near, 14.0, start + 6000, start + 7200)
            println("TOWER RECORD minute: actors=${dense.size} frames=${dense.values.sumOf { it.size }} bytes~${dense.values.sumOf { it.size } * 17}")
            Scenes.forget(start + 1_000_000)
            players.forEach { helper.level.server.playerList.remove(it) }
            helper.succeed()
        }
    }

    /** A thief at a chest, a kill and a broken block: does the record know who, what and where. */
    @GameTest(maxTicks = 100, skyAccess = true, padding = 64)
    fun towerRecordTheft(helper: GameTestHelper) {
        helper.floor()
        val thief = helper.player(2, 2, "thief")
        val pos = BlockPos(3, 1, 3)
        helper.setBlock(pos, Blocks.CHEST)
        val chest = helper.level.getBlockEntity(helper.absolutePos(pos)) as ChestBlockEntity
        chest.setItem(0, ItemStack(Items.DIAMOND, 5))
        chest.setItem(1, ItemStack(Items.BREAD, 3))
        val villager = helper.spawn(EntityTypes.VILLAGER, BlockPos(4, 1, 2))
        helper.runAfterDelay(6) {
            val at = helper.absolutePos(pos)
            thief.gameMode.useItemOn(thief, helper.level, ItemStack.EMPTY, net.minecraft.world.InteractionHand.MAIN_HAND, BlockHitResult(Vec3.atCenterOf(at), net.minecraft.core.Direction.UP, at, false))
        }
        helper.runAfterDelay(10) {
            helper.assertTrue(thief.containerMenu !== thief.inventoryMenu, "скриня не відкрилась")
            // The diamonds go by shift-click; the bread is only moved about inside.
            thief.containerMenu.clicked(0, 0, ContainerInput.QUICK_MOVE, thief)
            thief.containerMenu.clicked(1, 0, ContainerInput.PICKUP, thief)
            thief.containerMenu.clicked(9, 0, ContainerInput.PICKUP, thief)
        }
        helper.runAfterDelay(14) { thief.closeContainer() }
        helper.runAfterDelay(18) { villager.hurtServer(helper.level, thief.damageSources().playerAttack(thief), 100f) }
        helper.runAfterDelay(22) {
            thief.setGameMode(net.minecraft.world.level.GameType.CREATIVE)
            thief.gameMode.destroyBlock(helper.absolutePos(BlockPos(1, 0, 1)))
        }
        helper.runAfterDelay(30) {
            val seen = Scenes.near(helper.level, thief.position(), 8.0)
            val told = seen.map { "${it.kind} ${it.actor?.name} ${it.victim?.name ?: ""} ${it.item} ${it.block ?: ""}" }
            println("TOWER THEFT $told")
            val took = seen.filter { it.kind == Scenes.Kind.TOOK }
            helper.assertTrue(took.size == 1 && took[0].item.`is`(Items.DIAMOND) && took[0].item.count == 5 && took[0].actor?.name == "thief", "взяте: $told")
            helper.assertTrue(seen.any { it.kind == Scenes.Kind.DEATH && it.actor?.name == "thief" }, "смерть: $told")
            helper.assertTrue(seen.any { it.kind == Scenes.Kind.BROKE }, "зламане: $told")
            helper.level.server.playerList.remove(thief)
            helper.succeed()
        }
    }

    private companion object {
        const val MAX = 6000
        const val TURN = 22
        const val LATE = 5
        const val WEAK = 0.35
        val hurt = HashMap<UUID, Float>()
        val outcomes = HashMap<UUID, String>()
        var listening = false

        fun listen() {
            if (listening) return
            listening = true
            ServerLivingEntityEvents.AFTER_DAMAGE.register { body, _, _, taken, _ -> hurt.computeIfPresent(body.uuid) { _, was -> was + taken } }
        }
    }
}
