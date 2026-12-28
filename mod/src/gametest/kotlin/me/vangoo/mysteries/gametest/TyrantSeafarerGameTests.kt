package me.vangoo.mysteries.gametest

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.Ability
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.CastReport
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.event.EvidenceLog
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.tyrant.Film
import me.vangoo.mysteries.pathways.tyrant.Soaked
import me.vangoo.mysteries.pathways.tyrant.abilities.WaterControl
import me.vangoo.mysteries.pathways.whitetower.Scenes
import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.GameType
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.CandleBlock
import net.minecraft.world.phys.Vec3
import kotlin.math.atan2

/** The Tyrant at Seq. 7 as the server has it: the wave, the film, living water, the compass and the sure hand. The look is `Tyrant*ClientGameTest`. */
class TyrantSeafarerGameTests {

    /** Rolls to a wall and dashes what it has carried; candles go out, a torch is washed away, a stone stays. */
    @GameTest(maxTicks = 110, skyAccess = true, padding = 64)
    fun waveCarriesAndDashes(helper: GameTestHelper) {
        val sailor = seafarer(helper, 0, 4)
        for (z in -1..9) for (y in 1..4) helper.setBlock(12, y, z, Blocks.STONE)
        helper.setBlock(6, 1, 5, Blocks.TORCH)
        helper.setBlock(7, 1, 3, Blocks.CANDLE.defaultBlockState().setValue(CandleBlock.LIT, true))
        val husk = helper.spawn(EntityTypes.HUSK, BlockPos(5, 1, 4))
        val (full, from) = husk.health to husk.x
        var far = 0.0
        helper.onEachTick { far = maxOf(far, husk.x - from) }
        run(helper, 90, mapOf(
            2 to { performed(helper, sailor, WATER, WaterControl.WAVE) },
            80 to {
                helper.assertTrue(full - husk.health >= 5, "хвиля мала вдарити й добити об стіну: ${full - husk.health}")
                helper.assertTrue(far > 4.5, "хвиля не віднесла: $far")
                helper.assertTrue(Soaked.isWet(husk), "хаск сухий")
                helper.assertTrue(helper.getBlockState(BlockPos(6, 1, 5)).isAir, "смолоскип не змило")
                helper.assertTrue(!helper.getBlockState(BlockPos(7, 1, 3)).getValue(CandleBlock.LIT), "свічка горить")
                helper.assertTrue(helper.getBlockState(BlockPos(12, 1, 4)).`is`(Blocks.STONE), "стіни немає")
            },
        )) { husk.discard(); done(helper, sailor) }
    }

    /** Behind a pillar it is dry; one step aside it is not. And nothing is washed away by one who may not build. */
    @GameTest(maxTicks = 110, skyAccess = true, padding = 40)
    fun wavePartsRoundAPillar(helper: GameTestHelper) {
        val sailor = seafarer(helper, 0, 4)
        sailor.setGameMode(GameType.ADVENTURE)
        for (y in 1..3) helper.setBlock(6, y, 4, Blocks.STONE)
        helper.setBlock(5, 1, 6, Blocks.TORCH)
        val hidden = helper.spawn(EntityTypes.HUSK, BlockPos(7, 1, 4)).also { it.isNoAi = true }
        val open = helper.spawn(EntityTypes.HUSK, BlockPos(7, 1, 6)).also { it.isNoAi = true }
        val full = open.health
        run(helper, 90, mapOf(2 to { performed(helper, sailor, WATER, WaterControl.WAVE) }, 80 to {
            helper.assertTrue(hidden.health == full, "за стовпом дістало: ${full - hidden.health}")
            helper.assertTrue(open.health < full, "поруч зі стовпом не дістало")
            helper.assertTrue(helper.getBlockState(BlockPos(5, 1, 6)).`is`(Blocks.TORCH), "смолоскип змито без права будувати")
        })) { done(helper, sailor) }
    }

