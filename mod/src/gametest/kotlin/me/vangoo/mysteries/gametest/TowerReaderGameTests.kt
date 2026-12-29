package me.vangoo.mysteries.gametest

import me.vangoo.mysteries.ability.Ability
import me.vangoo.mysteries.pathways.tyrant.abilities.WindControl
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.item.Loot
import me.vangoo.mysteries.item.ModComponents
import me.vangoo.mysteries.item.TreatiseData
import me.vangoo.mysteries.item.Treatises
import me.vangoo.mysteries.net.payload.TowerPayload.Fact
import me.vangoo.mysteries.net.payload.TowerPayload.Fact.Grip
import me.vangoo.mysteries.net.payload.TowerPayload.Fact.Kind
import me.vangoo.mysteries.net.payload.TowerPayload.Reading
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.whitetower.Insight
import me.vangoo.mysteries.pathways.whitetower.Keepsakes
import me.vangoo.mysteries.pathways.whitetower.Library
import me.vangoo.mysteries.pathways.whitetower.Library.Degree
import me.vangoo.mysteries.pathways.whitetower.Nature
import me.vangoo.mysteries.pathways.whitetower.abilities.Reading as Read
import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.commands.arguments.EntityAnchorArgument
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.Registries
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.resources.Identifier
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.enchantment.Enchantments
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.entity.ChestBlockEntity
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.storage.loot.LootParams
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets
import net.minecraft.world.level.storage.loot.parameters.LootContextParams
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.Vec3

/** The Reader (White Tower plan §4, §7.1–7.2): the Library filled by eyes and books, and what things are by nature. */
class TowerReaderGameTests {

    /** A power used before one's eyes stands on the shelf; one used behind one's back does not. */
    @GameTest(maxTicks = 160, skyAccess = true)
    fun towerReaderShelvesWhatWasSeen(helper: GameTestHelper) {
        val reader = beyonder(helper, 4, 2, "WhiteTower", "tower-seer")
        val singer = beyonder(helper, 4, 8, "Sun", "tower-singer")
        turn(reader, reader.eyePosition.add(0.0, 0.0, -5.0))
        cast(singer, SINGING)
        helper.assertTrue(SINGING !in Library.of(reader), "побачено спиною")
        helper.assertTrue(Library.of(reader)["whitetower_reading"] == Degree.MASTERED, "власна сила не опанована")
        // The song has to end before there can be another.
        helper.runAfterDelay(100) {
            turn(reader, singer.eyePosition)
            cast(singer, SINGING)
            helper.assertTrue(Library.of(reader)[SINGING] == Degree.SEEN, "побачена сила не на полиці")
            helper.assertTrue(Library.of(singer).isEmpty(), "Бібліотека в того, хто не з Вежі")
            done(helper, reader, singer)
        }
    }

    /** A treatise out of the hand: paid once read, one power understood; read again, nothing is new. */
    @GameTest(maxTicks = 200, skyAccess = true)
    fun towerReaderReadsATreatise(helper: GameTestHelper) {
        val reader = beyonder(helper, 4, 4, "WhiteTower", "tower-reader")
        val book = TreatiseData("Sun", listOf("sun_holy_oath"), SINGING)
        reader.setItemInHand(InteractionHand.MAIN_HAND, Treatises.of(book))
        cast(reader, READING)
        helper.assertTrue(Library.of(reader)[SINGING] == null, "прочитано миттю")
        helper.runAfterDelay(Reading.OPEN + 4L) {
            helper.assertTrue(Library.of(reader)[SINGING] == Degree.UNDERSTOOD && Library.of(reader)["sun_holy_oath"] == Degree.SEEN, "трактат не ліг на полицю: ${Library.of(reader)}")
            helper.assertTrue(!reader.mainHandItem.isEmpty, "трактат зник")
            helper.assertTrue(Library.holds(reader, book), "трактат лишився непрочитаним")
            helper.assertTrue(Library.learn(reader, book.degrees).isEmpty(), "те саме вивчено двічі")
            helper.assertTrue(Library.learn(reader, mapOf(SINGING to Degree.SEEN)).isEmpty() && Library.of(reader)[SINGING] == Degree.UNDERSTOOD, "знання погіршало")
            done(helper, reader)
        }
    }

