package me.vangoo.mysteries.gametest

import me.vangoo.domain.spells.Bend
import me.vangoo.domain.spells.Detail
import me.vangoo.domain.spells.Draft
import me.vangoo.domain.spells.Essence
import me.vangoo.domain.spells.Facet
import me.vangoo.domain.spells.Form
import me.vangoo.domain.spells.Honing
import me.vangoo.domain.spells.Link
import me.vangoo.domain.spells.Spell
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Mastery
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.item.ModComponents
import me.vangoo.mysteries.net.payload.WorkshopHandPayload
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.common.Notebook
import me.vangoo.mysteries.pathways.door.abilities.Record
import me.vangoo.mysteries.pathways.whitetower.Library
import me.vangoo.mysteries.pathways.whitetower.Mutation
import me.vangoo.mysteries.pathways.whitetower.abilities.Imitation
import me.vangoo.mysteries.pathways.whitetower.abilities.MirrorCurse
import me.vangoo.mysteries.pathways.whitetower.arts.Arts
import me.vangoo.mysteries.pathways.whitetower.arts.Benches
import me.vangoo.mysteries.pathways.whitetower.arts.Conjured
import me.vangoo.mysteries.pathways.whitetower.arts.Motion
import me.vangoo.mysteries.pathways.whitetower.arts.Repertoire
import me.vangoo.mysteries.pathways.whitetower.arts.Sources
import me.vangoo.mysteries.pathways.whitetower.arts.Traces
import me.vangoo.mysteries.pathways.whitetower.arts.Work
import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.commands.arguments.EntityAnchorArgument
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.network.Filterable
import net.minecraft.world.InteractionHand
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.component.WritableBookContent
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.WrittenBookContent
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.CropBlock
import net.minecraft.world.level.block.LecternBlock
import net.minecraft.world.level.block.entity.LecternBlockEntity
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.Vec3

/** The Mystic Arts (`docs/pathways/whitetower-mystic-arts.md`): every link there is, the six examples of §9, and the workshop. */
class TowerArtsGameTests {

    // ── All 132 links ───────────────────────────────────────────────────────

    @GameTest(maxTicks = LONG, skyAccess = true, padding = 48) fun towerArtsRay(h: GameTestHelper) = everyLink(h, Form.RAY)
    @GameTest(maxTicks = LONG, skyAccess = true, padding = 48) fun towerArtsBall(h: GameTestHelper) = everyLink(h, Form.BALL)
    @GameTest(maxTicks = LONG, skyAccess = true, padding = 48) fun towerArtsWall(h: GameTestHelper) = everyLink(h, Form.WALL)
    @GameTest(maxTicks = LONG, skyAccess = true, padding = 48) fun towerArtsArmour(h: GameTestHelper) = everyLink(h, Form.ARMOUR)
    @GameTest(maxTicks = LONG, skyAccess = true, padding = 48) fun towerArtsSeal(h: GameTestHelper) = everyLink(h, Form.SEAL)
    @GameTest(maxTicks = LONG, skyAccess = true, padding = 48) fun towerArtsTouch(h: GameTestHelper) = everyLink(h, Form.TOUCH)

