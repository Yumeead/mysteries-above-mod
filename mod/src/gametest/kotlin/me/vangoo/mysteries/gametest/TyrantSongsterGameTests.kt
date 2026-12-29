package me.vangoo.mysteries.gametest

import net.minecraft.world.effect.MobEffects
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.Ability
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.CastReport
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.net.payload.ChoiceAnswerPayload
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.tyrant.Anger
import me.vangoo.mysteries.pathways.tyrant.Charge
import me.vangoo.mysteries.pathways.tyrant.SeaKin
import me.vangoo.mysteries.pathways.tyrant.Soaked
import me.vangoo.mysteries.pathways.tyrant.Song
import me.vangoo.mysteries.pathways.tyrant.abilities.Eavesdrop
import me.vangoo.mysteries.pathways.tyrant.abilities.LightningStrike
import me.vangoo.mysteries.pathways.tyrant.abilities.WaterControl
import me.vangoo.mysteries.pathways.tyrant.abilities.WindControl
import me.vangoo.mysteries.pathways.visionary.Psyche
import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.core.BlockPos
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.projectile.arrow.Arrow
import net.minecraft.world.entity.projectile.arrow.ThrownTrident
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.LightningRodBlock
import net.minecraft.world.phys.Vec3
import kotlin.math.atan2

/** The Tyrant at Seq. 5 as the server has it: lightning and what it is let into, the four songs, the deluge, the bonds, the call and the Storm Heart. The look is `Tyrant*ClientGameTest`. */
class TyrantSongsterGameTests {

    /** It goes from the one it struck to everybody wet or in metal, further and further, and leaves the dry alone. */
    @GameTest(maxTicks = 70, skyAccess = true, padding = 40)
    fun songsterLightningLeapsOverTheWet(helper: GameTestHelper) {
        val songster = songster(helper, 0, 4)
        val mark = tough(helper, EntityTypes.COW, 8, 4)
        val (wet, further) = tough(helper, EntityTypes.COW, 11, 4) to tough(helper, EntityTypes.COW, 14, 4)
        val clad = tough(helper, EntityTypes.HUSK, 8, 8).also { it.setItemSlot(EquipmentSlot.CHEST, ItemStack(Items.IRON_CHESTPLATE)) }
        val dry = tough(helper, EntityTypes.COW, 9, 6)
        run(helper, 60, mapOf(
            2 to { for (body in listOf(mark, wet, further)) Soaked.soak(body); turn(songster, mark.eyePosition); performed(helper, songster, BOLT, LightningStrike.STRIKE) },
            13 to { helper.assertTrue(lost(mark) == 0f, "вдарило зарано") },
            20 to {
                helper.assertTrue(lost(mark) > 14 && lost(wet) > 8 && lost(further) > 5, "по мокрих: ${lost(mark)}, ${lost(wet)}, ${lost(further)}")
                helper.assertTrue(lost(mark) > lost(wet) && lost(wet) > lost(further), "розряд не слабшає")
                helper.assertTrue(lost(clad) > 12, "метал не притяг, або нежить дістала як усі: ${lost(clad)}")
                helper.assertTrue(lost(dry) == 0f, "сухого зачепило: ${lost(dry)}")
                helper.assertTrue(Restraints.isRestrained(mark) && Restraints.isRestrained(further), "не заціпеніли")
                helper.assertTrue(songster.health == songster.maxHealth, "свій розряд ударив самого")
            },
            45 to { helper.assertTrue(!Restraints.isRestrained(mark), "заціпеніння не минуло") },
        )) { done(helper, songster, mark, wet, further, clad, dry) }
    }