    /** Knowledge far above the reader: to look away is to know nothing and lose nothing, to stay is to know and to pay. */
    @GameTest(maxTicks = 300, skyAccess = true)
    fun towerReaderPaysForWhatLooksBack(helper: GameTestHelper) {
        val reader = beyonder(helper, 4, 4, "WhiteTower", "tower-daring")
        val high = ModPathways.byName("Sun")!!.abilitiesFor(5).first(Library::shelved).identity.id
        reader.setItemInHand(InteractionHand.MAIN_HAND, Treatises.of(TreatiseData("Sun", emptyList(), high)))
        turn(reader, reader.eyePosition.add(0.0, 0.0, 5.0))
        fun lost() = AbilityServices.beyonders.of(reader.uuid)!!.sanityLoss.scale
        val before = lost()
        cast(reader, READING)
        helper.runAfterDelay(60) {
            turn(reader, reader.eyePosition.add(0.0, 0.0, -5.0))
        }
        helper.runAfterDelay(130) {
            helper.assertTrue(high !in Library.of(reader) && lost() == before, "відведений погляд коштував глузду чи дав знання")
            cast(reader, READING)
        }
        helper.runAfterDelay(130L + Reading.HANG + 6) {
            helper.assertTrue(Library.of(reader)[high] == Degree.UNDERSTOOD, "дочитане не стало знанням")
            helper.assertTrue(lost() > before, "небезпечне знання нічого не коштувало")
            done(helper, reader)
        }
    }

    /** The nature of things, asked of the game's own data. */
    @GameTest(maxTicks = 40, skyAccess = true)
    fun towerReaderKnowsTheNatureOfThings(helper: GameTestHelper) {
        val reader = beyonder(helper, 4, 4, "WhiteTower", "tower-nature")
        val level = helper.level
        val sword = Nature.of(ItemStack(Items.IRON_SWORD), level).facts.filter { it.kind == Kind.MATTER }.map { it.stack.item }.toSet()
        helper.assertTrue(sword == setOf(Items.IRON_INGOT, Items.STICK), "меч складається з $sword")
        val zombie = helper.spawn(EntityTypes.ZOMBIE, BlockPos(2, 1, 2))
        val body = Nature.of(zombie, reader).facts
        helper.assertTrue(body.any { it.kind == Kind.FEAR && it.stack.item === Items.SUNFLOWER }, "зомбі не боїться дня")
        helper.assertTrue(body.any { it.kind == Kind.DROP && it.stack.item === Items.ROTTEN_FLESH }, "із зомбі нічого не падає: $body")
        val creeper = helper.spawn(EntityTypes.CREEPER, BlockPos(5, 1, 2))
        helper.assertTrue(Nature.of(creeper, reader).facts.any { it.kind == Kind.FEAR && it.id == "minecraft:cat" }, "кріпер не боїться котів")
        val at = helper.absolutePos(BlockPos(6, 1, 6))
        level.setBlockAndUpdate(at, Blocks.IRON_ORE.defaultBlockState())
        val ore = Nature.of(level.getBlockState(at), at, level).facts
        helper.assertTrue(ore.map { it.kind to it.stack.item } == listOf(Kind.TOOL to Items.STONE_PICKAXE, Kind.DROP to Items.RAW_IRON, Kind.DROP to Items.IRON_ORE), "руда: $ore")
        helper.assertTrue(Nature.of(Treatises.of(TreatiseData("Sun", emptyList(), SINGING)), level).knowledge == mapOf(SINGING to Degree.UNDERSTOOD), "трактат мовчить")
        done(helper, reader)
    }

