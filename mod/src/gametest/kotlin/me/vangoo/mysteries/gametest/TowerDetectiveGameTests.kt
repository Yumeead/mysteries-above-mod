package me.vangoo.mysteries.gametest

import java.util.UUID
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.Disguise
import me.vangoo.mysteries.ability.Numbness
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.net.payload.TowerPayload.Fact.Kind
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.whitetower.Library
import me.vangoo.mysteries.pathways.whitetower.Scenes
import me.vangoo.mysteries.pathways.whitetower.Weakness
import me.vangoo.mysteries.pathways.whitetower.abilities.CrimeReconstruction
import me.vangoo.mysteries.pathways.whitetower.abilities.Deduction
import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.commands.arguments.EntityAnchorArgument
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.entity.ChestBlockEntity
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.Vec3

/** The Student and the Detective (White Tower plan §7.3–7.4): what is recorded, what is made of it, and where a blow tells. */
class TowerDetectiveGameTests {

    /** Somebody robs a chest and kills a villager; the Detective comes after, sees it, and knows whom to look for. */
    @GameTest(maxTicks = 400, skyAccess = true)
    fun towerDetectiveSolvesARobbery(helper: GameTestHelper) {
        val seer = beyonder(helper, 1, 7, "WhiteTower", "tower-detective", 7)
        val thief = helper.player(2, 2, "tower-thief")
        val pos = BlockPos(3, 1, 3)
        helper.setBlock(pos, Blocks.CHEST)
        val chest = helper.level.getBlockEntity(helper.absolutePos(pos)) as ChestBlockEntity
        chest.setItem(0, ItemStack(Items.DIAMOND, 5))
        chest.setItem(1, ItemStack(Items.BREAD, 3))
        val villager = helper.spawn(EntityTypes.VILLAGER, BlockPos(4, 1, 2))
        villager.setNoAi(true)
        turn(seer, thief.eyePosition)
        helper.runAfterDelay(26) {
            val at = helper.absolutePos(pos)
            thief.gameMode.useItemOn(thief, helper.level, ItemStack.EMPTY, InteractionHand.MAIN_HAND, BlockHitResult(Vec3.atCenterOf(at), Direction.UP, at, false))
        }
        helper.runAfterDelay(30) {
            helper.assertTrue(thief.containerMenu !== thief.inventoryMenu, "скриня не відкрилась")
            // The diamonds go by shift-click; the bread is only moved about inside.
            thief.containerMenu.clicked(0, 0, ContainerInput.QUICK_MOVE, thief)
            thief.containerMenu.clicked(1, 0, ContainerInput.PICKUP, thief)
            thief.containerMenu.clicked(9, 0, ContainerInput.PICKUP, thief)
        }
        helper.runAfterDelay(34) { thief.closeContainer() }
        helper.runAfterDelay(38) { villager.hurtServer(helper.level, thief.damageSources().playerAttack(thief), 100f) }
        for (n in 1..20) helper.runAfterDelay(40L + n) { thief.setPos(thief.x + 0.4, thief.y, thief.z); thief.setOnGround(true) }
        helper.runAfterDelay(66) {
            val seen = Scenes.near(helper.level, seer.position(), 10.0)
            val told = seen.map { "${it.kind} ${it.actor?.name} ${it.victim?.name ?: ""} ${it.item} ${it.slots}" }
            val took = seen.filter { it.kind == Scenes.Kind.TOOK }
            helper.assertTrue(took.size == 1 && took[0].item.`is`(Items.DIAMOND) && took[0].item.count == 5 && took[0].actor?.name == "tower-thief" && took[0].slots == listOf(0), "взяте: $told")
            helper.assertTrue(seen.any { it.kind == Scenes.Kind.DEATH && it.actor?.name == "tower-thief" }, "смерть: $told")
            helper.assertTrue(Scenes.takenFrom(helper.level, helper.absolutePos(pos), seer.uuid).size == 1 && Scenes.takenFrom(helper.level, helper.absolutePos(pos), thief.uuid).isEmpty(), "сліди крадіжки у скрині")
            helper.level.server.playerList.remove(thief)
        }
        helper.runAfterDelay(70) {
            val story = checkNotNull(Scenes.story(helper.level, seer.position(), 16.0, Scenes.WINDOW, seer.uuid)) { "Історії немає" }
            val n = story.parts.indexOfFirst { it.track.name == "tower-thief" }
            helper.assertTrue(n >= 0 && story.scene.actors.all { it.face.isEmpty }, "у сцені є обличчя або немає крадія")
            helper.assertTrue(Scenes.way(story.parts[n], 1800).size >= 5, "сліди: ${Scenes.way(story.parts[n], 1800).size}")
            cast(seer, SCENE)
        }
        helper.runAfterDelay(74) { helper.assertTrue(CrimeReconstruction.lengthOf(seer) != null, "сцена не постала") }
        // The clock stands where the thief is alone; the eyes stay on them.
        for (tick in 116..150) helper.runAfterDelay(tick.toLong()) {
            val scene = Scenes.story(helper.level, seer.position(), 16.0, Scenes.WINDOW, seer.uuid)!!
            val n = scene.parts.indexOfFirst { it.track.name == "tower-thief" }
            val now = scene.scene.moments.first { it.kind == Scenes.Kind.DEATH.ordinal }.tick + 21f
            CrimeReconstruction.turn(seer, now)
            turn(seer, scene.scene.at.add(scene.scene.actors[n].at(now)!!).add(0.0, 1.1, 0.0))
        }
        helper.runAfterDelay(152) {
            helper.assertTrue(CrimeReconstruction.knows(seer, thief.uuid), "крадія не впізнано")
            cast(seer, SCENE)
        }
        helper.runAfterDelay(155) {
            helper.assertTrue(CrimeReconstruction.lengthOf(seer) == null, "повторне застосування не завершило сцену")
            done(helper, seer)
        }
    }

