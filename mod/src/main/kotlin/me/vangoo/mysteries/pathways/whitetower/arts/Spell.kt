package me.vangoo.mysteries.pathways.whitetower.arts

import net.minecraft.world.phys.Vec3

/** What a spell travels as (Mystic Arts design §3.2). Phase 0 has two of the six. */
enum class Form(val label: String) { BALL("Куля"), RAY("Промінь") }

/** What it carries (§4). Phase 0 has two of the seven. */
enum class Core(val label: String) { FIRE("Вогонь"), FROST("Мороз") }

/** A finished link: a frame with something in it. */
data class Spell(val form: Form, val core: Core) {
    val code: Int get() = form.ordinal * Core.entries.size + core.ordinal

    companion object {
        fun of(code: Int): Spell? = Form.entries.getOrNull(code.floorDiv(Core.entries.size))?.let { Spell(it, Core.entries[code.mod(Core.entries.size)]) }
    }
}

/** How a spell moves, for both sides: the server looks for what it meets, the client and the little theatre draw it there. */
object Motion {
    /** The mechanism goes together in the palm before anything flies: a blow in this time breaks it. */
    const val ASSEMBLY = 10
    const val RAY_TICKS = 30
    const val RAY_REACH = 24.0
    const val BALL_TICKS = 60
    const val BURST = 2.6

    /** The ball, [age] ticks out of the hand at [from] thrown along [way]. */
    fun ball(from: Vec3, way: Vec3, age: Double): Vec3 = from.add(way.scale(SPEED * age)).add(0.0, -FALL * age * age, 0.0)

    private const val SPEED = 0.95
    private const val FALL = 0.016
}
