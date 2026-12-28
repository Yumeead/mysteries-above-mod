package me.vangoo.mysteries.gametest

import me.vangoo.domain.rituals.RiteDomain
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.CastReport
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.item.Charms
import me.vangoo.mysteries.item.ModItems
import me.vangoo.mysteries.net.payload.RitePayload.Stage
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.common.rite.Ceremonies
import me.vangoo.mysteries.pathways.common.rite.Hauntings
import me.vangoo.mysteries.pathways.common.rite.RiteGifts
import me.vangoo.mysteries.pathways.whitetower.Library
import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.commands.arguments.EntityAnchorArgument
import net.minecraft.core.BlockPos
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.projectile.arrow.Arrow
import net.minecraft.world.item.DyeColor
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.AbstractCandleBlock
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3

/** Rites (White Tower plan §5): the way from the wall to the farewell, what tears it, what each of them gives, and charms. */
class TowerRiteGameTests {

    /** One candle, to oneself: the turn, the wick, the prayer, the thing mended, the farewell. Nothing burns after. */
    @GameTest(maxTicks = 700, skyAccess = true)
    fun towerRiteGoesFromTheWallToTheFarewell(helper: GameTestHelper) {
        val led = leader(helper, "WhiteTower", 9, "rite-hallower")
        candle(helper, 4, 3, null)
        val pick = ItemStack(Items.DIAMOND_PICKAXE).also { it.damageValue = 900 }
        val thing = lay(helper, pick)
        val iron = lay(helper, ItemStack(Items.IRON_INGOT, 2))
        later(helper, 3) {
            cast(led)
            helper.assertTrue(Ceremonies.stageOf(led.uuid) == Stage.WALL, "обряд не почався")
            val seen = LinkedHashSet<Stage>()
            lead(helper, led, onStage = { stage ->
                seen += stage
                if (stage == Stage.WALL || stage == Stage.CANDLES) helper.assertTrue(iron.item.count == 2, "приношення взято до молитви")
            }) {
                helper.assertTrue(seen.toList() == listOf(Stage.WALL, Stage.CANDLES, Stage.PRAYER, Stage.ANSWER, Stage.FAREWELL), "стадії: $seen")
                helper.assertTrue(iron.item.count == 1, "залізо: ${iron.item.count}")
                helper.assertTrue(thing.isAlive && thing.item.damageValue < 900 && !thing.isNoGravity, "річ не полагоджено: ${thing.item.damageValue}")
                helper.assertFalse(lit(helper, 4, 3), "свічка горить після прощання")
                helper.assertTrue((AbilityServices.cooldowns.remainingSeconds(led.uuid, TOWER) > 0), "обряд без відкату")
                done(helper, led)
            }
        }
    }

    /** The other pathways lead the same rites, and a realm that was given to gives back. */
    @GameTest(maxTicks = 1000, skyAccess = true)
    fun towerRiteARealmRemembersItsGifts(helper: GameTestHelper) {
        val led = leader(helper, "Fool", 8, "rite-giver")
        altar(helper, RiteDomain.STORM)
        val gift = lay(helper, ItemStack(Items.DIAMOND, 3))
        val beyonder = AbilityServices.beyonders.of(led.uuid)!!
        beyonder.setSpirituality(me.vangoo.domain.valueobjects.Spirituality.of(60, beyonder.maxSpirituality))
        later(helper, 3) {
            cast(led, COMMON)
            lead(helper, led) {
                helper.assertTrue(!gift.isAlive, "дар лишився")
                helper.assertTrue(RiteGifts.favour(led, RiteDomain.STORM) == 180 && RiteGifts.favour(led, RiteDomain.SUN) == 0, "щедрість: ${RiteGifts.favour(led, RiteDomain.STORM)}")
                helper.assertTrue(beyonder.spirituality.current > 60, "духовність не повернулась")
                helper.assertTrue(listOf(3 to 2, 5 to 2, 4 to 3).none { (x, z) -> lit(helper, x, z) }, "свічки горять")
                AbilityServices.cooldowns.forget(led.uuid)
                cast(led, COMMON)
                helper.assertTrue(Ceremonies.stageOf(led.uuid) == Stage.WALL, "щедрому не відповідають")
                lead(helper, led) {
                    val charm = items(helper).firstOrNull { it.item.item === ModItems.CHARM }
                    helper.assertTrue(charm != null && Charms.domain(charm.item) == RiteDomain.STORM, "оберега немає")
                    helper.assertTrue(RiteGifts.favour(led, RiteDomain.STORM) == 30, "дар не списано")
                    done(helper, led)
                }
            }
        }
    }