    /** A leap away while the thread rises from the head saves; running does not; a lightning rod takes it all. */
    @GameTest(maxTicks = 110, skyAccess = true, padding = 40)
    fun songsterLightningMissesWhoLeapsAndGoesToTheRod(helper: GameTestHelper) {
        val songster = songster(helper, 0, 4)
        val mark = tough(helper, EntityTypes.COW, 8, 4)
        val rod = BlockPos(10, 1, 9)
        val home = mark.position()
        run(helper, 100, mapOf(
            2 to { turn(songster, mark.eyePosition); performed(helper, songster, BOLT, LightningStrike.STRIKE) },
            12 to { mark.setPos(home.add(0.0, 0.0, -7.0)) },
            25 to { helper.assertTrue(lost(mark) == 0f, "стрибок не врятував: ${lost(mark)}"); mark.setPos(home) },
            30 to { turn(songster, mark.eyePosition); performed(helper, songster, BOLT, LightningStrike.STRIKE) },
            36 to { mark.setPos(home.add(0.0, 0.0, 1.5)) },
            40 to { mark.setPos(home.add(0.0, 0.0, 3.0)) },
            50 to { helper.assertTrue(lost(mark) > 5, "від бігу врятувало"); mark.health = mark.maxHealth; mark.setPos(home); helper.setBlock(rod, Blocks.LIGHTNING_ROD.asList().first()) },
            70 to { turn(songster, mark.eyePosition); performed(helper, songster, BOLT, LightningStrike.STRIKE) },
            86 to {
                helper.assertTrue(lost(mark) == 0f, "громовідвід не взяв удару: ${lost(mark)}")
                helper.assertTrue(helper.getBlockState(rod).getValue(LightningRodBlock.POWERED), "громовідвід мовчить")
            },
        )) { helper.setBlock(rod, Blocks.AIR); done(helper, songster, mark) }
    }

    /** Five blows with a blade; one arrow through everybody to the wall; a trident that calls it down where it lands. */
    @GameTest(maxTicks = 170, skyAccess = true, padding = 40)
    fun songsterLightningGoesIntoTheHand(helper: GameTestHelper) {
        val songster = songster(helper, 0, 4)
        val near = tough(helper, EntityTypes.COW, 2, 4)
        val line = listOf(6, 10, 14).map { tough(helper, EntityTypes.COW, it, 4) }
        val aside = tough(helper, EntityTypes.COW, 10, 8)
        for (y in 1..3) helper.setBlock(17, y, 4, Blocks.STONE)
        val behind = tough(helper, EntityTypes.COW, 19, 4)
        val blows = (6..56 step 10).toList()
        var last = 0f
        run(helper, 160, buildMap {
            put(2) { songster.setItemInHand(InteractionHand.MAIN_HAND, ItemStack(Items.WOODEN_SWORD)); performed(helper, songster, BOLT, LightningStrike.INFUSE); helper.assertTrue(Charge.of(songster) == Charge.Into.HAND, "не в мечі") }
            for ((k, tick) in blows.withIndex()) put(tick) {
                last = near.health
                songster.attack(near)
                val took = last - near.health
                if (k < 5) helper.assertTrue(took > 4 && Restraints.isRestrained(near), "удар $k без розряду: $took")
                else helper.assertTrue(took < 4 && Charge.of(songster) == null, "шостий удар із розрядом: $took, ${Charge.of(songster)}")
            }
            put(66) {
                near.setPos(helper.at(2, 10))
                songster.setItemInHand(InteractionHand.MAIN_HAND, ItemStack(Items.BOW))
                performed(helper, songster, BOLT, LightningStrike.INFUSE)
                helper.assertTrue(Charge.of(songster) == Charge.Into.BOW, "не в луці")
            }
            put(70) { helper.level.addFreshEntity(Arrow(helper.level, songster, ItemStack(Items.ARROW), ItemStack(Items.BOW)).also { it.setPos(songster.eyePosition.add(0.0, -0.5, 0.0)); it.setDeltaMovement(3.0, 0.0, 0.0) }) }
            put(78) {
                helper.assertTrue(line.all { lost(it) > 14 }, "стріла не пройшла крізь усіх: ${line.map(::lost)}")
                helper.assertTrue(lost(aside) == 0f && lost(behind) == 0f, "зачепила не тих: ${lost(aside)}, ${lost(behind)}")
                helper.assertTrue(Charge.of(songster) == null, "заряд лишився після пострілу")
                helper.assertTrue(helper.level.getEntitiesOfClass(Arrow::class.java, songster.boundingBox.inflate(40.0)).isEmpty(), "стріла летить далі")
                aside.setPos(helper.at(8, 8))
            }
            put(86) { songster.setItemInHand(InteractionHand.MAIN_HAND, ItemStack(Items.TRIDENT)); performed(helper, songster, BOLT, LightningStrike.INFUSE) }
            put(90) {
                val from = songster.eyePosition
                helper.level.addFreshEntity(ThrownTrident(helper.level, songster, ItemStack(Items.TRIDENT)).also { it.setPos(from); it.deltaMovement = aside.boundingBox.center.subtract(from).normalize().scale(2.0).add(0.0, 0.1, 0.0) })
            }
            put(125) { helper.assertTrue(lost(aside) > 12, "тризуб без блискавки: ${lost(aside)}") }
        }) { done(helper, songster, near, aside, behind, *line.toTypedArray()) }
    }

