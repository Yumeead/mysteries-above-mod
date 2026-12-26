package me.vangoo.domain.spells

/**
 * The one table of what a composed spell may do, whatever it is made of. The harm of a cast is a budget ([harm]) that its
 * links and their touches share, so a chain of two hits no harder than one plain ball.
 */
object Limits {
    const val TOUCHES = 6
    const val ENTITIES = 24

    const val RAY_TICKS = 30
    const val RAY_REACH = 24.0
    /** A ray touches the same body once in so many ticks. */
    const val RAY_BEAT = 6
    const val BALL_TICKS = 80
    const val BURST = 2.6
    const val WALL_TICKS = 200
    const val WALL_WIDE = 5
    const val WALL_TALL = 3
    const val ARMOUR_TICKS = 300
    const val SEAL_TICKS = 3600
    const val SEALS = 3
    const val TOUCH_TICKS = 100
    const val LATER = 40
    const val ECHO = 20
    const val CLICK_TICKS = 3600
    const val LEAPS = 3
    const val LEAP_REACH = 5.0
    /** Between two spells of the same caster, whichever they are. */
    const val BETWEEN = 2

    /** Held at most so long by one spell, and not again until [HOLD_REST] is over: hold, silence and floating alike. */
    const val HOLD_TICKS = 50
    const val HOLD_REST = 200
    const val HUSH_TICKS = 60
    const val LIFT_TICKS = 24
    /** Blocks a tick at most, however many touches push at once. */
    const val PUSH = 1.5
    /** Hearts' halves a spell may give back to one body in a second. */
    const val HEAL_A_SECOND = 4f

    /** What a whole cast is worth to one body that takes all of it, by the caster's Sequence. */
    fun harm(sequence: Int): Double = 9.0 * (1 + 0.3 * (5 - sequence))

    /** The share of the whole that link number [index] of [spell] carries. */
    fun share(spell: Spell, index: Int): Double = if (spell.second == null) 1.0 else if (index == 0) 0.5 else 0.55

    /** How many times one body is likely to be touched by a form at its fullest: the harm of a link is divided by it. */
    fun touches(form: Form): Int = when (form) { Form.RAY -> 3; Form.WALL -> 3; Form.ARMOUR -> 3; else -> 1 }

    /** A form's own density: what is hardest to bring home hits a little harder. */
    fun density(form: Form): Double = when (form) { Form.TOUCH -> 1.25; Form.SEAL -> 1.15; Form.ARMOUR -> 1.0; else -> 1.0 }

    /** What a ring leaves of each touch, so that all of them together stay near one. */
    fun bent(bend: Bend?): Double = when (bend) { Bend.ECHO -> 0.7; Bend.LEAP -> 0.8; Bend.SPLIT -> 0.45; Bend.RETURN -> 0.6; else -> 1.0 }

    /** The harm of a single touch, before the essence says what it does with it. */
    fun touch(spell: Spell, index: Int, sequence: Int): Double {
        val link = spell.links[index]
        return harm(sequence) * share(spell, index) * density(link.form) * bent(link.bend) / touches(link.form)
    }
}
