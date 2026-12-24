package me.vangoo.mysteries.pathways.common

import me.vangoo.domain.rituals.AltarReading
import me.vangoo.domain.rituals.Need
import me.vangoo.domain.rituals.RiteDomain
import me.vangoo.domain.rituals.SacrificeKind
import me.vangoo.mysteries.item.Ingredients
import me.vangoo.mysteries.item.ModComponents
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.tags.EnchantmentTags
import net.minecraft.tags.ItemTags
import net.minecraft.world.item.DyeColor
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Rarity
import net.minecraft.world.item.enchantment.EnchantmentHelper
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.level.block.AbstractCandleBlock
import net.minecraft.world.level.block.CandleBlock
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3

/**
 * An altar built in the world: candles burning around a spot, and offerings lying on the ground.
 *
 * `RitualMagic` invented this reading — a rite chooses itself from what the place actually holds,
 * rather than from a chest menu — and Error's `TheftOfHeavenlySecrets` asks the same two
 * questions of the same kind of place. Two askers, so the questions live here rather than twice.
 *
 * The rule the shape carries: **the parameter exists in the world**. An altar can be seen from a
 * distance, its offerings can be stolen, and it makes a spot into a place.
 */
object Altar {

    const val RADIUS: Int = 3
    const val SPAN: Double = 7.0
    const val HEIGHT: Double = 4.0

    /** How many candles burn around. A vanilla block holds up to four — count them. */
    fun candles(level: ServerLevel, centre: BlockPos): Int =
        BlockPos.betweenClosed(
            centre.offset(-RADIUS, -1, -RADIUS),
            centre.offset(RADIUS, 2, RADIUS),
        ).sumOf { pos ->
            val state = level.getBlockState(pos)
            when {
                state.block !is AbstractCandleBlock -> 0
                !AbstractCandleBlock.isLit(state) -> 0
                state.hasProperty(CandleBlock.CANDLES) -> state.getValue(CandleBlock.CANDLES)
                else -> 1
            }
        }

    /** The offering is what **lies on the ground** in the circle, not what is hidden in a pocket. */
    fun offerings(level: ServerLevel, centre: BlockPos): List<ItemEntity> =
        level.getEntitiesOfClass(
            ItemEntity::class.java,
            AABB.ofSize(Vec3.atCenterOf(centre), SPAN, HEIGHT, SPAN),
        )

    /** One candle that stands as a block of its own: [colour] is its dye, `""` for a plain one; [at] is where its flame is. */
    class Wick(val pos: BlockPos, val colour: String, val crowded: Boolean) {
        val at: Vec3 = Vec3(pos.x + 0.5, pos.y + 0.56, pos.z + 0.5)

        fun isLit(level: ServerLevel): Boolean = level.getBlockState(pos).let { it.block is CandleBlock && AbstractCandleBlock.isLit(it) }

        fun stands(level: ServerLevel): Boolean = level.getBlockState(pos).block is CandleBlock

        fun set(level: ServerLevel, lit: Boolean) {
            val state = level.getBlockState(pos)
            if (state.block is CandleBlock && AbstractCandleBlock.isLit(state) != lit) level.setBlockAndUpdate(pos, state.setValue(AbstractCandleBlock.LIT, lit))
        }
    }

    /** What stands and lies around a spot, lit or not. */
    class Survey(val wicks: List<Wick>, val laid: List<ItemEntity>) {
        val offered: Map<String, Int> = laid.groupingBy { BuiltInRegistries.ITEM.getKey(it.item.item).let { id -> if (id.namespace == "minecraft") id.path else id.toString() } }
            .fold(0) { n, it -> n + it.item.count }

        /** The place the rite is turned to: the offering, or the middle of the candles. */
        val heart: Vec3? = (laid.map { it.position() }.ifEmpty { wicks.map { it.at.subtract(0.0, 0.5, 0.0) } })
            .takeIf { it.isNotEmpty() }?.let { all -> all.fold(Vec3.ZERO, Vec3::add).scale(1.0 / all.size) }

        /** The candle that is "me": the nearest to whoever stands at [from]. The others, from left to right, are the "god". */
        fun ordered(from: Vec3): List<Wick> {
            val me = wicks.minByOrNull { it.at.distanceToSqr(from) } ?: return emptyList()
            val gods = wicks - me
            val ahead = gods.fold(Vec3.ZERO) { sum, it -> sum.add(it.at.subtract(from)) }
            val right = Vec3(-ahead.z, 0.0, ahead.x)
            return gods.sortedBy { it.at.subtract(from).dot(right) } + me
        }

        fun domain(from: Vec3): RiteDomain? {
            val gods = ordered(from).dropLast(1)
            return if (gods.size == 2) RiteDomain.of(gods[0].colour, gods[1].colour) else null
        }

        fun reading(from: Vec3, extra: Set<Need> = emptySet()): AltarReading = AltarReading(wicks.size, domain(from), offered, buildSet {
            if (laid.any { hallowable(it.item) }) add(Need.THING)
            if (laid.any { worth(it.item) != SacrificeKind.TRIFLE }) add(Need.VALUABLE)
            if (laid.any { powerIn(it.item) != null }) add(Need.POWER)
            addAll(extra)
        })
    }

    fun survey(level: ServerLevel, centre: BlockPos): Survey {
        val wicks = BlockPos.betweenClosed(centre.offset(-RADIUS, -1, -RADIUS), centre.offset(RADIUS, 2, RADIUS)).mapNotNull { pos ->
            val state = level.getBlockState(pos)
            if (state.block !is CandleBlock) null else Wick(pos.immutable(), COLOURS[state.block].orEmpty(), state.getValue(CandleBlock.CANDLES) > 1)
        }
        return Survey(wicks, offerings(level, centre).filter { it.isAlive && !it.item.isEmpty })
    }

    /** Worn, or cursed. */
    fun hallowable(stack: ItemStack): Boolean = stack.isDamageableItem && stack.damageValue > 0 || cursed(stack)

    fun cursed(stack: ItemStack): Boolean = EnchantmentHelper.getEnchantmentsForCrafting(stack).keySet().any { it.`is`(EnchantmentTags.CURSE) }

    /** Vanilla's own scale of worth: rarity, enchantment, what a beacon takes. */
    fun worth(stack: ItemStack): SacrificeKind = when {
        powerIn(stack) != null -> SacrificeKind.PATHWAY_INGREDIENT
        stack.rarity == Rarity.EPIC -> SacrificeKind.PRECIOUS
        stack.rarity != Rarity.COMMON || stack.isEnchanted || stack.typeHolder().`is`(ItemTags.BEACON_PAYMENT_ITEMS) -> SacrificeKind.VALUABLE
        else -> SacrificeKind.TRIFLE
    }

    /** The pathway and Sequence of the power that already sits in the thing, if any does. */
    fun powerIn(stack: ItemStack): Pair<String, Int>? =
        stack.get(ModComponents.CHARACTERISTIC)?.let { it.pathway to it.sequence }
            ?: Ingredients.catalogue.firstOrNull { it.item === stack.item }?.let { it.pathway to it.sequence }

    private val COLOURS: Map<Block, String> by lazy { DyeColor.entries.associate { Blocks.DYED_CANDLE.pick(it) to it.getName() } }
}