    /** A charm drains and then leads to the singer; out of the circle one is free; two Sequences higher hears a song; sung to the end, it leaves anger. */
    @GameTest(maxTicks = 220, skyAccess = true, padding = 48)
    fun songsterCharmLeadsAndLetsGo(helper: GameTestHelper) {
        val songster = songster(helper, 0, 4)
        val listener = beyonder(helper, 8, 4, "charmed", "Door", 5)
        val lucky = beyonder(helper, 6, 7, "charm-flees", "Door", 5)
        val higher = beyonder(helper, 6, 1, "charm-above", "Door", 3)
        val cow = helper.spawn(EntityTypes.COW, BlockPos(9, 1, 6))
        val from = cow.distanceTo(songster)
        fun sway(who: ServerPlayer) = who.getAttached(Psyche.SWAY)?.kind
        fun left(who: ServerPlayer) = AbilityServices.beyonders.of(who.uuid)!!.let { it.spirituality.current.toDouble() / it.maxSpirituality }
        run(helper, 200, mapOf(
            2 to { performed(helper, songster, SONG, "charm") },
            26 to { helper.assertTrue(sway(listener) == Psyche.Sway.Kind.TURN, "перша хвиля не повернула голови: ${sway(listener)}"); helper.assertTrue(left(listener) > 0.99, "перша вже діє") },
            45 to { lucky.setPos(helper.at(18, 4)) },
            75 to { helper.assertTrue(left(listener) < 0.95 && sway(listener) != Psyche.Sway.Kind.FOLLOW, "третя: ${left(listener)}, ${sway(listener)}") },
            110 to {
                helper.assertTrue(sway(listener) == Psyche.Sway.Kind.FOLLOW, "п'ята не веде: ${sway(listener)}")
                helper.assertTrue(sway(lucky) == null, "утікач досі під піснею")
                helper.assertTrue(sway(higher) == null && left(higher) > 0.99, "узяло того, хто на дві послідовності вище")
                helper.assertTrue(cast(songster, BOLT, LightningStrike.INFUSE) is CastReport.Sung, "співаючи, чарує інше")
                listener.setPos(helper.at(18, 7))
            },
            142 to { helper.assertTrue(sway(listener) == null, "поза колом веде далі") },
            160 to { helper.assertTrue(cow.distanceTo(songster) < from - 3, "корова не пішла: $from, ${cow.distanceTo(songster)}, пісня: ${Psyche.has(cow, Psyche.Mark.SONG)}, стежка: ${cow.navigation.path}, стоїть ${cow.position().subtract(helper.at(0, 4))}") },
            184 to {
                helper.assertTrue(Song.of(songster) == null, "співає понад міру")
                helper.assertTrue(Anger.of(songster).stage == 2, "доспівана пісня лишила гнів ${Anger.of(songster)}")
            },
        )) { cow.discard(); listOf(listener, lucky, higher).forEach { gone(helper, it) }; done(helper, songster) }
    }

