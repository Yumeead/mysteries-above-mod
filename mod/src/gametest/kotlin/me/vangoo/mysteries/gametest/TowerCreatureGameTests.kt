package me.vangoo.mysteries.gametest

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.Numbness
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.creature.CreatureRegistries
import me.vangoo.mysteries.creature.CreatureSkill
import me.vangoo.mysteries.creature.Creatures
import me.vangoo.mysteries.creature.fits
import me.vangoo.mysteries.creature.release
import me.vangoo.mysteries.event.CreatureCast
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.whitetower.abilities.Analysis
import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items

/** What creatures of the White Tower do with its powers, and what each of them is beaten by. */
class TowerCreatureGameTests {

    /** The weapon it has read does it half the harm; another one does it all. */
    @GameTest(maxTicks = 90, skyAccess = true, padding = PADDING)
    fun towerCreatureReadsTheWeapon(helper: GameTestHelper) {
        helper.floor()
        val beast = helper.creature("whitetower_cave_monkey_8", 4, 2)
        val player = helper.sturdy(4, 4)
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack(Items.IRON_SWORD))
        val before = helper.struck(beast, player)
        helper.use("read_weapon", beast, player)
        helper.runAfterDelay(40) {
            helper.assertTrue(!helper.skill("read_weapon").fits(beast, player), "читає вже прочитане")
            val read = helper.struck(beast, player)
            helper.assertTrue(read < before * 0.6f, "прочитана зброя б'є як била: $read проти $before")
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack(Items.IRON_AXE))
            val other = helper.struck(beast, player)
            helper.assertTrue(other > before * 0.9f, "чужа зброя теж ослабла: $other проти $before")
            helper.succeed()
        }
    }

    /** The blow comes back, with the raise of the weapon before it; whoever has stepped off is not hit. */
    @GameTest(maxTicks = 120, skyAccess = true, padding = PADDING)
    fun towerCreatureApesTheBlow(helper: GameTestHelper) {
        helper.floor()
        val beast = helper.creature("whitetower_cave_monkey_8", 4, 2)
        val player = helper.sturdy(4, 4)
        helper.assertTrue(!helper.skill("ape").fits(beast, player), "мавпує, хоч його не били")
        helper.struck(beast, player)
        helper.assertTrue(helper.skill("ape").fits(beast, player), "удару не помічено")
        val healthy = player.health
        helper.use("ape", beast, player)
        helper.runAfterDelay(12) { helper.assertTrue(player.health == healthy, "удар прийшов без замаху") }
        helper.runAfterDelay(30) {
            helper.assertTrue(player.health < healthy, "удар не повернувся")
            helper.assertTrue(!helper.skill("ape").fits(beast, player), "один удар повертає двічі")
            helper.assertTrue(beast.mainHandItem.item !== Items.IRON_SWORD, "показана зброя справжня")
            beast.setPos(helper.at(4, 2))
            helper.struck(beast, player)
            helper.use("ape", beast, player)
            player.setPos(helper.at(4, 9))
            player.health = player.maxHealth
        }
        helper.runAfterDelay(70) {
            helper.assertTrue(player.health == player.maxHealth, "дістало того, хто відступив")
            helper.succeed()
        }
    }

    /** Whoever has just struck is weak in the hand; a hand that is broken does not obey. A shield keeps it whole. */
    @GameTest(maxTicks = 140, skyAccess = true, padding = PADDING)
    fun towerCreatureFindsTheWeakSpot(helper: GameTestHelper) {
        helper.floor()
        val beast = helper.creature("whitetower_phantom_python_7", 4, 2)
        val player = helper.sturdy(4, 5)
        player.look(beast.eyePosition)
        player.setOnGround(true)
        val skill = helper.skill("deduction_keen")
        helper.assertTrue(!skill.fits(beast, player), "той, хто стоїть спокійно, видав себе")
        player.swing(InteractionHand.MAIN_HAND)
        helper.assertTrue(skill.fits(beast, player), "замаху не помічено")
        helper.use("deduction_keen", beast, player)
        helper.runAfterDelay(15) { helper.assertTrue(!Numbness.isNumb(player, Numbness.Limb.HANDS), "вдарило без попередження") }
        helper.runAfterDelay(34) {
            helper.assertTrue(Numbness.isNumb(player, Numbness.Limb.HANDS), "рука слухається")
        }
        helper.runAfterDelay(90) {
            beast.setPos(helper.at(4, 2))
            player.setPos(helper.at(4, 5))
            player.look(beast.eyePosition)
            player.setItemInHand(InteractionHand.OFF_HAND, ItemStack(Items.SHIELD))
            player.swing(InteractionHand.MAIN_HAND)
            helper.use("deduction_keen", beast, player)
            player.startUsingItem(InteractionHand.OFF_HAND)
        }
        // Nobody ticks a player without a client, and a shield takes a moment to come up.
        for (tick in 91..120) helper.runAfterDelay(tick.toLong()) { player.doTick() }
        helper.runAfterDelay(107) { helper.assertTrue(player.isBlocking, "щит не піднято") }
        helper.runAfterDelay(125) {
            helper.assertTrue(!Numbness.isNumb(player, Numbness.Limb.HANDS), "щит не допоміг")
            helper.succeed()
        }
    }

    /** What it has seen used is what it winds; a blow knocks it out of its hands. */
    @GameTest(maxTicks = 160, skyAccess = true, padding = PADDING)
    fun towerCreatureImitatesWhatItSaw(helper: GameTestHelper) {
        helper.floor()
        val beast = helper.creature("whitetower_chameleon_6", 4, 1)
        val other = helper.creature("door_asmann_6", 7, 1)
        val player = helper.sturdy(4, 7)
        val made = ArrayList<String>()
        val watch = AbilityServices.events.scopeOf(beast.uuid, AbilityIdentity.of("test_watch")).subscribe(CreatureCast::class, 160) { if (it.caster === beast) made += it.power.id }
        AbilityServices.publish(CreatureCast(other, AbilityIdentity.of("fool_air_bullet"), 6))
        player.hurtServer(helper.level, helper.level.damageSources().generic(), 1f)
        val healthy = player.health
        fun again() = helper.use("imitation", beast, player)
        again()
        helper.runAfterDelay(20) { helper.assertTrue(player.health == healthy && made.isEmpty(), "вийшло раніше, ніж склалось") }
        // It goes wrong one time in five: then it is wound again.
        helper.runAfterDelay(45) { if (made.isEmpty()) again() }
        helper.runAfterDelay(90) {
            helper.assertTrue(made.firstOrNull() == "fool_air_bullet" || made.isEmpty(), "склало не те, що бачило: $made")
            made.clear()
            again()
        }
        helper.runAfterDelay(100) { helper.struck(beast, player) }
        helper.runAfterDelay(140) {
            watch.cancel()
            helper.assertTrue(made.isEmpty(), "удар не вибив: $made")
            helper.succeed()
        }
    }

    /** It follows the current of whoever has cast before it; out of its sight the thread is lost. */
    @GameTest(maxTicks = 160, skyAccess = true, padding = PADDING)
    fun towerCreatureTearsACurrent(helper: GameTestHelper) {
        helper.floor()
        val beast = helper.creature("whitetower_chameleon_6", 4, 1)
        val player = helper.sturdy(4, 7)
        helper.assertTrue(!helper.skill("analysis").fits(beast, player), "розбирає те, чого не було")
        AbilityServices.publish(CreatureCast(player, AbilityIdentity.of("fool_air_bullet"), 6))
        helper.assertTrue(helper.skill("analysis").fits(beast, player), "сили не помічено")
        helper.use("analysis", beast, player)
        helper.runAfterDelay(10) {
            for (x in 1..7) for (y in 1..4) helper.setBlock(net.minecraft.core.BlockPos(x, y, 4), net.minecraft.world.level.block.Blocks.STONE)
        }
        helper.runAfterDelay(50) {
            helper.assertTrue(!Analysis.sawThrough(beast.uuid, player.uuid), "побачило крізь стіну")
            for (x in 1..7) for (y in 1..4) helper.setBlock(net.minecraft.core.BlockPos(x, y, 4), net.minecraft.world.level.block.Blocks.AIR)
            helper.use("analysis", beast, player)
        }
        helper.runAfterDelay(100) {
            helper.assertTrue(Analysis.sawThrough(beast.uuid, player.uuid), "течію не розірвано")
            helper.succeed()
        }
    }

    /** A wound that is fresh is torn open again; a blow to the holder breaks the glass. */
    @GameTest(maxTicks = 240, skyAccess = true, padding = PADDING)
    fun towerCreatureHoldsAMirror(helper: GameTestHelper) {
        helper.floor()
        val beast = helper.creature("whitetower_void_beholder_5", 4, 1)
        val player = helper.sturdy(4, 7)
        helper.assertTrue(!helper.skill("mirror_curse").fits(beast, player), "щипає неушкодженого")
        fun wound() { player.health = player.maxHealth; player.invulnerableTime = 0; player.hurtServer(helper.level, helper.level.damageSources().generic(), 10f) }
        wound()
        helper.assertTrue(helper.skill("mirror_curse").fits(beast, player), "рани не видно")
        var healthy = player.health
        helper.use("mirror_curse", beast, player)
        helper.runAfterDelay(25) { helper.assertTrue(player.health == healthy, "потягло без попередження") }
        helper.runAfterDelay(34) { helper.assertTrue(Restraints.isRestrained(player), "защип не втримав") }
        helper.runAfterDelay(95) {
            val torn = healthy - player.health
            helper.assertTrue(torn in 5.5f..8.5f, "рана розійшлась на $torn замість семи")
            wound()
            healthy = player.health
            helper.use("mirror_curse", beast, player)
        }
        helper.runAfterDelay(110) { helper.struck(beast, player) }
        helper.runAfterDelay(180) {
            helper.assertTrue(player.health == healthy, "розбите дзеркало тягне: ${healthy - player.health}")
            helper.succeed()
        }
    }

    /** A spell goes together, flies and hurts whom it is meant for, and not the fellow beast beside; a blow scatters it. */
    @GameTest(maxTicks = 200, skyAccess = true, padding = PADDING)
    fun towerCreatureComposesASpell(helper: GameTestHelper) {
        helper.floor()
        val beast = helper.creature("whitetower_void_beholder_5", 4, 1)
        val fellow = helper.creature("whitetower_cave_monkey_8", 5, 7)
        val player = helper.sturdy(4, 7)
        beast.target = player
        val healthy = player.health
        helper.use("spellcast", beast, player)
        helper.runAfterDelay(12) { helper.struck(beast, player) }
        helper.runAfterDelay(70) {
            helper.assertTrue(player.health == healthy, "розсипане заклинання влучило")
            fellow.health = fellow.maxHealth
            // Burning grass knows no kin.
            fellow.addEffect(MobEffectInstance(MobEffects.FIRE_RESISTANCE, 400))
            beast.health = beast.maxHealth
            helper.use("spellcast", beast, player)
        }
        helper.runAfterDelay(90) { helper.assertTrue(player.health == healthy, "вилетіло, не склавшись") }
        helper.runAfterDelay(190) {
            helper.assertTrue(player.health < healthy || player.hasEffect(MobEffects.SLOWNESS), "заклинання нікого не дістало")
            helper.assertTrue(fellow.health == fellow.maxHealth, "зачепило свого: ${fellow.maxHealth - fellow.health}")
            helper.succeed()
        }
    }

    /** What the torn current does to a Beyonder: their power reaches the beast by a quarter weaker. */
    @GameTest(maxTicks = 20, skyAccess = true, padding = PADDING)
    fun towerCreatureTornCurrentWeakens(helper: GameTestHelper) {
        helper.floor()
        val beast = helper.creature("whitetower_chameleon_6", 4, 1)
        val player = helper.sturdy(4, 4)
        Ascension.bestow(player, ModPathways.byName("Fool")!!, Sequence(6))
        val whole = Analysis.reaches(beast, player.uuid)
        Analysis.tear(beast, player, "fool_air_bullet")
        helper.assertTrue(whole == 1.0 && Analysis.reaches(beast, player.uuid) == 0.75, "розірвана течія нічого не міняє")
        helper.succeed()
    }

    /** What a blow of [player]'s with what is in their hand takes from [beast]. */
    private fun GameTestHelper.struck(beast: LivingEntity, player: ServerPlayer): Float {
        beast.health = beast.maxHealth
        beast.invulnerableTime = 0
        beast.hurtServer(level, level.damageSources().playerAttack(player), 10f)
        return (beast.maxHealth - beast.health).also { beast.deltaMovement = net.minecraft.world.phys.Vec3.ZERO }
    }

    private fun ServerPlayer.look(at: net.minecraft.world.phys.Vec3) {
        lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, at)
        yHeadRot = yRot
        yBodyRot = yRot
    }

    private fun GameTestHelper.creature(id: String, x: Int, z: Int): Mob =
        (Creatures.spawn(level, Creatures.creatureKey(modId(id)), at(x, z)) ?: throw AssertionError("Не вдалося викликати $id")).also {
            // Without a will of its own it still falls and flies: the lunge is part of the technique.
            it.goalSelector.removeAllGoals { true }
            it.targetSelector.removeAllGoals { true }
        }

    private fun GameTestHelper.sturdy(x: Int, z: Int): ServerPlayer = player(x, z).also {
        it.addEffect(MobEffectInstance(MobEffects.HEALTH_BOOST, 1000, 19))
        it.health = it.maxHealth
        it.setItemInHand(InteractionHand.MAIN_HAND, ItemStack(Items.IRON_SWORD))
    }

    private fun GameTestHelper.skill(name: String): CreatureSkill =
        Creatures.skill(level, ResourceKey.create(CreatureRegistries.SKILL, modId("whitetower/$name")))!!

    private fun GameTestHelper.use(name: String, caster: LivingEntity, target: LivingEntity) =
        skill(name).release(caster, target, target.position(), 1f)

    private companion object { const val PADDING = 32 }
}
