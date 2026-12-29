package me.vangoo.mysteries.gametest

import net.minecraft.resources.ResourceKey
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.creature.CreatureRegistries
import me.vangoo.mysteries.creature.release
import me.vangoo.mysteries.creature.Creatures
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.Ability
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.CastReport
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.tyrant.Blades
import me.vangoo.mysteries.pathways.tyrant.Soaked
import me.vangoo.mysteries.pathways.tyrant.WindHearing
import me.vangoo.mysteries.pathways.tyrant.WindWalk
import me.vangoo.mysteries.pathways.tyrant.abilities.WaterControl
import me.vangoo.mysteries.pathways.tyrant.abilities.WindControl
import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.AreaEffectCloud
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.ExperienceOrb
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.projectile.arrow.AbstractArrow
import net.minecraft.world.entity.projectile.arrow.Arrow
import net.minecraft.world.entity.projectile.hurtingprojectile.SmallFireball
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.CandleBlock
import net.minecraft.world.level.block.LanternBlock
import net.minecraft.world.phys.Vec3
import kotlin.math.atan2

/** The Tyrant at Seq. 6 as the server has it: blades, squall, call, curtain, the wind underfoot and the far voice. The look is `Tyrant*ClientGameTest`. */
class TyrantWindGameTests {

    /** A swing lets one go: it cuts what grows and hangs, goes through armour, and stops at stone. The third is the last. */
    @GameTest(maxTicks = 80, skyAccess = true, padding = 40)
    fun windBladesCutAndArmourDoesNotHelp(helper: GameTestHelper) {
        val blessed = blessed(helper, 0, 4)
        for (x in listOf(3, 4)) helper.setBlock(x, 2, 4, Blocks.OAK_LEAVES)
        helper.setBlock(6, 4, 4, Blocks.STONE)
        helper.setBlock(6, 3, 4, Blocks.LANTERN.defaultBlockState().setValue(LanternBlock.HANGING, true))
        for (z in 2..6) for (y in 1..4) helper.setBlock(14, y, z, Blocks.STONE)
        fun husk(x: Int, z: Int) = helper.spawn(EntityTypes.HUSK, BlockPos(x, 1, z)).also { it.isNoAi = true; it.getAttribute(Attributes.ARMOR)!!.baseValue = 0.0 }
        val bare = husk(9, 4)
        val clad = husk(1, 1).also { for (slot in listOf(EquipmentSlot.CHEST to Items.NETHERITE_CHESTPLATE, EquipmentSlot.LEGS to Items.NETHERITE_LEGGINGS)) it.setItemSlot(slot.first, ItemStack(slot.second)) }
        val behind = husk(16, 4)
        val (a, b, c) = listOf(bare.health, clad.health, behind.health)
        run(helper, 66, mapOf(
            2 to { performed(helper, blessed, WIND, WindControl.BLADES); helper.assertTrue(Blades.of(blessed) == 3, "лез ${Blades.of(blessed)}") },
            4 to { Blades.swing(blessed) },
            30 to {
                helper.assertTrue(Blades.of(blessed) == 2, "лез після змаху ${Blades.of(blessed)}")
                helper.assertTrue(helper.getBlockState(BlockPos(4, 2, 4)).isAir, "листя ціле")
                helper.assertTrue(a - bare.health > 4, "лезо не дістало: ${a - bare.health}")
                helper.assertTrue(behind.health == c, "лезо пройшло крізь камінь")
                turn(blessed, helper.absoluteVec(Vec3(6.5, 3.4, 4.5)))
                Blades.swing(blessed)
            },
            44 to {
                helper.assertTrue(helper.getBlockState(BlockPos(6, 3, 4)).isAir, "ліхтар висить")
                turn(blessed, clad.boundingBox.center)
                Blades.swing(blessed)
            },
            60 to {
                helper.assertTrue(b - clad.health > 4, "броня врятувала: ${b - clad.health}")
                helper.assertTrue(Blades.of(blessed) == 0, "лишились леза")
                helper.assertTrue(AbilityRequests.cast(blessed, WIND) !is CastReport.Performed, "відкату немає")
            },
        )) { listOf(bare, clad, behind).forEach { it.discard() }; done(helper, blessed) }
    }