    /** Called again, the water falls, for nothing; only then does the cooldown run. */
    @GameTest(maxTicks = 80, skyAccess = true, padding = 40)
    fun waveIsLetGo(helper: GameTestHelper) {
        val sailor = seafarer(helper, 0, 4)
        val husk = helper.spawn(EntityTypes.HUSK, BlockPos(11, 1, 4)).also { it.isNoAi = true }
        val full = husk.health
        run(helper, 70, mapOf(
            2 to { performed(helper, sailor, WATER, WaterControl.WAVE) },
            24 to {
                val mine = AbilityServices.beyonders.of(sailor.uuid)!!
                val had = mine.spirituality.current
                val report = AbilityRequests.cast(sailor, WATER)
                helper.assertTrue(report is CastReport.Performed && report.outcome is AbilityOutcome.Awaiting, "воду не відпущено: $report")
                helper.assertTrue(mine.spirituality.current >= had, "відпустити воду коштувало духовності")
            },
            64 to {
                helper.assertTrue(husk.health == full, "розсіяна хвиля дійшла")
                val again = AbilityRequests.cast(sailor, WATER)
                helper.assertTrue(again !is CastReport.Performed, "відкату немає: $again")
            },
        )) { done(helper, sailor) }
    }

    /** With water near by it holds its whole time: the breath goes, the voice fails, and then it hurts. A heavy blow on its maker ends it. */
    @GameTest(maxTicks = 260, skyAccess = true, padding = 40)
    fun filmChokesAndSilences(helper: GameTestHelper) {
        val sailor = seafarer(helper, 1, 4)
        helper.setBlock(1, 0, 7, Blocks.WATER)
        val singer = helper.player(6, 4, "tyrant-singer").also { Ascension.bestow(it, ModPathways.byName("Sun")!!, Sequence(9)); it.setOnGround(true) }
        val villager = helper.spawn(EntityTypes.VILLAGER, BlockPos(6, 1, 1)).also { it.isNoAi = true }
        val full = villager.health
        run(helper, 230, mapOf(
            2 to { turn(sailor, singer.eyePosition); performed(helper, sailor, WATER, WaterControl.FILM) },
            40 to {
                helper.assertTrue(Film.covers(singer), "плівка не лягла")
                helper.assertTrue(singer.airSupply < singer.maxAirSupply - 30, "повітря не тане: ${singer.airSupply}")
                val report = cast(singer, AbilityIdentity.of("sun_singing"))
                helper.assertTrue(report === CastReport.Voiceless, "співак співає: $report")
                sailor.invulnerableTime = 0
                sailor.hurtServer(helper.level, helper.level.damageSources().generic(), 8f)
            },
            45 to {
                helper.assertTrue(!Film.covers(singer), "важкий удар не зірвав плівку")
                turn(sailor, villager.eyePosition)
                performed(helper, sailor, WATER, WaterControl.FILM)
            },
            190 to { helper.assertTrue(villager.health < full, "задуха не шкодить") },
            // 45, 17 ticks for it to get there, and 160 on the head.
            226 to { helper.assertTrue(!Film.covers(villager), "плівка не спала") },
        )) { Ascension.forget(singer); helper.level.server.playerList.remove(singer); done(helper, sailor) }
    }

    /** The dead do not breathe; fire near by boils it away; in water it is only water. */
    @GameTest(maxTicks = 140, skyAccess = true, padding = 40)
    fun filmYieldsToFireAndWater(helper: GameTestHelper) {
        val sailor = seafarer(helper, 1, 4)
        val husk = helper.spawn(EntityTypes.HUSK, BlockPos(6, 1, 7)).also { it.isNoAi = true }
        val warm = helper.spawn(EntityTypes.VILLAGER, BlockPos(6, 1, 1)).also { it.isNoAi = true }
        val wet = helper.spawn(EntityTypes.VILLAGER, BlockPos(6, 1, 4)).also { it.isNoAi = true }
        run(helper, 110, mapOf(
            2 to {
                turn(sailor, husk.eyePosition)
                val report = cast(sailor, WATER, WaterControl.FILM)
                helper.assertTrue(report is CastReport.Performed && report.outcome is AbilityOutcome.Failed, "мертвого душить: $report")
                turn(sailor, warm.eyePosition)
                performed(helper, sailor, WATER, WaterControl.FILM)
            },
            30 to { helper.assertTrue(Film.covers(warm), "плівка не лягла"); helper.setBlock(7, 1, 1, Blocks.FIRE) },
            40 to {
                helper.assertTrue(!Film.covers(warm), "вогонь не зняв плівки")
                turn(sailor, wet.eyePosition)
                performed(helper, sailor, WATER, WaterControl.FILM)
            },
            70 to { helper.assertTrue(Film.covers(wet), "друга плівка не лягла"); helper.setBlock(6, 1, 4, Blocks.WATER) },
            85 to { helper.assertTrue(!Film.covers(wet), "у воді плівка лишилась") },
        )) { done(helper, sailor) }
    }