    /** What the rustle promises is what the chest gives, and it never promises to one who is not of the Tower. */
    @GameTest(maxTicks = 40)
    fun towerReaderHearsWhatTheChestHolds(helper: GameTestHelper) {
        val level = helper.level
        val reader = beyonder(helper, 4, 4, "WhiteTower", "tower-listener")
        val key = ResourceKey.create(Registries.LOOT_TABLE, Identifier.withDefaultNamespace("chests/stronghold_library"))
        val table = level.server.reloadableRegistries().getLootTable(key)
        var found = 0
        for (n in 0 until 60) {
            val at = BlockPos(1000 + n * 7, 30, n * 13)
            val params = LootParams.Builder(level).withParameter(LootContextParams.ORIGIN, Vec3.atCenterOf(at)).withOptionalParameter(LootContextParams.THIS_ENTITY, reader).create(LootContextParamSets.CHEST)
            val inside = table.getRandomItems(params, n.toLong()).firstNotNullOfOrNull { it.get(ModComponents.TREATISE) }
            helper.assertTrue(inside == Loot.treatise(level, at, "chests/stronghold_library", tower = true), "шелест збрехав про скриню $n: $inside")
            inside?.let { found++; helper.assertTrue(it.pathway != "WhiteTower", "трактат про власний шлях") }
        }
        helper.assertTrue(found in 40..60, "трактатів у 60 бібліотеках: $found")
        done(helper, reader)
    }

    // ── What is read is made use of (plan §7.1) ─────────────────────────────

    /** Read as a cat reads to it, a creeper runs from the one it was after. */
    @GameTest(maxTicks = 200, skyAccess = true, padding = 64)
    fun towerReaderFrightens(helper: GameTestHelper) {
        val reader = beyonder(helper, 4, 1, "WhiteTower", "tower-dread")
        val creeper = helper.spawn(EntityTypes.CREEPER, BlockPos(4, 1, 6))
        creeper.target = reader
        turn(reader, creeper.boundingBox.center)
        cast(reader, READING)
        helper.runAfterDelay(Reading.OPEN + 2L) {
            Read.choose(reader, Nature.of(creeper, reader).facts.indexOfFirst { it.kind == Kind.FEAR })
        }
        helper.runAfterDelay(Reading.OPEN + 90L) {
            helper.assertTrue(creeper.isAlive && creeper.target !== reader, "кріпер не відступився: ${creeper.isAlive} ${creeper.target}")
            // Five blocks off to begin with; which way it runs, and so how far it gets, is chance.
            helper.assertTrue(creeper.distanceTo(reader) > 6f, "кріпер не втік: ${creeper.distanceTo(reader)}")
            creeper.discard()
            done(helper, reader)
        }
    }

    /** What was chosen falls for certain, once, to the hand of the reader alone, and the rare is dear. */
    @GameTest(maxTicks = 60, skyAccess = true)
    fun towerReaderOrdersADrop(helper: GameTestHelper) {
        val reader = beyonder(helper, 4, 1, "WhiteTower", "tower-order")
        val level = helper.level
        val mind = AbilityServices.beyonders.of(reader.uuid)!!
        val rare = Fact(Kind.DROP, ItemStack(Items.TRIDENT), grip = Grip.HEAVY)
        fun fallen() = level.getEntitiesOfClass(ItemEntity::class.java, AABB.ofSize(helper.at(4, 4), 6.0, 6.0, 6.0)) { it.item.`is`(Items.TRIDENT) }.size
        val (mine, other) = helper.spawn(EntityTypes.ZOMBIE, BlockPos(3, 1, 4)) to helper.spawn(EntityTypes.ZOMBIE, BlockPos(5, 1, 4))
        helper.assertTrue(Insight.use(reader, rare, Insight.Subject(ItemStack.EMPTY, 0, false, mine)), "здобич не замовлено")
        helper.assertTrue(mind.spirituality.current <= mind.maxSpirituality * 0.25, "рідкісна здобич майже дарма: ${mind.spirituality.current}/${mind.maxSpirituality}")
        helper.assertFalse(Insight.use(reader, rare, Insight.Subject(ItemStack.EMPTY, 0, false, other)), "друга така сама без духовності")
        // To read it again rolls the same table over a living body, and must not use the order up.
        Nature.of(mine, reader)
        mine.hurtServer(level, level.damageSources().playerAttack(reader), 1000f)
        other.hurtServer(level, level.damageSources().playerAttack(reader), 1000f)
        helper.runAfterDelay(5) {
            helper.assertTrue(fallen() == 1, "замовленого впало: ${fallen()}")
            done(helper, reader)
        }
    }

