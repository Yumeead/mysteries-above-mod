package me.vangoo.domain.spells

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SpellTest {

    private val links: List<Link> = Form.entries.flatMap { form ->
        Essence.entries.flatMap { essence ->
            when {
                essence.isInside -> listOf(Link(form, essence.inside!!, Bend.INVERT))
                else -> listOf(Link(form, essence))
            }
        }
    }

    @Test
    fun `there are a hundred and thirty two links, and each has its own code and its own sign`() {
        assertEquals(132, links.size)
        assertEquals(132, links.map { Spell(it).code }.toSet().size)
        assertEquals(132, links.map { Sign.of(Spell(it)) }.toSet().size)
    }

    @Test
    fun `what is written down is read back, whole or not`() {
        val spells = links.map { Spell(it) } + Joint.entries.map { Spell(Link(Form.SEAL, Essence.FROST, Bend.ECHO), it, Link(Form.WALL, Essence.STONE)) }
        for (spell in spells) assertEquals(spell, Spell.of(spell.code))
        for (draft in listOf(Draft(), Draft(Part(essence = Essence.FIRE)), Draft(Part(bend = Bend.LEAP), Joint.HURT, Part(form = Form.RAY)))) {
            assertEquals(draft, Draft.of(draft.code))
            assertNull(draft.spell)
        }
    }

    @Test
    fun `nobody else's writing is a spell`() {
        for (code in listOf("ray.smoulder", "ray.steam.invert", "ray.fire.echo.echo", "nonsense", "ray.fire-struck", "ray.fire-never-ball.fire", "ray.ray", "-", "....")) assertNull(Spell.of(code), code)
    }

    @Test
    fun `an alloy is made of two, in either order, and only eight pairs hold`() {
        assertEquals(Essence.STEAM, Essence.alloy(Essence.FROST, Essence.FIRE))
        assertEquals(Essence.STORM, Essence.alloy(Essence.WIND, Essence.LIGHTNING))
        assertNull(Essence.alloy(Essence.LIFE, Essence.FIRE))
        val pairs = Essence.plain.flatMapIndexed { i, a -> Essence.plain.drop(i + 1).map { b -> Essence.alloy(a, b) } }
        assertEquals(8, pairs.count { it != null })
        for (one in Essence.entries) one.inside?.let { assertEquals(one, it.inside) }
    }

    @Test
    fun `details sit where they fit`() {
        fun Draft.sat(link: Int, detail: Detail, room: Int = 4) = (set(link, detail, room) as Draft.Set.Sat).draft
        val ray = Draft().sat(0, Form.RAY).sat(0, Essence.FIRE)
        assertEquals("ray.fire", ray.spell?.code)
        assertEquals(Draft.Set.Refused, ray.set(1, Form.BALL, 4))
        val two = ray.sat(1, Joint.STRUCK).sat(1, Form.WALL).sat(1, Essence.FROST)
        assertEquals("ray.fire-struck-wall.frost", two.spell?.code)
        // A chain of two plain links fits from the first day, and a ring on it does not.
        assertEquals(Draft.Set.Refused, two.set(0, Bend.ECHO, 4))
        assertEquals("ray.fire.echo-struck-wall.frost", two.sat(0, Bend.ECHO, 5).code)
        val pressed = ray.set(0, Essence.FROST, 4) as Draft.Set.Pressed
        assertEquals(Essence.STEAM, pressed.alloy)
        assertEquals("ray.steam", pressed.draft.code)
        assertNull((ray.set(0, Essence.LIFE, 4) as Draft.Set.Pressed).alloy)
        assertEquals(Draft.Set.Refused, pressed.draft.set(0, Bend.INVERT, 4))
        assertEquals("ball.fire", ray.sat(0, Form.BALL).code)
    }

    @Test
    fun `they come off in the order they went on`() {
        var draft = Spell.of("ray.fire.echo-struck-wall.frost")!!.let(::Draft)
        val off = generateSequence { (draft.take(1) ?: draft.take(0))?.also { draft = it.first }?.second }.toList()
        assertEquals(listOf(Essence.FROST, Form.WALL, Joint.STRUCK, Bend.ECHO, Essence.FIRE, Form.RAY), off)
        assertTrue(draft.isEmpty)
    }

    @Test
    fun `all examples of the design fit into six sockets`() {
        for (code in listOf(
            "seal.frost-struck-wall.stone", "ray.frost-later-ray.lightning", "armour.wind-hurt-ball.wind.invert",
            "ball.steam.quiet-click-ball.storm", "ray.life.split", "touch.stone.invert-later-touch.stone",
        )) assertTrue(assertNotNull(Spell.of(code), code).let { Spell.of(code)!!.sockets } <= Draft.room(1.0), code)
    }

    /** The law of constant power: what one body can take from any spell of a Sequence stays near the budget. */
    @Test
    fun `a complex spell hits no harder than a simple one`() {
        val budget = Limits.harm(5)
        val bends = listOf(null) + Bend.entries.filter { it != Bend.INVERT }
        val all = Form.entries.flatMap { form -> bends.map { Link(form, Essence.FIRE, it) } }
        fun full(spell: Spell) = spell.links.indices.sumOf { i ->
            val link = spell.links[i]
            // An echo is half of itself again, and what comes back comes once more.
            Limits.touch(spell, i, 5) * Limits.touches(link.form) * when (link.bend) { Bend.ECHO -> 1.5; Bend.RETURN -> 2.0; Bend.SPLIT -> 2.0; else -> 1.0 }
        }
        val spells = all.map { Spell(it) } + all.flatMap { a -> all.map { b -> Spell(a, Joint.STRUCK, b) } }
        for (spell in spells) assertTrue(full(spell) in budget * 0.7..budget * 1.6, "${spell.code}: ${full(spell)} of $budget")
        assertTrue(spells.maxOf { it.price() } > spells.minOf { it.price() } * 2)
    }

    @Test
    fun `honing takes it from twelve ticks to four`() {
        val plain = Spell(Link(Form.RAY, Essence.FIRE))
        assertEquals(12, plain.assembly(0))
        assertEquals(4, plain.assembly(100))
        assertEquals(6 to 13, Draft.memory(0.0) to Draft.memory(1.0))
        assertEquals(listOf(4, 5, 6), listOf(0.0, 0.5, 1.0).map(Draft::room))
        assertTrue(plain.price(listOf(Facet.QUIET)) < plain.price())
    }
}
