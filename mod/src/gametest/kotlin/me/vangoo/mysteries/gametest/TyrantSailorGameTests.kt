package me.vangoo.mysteries.gametest

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.CastReport
import me.vangoo.mysteries.ability.Fear
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.tyrant.Soaked
import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.core.BlockPos
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.MoverType
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.level.block.Blocks

/** The Tyrant at Seq. 9 as the server has it: the Sailor's body, the scales, the wet and the lunge. The look is `TyrantSailorClientGameTest`. */
class TyrantSailorGameTests {

    /** A swell towards a wall: the husk in the way is struck, carried and dashed, both it and the fire are wet. */
    @GameTest(maxTicks = 80, skyAccess = true, padding = 32)
    fun swellCarriesAndDashes(helper: GameTestHelper) {
        val sailor = sailor(helper, 1, 4, 9)
        for (z in 2..6) for (y in 1..3) helper.setBlock(8, y, z, Blocks.STONE)
        helper.setBlock(5, 1, 4, Blocks.FIRE)
        val husk = helper.spawn(EntityTypes.HUSK, BlockPos(3, 1, 4))
        val full = husk.health
        val from = sailor.x
        run(helper, 60, each = { sailor.follow() }, at = mapOf(
            2 to { cast(helper, sailor) },
            40 to {
                helper.assertTrue(full - husk.health >= 6, "хвиля мала вдарити й добити об стіну: ${full - husk.health}")
                helper.assertTrue(husk.x - from > 5, "хвиля не віднесла: ${husk.x - from}")
                helper.assertTrue(sailor.x - from > 3.5, "хвиля не везла самого моряка: ${sailor.x - from}")
                helper.assertTrue(Soaked.isWet(husk), "хаск сухий")
                helper.assertTrue(helper.getBlockState(BlockPos(5, 1, 4)).isAir, "вогонь горить")
            },
        )) { done(helper, sailor) }
    }

    /** With nothing in the way: about eight blocks, over a step on the road, and down on the ground at the end of it. */
    @GameTest(maxTicks = 90, skyAccess = true, padding = 32)
    fun swellGoesOverSteps(helper: GameTestHelper) {
        val sailor = sailor(helper, 0, 4, 9)
        for (x in 4..7) for (z in 2..6) helper.setBlock(x, 1, z, Blocks.STONE)
        val from = sailor.position()
        run(helper, 60, each = { sailor.follow() }, at = mapOf(2 to { cast(helper, sailor) }, 50 to {
            val went = sailor.x - from.x
            helper.assertTrue(went in 6.5..11.0, "проїхав $went бл.")
            helper.assertTrue(sailor.fallDistance < 1.5, "упав з ${sailor.fallDistance}")
        })) { done(helper, sailor) }
    }

    /** Under water one shoots much farther than a wave carries on land. */
    @GameTest(maxTicks = 80, skyAccess = true, padding = 64)
    fun swellShootsFarInWater(helper: GameTestHelper) {
        val sailor = sailor(helper, 1, 4, 9)
        val pool = { block: net.minecraft.world.level.block.Block -> for (x in 0..42) for (z in 2..6) for (y in 1..4) helper.setBlock(x, y, z, block) }
        pool(Blocks.WATER)
        sailor.setPos(helper.at(1, 4).add(0.0, 1.0, 0.0))
        val from = sailor.position()
        run(helper, 60, each = { sailor.doTick() }, at = mapOf(6 to { cast(helper, sailor) }, 50 to {
            val went = sailor.position().distanceTo(from)
            helper.assertTrue(went in 26.0..38.0, "проплив $went бл.")
        })) { pool(Blocks.AIR); done(helper, sailor) }
    }

    /** The same blow on land and in water; what comes from within is not lessened at all. */
    @GameTest(maxTicks = 60, skyAccess = true)
    fun scalesAreHarderInWater(helper: GameTestHelper) {
        val sailor = sailor(helper, 4, 4, 9)
        val foe = helper.spawn(EntityTypes.HUSK, BlockPos(1, 1, 1)).also { it.isNoAi = true }
        val sources = helper.level.damageSources()
        val land = lost(sailor) { sailor.hurtServer(helper.level, sources.mobAttack(foe), 10f) }
        val hunger = lost(sailor) { sailor.hurtServer(helper.level, sources.starve(), 5f) }
        for (x in 3..5) for (z in 3..5) helper.setBlock(x, 1, z, Blocks.WATER)
        helper.runAfterDelay(10) {
            sailor.doTick()
            helper.assertTrue(sailor.isInWater, "гравець не у воді")
            val water = lost(sailor) { sailor.hurtServer(helper.level, sources.mobAttack(foe), 10f) }
            helper.assertTrue(land in 9.0f..9.4f, "на суші мало бути 9.2: $land")
            helper.assertTrue(hunger in 4.9f..5.1f, "голод лускою не спинити: $hunger")
            helper.assertTrue(water in 7.8f..8.2f, "у воді мало бути 8: $water")
            done(helper, sailor)
        }
    }