    /** A blow that lands takes a blade with it; a leash across the way is cut. */
    @GameTest(maxTicks = 50, skyAccess = true, padding = 40)
    fun windBladeGoesWithABlow(helper: GameTestHelper) {
        val blessed = blessed(helper, 0, 4)
        val sheep = helper.spawn(EntityTypes.SHEEP, BlockPos(6, 1, 2)).also { it.isNoAi = true }
        val herd = helper.spawn(EntityTypes.VILLAGER, BlockPos(6, 1, 7)).also { it.isNoAi = true }
        sheep.setLeashedTo(herd, true)
        val foe = helper.spawn(EntityTypes.HUSK, BlockPos(1, 1, 6)).also { it.isNoAi = true }
        val full = foe.health
        run(helper, 40, mapOf(
            2 to { performed(helper, blessed, WIND, WindControl.BLADES) },
            5 to { foe.hurtServer(helper.level, blessed.damageSources().playerAttack(blessed), 1f) },
            7 to {
                helper.assertTrue(full - foe.health > 5, "лезо не пішло з ударом: ${full - foe.health}")
                helper.assertTrue(Blades.of(blessed) == 2, "лез ${Blades.of(blessed)}")
            },
            14 to {
                turn(blessed, helper.absoluteVec(Vec3(6.5, 1.9, 4.5)))
                Blades.swing(blessed)
            },
            36 to { helper.assertTrue(!sheep.isLeashed, "повідець цілий") },
        )) { listOf(sheep, herd, foe).forEach { it.discard() }; done(helper, blessed) }
    }

    /** The squall throws, but not through a wall; it turns an arrow round, blows out a candle and a cloud. The blades stay on. */
    @GameTest(maxTicks = 70, skyAccess = true, padding = 40)
    fun windSquallThrowsAndTurnsArrows(helper: GameTestHelper) {
        val blessed = blessed(helper, 4, 4)
        val (near, hidden) = listOf(BlockPos(7, 1, 4), BlockPos(4, 1, 9)).map { helper.spawn(EntityTypes.HUSK, it) }
        for (x in 2..6) for (y in 1..4) helper.setBlock(x, y, 7, Blocks.STONE)
        helper.setBlock(2, 1, 2, Blocks.CANDLE.defaultBlockState().setValue(CandleBlock.LIT, true))
        val level = helper.level
        val cloud = AreaEffectCloud(level, 0.0, 0.0, 0.0).also { it.setPos(helper.at(1, 5)); it.duration = 400; it.waitTime = 0; it.setCustomParticle(ParticleTypes.WITCH); level.addFreshEntity(it) }
        val (x, z) = near.x to hidden.z
        val whole = hidden.health
        val arrow = Arrow(level, helper.at(4, 4).x - 9, helper.at(4, 4).y + 1.2, helper.at(4, 4).z, ItemStack(Items.ARROW), null)
        run(helper, 50, mapOf(
            2 to { performed(helper, blessed, WIND, WindControl.BLADES) },
            4 to { performed(helper, blessed, WIND, WindControl.SQUALL) },
            // The ring is let go at 14: it meets the arrow on its way.
            14 to { arrow.setDeltaMovement(0.5, 0.05, 0.0); level.addFreshEntity(arrow) },
            22 to { helper.assertTrue(arrow.deltaMovement.x < 0 && arrow.owner === blessed, "стріла летить: ${arrow.deltaMovement}, чия: ${arrow.owner}") },
            36 to {
                helper.assertTrue(near.x - x > 2.5, "не відкинуло: ${near.x - x}")
                helper.assertTrue(hidden.health == whole, "крізь стіну дістало")
                helper.assertTrue(!helper.getBlockState(BlockPos(2, 1, 2)).getValue(CandleBlock.LIT), "свічка горить")
                helper.assertTrue(cloud.isRemoved, "хмара стоїть")
                helper.assertTrue(Blades.of(blessed) == 3, "леза зникли зі шквалом: ${Blades.of(blessed)}")
            },
        )) { listOf(near, hidden, arrow).forEach { it.discard() }; done(helper, blessed) }
    }

