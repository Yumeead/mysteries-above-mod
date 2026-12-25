package me.vangoo.mysteries.gametest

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
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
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