    /** Seq. 5: the first crushing blow is halved and cracks the scales, the second is not. And the ascension has grown the body. */
    @GameTest(maxTicks = 60, skyAccess = true)
    fun scalesCrackOnce(helper: GameTestHelper) {
        val sailor = sailor(helper, 4, 4, 9)
        val hearts = sailor.maxHealth
        Ascension.bestow(sailor, ModPathways.byName("Tyrant")!!, Sequence(5))
        val foe = helper.spawn(EntityTypes.HUSK, BlockPos(1, 1, 1)).also { it.isNoAi = true }
        helper.runAfterDelay(25) {
            helper.assertTrue(sailor.maxHealth > hearts, "тіло не виросло з підвищенням: $hearts → ${sailor.maxHealth}")
            helper.assertTrue(sailor.getAttributeValue(Attributes.KNOCKBACK_RESISTANCE) > 0.49, "опір відкиданню лишився старим")
            val source = helper.level.damageSources().mobAttack(foe)
            val blow = sailor.maxHealth * 0.6f
            val first = lost(sailor) { sailor.hurtServer(helper.level, source, blow) }
            val second = lost(sailor) { sailor.hurtServer(helper.level, source, blow) }
            helper.assertTrue(first in blow * 0.39f..blow * 0.41f, "перший мав бути 40%: $first з $blow")
            helper.assertTrue(second in blow * 0.79f..blow * 0.81f, "другий мав бути 80%: $second з $blow")
            done(helper, sailor)
        }
    }

    /** Bonds with somebody at the other end hold a Sailor half as long, fear passes twice as fast; both as ever for another. */
    @GameTest(maxTicks = 90, skyAccess = true)
    fun slipperyAndSteady(helper: GameTestHelper) {
        val sailor = sailor(helper, 4, 4, 9)
        val other = helper.spawn(EntityTypes.HUSK, BlockPos(1, 1, 1)).also { it.isNoAi = true }
        val prey = helper.spawn(EntityTypes.HUSK, BlockPos(6, 1, 1)).also { it.isNoAi = true }
        run(helper, 80, at = mapOf(
            15 to {
                helper.assertTrue(Fear.ticks(sailor, 40) == 20 && Fear.ticks(prey, 40) == 40, "страх не вдвічі коротший")
                sailor.addEffect(MobEffectInstance(MobEffects.DARKNESS, 200))
                Restraints.hold(sailor, 40, other)
                Restraints.hold(prey, 40, other)
            },
            40 to {
                helper.assertTrue(!Restraints.isRestrained(sailor), "пута ще тримають моряка")
                helper.assertTrue(Restraints.isRestrained(prey), "звичайне тіло вислизнуло теж")
            },
            65 to {
                // The mock player does not tick, so all that is gone is what the body hurried away.
                val left = sailor.getEffect(MobEffects.DARKNESS)?.duration ?: 0
                helper.assertTrue(left in 100..170, "Темрява мала пришвидшитись: лишилось $left")
            },
        )) { done(helper, sailor) }
    }

    /** Wet for as long as it was told, and no fire keeps on it meanwhile. */
    @GameTest(maxTicks = 80, skyAccess = true)
    fun wetDoesNotBurnAndDries(helper: GameTestHelper) {
        helper.floor()
        val husk = helper.spawn(EntityTypes.HUSK, BlockPos(4, 1, 4)).also { it.isNoAi = true }
        run(helper, 60, at = mapOf(
            2 to { Soaked.soak(husk, 30) },
            5 to { husk.igniteForSeconds(5f) },
            10 to {
                helper.assertTrue(!husk.isOnFire, "мокрий горить")
                helper.assertTrue(husk.getAttached(Soaked.WET) == true, "не мокрий")
            },
            45 to { helper.assertTrue(!Soaked.isWet(husk), "не висох") },
        )) { helper.succeed() }
    }

    // ── Helpers ─────────────────────────────────────────────────────────────

    private fun sailor(helper: GameTestHelper, x: Int, z: Int, sequence: Int): ServerPlayer {
        helper.floor()
        return helper.player(x, z, "sailor-$x$z").also {
            Ascension.bestow(it, ModPathways.byName("Tyrant")!!, Sequence(sequence))
            it.setOnGround(true)
            it.yRot = -90f; it.yRotO = -90f; it.yHeadRot = -90f; it.yHeadRotO = -90f
        }
    }

    private fun cast(helper: GameTestHelper, sailor: ServerPlayer) {
        val beyonder = AbilityServices.beyonders.of(sailor.uuid)!!
        beyonder.setSpirituality(Spirituality.full(beyonder.maxSpirituality))
        val report = AbilityRequests.cast(sailor, AbilityIdentity.of("tyrant_sea_lunge"))
        helper.assertTrue(report is CastReport.Performed && report.outcome is AbilityOutcome.Done, "ривок не вдався: $report")
    }

    /** What the player's own client does with the speed the server gives it. */
    private fun ServerPlayer.follow() {
        move(MoverType.SELF, deltaMovement)
        deltaMovement = deltaMovement.multiply(0.6, 0.98, 0.6).add(0.0, -0.08, 0.0)
    }

    private fun lost(player: ServerPlayer, blow: () -> Unit): Float {
        player.health = player.maxHealth
        player.invulnerableTime = 0
        blow()
        return player.maxHealth - player.health
    }

    private fun run(helper: GameTestHelper, length: Int, each: () -> Unit = {}, at: Map<Int, () -> Unit>, then: () -> Unit) {
        var now = 0
        helper.onEachTick {
            now++
            if (now > length) return@onEachTick
            at[now]?.invoke()
            each()
            if (now == length) then()
        }
    }

    private fun done(helper: GameTestHelper, player: ServerPlayer) {
        Ascension.forget(player)
        helper.level.server.playerList.remove(player)
        helper.succeed()
    }
}