    /** A power used an hour ago is seen all the same, once the clock goes past it; and where nothing happened there is no scene. */
    @GameTest(maxTicks = 300, skyAccess = true)
    fun towerDetectiveLearnsFromAScene(helper: GameTestHelper) {
        val seer = beyonder(helper, 4, 6, "WhiteTower", "tower-late", 7)
        val singer = beyonder(helper, 4, 2, "Sun", "tower-gone", 9)
        // Up at the sky: in the full set somebody sings in the next test, right before the eyes.
        turn(seer, seer.eyePosition.add(0.0, 5.0, 0.1))
        helper.runAfterDelay(4) { cast(singer, SINGING) }
        helper.runAfterDelay(30) {
            helper.assertTrue(SINGING !in Library.of(seer), "побачено спиною")
            turn(seer, seer.eyePosition.add(0.0, 0.0, 5.0))
            cast(seer, SCENE)
        }
        helper.runAfterDelay(80) {
            CrimeReconstruction.turn(seer, 0f)
        }
        helper.runAfterDelay(84) { CrimeReconstruction.turn(seer, CrimeReconstruction.lengthOf(seer)!!.toFloat()) }
        helper.runAfterDelay(90) {
            helper.assertTrue(Library.of(seer)[SINGING] == Library.Degree.SEEN, "сила зі сцени не на полиці")
            done(helper, seer, singer)
        }
    }

    /** A mask put on half way is another cast; nothing said of them carries a face. */
    @GameTest(maxTicks = 100, skyAccess = true)
    fun towerDetectiveKeepsMasksApart(helper: GameTestHelper) {
        helper.floor()
        val faceless = helper.player(2, 2, "tower-mask")
        val other = helper.player(6, 6, "tower-face")
        val victim = helper.spawn(EntityTypes.VILLAGER, BlockPos(3, 1, 2)).also { it.setNoAi(true) }
        helper.runAfterDelay(6) { victim.hurtServer(helper.level, faceless.damageSources().playerAttack(faceless), 1f) }
        helper.runAfterDelay(10) { Disguise.wear(faceless, Disguise.faceOf(other)) }
        helper.runAfterDelay(40) { victim.hurtServer(helper.level, faceless.damageSources().playerAttack(faceless), 100f) }
        helper.runAfterDelay(46) {
            val story = Scenes.story(helper.level, faceless.position(), 8.0, Scenes.WINDOW, UUID.randomUUID())!!
            val mine = story.parts.filter { it.track.id == faceless.uuid }
            helper.assertTrue(mine.size == 2 && mine.count { it.mask?.face?.name == "tower-face" } == 1, "зліпків: ${mine.map { it.mask?.face?.name }}")
            Disguise.remove(faceless)
            done(helper, faceless, other)
        }
    }

    /** Three blows seen by the hand: the hand is the weak place, and one blow there takes both hands. */
    @GameTest(maxTicks = 300, skyAccess = true)
    fun towerDetectiveBreaksAHand(helper: GameTestHelper) {
        val student = beyonder(helper, 4, 5, "WhiteTower", "tower-student", 8)
        val zombie = helper.spawn(EntityTypes.ZOMBIE, BlockPos(4, 1, 2)).also { it.setNoAi(true); it.setItemSlot(EquipmentSlot.HEAD, ItemStack(Items.IRON_HELMET)) }
        zombie.yBodyRot = 0f; zombie.yHeadRot = 0f; zombie.yRot = 0f
        zombie.getAttribute(Attributes.MAX_HEALTH)!!.baseValue = 200.0
        zombie.health = 200f
        helper.runAfterDelay(4) { turn(student, zombie.boundingBox.center); cast(student, DEDUCTION) }
        helper.runAfterDelay(6) { helper.assertTrue(Deduction.caughtBy(student) == 0, "доказ узявся нізвідки"); turn(student, Weakness.HAND.spot(zombie)) }
        for (n in 0..2) helper.runAfterDelay(10L + n * 45) { zombie.swing(InteractionHand.MAIN_HAND) }
        helper.runAfterDelay(125) {
            helper.assertTrue(Deduction.weakIn(student) == Weakness.HAND, "слабке місце: ${Deduction.weakIn(student)}, доказів ${Deduction.caughtBy(student)}")
            // Elsewhere it is only a blow.
            turn(student, Weakness.HEAD.spot(zombie).add(0.0, 0.1, 0.0))
            zombie.hurtServer(helper.level, student.damageSources().playerAttack(student), 1f)
            helper.assertTrue(Deduction.weakIn(student) == Weakness.HAND && !Numbness.isNumb(zombie, Numbness.Limb.HANDS), "удар у голову витратив руку")
            turn(student, Weakness.HAND.spot(zombie))
        }
        helper.runAfterDelay(140) {
            zombie.hurtServer(helper.level, student.damageSources().playerAttack(student), 1f)
            helper.assertTrue(Deduction.weakIn(student) == null && Numbness.isNumb(zombie, Numbness.Limb.HANDS), "рука ціла")
            val before = student.health
            zombie.doHurtTarget(helper.level, student)
            helper.assertTrue(student.health == before, "заніміла рука вдарила")
        }
        helper.runAfterDelay(200) {
            helper.assertTrue(!Numbness.isNumb(zombie, Numbness.Limb.HANDS), "рука не відійшла")
            done(helper, student)
        }
    }