    /** Struck in the middle of the prayer: the gift is lost, and whoever was called is displeased. */
    @GameTest(maxTicks = 700, skyAccess = true)
    fun towerRiteTornInThePrayer(helper: GameTestHelper) {
        val led = leader(helper, "WhiteTower", 9, "rite-torn")
        altar(helper, RiteDomain.SUN)
        val gift = lay(helper, ItemStack(Items.EMERALD))
        val before = AbilityServices.beyonders.of(led.uuid)!!.sanityLoss.scale
        later(helper, 3) {
            cast(led)
            var struck = false
            lead(helper, led, onStage = { stage ->
                if (stage == Stage.PRAYER && !struck && !gift.isAlive) {
                    struck = true
                    led.hurtServer(helper.level, helper.level.damageSources().generic(), 1f)
                }
            }) {
                helper.assertTrue(struck, "до молитви не дійшло")
                helper.assertTrue(led.hasEffect(MobEffects.UNLUCK), "невдачі немає")
                helper.assertTrue(AbilityServices.beyonders.of(led.uuid)!!.sanityLoss.scale > before, "глузд не постраждав")
                helper.assertFalse(lit(helper, 3, 2) || Hauntings.isHaunted(helper.absolutePos(BlockPos(3, 1, 2))), "свічки горять після зриву")
                done(helper, led)
            }
        }
    }

    /** Answered and not bidden farewell: the listener stays, and the candles light by themselves. */
    @GameTest(maxTicks = 800, skyAccess = true)
    fun towerRiteWithoutAFarewellKeepsTheListener(helper: GameTestHelper) {
        val led = leader(helper, "WhiteTower", 9, "rite-rude")
        altar(helper, RiteDomain.NIGHT)
        lay(helper, ItemStack(Items.GOLD_INGOT))
        later(helper, 3) {
            cast(led)
            lead(helper, led, onStage = { if (it == Stage.FAREWELL) led.snapTo(led.x, led.y, led.z + 9) }) {
                val at = helper.absolutePos(BlockPos(3, 1, 2))
                helper.assertTrue(Hauntings.isHaunted(at), "слухач пішов")
                helper.level.setBlockAndUpdate(at, helper.level.getBlockState(at).setValue(AbstractCandleBlock.LIT, false))
                later(helper, 80) {
                    helper.assertTrue(lit(helper, 3, 2), "свічка не зайнялася сама")
                    for ((x, z) in listOf(3 to 2, 5 to 2, 4 to 3)) helper.setBlock(x, 1, z, Blocks.AIR)
                    later(helper, 15) {
                        helper.assertFalse(Hauntings.isHaunted(at), "слухач лишився без свічок")
                        done(helper, led)
                    }
                }
            }
        }
    }

    /** What does not become a rite costs nothing; a wrong candle first lights none. */
    @GameTest(maxTicks = 300, skyAccess = true)
    fun towerRiteRefusesAndMindsTheOrder(helper: GameTestHelper) {
        val led = leader(helper, "WhiteTower", 9, "rite-novice")
        cast(led)
        helper.assertTrue(Ceremonies.stageOf(led.uuid) == null, "обряд без вівтаря")
        altar(helper, RiteDomain.SUN)
        lay(helper, ItemStack(Items.DIAMOND))
        led.setItemInHand(InteractionHand.MAIN_HAND, ItemStack(Items.DIAMOND_SWORD))
        later(helper, 3) {
            cast(led)
            helper.assertTrue(Ceremonies.stageOf(led.uuid) == null, "стіна без чистого металу")
            led.setItemInHand(InteractionHand.MAIN_HAND, ItemStack(Items.COPPER_SWORD))
            cast(led)
            var stared = 0
            each(helper) {
                when (Ceremonies.stageOf(led.uuid)) {
                    Stage.WALL -> turnBy(led)
                    Stage.CANDLES -> {
                        look(helper, led, 5, 2)
                        if (++stared == 60) {
                            helper.assertFalse(lit(helper, 5, 2) || lit(helper, 3, 2), "права свічка зайнялася першою")
                            cast(led)
                            later(helper, 2) {
                                helper.assertTrue(Ceremonies.stageOf(led.uuid) == null, "новачок не може відпустити обряд")
                                helper.assertFalse((AbilityServices.cooldowns.remainingSeconds(led.uuid, TOWER) > 0), "відмова коштувала відкату")
                                done(helper, led)
                            }
                        }
                    }
                    else -> Unit
                }
            }
        }
    }