    /** A sick body is washed, not at once but when the water has come up it; a healthy one's living water goes over the ground, with the fire and the traces. */
    @GameTest(maxTicks = 120, skyAccess = true, padding = 40)
    fun livingWaterWashes(helper: GameTestHelper) {
        val sailor = seafarer(helper, 3, 4)
        val fire = BlockPos(5, 1, 4)
        run(helper, 100, mapOf(
            2 to {
                sailor.health = 8f
                sailor.addEffect(MobEffectInstance(MobEffects.POISON, 400))
                sailor.addEffect(MobEffectInstance(MobEffects.WEAKNESS, 400))
                sailor.igniteForSeconds(5f)
                performed(helper, sailor, LIVING)
                helper.assertTrue(!sailor.isOnFire, "вогонь на тілі")
            },
            22 to {
                helper.assertTrue(!sailor.hasEffect(MobEffects.POISON) && !sailor.hasEffect(MobEffects.WEAKNESS), "отрута чи слабкість лишились")
                helper.assertTrue(sailor.hasEffect(MobEffects.REGENERATION), "не гоїть")
                sailor.removeEffect(MobEffects.REGENERATION)
                sailor.health = sailor.maxHealth
                helper.setBlock(fire, Blocks.FIRE)
                turn(sailor, helper.absolutePos(fire).let { Vec3(it.x + 0.2, it.y.toDouble(), it.z + 0.5) })
                helper.assertTrue(EvidenceLog.near(sailor.blockPosition(), 3).isNotEmpty(), "слідів і так немає")
                performed(helper, sailor, LIVING)
            },
            40 to {
                helper.assertTrue(helper.getBlockState(fire).isAir, "вогонь на землі горить")
                helper.assertTrue(EvidenceLog.near(helper.absolutePos(fire), 2).isEmpty(), "сліди не змито")
                helper.assertTrue(Scenes.washedNear(helper.level, sailor.position(), 6.0).isNotEmpty(), "змите місце забуто")
            },
        )) { done(helper, sailor) }
    }

    /** A plain compass takes the place in; from afar the wind goes there, and on the spot there is nowhere to go. */
    @GameTest(maxTicks = 60, skyAccess = true)
    fun compassRemembersThePlace(helper: GameTestHelper) {
        val sailor = seafarer(helper, 2, 4)
        val compass = ItemStack(Items.COMPASS)
        sailor.setItemInHand(InteractionHand.MAIN_HAND, compass)
        run(helper, 30, mapOf(
            2 to {
                performed(helper, sailor, MEMORY)
                val place = compass.get(DataComponents.LODESTONE_TRACKER)?.target()?.orElse(null)
                helper.assertTrue(place?.pos() == sailor.blockPosition(), "компас не запам'ятав: $place")
                val report = cast(sailor, MEMORY)
                helper.assertTrue(report is CastReport.Performed && report.outcome is AbilityOutcome.Failed, "вітер кудись дме з місця: $report")
                helper.at(12, 4).let { sailor.snapTo(it.x, it.y, it.z) }
                performed(helper, sailor, MEMORY)
                helper.assertTrue(AbilityServices.scheduling.isRunning(sailor.uuid, MEMORY), "вітру немає")
                helper.at(3, 4).let { sailor.snapTo(it.x, it.y, it.z) }
            },
            20 to { helper.assertTrue(!AbilityServices.scheduling.isRunning(sailor.uuid, MEMORY), "вітер дме й на місці") },
        )) { done(helper, sailor) }
    }