    private fun everyLink(helper: GameTestHelper, form: Form) {
        AbilityGameTests.Errors.install()
        val since = AbilityGameTests.Errors.mark()
        helper.floor()
        val clock = Clock(helper)
        val caster = helper.magister(4, 0)
        val done = LinkedHashMap<Essence, Float>()
        val turn = if (form == Form.WALL) 260 else 200
        for ((n, essence) in Essence.entries.withIndex()) {
            var cow: Mob? = null
            clock.at(5 + n * turn) {
                caster.health = caster.maxHealth
                val target = helper.body(EntityTypes.COW, 4, 4)
                target.health = 200f
                cow = target
                caster.look(target.boundingBox.center)
                val bend = if (essence.isInside) Bend.INVERT else null
                val spell = Spell(Link(form, if (bend != null) essence.inside!! else essence, bend))
                Arts.conjure(helper.level, caster, spell, 5)
            }
            clock.at(5 + n * turn + 14) {
                val target = cow!!
                when (form) {
                    Form.TOUCH -> { caster.look(target.boundingBox.center); caster.attack(target) }
                    Form.ARMOUR -> caster.hurtServer(helper.level, helper.level.damageSources().mobAttack(target), 2f)
                    // The gaze from the edge falls on the floor two blocks away.
                    Form.SEAL -> helper.level.let { val spot = Work.sealAt(caster.uuid)!!; target.setPos(spot); target.setOnGround(true) }
                    else -> {}
                }
            }
            clock.at(5 + n * turn + 110) {
                done[essence] = 200f - cow!!.health
                cow!!.discard()
                Restraints.release(caster)
            }
        }
        clock.at(10 + Essence.entries.size * turn) {
            println("TOWER ARTS $form: " + done.entries.joinToString { "${it.key.id} %.1f".format(it.value) })
            val idle = done.filterKeys { !Work.kind(it) }.filterValues { it < 1f }.keys
            val cruel = done.filterValues { it > CEILING }
            val healed = done.filterKeys(Work::kind).filterValues { it >= 0f }.keys
            val left = BlockPos.betweenClosed(helper.absolutePos(BlockPos(-10, -1, -10)), helper.absolutePos(BlockPos(18, 6, 18))).filter { helper.level.getBlockState(it).block === Conjured.BLOCK }
            val ours = AbilityGameTests.Errors.since(since).filter { e -> generateSequence(e.thrown) { it.cause }.flatMap { it.stackTrace.asSequence() }.any { "whitetower.arts" in it.className } }
            helper.assertTrue(idle.isEmpty(), "$form нічого не зробила: $idle")
            helper.assertTrue(cruel.isEmpty(), "$form б'є понад міру: $cruel")
            helper.assertTrue(healed.isEmpty(), "$form не гоїть: $healed")
            helper.assertTrue(left.isEmpty(), "$form лишила блоки: ${left.take(3).map { it.immutable() }}")
            helper.assertTrue(ours.isEmpty(), "$form: помилки: $ours")
            helper.level.server.playerList.remove(caster)
            helper.succeed()
        }
    }

    // ── Six examples ────────────────────────────────────────────────────────

    /** Stepped on: frozen, and boulders all round. */
    @GameTest(maxTicks = 400, skyAccess = true, padding = 48) fun towerArtsSnowTrap(h: GameTestHelper) = example(h, "seal.frost-struck-wall.stone") { clock, caster ->
        val pig = h.body(EntityTypes.COW, 7, 7)
        cast(h, caster, clock, 5)
        clock.at(25) { pig.setPos(Work.sealAt(caster.uuid)!!); pig.setOnGround(true) }
        clock.at(60) {
            h.assertTrue(pig.health < 390f || pig.hasEffect(MobEffects.SLOWNESS), "печать не спрацювала")
            h.assertTrue(h.conjured(Essence.STONE) >= 12, "брили не виросли: ${h.conjured(Essence.STONE)}")
            h.succeed()
        }
    }

    /** The river freezes, they walk out on the ice, and the current goes through the water under it. */
    @GameTest(maxTicks = 400, skyAccess = true, padding = 48) fun towerArtsLightningBridge(h: GameTestHelper) = example(h, "ray.frost-later-ray.lightning") { clock, caster ->
        for (x in 1..7) for (z in 3..6) { h.setBlock(x, 0, z, Blocks.WATER); h.setBlock(x, -1, z, Blocks.STONE) }
        caster.look(h.at(4, 4).add(0.0, -0.6, 0.0))
        cast(h, caster, clock, 5)
        var cow: Mob? = null
        clock.at(30) {
            h.assertTrue((1..7).any { x -> (3..6).any { z -> h.getBlockState(BlockPos(x, 0, z)).`is`(Blocks.FROSTED_ICE) } }, "вода не взялася кригою")
            cow = h.body(EntityTypes.COW, 6, 5)
        }
        clock.at(130) { h.assertTrue(cow!!.health < 399f, "струм не дійшов водою"); h.succeed() }
    }

    /** Shot from afar, the guest is drawn to the host. */
    @GameTest(maxTicks = 400, skyAccess = true, padding = 48) fun towerArtsWelcome(h: GameTestHelper) = example(h, "armour.wind-hurt-ball.wind.invert") { clock, caster ->
        val cow = h.body(EntityTypes.COW, 4, 3)
        cast(h, caster, clock, 5)
        var before = 0.0
        clock.at(25) { before = cow.distanceToSqr(caster); caster.hurtServer(h.level, h.level.damageSources().mobAttack(cow), 2f) }
        clock.at(70) { h.assertTrue(Traces.count > 0, "тяга не з'явилась"); h.assertTrue(cow.health < 400f, "гостя не зачепило"); h.succeed() }
    }

