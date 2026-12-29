package me.vangoo.mysteries.gametest

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.CastReport
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.net.payload.CommonShape.Aura
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.common.SoulWard
import me.vangoo.mysteries.pathways.common.soul.Auras
import me.vangoo.mysteries.pathways.common.soul.Contemplation
import me.vangoo.mysteries.pathways.common.soul.Soul
import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.core.BlockPos
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items

/** The soul as the server has it: contemplation, what an aura says and to whom, and a blow at a layer. The look is `Soul*ClientGameTest`. */
class SoulGameTests {

    /** Three seconds of stillness, and spirituality comes back three times as fast; a step, a thing in the hand or a wound ends it. */
    @GameTest(maxTicks = 260, skyAccess = true, padding = 40)
    fun soulContemplationGathersTheSpirit(helper: GameTestHelper) {
        val sits = beyonder(helper, 2, 2, "Tyrant", 7)
        val stands = beyonder(helper, 5, 2, "Tyrant", 7)
        val (a, b) = listOf(sits, stands).map { AbilityServices.beyonders.of(it.uuid)!! }
        var before = 0 to 0
        run(helper, 240, mapOf(
            1 to { listOf(a, b).forEach { it.setSpirituality(Spirituality.of(0, it.maxSpirituality)) }; sits.isShiftKeyDown = true },
            40 to { helper.assertTrue(Contemplation.of(sits).stage == 1, "ще не вмостився: ${Contemplation.of(sits).stage}") },
            65 to { helper.assertTrue(Contemplation.of(sits).stage == 2, "дух не збирається"); before = a.spirituality.current to b.spirituality.current },
            145 to {
                val (mine, theirs) = a.spirituality.current - before.first to b.spirituality.current - before.second
                helper.assertTrue(theirs > 0 && mine >= theirs * 2.4 && mine <= theirs * 3.6, "духовність: $mine проти $theirs")
            },
            175 to { helper.assertTrue(Contemplation.of(sits).stage == 3, "зір не відкрився"); sits.yRot += 40f },
            178 to { helper.assertTrue(Contemplation.of(sits).stage == 3, "поворот голови обірвав"); sits.hurtServer(helper.level, helper.level.damageSources().magic(), 1f) },
            179 to { helper.assertTrue(Contemplation.of(sits).stage == 0, "рана не обірвала") },
            195 to { helper.assertTrue(Contemplation.of(sits).stage == 1, "не почав знову"); sits.setPos(sits.x + 0.4, sits.y, sits.z) },
            197 to { helper.assertTrue(Contemplation.of(sits).stage == 0, "крок не обірвав") },
            215 to { helper.assertTrue(Contemplation.of(sits).stage == 1, "не почав утретє"); sits.setItemInHand(InteractionHand.MAIN_HAND, ItemStack(Items.STICK)) },
            217 to { helper.assertTrue(Contemplation.of(sits).stage == 0, "повна рука не обірвала"); helper.assertTrue(Contemplation.of(stands).stage == 0, "той, хто стоїть, споглядає") },
        )) { done(helper, sits, stands) }
    }

    /** A minute of it gives back a little sanity, and only once a day. */
    @GameTest(maxTicks = 2700, skyAccess = true, padding = 40)
    fun soulContemplationSoothesOnceADay(helper: GameTestHelper) {
        val sits = beyonder(helper, 2, 2, "Sun", 8)
        val beyonder = AbilityServices.beyonders.of(sits.uuid)!!
        beyonder.increaseSanityLoss(30)
        val start = beyonder.sanityLoss.scale
        run(helper, 2600, mapOf(
            1 to { sits.isShiftKeyDown = true },
            1190 to { helper.assertTrue(beyonder.sanityLoss.scale == start, "зарано: ${beyonder.sanityLoss}") },
            1230 to { helper.assertTrue(beyonder.sanityLoss.scale == start - Contemplation.SOLACE, "не заспокоїло: ${beyonder.sanityLoss}"); Contemplation.disturb(sits) },
            2500 to { helper.assertTrue(beyonder.sanityLoss.scale == start - Contemplation.SOLACE, "двічі за день: ${beyonder.sanityLoss}") },
        )) { done(helper, sits) }
    }

    /** The light says how one is, and where it hurts. */
    @GameTest(maxTicks = 40, skyAccess = true, padding = 40)
    fun soulAuraTellsWhereItHurts(helper: GameTestHelper) {
        val who = beyonder(helper, 2, 2, "Tyrant", 7)
        fun sees() = Auras.read(who, Auras.Sight(5, own = true))
        run(helper, 30, mapOf(
            2 to { sees().let { helper.assertTrue(it.life == 1f && it.troubles.isEmpty() && it.kind == Aura.Kind.LIVING, "здоровий: $it") } },
            3 to { who.health = who.maxHealth / 2; who.addEffect(MobEffectInstance(MobEffects.POISON, 200)); who.foodData.foodLevel = 3 },
            4 to { sees().let { helper.assertTrue(it.life in 0.4f..0.6f && it.troubles == setOf(Aura.Place.CHEST, Aura.Place.BELLY), "отруєний і голодний: $it") } },
            5 to { who.removeAllEffects(); who.foodData.foodLevel = 20; who.invulnerableTime = 0; who.hurtServer(helper.level, helper.level.damageSources().fall(), 3f) },
            6 to { helper.assertTrue(sees().troubles == setOf(Aura.Place.LEGS), "після падіння: ${sees()}"); who.health = who.maxHealth },
            7 to { helper.assertTrue(sees().troubles.isEmpty(), "зажило, а нога болить: ${sees()}") },
            8 to { helper.assertTrue(Auras.read(helper.spawn(EntityTypes.HUSK, BlockPos(5, 1, 5)), Auras.Sight(5, true)).kind == Aura.Kind.DEAD, "мумія жива") },
        )) { done(helper, who) }
    }

