package me.vangoo.mysteries.pathways.whitetower

import me.vangoo.mysteries.pathways.whitetower.abilities.Imitation
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.domain.entities.Pathway
import me.vangoo.domain.rituals.RiteBook
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.creature.Creatures
import me.vangoo.mysteries.creature.Role
import me.vangoo.mysteries.item.Ingredients
import me.vangoo.mysteries.item.ModComponents
import me.vangoo.mysteries.item.ModItems
import me.vangoo.mysteries.item.Treatises
import me.vangoo.mysteries.net.payload.TowerPayload.Fact
import me.vangoo.mysteries.net.payload.TowerPayload.Fact.Grip
import me.vangoo.mysteries.net.payload.TowerPayload.Fact.Kind
import me.vangoo.mysteries.pathways.common.Altar
import me.vangoo.mysteries.pathways.common.RitualMagic
import me.vangoo.mysteries.pathways.common.Notebook
import me.vangoo.mysteries.pathways.common.AntiDivination
import me.vangoo.mysteries.pathways.whitetower.Library.Degree
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.registries.Registries
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.resources.ResourceKey
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.tags.BlockTags
import net.minecraft.tags.EnchantmentTags
import net.minecraft.tags.EntityTypeTags
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.PathfinderMob
import net.minecraft.world.entity.ai.goal.AvoidEntityGoal
import net.minecraft.world.entity.animal.feline.Cat
import net.minecraft.world.entity.animal.feline.Ocelot
import net.minecraft.world.entity.animal.wolf.Wolf
import net.minecraft.world.effect.MobEffectCategory
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.crafting.Recipe
import net.minecraft.world.item.crafting.RecipeManager
import net.minecraft.world.item.crafting.RecipeType
import net.minecraft.world.item.crafting.display.SlotDisplayContext
import net.minecraft.world.item.enchantment.Enchantment
import net.minecraft.world.item.enchantment.Enchantments
import net.minecraft.world.phys.Vec3
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.InfestedBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.storage.loot.LootParams
import net.minecraft.world.level.storage.loot.LootTable
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets
import net.minecraft.world.level.storage.loot.parameters.LootContextParams

/**
 * What things are (White Tower plan, §7.1): the answers [me.vangoo.mysteries.pathways.whitetower.abilities.Reading] gives.
 * Everything is asked of the game itself, its recipes, loot tables, tags and goals, so whatever a datapack brings is read
 * as well; the one table here is of fears vanilla keeps in code.
 */
object Nature {

    /** [knowledge] is what the reading puts on the shelf, [level] the Sequence it comes from: high above the reader it looks back. */
    class Answer(val facts: List<Fact>, val knowledge: Map<String, Degree> = emptyMap(), val level: Int? = null)

    // ── Things ──────────────────────────────────────────────────────────────

    fun of(stack: ItemStack, level: ServerLevel): Answer {
        stack.get(ModComponents.TREATISE)?.let { book ->
            val powers = book.degrees
            // What it only names is harmless; what it explains may look back.
            return Answer(powers.keys.map { Fact(Kind.POWER, id = it) }, powers, Notebook.levelOf(AbilityIdentity.of(book.understood)))
        }
        val (pathway, sequence) = stack.get(ModComponents.CHARACTERISTIC)?.let { it.pathway to it.sequence }
            ?: stack.get(ModComponents.POTION_BREW)?.let { it.pathway to it.sequence }
            ?: Ingredients.catalogue.firstOrNull { it.item === stack.item }?.let { it.pathway to it.sequence }
            ?: (null to null)
        val trace = if (pathway != null && sequence != null) Treatises.trace(pathway, sequence, BuiltInRegistries.ITEM.getKey(stack.item).toString()) else null
        val facts = buildList {
            trace?.let { add(Fact(Kind.POWER, id = it.id)) }
            addAll(runes(stack))
            val apart = if (Insight.yields(stack, level.server).isEmpty()) Grip.NONE else Grip.SLOW
            addAll(made(level.server, stack.item)?.of.orEmpty().map { Fact(Kind.MATTER, it.copy(), grip = apart) })
        }
        return Answer(facts.take(ROW), trace?.let { mapOf(it.id to Degree.SEEN) }.orEmpty(), sequence.takeIf { trace != null })
    }

    private fun runes(stack: ItemStack): List<Fact> = buildList {
        for (kind in listOf(DataComponents.ENCHANTMENTS, DataComponents.STORED_ENCHANTMENTS)) {
            for (entry in stack.get(kind)?.entrySet().orEmpty()) {
                // A book with one spell in it has nothing to be taken out of.
                val grip = if (kind == DataComponents.STORED_ENCHANTMENTS && stack.get(kind)!!.size() < 2) Grip.NONE else Grip.FIRM
                add(Fact(Kind.RUNE, id = entry.key.registeredName, text = Enchantment.getFullname(entry.key, entry.intValue), bad = entry.key.`is`(EnchantmentTags.CURSE), grip = grip))
            }
        }
        for (effect in stack.get(DataComponents.POTION_CONTENTS)?.allEffects ?: emptyList()) {
            add(Fact(Kind.RUNE, text = effect.effect.value().displayName, bad = effect.effect.value().category == MobEffectCategory.HARMFUL))
        }
    }

