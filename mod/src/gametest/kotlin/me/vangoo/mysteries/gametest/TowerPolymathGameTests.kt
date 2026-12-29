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
import me.vangoo.mysteries.net.payload.TowerPayload.Trace
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.common.Notebook
import me.vangoo.mysteries.pathways.visionary.Slumber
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
                    // What was begun is cleared away only a tick after it is stopped, and a singer calls on nothing else.
                    AbilityServices.scheduling.stopAll(caster.uuid)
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
            } else if (t % 5 == 0L) Analysis.place(seer, placed++ % Trace.knots(power!!))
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
            for (i in 0 until Trace.knots(SINGING)) Analysis.place(seer, i)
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
        round(60) { for (i in 0 until Trace.knots(SINGING)) Analysis.place(seer, i) }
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
            Library.set(seer, LIGHT, 100)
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

    /** Alone one gets a quarter of the way; in a fight on, once a minute; and past the third quarter the real thing is to be seen again. */
    @GameTest(maxTicks = 400, skyAccess = true)
    fun towerPolymathLearnsInEarnest(helper: GameTestHelper) {
        val seer = polymath(helper, 4, 3, "poly-earnest")
        val copy = Notebook.IMITATION_PREFIX + LIGHT
        val all = Library.tries(LIGHT).toDouble()
        fun learnt() = Math.round(Library.practice(seer, LIGHT) * all).toInt()
        fun ready() { AbilityServices.cooldowns.forget(seer.uuid); AbilityServices.beyonders.of(seer.uuid)!!.let { it.setSpirituality(Spirituality.full(it.maxSpirituality)) }; Imitation.fate(seer, Mutation.CRUMBLED) }
        Library.learn(seer, mapOf(LIGHT to Degree.UNDERSTOOD))
        val foe = helper.spawn(net.minecraft.world.entity.EntityTypes.HUSK, net.minecraft.core.BlockPos(4, 1, 7)).also { it.setNoAi(true) }
        turn(seer, foe.boundingBox.center)
        helper.runAfterDelay(2) { ready(); helper.assertTrue(performed(seer, copy), "копії немає") }
        helper.runAfterDelay(130) {
            helper.assertTrue(learnt() == 2, "вправа навчила на ${learnt()} замість 2")
            seer.setLastHurtMob(foe)
            ready(); helper.assertTrue(performed(seer, copy), "вдруге не складається")
        }
        helper.runAfterDelay(200) {
            helper.assertTrue(learnt() == 2 + 2 * Library.LESSON, "бій навчив на ${learnt() - 2}")
            Library.set(seer, LIGHT, 40)
            seer.setLastHurtMob(foe)
            ready(); helper.assertTrue(performed(seer, copy), "втретє не складається")
        }
        helper.runAfterDelay(330) {
            helper.assertTrue(learnt() == (all * 0.4).toInt(), "другий урок за хвилину: ${learnt()}")
            Library.set(seer, LIGHT, 0)
            repeat(200) { Library.practise(seer, LIGHT, 1, lesson = false) }
            helper.assertTrue(Library.practice(seer, LIGHT) == 0.25, "наодинці вивчено ${Library.practice(seer, LIGHT)}")
            repeat(200) { Library.practise(seer, LIGHT, Library.LESSON) }
            helper.assertTrue(Library.practice(seer, LIGHT) == 0.75, "без оригіналу вивчено ${Library.practice(seer, LIGHT)}")
            helper.assertTrue(Library.seeks(seer, LIGHT), "оригінал нічого не дасть")
            Library.behold(seer, LIGHT)
            helper.assertTrue(Library.practice(seer, LIGHT) > 0.75 && !Library.seeks(seer, LIGHT), "оригінал не допоміг")
            var more = 0
            while (!Library.practise(seer, LIGHT, Library.LESSON)) if (++more > 40) throw AssertionError("не опанувати")
            foe.discard()
            done(helper, seer)
        }
    }

    // ── Powers that simply are ───────────────────────────────────────────────

    /** Out of the organ of a dead Beyonder, and into one's own: nothing else shows such a power, and there is room for one. */
    @GameTest(maxTicks = 800, skyAccess = true)
    fun towerPolymathDissectsTheDead(helper: GameTestHelper) {
        val seer = polymath(helper, 4, 3, "poly-knife")
        val clown = beyonder(helper, 4, 6, "Fool", 8, "poly-clown")
        val passives = ModPathways.byName("Fool")!!.let { path -> (9 downTo 8).flatMap(path::abilitiesFor) }.map { it.identity.id }.filter(Imitation::wearable)
        helper.assertTrue(AGILITY in passives, "у Клоуна немає спритності: $passives")
        var known = 0.0
        fun moves() = seer.getAttribute(Attributes.FALL_DAMAGE_MULTIPLIER)?.modifiers.orEmpty().any { AGILITY in it.id().path }
        fun worn() = AbilityServices.beyonders.of(seer.uuid)!!.abilities.map { it.identity.id }.filter { it.startsWith(Notebook.IMITATION_PREFIX) && Imitation.wearable(Notebook.source(it)) }
        var at = 2L
        fun later(ticks: Int, act: () -> Unit) { at += ticks; helper.runAfterDelay(at, act) }
        later(2) {
            turn(seer, clown.eyePosition)
            helper.assertTrue(!performed(seer, ANALYSIS), "живого й вільного розітнуто")
            clown.hurtServer(helper.level, helper.level.damageSources().genericKill(), 1e6f)
            helper.assertTrue(!clown.isAlive, "Клоун живий")
        }
        for ((n, _) in passives.withIndex()) {
            later(30) {
                turn(seer, clown.position().add(0.0, 0.2, 0.0))
                helper.assertTrue(performed(seer, ANALYSIS), "тіло не розтинається, знято сил: $n")
                for (i in 0 until 6) Analysis.place(seer, i)
            }
            later(70) {
                helper.assertTrue(Analysis.setBy(seer) == null, "розтин не скінчився")
                helper.assertTrue(passives.count { Library.of(seer)[it] == Degree.UNDERSTOOD } == n + 1, "з тіла вийнято не по одній: ${Library.of(seer)}")
                helper.assertTrue(worn().size == 1, "вживлено: ${worn()}")
            }
        }
        later(30) {
            turn(seer, clown.position().add(0.0, 0.2, 0.0))
            helper.assertTrue(!performed(seer, ANALYSIS), "у тілі ще щось є")
            // Three quarters of the way the same body has something to say again.
            Library.set(seer, AGILITY, 75)
            helper.assertTrue(performed(seer, ANALYSIS), "удруге сили не роздивитись")
            for (i in 0 until 6) Analysis.place(seer, i)
        }
        later(70) {
            known = Library.practice(seer, AGILITY)
            helper.assertTrue(known > 0.75, "удруге побачене нічого не дало: $known")
            if (AGILITY !in Library.worn(seer)) Library.hold(seer, AGILITY)
            helper.assertTrue(worn() == listOf(Notebook.IMITATION_PREFIX + AGILITY), "вживлено не ту: ${worn()}")
            helper.assertTrue(Library.ready(seer).none(Imitation::wearable), "пасивна сила серед готових")
        }
        later(110) {
            helper.assertTrue(moves(), "вживлена сила не діє")
            Imitation.slip(seer)
        }
        later(25) {
            helper.assertTrue(!moves(), "сила збилась, а діє")
            helper.assertTrue(Library.practice(seer, AGILITY) > known, "збій нічого не навчив")
        }
        later(230) {
            helper.assertTrue(moves(), "сила не повернулась")
            // Out of the game and back: what is worn is worn still, and is not put in anew.
            val self = AbilityServices.beyonders.of(seer.uuid)!!
            AbilityServices.passives.deactivate(seer)
            helper.assertTrue(!moves(), "гравець вийшов, а сила діє")
            self.remove(AbilityIdentity.of(Notebook.IMITATION_PREFIX + AGILITY))
            AbilityServices.passives.activate(seer)
            helper.assertTrue(moves(), "після повернення вживлена сила мовчить")
            Library.hold(seer, AGILITY)
            helper.assertTrue(!moves() && worn().isEmpty(), "вийнята сила лишилась: ${worn()}")
            done(helper, seer, clown)
        }
    }

    /** The living give theirs up too, if they cannot stir: first what they use, and then what they only have. */
    @GameTest(maxTicks = 200, skyAccess = true, padding = 48)
    fun towerPolymathOpensTheBound(helper: GameTestHelper) {
        val seer = polymath(helper, 4, 3, "poly-bound")
        fun roll(): Mob = Creatures.spawn(helper.level, Creatures.creatureKey(modId("wild_beyonder")), helper.at(4, 6))!!
        var wild = roll()
        var tries = 0
        while (wild.getAttached(Creatures.PERSONA)!!.pathway != "Visionary" && tries++ < 600) { wild.discard(); wild = roll() }
        wild.setNoAi(true)
        val active = ModPathways.byName("Visionary")!!.let { path -> (0..9).flatMap(path::abilitiesFor) }.map { it.identity.id }.filter(Imitation::copyable)
        helper.runAfterDelay(3) {
            Library.learn(seer, active.associateWith { Degree.UNDERSTOOD })
            turn(seer, wild.boundingBox.center)
            helper.assertTrue(performed(seer, ANALYSIS), "нерухоме тіло не розтинається")
            for (i in 0 until 6) Analysis.place(seer, i)
        }
        helper.runAfterDelay(80) {
            helper.assertTrue(Library.worn(seer).singleOrNull()?.startsWith("visionary_") == true, "вживлено: ${Library.worn(seer)}")
            helper.assertTrue(wild.isAlive, "розтин убив")
            wild.discard()
            done(helper, seer)
        }
    }

    /** Whoever sleeps cannot stir either, in a bed or put to sleep where they stood, and the gaze finds them wherever it falls on the body. */
    @GameTest(maxTicks = 200, skyAccess = true, padding = 48)
    fun towerPolymathOpensTheSleeping(helper: GameTestHelper) {
        val seer = polymath(helper, 4, 2, "poly-night")
        val hypnotised = beyonder(helper, 3, 5, "Tyrant", 5, "poly-hypno")
        val abed = beyonder(helper, 6, 5, "Tyrant", 5, "poly-abed")
        val head = net.minecraft.core.BlockPos.containing(helper.at(6, 5))
        for ((at, part) in listOf(head to "head", head.north() to "foot"))
            helper.level.server.commands.performPrefixedCommand(helper.level.server.createCommandSourceStack().withLevel(helper.level), "setblock ${at.x} ${at.y} ${at.z} minecraft:white_bed[part=$part,facing=south]")
        hypnotised.yBodyRot = 0f
        helper.runAfterDelay(3) {
            Slumber.fallAsleep(hypnotised)
            abed.startSleeping(head)
            Library.learn(seer, AbilityServices.beyonders.of(hypnotised.uuid)!!.abilities.map { it.identity.id }.filter(Imitation::copyable).associateWith { Degree.UNDERSTOOD })
        }
        // Without a bed the feet stay where it stood, and at a yaw of nought the head is to the west; in a bed it is the head that is where the body is.
        val aims = listOf(0.1, 0.8, 1.6).map { "на землі, $it" to { hypnotised.position().add(-it, 0.2, 0.0) } } +
            listOf(-0.2, 0.6, 1.3).map { "у ліжку, $it" to { abed.position().add(0.0, 0.1, -it) } } +
            ("повз" to { seer.eyePosition.add(0.0, 0.5, 5.0) })
        aims.forEachIndexed { i, (what, at) ->
            helper.runAfterDelay(6L + i * 4) {
                turn(seer, at())
                helper.assertTrue(performed(seer, ANALYSIS) == (what != "повз"), "$what: погляд помилився")
            }
            helper.runAfterDelay(8L + i * 4) { AbilityServices.scheduling.stopAll(seer.uuid) }
        }
        helper.runAfterDelay(40) {
            turn(seer, hypnotised.position().add(-0.8, 0.2, 0.0))
            helper.assertTrue(performed(seer, ANALYSIS), "сплячий не розтинається")
            for (i in 0 until 6) Analysis.place(seer, i)
        }
        helper.runAfterDelay(120) {
            helper.assertTrue(Library.worn(seer).singleOrNull() in AbilityServices.beyonders.of(hypnotised.uuid)!!.abilities.map { it.identity.id }, "вживлено: ${Library.worn(seer)}")
            helper.assertTrue(hypnotised.isSleeping, "розтин розбудив")
            Slumber.wake(hypnotised)
            done(helper, seer, hypnotised, abed)
        }
    }

    /** Mastered ones live side by side, each at its price; of those still being learnt there is one. */
    @GameTest(maxTicks = 500, skyAccess = true)
    fun towerPolymathWearsMasteredTogether(helper: GameTestHelper) {
        val seer = polymath(helper, 4, 3, "poly-many")
        val beyonder = AbilityServices.beyonders.of(seer.uuid)!!
        val sight = "visionary_sharp_vision"
        val storm = "tyrant_illusory_scales"
        fun moves() = seer.getAttribute(Attributes.FALL_DAMAGE_MULTIPLIER)?.modifiers.orEmpty().any { AGILITY in it.id().path }
        fun worn() = beyonder.abilities.map { it.identity.id }.filter { it.startsWith(Notebook.IMITATION_PREFIX) && Imitation.wearable(Notebook.source(it)) }.map(Notebook::source).toSet()
        var hungry = false
        // Asked for here: asked for from inside a delayed step, it makes that step run twice.
        helper.onEachTick { if (hungry) beyonder.setSpirituality(Spirituality(0, beyonder.maxSpirituality)) }
        helper.runAfterDelay(2) {
            Library.set(seer, sight, 30)
            Library.set(seer, storm, 30)
            helper.assertTrue(worn() == setOf(storm), "дві неопановані разом: ${worn()}")
            Library.set(seer, AGILITY, 100)
            helper.assertTrue(worn() == setOf(storm, AGILITY), "опанована не стала поруч: ${worn()}")
            Library.hold(seer, sight)
            helper.assertTrue(worn() == setOf(sight, AGILITY), "неопанована не звільнила місця: ${worn()}")
            // Learnt to the end where it is, it leaves its place to the next.
            Library.set(seer, sight, 100)
            Library.hold(seer, storm)
            helper.assertTrue(worn() == setOf(sight, AGILITY, storm), "разом: ${worn()}")
            helper.assertTrue(Library.worn(seer).size == 3, "на полиці: ${Library.worn(seer)}")
        }
        helper.runAfterDelay(110) {
            helper.assertTrue(moves(), "опанована сила не діє")
            Imitation.slip(seer)
        }
        helper.runAfterDelay(135) {
            helper.assertTrue(moves(), "збій неопанованої зачепив опановану")
            helper.assertTrue(Library.practice(seer, storm) > 0.3, "збою не було")
            Library.hold(seer, storm)
            helper.assertTrue(worn() == setOf(sight, AGILITY), "вийнято не ту: ${worn()}")
            // With nothing to feed on, even these fall silent.
            hungry = true
        }
        helper.runAfterDelay(200) {
            helper.assertTrue(!moves(), "сила живе без духовності")
            done(helper, seer)
        }
    }

    /** Every passive power of every pathway bears being worn by a stranger, and by the end all of them at once. */
    @GameTest(maxTicks = 3600, skyAccess = true)
    fun towerPolymathWearsThemAll(helper: GameTestHelper) {
        AbilityGameTests.Errors.install()
        val since = AbilityGameTests.Errors.mark()
        val seer = polymath(helper, 4, 3, "poly-wears")
        val all = ModPathways.all.flatMap { path -> (0..9).flatMap(path::abilitiesFor) }.map { it.identity.id }.distinct().filter(Imitation::wearable)
        println("TOWER WEARS ${all.size}: $all")
        helper.assertTrue(all.size > 15, "мало пасивних сил: $all")
        val wrong = mutableListOf<String>()
        for ((n, power) in all.withIndex()) {
            helper.runAfterDelay(2L + n * 125) {
                val beyonder = AbilityServices.beyonders.of(seer.uuid)!!
                beyonder.setSpirituality(Spirituality.full(beyonder.maxSpirituality))
                seer.health = seer.maxHealth
                // Mastered, it does not slip.
                Library.set(seer, power, 100)
                if (Library.worn(seer).size != n + 1 || Library.worn(seer).last() != power) wrong += "$power не вживлено"
            }
            helper.runAfterDelay(2L + n * 125 + 110) {
                seer.invulnerableTime = 0
                seer.hurtServer(helper.level, helper.level.damageSources().generic(), 1f)
            }
        }
        helper.runAfterDelay(2L + all.size * 125) {
            for (e in AbilityGameTests.Errors.since(since)) if ("whitetower_imitated" in e.message.formattedMessage) wrong += "${e.message.formattedMessage}: ${e.thrown}"
            if (wrong.isNotEmpty()) helper.fail(wrong.joinToString("\n"))
            done(helper, seer)
        }
    }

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
        const val AGILITY = "fool_agility"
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
