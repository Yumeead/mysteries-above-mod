package me.vangoo.mysteries.gametest

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.CastReport
import me.vangoo.mysteries.ability.Potency
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.creature.Creatures
import me.vangoo.mysteries.item.ModComponents
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.payload.TowerPayload.Puzzle
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.common.Notebook
import me.vangoo.mysteries.pathways.whitetower.Library
import me.vangoo.mysteries.pathways.whitetower.Library.Degree
import me.vangoo.mysteries.pathways.whitetower.Mutation
import me.vangoo.mysteries.pathways.whitetower.abilities.Analysis
import me.vangoo.mysteries.pathways.whitetower.abilities.Deduction
import me.vangoo.mysteries.pathways.whitetower.abilities.Imitation
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.commands.arguments.EntityAnchorArgument
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.phys.Vec3
import java.util.UUID

/** The Polymath (White Tower plan §7.6–7.7): a power taken apart, and put together again, rightly and wrongly. */
class TowerPolymathGameTests {

    // ── Every power of every pathway, in every way it may go wrong ───────────

    @GameTest(maxTicks = MAX, skyAccess = true, padding = 64) fun towerImitatesWhiteTower(h: GameTestHelper) = everything(h, "WhiteTower")
    @GameTest(maxTicks = MAX, skyAccess = true, padding = 64) fun towerImitatesSun(h: GameTestHelper) = everything(h, "Sun")
    @GameTest(maxTicks = MAX, skyAccess = true, padding = 64) fun towerImitatesDoor(h: GameTestHelper) = everything(h, "Door")
    @GameTest(maxTicks = MAX, skyAccess = true, padding = 64) fun towerImitatesError(h: GameTestHelper) = everything(h, "Error")
    @GameTest(maxTicks = MAX, skyAccess = true, padding = 64) fun towerImitatesVisionary(h: GameTestHelper) = everything(h, "Visionary")
    @GameTest(maxTicks = MAX, skyAccess = true, padding = 64) fun towerImitatesTyrant(h: GameTestHelper) = everything(h, "Tyrant")
    @GameTest(maxTicks = MAX, skyAccess = true, padding = 64) fun towerImitatesJusticiar(h: GameTestHelper) = everything(h, "Justiciar")
    @GameTest(maxTicks = MAX, skyAccess = true, padding = 64) fun towerImitatesFool(h: GameTestHelper) = everything(h, "Fool")
    @GameTest(maxTicks = MAX, skyAccess = true, padding = 64) fun towerImitatesDeath(h: GameTestHelper) = everything(h, "Death")