    /** What a thing is made [of], and whether the recipe gives it [alone]: a quarter of a recipe cannot be given back. */
    class Made(val of: List<ItemStack>, val alone: Boolean)

    private var made: Pair<RecipeManager, Map<Item, Made>>? = null

    /** What [item] is made of: each thing once. Read off the recipes in one go, again only when they are reloaded. */
    internal fun made(server: MinecraftServer, item: Item): Made? {
        val recipes = server.recipeManager
        val known = made?.takeIf { it.first === recipes }?.second ?: matters(server, recipes).also { made = recipes to it }
        return known[item]
    }

    private fun matters(server: MinecraftServer, recipes: RecipeManager): Map<Item, Made> {
        val context = SlotDisplayContext.fromLevel(server.overworld())
        val out = HashMap<Item, Made>()
        val handfuls = HashSet<Item>()
        // Crafting speaks of what a thing is; a furnace or a stonecutter only where there is nothing else to say.
        for (recipe in recipes.recipes.map { it.value }.sortedByDescending { rank(it) }) {
            if (recipe.isSpecial) continue
            val result = recipe.display().firstOrNull()?.result()?.resolveForFirstStack(context)?.takeIf { !it.isEmpty } ?: continue
            if (result.count > 1) handfuls += result.item
            if (result.item in out) continue
            val of = recipe.placementInfo().ingredients().mapNotNull { it.items().findFirst().orElse(null)?.value() }.groupingBy { it }.eachCount()
            // Repainting and mending: a thing is not made of itself.
            if (of.isEmpty() || of.keys.any { it === result.item }) continue
            out[result.item] = Made(of.map { ItemStack(it.key, it.value) }, recipe.type.let { it == RecipeType.CRAFTING || it == RecipeType.SMITHING })
        }
        return out.mapValues { (item, made) -> if (item in handfuls) Made(made.of, false) else made }
    }

    /** The richest recipe says the most; an ingot from its own block says nothing. */
    private fun rank(recipe: Recipe<*>): Int = when (recipe.type) {
        RecipeType.CRAFTING -> 100
        RecipeType.SMITHING -> 50
        else -> 0
    } + recipe.placementInfo().ingredients().distinct().size

    // ── Bodies ──────────────────────────────────────────────────────────────

    fun of(body: LivingEntity, reader: ServerPlayer): Answer {
        val level = body.level() as ServerLevel
        val powers = powers(body, level).map { if (it.id.isEmpty()) it else it.copy(grip = Grip.LIGHT) }
        val drops = drops(body, level, reader)
        val fears = fears(body).map { if (body is PathfinderMob) it.copy(grip = Grip.LIGHT) else it }
        val row = (fears.take(2) + drops.take(3)).let { it + powers.take(ROW - it.size) }
        return Answer(row, row.filter { it.kind == Kind.POWER && it.id.isNotEmpty() }.associate { it.id to Degree.SEEN }, Creatures.sequenceOf(body))
    }

    /** The strongest first. Whoever hides from divination shows that there is something, and not what. */
    private fun powers(body: LivingEntity, level: ServerLevel): List<Fact> {
        if (body is ServerPlayer) {
            val hidden = AntiDivination.hides(body.uuid)
            return AbilityServices.beyonders.of(body.uuid)?.abilities.orEmpty().filter(Library::shelved)
                .map { Notebook.source(it.identity.id) }.distinct().sortedBy { Notebook.levelOf(AbilityIdentity.of(it)) }
                .map { Fact(Kind.POWER, id = if (hidden) "" else it) }
        }
        val mind = Creatures.mindOf(body) ?: return emptyList()
        val key = Creatures.keyOf(body)?.let { Creatures.spec(level, it)?.kit } ?: Creatures.kitFor(level, mind.pathway, mind.sequence) ?: return emptyList()
        return Creatures.kit(level, key)?.skills.orEmpty().mapNotNull { Creatures.skill(level, it.skill)?.power?.id }.distinct().map { Fact(Kind.POWER, id = it) }
    }