    /** One power of one body reaches the reader by half, for one use; and to choose does not spare the price of a dangerous reading. */
    @GameTest(maxTicks = 400, skyAccess = true)
    fun towerReaderIsReadyForAPower(helper: GameTestHelper) {
        val reader = beyonder(helper, 4, 2, "WhiteTower", "tower-ready")
        val foe = beyonder(helper, 4, 5, "Tyrant", "tower-storm", 5)
        val wave = "tyrant_wind_control"
        AbilityServices.beyonders.of(foe.uuid)!!.let { b -> AbilityServices.modes.select(foe.uuid, b.abilities.first { it.identity.id == wave } as Ability, b.sequence, WindControl.SQUALL) }
        fun blow() {
            reader.health = reader.maxHealth
            reader.invulnerableTime = 0
            AbilityServices.beyonders.of(foe.uuid)!!.let { it.setSpirituality(Spirituality.full(it.maxSpirituality)) }
            reader.setPos(helper.at(4, 2))
            reader.deltaMovement = Vec3.ZERO
            cast(foe, wave)
        }
        fun taken() = reader.maxHealth - reader.health
        fun lost() = AbilityServices.beyonders.of(reader.uuid)!!.sanityLoss.scale
        var full = 0f
        var before = 0
        blow()
        helper.runAfterDelay(BLOWN) {
            full = taken()
            helper.assertTrue(full > 1f, "шквал не зачепив: $full")
            helper.assertTrue(Insight.use(reader, Fact(Kind.POWER, id = wave, grip = Grip.LIGHT), Insight.Subject(ItemStack.EMPTY, 0, false, foe)), "не приготувався")
            blow()
        }
        helper.runAfterDelay(BLOWN * 2) {
            val met = taken()
            helper.assertTrue(met in full * 0.45f..full * 0.55f, "зустрінута сила: $met із $full")
        }
        helper.runAfterDelay(250) { blow() }
        helper.runAfterDelay(250 + BLOWN) {
            val again = taken()
            helper.assertTrue(again > full * 0.9f, "готовність не минула: $again із $full")
            reader.setPos(helper.at(4, 2))
            turn(reader, foe.boundingBox.center)
            before = lost()
            cast(reader, READING)
        }
        helper.runAfterDelay(250 + BLOWN + Reading.OPEN + 3) {
            helper.assertTrue(lost() == before, "заплачено до вибору")
            Read.choose(reader, 0)
        }
        helper.runAfterDelay(250 + BLOWN + Reading.OPEN + 6) {
            helper.assertTrue(lost() > before, "вибір уберіг від ціни")
            done(helper, reader, foe)
        }
    }

    /** A thing comes apart into what it is made of, less what is worn off; one of a stack, and only what a whole recipe made. */
    @GameTest(maxTicks = 120, skyAccess = true)
    fun towerReaderTakesApart(helper: GameTestHelper) {
        val reader = beyonder(helper, 4, 4, "WhiteTower", "tower-parts")
        val server = helper.level.server
        fun parts(stack: ItemStack) = Insight.yields(stack, server).associate { it.item to it.count }
        val whole = parts(ItemStack(Items.DIAMOND_CHESTPLATE))
        helper.assertTrue(whole == mapOf(Items.DIAMOND to 8), "цілий нагрудник: $whole")
        val worn = parts(ItemStack(Items.DIAMOND_CHESTPLATE).apply { damageValue = maxDamage / 2 })
        helper.assertTrue(worn == mapOf(Items.DIAMOND to 4), "зношений нагрудник: $worn")
        for (item in listOf(Items.STICK, Items.TORCH, Items.CAKE, Items.OAK_PLANKS, Items.DIAMOND, Items.IRON_NUGGET)) {
            val got = parts(ItemStack(item))
            helper.assertTrue(got.keys.none { it === Items.BUCKET || it === Items.MILK_BUCKET } && (item === Items.CAKE || item === Items.DIAMOND || got.isEmpty()), "$item розбирається на $got")
        }
        reader.setItemInHand(InteractionHand.MAIN_HAND, ItemStack(Items.IRON_PICKAXE))
        reader.isShiftKeyDown = true
        cast(reader, READING)
        helper.runAfterDelay(Reading.OPEN - 6L) { Read.choose(reader, 0) }
        helper.runAfterDelay(Reading.OPEN + 1L) {
            helper.assertTrue(reader.mainHandItem.`is`(Items.IRON_PICKAXE), "розібрано недочитане")
            Read.choose(reader, 0)
        }
        helper.runAfterDelay(Reading.OPEN + 5L) {
            helper.assertTrue(reader.inventory.countItem(Items.IRON_INGOT) == 3 && reader.inventory.countItem(Items.STICK) == 2 && reader.inventory.countItem(Items.IRON_PICKAXE) == 0, "у торбі не те: ${reader.inventory.nonEquipmentItems.filter { !it.isEmpty }}")
            done(helper, reader)
        }
    }

