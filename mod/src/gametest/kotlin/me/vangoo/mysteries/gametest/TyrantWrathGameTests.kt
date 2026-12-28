package me.vangoo.mysteries.gametest

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.CastReport
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.effect.EyeGlow
import me.vangoo.mysteries.effect.Eyes
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.tyrant.Anger
import me.vangoo.mysteries.pathways.tyrant.Soaked
import net.fabricmc.fabric.api.event.player.AttackEntityCallback
import net.fabricmc.fabric.api.event.player.UseItemCallback
import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.core.BlockPos
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks

/** The Tyrant at Seq. 8 as the server has it: how anger gathers and goes, what letting it out does, and what it forbids. The look is `TyrantWrathClientGameTest`. */
class TyrantWrathGameTests {

    /** From the very first blow, twice as fast from a wound taken; gone after ten seconds of peace. A Sailor has none. */
    @GameTest(maxTicks = 320, skyAccess = true)
    fun wrathGathersAndCools(helper: GameTestHelper) {
        val raging = tyrant(helper, 2, 4, 8)
        val sailor = tyrant(helper, 6, 4, 9)
        val foe = helper.spawn(EntityTypes.HUSK, BlockPos(4, 1, 1)).also { it.isNoAi = true }
        run(helper, 300, at = mapOf(
            3 to {
                helper.assertTrue(cast(raging, WRATH).let { it is CastReport.Performed && it.outcome is AbilityOutcome.Failed }, "лють без гніву")
                helper.assertTrue(!AbilityServices.cooldowns.isOnCooldown(raging.uuid, WRATH), "відмова поставила відкат")
                wound(foe, raging, 10f)
                helper.assertTrue(Anger.of(raging).stage == 0, "замало для гніву: ${Anger.of(raging)}")
                wound(raging, foe, 4f)
                wound(sailor, foe, 19f)
            },
            4 to {
                helper.assertTrue(Anger.of(raging).stage == 1, "10 завданої й близько 4 дістаної мали дати перший ступінь: ${Anger.of(raging)}")
                helper.assertTrue(Anger.of(sailor).bits == 0, "Моряк гнівається")
            },
            195 to { helper.assertTrue(Anger.of(raging).stage == 1, "гнів спав зарано") },
            290 to { helper.assertTrue(Anger.of(raging).stage == 0, "гнів не спав") },
        )) { done(helper, raging, sailor) }
    }

    /**
     * The fullest anger begins with a crushing blow: it takes one who stands out of the hand's reach, wets and throws them, and comes
     * again with the third blow after it. When it is over nothing of it is left on the body.
     */
    @GameTest(maxTicks = 330, skyAccess = true, padding = 32)
    fun wrathCrushesEveryThird(helper: GameTestHelper) {
        val raging = tyrant(helper, 1, 4, 8)
        val near = helper.spawn(EntityTypes.HUSK, BlockPos(3, 1, 4)).also { it.isNoAi = true }
        val far = helper.spawn(EntityTypes.HUSK, BlockPos(4, 1, 4)).also { it.getAttribute(Attributes.MOVEMENT_SPEED)!!.baseValue = 0.0 }
        helper.setBlock(4, 1, 5, Blocks.FIRE)
        val start = far.x
        val plain = raging.getAttributeValue(Attributes.ATTACK_DAMAGE)
        fun blow() { near.health = near.maxHealth; near.invulnerableTime = 0; near.snapTo(raging.x + 1.8, raging.y, raging.z); strike(raging, near) }
        run(helper, 310, each = { raging.doTick() }, at = mapOf(
            3 to { rouse(raging, near) },
            5 to {
                helper.assertTrue(Anger.of(raging).stage == 3, "гнів не повний: ${Anger.of(raging)}")
                helper.assertTrue(raging.getAttached(Eyes.GLOW) == EyeGlow.FURY, "очі не палають")
                near.health = near.maxHealth
                helper.assertTrue(cast(raging, WRATH).let { it is CastReport.Performed && it.outcome is AbilityOutcome.Done }, "лють не вийшла")
                helper.assertTrue(Anger.of(raging).let { it.raging && it.charged }, "повний гнів мав почати з нищівного")
                helper.assertTrue(raging.getAttributeValue(Attributes.ATTACK_DAMAGE) > plain + 2, "удар не сильніший")
            },
            25 to { blow() },
            40 to {
                helper.assertTrue(!Anger.of(raging).charged, "нищівний не витрачено")
                helper.assertTrue(far.maxHealth - far.health >= 6, "хвиля не дістала далекого: ${far.maxHealth - far.health}")
                helper.assertTrue(far.x - start > 1.5, "не відкинуло: ${far.x - start}")
                helper.assertTrue(Soaked.isWet(far), "сухий")
                helper.assertTrue(helper.getBlockState(BlockPos(4, 1, 5)).isAir, "вогонь горить")
                blow()
            },
            // Struck again at once, with no swing behind it.
            41 to { blow() },
            60 to {
                helper.assertTrue(!Anger.of(raging).charged, "удар без замаху зараховано")
                blow()
                helper.assertTrue(Anger.of(raging).charged, "третій удар мав бути нищівним")
            },
            // Nobody within reach: it leaves the fist all the same.
            80 to { Anger.swing(raging); helper.assertTrue(!Anger.of(raging).charged, "у повітря не вийшов") },
            260 to {
                helper.assertTrue(Anger.of(raging).bits == 0, "лють не минула: ${Anger.of(raging)}")
                helper.assertTrue(raging.getAttributeValue(Attributes.ATTACK_DAMAGE) == plain, "сила лишилась")
                helper.assertTrue(raging.getAttached(Eyes.GLOW) == null, "очі досі палають")
            },
        )) { done(helper, raging) }
    }