    /** The powers that [body] never uses and only has: nothing but a study of the body itself ever shows them. */
    fun passives(body: LivingEntity): List<String> {
        if (body is ServerPlayer) return AbilityServices.beyonders.of(body.uuid)?.abilities.orEmpty().map { it.identity.id }.filter(Imitation::wearable)
        val sequence = Creatures.sequenceOf(body) ?: return emptyList()
        // A beast of a pathway is told by what it fights with.
        val pathway = Creatures.mindOf(body)?.pathway?.let(ModPathways::byName) ?: powers(body, body.level() as? ServerLevel ?: return emptyList()).firstNotNullOfOrNull { Imitation.pathwayOf(it.id) } ?: return emptyList()
        return (Pathway.SEQUENCE_COUNT - 1 downTo sequence).flatMap(pathway::abilitiesFor).map { it.identity.id }.distinct().filter(Imitation::wearable)
    }

    /** What it runs from by its own goals, what vanilla keeps in code, and what is death to it. */
    private fun fears(body: LivingEntity): List<Fact> = buildList {
        fun thing(item: Item, key: String) = add(Fact(Kind.FEAR, ItemStack(item), text = Component.translatable("reading.mysteries_above.$key")))
        fun kind(type: EntityType<*>) = add(Fact(Kind.FEAR, id = BuiltInRegistries.ENTITY_TYPE.getKey(type).toString()))
        val type = body.type.builtInRegistryHolder()
        if (body is Mob) for (goal in body.goalSelector.availableGoals) {
            when ((goal.goal as? AvoidEntityGoal<*> ?: continue).avoidClass) {
                Cat::class.java -> kind(EntityTypes.CAT)
                Ocelot::class.java -> kind(EntityTypes.OCELOT)
                Wolf::class.java -> kind(EntityTypes.WOLF)
            }
        }
        when (body.type) {
            EntityTypes.PHANTOM -> kind(EntityTypes.CAT)
            EntityTypes.VILLAGER, EntityTypes.WANDERING_TRADER -> kind(EntityTypes.ZOMBIE)
            EntityTypes.PIGLIN -> { thing(Items.SOUL_TORCH, "soul_fire"); kind(EntityTypes.ZOMBIFIED_PIGLIN) }
            EntityTypes.HOGLIN -> thing(Items.WARPED_FUNGUS, "warped_fungus")
            EntityTypes.SNOW_GOLEM -> thing(Items.CAMPFIRE, "heat")
            EntityTypes.CREAKING -> thing(Items.CLOCK, "daylight")
        }
        if (type.`is`(EntityTypeTags.BURN_IN_DAYLIGHT)) thing(Items.SUNFLOWER, "daylight")
        if (body.isSensitiveToWater) thing(Items.WATER_BUCKET, "water")
        if (type.`is`(EntityTypeTags.FREEZE_HURTS_EXTRA_TYPES)) thing(Items.POWDER_SNOW_BUCKET, "cold")
    }.distinctBy { it.id to it.stack.item }

    /** Its own table rolled over and over, as the creature would after forty deaths: what falls most often comes first. */
    private fun drops(body: LivingEntity, level: ServerLevel, reader: ServerPlayer): List<Fact> {
        if (body is ServerPlayer) return emptyList()
        val tables = listOfNotNull(body.lootTable.orElse(null), Creatures.keyOf(body)?.identifier()?.let { ResourceKey.create(Registries.LOOT_TABLE, it.withPrefix("creature/")) })
        val params = LootParams.Builder(level)
            .withParameter(LootContextParams.THIS_ENTITY, body)
            .withParameter(LootContextParams.ORIGIN, body.position())
            .withParameter(LootContextParams.DAMAGE_SOURCE, level.damageSources().playerAttack(reader))
            .withParameter(LootContextParams.ATTACKING_ENTITY, reader)
            .withParameter(LootContextParams.DIRECT_ATTACKING_ENTITY, reader)
            .withParameter(LootContextParams.LAST_DAMAGE_PLAYER, reader)
            .create(LootContextParamSets.ENTITY)
        val fallen = LinkedHashMap<Item, Pair<ItemStack, Int>>()
        for (key in tables) {
            val table = level.server.reloadableRegistries().getLootTable(key).takeIf { it !== LootTable.EMPTY } ?: continue
            repeat(DEATHS) { n ->
                table.getRandomItems(params, SEED + n) { stack -> if (!stack.isEmpty) fallen.merge(stack.item, stack.copyWithCount(1) to 1) { a, b -> a.first to a.second + b.second } }
            }
        }
        val own = Creatures.mindOf(body)?.takeIf { it.role == Role.BEYONDER && it.pathway != null && it.sequence != null }?.let { ModItems.characteristicOf(it.pathway!!, it.sequence!!) }
        // What falls every time needs no asking; the rarer it is, the dearer.
        return listOfNotNull(own?.let { Fact(Kind.DROP, it) }) + fallen.values.sortedByDescending { it.second }.map { (stack, times) ->
            Fact(Kind.DROP, stack, grip = when {
                times >= DEATHS -> Grip.NONE
                times >= DEATHS * 0.4 -> Grip.LIGHT
                times >= DEATHS * 0.08 -> Grip.FIRM
                else -> Grip.HEAVY
            })
        }
    }