    /** An altar ready for a later Sequence says so, not what a lesser rite would lack; and gives nothing away. */
    @GameTest(maxTicks = 60, skyAccess = true)
    fun towerRiteSaysWhenItIsTooEarly(helper: GameTestHelper) {
        val led = leader(helper, "WhiteTower", 9, "rite-early")
        altar(helper, RiteDomain.NIGHT)
        lay(helper, ItemStack(Items.BONE))
        later(helper, 3) {
            val said = ((cast(led) as? CastReport.Performed)?.outcome as? AbilityOutcome.Failed)?.message?.string.orEmpty()
            helper.assertTrue("поки недоступний" in said && "Посл" !in said && "Медіумство" !in said, "вівтар відповів: $said")
            helper.assertTrue(Ceremonies.stageOf(led.uuid) == null, "обряд почався зарано")
            done(helper, led)
        }
    }

    /** A Student sets a rite aside, goes away and takes it up where it was. */
    @GameTest(maxTicks = 800, skyAccess = true)
    fun towerRiteSetAsideWaits(helper: GameTestHelper) {
        val led = leader(helper, "WhiteTower", 8, "rite-patient")
        altar(helper, RiteDomain.STORM)
        lay(helper, ItemStack(Items.DIAMOND))
        later(helper, 3) {
            cast(led)
            var set = false
            var back = false
            val home = led.position()
            lead(helper, led, onStage = { stage ->
                if (stage == Stage.CANDLES && lit(helper, 3, 2) && !set) {
                    set = true
                    cast(led)
                    helper.assertTrue(Ceremonies.stageOf(led.uuid) == Stage.ASIDE, "обряд не відкладено")
                    led.snapTo(home.x, home.y, home.z + 12)
                    later(helper, 60) {
                        helper.assertTrue(Ceremonies.stageOf(led.uuid) == Stage.ASIDE && lit(helper, 3, 2), "відкладений обряд розпався")
                        cast(led)
                        helper.assertTrue(Ceremonies.stageOf(led.uuid) == Stage.ASIDE, "обряд продовжено здаля")
                        led.snapTo(home.x, home.y, home.z)
                        cast(led)
                        back = true
                    }
                }
            }) {
                helper.assertTrue(back && RiteGifts.favour(led, RiteDomain.STORM) > 0, "обряд не завершено")
                done(helper, led)
            }
        }
    }

    /** Two candles and a thing with power in it: charms. And the one of the night puts whoever stands ahead to sleep. */
    @GameTest(maxTicks = 800, skyAccess = true)
    fun towerRitePoursPowerIntoCharms(helper: GameTestHelper) {
        val led = leader(helper, "Sun", 8, "rite-dualist")
        candle(helper, 3, 2, DyeColor.WHITE)
        candle(helper, 4, 3, DyeColor.WHITE)
        val core = lay(helper, ModItems.characteristicOf("Darkness", 7))
        later(helper, 3) {
            cast(led, COMMON)
            lead(helper, led) {
                helper.assertTrue(!core.isAlive, "Характеристика ціла")
                val charm = items(helper).first { it.item.item === ModItems.CHARM }.item
                helper.assertTrue(charm.count == 3 && Charms.domain(charm) == RiteDomain.NIGHT, "обереги: $charm")
                val zombie = helper.spawn(EntityTypes.ZOMBIE, BlockPos(4, 1, 0))
                val behind = helper.spawn(EntityTypes.ZOMBIE, BlockPos(4, 1, 7))
                led.setItemInHand(InteractionHand.MAIN_HAND, charm)
                led.lookAt(EntityAnchorArgument.Anchor.EYES, zombie.eyePosition)
                charm.use(helper.level, led, InteractionHand.MAIN_HAND)
                helper.assertTrue(led.mainHandItem.count == 2, "оберіг не зник")
                later(helper, 14) {
                    helper.assertTrue(Restraints.isRestrained(zombie), "зомбі не спить")
                    helper.assertFalse(Restraints.isRestrained(behind), "заснув і той, хто позаду")
                    zombie.discard(); behind.discard()
                    done(helper, led)
                }
            }
        }
    }