    /** What is looked at comes, and only that; with nothing looked at, all that lies about. */
    @GameTest(maxTicks = 130, skyAccess = true, padding = 40)
    fun windCallsThings(helper: GameTestHelper) {
        val blessed = blessed(helper, 0, 4)
        fun lay(item: net.minecraft.world.item.Item, x: Int, z: Int) = helper.at(x, z).let { ItemEntity(helper.level, it.x, it.y, it.z, ItemStack(item)) }.also { it.setDeltaMovement(0.0, 0.0, 0.0); it.setPickUpDelay(400); helper.level.addFreshEntity(it) }
        val gem = lay(Items.DIAMOND, 12, 4)
        val (iron, gold) = lay(Items.IRON_INGOT, 4, 7) to lay(Items.GOLD_INGOT, 3, 2)
        val arrow = Arrow(helper.level, helper.at(5, 5).x, helper.at(5, 5).y + 0.2, helper.at(5, 5).z, ItemStack(Items.ARROW), null).also { it.pickup = AbstractArrow.Pickup.ALLOWED; it.setDeltaMovement(0.0, -0.5, 0.0); helper.level.addFreshEntity(it) }
        fun has(item: net.minecraft.world.item.Item) = blessed.inventory.countItem(item) == 1
        run(helper, 120, mapOf(
            12 to { turn(blessed, gem.position()); performed(helper, blessed, WIND, WindControl.CALL) },
            62 to {
                helper.assertTrue(has(Items.DIAMOND), "алмаз не прилетів: ${gem.position()}")
                helper.assertTrue(!has(Items.IRON_INGOT) && !has(Items.GOLD_INGOT), "прилетіло й те, на що не дивились")
                turn(blessed, blessed.eyePosition.add(-3.0, 8.0, 0.0))
                performed(helper, blessed, WIND, WindControl.CALL)
            },
            112 to {
                helper.assertTrue(has(Items.IRON_INGOT) && has(Items.GOLD_INGOT) && has(Items.ARROW), "не все зібралось: $iron $gold $arrow")
                val none = cast(blessed, WIND, WindControl.CALL)
                helper.assertTrue(none is CastReport.Performed && none.outcome is AbilityOutcome.Failed, "кликав порожнечу: $none")
            },
        )) { done(helper, blessed) }
    }

