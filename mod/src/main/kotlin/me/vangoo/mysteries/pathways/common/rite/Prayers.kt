package me.vangoo.mysteries.pathways.common.rite

import me.vangoo.domain.rituals.Rite
import me.vangoo.domain.rituals.RiteDomain
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.item.DyeColor
import net.minecraft.world.item.Item
import net.minecraft.world.item.Items

/** A blade of one pure metal (lore: the brass one of the Knowledge, the silver of the night). */
internal object Blades {
    private val PURE: Set<Item> by lazy { setOf(Items.COPPER_SWORD, Items.IRON_SWORD, Items.GOLDEN_SWORD) }

    fun held(player: ServerPlayer): Boolean = player.getItemInHand(InteractionHand.MAIN_HAND).item in PURE
}

/** What colour a candle burns with. */
internal object Candles {

    /** `""`: a plain one. Black would be no light at all, so it burns with the violet of deep night. */
    fun flame(colour: String): Int = when (colour) {
        "" -> 0xFFC45A
        "black" -> 0x4A2C8C
        "gray" -> 0x8C97A6
        "brown" -> 0xC07A3A
        else -> DyeColor.byName(colour, DyeColor.WHITE)!!.textureDiffuseColor and 0xFFFFFF
    }

    fun wall(domain: RiteDomain?, colour: String): Int = when (domain) {
        RiteDomain.NIGHT -> 0x8A3A6E
        RiteDomain.SUN -> 0xFFD766
        RiteDomain.STORM -> 0x4F9BE0
        RiteDomain.KNOWLEDGE -> 0xC79A4B
        RiteDomain.MYSTERY -> 0x9A86B8
        null -> flame(colour)
    }
}

/** The four parts of an incantation: to whom, for what, the offering, and how it is to be. */
internal object Prayers {

    fun of(rite: Rite, domain: RiteDomain?): Component = Component.literal("${address(rite, domain)}. ${plea(rite)}. ")

    private fun address(rite: Rite, domain: RiteDomain?): String = when (domain) {
        RiteDomain.NIGHT -> "Молю силу чорної ночі. Молю силу тиші й спокою"
        RiteDomain.SUN -> "Молю силу вічного сонця. Молю світло, що нищить нечисть"
        RiteDomain.STORM -> "Молю силу бурі. Молю володаря хвиль і грому"
        RiteDomain.KNOWLEDGE -> "Молю силу всезнання. Молю око, що бачить крізь усе"
        RiteDomain.MYSTERY -> "Молю того, хто над сірим туманом. Молю володаря таємниць"
        null -> if (rite == Rite.DUALITY) "Я кличу силу, що спить у цій речі" else "Я! Я кличу власним іменем"
    }

    private fun plea(rite: Rite): String = when (rite) {
        Rite.LUCK -> ""
        Rite.SANCTIFICATION -> "Очисти цю річ. Метал віддаю металові. Хай служить довго"
        Rite.SACRIFICE -> "Прийми цей дар. Він твій. Не забудь того, хто дав"
        Rite.BESTOWMENT -> "Згадай мої дари. Дай краплю своєї сили. Хай вона спить у срібній бляшці"
        Rite.DUALITY -> "Розділися надвоє. Половина мені, половина світові. Хай ляже в метал"
        Rite.MEDIUMSHIP -> "Поклич того, хто впав тут. Кістка до кістки. Хай покаже останнє, що бачив"
        Rite.MIRROR -> "Розбуди скло. Хай покаже кожного, хто в ньому відбився"
        Rite.WALL -> "Хай стіна стоїть без мене. Синій камінь їй за підмурок"
        Rite.SOULFALL -> "Понеси мій голос. Перо й папір йому за крила. Хай душа почує й прийде"
        Rite.SECRET_DEED -> "Відкрий мені те, чого не знаю. Кров моя за плату. Я не відведу очей"
    }

    /** One line at every corner of the square. */
    val LUCK: List<String> = listOf("Щастя неба й землі", "Щастя доріг і порогів", "Щастя, що минає інших", "Поверніться до мене")
}