    /** The other charms: the sun burns the undead, the storm throws, the mist hides, knowledge clears the eyes. */
    @GameTest(maxTicks = 200, skyAccess = true)
    fun towerRiteCharmsOpen(helper: GameTestHelper) {
        val led = leader(helper, "WhiteTower", 9, "rite-charmer")
        val zombie = helper.spawn(EntityTypes.HUSK, BlockPos(4, 1, 1))
        zombie.isNoAi = true
        led.lookAt(EntityAnchorArgument.Anchor.EYES, zombie.eyePosition)
        fun use(domain: RiteDomain) {
            led.setItemInHand(InteractionHand.MAIN_HAND, Charms.of(domain))
            led.mainHandItem.use(helper.level, led, InteractionHand.MAIN_HAND)
        }
        val whole = zombie.health
        use(RiteDomain.SUN)
        later(helper, 15) {
            helper.assertTrue(zombie.health < whole - 8 && zombie.isOnFire, "сонце не палить нечисть")
            val pig = helper.spawn(EntityTypes.PIG, BlockPos(4, 1, 1))
            zombie.discard()
            use(RiteDomain.STORM)
            val from = pig.position()
            later(helper, 25) {
                helper.assertTrue(pig.position().distanceTo(from) > 2.5, "порив не зніс: ${pig.position().distanceTo(from)}")
                pig.discard()
                led.addEffect(net.minecraft.world.effect.MobEffectInstance(MobEffects.BLINDNESS, 400))
                use(RiteDomain.KNOWLEDGE)
                later(helper, 12) {
                    helper.assertFalse(led.hasEffect(MobEffects.BLINDNESS), "пелена не спала")
                    use(RiteDomain.MYSTERY)
                    later(helper, 12) {
                        val hunter = helper.spawn(EntityTypes.ZOMBIE, BlockPos(4, 1, -8))
                        hunter.target = led
                        helper.assertTrue(hunter.target == null, "крізь туман видно")
                        hunter.discard()
                        done(helper, led)
                    }
                }
            }
        }
    }

    /** A wall left standing: no enemy inside, no arrow either; one's own arrow flies out. */
    @GameTest(maxTicks = 900, skyAccess = true)
    fun towerRiteLeavesAWall(helper: GameTestHelper) {
        val led = leader(helper, "WhiteTower", 7, "rite-mason")
        candle(helper, 4, 3, null)
        lay(helper, ItemStack(Items.LAPIS_LAZULI))
        later(helper, 3) {
            // Still smarting from a blow taken before: that one tears nothing.
            led.hurtTime = 10
            cast(led)
            lead(helper, led) {
                val whole = led.health
                val zombie = helper.spawn(EntityTypes.HUSK, BlockPos(4, 1, 11)).also { it.target = led }
                var top = 0.0
                each(helper) { top = maxOf(top, zombie.y - led.y) }
                later(helper, 25) {
                    val arrow = Arrow(EntityTypes.ARROW, helper.level).also { it.setPos(helper.at(4, -4).add(0.0, 1.5, 0.0)); it.setDeltaMovement(0.0, 0.05, 1.6) }
                    helper.level.addFreshEntity(arrow)
                    helper.assertTrue(zombie.position().distanceTo(led.position()) > 4.2, "ворог усередині: ${zombie.position().distanceTo(led.position())}")
                    later(helper, 20) {
                        helper.assertTrue(arrow.position().distanceTo(led.position()) > 3.6, "стріла пролетіла: ${arrow.position().distanceTo(led.position())}")
                        helper.assertTrue(led.health >= whole, "господаря поранено")
                        helper.assertTrue(top < 1.3, "ворог злетів над стіною: $top")
                        zombie.discard(); arrow.discard()
                        done(helper, led)
                    }
                }
            }
        }
    }