    // ── Blocks and altars ───────────────────────────────────────────────────

    fun of(state: BlockState, at: BlockPos, level: ServerLevel): Answer {
        val block = state.block
        if (state.getDestroySpeed(level, at) < 0) return Answer(listOf(Fact(Kind.TOOL, text = Component.translatable("reading.mysteries_above.unbreakable"), bad = true)))
        // What only looks like stone is read as what it is.
        if (block is InfestedBlock) return Answer(listOf(Fact(Kind.FEAR, id = BuiltInRegistries.ENTITY_TYPE.getKey(EntityTypes.SILVERFISH).toString(), text = Component.translatable("reading.mysteries_above.infested"), bad = true)))
        val tool = tool(state)
        val drops = Block.getDrops(state, level, at, level.getBlockEntity(at), null, tool).distinctBy { it.item }
        val whole = ItemStack(block).takeIf { thing -> !thing.isEmpty && drops.none { it.item === thing.item } && comesWhole(state, at, level) }
        return Answer(
            listOfNotNull(tool.takeIf { !it.isEmpty }?.let { Fact(Kind.TOOL, it, grip = Grip.LIGHT) }) +
                drops.take(3).map { Fact(Kind.DROP, it.copyWithCount(1)) } + listOfNotNull(whole?.let { Fact(Kind.DROP, it, grip = Grip.LIGHT) }),
        )
    }

    /** Whether the block can be had as it is at all: the softest touch would bring it. */
    private fun comesWhole(state: BlockState, at: BlockPos, level: ServerLevel): Boolean {
        val soft = ItemStack(Items.NETHERITE_PICKAXE)
        soft.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SILK_TOUCH), 1)
        return Block.getDrops(state, level, at, level.getBlockEntity(at), null, soft).any { it.item === state.block.asItem() }
    }

    /** The plainest tool that will do; nothing for what comes off by hand. */
    fun tool(state: BlockState): ItemStack {
        val strong = when {
            state.`is`(BlockTags.NEEDS_DIAMOND_TOOL) -> 3
            state.`is`(BlockTags.NEEDS_IRON_TOOL) -> 2
            state.`is`(BlockTags.NEEDS_STONE_TOOL) -> 1
            else -> 0
        }
        val item = when {
            state.`is`(BlockTags.MINEABLE_WITH_PICKAXE) -> listOf(Items.WOODEN_PICKAXE, Items.STONE_PICKAXE, Items.IRON_PICKAXE, Items.DIAMOND_PICKAXE)[strong]
            state.`is`(BlockTags.MINEABLE_WITH_AXE) -> listOf(Items.WOODEN_AXE, Items.STONE_AXE, Items.IRON_AXE, Items.DIAMOND_AXE)[strong]
            state.`is`(BlockTags.MINEABLE_WITH_SHOVEL) -> Items.WOODEN_SHOVEL
            state.`is`(BlockTags.MINEABLE_WITH_HOE) -> Items.WOODEN_HOE
            state.`is`(BlockTags.SWORD_EFFICIENT) -> Items.WOODEN_SWORD
            else -> return ItemStack.EMPTY
        }
        return ItemStack(item)
    }

    /** The rite [at] is nearest to in the eyes of whoever stands [from] there, and what it lacks; `null`: no candle is there. */
    fun altar(level: ServerLevel, at: BlockPos, from: Vec3, sequence: Int): Answer? {
        val survey = Altar.survey(level, at)
        if (survey.wicks.isEmpty()) return null
        val reading = survey.reading(from)
        if (RiteBook.beyond(reading, sequence, tower = true) != null) return Answer(listOf(Fact(Kind.RUNE, text = Component.literal(RitualMagic.TOO_EARLY), bad = true)))
        val lack = RiteBook.nearest(reading, sequence, tower = true) ?: return null
        val items = (lack.candles.map { it to 1 } + lack.items).mapNotNull { (id, count) ->
            BuiltInRegistries.ITEM.getOptional(Identifier.withDefaultNamespace(id)).orElse(null)?.let { ItemStack(it, count) }
        }
        return Answer(
            listOf(Fact(Kind.RUNE, text = Component.literal(RitualMagic.name(lack.rite)))) + items.map { Fact(Kind.LACK, it) } +
                lack.needs.map { Fact(Kind.RUNE, text = Component.literal(RitualMagic.wanted(it)), bad = true) },
        )
    }

    /** More would not stand in one row before the eyes. */
    private const val ROW = 7
    private const val DEATHS = 40
    private const val SEED = 77L
}