    /** A raised shield stops the plain blow and not the crushing one; against a wall it hurts once more. */
    @GameTest(maxTicks = 80, skyAccess = true, padding = 32)
    fun wrathBreaksThroughShield(helper: GameTestHelper) {
        val raging = tyrant(helper, 2, 4, 8)
        for (z in 2..6) for (y in 1..3) helper.setBlock(6, y, z, Blocks.STONE)
        val guard = helper.player(4, 4, "guard").also { turn(it, 90f); it.setItemInHand(InteractionHand.OFF_HAND, ItemStack(Items.SHIELD)) }
        val foe = helper.spawn(EntityTypes.HUSK, BlockPos(1, 1, 1)).also { it.isNoAi = true }
        run(helper, 60, each = { raging.doTick(); guard.doTick(); guard.move(net.minecraft.world.entity.MoverType.SELF, guard.deltaMovement) }, at = mapOf(
            3 to { rouse(raging, foe); guard.startUsingItem(InteractionHand.OFF_HAND) },
            12 to {
                helper.assertTrue(guard.isBlocking, "щит не піднято")
                val before = guard.health
                guard.hurtServer(helper.level, helper.level.damageSources().playerAttack(raging), 5f)
                helper.assertTrue(guard.health == before, "щит не тримає звичайного")
                cast(raging, WRATH)
            },
            30 to { strike(raging, guard) },
            45 to { helper.assertTrue(guard.maxHealth - guard.health >= 9, "мала бути хвиля й стіна: ${guard.maxHealth - guard.health}") },
        )) { helper.level.server.playerList.remove(guard); done(helper, raging) }
    }

    /** No meal, no shield, no healing water; a sword and a snowball as ever. */
    @GameTest(maxTicks = 60, skyAccess = true)
    fun wrathHasNoSteadyHand(helper: GameTestHelper) {
        val raging = tyrant(helper, 4, 4, 7)
        val foe = helper.spawn(EntityTypes.HUSK, BlockPos(1, 1, 1)).also { it.isNoAi = true }
        fun use(thing: ItemStack): InteractionResult { raging.setItemInHand(InteractionHand.MAIN_HAND, thing); return UseItemCallback.EVENT.invoker().interact(raging, helper.level, InteractionHand.MAIN_HAND) }
        run(helper, 40, at = mapOf(
            3 to {
                helper.assertTrue(use(ItemStack(Items.BREAD)) == InteractionResult.PASS, "хліб не їсться й без люті")
                rouse(raging, foe)
                raging.setItemInHand(InteractionHand.OFF_HAND, ItemStack(Items.SHIELD))
                raging.startUsingItem(InteractionHand.OFF_HAND)
                cast(raging, WRATH)
                helper.assertTrue(!raging.isUsingItem, "щит лишився піднятим")
                for (thing in listOf(Items.BREAD, Items.POTION, Items.SHIELD)) helper.assertTrue(use(ItemStack(thing)) == InteractionResult.FAIL, "рука впоралась: $thing")
                helper.assertTrue(use(ItemStack(Items.SNOWBALL)) == InteractionResult.PASS, "сніжка не кидається")
                helper.assertTrue(cast(raging, AbilityIdentity.of("tyrant_restorative_water")).let { it is CastReport.Performed && it.outcome is AbilityOutcome.Failed }, "вода лікує в люті")
            },
        )) { done(helper, raging) }
    }

    // ── Helpers ─────────────────────────────────────────────────────────────

    private fun tyrant(helper: GameTestHelper, x: Int, z: Int, sequence: Int): ServerPlayer {
        helper.floor()
        return helper.player(x, z, "wrath-$x$z").also {
            Ascension.bestow(it, ModPathways.byName("Tyrant")!!, Sequence(sequence))
            it.setOnGround(true)
            turn(it, -90f)
        }
    }

    private fun turn(player: ServerPlayer, yaw: Float) { player.yRot = yaw; player.yRotO = yaw; player.yHeadRot = yaw; player.yHeadRotO = yaw }

    private fun cast(caster: ServerPlayer, power: AbilityIdentity): CastReport {
        val beyonder = AbilityServices.beyonders.of(caster.uuid)!!
        beyonder.setSpirituality(Spirituality.full(beyonder.maxSpirituality))
        return AbilityRequests.cast(caster, power)
    }

    private fun wound(body: LivingEntity, by: LivingEntity, much: Float) {
        body.invulnerableTime = 0
        val sources = body.level().damageSources()
        body.hurtServer(body.level() as net.minecraft.server.level.ServerLevel, if (by is ServerPlayer) sources.playerAttack(by) else sources.mobAttack(by), much)
    }

    /** As full of anger as one can be. */
    private fun rouse(player: ServerPlayer, foe: LivingEntity) = repeat(6) { foe.health = foe.maxHealth; wound(foe, player, 12f) }

    /** What the server does when a player's blow arrives. */
    private fun strike(player: ServerPlayer, target: LivingEntity) {
        if (AttackEntityCallback.EVENT.invoker().interact(player, player.level(), InteractionHand.MAIN_HAND, target, null) == InteractionResult.PASS) player.attack(target)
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

    private fun done(helper: GameTestHelper, vararg players: ServerPlayer) {
        for (player in players) { Ascension.forget(player); helper.level.server.playerList.remove(player) }
        helper.succeed()
    }

    private companion object { val WRATH: AbilityIdentity = AbilityIdentity.of("tyrant_wrath") }
}