    private fun everything(helper: GameTestHelper, name: String) {
        AbilityGameTests.Errors.install()
        listen()
        helper.floor()
        val pathway = ModPathways.byName(name)!!
        val since = AbilityGameTests.Errors.mark()
        val scene = AbilityGameTests.Scene(helper, "poly-" + name.lowercase().take(4))
        val caster = scene.caster
        Ascension.bestow(caster, ModPathways.byName("WhiteTower")!!, Sequence(6))
        val beyonder = AbilityServices.beyonders.of(caster.uuid)!!
        val own = beyonder.abilities.map { it.identity.id }.toSet()
        val powers = (0..9).flatMap(pathway::abilitiesFor).map { it.identity.id }.distinct().filter { Imitation.copyable(it) && it !in own }
        Library.learn(caster, powers.associateWith { Degree.MASTERED })
        Library.ready(caster).forEach { Library.hold(caster, it) }
        helper.assertTrue(beyonder.abilities.none { Notebook.isImitation(it.identity.id) }, "порожня Бібліотека щось тримає напоготові")
        val wrong = mutableListOf<String>()
        val works = mutableMapOf<String, Int>()

        var at = 1L
        for (power in powers) {
            val ways: List<Mutation?> = listOf(null) + Mutation.of(power, powers.size > 1)
            val copy = Notebook.IMITATION_PREFIX + power
            for (way in ways) {
                helper.runAfterDelay(at) {
                    AbilityServices.scheduling.stopAll(caster.uuid)
                    if (way == null) Library.hold(caster, power)
                    // Half the powers want a creature, the other half a player.
                    scene.reset(if (at % 2 == 0L) AbilityGameTests.Gaze.CREATURE else AbilityGameTests.Gaze.PLAYER, if ("divination" in power) Items.COMPASS else Items.AIR)
                    for (body in listOfNotNull(scene.husk, scene.bystander, caster)) {
                        body.getAttribute(Attributes.MAX_HEALTH)!!.baseValue = 400.0
                        body.health = 400f
                        body.invulnerableTime = 0
                        body.clearFire()
                        body.removeAllEffects()
                        Restraints.release(body)
                    }
                    hurt[caster.uuid] = 0f
                    AbilityServices.cooldowns.forget(caster.uuid)
                    beyonder.setSpirituality(Spirituality.full(beyonder.maxSpirituality))
                    Imitation.fate(caster, way)
                    val report = AbilityRequests.cast(caster, AbilityIdentity.of(copy))
                    if ((report as? CastReport.Performed)?.outcome !is AbilityOutcome.Awaiting) wrong += "$power/$way: $report"
                }
                val length = TURN + if (way == Mutation.LATE) 40 else 0
                helper.runAfterDelay(at + length - 1) {
                    if (beyonder.abilityBy(AbilityIdentity.of(copy)) == null) wrong += "$power/$way: копія зникла після застосування"
                    if (way == Mutation.INWARD && (hurt[caster.uuid] ?: 0f) > 201f) wrong += "$power: проти себе ${hurt[caster.uuid]} з 400"
                    if (way == ways.last()) Library.hold(caster, power)
                    if (beyonder.spirituality.current < beyonder.maxSpirituality || (hurt[scene.husk?.uuid] ?: 0f) > 0) works.merge(power, 1, Int::plus)
                }
                at += length
            }
        }
        helper.runAfterDelay(at) { Ascension.forget(caster) }
        helper.runAfterDelay(at + 5) {
            println("TOWER IMITATES $name: ${powers.size} сил, нічого не дали: ${powers.filter { it !in works }}")
            val ours = AbilityGameTests.Errors.since(since).filter { e -> generateSequence(e.thrown) { it.cause }.flatMap { it.stackTrace.asSequence() }.any { "pathways.${name.lowercase()}." in it.className || "whitetower.abilities.Imitation" in it.className } }
            for (e in ours) wrong += "${e.message.formattedMessage}: ${e.thrown} @ ${e.thrown?.stackTrace?.firstOrNull { "me.vangoo" in it.className }}"
            if (wrong.isNotEmpty()) helper.fail("$name: " + wrong.joinToString("\n"))
            scene.clear()
            helper.succeed()
        }
    }

    // ── The way it is meant to go ────────────────────────────────────────────