    /** The mark steps aside while the snowball flies, and is hit all the same; an ordinary hand misses. */
    @GameTest(maxTicks = 80, skyAccess = true, padding = 40)
    fun thrownThingsFindTheirMark(helper: GameTestHelper) {
        val sailor = seafarer(helper, 0, 4)
        val other = helper.player(0, 0, "tyrant-clumsy").also { it.setOnGround(true) }
        val husks = listOf(4, 0).map { z -> helper.spawn(EntityTypes.HUSK, BlockPos(12, 1, z)).also { it.isNoAi = true } }
        run(helper, 50, mapOf(
            2 to {
                for ((who, mark) in listOf(sailor, other).zip(husks)) {
                    turn(who, mark.eyePosition)
                    val ball = ItemStack(Items.SNOWBALL)
                    who.setItemInHand(InteractionHand.MAIN_HAND, ball)
                    ball.use(helper.level, who, InteractionHand.MAIN_HAND)
                }
            },
            4 to { for (mark in husks) mark.setPos(mark.x, mark.y, mark.z + if (mark === husks[0]) 1.8 else -1.8) },
            40 to {
                helper.assertTrue(husks[0].lastHurtByMob === sailor || husks[0].lastHurtByPlayer === sailor, "точна рука схибила")
                helper.assertTrue(husks[1].lastHurtByMob == null, "звичайна рука влучила теж")
            },
        )) { helper.level.server.playerList.remove(other); done(helper, sailor) }
    }

    // ── Helpers ─────────────────────────────────────────────────────────────

    private fun seafarer(helper: GameTestHelper, x: Int, z: Int): ServerPlayer {
        helper.floor()
        return helper.player(x, z, "seafarer-$x$z").also {
            Ascension.bestow(it, ModPathways.byName("Tyrant")!!, Sequence(7))
            it.setOnGround(true)
            turn(it, it.eyePosition.add(1.0, 0.0, 0.0))
        }
    }

    private fun turn(who: ServerPlayer, to: Vec3) {
        val way = to.subtract(who.eyePosition)
        val yaw = Math.toDegrees(atan2(-way.x, way.z)).toFloat()
        val pitch = Math.toDegrees(-atan2(way.y, way.horizontalDistance())).toFloat()
        who.yRot = yaw; who.yRotO = yaw; who.yHeadRot = yaw; who.yHeadRotO = yaw
        who.xRot = pitch; who.xRotO = pitch
    }

    private fun cast(who: ServerPlayer, power: AbilityIdentity, mode: String? = null): CastReport {
        val beyonder = AbilityServices.beyonders.of(who.uuid)!!
        beyonder.setSpirituality(Spirituality.full(beyonder.maxSpirituality))
        AbilityServices.cooldowns.forget(who.uuid)
        if (mode != null) check(AbilityServices.modes.select(who.uuid, beyonder.abilities.first { it.identity == power } as Ability, beyonder.sequence, mode)) { "немає режиму $mode" }
        return AbilityRequests.cast(who, power)
    }

    private fun performed(helper: GameTestHelper, who: ServerPlayer, power: AbilityIdentity, mode: String? = null) {
        val report = cast(who, power, mode)
        helper.assertTrue(report is CastReport.Performed && report.outcome is AbilityOutcome.Done, "$power не вдалось: $report ${(report as? CastReport.Performed)?.outcome}")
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

    private fun done(helper: GameTestHelper, player: ServerPlayer) {
        Ascension.forget(player)
        helper.level.server.playerList.remove(player)
        helper.succeed()
    }

    private companion object {
        val WATER = AbilityIdentity.of("tyrant_water_control")
        val LIVING = AbilityIdentity.of("tyrant_restorative_water")
        val MEMORY = AbilityIdentity.of("tyrant_sea_memory")
    }
}
