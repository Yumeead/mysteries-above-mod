package me.vangoo.mysteries.gametest

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.CastReport
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.creature.CreatureRegistries
import me.vangoo.mysteries.creature.CreatureSkill
import me.vangoo.mysteries.creature.Creatures
import me.vangoo.mysteries.creature.fits
import me.vangoo.mysteries.creature.release
import me.vangoo.mysteries.event.CreatureCast
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.tyrant.Anger
import me.vangoo.mysteries.pathways.tyrant.Blades
import me.vangoo.mysteries.pathways.tyrant.Film
import me.vangoo.mysteries.pathways.tyrant.Soaked
import me.vangoo.mysteries.pathways.tyrant.Song
import me.vangoo.mysteries.pathways.visionary.Psyche
import me.vangoo.domain.valueobjects.Spirituality
import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.core.BlockPos
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.level.block.Blocks

/** What creatures of the sea do with a Tyrant's powers, and what each of them is beaten by. */
class TyrantCreatureGameTests {

    // ── Seq. 9 and 8 ─────────────────────────────────────────────────────────

    /** The swell carries it to where the mark was, and strikes them there; a step aside, and it goes by. */
    @GameTest(maxTicks = 160, skyAccess = true, padding = PADDING)
    fun tyrantCreatureLunges(helper: GameTestHelper) {
        helper.floor()
        val beast = helper.creature("tyrant_murloc_9", 4, -4)
        val foe = helper.sturdy(4, 2)
        val from = beast.z
        run(helper, 120, mapOf(
            5 to { helper.use("sea_lunge", beast, foe) },
            45 to {
                helper.assertTrue(beast.z - from > 4, "хвиля не понесла: ${beast.z - from}")
                helper.assertTrue(lost(foe) > 0 && Soaked.isWet(foe), "ривок нікого не зачепив: ${lost(foe)}")
                foe.health = foe.maxHealth
                beast.setPos(helper.at(4, -4))
                helper.use("sea_lunge", beast, foe)
                foe.setPos(helper.at(0, 2))
            },
            90 to { helper.assertTrue(lost(foe) == 0f, "крок убік не врятував: ${lost(foe)}") },
        )) { done(helper, foe, beast) }
    }

    /** Scales take a share of every blow for a while, and a greater one in the water. */
    @GameTest(maxTicks = 200, skyAccess = true, padding = PADDING)
    fun tyrantCreatureRaisesScales(helper: GameTestHelper) {
        helper.floor()
        val beast = helper.creature("tyrant_siren_5", 4, 2)
        val foe = helper.sturdy(4, 5)
        val bare = struck(helper, beast, foe)
        helper.use("illusory_scales", beast, foe)
        val scaled = struck(helper, beast, foe)
        run(helper, 170, mapOf(
            5 to { helper.setBlock(4, 1, 2, Blocks.WATER) },
            20 to {
                val wet = struck(helper, beast, foe)
                helper.assertTrue(bare > scaled && scaled > wet, "луска: без неї $bare, на суші $scaled, у воді $wet")
                helper.assertTrue(beast.uuid in Restraints.slippery, "пута тримають її, як усіх")
                helper.setBlock(4, 1, 2, Blocks.AIR)
            },
            130 to { helper.assertTrue(struck(helper, beast, foe) == bare && beast.uuid !in Restraints.slippery, "луска не сховалась") },
        )) { done(helper, foe, beast) }
    }

    /** The fist is charged before everybody's eyes; whoever steps off at the last moment is not where it goes. */
    @GameTest(maxTicks = 120, skyAccess = true, padding = PADDING)
    fun tyrantCreatureStrikesInRage(helper: GameTestHelper) {
        helper.floor()
        val beast = helper.creature("tyrant_deep_diver_8", 4, 2)
        val foe = helper.sturdy(4, 4)
        val plain = beast.getAttributeValue(Attributes.ATTACK_DAMAGE)
        run(helper, 100, mapOf(
            3 to { helper.use("raging_blow", beast, foe) },
            10 to { helper.assertTrue(Anger.of(beast).charged, "кулак не наливається морем") },
            35 to {
                helper.assertTrue(lost(foe) > 0, "нищівний удар не дійшов")
                helper.assertTrue(Anger.of(beast).bits == 0, "гнів не згас")
                foe.health = foe.maxHealth
                helper.use("wrath", beast, foe)
                helper.assertTrue(Anger.of(beast).raging && beast.getAttributeValue(Attributes.ATTACK_DAMAGE) > plain, "лють не розпалилась")
                helper.use("raging_blow", beast, foe)
            },
            48 to { foe.setPos(helper.at(0, 1)) },
            70 to {
                helper.assertTrue(lost(foe) == 0f, "крок в останню мить не врятував: ${lost(foe)}")
                helper.assertTrue(Anger.of(beast).let { it.raging && !it.charged }, "удар загасив лють")
            },
        )) { done(helper, foe, beast) }
    }