    /** Quiet fog, and then a click. */
    @GameTest(maxTicks = 400, skyAccess = true, padding = 48) fun towerArtsPandora(h: GameTestHelper) = example(h, "ball.steam.quiet-click-ball.storm") { clock, caster ->
        val cow = h.body(EntityTypes.COW, 4, 5)
        caster.look(h.at(4, 5))
        cast(h, caster, clock, 5)
        clock.at(60) {
            h.assertTrue(Traces.all(h.level).any { it.essence == Essence.STEAM }, "туману немає")
            h.assertTrue(Traces.all(h.level).none { it.essence == Essence.STORM && it.work.owner == caster.uuid }, "гроза прийшла без клацання")
            h.assertTrue(Work.click(caster.uuid, "ball.steam.quiet-click-ball.storm"), "нема чому клацати")
        }
        clock.at(85) { h.assertTrue(Traces.all(h.level).any { it.essence == Essence.STORM }, "грози немає"); cow.discard(); h.succeed() }
    }

    /** Three strips of ripe wheat: not everything is for a fight. */
    @GameTest(maxTicks = 400, skyAccess = true, padding = 48) fun towerArtsGardener(h: GameTestHelper) = example(h, "ray.life.split") { clock, caster ->
        for (x in 0..7) for (z in 2..7) { h.setBlock(x, 0, z, Blocks.FARMLAND); h.setBlock(x, 1, z, Blocks.WHEAT) }
        caster.look(h.at(4, 3))
        cast(h, caster, clock, 5)
        clock.at(60) {
            val grown = (0..7).count { x -> (2..7).any { z -> h.getBlockState(BlockPos(x, 1, z)).let { it.`is`(Blocks.WHEAT) && it.getValue(CropBlock.AGE) > 2 } } }
            h.assertTrue(grown >= 3, "дозріло смуг: $grown")
            h.succeed()
        }
    }

    /** Up, and there it grows heavy. */
    @GameTest(maxTicks = 400, skyAccess = true, padding = 48) fun towerArtsLastWord(h: GameTestHelper) = example(h, "touch.stone.invert-later-touch.stone") { clock, caster ->
        val cow = h.body(EntityTypes.COW, 4, 2)
        caster.look(cow.boundingBox.center)
        cast(h, caster, clock, 5)
        var top = 0.0
        clock.at(12) { caster.attack(cow) }
        clock.each { top = maxOf(top, cow.y) }
        clock.at(110) {
            h.assertTrue(top > h.at(4, 2).y + 1.5, "не підкинуло: ${top - h.at(4, 2).y}")
            h.assertTrue(cow.y < top - 1 && cow.health < 399f, "не впало")
            h.succeed()
        }
    }

    private fun example(h: GameTestHelper, code: String, play: Example.(Clock, ServerPlayer) -> Unit) {
        h.floor()
        val caster = h.magister(4, 0)
        caster.look(h.at(4, 2))
        Example(Spell.of(code)!!).play(Clock(h), caster)
    }

    class Example(private val spell: Spell) {
        fun cast(h: GameTestHelper, caster: ServerPlayer, clock: Clock, at: Int) = clock.at(at) { Arts.conjure(h.level, caster, spell, 5) }
    }

    // ── Bends and meetings ──────────────────────────────────────────────────

    @GameTest(maxTicks = 700, skyAccess = true, padding = 48)
    fun towerArtsBends(h: GameTestHelper) {
        h.floor()
        val clock = Clock(h)
        val caster = h.magister(4, 0)
        val near = h.body(EntityTypes.COW, 4, 4)
        val next = h.body(EntityTypes.COW, 6, 5)
        fun fresh() { near.health = 400f; next.health = 400f; near.setPos(h.at(4, 4)); next.setPos(h.at(6, 5)); near.deltaMovement = Vec3.ZERO; next.deltaMovement = Vec3.ZERO; caster.look(near.boundingBox.center) }
        clock.at(5) { fresh(); Arts.conjure(h.level, caster, Spell.of("touch.lightning.leap")!!, 5) }
        clock.at(10) { caster.attack(near) }
        clock.at(40) { h.assertTrue(near.health < 395f && next.health < 399f, "стрибок не дійшов до сусіда: ${near.health} ${next.health}") }
        var after = 0f
        clock.at(50) { fresh(); Arts.conjure(h.level, caster, Spell.of("touch.lightning.echo")!!, 5) }
        clock.at(55) { caster.attack(near) }
        clock.at(60) { after = near.health }
        clock.at(90) { h.assertTrue(near.health < after - 1, "луни не було") }
        clock.at(100) { fresh(); caster.look(h.at(4, 4).add(0.0, 0.2, 0.0)); Arts.conjure(h.level, caster, Spell.of("ball.light.return")!!, 5) }
        clock.at(118) { after = near.health }
        clock.at(150) { h.assertTrue(after < 400f, "куля не влучила") }
        // Fire into a wall of ice makes steam; light into crystal comes out as three.
        clock.at(200) { near.setPos(h.at(0, 7)); next.setPos(h.at(7, 7)); caster.look(h.at(4, 4).add(0.0, 1.2, 0.0)); Arts.conjure(h.level, caster, Spell.of("wall.frost")!!, 5) }
        clock.at(225) { h.assertTrue(h.conjured(Essence.FROST) >= 12, "стіна криги: ${h.conjured(Essence.FROST)}"); Arts.conjure(h.level, caster, Spell.of("ray.fire")!!, 5) }
        clock.at(262) { h.assertTrue(Traces.all(h.level).any { it.essence == Essence.STEAM && it.work.owner == caster.uuid }, "крига не стала парою"); h.assertTrue(h.conjured(Essence.FROST) < 14, "стіна ціла") }
        clock.at(450) { Arts.conjure(h.level, caster, Spell.of("wall.crystal")!!, 5) }
        clock.at(475) {
            h.assertTrue(Motion.rays(h.level, caster.eyePosition, caster.lookAngle, null, caster).size == 4, "промінь не розпався на три")
            h.level.server.playerList.remove(caster)
            h.succeed()
        }
    }