    /** A wild Beyonder uses a power; the Polymath takes it apart on the spot and answers with it. */
    @GameTest(maxTicks = 700, skyAccess = true, padding = 48)
    fun towerPolymathAnswersInKind(helper: GameTestHelper) {
        val seer = polymath(helper, 4, 3, "poly-wild")
        fun roll(): Mob = Creatures.spawn(helper.level, Creatures.creatureKey(modId("wild_beyonder")), helper.at(4, 10))!!
        var wild = roll()
        var tries = 0
        // A Tyrant's blow asks for rage first, and a copy of it that comes to nothing teaches nothing.
        while (wild.getAttached(Creatures.PERSONA)!!.let { it.sequence != 7 || it.pathway != "Sun" } && tries++ < 600) { wild.discard(); wild = roll() }
        helper.runAfterDelay(3) { wild.hurtServer(helper.level, helper.level.damageSources().playerAttack(seer), 1f) }
        var power: String? = null
        var placed = 0
        var solved = 0L
        for (t in 5L..560L) helper.runAfterDelay(t) {
            seer.health = seer.maxHealth
            wild.health = wild.maxHealth
            if (solved > 0) return@runAfterDelay
            turn(seer, wild.eyePosition)
            if (power == null) {
                val seen = Analysis.justSeen(seer).firstOrNull() ?: return@runAfterDelay
                if (Analysis.setBy(seer) == null && !performed(seer, ANALYSIS)) return@runAfterDelay
                power = seen
                return@runAfterDelay
            }
            if (Analysis.setBy(seer) == null) {
                helper.assertTrue(Library.of(seer)[power] == Degree.UNDERSTOOD, "$power після розбору: ${Library.of(seer)[power]}, поставлено $placed")
                solved = t
                helper.assertTrue(Analysis.sawThrough(seer.uuid, wild.uuid), "розгаданий не слабший")
                helper.assertTrue(Potency.edge(seer.uuid, wild.uuid) == 1 && Potency.edge(wild.uuid, seer.uuid) == -1, "Опір не зсунувся")
                helper.assertTrue(Potency.guard(seer, wild.uuid, power!!) <= 0.75, "його сили б'ють як били")
                helper.assertTrue(power in Library.ready(seer) && copy(seer, power!!) != null, "зрозуміла сила не напоготові: ${Library.ready(seer)}")
                Restraints.release(seer)
                Imitation.fate(seer, null)
                // A blow would knock it out of the hands (that has a test of its own), and one already on its way lands later; and
                // whoever has run far off is out of its reach.
                wild.setNoAi(true)
                wild.snapTo(seer.x, seer.y, seer.z + 6)
                helper.runAfterDelay(40) {
                    turn(seer, wild.position().add(0.0, 0.3, 0.0))
                    helper.assertTrue(performed(seer, IMITATION), "не повторити щойно побаченого")
                    helper.runAfterDelay(60) {
                        helper.assertTrue(Library.practice(seer, power!!) > 0, "проба нічого не навчила: $power; приціл ${seer.pick(20.0, 1f, false).let { "${it.type} ${it.location.subtract(seer.position())}" }}, дикий ${wild.position().subtract(seer.position())}, здоров'я ${seer.health}, удар ${seer.lastHurtByMob}, час ${helper.level.overworldClockTime}")
                        wild.discard()
                        done(helper, seer)
                    }
                }
            } else if (t % 5 == 0L) Analysis.place(seer, placed++ % Puzzle.pieces(power!!))
        }
    }

    /** What is set stays for the next time, and what is set at once is not believed. */
    @GameTest(maxTicks = 400, skyAccess = true)
    fun towerPolymathKeepsThePieces(helper: GameTestHelper) {
        val seer = polymath(helper, 4, 3, "poly-keeps")
        val singer = beyonder(helper, 4, 7, "Sun", 9, "poly-singer")
        helper.runAfterDelay(2) { turn(seer, singer.eyePosition); turn(singer, seer.eyePosition); helper.assertTrue(performed(singer, SINGING), "не співає") }
        helper.runAfterDelay(4) {
            helper.assertTrue(performed(seer, ANALYSIS), "купки немає")
            for (i in 0 until Puzzle.pieces(SINGING)) Analysis.place(seer, i)
        }
        helper.runAfterDelay(8) { helper.assertTrue(Analysis.setBy(seer) == 0, "шматки стали, доки знак ще летів: ${Analysis.setBy(seer)}") }
        helper.runAfterDelay(28) {
            val set = Analysis.setBy(seer)!!.countOneBits()
            helper.assertTrue(set in 1..2, "за мить стало шматків: $set")
            // Let go.
            helper.assertTrue(!performed(seer, ANALYSIS), "відпущено, а вийшло")
        }
        helper.runAfterDelay(30) {
            helper.assertTrue(Analysis.setBy(seer) == null, "розбір триває")
            helper.assertTrue(Library.pieces(seer, SINGING) != 0, "складене зникло")
            helper.assertTrue(Library.of(seer)[SINGING] == Degree.SEEN, "ступінь: ${Library.of(seer)[SINGING]}")
            done(helper, seer, singer)
        }
    }