    /** In a discord beasts go for one another and not for the singer; whoever has heard five waves has no powers. A heavy blow ends it. */
    @GameTest(maxTicks = 160, skyAccess = true, padding = 48)
    fun songsterDiscordSetsThemOnEachOther(helper: GameTestHelper) {
        val songster = songster(helper, 0, 4)
        val listener = beyonder(helper, 5, 1, "discord-hears", "Door", 5)
        val mobs = listOf(BlockPos(6, 1, 5), BlockPos(8, 1, 6), BlockPos(7, 1, 8)).map { helper.spawn(EntityTypes.HUSK, it) }
        run(helper, 150, mapOf(
            2 to { performed(helper, songster, SONG, "discord") },
            76 to {
                helper.assertTrue(mobs.filter { it.isAlive }.all { it.target is LivingEntity && it.target !== songster }, "цілі: ${mobs.map { it.target }}")
                helper.assertTrue(listener.getAttached(Psyche.SWAY)?.kind == Psyche.Sway.Kind.SHADOWS, "не бачить тіней")
                mobs.forEach { it.discard() }
            },
            108 to {
                helper.assertTrue(cast(listener, AbilityIdentity.of("door_blink")) is CastReport.Sung, "після п'ятої сили при ньому")
                val whole = listener.health
                listener.hurtServer(helper.level, helper.level.damageSources().generic(), 4f)
                helper.assertTrue(whole - listener.health > 4.5f, "шкода не більша на чверть: ${whole - listener.health}")
                helper.assertTrue(Song.of(songster) != null, "пісня скінчилась сама")
                songster.hurtServer(helper.level, helper.level.damageSources().generic(), songster.maxHealth * 0.3f)
            },
            112 to { helper.assertTrue(Song.of(songster) == null, "важкий удар не обірвав") },
        )) { gone(helper, listener); done(helper, songster) }
    }

    /** A thunder is one blow after a second of breath: it throws, numbs, what was only begun is lost, and two seconds more there are no powers. */
    @GameTest(maxTicks = 120, skyAccess = true, padding = 48)
    fun songsterThunderThrowsAndInterrupts(helper: GameTestHelper) {
        val songster = songster(helper, 0, 4)
        val listener = beyonder(helper, 4, 4, "thunder-hears", "Tyrant", 6)
        val husk = tough(helper, EntityTypes.HUSK, 3, 7).also { it.isNoAi = false; it.getAttribute(Attributes.MOVEMENT_SPEED)!!.baseValue = 0.0 }
        val (x, z) = listener.x to husk.z
        fun flies() = AbilityServices.scheduling.live.any { it.owner == listener.uuid }
        run(helper, 110, mapOf(
            2 to { performed(helper, songster, SONG, "thunder") },
            16 to { performed(helper, listener, WATER, WaterControl.CURTAIN); helper.assertTrue(flies(), "завіса не триває") },
            20 to { helper.assertTrue(listener.health == listener.maxHealth && !Restraints.isRestrained(listener), "грім до кінця вдиху") },
            30 to {
                helper.assertTrue(!flies(), "почате не зірвано")
                helper.assertTrue(Restraints.isRestrained(listener) && Restraints.isRestrained(husk), "не приголомшило")
            },
            40 to { helper.assertTrue(husk.z - z > 0.8, "не відкинуло: ${husk.z - z}, ${listener.x - x}") },
            68 to { helper.assertTrue(!Restraints.isRestrained(listener) && cast(listener, WIND, WindControl.BLADES) is CastReport.Sung, "сили вернулись разом з руками") },
            100 to { performed(helper, listener, WIND, WindControl.BLADES) },
        )) { gone(helper, listener); done(helper, songster, husk) }
    }

