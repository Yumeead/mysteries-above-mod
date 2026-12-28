package me.vangoo.domain.rituals

/**
 * Whose realm a rite is addressed to. It is said by the colours of the two candles that stand for the "god"
 * (White Tower plan, §5.1). Realms, not churches: there are no organisations in the mod.
 *
 * Black and red are the novel's own (Old Neil prayed so); the other pairs are ours.
 */
enum class RiteDomain(val candles: Pair<String, String>) {
    NIGHT("black" to "red"),
    SUN("yellow" to "white"),
    STORM("blue" to "light_blue"),
    KNOWLEDGE("light_blue" to "brown"),
    MYSTERY("gray" to "purple");

    val id: String = name.lowercase()

    companion object {
        /** The realm two colours call, in whichever order they stand. */
        fun of(one: String, other: String): RiteDomain? =
            entries.firstOrNull { it.candles == (one to other) || it.candles == (other to one) }

        fun byId(id: String): RiteDomain? = entries.firstOrNull { it.id == id }

        /** The realm each pathway's power is nearest to: a thing that holds it is poured into a charm of that realm. */
        fun ofPathway(pathway: String): RiteDomain = when (pathway) {
            "Darkness", "Death", "Moon", "Demoness", "Abyss", "Chained" -> NIGHT
            "Sun", "TwilightGiant", "RedPriest", "Mother", "Justiciar" -> SUN
            "Tyrant", "HangedMan" -> STORM
            "WhiteTower", "Visionary", "Hermit", "Paragon", "BlackEmperor" -> KNOWLEDGE
            else -> MYSTERY
        }
    }
}
