package me.vangoo.mysteries.pathways.whitetower.arts

import me.vangoo.mysteries.pathways.tyrant.Curtain
import me.vangoo.domain.spells.Bend
import me.vangoo.domain.spells.Essence
import me.vangoo.domain.spells.Facet
import me.vangoo.domain.spells.Form
import me.vangoo.domain.spells.Joint
import me.vangoo.domain.spells.Limits
import me.vangoo.domain.spells.Link
import me.vangoo.domain.spells.Spell
import me.vangoo.mysteries.ability.Potency
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.creature.Creatures
import me.vangoo.mysteries.creature.Owners
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.flare
import me.vangoo.mysteries.event.IncomingDamage
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.ArtPayload
import me.vangoo.mysteries.net.payload.ArtPayload.Stage
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.OwnableEntity
import net.minecraft.world.level.block.FallingBlock
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.UUID

/** Where something has been touched, and which way the touch went; [body]: whose, if it was a body. */
class Place(val at: Vec3, val way: Vec3, val body: LivingEntity? = null)

/**
 * One cast of a composed spell at work in the world (Mystic Arts design §3 and §11).
 *
 * A form knows how it moves and reports its touches here ([touch] for a body, [place] for the ground); [Essences] knows what to
 * do with each; the ring on a link repeats or passes on the touch; the joint starts the second link where the first one touched.
 * It asks nothing of a player that a living body does not have, so whoever can cast can cast this.
 */