    /** What looks back is paid for at the end, and not if one averts one's eyes. */
    @GameTest(maxTicks = 400, skyAccess = true)
    fun towerPolymathIsLookedAt(helper: GameTestHelper) {
        val seer = polymath(helper, 4, 3, "poly-watched")
        val judge = beyonder(helper, 4, 7, "Sun", 3, "poly-great")
        fun loss() = AbilityServices.beyonders.of(seer.uuid)!!.sanityLoss.scale
        val before = loss()
        fun round(at: Long, act: () -> Unit) {
            helper.runAfterDelay(at) { turn(seer, judge.eyePosition); turn(judge, seer.eyePosition); AbilityServices.scheduling.stopAll(judge.uuid); performed(judge, SINGING) }
            helper.runAfterDelay(at + 2) { helper.assertTrue(performed(seer, ANALYSIS), "купки немає") }
            helper.runAfterDelay(at + 4) { act() }
        }
        round(2) { Analysis.place(seer, -1) }
        helper.runAfterDelay(12) {
            helper.assertTrue(Analysis.setBy(seer) == null, "очі відведено, а розбір триває")
            helper.assertTrue(loss() == before, "відвернутися коштувало глузду")
        }
        round(60) { for (i in 0 until Puzzle.pieces(SINGING)) Analysis.place(seer, i) }
        helper.runAfterDelay(120) {
            helper.assertTrue(Library.of(seer)[SINGING] == Degree.UNDERSTOOD, "ступінь: ${Library.of(seer)[SINGING]}")
            helper.assertTrue(loss() > before, "знання про вищого нічого не коштувало")
        }
        var studied = false
        // One so high may well withstand it, more than once.
        for (t in 121L..200L) helper.runAfterDelay(t) { if (!studied) { turn(seer, judge.eyePosition); studied = performed(seer, "whitetower_deduction") } }
        helper.runAfterDelay(202) {
            helper.assertTrue(Deduction.caughtBy(seer) >= 1, "розгадана сила не дала доказу: ${Deduction.caughtBy(seer)}")
            done(helper, seer, judge)
        }
    }

    /** A Characteristic in the hand is taken apart at leisure. */
    @GameTest(maxTicks = 200, skyAccess = true)
    fun towerPolymathReadsACharacteristic(helper: GameTestHelper) {
        val seer = polymath(helper, 4, 3, "poly-calm")
        seer.setItemInHand(InteractionHand.MAIN_HAND, me.vangoo.mysteries.item.ModItems.potionOf(ModPathways.byName("Sun")!!, Sequence(9)))
        helper.runAfterDelay(2) {
            helper.assertTrue(performed(seer, ANALYSIS), "зілля не розібрати")
            repeat(6) { Analysis.place(seer, it) }
        }
        helper.runAfterDelay(60) {
            helper.assertTrue(Library.of(seer).any { (id, degree) -> id.startsWith("sun_") && degree == Degree.UNDERSTOOD }, "нічого не зрозуміло: ${Library.of(seer).filterKeys { it.startsWith("sun_") }}")
            done(helper, seer)
        }
    }