    /** An enchantment goes over into a book, and the thing is no more; a curse breaks, and the thing stays. */
    @GameTest(maxTicks = 40, skyAccess = true)
    fun towerReaderMovesRunes(helper: GameTestHelper) {
        val reader = beyonder(helper, 4, 4, "WhiteTower", "tower-runes")
        val level = helper.level
        val runes = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
        val (sharp, curse) = runes.getOrThrow(Enchantments.SHARPNESS) to runes.getOrThrow(Enchantments.VANISHING_CURSE)
        val sword = ItemStack(Items.DIAMOND_SWORD).apply { enchant(sharp, 4); enchant(curse, 1) }
        reader.setItemInHand(InteractionHand.MAIN_HAND, sword)
        fun use(bad: Boolean) = Nature.of(reader.mainHandItem, level).facts.first { it.kind == Kind.RUNE && it.bad == bad }.let { Insight.use(reader, it, Insight.Subject(reader.mainHandItem.copy(), 0, true, null)) }
        val lost = AbilityServices.beyonders.of(reader.uuid)!!.sanityLoss.scale
        helper.assertTrue(use(bad = true), "прокляття не зламалось")
        val clean = reader.mainHandItem
        helper.assertTrue(clean.`is`(Items.DIAMOND_SWORD) && clean.enchantments.getLevel(curse) == 0 && clean.enchantments.getLevel(sharp) == 4, "меч після прокляття: ${clean.enchantments}")
        helper.assertTrue(AbilityServices.beyonders.of(reader.uuid)!!.sanityLoss.scale > lost, "прокляття зламано задарма")
        helper.assertFalse(use(bad = false), "чари перейшли без книги")
        reader.inventory.add(ItemStack(Items.BOOK, 2))
        helper.assertTrue(use(bad = false), "чари не перейшли")
        val pack = reader.inventory
        val book = (0 until pack.containerSize).map(pack::getItem).firstOrNull { it.`is`(Items.ENCHANTED_BOOK) }
        helper.assertTrue(book?.get(DataComponents.STORED_ENCHANTMENTS)?.getLevel(sharp) == 4, "книга: $book")
        helper.assertTrue(pack.countItem(Items.DIAMOND_SWORD) == 0 && pack.countItem(Items.BOOK) == 1, "меч уцілів або книга лишилась")
        done(helper, reader)
    }