    /** An arrow sticks and falls, fire dies, who wades is wet and slow; called again it goes on as a wave. */
    @GameTest(maxTicks = 150, skyAccess = true, padding = 64)
    fun windCurtainCatchesAndFalls(helper: GameTestHelper) {
        val blessed = blessed(helper, 0, 4)
        helper.setBlock(0, 0, 6, Blocks.WATER)
        val level = helper.level
        val front = helper.at(8, 4).add(0.0, 1.3, 0.0)
        val arrow = Arrow(level, front.x, front.y, front.z, ItemStack(Items.ARROW), null).also { it.setDeltaMovement(-1.6, 0.05, 0.0) }
        val fire = SmallFireball(level, front.x, front.y, front.z, Vec3(-1.0, 0.0, 0.0)).also { it.setDeltaMovement(-0.8, 0.0, 0.0) }
        val wader = helper.spawn(EntityTypes.HUSK, BlockPos(9, 1, 4)).also { it.isNoAi = true }
        val far = helper.spawn(EntityTypes.HUSK, BlockPos(8, 1, 3))
        var from = 0.0
        val full = blessed.health
        run(helper, 130, mapOf(
            2 to { performed(helper, blessed, WATER, WaterControl.CURTAIN) },
            16 to { level.addFreshEntity(arrow); level.addFreshEntity(fire); wader.setRemainingFireTicks(200) },
            24 to {
                val gone = arrow.x - helper.at(0, 4).x
                helper.assertTrue(gone in 1.8..3.4 && arrow.deltaMovement.length() < 0.2, "стріла не застрягла: $gone, ${arrow.deltaMovement}")
                wader.setPos(helper.at(0, 4).add(2.4, 0.0, 0.0))
            },
            28 to {
                helper.assertTrue(fire.isRemoved, "вогонь пройшов")
                helper.assertTrue(Soaked.isWet(wader) && !wader.isOnFire && wader.hasEffect(MobEffects.SLOWNESS), "хто пройшов крізь воду, сухий")
                wader.discard()
            },
            50 to { helper.assertTrue(blessed.health == full && arrow.y < helper.at(0, 4).y + 0.7, "стріла не впала: ${arrow.y - helper.at(0, 4).y}"); from = far.x },
            52 to {
                val report = AbilityRequests.cast(blessed, WATER)
                helper.assertTrue(report is CastReport.Performed && report.outcome is AbilityOutcome.Awaiting, "завісу не звалено: $report")
            },
            110 to { helper.assertTrue(far.x - from > 1.5, "хвилі не було: ${far.x - from}") },
        )) { listOf(arrow, far).forEach { it.discard() }; done(helper, blessed) }
    }

    /** What others send through the air, of a player, of a beast and of another wind, is lost in it; one's own goes out through it. */
    @GameTest(maxTicks = 110, skyAccess = true, padding = 64)
    fun windCurtainStopsPowers(helper: GameTestHelper) {
        val blessed = blessed(helper, 0, 4)
        val shooter = helper.player(8, 4, "curtain-shoots").also { Ascension.bestow(it, ModPathways.byName("Fool")!!, Sequence(7)); it.setOnGround(true); turn(it, blessed.eyePosition) }
        val other = helper.player(8, 3, "curtain-cuts").also { Ascension.bestow(it, ModPathways.byName("Tyrant")!!, Sequence(6)); it.setOnGround(true); turn(it, blessed.eyePosition) }
        val beast = helper.spawn(EntityTypes.HUSK, BlockPos(8, 1, 5)).also { it.isNoAi = true }
        val behind = helper.spawn(EntityTypes.HUSK, BlockPos(10, 1, 4)).also { it.isNoAi = true }
        val skill = Creatures.skill(helper.level, ResourceKey.create(CreatureRegistries.SKILL, modId("tyrant/windblades")))!!
        val full = blessed.health
        var whole = 0f
        run(helper, 100, mapOf(
            2 to { performed(helper, blessed, WATER, WaterControl.CURTAIN); performed(helper, other, WIND, WindControl.BLADES) },
            16 to { performed(helper, shooter, AbilityIdentity.of("fool_air_bullet")); skill.release(beast, blessed, blessed.position(), 1f) },
            20 to { Blades.swing(other) },
            40 to {
                helper.assertTrue(blessed.health == full, "завіса пропустила: ${full - blessed.health}")
                whole = behind.health
                beast.setPos(helper.at(0, 1))
                shooter.setPos(helper.at(0, 7)); other.setPos(helper.at(1, 7))
                turn(blessed, behind.boundingBox.center)
                performed(helper, blessed, WIND, WindControl.BLADES)
            },
            44 to { Blades.swing(blessed) },
            64 to { helper.assertTrue(behind.health < whole, "своє лезо застрягло у своїй завісі") },
            // Without the curtain the same bullet comes through.
            66 to {
                AbilityServices.scheduling.stopAll(blessed.uuid)
                blessed.health = full
                shooter.setPos(helper.at(8, 4)); turn(shooter, blessed.eyePosition)
            },
            70 to { performed(helper, shooter, AbilityIdentity.of("fool_air_bullet")) },
            90 to { helper.assertTrue(blessed.health < full, "куля не долетіла й без завіси") },
        )) {
            listOf(beast, behind).forEach { it.discard() }
            for (one in listOf(shooter, other)) { Ascension.forget(one); helper.level.server.playerList.remove(one) }
            done(helper, blessed)
        }
    }