    /** The core: to a sight of one's own always, to the rest only two Sequences below. The mood: from Seq. 6. A Clown's mask hides both. */
    @GameTest(maxTicks = 40, skyAccess = true, padding = 40)
    fun soulAuraShowsTheCoreToWhoCanSeeIt(helper: GameTestHelper) {
        val who = beyonder(helper, 2, 2, "Fool", 7)
        val mask = AbilityIdentity.of("fool_expression_control")
        fun core(sequence: Int, own: Boolean) = Auras.read(who, Auras.Sight(sequence, own)).core != Aura.NO_CORE
        run(helper, 20, mapOf(
            2 to {
                helper.assertTrue(core(9, true), "власний зір не бачить осердя")
                helper.assertTrue(!core(6, false), "видно осердя того, хто на щабель нижче")
                helper.assertTrue(core(5, false), "не видно осердя того, хто на два щаблі нижче")
                helper.assertTrue(Auras.read(who, Auras.Sight(7, true)).mood == Aura.Mood.HIDDEN, "Посл. 7 читає почуття")
                helper.assertTrue(Auras.read(who, Auras.Sight(6, true)).mood == Aura.Mood.CALM, "спокою не видно")
                who.health = 3f
                helper.assertTrue(Auras.read(who, Auras.Sight(6, true)).mood == Aura.Mood.FEAR, "страху не видно")
                if (!AbilityServices.beyonders.isToggled(who.uuid, mask)) AbilityRequests.cast(who, mask)
            },
            4 to {
                helper.assertTrue(AbilityServices.beyonders.isToggled(who.uuid, mask), "маска не вдяглась")
                helper.assertTrue(!core(5, true) && Auras.read(who, Auras.Sight(5, true)).mood == Aura.Mood.HIDDEN, "маска не ховає")
            },
        )) { done(helper, who) }
    }

    /** Struck in the spirit, one loses some of it and the next power slips, once; a warded soul is not struck at all. */
    @GameTest(maxTicks = 60, skyAccess = true, padding = 40)
    fun soulStruckLosesItsHold(helper: GameTestHelper) {
        val who = beyonder(helper, 2, 2, "Tyrant", 7)
        val beyonder = AbilityServices.beyonders.of(who.uuid)!!
        val from = who.position().add(2.0, 0.0, 0.0)
        val power = AbilityIdentity.of("tyrant_sea_lunge")
        run(helper, 30, mapOf(
            2 to {
                SoulWard.protect(who.uuid, AbilityServices.scheduling.tick + 5)
                helper.assertTrue(!Soul.strike(who, Soul.Layer.SPIRIT, from) && beyonder.spirituality.isFull(), "оберіг не захистив")
            },
            10 to {
                helper.assertTrue(Soul.strike(who, Soul.Layer.SPIRIT, from), "не вразило")
                helper.assertTrue(beyonder.spirituality.current < beyonder.maxSpirituality, "духовність ціла")
                val first = AbilityRequests.cast(who, power)
                val second = AbilityRequests.cast(who, power)
                helper.assertTrue(first === CastReport.Slipped && second !== CastReport.Slipped, "сила мала вислизнути раз: $first, $second")
                Soul.strike(who, Soul.Layer.ASTRAL, from)
                helper.assertTrue(Soul.isShaken(who.uuid, Soul.Layer.ASTRAL) && !Soul.isShaken(who.uuid, Soul.Layer.MIND), "не той шар")
            },
        )) { done(helper, who) }
    }

    // ── Shared ───────────────────────────────────────────────────────────────

    private fun beyonder(helper: GameTestHelper, x: Int, z: Int, pathway: String, sequence: Int): ServerPlayer {
        helper.floor()
        return helper.player(x, z, "soul-$x$z").also {
            Ascension.bestow(it, ModPathways.byName(pathway)!!, Sequence(sequence))
            AbilityServices.beyonders.of(it.uuid)!!.let { b -> b.setSpirituality(Spirituality.full(b.maxSpirituality)) }
            it.health = it.maxHealth
            it.setOnGround(true)
        }
    }

    private fun run(helper: GameTestHelper, length: Int, at: Map<Int, () -> Unit>, then: () -> Unit) {
        var now = 0
        helper.onEachTick {
            now++
            if (now > length) return@onEachTick
            at[now]?.invoke()
            if (now == length) then()
        }
    }

    private fun done(helper: GameTestHelper, vararg players: ServerPlayer) {
        for (player in players) {
            Ascension.forget(player)
            helper.level.server.playerList.remove(player)
        }
        helper.succeed()
    }
}