    /** A blow knocks it out of the hands, for nothing; a mistake teaches; practice makes a master, and a master writes. */
    @GameTest(maxTicks = 400, skyAccess = true)
    fun towerPolymathLearnsByMistakes(helper: GameTestHelper) {
        val seer = polymath(helper, 4, 3, "poly-master")
        val beyonder = AbilityServices.beyonders.of(seer.uuid)!!
        Library.learn(seer, mapOf(LIGHT to Degree.UNDERSTOOD))
        val copy = Notebook.IMITATION_PREFIX + LIGHT
        val foe = helper.spawn(net.minecraft.world.entity.EntityTypes.HUSK, net.minecraft.core.BlockPos(4, 1, 7)).also { it.setNoAi(true) }
        turn(seer, foe.boundingBox.center)
        var full = 0
        helper.runAfterDelay(2) { full = beyonder.spirituality.current; helper.assertTrue(performed(seer, copy), "копії немає") }
        helper.runAfterDelay(8) { seer.hurtServer(helper.level, helper.level.damageSources().mobAttack(foe), 1f) }
        helper.runAfterDelay(60) {
            helper.assertTrue(beyonder.spirituality.current >= full, "вибите з рук коштувало духовності")
            helper.assertTrue(Library.practice(seer, LIGHT) == 0.0, "вибите з рук чогось навчило")
            Imitation.fate(seer, Mutation.CRUMBLED)
            helper.assertTrue(performed(seer, copy), "вдруге не складається")
        }
        helper.runAfterDelay(120) {
            helper.assertTrue(Library.practice(seer, LIGHT) > 0, "помилка не навчила")
            helper.assertTrue(beyonder.spirituality.current < full, "розсипане нічого не коштувало")
            seer.setItemInHand(InteractionHand.MAIN_HAND, ItemStack(Items.WRITABLE_BOOK))
            // There is nothing to write about yet: it is made as ever, and the book stays a book.
            Imitation.fate(seer, Mutation.CRUMBLED)
            helper.assertTrue(performed(seer, copy), "книга в руці завадила силі")
        }
        helper.runAfterDelay(180) {
            helper.assertTrue(seer.mainHandItem.item === Items.WRITABLE_BOOK, "написано про неопановане: ${seer.mainHandItem}")
            var more = 0
            while (!Library.practise(seer, LIGHT, 1)) if (++more > 40) throw AssertionError("не опанувати")
            helper.assertTrue(performed(seer, copy), "опанованого не написати")
        }
        helper.runAfterDelay(240) {
            val written = seer.mainHandItem.get(ModComponents.TREATISE)
            helper.assertTrue(written?.understood == LIGHT, "у книзі: $written")
            foe.discard()
            done(helper, seer)
        }
    }

    // ── The scene ────────────────────────────────────────────────────────────

    private fun polymath(helper: GameTestHelper, x: Int, z: Int, name: String) = beyonder(helper, x, z, "WhiteTower", 6, name)

    private fun beyonder(helper: GameTestHelper, x: Int, z: Int, pathway: String, sequence: Int, name: String): ServerPlayer {
        helper.floor()
        return helper.player(x, z, name).also { player ->
            Ascension.bestow(player, ModPathways.byName(pathway)!!, Sequence(sequence))
            AbilityServices.beyonders.of(player.uuid)!!.let { it.setSpirituality(Spirituality.full(it.maxSpirituality)) }
        }
    }

    private fun copy(player: ServerPlayer, power: String) = AbilityServices.beyonders.of(player.uuid)!!.abilityBy(AbilityIdentity.of(Notebook.IMITATION_PREFIX + power))

    private fun performed(player: ServerPlayer, power: String): Boolean {
        AbilityServices.cooldowns.forget(player.uuid)
        val report = AbilityRequests.cast(player, AbilityIdentity.of(power))
        println("TOWER POLYMATH $power $report")
        return (report as? CastReport.Performed)?.outcome.let { it != null && it !is AbilityOutcome.Failed }
    }

    private fun turn(player: LivingEntity, at: Vec3) {
        player.lookAt(EntityAnchorArgument.Anchor.EYES, at)
        player.yHeadRot = player.yRot
        player.yHeadRotO = player.yHeadRot
        player.xRotO = player.xRot
        player.yRotO = player.yRot
    }

    private fun done(helper: GameTestHelper, vararg players: ServerPlayer) {
        players.forEach { helper.level.server.playerList.remove(it) }
        helper.succeed()
    }

    private companion object {
        const val MAX = 9000
        const val TURN = 46
        const val ANALYSIS = "whitetower_analysis"
        const val IMITATION = "whitetower_imitation"
        const val SINGING = "sun_singing"
        const val LIGHT = "sun_holy_light_summoning"
        val hurt = HashMap<UUID, Float>()
        var listening = false

        fun listen() {
            if (listening) return
            listening = true
            ServerLivingEntityEvents.AFTER_DAMAGE.register { body, _, _, taken, _ -> hurt.merge(body.uuid, taken, Float::plus) }
        }
    }
}