    /** Ore gives way to the bare hand as to the tool it wants, and nothing else does; the next grass comes away whole, one of it. */
    @GameTest(maxTicks = 40, skyAccess = true)
    fun towerReaderDigsByHand(helper: GameTestHelper) {
        val reader = beyonder(helper, 4, 1, "WhiteTower", "tower-digger")
        val level = helper.level
        val (ore, other) = Blocks.IRON_ORE.defaultBlockState() to Blocks.DIAMOND_ORE.defaultBlockState()
        val slow = reader.getDestroySpeed(ore)
        fun use(kind: Kind, state: BlockState, at: BlockPos) = Nature.of(state, at, level).facts.first { it.kind == kind && it.grip != Grip.NONE }.let { Insight.use(reader, it, Insight.Subject(ItemStack.EMPTY, Block.getId(state), false, null)) }
        val at = helper.absolutePos(BlockPos(4, 1, 3))
        level.setBlockAndUpdate(at, ore)
        helper.assertFalse(reader.hasCorrectToolForDrops(ore), "руда й так береться рукою")
        helper.assertTrue(use(Kind.TOOL, ore, at), "не навчився")
        helper.assertTrue(reader.hasCorrectToolForDrops(ore) && reader.getDestroySpeed(ore) > slow * 3, "рука не бере руди")
        helper.assertFalse(reader.hasCorrectToolForDrops(other), "рука бере й алмази")
        fun near(item: Item) = level.getEntitiesOfClass(ItemEntity::class.java, AABB(at).inflate(3.0)) { it.item.`is`(item) }.sumOf { it.item.count }
        reader.gameMode.destroyBlock(at)
        helper.assertTrue(near(Items.RAW_IRON) == 1, "з руди нічого не впало")
        val grass = Blocks.GRASS_BLOCK.defaultBlockState()
        level.setBlockAndUpdate(at, grass)
        helper.assertTrue(use(Kind.DROP, grass, at), "цілим не взяти")
        repeat(2) { level.setBlockAndUpdate(at, grass); reader.gameMode.destroyBlock(at) }
        helper.assertTrue(near(Items.GRASS_BLOCK) == 1 && near(Items.DIRT) == 1, "дерну ${near(Items.GRASS_BLOCK)}, землі ${near(Items.DIRT)}")
        done(helper, reader)
    }

    /** A chest shut before one's eyes is found again by a thing like those in it, and is forgotten with the chest. */
    @GameTest(maxTicks = 40, skyAccess = true)
    fun towerReaderFindsItsChests(helper: GameTestHelper) {
        val reader = beyonder(helper, 4, 1, "WhiteTower", "tower-keeper")
        val at = helper.absolutePos(BlockPos(4, 1, 3))
        helper.level.setBlockAndUpdate(at, Blocks.CHEST.defaultBlockState())
        val chest = helper.level.getBlockEntity(at) as ChestBlockEntity
        chest.setItem(3, ItemStack(Items.ENDER_PEARL, 7))
        chest.setItem(9, ItemStack(Items.ENDER_PEARL, 2))
        helper.assertTrue(Keepsakes.of(reader, Items.ENDER_PEARL).isEmpty(), "пам'ятає незазирнуте")
        reader.gameMode.useItemOn(reader, helper.level, ItemStack.EMPTY, InteractionHand.MAIN_HAND, BlockHitResult(Vec3.atCenterOf(at), Direction.UP, at, false))
        helper.runAfterDelay(5) { reader.closeContainer() }
        helper.runAfterDelay(10) {
            helper.assertTrue(Keepsakes.of(reader, Items.ENDER_PEARL) == listOf(at to 9), "скриню не згадано: ${Keepsakes.of(reader, Items.ENDER_PEARL)}")
            helper.assertTrue(Keepsakes.of(reader, Items.DIAMOND).isEmpty(), "згадано чого не було")
            helper.level.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState())
            helper.assertTrue(Keepsakes.of(reader, Items.ENDER_PEARL).isEmpty(), "згадано скриню, якої немає")
            done(helper, reader)
        }
    }

    private fun beyonder(helper: GameTestHelper, x: Int, z: Int, pathway: String, name: String, sequence: Int = 9): ServerPlayer {
        helper.floor()
        return helper.player(x, z, name).also { player ->
            Ascension.bestow(player, ModPathways.byName(pathway)!!, Sequence(sequence))
            AbilityServices.beyonders.of(player.uuid)!!.let { it.setSpirituality(Spirituality.full(it.maxSpirituality)) }
        }
    }

    private fun cast(player: ServerPlayer, power: String) {
        AbilityServices.cooldowns.forget(player.uuid)
        AbilityRequests.cast(player, AbilityIdentity.of(power))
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
        /** Ticks after which a squall has come and gone. */
        const val BLOWN = 30L
        const val READING = "whitetower_reading"
        const val SINGING = "sun_singing"
    }
}