    /** With water by, those of the sea come and fight for the singer, and then go back; without it nobody answers. */
    @GameTest(maxTicks = 700, skyAccess = true, padding = 48)
    fun songsterSeaAnswers(helper: GameTestHelper) {
        val songster = songster(helper, 0, 4)
        fun kin() = helper.level.getEntitiesOfClass(Mob::class.java, songster.boundingBox.inflate(26.0)) { SeaKin.follows(it, songster.uuid) }
        var foe: Mob? = null
        val pool = { block: net.minecraft.world.level.block.Block -> for (px in 6..11) for (pz in 1..7) for (py in -3..0) helper.setBlock(px, py, pz, block) }
        run(helper, 680, mapOf(
            2 to { helper.assertTrue(cast(songster, SONG, "sea").let { it is CastReport.Performed && it.outcome !is AbilityOutcome.Done }, "море озвалось без води"); pool(Blocks.WATER) },
            6 to { performed(helper, songster, SONG, "sea"); foe = tough(helper, EntityTypes.HUSK, 3, 6) },
            150 to {
                helper.assertTrue(kin().size >= 5 && kin().any { it.type === EntityTypes.DROWNED }, "прийшло: ${kin().map { it.type }}")
                helper.assertTrue(kin().none { it.target === songster }, "напали на співця")
            },
            220 to { helper.assertTrue(lost(foe!!) > 0, "не б'ються за співця: ${kin().map { "${it.type} ${it.target}" }}") },
            630 to { helper.assertTrue(kin().isEmpty(), "лишились: ${kin().map { it.type }}") },
        )) { pool(Blocks.STONE); done(helper, songster, foe!!) }
    }

    /** The rain eats whoever stands in the open, and armour too; a roof is a roof. */
    @GameTest(maxTicks = 130, skyAccess = true, padding = 40)
    fun songsterDelugeStopsAtARoof(helper: GameTestHelper) {
        val songster = songster(helper, 0, 4)
        val open = tough(helper, EntityTypes.HUSK, 9, 4).also { it.setItemSlot(EquipmentSlot.CHEST, ItemStack(Items.IRON_CHESTPLATE)) }
        val roofed = tough(helper, EntityTypes.COW, 9, 7)
        for (x in 8..10) for (z in 6..8) helper.setBlock(x, 4, z, Blocks.OAK_PLANKS)
        helper.setBlock(7, 1, 4, Blocks.NETHERRACK); helper.setBlock(7, 2, 4, Blocks.FIRE)
        run(helper, 110, mapOf(
            2 to { turn(songster, helper.at(9, 4)); performed(helper, songster, WATER, WaterControl.DELUGE) },
            30 to { helper.assertTrue(lost(open) == 0f, "ллє, поки куля ще висить") },
            100 to {
                helper.assertTrue(lost(open) > 3 && Soaked.isWet(open), "дощ не їсть: ${lost(open)}")
                helper.assertTrue(open.getItemBySlot(EquipmentSlot.CHEST).damageValue > 4, "броня ціла: ${open.getItemBySlot(EquipmentSlot.CHEST).damageValue}")
                helper.assertTrue(lost(roofed) == 0f, "дах не вберіг: ${lost(roofed)}")
                helper.assertTrue(!helper.getBlockState(BlockPos(7, 2, 4)).`is`(Blocks.FIRE), "вогонь горить під зливою")
            },
        )) { helper.setBlock(7, 1, 4, Blocks.AIR); done(helper, songster, open, roofed) }
    }

    /** Whoever goes at a singer is thrown back by every wave and goes heavily; a light blow does not break the song. */
    @GameTest(maxTicks = 130, skyAccess = true, padding = 48)
    fun songsterIsHardToReach(helper: GameTestHelper) {
        val songster = songster(helper, 0, 4)
        val foe = helper.spawn(EntityTypes.HUSK, BlockPos(6, 1, 4)).also { it.target = songster }
        var least = 99.0
        // Thrown out of the surf one walks freely again until the next wave: the heaviness is watched for all along.
        var heavy = false
        val whole = songster.health
        for (t in 24..118) helper.runAfterDelay(t.toLong()) { least = minOf(least, foe.distanceTo(songster).toDouble()); heavy = heavy || foe.hasEffect(MobEffects.SLOWNESS) }
        run(helper, 120, mapOf(
            2 to { performed(helper, songster, SONG, "discord") },
            60 to { helper.assertTrue(heavy, "ноги не обважніли"); songster.hurtServer(helper.level, helper.level.damageSources().generic(), 4f) },
            64 to { helper.assertTrue(Song.of(songster) != null, "слабкий удар обірвав пісню"); foe.setPos(helper.at(1, 4)) },
            90 to { helper.assertTrue(foe.distanceTo(songster) > 2.5, "впритул не відкинуло: ${foe.distanceTo(songster)}") },
            118 to { helper.assertTrue(songster.health >= whole - 4.5f, "дістали: ${whole - songster.health}, найближче $least") },
        )) { done(helper, songster, foe) }
    }