    /** Runs twice as fast, falls without harm, and gives everything back when it is let go. */
    @GameTest(maxTicks = 70, skyAccess = true, padding = 40)
    fun windUnderfootHurriesAndIsLetGo(helper: GameTestHelper) {
        val blessed = blessed(helper, 4, 4)
        val pace = { blessed.getAttributeValue(Attributes.MOVEMENT_SPEED) }
        val still = pace()
        val full = blessed.health
        run(helper, 50, mapOf(
            2 to { performed(helper, blessed, FEET) },
            6 to {
                helper.assertTrue(WindWalk.of(blessed).let { it.state == WindWalk.State.UNDERFOOT && it.left > 800 }, "вітру немає: ${WindWalk.of(blessed).state}")
                helper.assertTrue(pace() == still, "стоїть, а вже швидкий")
                helper.assertTrue(blessed.abilities.mayfly, "не злетіти")
                blessed.isSprinting = true
            },
            9 to { helper.assertTrue(pace() > still * 2.4, "біг не вдвічі швидший: $still ${pace()}") },
            26 to {
                val mine = AbilityServices.beyonders.of(blessed.uuid)!!
                helper.assertTrue(mine.spirituality.current < mine.maxSpirituality, "біг нічого не коштує")
                blessed.isSprinting = false
                blessed.causeFallDamage(30.0, 1f, blessed.damageSources().fall())
            },
            30 to {
                helper.assertTrue(blessed.health == full, "падіння ранить: ${full - blessed.health}")
                val report = AbilityRequests.cast(blessed, FEET)
                helper.assertTrue(report is CastReport.Performed && report.outcome is AbilityOutcome.Awaiting, "не відпущено: $report")
            },
            34 to {
                helper.assertTrue(!blessed.abilities.mayfly && WindWalk.of(blessed).state == WindWalk.State.NONE && pace() == still, "вітер лишився")
                blessed.causeFallDamage(9.0, 1f, blessed.damageSources().fall())
                helper.assertTrue(blessed.health < full, "без вітру падіння не ранить")
            },
        )) { done(helper, blessed) }
    }

    /** Out of spirituality in the air one does not drop but glides; and a law against flight brings down to a glide, once. */
    @GameTest(maxTicks = 170, skyAccess = true, padding = 64)
    fun windThatEndsLetsNobodyDrop(helper: GameTestHelper) {
        val blessed = blessed(helper, 0, 4)
        val judge = helper.player(0, 1, "tyrant-judge").also { Ascension.bestow(it, ModPathways.byName("Justiciar")!!, Sequence(5)); it.setOnGround(true) }
        fun air() {
            blessed.setPos(helper.at(0, 4).add(0.0, 14.0, 0.0))
            blessed.setOnGround(false)
            blessed.deltaMovement = Vec3.ZERO
        }
        var up = false
        helper.onEachTick { if (up) { air() } }
        run(helper, 160, mapOf(
            2 to { performed(helper, blessed, FEET) },
            4 to { up = true; blessed.abilities.flying = true },
            10 to {
                helper.assertTrue(WindWalk.of(blessed).state == WindWalk.State.FLIES, "не летить: ${WindWalk.of(blessed).state}")
                AbilityServices.beyonders.of(blessed.uuid)!!.setSpirituality(Spirituality.of(0, AbilityServices.beyonders.of(blessed.uuid)!!.maxSpirituality))
            },
            14 to {
                helper.assertTrue(WindWalk.of(blessed).state == WindWalk.State.GLIDES && blessed.isFallFlying && !blessed.abilities.flying, "не ковзає: ${WindWalk.of(blessed).state} ${blessed.isFallFlying}")
                up = false
                blessed.setPos(helper.at(0, 4)); blessed.setOnGround(true)
            },
            18 to {
                helper.assertTrue(WindWalk.of(blessed).state == WindWalk.State.UNDERFOOT, "на землі: ${WindWalk.of(blessed).state}")
                AbilityServices.beyonders.of(blessed.uuid)!!.let { it.setSpirituality(Spirituality.full(it.maxSpirituality)) }
                performed(helper, judge, AbilityIdentity.of("justiciar_power_prohibition"), "flight")
            },
            56 to { helper.assertTrue(!blessed.abilities.mayfly, "під законом злітає") },
            58 to { up = true; blessed.fallDistance = 4.0 },
            66 to { helper.assertTrue(blessed.isFallFlying && WindWalk.of(blessed).state == WindWalk.State.GLIDES, "під законом не ковзає: ${WindWalk.of(blessed).state}") },
            96 to { helper.assertTrue(blessed.isFallFlying, "закон збив і ковзання") },
        )) { helper.level.server.playerList.remove(judge); Ascension.forget(judge); done(helper, blessed) }
    }