    /** Two Magisters: another's pull turns a ball back on whoever threw it. */
    @GameTest(maxTicks = 300, skyAccess = true, padding = 48)
    fun towerArtsDuel(h: GameTestHelper) {
        h.floor()
        val clock = Clock(h)
        val one = h.magister(4, 0)
        val two = h.magister(4, 7)
        one.look(two.eyePosition); two.look(h.at(4, 4))
        clock.at(5) { Arts.conjure(h.level, two, Spell.of("ball.wind.invert")!!, 5) }
        var before = 0f
        clock.at(9) { before = one.health; Arts.conjure(h.level, one, Spell.of("ball.lightning")!!, 5) }
        clock.at(50) {
            h.assertTrue(one.health < before, "куля не повернулась: ${one.health}")
            listOf(one, two).forEach(h.level.server.playerList::remove)
            h.succeed()
        }
    }

    // ── The workshop ────────────────────────────────────────────────────────

    @GameTest(maxTicks = 700, skyAccess = true, padding = 48)
    fun towerArtsWorkshop(h: GameTestHelper) {
        h.floor()
        val clock = Clock(h)
        val master = h.magister(4, 1)
        val at = h.absolutePos(BlockPos(4, 1, 3))
        val lectern = { h.level.getBlockEntity(at) as LecternBlockEntity }
        fun lay(book: ItemStack) {
            h.level.setBlockAndUpdate(at, Blocks.LECTERN.defaultBlockState())
            LecternBlock.tryPlaceBook(master, h.level, at, h.level.getBlockState(at), book)
        }
        // Named by the check of the pairs: once in many runs of the whole suite the workshop does not open there.
        var said: Any? = null
        fun open() { AbilityServices.cooldowns.forget(master.uuid); master.look(Vec3.atCenterOf(at)); said = AbilityRequests.cast(master, AbilityIdentity.of("whitetower_spellcasting")) }
        fun set(detail: Detail, link: Int = 0) = Benches.hand(master, WorkshopHandPayload(WorkshopHandPayload.What.SET, detail.id, link))
        fun sign(name: String) = Benches.hand(master, WorkshopHandPayload(WorkshopHandPayload.What.SIGN, name, 0))
        val beyonder = AbilityServices.beyonders.of(master.uuid)!!

        clock.at(5) {
            h.assertTrue(Repertoire.arts(master).size == 6, "дарунок: ${Repertoire.arts(master).size} заклинань")
            h.assertTrue(beyonder.abilities.count { Notebook.isArt(it.identity.id) } == 6, "заклинань у руках: ${beyonder.abilities.count { Notebook.isArt(it.identity.id) }}")
            h.assertTrue(Repertoire.details(master).size == 6, "деталей: ${Repertoire.details(master)}")
            h.assertTrue(beyonder.abilities.filter { Notebook.isArt(it.identity.id) }.none { Record.isRecordable(it) || Library.shelved(it) }, "чуже закляття можна списати")
            lay(ItemStack(Items.WRITABLE_BOOK))
            open()
            h.assertTrue(Benches.isOpen(master.uuid), "майстерня не відкрилась")
            set(Form.SEAL)
            h.assertTrue(Benches.draft(master.uuid) == "", "сіла деталь, якої не знають")
            set(Form.RAY); set(Essence.FROST)
            h.assertTrue(Repertoire.codeIn(lectern().book) == "ray.frost", "чернетка не в книзі: ${Repertoire.codeIn(lectern().book)}")
            open()
            h.assertTrue(!Benches.isOpen(master.uuid), "майстерня не згорнулась")
            // Evans' ray knows itself and signs the page.
            h.assertTrue(Repertoire.art(master, "ray.frost")?.name == "Заморожувальний промінь Еванса", "промінь не впізнав себе")
            h.assertTrue(lectern().book.item === Items.WRITTEN_BOOK, "сторінка не підписалась")
        }
        // One of one's own, half made, left, come back to, signed.
        clock.at(20) { lay(ItemStack(Items.WRITABLE_BOOK)); open(); set(Form.RAY); master.setPos(h.at(4, 12)) }
        clock.at(45) { h.assertTrue(!Benches.isOpen(master.uuid), "майстерня чекає того, хто пішов"); master.setPos(h.at(4, 1)); open(); h.assertTrue(Benches.draft(master.uuid) == "ray", "чернетки немає") }
        clock.at(50) {
            set(Essence.WIND)
            lectern().book.set(DataComponents.WRITABLE_BOOK_CONTENT, WritableBookContent(listOf(Filterable.passThrough("нотатка"))))
            // The name is written over the lectern: not before the workshop is shut, not a blank one, and only once.
            sign("Зарано")
            open()
            sign("   ")
            h.assertTrue(Repertoire.art(master, "ray.wind") == null, "порожня назва підписала книгу")
            sign("Мітла")
            h.assertTrue(Repertoire.art(master, "ray.wind") == null, "майстерня чекає після відмови")
            open(); open()
            sign("  Мітла ")
            sign("Друга")
            val book = lectern().book
            h.assertTrue(Repertoire.art(master, "ray.wind")?.name == "Мітла", "назва не дала закляття: ${Repertoire.arts(master)}")
            h.assertTrue(Repertoire.isBy(master, book) && Repertoire.signed(book)?.title()?.raw() == "Мітла", "книга на кафедрі не підписана")
            h.assertTrue(Repertoire.signed(book)!!.pages().single().raw().string == "нотатка", "написане в книзі зникло")
            Repertoire.forget(master, "ray.wind")
            // One that is signed in the hand, as any other book, is learnt all the same.
            master.setItemInHand(InteractionHand.MAIN_HAND, book.copy())
        }
        clock.at(70) {
            h.assertTrue(Repertoire.art(master, "ray.wind")?.name == "Мітла", "підпис не дав імені: ${Repertoire.arts(master)}")
            // Dye, then fire.
            lay(master.mainHandItem.copy())
            master.setItemInHand(InteractionHand.MAIN_HAND, ItemStack(Items.DYE.blue()))
            use(master, at)
            h.assertTrue(Repertoire.art(master, "ray.wind")!!.tint > 0, "барвник не взявся")
            master.setItemInHand(InteractionHand.MAIN_HAND, ItemStack(Items.FLINT_AND_STEEL))
            use(master, at)
            h.assertTrue(Repertoire.art(master, "ray.wind") == null && !lectern().hasBook(), "книга не згоріла")
            master.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY)
        }
        // Somebody else's book: learnt, and taken apart for what one lacked.
        clock.at(80) {
            beyonder.setMastery(Mastery(100.0))
            val foreign = ItemStack(Items.WRITABLE_BOOK).also { it.set(ModComponents.SPELL, "seal.life.echo") }
            lay(signed(foreign, "somebody", "Чужа грядка"))
            open()
            h.assertTrue(Repertoire.art(master, "seal.life.echo")?.name == "Чужа грядка", "чужу книгу не вивчено")
            repeat(3) { Benches.hand(master, WorkshopHandPayload(WorkshopHandPayload.What.OFF, "", 0)) }
            h.assertTrue(Repertoire.details(master).containsAll(listOf(Form.SEAL, Essence.LIFE, Bend.ECHO)), "розібрана книга нічого не дала")
            h.assertTrue(Repertoire.codeIn(lectern().book) == "seal.life.echo", "розбирання зіпсувало книгу")
            open()
        }
        // Honing opens a facet, and the bench lets it be cut.
        clock.at(90) {
            repeat(Honing.THRESHOLDS[0]) { Repertoire.hit(master, "seal.life.echo") }
            open()
            Benches.hand(master, WorkshopHandPayload(WorkshopHandPayload.What.SET, Facet.WIDE.id, 0))
            Benches.hand(master, WorkshopHandPayload(WorkshopHandPayload.What.SET, Facet.WIDE.id, 0))
            h.assertTrue(Repertoire.art(master, "seal.life.echo")!!.facets == listOf("cut_wide"), "грань: ${Repertoire.art(master, "seal.life.echo")!!.facets}")
            open()
        }
        // Every pair of essences pressed: eight hold, thirteen blow up, and nobody is hurt by it.
        val pairs = Essence.plain.flatMapIndexed { i, a -> Essence.plain.drop(i + 1).map { a to it } }
        clock.at(100) { Essence.plain.forEach { Repertoire.find(master, it) }; master.health = master.maxHealth }
        for ((n, pair) in pairs.withIndex()) clock.at(110 + n * 26) {
            lay(ItemStack(Items.WRITABLE_BOOK)); open(); set(Form.RAY); set(pair.first); set(pair.second)
            master.setPos(h.at(4, 1)); master.deltaMovement = Vec3.ZERO
            val alloy = Essence.alloy(pair.first, pair.second)
            h.assertTrue(Benches.draft(master.uuid) == (alloy?.let { "ray.${it.id}" } ?: "ray"), "$pair: ${Benches.draft(master.uuid)}, $said")
            open()
        }
        clock.at(110 + pairs.size * 26 + 30) {
            h.assertTrue(Repertoire.details(master).containsAll(Essence.alloys), "сплави не лишились: ${Repertoire.details(master)}")
            h.assertTrue(master.health >= master.maxHealth - 0.1f, "нещасливий випадок поранив: ${master.health}")
            h.level.server.playerList.remove(master)
            h.succeed()
        }
    }

    /** Cast as a power: it costs, it goes together in the palm, a blow scatters it, and it hones by hitting. */
    @GameTest(maxTicks = 300, skyAccess = true, padding = 48)
    fun towerArtsInHand(h: GameTestHelper) {
        h.floor()
        val clock = Clock(h)
        val master = h.magister(4, 0)
        val cow = h.body(EntityTypes.COW, 4, 4)
        val beyonder = AbilityServices.beyonders.of(master.uuid)!!
        val fire = AbilityIdentity.of(Notebook.ART_PREFIX + "ball.fire")
        var full = 0
        clock.at(5) { full = beyonder.spirituality.current; master.look(cow.boundingBox.center); AbilityRequests.cast(master, fire) }
        clock.at(9) { master.hurtServer(h.level, h.level.damageSources().mobAttack(cow), 1f) }
        clock.at(40) { h.assertTrue(cow.health >= 400f && beyonder.spirituality.current >= full, "розсипане закляття вилетіло"); AbilityRequests.cast(master, fire) }
        clock.at(75) {
            h.assertTrue(cow.health < 399f, "куля не влучила")
            h.assertTrue(beyonder.spirituality.current < full, "нічого не коштувало")
            h.assertTrue(AbilityServices.cooldowns.remainingSeconds(master.uuid, fire) > 0, "без відкату")
            h.assertTrue(Repertoire.art(master, "ball.fire")!!.hits == 1, "влучань: ${Repertoire.art(master, "ball.fire")!!.hits}")
        }
        // Out of nature: stand by it while it is drawn out.
        val blaze = arrayOfNulls<Mob>(1)
        clock.at(90) { cow.discard(); blaze[0] = h.body(EntityTypes.STRAY, 4, 3); (blaze[0] as Mob).isNoAi = true }
        clock.at(95) {
            h.assertTrue(Sources.all.containsAll(Detail.all.filter { it !is Essence || it.isPlain }), "недосяжні: ${Detail.all.filter { it !in Sources.all }}")
            blaze[0]!!.discard()
            val slime = h.body(EntityTypes.SLIME, 4, 3); slime.isNoAi = true; blaze[0] = slime
            master.look(slime.boundingBox.center)
            AbilityRequests.cast(master, AbilityIdentity.of("whitetower_analysis"))
        }
        clock.at(215) {
            h.assertTrue(Bend.SPLIT in Repertoire.details(master), "зі слимака нічого не здобуто")
            blaze[0]!!.discard()
            h.level.server.playerList.remove(master)
            h.succeed()
        }
    }

    // ── The Mirror Curse ────────────────────────────────────────────────────

    private val curse = AbilityIdentity.of("whitetower_mirror_curse")

    private fun ready(h: GameTestHelper, master: ServerPlayer, cow: net.minecraft.world.entity.LivingEntity, wound: Float) {
        AbilityServices.scheduling.stopAll(master.uuid); AbilityServices.cooldowns.forget(master.uuid)
        AbilityServices.beyonders.of(master.uuid)!!.let { it.setSpirituality(Spirituality.full(it.maxSpirituality)) }
        master.health = master.maxHealth; cow.health = 400f; cow.removeAllEffects(); cow.invulnerableTime = 0
        cow.hurtServer(h.level, h.level.damageSources().generic(), wound)
        master.look(cow.boundingBox.center)
    }

    /** Nothing to pinch; then a wound torn at the second word, wherever the eyes are, and running on by itself; two blows do not stop it. */
    @GameTest(maxTicks = 500, skyAccess = true, padding = 48)
    fun towerMirrorTears(h: GameTestHelper) {
        h.floor()
        val clock = Clock(h)
        val master = h.magister(4, 0)
        val cow = h.body(EntityTypes.COW, 4, 5)
        val other = h.body(EntityTypes.COW, 0, 5)
        val beyonder = AbilityServices.beyonders.of(master.uuid)!!
        fun wound(much: Float) { cow.invulnerableTime = 0; cow.hurtServer(h.level, h.level.damageSources().generic(), much) }
        fun blow() { master.invulnerableTime = 0; master.hurtServer(h.level, h.level.damageSources().mobAttack(cow), 1f) }
        var full = 0
        var hurt = 0f
        var stood = cow.position()
        clock.at(5) { master.look(cow.boundingBox.center); full = beyonder.spirituality.current; AbilityRequests.cast(master, curse) }
        clock.at(15) { AbilityRequests.cast(master, curse); h.assertTrue(cow.health == 400f && !Restraints.isRestrained(cow), "здорове защипнуло") }
        // What is done while it is held counts, and so do the eyes only as far as they rest on somebody with a wound.
        clock.at(20) { wound(6f); blow() }
        clock.at(35) { wound(4f); blow(); master.look(other.boundingBox.center) }
        clock.at(60) {
            hurt = cow.health
            stood = cow.position()
            h.assertTrue(beyonder.spirituality.current >= full, "дзеркало вже чогось коштувало")
            AbilityRequests.cast(master, curse)
        }
        clock.at(63) { h.assertTrue(Restraints.isRestrained(cow), "ціль не завмерла") }
        clock.at(72) {
            h.assertTrue(hurt - cow.health in 6.5f..7.5f, "одразу розійшлось не 70%: ${hurt - cow.health}")
            h.assertTrue(beyonder.spirituality.current < full, "розрив нічого не коштував")
            h.assertTrue(AbilityServices.cooldowns.remainingSeconds(master.uuid, curse) > 10, "без відкату")
        }
        clock.at(130) {
            h.assertTrue(hurt - cow.health in 9.5f..10.5f, "рана повторилась не вся: ${hurt - cow.health}")
            h.assertTrue(other.health == other.maxHealth, "зачепило сусіда")
            h.assertTrue(cow.position().distanceTo(stood) < 0.2, "рана відкинула тіло на ${cow.position().distanceTo(stood)}")
            ready(h, master, cow, 390f); hurt = cow.health
        }
        // However great the wound, no more than a share of a life; and another wounded one comes into the glass by being looked at.
        clock.at(140) {
            other.invulnerableTime = 0; other.hurtServer(h.level, h.level.damageSources().generic(), 300f); hurt = other.health
            AbilityRequests.cast(master, curse)
        }
        clock.at(150) { master.look(other.boundingBox.center) }
        clock.at(165) { AbilityRequests.cast(master, curse) }
        clock.at(230) {
            val most = other.maxHealth * MirrorCurse.MOST_OF_LIFE
            h.assertTrue(hurt - other.health.coerceAtLeast(0f) in minOf(most, hurt) * 0.95f..minOf(most, hurt) * 1.05f, "стеля $most, а забрано ${hurt - other.health}")
            h.level.server.playerList.remove(master)
            h.succeed()
        }
    }

    /** What stops it: healing, three blows to the holder, being unseen, a wall; and gone inward it has a ceiling. */
    @GameTest(maxTicks = 500, skyAccess = true, padding = 48)
    fun towerMirrorCountered(h: GameTestHelper) {
        h.floor()
        val clock = Clock(h)
        val master = h.magister(4, 0)
        val cow = h.body(EntityTypes.COW, 4, 5)
        var hurt = 0f
        fun ways(from: Int, name: String, counter: () -> Unit) {
            // The mirror of the way before is put away first.
            clock.at(from - 3) { AbilityServices.scheduling.stopAll(master.uuid) }
            clock.at(from) { ready(h, master, cow, 10f); hurt = cow.health; AbilityRequests.cast(master, curse) }
            clock.at(from + 10) { counter() }
            clock.at(from + 12) { AbilityRequests.cast(master, curse) }
            clock.at(from + 70) { h.assertTrue(cow.health >= hurt, "$name не рятує: ${hurt - cow.health}") }
        }
        ways(5, "зцілення") { cow.health = 400f }
        ways(85, "три удари") { repeat(3) { master.invulnerableTime = 0; master.hurtServer(h.level, h.level.damageSources().mobAttack(cow), 1f) } }
        clock.at(90 + 10) { AbilityServices.cooldowns.remainingSeconds(master.uuid, curse).let { h.assertTrue(it in 1..8, "розбите дзеркало одразу ціле: $it") } }
        ways(165, "невидимість") { cow.addEffect(net.minecraft.world.effect.MobEffectInstance(MobEffects.INVISIBILITY, 60)) }
        ways(245, "стіна") { for (x in 2..6) for (y in 1..4) h.setBlock(BlockPos(x, y, 2), Blocks.STONE) }
        clock.at(330) {
            for (x in 2..6) for (y in 1..4) h.setBlock(BlockPos(x, y, 2), Blocks.AIR)
            master.health = master.maxHealth; master.invulnerableTime = 0
            master.hurtServer(h.level, h.level.damageSources().generic(), 12f); hurt = master.health
            AbilityServices.cooldowns.forget(master.uuid)
            // One's own is not imitated: a Polymath it is, who has only seen it done.
            Ascension.forget(master); Ascension.bestow(master, ModPathways.byName("WhiteTower")!!, Sequence(6))
            AbilityServices.beyonders.of(master.uuid)!!.let { it.setSpirituality(Spirituality.full(it.maxSpirituality)) }
            Library.learn(master, mapOf(curse.id to Library.Degree.UNDERSTOOD))
            master.look(cow.boundingBox.center)
            Imitation.fate(master, Mutation.INWARD)
            println("TOWER MIRROR INWARD ${AbilityRequests.cast(master, AbilityIdentity.of(Notebook.IMITATION_PREFIX + curse.id))}")
        }
        clock.at(440) {
            println("TOWER MIRROR INWARD $hurt -> ${master.health}")
            h.assertTrue(master.health < hurt, "дзеркало на себе нічого не зробило")
            h.assertTrue(master.isAlive && hurt - master.health <= MirrorCurse.OWN, "дзеркало на себе без стелі: ${hurt - master.health}")
            h.level.server.playerList.remove(master)
            h.succeed()
        }
    }

    private fun signed(draft: ItemStack, author: String, title: String): ItemStack = draft.transmuteCopy(Items.WRITTEN_BOOK).also {
        it.remove(DataComponents.WRITABLE_BOOK_CONTENT)
        it.set(DataComponents.WRITTEN_BOOK_CONTENT, WrittenBookContent(Filterable.passThrough(title), author, 0, emptyList(), true))
    }

    private fun use(player: ServerPlayer, at: BlockPos) {
        val hit = BlockHitResult(Vec3.atCenterOf(at), net.minecraft.core.Direction.UP, at, false)
        player.gameMode.useItemOn(player, player.level(), player.mainHandItem, InteractionHand.MAIN_HAND, hit)
    }

    /** `runAfterDelay` may not be called from inside itself: the test keeps its own time. */
    class Clock(helper: GameTestHelper) {
        private var now = 0
        private val works = ArrayList<Pair<Int, () -> Unit>>()
        private val steady = ArrayList<() -> Unit>()
        init { helper.onEachTick { now++; works.filter { it.first == now }.forEach { it.second() }; steady.forEach { it() } } }
        fun at(tick: Int, work: () -> Unit) { works += tick to work }
        fun each(work: () -> Unit) { steady += work }
    }

    private companion object {
        const val LONG = 6200
        /** Nothing a Sequence 5 throws takes more than this from one body, however it is put together. */
        const val CEILING = 24f

        fun GameTestHelper.magister(x: Int, z: Int): ServerPlayer = player(x, z, "magister$x$z").also {
            Ascension.bestow(it, ModPathways.byName("WhiteTower")!!, Sequence(5))
            val beyonder = AbilityServices.beyonders.of(it.uuid)!!
            beyonder.setSpirituality(Spirituality.full(beyonder.maxSpirituality))
            it.setOnGround(true)
        }

        fun ServerPlayer.look(at: Vec3) {
            lookAt(EntityAnchorArgument.Anchor.EYES, at)
            yRotO = yRot; xRotO = xRot; yHeadRot = yRot; yHeadRotO = yRot
        }

        /** Stands where it is put and lives through anything, but can be pushed. */
        fun <T : Mob> GameTestHelper.body(type: EntityType<T>, x: Int, z: Int): T = spawn(type, BlockPos(x, 1, z)).also {
            it.getAttribute(Attributes.MAX_HEALTH)!!.baseValue = 400.0
            it.getAttribute(Attributes.MOVEMENT_SPEED)?.baseValue = 0.0
            (it as LivingEntity).health = 400f
        }

        fun GameTestHelper.conjured(essence: Essence): Int =
            BlockPos.betweenClosed(absolutePos(BlockPos(-8, -1, -8)), absolutePos(BlockPos(15, 6, 15))).count { Conjured.at(level, it)?.essence == essence }
    }
}