    /** Aimed at somebody the rain is over them and not at the ground far behind them; one who hangs high has it above them too. */
    @GameTest(maxTicks = 150, skyAccess = true, padding = 48)
    fun songsterDelugeComesOverTheMark(helper: GameTestHelper) {
        val songster = songster(helper, 0, 4)
        val mark = tough(helper, EntityTypes.HUSK, 7, 4)
        val high = tough(helper, EntityTypes.HUSK, 9, 9).also { it.isNoGravity = true; it.setPos(helper.at(9, 9).add(0.0, 7.0, 0.0)) }
        run(helper, 140, mapOf(
            // Over the head of the mark by a hair, as one aims: the look goes on for twenty blocks beyond it.
            2 to { turn(songster, mark.eyePosition); performed(helper, songster, WATER, WaterControl.DELUGE) },
            66 to { helper.assertTrue(lost(mark) > 1 && Soaked.isWet(mark), "дощ не над ціллю: ${lost(mark)}") },
            68 to { AbilityServices.scheduling.stopAll(songster.uuid); turn(songster, high.boundingBox.center); performed(helper, songster, WATER, WaterControl.DELUGE) },
            136 to { helper.assertTrue(lost(high) > 1 && Soaked.isWet(high), "дощ нижче за того, хто висить: ${lost(high)}") },
        )) { done(helper, songster, mark, high) }
    }

    /** Behind a wave of Seq. 5 everybody but its maker slides, and then no longer. */
    @GameTest(maxTicks = 230, skyAccess = true, padding = 40)
    fun songsterWaveLeavesASlickTrail(helper: GameTestHelper) {
        val songster = songster(helper, 0, 4)
        var husk: Mob? = null
        fun slides(body: LivingEntity) = body.getAttributeValue(Attributes.FRICTION_MODIFIER) < 0.2
        run(helper, 220, mapOf(
            2 to { performed(helper, songster, WATER, WaterControl.WAVE) },
            50 to { husk = helper.spawn(EntityTypes.HUSK, BlockPos(5, 1, 4)).also { it.getAttribute(Attributes.MOVEMENT_SPEED)!!.baseValue = 0.0 }; songster.setPos(helper.at(5, 4)); songster.setOnGround(true) },
            60 to { songster.setOnGround(true); helper.assertTrue(slides(husk!!), "не ковзає: ${husk!!.getAttributeValue(Attributes.FRICTION_MODIFIER)}"); helper.assertTrue(!slides(songster), "ковзає сам") },
            210 to { helper.assertTrue(!slides(husk!!), "слід не висох") },
        )) { done(helper, songster, husk!!) }
    }

    /** Bonds of wind let nobody step; opened, they fall at once. Close to death the heart raises all the anger, once. */
    @GameTest(maxTicks = 140, skyAccess = true, padding = 40)
    fun songsterBindsAndStormHeartStrikesOnce(helper: GameTestHelper) {
        val songster = songster(helper, 0, 4)
        val husk = tough(helper, EntityTypes.HUSK, 8, 4)
        run(helper, 130, mapOf(
            2 to { turn(songster, husk.eyePosition); performed(helper, songster, WIND, WindControl.BIND) },
            30 to { helper.assertTrue(Restraints.isRestrained(husk), "пута не тримають") },
            90 to { helper.assertTrue(!Restraints.isRestrained(husk), "пута не спали") },
            92 to {
                songster.invulnerableTime = 0
                songster.hurtServer(helper.level, helper.level.damageSources().generic(), 4f)
                helper.assertTrue(Anger.of(songster).stage < 3, "серце вдарило зарано")
                songster.invulnerableTime = 0
                songster.health = songster.maxHealth * 0.42f
                songster.hurtServer(helper.level, helper.level.damageSources().generic(), 4f)
                helper.assertTrue(Anger.of(songster).stage == 3, "серце мовчить: ${Anger.of(songster)}, ${songster.health}")
                songster.health = songster.maxHealth
            },
        )) { done(helper, songster, husk) }
    }