    /** The ear stays where one looked while its owner is far off; people stir it, beasts do not; it is sent elsewhere, and given back. */
    @GameTest(maxTicks = 80, skyAccess = true, padding = 40)
    fun windListensToAFarPlace(helper: GameTestHelper) {
        val blessed = blessed(helper, 0, 4)
        for (y in 1..4) helper.setBlock(16, y, 4, Blocks.STONE)
        fun ear() = WindHearing.ears[blessed.uuid] ?: throw helper.assertionException("вітер не слухає")
        fun sound(source: SoundSource) = helper.at(18, 4).let { helper.level.playSound(null, it.x, it.y, it.z, SoundEvents.CHEST_OPEN, source, 1f, 1f) }
        val foot = blessed.position()
        var first: Vec3? = null
        run(helper, 60, mapOf(
            2 to { performed(helper, blessed, EAR) },
            5 to {
                first = ear().at
                helper.assertTrue(first!!.distanceTo(helper.at(16, 4).add(-0.5, 1.6, 0.0)) < 0.6, "слухає не там: $first")
                blessed.setPos(foot.add(0.0, 70.0, 0.0))
            },
            20 to {
                val quiet = ear().stirred
                sound(SoundSource.NEUTRAL)
                helper.assertTrue(ear().stirred == quiet, "здалеку чути корову")
                sound(SoundSource.BLOCKS)
                helper.assertTrue(ear().stirred > quiet, "здалеку не чути скрині")
            },
            // Sent to another place, and then let go there.
            22 to { blessed.setPos(foot); turn(blessed, blessed.eyePosition.add(1.0, 0.0, 1.0)); helper.assertTrue(AbilityRequests.cast(blessed, EAR).let { it is CastReport.Performed && it.outcome is AbilityOutcome.Done }, "вітер не перелетів") },
            26 to { helper.assertTrue(ear().at.distanceTo(first!!) > 3, "слухає там само"); AbilityRequests.cast(blessed, EAR) },
            30 to { helper.assertTrue(blessed.uuid !in WindHearing.ears, "вітер досі слухає") },
        )) { done(helper, blessed) }
    }

    // ── Shared ───────────────────────────────────────────────────────────────

    private fun blessed(helper: GameTestHelper, x: Int, z: Int): ServerPlayer {
        helper.floor()
        return helper.player(x, z, "blessed-$x$z").also {
            Ascension.bestow(it, ModPathways.byName("Tyrant")!!, Sequence(6))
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
        val WIND = AbilityIdentity.of("tyrant_wind_control")
        val WATER = AbilityIdentity.of("tyrant_water_control")
        val FEET = AbilityIdentity.of("tyrant_wind_flight")
        val EAR = AbilityIdentity.of("tyrant_eavesdrop")
    }
}
