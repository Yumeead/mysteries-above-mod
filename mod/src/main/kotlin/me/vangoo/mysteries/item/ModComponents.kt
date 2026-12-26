package me.vangoo.mysteries.item

import net.minecraft.core.UUIDUtil
import java.util.UUID
import me.vangoo.mysteries.modId
import net.minecraft.core.Registry
import net.minecraft.core.component.DataComponentType
import net.minecraft.core.registries.BuiltInRegistries

/**
 * The mod's data components — what an item carries inside it.
 *
 * The same trick as in `ModChannels`: declaring them here **is** registering them, so a
 * component declared past this object will not be in the registry, and an item carrying it will
 * not fail to save silently — it will fail on serialisation.
 */
object ModComponents {

    /** The contents of a Beyonder potion: the pathway and the Sequence. */
    val POTION_BREW: DataComponentType<PotionBrew> = register("potion_brew") {
        it.persistent(PotionBrew.CODEC).networkSynchronized(PotionBrew.STREAM_CODEC)
    }

    /** A paper weapon's kind and remaining charge (Fool, Seq. 7). */
    val PAPER_WEAPON: DataComponentType<PaperWeapon> = register("paper_weapon") {
        it.persistent(PaperWeapon.CODEC).networkSynchronized(PaperWeapon.STREAM_CODEC)
    }

    /** Whose power condensed into this core, and from which Sequence (Fool, Seq. 5). */
    val CHARACTERISTIC: DataComponentType<CharacteristicData> = register("characteristic") {
        it.persistent(CharacteristicData.CODEC).networkSynchronized(CharacteristicData.STREAM_CODEC)
    }

    /** What a treatise tells of somebody's pathway (White Tower). */
    val TREATISE: DataComponentType<TreatiseData> = register("treatise") {
        it.persistent(TreatiseData.CODEC).networkSynchronized(TreatiseData.STREAM_CODEC)
    }

    /** Whose power is caught in this charm: the id of a realm of rites. */
    val CHARM: DataComponentType<String> = register("charm") {
        it.persistent(com.mojang.serialization.Codec.STRING).networkSynchronized(net.minecraft.network.codec.ByteBufCodecs.STRING_UTF8)
    }

    /** What stands on the stand of a Magister's workshop, whole or not, as it is kept in the book: `Draft.code`. */
    val SPELL: DataComponentType<String> = register("spell") {
        it.persistent(com.mojang.serialization.Codec.STRING).networkSynchronized(net.minecraft.network.codec.ByteBufCodecs.STRING_UTF8)
    }

    /** Which Oath this scroll is the original of (Sun, Seq. 6). */
    val OATH: DataComponentType<UUID> = register("oath") {
        it.persistent(UUIDUtil.CODEC).networkSynchronized(UUIDUtil.STREAM_CODEC)
    }

    /**
     * Touches the class, forcing it to initialise.
     *
     * Kotlin initialises an `object` lazily, while Minecraft's registries close after loading —
     * a component declared here and needed by nobody so far would get into the registry too
     * late. Called from the entrypoint.
     */
    fun register() = Unit

    private fun <T : Any> register(
        path: String,
        configure: (DataComponentType.Builder<T>) -> DataComponentType.Builder<T>,
    ): DataComponentType<T> = Registry.register(
        BuiltInRegistries.DATA_COMPONENT_TYPE,
        modId(path),
        configure(DataComponentType.builder()).build(),
    )
}