    /** One calls out to somebody by a screen; at Seq. 6 there is no such mode yet. */
    @GameTest(maxTicks = 60, skyAccess = true, padding = 40)
    fun songsterCallsOutToOne(helper: GameTestHelper) {
        val songster = songster(helper, 0, 4)
        val called = helper.player(7, 4, "called-out")
        run(helper, 40, mapOf(
            2 to {
                val report = cast(songster, EAR, Eavesdrop.CALL_OUT)
                helper.assertTrue(report is CastReport.Performed && report.outcome is AbilityOutcome.Awaiting, "екран не відкрився: $report")
                val spent = AbilityServices.beyonders.of(songster.uuid)!!.let { it.maxSpirituality - it.spirituality.current }
                val index = helper.level.server.playerList.players.filter { it !== songster }.indexOf(called)
                for (id in 1..4000) AbilityServices.pendingChoices.answer(songster.uuid, ChoiceAnswerPayload(id, index, "Шторм іде"))
                val after = AbilityServices.beyonders.of(songster.uuid)!!.let { it.maxSpirituality - it.spirituality.current }
                helper.assertTrue(after > spent, "поклик нічого не коштував: $spent, $after")
            },
            30 to { helper.assertTrue(called.health == called.maxHealth, "вістка поранила") },
        )) { gone(helper, called); done(helper, songster) }
    }

    // ── Hands ────────────────────────────────────────────────────────────────

    private fun songster(helper: GameTestHelper, x: Int, z: Int): ServerPlayer {
        helper.floor()
        return beyonder(helper, x, z, "songster-$x$z", "Tyrant", 5).also { turn(it, it.eyePosition.add(1.0, 0.0, 0.0)) }
    }

    private fun beyonder(helper: GameTestHelper, x: Int, z: Int, name: String, pathway: String, level: Int): ServerPlayer = helper.player(x, z, name).also {
        Ascension.bestow(it, ModPathways.byName(pathway)!!, Sequence(level))
        AbilityServices.beyonders.of(it.uuid)!!.let { one -> one.setSpirituality(Spirituality.full(one.maxSpirituality)) }
        it.health = it.maxHealth
        it.setOnGround(true)
    }

    /** One that stands, has no armour of its own, and outlives anything here. */
    private fun <T : Mob> tough(helper: GameTestHelper, type: EntityType<T>, x: Int, z: Int): T = helper.spawn(type, BlockPos(x, 1, z)).also {
        it.isNoAi = true
        it.getAttribute(Attributes.MAX_HEALTH)!!.baseValue = 200.0
        it.getAttribute(Attributes.ARMOR)?.baseValue = 0.0
        it.health = 200f
    }

    private fun lost(body: LivingEntity): Float = body.maxHealth - body.health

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

    private fun gone(helper: GameTestHelper, player: ServerPlayer) {
        Ascension.forget(player)
        helper.level.server.playerList.remove(player)
    }

    private fun done(helper: GameTestHelper, player: ServerPlayer, vararg bodies: Mob) {
        bodies.forEach { it.discard() }
        gone(helper, player)
        helper.succeed()
    }

    private companion object {
        val BOLT = AbilityIdentity.of("tyrant_lightning_strike")
        val SONG = Song.SINGING
        val WIND = AbilityIdentity.of("tyrant_wind_control")
        val WATER = AbilityIdentity.of("tyrant_water_control")
        val EAR = AbilityIdentity.of("tyrant_eavesdrop")
    }
}