    /** Bread in four corners and a walk against the clock: a day of luck; walked the other way it is only a walk. */
    @GameTest(maxTicks = 300, skyAccess = true)
    fun towerRiteOfLuckIsWalked(helper: GameTestHelper) {
        val led = leader(helper, "Fool", 9, "rite-lucky")
        led.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY)
        val corners = listOf(2 to 5, 5 to 5, 5 to 2, 2 to 2)
        val breads = corners.map { (x, z) -> lay(helper, ItemStack(Items.BREAD), x, z) }
        fun step(index: Int) { val (x, z) = corners[index]; helper.at(x, z).let { led.snapTo(it.x, it.y, it.z) } }
        led.snapTo(helper.at(1, 6))
        later(helper, 15) {
            cast(led, COMMON)
            later(helper, 3) { step(0) }
            later(helper, 6) { step(3) }
            later(helper, 10) {
                helper.assertFalse(AbilityServices.scheduling.isRunning(led.uuid, COMMON), "неправильний кут зараховано")
                helper.assertTrue(breads.all { it.isAlive }, "хліб узято дарма")
                led.snapTo(helper.at(1, 6))
                cast(led, COMMON)
                for (i in 0..3) later(helper, 4L + i * 5) { step(i) }
                later(helper, 30) {
                    helper.assertTrue(led.hasEffect(MobEffects.LUCK), "удачі немає")
                    helper.assertTrue(breads.none { it.isAlive }, "хліб лишився")
                    done(helper, led)
                }
            }
        }
    }

    /** Where somebody died the bone speaks, where nobody did it refuses; the mirror remembers who passed. */
    @GameTest(maxTicks = 1100, skyAccess = true)
    fun towerRiteAsksTheDeadAndTheMirror(helper: GameTestHelper) {
        val led = leader(helper, "WhiteTower", 7, "rite-medium")
        altar(helper, RiteDomain.NIGHT)
        val bone = lay(helper, ItemStack(Items.BONE))
        val victim = helper.spawn(EntityTypes.VILLAGER, BlockPos(6, 1, 1))
        later(helper, 30) {
            victim.hurtServer(helper.level, helper.level.damageSources().playerAttack(led), 100f)
            later(helper, 4) {
                cast(led)
                helper.assertTrue(Ceremonies.stageOf(led.uuid) == Stage.WALL, "мертвого не почуто")
                lead(helper, led) {
                    helper.assertTrue(!bone.isAlive, "кістка ціла")
                    AbilityServices.cooldowns.forget(led.uuid)
                    lay(helper, ItemStack(Items.GLASS))
                    lay(helper, ItemStack(Items.AMETHYST_SHARD))
                    cast(led)
                    helper.assertTrue(Ceremonies.stageOf(led.uuid) == Stage.WALL, "дзеркало нікого не пам'ятає")
                    lead(helper, led) { done(helper, led) }
                }
            }
        }
    }

    /** Blood for knowledge: one power more is understood, and it costs health and sanity. */
    @GameTest(maxTicks = 700, skyAccess = true)
    fun towerRiteOfASecretDeed(helper: GameTestHelper) {
        val led = leader(helper, "WhiteTower", 7, "rite-secret")
        altar(helper, RiteDomain.SUN)
        val before = Library.of(led)
        val sane = AbilityServices.beyonders.of(led.uuid)!!.sanityLoss.scale
        later(helper, 3) {
            cast(led)
            helper.assertTrue(Ceremonies.stageOf(led.uuid) == null, "порожній вівтар без крові відповів")
            led.setShiftKeyDown(true)
            later(helper, 2) {
                cast(led)
                led.setShiftKeyDown(false)
                lead(helper, led) {
                    val learnt = Library.of(led).filter { (power, degree) -> degree == Library.Degree.UNDERSTOOD && before[power] != degree }
                    helper.assertTrue(learnt.size == 1, "вивчено: $learnt")
                    helper.assertTrue(AbilityServices.beyonders.of(led.uuid)!!.sanityLoss.scale > sane, "таємниця нічого не коштувала")
                    done(helper, led)
                }
            }
        }
    }

    // ── The puppet ──────────────────────────────────────────────────────────

    /** Work of one test, by its own clock: the game's own list cannot be added to from within itself at every tick. */
    private class Script {
        private val works = ArrayList<Pair<Int, () -> Unit>>()
        private val steady = ArrayList<() -> Unit>()
        var now = 0
        fun tick() {
            now++
            val due = works.filter { it.first <= now }
            works -= due.toSet()
            due.forEach { it.second() }
            steady.toList().forEach { it() }
        }
        fun later(delay: Int, work: () -> Unit) { works += (now + delay) to work }
        fun each(work: () -> Unit) { steady += work }
    }

    private val scripts = HashMap<GameTestHelper, Script>()

    private fun script(helper: GameTestHelper): Script = scripts.getOrPut(helper) { Script().also { helper.onEachTick(it::tick) } }

    private fun later(helper: GameTestHelper, delay: Long, work: () -> Unit) = script(helper).later(delay.toInt(), work)

    private fun each(helper: GameTestHelper, work: () -> Unit) = script(helper).each(work)

    /** Leads the rite as a player would: turns, looks at each wick in its order, stands, and says goodbye. [then]: when it is over. */
    private fun lead(helper: GameTestHelper, led: ServerPlayer, onStage: (Stage) -> Unit = {}, then: () -> Unit) {
        var over = false
        each(helper) {
            if (over) return@each
            val stage = Ceremonies.stageOf(led.uuid)
            if (stage == null) {
                over = true
                then()
                return@each
            }
            onStage(stage)
            val order = listOf(3 to 2, 5 to 2, 4 to 3).filter { (x, z) -> helper.getBlockState(BlockPos(x, 1, z)).block is AbstractCandleBlock }
            when (stage) {
                Stage.WALL -> turnBy(led)
                Stage.CANDLES -> order.firstOrNull { (x, z) -> !lit(helper, x, z) }?.let { (x, z) -> look(helper, led, x, z) }
                Stage.FAREWELL -> order.lastOrNull { (x, z) -> lit(helper, x, z) }?.let { (x, z) -> look(helper, led, x, z) }
                else -> Unit
            }
        }
    }

    private fun turnBy(led: ServerPlayer) { led.yRot += 8f }

    private fun look(helper: GameTestHelper, led: ServerPlayer, x: Int, z: Int) =
        led.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atLowerCornerOf(helper.absolutePos(BlockPos(x, 1, z))).add(0.5, 0.42, 0.5))

    private fun leader(helper: GameTestHelper, pathway: String, sequence: Int, name: String): ServerPlayer {
        helper.floor()
        script(helper)
        val player = helper.player(4, 5, name)
        Ascension.bestow(player, ModPathways.byName(pathway)!!, Sequence(sequence))
        AbilityServices.beyonders.of(player.uuid)!!.let { it.setSpirituality(me.vangoo.domain.valueobjects.Spirituality.full(it.maxSpirituality)) }
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack(Items.IRON_SWORD))
        player.yRot = 180f
        return player
    }

    private fun candle(helper: GameTestHelper, x: Int, z: Int, colour: DyeColor?) {
        val block: Block = colour?.let(Blocks.DYED_CANDLE::pick) ?: Blocks.CANDLE
        helper.setBlock(x, 1, z, block)
    }

    private fun altar(helper: GameTestHelper, domain: RiteDomain) {
        candle(helper, 3, 2, DyeColor.byName(domain.candles.first, null))
        candle(helper, 5, 2, DyeColor.byName(domain.candles.second, null))
        candle(helper, 4, 3, null)
    }

    private fun lay(helper: GameTestHelper, stack: ItemStack, x: Int = 4, z: Int = 2): ItemEntity {
        val at = helper.at(x, z)
        return ItemEntity(helper.level, at.x, at.y + 0.05, at.z, stack, 0.0, 0.0, 0.0).also { it.setPickUpDelay(20); helper.level.addFreshEntity(it) }
    }

    private fun items(helper: GameTestHelper) = helper.level.getEntitiesOfClass(ItemEntity::class.java, AABB.ofSize(helper.at(4, 3), 12.0, 8.0, 12.0))

    private fun lit(helper: GameTestHelper, x: Int, z: Int) = helper.getBlockState(BlockPos(x, 1, z)).let { it.block is AbstractCandleBlock && AbstractCandleBlock.isLit(it) }

    private fun cast(led: ServerPlayer, identity: AbilityIdentity = TOWER) = AbilityRequests.cast(led, identity)

    private fun done(helper: GameTestHelper, vararg players: ServerPlayer) {
        players.forEach { it.level().server.playerList.remove(it) }
        helper.succeed()
    }

    private companion object {
        val TOWER: AbilityIdentity = AbilityIdentity.of("whitetower_ritual_magic")
        val COMMON: AbilityIdentity = AbilityIdentity.of("common_ritual_magic")
    }
}