    /** Whom one has read gives a clue at once; and a back turned twice is struck twice as hard, from behind alone. */
    @GameTest(maxTicks = 200, skyAccess = true)
    fun towerDetectiveKnowsWhatWasRead(helper: GameTestHelper) {
        val student = beyonder(helper, 4, 6, "WhiteTower", "tower-reader", 8)
        val cow = helper.spawn(EntityTypes.COW, BlockPos(4, 1, 3)).also { it.setNoAi(true) }
        cow.yBodyRot = 180f; cow.yHeadRot = 180f; cow.yRot = 180f
        cow.getAttribute(Attributes.MAX_HEALTH)!!.baseValue = 100.0
        cow.health = 100f
        Library.quench(student, listOf(Library.nameOf(cow)))
        helper.runAfterDelay(4) { turn(student, cow.boundingBox.center); cast(student, DEDUCTION) }
        helper.runAfterDelay(5) { helper.assertTrue(Deduction.caughtBy(student) == 1, "готовий доказ: ${Deduction.caughtBy(student)}"); turn(student, Weakness.BACK.spot(cow)) }
        helper.runAfterDelay(70) {
            helper.assertTrue(Deduction.weakIn(student) == Weakness.BACK, "слабке місце: ${Deduction.weakIn(student)}, доказів ${Deduction.caughtBy(student)}")
            val before = cow.health
            cow.hurtServer(helper.level, student.damageSources().playerAttack(student), 5f)
            helper.assertTrue(before - cow.health == 10f, "удар у спину: ${before - cow.health}")
            done(helper, student)
        }
    }

    /** The Detective's body: faster, up a whole block at a stride, one heart more, and nothing left of the old strengthening. */
    @GameTest(maxTicks = 60, skyAccess = true)
    fun towerDetectiveIsNimble(helper: GameTestHelper) {
        val seer = beyonder(helper, 4, 4, "WhiteTower", "tower-nimble", 7)
        helper.runAfterDelay(2) {
            helper.assertTrue(seer.getAttributeValue(Attributes.STEP_HEIGHT) >= 1.0, "крок: ${seer.getAttributeValue(Attributes.STEP_HEIGHT)}")
            helper.assertTrue(seer.getAttributeValue(Attributes.MAX_HEALTH) == 22.0, "здоров'я: ${seer.getAttributeValue(Attributes.MAX_HEALTH)}")
            Numbness.strike(seer, Numbness.Limb.LEGS, 10)
            helper.assertTrue(seer.getAttributeValue(Attributes.JUMP_STRENGTH) == 0.0, "занімілі ноги стрибають")
        }
        helper.runAfterDelay(30) {
            helper.assertTrue(seer.getAttributeValue(Attributes.JUMP_STRENGTH) > 0.4, "ноги не відійшли")
            done(helper, seer)
        }
    }

    private fun beyonder(helper: GameTestHelper, x: Int, z: Int, pathway: String, name: String, sequence: Int): ServerPlayer {
        helper.floor()
        return helper.player(x, z, name).also { player ->
            Ascension.bestow(player, ModPathways.byName(pathway)!!, Sequence(sequence))
            AbilityServices.beyonders.of(player.uuid)!!.let { it.setSpirituality(Spirituality.full(it.maxSpirituality)) }
        }
    }

    private fun cast(player: ServerPlayer, power: String) {
        AbilityServices.cooldowns.forget(player.uuid)
        println("TOWER DETECTIVE $power ${AbilityRequests.cast(player, AbilityIdentity.of(power))}")
    }

    private fun turn(player: ServerPlayer, at: Vec3) {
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
        const val SCENE = "whitetower_crime_reconstruction"
        const val DEDUCTION = "whitetower_deduction"
        const val SINGING = "sun_singing"
    }
}
