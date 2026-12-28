package me.vangoo.mysteries.item

import com.mojang.serialization.Codec
import com.mojang.serialization.codecs.RecordCodecBuilder
import me.vangoo.domain.PathwayBranding
import me.vangoo.domain.entities.Pathway
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.mysteries.MOD_ID
import me.vangoo.mysteries.ability.context.Fizzle
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.whitetower.Library
import me.vangoo.mysteries.pathways.whitetower.abilities.Reading
import net.minecraft.core.component.DataComponents
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.Style
import net.minecraft.network.chat.TextColor
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.network.codec.StreamCodec
import net.minecraft.server.level.ServerPlayer
import net.minecraft.util.RandomSource
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.component.DyedItemColor
import net.minecraft.world.item.component.ItemLore
import net.minecraft.world.level.Level

/** What a treatise tells: powers of [pathway] it only shows, and the one it truly explains. */
data class TreatiseData(val pathway: String, val seen: List<String>, val understood: String) {

    val degrees: Map<String, Library.Degree>
        get() = seen.associateWith { Library.Degree.SEEN } + (understood to Library.Degree.UNDERSTOOD)

    companion object {
        val CODEC: Codec<TreatiseData> = RecordCodecBuilder.create { row ->
            row.group(
                Codec.STRING.fieldOf("pathway").forGetter(TreatiseData::pathway),
                Codec.STRING.listOf().fieldOf("seen").forGetter(TreatiseData::seen),
                Codec.STRING.fieldOf("understood").forGetter(TreatiseData::understood),
            ).apply(row, ::TreatiseData)
        }

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, TreatiseData> = StreamCodec.composite(
            ByteBufCodecs.STRING_UTF8, TreatiseData::pathway,
            ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list(16)), TreatiseData::seen,
            ByteBufCodecs.STRING_UTF8, TreatiseData::understood,
            ::TreatiseData,
        )
    }
}

/**
 * A book of somebody's pathway (White Tower plan, §4). Not used up by reading: it is a thing, to be hidden, stolen and put
 * on a shelf. A Reader reads it by using it; for everyone else the letters do not stand still.
 */
class TreatiseItem(properties: Properties) : Item(properties) {

    override fun use(level: Level, player: Player, hand: InteractionHand): InteractionResult {
        if (player !is ServerPlayer) return InteractionResult.SUCCESS
        if (AbilityServices.beyonders.of(player.uuid)?.abilityBy(Reading.IDENTITY) != null) AbilityRequests.cast(player, Reading.IDENTITY)
        else AbilityServices.messaging.hint(player, Component.literal("Літери тікають від очей"), Fizzle.SPARK)
        return InteractionResult.SUCCESS
    }
}

object Treatises {

    /** Deep places keep the books of the middle Sequences. */
    private val SHALLOW = 7..9
    private val DEEP = 5..7

    /**
     * What a book on [pathway] has in it, by [random]; `null`: the pathway has nothing written down yet. One power is
     * explained and up to three are named.
     */
    fun write(pathway: Pathway, random: RandomSource, deep: Boolean): TreatiseData? {
        val all = (if (deep) DEEP else SHALLOW).flatMap { pathway.abilitiesFor(it) }
            .filter(Library::shelved).map { it.identity.id }.distinct().toMutableList()
        if (all.isEmpty()) return null
        val understood = all.removeAt(random.nextInt(all.size))
        val seen = (0 until minOf(2 + random.nextInt(2), all.size)).map { all.removeAt(random.nextInt(all.size)) }
        return TreatiseData(pathway.name, seen, understood)
    }

    fun of(data: TreatiseData): ItemStack {
        val branding = PathwayBranding.of(data.pathway)
        val stack = ItemStack(ModItems.TREATISE)
        stack.set(ModComponents.TREATISE, data)
        stack.set(DataComponents.DYED_COLOR, DyedItemColor(branding.liquid.packed))
        stack.set(
            DataComponents.ITEM_NAME,
            Component.translatable("item.$MOD_ID.treatise.of", Component.translatable("book.$MOD_ID.pathway.${data.pathway.lowercase()}"))
                .withStyle(Style.EMPTY.withColor(TextColor.fromRgb(branding.text.packed))),
        )
        stack.set(DataComponents.LORE, ItemLore(listOf(Component.translatable("item.$MOD_ID.treatise.lore"))))
        return stack
    }

    /** The one power of [pathway] at [sequence] that [thing] holds the trace of: always the same one for the same thing. */
    fun trace(pathway: String, sequence: Int, thing: String): AbilityIdentity? {
        val powers = ModPathways.byName(pathway)?.abilitiesFor(sequence).orEmpty().filter(Library::shelved)
        return if (powers.isEmpty()) null else powers[Math.floorMod(thing.hashCode(), powers.size)].identity
    }
}