class Work(
    val level: ServerLevel, private val body: LivingEntity, val spell: Spell, val sequence: Int,
    private val facets: List<Facet> = emptyList(), private val tint: Int = ArtPayload.NO_TINT, private val power: String = "", private val onHit: () -> Unit = {},
) {
    val number = ++count
    val owner: UUID = body.uuid
    private val isPlayer = body is ServerPlayer
    /** It has a side of its own, and that says whom it spares. */
    private val ruled = !isPlayer && (Creatures.mindOf(body) != null || Owners.ownerOf(body) != null)
    private var hit = false
    private var fired = false
    private var entities = 0
    private val until = AbilityServices.scheduler.tick + Limits.CLICK_TICKS

    /** A link on its way: whom it has touched and how often, and where. */
    inner class Strand(val index: Int, val link: Link) {
        val essence: Essence get() = link.carries
        val quiet = link.bend == Bend.QUIET
        val touched = LinkedHashMap<UUID, Int>()
        val trail = ArrayList<Vec3>()
        var from: Vec3 = Vec3.ZERO
        var way: Vec3 = Vec3(1.0, 0.0, 0.0)
        var settled = false
        /** Where it is now: a click finds it even in the air. */
        var spot: Place? = null
        val wide = (1 + 0.25 * facets.count { it == Facet.WIDE }) * if (link.bend == Bend.SPLIT) 0.62 else 1.0
        val harm = Limits.touch(spell, index, sequence)
    }

    private val strands = spell.links.mapIndexed(::Strand)

    val caster: LivingEntity? get() {
        val now = if (isPlayer) level.server.playerList.getPlayer(owner) else body
        return now?.takeIf { it.isAlive && it.level() === level }
    }

    fun begin() {
        live.removeAll { it.until < AbilityServices.scheduler.tick }
        if (spell.joint != null) live += this
        strands[0].spot = Place(body.position(), body.lookAngle, body)
        start(strands[0], null)
    }

    /** [from]: where the first link touched; `null`: out of the caster's own hand. */
    private fun start(s: Strand, from: Place?) {
        s.way = (from?.way ?: body.lookAngle)
        when (s.link.form) {
            Form.RAY -> ray(s, from)
            Form.BALL -> ball(s, from)
            Form.WALL -> wall(s, from)
            Form.ARMOUR -> armour(s, from)
            Form.SEAL -> seal(s, from)
            Form.TOUCH -> hand(s, from)
        }
    }

    // ── Forms ───────────────────────────────────────────────────────────────

    /** It follows the gaze; as a second link it runs along the ground from the place, or goes once more where the first ray has been. */
    private fun ray(s: Strand, from: Place?) {
        val water = s.essence.let { it == Essence.FROST || it == Essence.THIRST || it == Essence.LIGHTNING || it == Essence.BLIZZARD }
        val path = strands[0].trail.takeIf { from != null && spell.joint == Joint.LATER && it.size > 1 }.orEmpty()
        val origin = if (from == null) null else if (path.isNotEmpty()) strands[0].from else from.at.add(0.0, 0.45, 0.0)
        val flat = Vec3(s.way.x, 0.0, s.way.z).let { if (it.lengthSqr() < 1e-4) Vec3(1.0, 0.0, 0.0) else it.normalize() }
        s.from = origin ?: body.eyePosition
        if (origin != null) s.way = flat
        tell(s, Stage.LOOSE, s.from, s.way, Limits.RAY_TICKS, path = path)
        var last: Vec3? = null
        var first: LivingEntity? = null
        lasting(Limits.RAY_TICKS, { settle(s, first?.let { Place(it.position(), s.way, it) } ?: Place(last ?: s.from, s.way)); last?.let { linger(s, it) } }) { age ->
            val now = caster
            if (now == null && from == null) return@lasting false
            val eye = origin ?: now!!.eyePosition
            val look = when {
                path.isNotEmpty() -> Motion.along(path, age.toDouble() / Limits.RAY_TICKS).subtract(eye).normalize()
                origin != null -> flat
                else -> aim(now!!)
            }
            if (origin == null) { s.from = eye; s.way = look }
            val rays = Motion.rays(level, eye, look, s.link.bend, now, if (origin != null && path.isEmpty()) CRAWL else Limits.RAY_REACH, water)
            if (age % Limits.RAY_BEAT == 1) {
                speak(s, eye, true, 0.4f)
                for (reach in rays) if (reach.hit == null) Curtain.meets(level, reach.from, reach.to.add(reach.to.subtract(reach.from).normalize().scale(0.1)), owner)?.splash(0.6f)
                for (reach in rays) for (one in bodies(AABB(reach.from, reach.to).inflate(1.0)) { it.boundingBox.inflate(0.28 * s.wide).clip(reach.from, reach.to).isPresent }) {
                    if (first == null && !friend(one)) first = one
                    touch(s, one, one.boundingBox.center, look)
                }
            }
            if (age % 2 == 0) for (reach in rays) {
                val end = reach.to
                s.spot = Place(end, look)
                if (reach.hit == null || last?.closerThan(end, 0.8) == true && rays.size == 1) continue
                last = end
                if (s.trail.size < 24) s.trail += end
                place(s, end, look, 1.0)
            }
            // Along the ground it touches what it runs over.
            if (origin != null && path.isEmpty() && age % 3 == 0) {
                val under = eye.add(flat.scale(CRAWL * age / Limits.RAY_TICKS)).add(0.0, -0.5, 0.0)
                if (rays[0].to.distanceTo(eye) > under.distanceTo(eye)) { last = under; place(s, under, flat, 1.0) }
            }
            true
        }
    }

    private fun ball(s: Strand, from: Place?) {
        if (from != null) {
            burst(s, from.at, from.way, 0)
            return settle(s, from)
        }
        val look = aim(body)
        s.from = body.eyePosition.add(look.scale(0.7))
        speak(s, s.from, true)
        val fast = 1 + 0.2 * facets.count { it == Facet.SWIFT }
        for ((part, way) in Motion.throws(look, s.link.bend).withIndex()) fly(s, part, s.from, way.scale(fast), 0, owner)
    }

    /** [whose]: whom it does not touch; that changes when somebody turns it back. */
    private fun fly(s: Strand, part: Int, from: Vec3, way: Vec3, rolled: Int, whose: UUID) {
        tell(s, Stage.LOOSE, from, way, Limits.BALL_TICKS, part = part)
        val water = s.essence == Essence.FROST || s.essence == Essence.LIGHTNING
        lasting(Limits.BALL_TICKS, {}) { age ->
            val a = Motion.ball(from, way, age - 1.0)
            val b = Motion.ball(from, way, age.toDouble())
            s.spot = Place(b, way)
            Traces.puller(level, b, whose)?.let { (at, puller) ->
                turned = puller
                fly(s, part, a, at.add(0.0, 1.0, 0.0).subtract(a).normalize().scale(way.length()), rolled, puller)
                return@lasting false
            }
            Curtain.meets(level, a, b, whose)?.let { wet ->
                wet.splash(1.5f)
                val at = wet.at.subtract(way.normalize().scale(0.3))
                burst(s, at, way, part, whose)
                settle(s, Place(at, way))
                return@lasting false
            }
            val wall = Motion.clip(level, a, b, caster, water)
            val met = level.getEntitiesOfClass(LivingEntity::class.java, AABB(a, b).inflate(0.4)) { it.uuid != whose && it.isAlive && !it.isSpectator }.minByOrNull { it.distanceToSqr(a) }
            if (met != null) {
                val at = met.position().add(0.0, 0.1, 0.0)
                burst(s, at, way, part, whose)
                settle(s, Place(at, way, met))
                return@lasting false
            }
            if (wall.type == HitResult.Type.MISS) return@lasting true
            if (rolled < ROLLS && rolls(wall, way)) {
                // It goes on downhill.
                val flat = Vec3(way.x, 0.0, way.z).normalize().scale(0.42)
                fly(s, part, wall.location.add(0.0, 0.3, 0.0).add(flat), flat, rolled + 1, whose)
                return@lasting false
            }
            burst(s, wall.location, way, part, whose)
            settle(s, Place(wall.location, way))
            false
        }
    }

    private fun rolls(wall: BlockHitResult, way: Vec3): Boolean {
        if (wall.direction != Direction.UP || way.horizontalDistanceSqr() < 0.02) return false
        val ahead = wall.blockPos.relative(Direction.getApproximateNearest(way.x, 0.0, way.z))
        return level.getBlockState(ahead).getCollisionShape(level, ahead).isEmpty && level.getBlockState(ahead.above()).getCollisionShape(level, ahead.above()).isEmpty
    }

    /** It comes down and spreads over everybody round [at]. */
    fun burst(s: Strand, at: Vec3, way: Vec3, part: Int, whose: UUID = owner, size: Double = Limits.BURST) {
        val reach = size * s.wide
        val met = level.getEntitiesOfClass(LivingEntity::class.java, AABB.ofSize(at.add(0.0, 0.8, 0.0), reach * 2, 3.4, reach * 2)) {
            it.isAlive && !it.isSpectator && it.distanceToSqr(at) < reach * reach && (it.uuid != whose || kind(s.essence)) &&
                Motion.clip(level, at.add(0.0, 0.6, 0.0), it.boundingBox.center, it, false).type == HitResult.Type.MISS &&
                Curtain.meets(level, at.add(0.0, 0.6, 0.0), it.boundingBox.center, whose) == null
        }.sortedBy { it.distanceToSqr(at) }
        tell(s, Stage.MEET, at, way, HELD, part = part, size = reach.toFloat(), met = met)
        speak(s, at, false)
        if (!s.quiet && bright(s.essence)) flare(AbilityServices.scheduling, level, BlockPos.containing(at.add(0.0, 0.5, 0.0)), 24, 13)
        for (one in met) touch(s, one, at, way, told = false, burst = true)
        place(s, at, way, reach)
        linger(s, at)
    }

    /** It grows across the gaze; as a second link, all round the place. */
    private fun wall(s: Strand, from: Place?) {
        val at = from?.at ?: run {
            val look = Vec3(body.lookAngle.x, 0.0, body.lookAngle.z).normalize()
            body.position().add(look.scale(3.6)).add(0.0, 0.2, 0.0)
        }
        val tall = if (from != null || s.link.bend == Bend.SPLIT) 2 else Limits.WALL_TALL
        val wide = Limits.WALL_WIDE + 2 * facets.count { it == Facet.WIDE }.coerceAtMost(2)
        val columns = Motion.wall(level, at, s.way, wide, tall, from != null, s.link.bend)
        if (columns.isEmpty()) return settle(s, Place(at, s.way))
        val ground = level.getBlockState(columns[columns.size / 2][0].below())
        val look = Essences.wall(s.essence, ground)
        // Sand does not stand, and obsidian does.
        val stands = if (look != null && look.block is FallingBlock) Limits.WALL_TICKS / 3 else Limits.WALL_TICKS
        val light = if (!s.quiet && bright(s.essence)) 12 else 0
        val cells = columns.flatten()
        s.from = at
        tell(s, Stage.LOOSE, at, s.way, stands, size = tall.toFloat(), path = columns.map { Vec3.atBottomCenterOf(it[0]) })
        speak(s, at, true)
        for (row in 0 until tall) later(row * 3) {
            for (column in columns) {
                val pos = column[row]
                val taken = look != null && level.getEntitiesOfClass(LivingEntity::class.java, AABB(pos)) { it.isAlive }.isNotEmpty()
                if (!taken && Conjured.fits(level, pos)) Conjured.put(level, pos, s.essence, look, stands - row * 3, light)
            }
        }
        place(s, at, s.way, 1.0)
        val beats = HashMap<UUID, Int>()
        lasting(stands, {}) { age ->
            s.spot = Place(at, s.way)
            if (age % 5 != 0) return@lasting true
            val standing = cells.filter { Conjured.at(level, it)?.essence == s.essence }
            if (standing.isEmpty()) { if (age > 12) { tell(s, Stage.GONE, at, s.way, 0); return@lasting false } else return@lasting true }
            val all = AABB.encapsulatingFullBlocks(standing.first(), standing.last()).inflate(3.0)
            if (s.essence == Essence.WIND) Traces.turnAside(level, all.deflate(2.0), at)
            for (one in bodies(all, kind(s.essence)) { b -> standing.any { AABB(it).inflate(0.35).intersects(b.boundingBox) } }) {
                if (age < (beats[one.uuid] ?: 0)) continue
                beats[one.uuid] = age + 20
                val near = standing.minBy { it.distToCenterSqr(one.position()) }.let(Vec3::atCenterOf)
                touch(s, one, near, one.boundingBox.center.subtract(near).normalize())
                settle(s, Place(one.position(), s.way, one))
            }
            true
        }
        if (spell.joint == Joint.LATER) settle(s, Place(at, s.way))
    }

    /** It covers the caster, or whoever the first link touched, and is silent until they are struck. */
    private fun armour(s: Strand, from: Place?) {
        val wearer = from?.body?.takeIf { it.isAlive } ?: caster ?: return
        val wearers = if (s.link.bend != Bend.SPLIT) listOf(wearer) else listOf(wearer) + bodies(wearer.boundingBox.inflate(6.0)) { it !== wearer && friend(it) }.take(2)
        for ((part, one) in wearers.withIndex()) {
            suits.remove(one.uuid)?.end()
            suits[one.uuid] = Suit(s, one, part)
            tell(s, Stage.LOOSE, one.position(), s.way, Limits.ARMOUR_TICKS, part = part, met = listOf(one))
        }
        speak(s, wearer.position(), true)
        s.spot = Place(wearer.position(), s.way, wearer)
        if (spell.joint == Joint.LATER) settle(s, Place(wearer.position(), s.way, wearer))
    }

    /** One body dressed in an essence. */
    inner class Suit(val s: Strand, val wearer: LivingEntity, private val part: Int) {
        private var answers = 0
        private var over = false

        init {
            Essences.dress(s.essence, wearer, true)
            lasting(Limits.ARMOUR_TICKS, ::end) { age ->
                s.spot = Place(wearer.position(), s.way, wearer)
                if (s.essence == Essence.WIND && age % 2 == 0) Traces.turnAside(level, wearer.boundingBox.inflate(1.6), wearer.boundingBox.center, wearer)
                !over && wearer.isAlive && wearer.level() === level
            }
        }

        fun struck(blow: IncomingDamage) {
            if (over || blow.source.entity === wearer) return
            val by = blow.source.entity as? LivingEntity
            Essences.worn(this@Work, s.essence, wearer, blow, s.harm)
            if (by != null && by !== wearer && by.isAlive) {
                val way = by.boundingBox.center.subtract(wearer.boundingBox.center).normalize()
                touch(s, by, wearer.boundingBox.center, way)
            }
            tell(s, Stage.MEET, wearer.position(), s.way, HELD, part = part, size = 0.8f, met = listOf(wearer))
            speak(s, wearer.position(), false)
            settle(s, Place(wearer.position(), s.way, wearer))
            if (++answers >= ANSWERS || s.essence == Essence.FROST) end()
        }

        fun end() {
            if (over) return
            over = true
            if (suits[wearer.uuid] === this) suits.remove(wearer.uuid)
            Essences.dress(s.essence, wearer, false)
            tell(s, Stage.GONE, wearer.position(), s.way, 0, part = part)
        }
    }

    /** It lies on a block and waits for the first foot. */
    private fun seal(s: Strand, from: Place?) {
        val at = from?.at ?: (body.pick(6.0, 1f, false) as? BlockHitResult)?.takeIf { it.type != HitResult.Type.MISS }?.location ?: body.position().add(s.way.x * 2, 0.0, s.way.z * 2)
        val middle = BlockPos.containing(at.x, at.y + 0.05, at.z)
        val side = Direction.getApproximateNearest(s.way.x, 0.0, s.way.z).clockWise
        val spots = if (s.link.bend == Bend.SPLIT) listOf(middle, middle.relative(side, 2), middle.relative(side, -2)) else listOf(middle)
        for ((part, pos) in spots.mapNotNull { Motion.ground(level, it) }.withIndex()) {
            val mine = seals.filter { it.owner == owner }
            // The oldest gives up its place; the three of one spell count for one.
            if (part == 0 && mine.map { it.work to it.strand }.distinct().size >= Limits.SEALS) mine.first().let { old -> mine.filter { it.work === old.work && it.strand === old.strand }.forEach { it.over = true } }
            lay(s, part, Vec3.atBottomCenterOf(pos))
        }
        s.spot = Place(Vec3.atBottomCenterOf(Motion.ground(level, middle) ?: middle), s.way)
    }

    class Laid(val owner: UUID, val work: Work, val strand: Strand, val at: Vec3) { var over = false }

    private fun lay(s: Strand, part: Int, at: Vec3) {
        val laid = Laid(owner, this, s, at)
        seals += laid
        tell(s, Stage.LOOSE, at, s.way, Limits.SEAL_TICKS, part = part)
        speak(s, at, true)
        val trap = AABB.ofSize(at.add(0.0, 0.4, 0.0), 0.95 * s.wide.coerceAtLeast(1.0), 0.9, 0.95 * s.wide.coerceAtLeast(1.0))
        lasting(Limits.SEAL_TICKS, { seals -= laid; tell(s, Stage.GONE, at, s.way, 0, part = part) }) { age ->
            if (laid.over) return@lasting false
            if (age < 10 || age % 2 != 0) return@lasting true
            val foot = bodies(trap, kind(s.essence) && age > 60) { !friend(it) || kind(s.essence) }.firstOrNull() ?: return@lasting true
            burst(s, at, s.way, part, size = 1.7)
            settle(s, Place(at, s.way, foot))
            false
        }
    }

    /** The hand glows till the first blow; as a second link it touches at once whoever the first one did. */
    private fun hand(s: Strand, from: Place?) {
        val now = caster
        val whom = from?.body?.takeIf { it.isAlive }
            ?: if (from != null) bodies(AABB.ofSize(from.at, 4.0, 4.0, 4.0), kind(s.essence)) { !friend(it) || kind(s.essence) }.minByOrNull { it.distanceToSqr(from.at) } else if (now is Mob) now.target else null
        if (from != null || !isPlayer) {
            if (whom != null) deliver(s, whom, s.way) else if (from != null) place(s, from.at, s.way, 1.4)
            return
        }
        charges[owner]?.over = true
        val charge = Charge(this, s)
        charges[owner] = charge
        tell(s, Stage.LOOSE, body.position(), s.way, Limits.TOUCH_TICKS, met = listOf(body))
        speak(s, body.position(), true)
        lasting(Limits.TOUCH_TICKS, { if (charges[owner] === charge) charges.remove(owner); tell(s, Stage.GONE, body.position(), s.way, 0) }) { caster != null && !charge.over }
    }

    class Charge(val work: Work, val strand: Strand) { var over = false }

    fun deliver(s: Strand, whom: LivingEntity, way: Vec3) {
        val all = if (s.link.bend != Bend.SPLIT) listOf(whom) else listOf(whom) + bodies(whom.boundingBox.inflate(2.5)) { it !== whom && !friend(it) }.take(2)
        for (one in all) touch(s, one, one.boundingBox.center.subtract(way.scale(0.5)), way)
        speak(s, whom.position(), false)
        place(s, whom.position(), way, 1.2)
        linger(s, whom.position())
        settle(s, Place(whom.position(), way, whom))
    }

    fun deliver(s: Strand, at: Vec3, way: Vec3) {
        tell(s, Stage.MEET, at, way, HELD, size = 1.2f)
        speak(s, at, false)
        place(s, at, way, 1.4)
        linger(s, at)
        settle(s, Place(at, way))
    }

    // ── Touches ─────────────────────────────────────────────────────────────

    /**
     * [who] is touched at [at], the touch going along [way]. [turn]: which one it is of those the ring makes of the first.
     * [burst]: the essence pushes from [at] and not along [way].
     */
    fun touch(s: Strand, who: LivingEntity, at: Vec3, way: Vec3, scale: Double = 1.0, told: Boolean = true, burst: Boolean = false, turn: Int = 0) {
        if (!who.isAlive || who.isSpectator || (friend(who) && !kind(s.essence))) return
        if (turn == 0) {
            val before = s.touched[who.uuid] ?: 0
            if (before >= Limits.touches(s.link.form) || before == 0 && s.touched.size >= Limits.TOUCHES) return
            s.touched[who.uuid] = before + 1
        }
        Potency.from(owner, power) { Essences.touch(this, s.essence, who, s.harm * scale, if (burst) at else null, way) }
        if (!friend(who) && !hit) { hit = true; onHit() }
        if (told) tell(s, Stage.MEET, who.position(), way, HELD, size = 0f, met = listOf(who))
        if (turn == 0 && s.index == 0 && !friend(who) && spell.joint == Joint.STRUCK) fire(Place(who.position(), way, who))
        when (s.link.bend) {
            Bend.ECHO -> if (turn == 0) later(Limits.ECHO) { touch(s, who, at, way, scale * 0.5, burst = burst, turn = 1) }
            Bend.LEAP -> if (turn < Limits.LEAPS) later(LEAP) {
                val next = bodies(who.boundingBox.inflate(Limits.LEAP_REACH)) { it !== who && it.uuid !in s.touched && !friend(it) && who.hasLineOfSight(it) }.minByOrNull { it.distanceToSqr(who) } ?: return@later
                s.touched[next.uuid] = 1
                val over = next.boundingBox.center.subtract(who.boundingBox.center)
                tell(s, Stage.BACK, who.boundingBox.center, over, LEAP, part = 1 + turn, met = listOf(next))
                later(LEAP) { touch(s, next, next.boundingBox.center, over.normalize(), scale * 0.8, turn = turn + 1) }
            }
            else -> {}
        }
    }

    /** The ground and the air round [at] are touched, [reach] blocks each way. */
    private fun place(s: Strand, at: Vec3, way: Vec3, reach: Double, again: Boolean = false) {
        Traces.meet(this, s, at, way, reach)
        Potency.from(owner, power) { Essences.place(this, s, at, way, reach) }
        if (s.link.bend == Bend.ECHO && !again) later(Limits.ECHO) { place(s, at, way, reach * 0.8, true) }
    }

    private fun linger(s: Strand, at: Vec3) = Essences.lingers(s.essence)?.let { (ticks, size) -> stay(s, s.essence, at, size * s.wide, ticks) }

    /** [essence] hangs in the air there from now on. */
    fun stay(s: Strand, essence: Essence, at: Vec3, size: Double, ticks: Int, way: Vec3 = s.way) {
        if (++entities > Limits.ENTITIES) return
        Traces.zone(this, s, essence, at, size, ticks, way)
    }

    /** The first link has done what it does: what comes next is the joint's to say. Only the first time counts. */
    private fun settle(s: Strand, at: Place) {
        s.spot = at
        if (s.settled) return
        s.settled = true
        if (s.link.bend == Bend.RETURN) back(s, at)
        if (s.index != 0) return
        when (spell.joint) {
            Joint.STRUCK -> fire(at)
            Joint.LATER -> later(Limits.LATER) { fire(at) }
            Joint.HURT -> if (s.link.form == Form.ARMOUR) fire(at)
            else -> {}
        }
    }

    /** It flies home and catches everybody on the way. */
    private fun back(s: Strand, from: Place) {
        val now = caster ?: return
        val start = from.at.add(0.0, 0.9, 0.0)
        val ticks = (start.distanceTo(now.boundingBox.center) / 0.8).toInt().coerceIn(4, 40)
        tell(s, Stage.BACK, start, Vec3.ZERO, ticks, met = listOf(now))
        val caught = HashSet<UUID>()
        lasting(ticks, {}) { age ->
            val home = (caster ?: return@lasting false).boundingBox.center
            val at = start.lerp(home, age.toDouble() / ticks)
            for (one in bodies(AABB.ofSize(at, 2.0, 2.2, 2.0)) { true }) {
                if (!caught.add(one.uuid)) continue
                touch(s, one, at, home.subtract(start).normalize(), turn = 1)
            }
            if (age == ticks && kind(s.essence)) caster?.let { touch(s, it, at, Vec3.ZERO, turn = 1) }
            true
        }
    }

    /** The joint opens at [at] and the second link comes out of it. Once. */
    private fun fire(at: Place) {
        if (fired || strands.size < 2) return
        fired = true
        live -= this
        val here = if (at.body?.isAlive == true && at.body.level() === level) Place(at.body.position(), at.way, at.body) else Place(at.at, at.way)
        tell(strands[1], Stage.KNEE, here.at, here.way, KNEE, met = listOfNotNull(here.body))
        sound(ModSounds.PIECE_CLICK, here.at, 0.9f, 1.4f)
        later(KNEE) { start(strands[1], Place(here.body?.takeIf { it.isAlive }?.position() ?: here.at, here.way, here.body)) }
    }

    /** Cast again: the second link goes off where the first one is now. */
    fun click(): Boolean {
        if (spell.joint != Joint.CLICK || fired) return false
        fire(strands[0].spot ?: return false)
        return true
    }

    private fun bears(who: LivingEntity) = spell.joint == Joint.HURT && !fired && strands[0].link.form != Form.ARMOUR && who.uuid in strands[0].touched

    // ── What they all need ──────────────────────────────────────────────────

    private fun aim(from: LivingEntity): Vec3 =
        (from as? Mob)?.target?.let { it.boundingBox.center.subtract(from.eyePosition).normalize() } ?: from.lookAngle

    /** [self]: the caster counts as well. */
    fun bodies(box: AABB, self: Boolean = false, which: (LivingEntity) -> Boolean): List<LivingEntity> =
        level.getEntitiesOfClass(LivingEntity::class.java, box) { it.isAlive && !it.isSpectator && (self || it.uuid != owner) && which(it) }

    /** One's own: they are spared, and only what heals reaches them. */
    fun friend(who: LivingEntity): Boolean = who.uuid == (turned ?: owner) || turned == null && ruled && !Creatures.isFoe(body, who) || striker?.let { it.isAlliedTo(who) || (who as? OwnableEntity)?.owner === it } == true

    /** Whoever has turned it back: from then on it is their spell, and its maker is a stranger to it. */
    private var turned: UUID? = null
    val striker: LivingEntity? get() = turned?.let { level.getEntityInAnyDimension(it) as? LivingEntity } ?: caster

    fun later(ticks: Int, block: () -> Unit) {
        if (ticks <= 0) block() else AbilityServices.scheduling.after(ticks, block)
    }

    fun lasting(ticks: Int, end: () -> Unit, tick: (Int) -> Boolean) = me.vangoo.mysteries.effect.lasting(AbilityServices.scheduling, ticks, 1, end, tick)

    private fun speak(s: Strand, at: Vec3, setsOut: Boolean, volume: Float = 0.8f) {
        if (s.quiet) return
        val (sound, pitch) = Essences.voice(s.essence, setsOut)
        sound(sound, at, volume, pitch)
    }

    fun sound(sound: SoundEvent, at: Vec3, volume: Float, pitch: Float) =
        level.playSound(null, at.x, at.y, at.z, sound, SoundSource.PLAYERS, volume, pitch * (0.95f + 0.1f * level.getRandom().nextFloat()))

    fun tell(s: Strand, stage: Stage, at: Vec3, way: Vec3, ticks: Int, part: Int = 0, size: Float = 1f, met: List<LivingEntity> = emptyList(), path: List<Vec3> = emptyList(), essence: Essence = s.essence) =
        say(level, at, ArtPayload(body.id, number, s.index, part, spell.code, essence.ordinal, stage, at, way, ticks, size * if (stage == Stage.LOOSE) s.wide.toFloat() else 1f, tint, met.take(32).map { it.id }, path))

    companion object {
        private var count = 0

        /** Chains whose second link has not gone off yet. */
        private val live = ArrayList<Work>()
        private val suits = HashMap<UUID, Suit>()
        private val seals = ArrayList<Laid>()
        private val charges = HashMap<UUID, Charge>()

        fun reset() {
            live.clear(); suits.clear(); seals.clear(); charges.clear()
        }

        /** A second cast of [code]: whether there was something to click. */
        fun click(owner: UUID, code: String): Boolean = live.lastOrNull { it.owner == owner && it.spell.code == code }?.click() ?: false
        fun waits(owner: UUID, code: String): Boolean = live.any { it.owner == owner && it.spell.code == code && it.spell.joint == Joint.CLICK && !it.fired }

        fun charge(owner: UUID): Charge? = charges[owner]?.takeIf { !it.over }
        fun wears(who: LivingEntity): Essence? = suits[who.uuid]?.s?.essence
        fun sealAt(owner: UUID): Vec3? = seals.lastOrNull { it.owner == owner }?.at

        /** A blow falls on somebody a spell has to do with. */
        fun onHurt(blow: IncomingDamage) {
            if (blow.amount <= 0f || busy) return
            busy = true
            // What an answer does is not a blow to be answered in its turn: two armours would talk for ever.
            try {
                suits[blow.victim.uuid]?.struck(blow)
                live.toList().filter { it.bears(blow.victim) && blow.source.entity != null }.forEach { it.fire(Place(blow.victim.position(), it.body.lookAngle, blow.victim)) }
            } finally { busy = false }
        }
        private var busy = false

        /** What heals: it reaches one's own, and nobody is spared it. */
        fun kind(essence: Essence) = essence == Essence.LIFE || essence == Essence.DAWN
        fun bright(essence: Essence) = when (essence) { Essence.FIRE, Essence.LIGHT, Essence.LIGHTNING, Essence.WHIRL, Essence.EMBER, Essence.STORM, Essence.DAWN, Essence.CRYSTAL -> true; else -> false }

        fun say(level: ServerLevel, at: Vec3, payload: ArtPayload) = ModChannels.ART.sendTo(level.players().filter { it.distanceToSqr(at) < SEEN * SEEN }, payload)

        private const val SEEN = 64.0
        private const val ROLLS = 8
        const val CRAWL = 14.0
        private const val ANSWERS = 3
        private const val LEAP = 5
        private const val KNEE = 5
        /** How long the client shows a body or a place touched. */
        const val HELD = 60
    }
}