    // ── Seq. 7 ───────────────────────────────────────────────────────────────

    /** The wave takes the foe and parts round its own kin. */
    @GameTest(maxTicks = 100, skyAccess = true, padding = PADDING)
    fun tyrantCreatureWaveSparesItsKin(helper: GameTestHelper) {
        helper.floor()
        val beast = helper.creature("tyrant_deep_diver_8", 4, -2)
        val kin = helper.creature("tyrant_murloc_9", 3, 2)
        val foe = helper.sturdy(4, 3)
        run(helper, 80, mapOf(3 to { helper.use("azure_wave", beast, foe) })) {
            helper.assertTrue(lost(foe) > 0 && Soaked.isWet(foe), "хвиля не дійшла")
            // The drowned burn under the sun, so it is not their health that tells.
            helper.assertTrue(!Soaked.isWet(kin) && kin.position().distanceTo(helper.at(3, 2)) < 1.0, "хвиля понесла свого: ${kin.position().subtract(helper.at(3, 2))}, ${lost(kin)}")
            done(helper, foe, beast, kin)
        }
    }

    /** A film closes over the head and lets go as its maker takes a heavy blow. */
    @GameTest(maxTicks = 100, skyAccess = true, padding = PADDING)
    fun tyrantCreatureWrapsAFilm(helper: GameTestHelper) {
        helper.floor()
        val beast = helper.creature("tyrant_deep_diver_8", 4, 0)
        val foe = helper.sturdy(4, 5)
        run(helper, 60, mapOf(
            3 to { helper.use("water_film", beast, foe) },
            30 to {
                helper.assertTrue(Film.covers(foe), "плівка не закрилась")
                helper.assertTrue(!helper.skill("water_film").fits(beast, foe), "кидає другу плівку поверх першої")
                beast.hurtServer(helper.level, helper.level.damageSources().playerAttack(foe), 12f)
                helper.assertTrue(!Film.covers(foe), "важкий удар не зняв плівки")
            },
        )) { done(helper, foe, beast) }
    }

    /** The trident goes after whoever has stepped aside, and the living water closes a wound little by little. */
    @GameTest(maxTicks = 170, skyAccess = true, padding = PADDING)
    fun tyrantCreatureThrowsAndHeals(helper: GameTestHelper) {
        helper.floor()
        val beast = helper.creature("tyrant_deep_diver_8", 4, -6)
        val foe = helper.sturdy(4, 5)
        run(helper, 140, mapOf(
            3 to { helper.use("precise_throw", beast, foe) },
            19 to { foe.setPos(helper.at(5, 5)) },
            40 to {
                helper.assertTrue(lost(foe) > 0, "тризуб схибив")
                beast.health = beast.maxHealth - 30
                helper.use("restorative_water", beast, foe)
            },
            75 to { helper.assertTrue(lost(beast).let { it < 30 && it > 18 }, "вода мала гоїти поволі: ще ${lost(beast)}") },
        )) {
            helper.assertTrue(lost(beast) < 20, "вода не загоїла: ще ${lost(beast)}")
            done(helper, foe, beast)
        }
    }

    // ── Seq. 6 ───────────────────────────────────────────────────────────────

    /** Three blades wind round the arms, and each goes to where the foe is as it leaves. */
    @GameTest(maxTicks = 90, skyAccess = true, padding = PADDING)
    fun tyrantCreatureLetsBladesGo(helper: GameTestHelper) {
        helper.floor()
        val beast = helper.creature("tyrant_siren_5", 4, -3)
        val foe = helper.sturdy(4, 4)
        val hits = ArrayList<Float>()
        run(helper, 70, mapOf(
            3 to { helper.use("windblades", beast, foe) },
            16 to { helper.assertTrue(Blades.of(beast) == 3, "на руках ${Blades.of(beast)} лез") },
        ), each = { if (lost(foe) > (hits.lastOrNull() ?: 0f)) hits += lost(foe) }) {
            helper.assertTrue(hits.size == 3, "влучило лез: ${hits.size} ($hits)")
            helper.assertTrue(Blades.of(beast) == 0, "леза лишились на руках")
            done(helper, foe, beast)
        }
    }

    /** A squall strikes whoever is near when the breath is let go, and not who has got away meanwhile. */
    @GameTest(maxTicks = 120, skyAccess = true, padding = PADDING)
    fun tyrantCreatureBreathesASquall(helper: GameTestHelper) {
        helper.floor()
        val beast = helper.creature("tyrant_siren_5", 4, 0)
        val foe = helper.sturdy(4, 3)
        run(helper, 90, mapOf(
            3 to { helper.use("pressure_wave", beast, foe) },
            30 to {
                helper.assertTrue(lost(foe) > 0, "шквал не вдарив")
                foe.health = foe.maxHealth
                foe.setPos(helper.at(4, 3))
                helper.use("pressure_wave", beast, foe)
            },
            36 to { foe.setPos(helper.at(4, 14)) },
        )) {
            helper.assertTrue(lost(foe) == 0f, "дістав і здалеку: ${lost(foe)}")
            done(helper, foe, beast)
        }
    }

    /** The curtain stands before it, drinks what is thrown, and falls upon whoever stays before it. */
    @GameTest(maxTicks = 180, skyAccess = true, padding = PADDING)
    fun tyrantCreatureRaisesACurtain(helper: GameTestHelper) {
        helper.floor()
        val beast = helper.creature("tyrant_siren_5", 4, -4)
        val foe = helper.sturdy(4, 3)
        run(helper, 150, mapOf(
            3 to { helper.use("water_curtain", beast, foe) },
            20 to {
                helper.assertTrue(!helper.skill("water_curtain").fits(beast, foe), "друга завіса поверх першої")
                val arrow = net.minecraft.world.entity.projectile.arrow.Arrow(helper.level, foe, net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.ARROW), null)
                val way = beast.boundingBox.center.subtract(arrow.position())
                arrow.shoot(way.x, way.y + 0.4, way.z, 2f, 0f)
                helper.level.addFreshEntity(arrow)
            },
            45 to { helper.assertTrue(lost(beast) == 0f, "стріла пройшла крізь завісу") },
            60 to { helper.assertTrue(lost(foe) == 0f, "завіса впала зарано") },
        )) {
            helper.assertTrue(lost(foe) > 0, "завіса не впала хвилею")
            helper.assertTrue(helper.skill("water_curtain").fits(beast, foe), "після завіси лишився слід")
            done(helper, foe, beast)
        }
    }

    // ── Seq. 5 ───────────────────────────────────────────────────────────────

    /** The whirl holds, as bonds one can open; whoever has left the spot meanwhile is not in it. */
    @GameTest(maxTicks = 100, skyAccess = true, padding = PADDING)
    fun tyrantCreatureBindsWithWind(helper: GameTestHelper) {
        helper.floor()
        val beast = helper.creature("tyrant_siren_5", 4, -2)
        val foe = helper.sturdy(4, 4)
        run(helper, 80, mapOf(
            3 to {
                helper.skill("wind_binding").release(beast, foe, foe.position().add(4.0, 0.0, 0.0), 1f)
                helper.assertTrue(!Restraints.isRestrained(foe), "вхопив того, хто відійшов")
                helper.use("wind_binding", beast, foe)
                helper.assertTrue(Restraints.isRestrained(foe) && Restraints.binderOf(foe) == beast.uuid, "вихор не тримає")
            },
            70 to { helper.assertTrue(!Restraints.isRestrained(foe), "вихор не відпустив") },
        )) { done(helper, foe, beast) }
    }

    /** The lightning finds who walks, and misses who leaps away as the thread rises. */
    @GameTest(maxTicks = 100, skyAccess = true, padding = PADDING)
    fun tyrantCreatureCallsLightning(helper: GameTestHelper) {
        helper.floor()
        val beast = helper.creature("tyrant_siren_5", 4, -4)
        val foe = helper.sturdy(4, 4)
        run(helper, 80, mapOf(
            3 to { helper.use("lightning_strike", beast, foe) },
            25 to {
                helper.assertTrue(lost(foe) > 0, "блискавка не впала")
                foe.health = foe.maxHealth
                helper.use("lightning_strike", beast, foe)
            },
            36 to { foe.setPos(helper.at(-3, 7)) },
        )) {
            helper.assertTrue(lost(foe) == 0f, "стрибок не врятував: ${lost(foe)}")
            done(helper, foe, beast)
        }
    }

    /** The rain of a deluge eats at whoever stays in it, and stops for whoever has walked out. */
    @GameTest(maxTicks = 200, skyAccess = true, padding = PADDING)
    fun tyrantCreaturePoursADeluge(helper: GameTestHelper) {
        helper.floor()
        val beast = helper.creature("tyrant_siren_5", 4, -5)
        val foe = helper.sturdy(4, 4)
        run(helper, 150, mapOf(
            3 to { helper.use("deluge", beast, foe) },
            34 to { helper.assertTrue(lost(foe) == 0f, "ллє, доки хмара ще збирається") },
            90 to {
                helper.assertTrue(lost(foe) > 0, "дощ не їсть")
                helper.assertTrue(!helper.skill("deluge").fits(beast, foe), "друга хмара над тим самим місцем")
                foe.setPos(helper.at(4, 14))
                foe.health = foe.maxHealth
            },
        )) {
            helper.assertTrue(lost(foe) == 0f, "їсть і поза зливою: ${lost(foe)}")
            done(helper, foe, beast)
        }
    }

    /** The siren sings by the rule of five waves: the third works and the fifth leads the feet. It does nothing else meanwhile, and a heavy blow ends it. */
    @GameTest(maxTicks = 260, skyAccess = true, padding = PADDING)
    fun tyrantCreatureSirenSings(helper: GameTestHelper) {
        helper.floor()
        val siren = helper.creature("tyrant_siren_5", 4, -4)
        val foe = helper.sturdy(4, 4)
        val mind = Creatures.mindOf(siren)!!
        run(helper, 240, mapOf(
            3 to { helper.use("charm", siren, foe) },
            60 to {
                helper.assertTrue(Song.of(siren) != null && mind.engrossed, "не співає або робить ще щось")
                helper.assertTrue(!Psyche.has(foe, Psyche.Mark.SONG), "забрала до п'ятої хвилі")
            },
            // 9 ticks of breath, and the fifth wave 80 after the first; a few more for the voice to come.
            108 to { helper.assertTrue(Psyche.has(foe, Psyche.Mark.SONG), "п'ята хвиля не веде") },
            112 to { siren.hurtServer(helper.level, helper.level.damageSources().playerAttack(foe), 3f) },
            115 to {
                helper.assertTrue(Song.of(siren) != null, "слабкий удар обірвав пісню")
                siren.invulnerableTime = 0
                siren.hurtServer(helper.level, helper.level.damageSources().playerAttack(foe), 20f)
            },
            120 to { helper.assertTrue(Song.of(siren) == null && !mind.engrossed, "важкий удар не обірвав") },
            150 to { helper.assertTrue(!Psyche.has(foe, Psyche.Mark.SONG), "ноги йдуть і без пісні") },
            // Water over its mouth, and there is no song.
            152 to { helper.use("charm", siren, foe) },
            160 to { Film.wrap(siren, foe, 100, 0f) },
            165 to { helper.assertTrue(Song.of(siren) == null, "співає крізь воду"); Film.takeOff(siren) },
        )) { done(helper, foe, siren) }
    }

    // ── Rules ────────────────────────────────────────────────────────────────

    /** Every technique of the kits says which of the player's powers it is, and there is such a power. */
    @GameTest(maxTicks = 20, skyAccess = true, padding = PADDING)
    fun tyrantCreatureNamesItsPowers(helper: GameTestHelper) {
        helper.floor()
        for (sequence in 9 downTo 5) {
            val kit = Creatures.kitFor(helper.level, "Tyrant", sequence)?.let { Creatures.kit(helper.level, it) } ?: throw AssertionError("немає набору $sequence")
            for (key in kit.skills.map { it.skill } + kit.reactions.map { it.skill }) {
                val skill = Creatures.skill(helper.level, key) ?: throw AssertionError("немає прийому $key")
                val power = skill.power ?: continue
                helper.assertTrue(ModPathways.ability(power) != null, "$key вказує на $power, якої немає")
            }
        }
        helper.succeed()
    }

    /** No flame takes a wet body, and none rises for a jump out of a torch while a Tyrant's rain falls on it. */
    @GameTest(maxTicks = 280, skyAccess = true, padding = PADDING)
    fun tyrantCreatureRainStopsAFlameJump(helper: GameTestHelper) {
        helper.floor()
        val (dry, wet) = listOf(3, 5).map { x -> helper.sturdy(x, -5).also { Ascension.bestow(it, ModPathways.byName("Fool")!!, Sequence(7)) } }
        helper.setBlock(4, 1, 5, Blocks.TORCH)
        val beast = helper.creature("tyrant_siren_5", 0, 8)
        fun jump(who: ServerPlayer): AbilityOutcome? {
            val beyonder = AbilityServices.beyonders.of(who.uuid)!!
            beyonder.setSpirituality(Spirituality.full(beyonder.maxSpirituality))
            AbilityServices.cooldowns.forget(who.uuid)
            who.yRot = 0f; who.yHeadRot = 0f; who.xRot = 5f
            return (AbilityRequests.cast(who, JUMP) as? CastReport.Performed)?.outcome
        }
        run(helper, 260, mapOf(
            3 to { Soaked.soak(wet) },
            5 to { helper.assertTrue(jump(wet) is AbilityOutcome.Failed, "мокрий стрибнув крізь полум'я") },
            // The cloud is called over somebody who stands by the torch.
            6 to { wet.setPos(helper.at(4, 6)); helper.use("deluge", beast, wet) },
            80 to { helper.assertTrue(jump(dry) is AbilityOutcome.Failed, "стрибнув до факела під зливою") },
            240 to { helper.assertTrue(jump(dry) is AbilityOutcome.Done, "полум'я не повернулось після зливи") },
        )) {
            Ascension.forget(wet)
            helper.level.server.playerList.remove(wet)
            done(helper, dry, beast)
        }
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private fun GameTestHelper.creature(id: String, x: Int, z: Int): Mob =
        (Creatures.spawn(level, Creatures.creatureKey(modId(id)), at(x, z)) ?: throw AssertionError("Не вдалося викликати $id")).also {
            // Without a will of its own it is still carried by its own water.
            it.goalSelector.removeAllGoals { true }
            it.targetSelector.removeAllGoals { true }
        }

    private fun GameTestHelper.sturdy(x: Int, z: Int): ServerPlayer = player(x, z).also {
        it.addEffect(MobEffectInstance(MobEffects.HEALTH_BOOST, 1000, 19))
        it.health = it.maxHealth
    }

    private fun GameTestHelper.skill(name: String): CreatureSkill =
        Creatures.skill(level, ResourceKey.create(CreatureRegistries.SKILL, modId("tyrant/$name")))!!

    private fun GameTestHelper.use(name: String, caster: LivingEntity, target: LivingEntity) = skill(name).release(caster, target, target.position(), 1f)

    private fun struck(helper: GameTestHelper, beast: Mob, by: ServerPlayer): Float {
        beast.health = beast.maxHealth
        beast.invulnerableTime = 0
        beast.hurtServer(helper.level, helper.level.damageSources().playerAttack(by), 10f)
        beast.deltaMovement = net.minecraft.world.phys.Vec3.ZERO
        return lost(beast).also { beast.health = beast.maxHealth }
    }

    private fun lost(body: LivingEntity): Float = body.maxHealth - body.health

    private fun run(helper: GameTestHelper, length: Int, at: Map<Int, () -> Unit>, each: () -> Unit = {}, then: () -> Unit) {
        var now = 0
        helper.onEachTick {
            now++
            if (now > length) return@onEachTick
            each()
            at[now]?.invoke()
            if (now == length) then()
        }
    }

    private fun done(helper: GameTestHelper, player: ServerPlayer, vararg bodies: Mob) {
        bodies.forEach { it.discard() }
        Ascension.forget(player)
        helper.level.server.playerList.remove(player)
        helper.succeed()
    }

    private companion object {
        const val PADDING = 40
        val JUMP = AbilityIdentity.of("fool_flame_jump")
    }
}
