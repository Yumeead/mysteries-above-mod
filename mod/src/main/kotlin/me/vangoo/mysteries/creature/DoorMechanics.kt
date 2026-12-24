package me.vangoo.mysteries.creature

import com.mojang.serialization.Codec
import com.mojang.serialization.MapCodec
import com.mojang.serialization.codecs.RecordCodecBuilder
import me.vangoo.domain.PathwayBranding
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.RgbColor
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.context.Scheduling
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.event.CreatureCast
import me.vangoo.mysteries.event.Teleported
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.DoorKind
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Page
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Passage
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Step
import me.vangoo.mysteries.pathways.door.Door
import me.vangoo.mysteries.pathways.door.Passages
import me.vangoo.mysteries.pathways.door.abilities.Distraction
import me.vangoo.mysteries.pathways.door.abilities.EscapeTrick
import me.vangoo.mysteries.pathways.door.abilities.PettyTricks
import me.vangoo.mysteries.pathways.door.abilities.SleightOfHand
import me.vangoo.mysteries.pathways.door.abilities.doorFor
import me.vangoo.mysteries.pathways.door.abilities.doorway
import me.vangoo.mysteries.pathways.door.abilities.horizontal
import me.vangoo.mysteries.pathways.door.abilities.jolt
import me.vangoo.mysteries.pathways.door.abilities.lasting
import me.vangoo.mysteries.pathways.door.abilities.later
import me.vangoo.mysteries.pathways.door.abilities.sound
import me.vangoo.mysteries.pathways.door.abilities.vault
import me.vangoo.mysteries.pathways.justiciar.Prohibitions
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.PositionMoveRotation
import net.minecraft.world.entity.Relative
import net.minecraft.world.entity.projectile.arrow.AbstractArrow
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import kotlin.math.ceil

/*
 * The Door's tricks in a creature's hands (Door plan, phase 7). Each is the player's own power, drawn and carried out by the
 * same code; what differs is who it is aimed at and when it is worth doing ([Mechanic.fits]).
 *
 * A wild Trickmaster is beaten the way a Trickmaster player is: turn away from the flash, stand still on the grease, step
 * off the line of the ice, and do not trust the one who stands there after a bang.
 */

private val scheduling: Scheduling get() = AbilityServices.scheduling
private val petty = PettyTricks()
private val distraction = Distraction()
private val vanishing = EscapeTrick()
private val hand = SleightOfHand(far = true)

private val COLOR: RgbColor get() = PathwayBranding.liquidOf(Door.NAME)

private fun foes(caster: LivingEntity): (LivingEntity) -> Boolean = { Creatures.isFoe(caster, it) }

/** Whether [body] can still go on with what it began: it lives, it is where it was, and nobody holds it. */
private fun able(body: LivingEntity, level: ServerLevel) =
    body.isAlive && !body.isRemoved && body.level() === level && !Restraints.isRestrained(body)

private fun face(body: LivingEntity, at: Vec3) {
    val off = at.subtract(body.eyePosition)
    val yaw = Math.toDegrees(kotlin.math.atan2(-off.x, off.z)).toFloat()
    body.yRot = yaw
    body.yHeadRot = yaw
    body.yBodyRot = yaw
    body.xRot = -Math.toDegrees(kotlin.math.atan2(off.y, off.horizontalDistance())).toFloat()
}

/** Carries [body] to [to] in [ticks] by a [curve] of the way, through whatever stands there, and then [arrived]. */
private fun glide(body: LivingEntity, to: Vec3, ticks: Int, curve: (Float) -> Float = { it }, arrived: () -> Unit) {
    val from = body.position()
    val level = body.level() as ServerLevel
    val ghostly = body.noPhysics
    body.noPhysics = true
    lasting(scheduling, ticks, period = 1, end = {
        body.noPhysics = ghostly
        body.deltaMovement = Vec3.ZERO
        body.resetFallDistance()
        if (body.isAlive && !body.isRemoved) arrived()
    }) { age ->
        if (!body.isAlive || body.isRemoved || body.level() !== level) return@lasting false
        val at = from.lerp(to, curve(age.toFloat() / ticks).toDouble())
        body.setPos(at.x, at.y, at.z)
        body.deltaMovement = Vec3.ZERO
        true
    }
}

private fun roomFor(body: LivingEntity, at: Vec3): Boolean =
    body.level().noCollision(body, body.boundingBox.move(at.subtract(body.position())).deflate(0.01))

// ── Seq. 9 ─────────────────────────────────────────────────────────────────────

/**
 * A wall is no refuge from an Apprentice: with one between the creature and its mark, a door opens in it and the creature
 * walks in. It has to stand right by the wall, and to fit on the other side: a giant does not come into a hut.
 */
class ThroughWall(val thickness: Int) : Mechanic {
    override val type get() = "through_wall"

    private class Way(val entrance: Vec3, val far: Vec3, val exit: Vec3, val through: Vec3)

    override fun fits(caster: LivingEntity, target: LivingEntity?): Boolean =
        target != null && !caster.hasLineOfSight(target) && way(caster, target) != null

    override fun apply(cast: SkillCast, subject: LivingEntity) {
        val caster = cast.caster
        val level = cast.level
        val way = way(caster, cast.target ?: return) ?: return
        if (Prohibitions.bars(caster, OPENING)) return
        val scale = doorFor(caster)
        doorway(scheduling, level, way.entrance, way.through, STANDS, COLOR, DoorKind.WALL, thickness + 1f, scale = scale)
        doorway(scheduling, level, way.far, way.through.reverse(), STANDS, COLOR, DoorKind.WALL, thickness + 1f, scale = scale)
        // It waits for its own door: walking on meanwhile it would be somewhere else when that opens.
        (caster as? net.minecraft.world.entity.Mob)?.navigation?.stop()
        later(scheduling, DoorKind.WALL.opened) {
            if (!able(caster, level) || caster.position().distanceTo(way.entrance) > REACH + caster.bbWidth + 1 || !roomFor(caster, way.exit)) return@later
            jolt(level, way.entrance)
            sound(level, way.entrance, SoundEvents.IRON_DOOR_OPEN, 1f, 0.8f)
            val start = caster.position()
            glide(caster, way.exit, WALK) {
                jolt(level, way.far)
                Passages.record(Teleported(caster, level, start, level, way.exit))
            }
        }
    }

    private fun way(caster: LivingEntity, target: LivingEntity): Way? {
        val level = caster.level()
        val chest = caster.position().add(0.0, minOf(1.2, caster.bbHeight * 0.5), 0.0)
        val toward = horizontal(target.position().subtract(caster.position()))
        val reach = REACH + caster.bbWidth / 2
        val hit = level.clip(ClipContext(chest, chest.add(toward.scale(reach)), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, caster)) as BlockHitResult
        if (hit.type == HitResult.Type.MISS || hit.direction.axis.isVertical) return null
        val face = hit.direction
        val wall = BlockPos(hit.blockPos.x, caster.blockPosition().y, hit.blockPos.z)
        // The leaves of its door are the wall itself, so there has to be wall enough for the whole arch.
        val scale = doorFor(caster)
        val beside = ceil((scale - 1) / 2).toInt()
        val arch = BlockPos.betweenClosed(wall.relative(face.clockWise, beside), wall.relative(face.counterClockWise, beside).above(ceil(scale * 2).toInt() - 1))
        if (arch.any { !level.getBlockState(it).isFaceSturdy(level, it, face) }) return null
        val exit = (1..thickness).map { wall.relative(face.opposite, it) }
            .firstOrNull { roomFor(caster, Vec3.atBottomCenterOf(it)) } ?: return null
        if (!level.getBlockState(exit.below()).isFaceSturdy(level, exit.below(), Direction.UP)) return null
        val out = Vec3.atBottomCenterOf(exit)
        // The far side of a pillar brings it no nearer.
        if (out.distanceTo(target.position()) >= caster.position().distanceTo(target.position())) return null
        val through = face.opposite.unitVec3
        return Way(Vec3.atBottomCenterOf(wall).subtract(through.scale(0.5)), out.subtract(through.scale(0.5)), out, through)
    }

    companion object {
        private val OPENING = AbilityIdentity.of("door_opening")
        private const val REACH = 3.0
        private const val STANDS = 14
        private const val WALK = 7

        val CODEC: MapCodec<ThroughWall> = Codec.INT.optionalFieldOf("thickness", 3).xmap(::ThroughWall, ThroughWall::thickness)
    }
}

// ── Seq. 8 ─────────────────────────────────────────────────────────────────────

/** Flash paper: blinds whoever looks. It is not wasted on a mark that has turned away. */
object FlashPaper : Mechanic {
    override val type get() = "flash_paper"

    override fun fits(caster: LivingEntity, target: LivingEntity?): Boolean = target != null && distraction.saw(target, caster)

    override fun apply(cast: SkillCast, subject: LivingEntity) =
        distraction.flash(scheduling, AbilityServices.events.scopeOf(cast.caster.uuid, FLASH), cast.level, cast.caster, foes(cast.caster))

    private val FLASH = AbilityIdentity.of("door_flash")
    val CODEC: MapCodec<FlashPaper> = MapCodec.unit(FlashPaper)
}

/** A bang where the caster stands, and in the noise they are elsewhere, up to [radius] blocks off. Somebody still stands there. */
class Vanish(val radius: Double) : Mechanic {
    override val type get() = "vanish"

    override fun apply(cast: SkillCast, subject: LivingEntity) {
        val caster = cast.caster
        val level = cast.level
        if (Prohibitions.bars(caster, TRICK)) return
        val from = cast.target?.position()
        // Farther from whoever they run from than they are now, if there is such a place.
        val spots = List(TRIES) { SafeSpots.near(level, caster.position(), radius, caster.random) }.filterNotNull()
            .filter { it.distanceTo(caster.position()) > CLOSEST && roomFor(caster, it) }
        val spot = spots.maxByOrNull { if (from == null) 0.0 else it.distanceToSqr(from) } ?: return
        distraction.blast(level, caster, caster.position().add(0.0, caster.bbHeight * 0.6, 0.0))
        vanishing.swap(scheduling, AbilityServices.events.scopeOf(caster.uuid, TRICK), level, caster, spot)
    }

    companion object {
        private val TRICK = AbilityIdentity.of("door_escape_trick")
        private const val TRIES = 6
        private const val CLOSEST = 2.5

        val CODEC: MapCodec<Vanish> = Codec.DOUBLE.fieldOf("radius").xmap(::Vanish, Vanish::radius)
    }
}

/** A snap of the fingers sets the mark alight for [ticks]. */
class Snap(val ticks: Int) : Mechanic {
    override val type get() = "snap"

    override fun apply(cast: SkillCast, subject: LivingEntity) =
        petty.snap(scheduling, cast.level, cast.caster, subject.boundingBox.center) { if (subject.isAlive) subject.igniteForTicks(ticks) }

    companion object {
        val CODEC: MapCodec<Snap> = Codec.INT.fieldOf("ticks").xmap(::Snap, Snap::ticks)
    }
}

/** A chain of ice to the marked spot: it chills whoever is still there when it comes, and bites for [damage]. */
class IceChain(val damage: Float) : Mechanic {
    override val type get() = "ice_chain"

    override fun apply(cast: SkillCast, subject: LivingEntity) {
        val caster = cast.caster
        val level = cast.level
        val aim = cast.impact.add(0.0, (cast.target?.bbHeight ?: 1.8f) * 0.55, 0.0)
        val wall = level.clip(ClipContext(caster.eyePosition, aim, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, caster))
        val at = if (wall.type == HitResult.Type.MISS) aim else wall.location
        petty.chain(scheduling, level, caster, at) {
            level.getEntitiesOfClass(LivingEntity::class.java, AABB.ofSize(at, WIDE, WIDE, WIDE)) { Creatures.isFoe(caster, it) }.forEach {
                petty.chill(it)
                it.hurtServer(level, level.damageSources().indirectMagic(caster, caster), damage * cast.power)
            }
        }
    }

    companion object {
        private const val WIDE = 1.6
        val CODEC: MapCodec<IceChain> = Codec.FLOAT.fieldOf("damage").xmap(::IceChain, IceChain::damage)
    }
}

/** A discharge by touch, or along the water and metal both stand in, however far that is within the technique's range. */
class Discharge(val damage: Float) : Mechanic {
    override val type get() = "discharge"

    override fun fits(caster: LivingEntity, target: LivingEntity?): Boolean =
        target != null && (touches(caster, target) || petty.joined(caster.level() as ServerLevel, caster, target))

    override fun apply(cast: SkillCast, subject: LivingEntity) {
        val caster = cast.caster
        val touched = subject.takeIf { touches(caster, it) }
        val at = touched?.boundingBox?.center ?: caster.position()
        petty.discharge(cast.level, caster, at, petty.touching(cast.level, touched ?: caster), touched, damage * cast.power, foes(caster))
        caster.swing(InteractionHand.MAIN_HAND)
    }

    private fun touches(caster: LivingEntity, target: LivingEntity) = caster.boundingBox.inflate(TOUCH).intersects(target.boundingBox)

    companion object {
        private const val TOUCH = 2.0
        val CODEC: MapCodec<Discharge> = Codec.FLOAT.fieldOf("damage").xmap(::Discharge, Discharge::damage)
    }
}

/** Wind out of the sleeve at whoever has come too near. */
object Gust : Mechanic {
    override val type get() = "gust"

    override fun apply(cast: SkillCast, subject: LivingEntity) {
        val target = cast.target ?: return
        val way = target.boundingBox.center.subtract(cast.caster.eyePosition)
        petty.blow(cast.level, cast.caster, if (way.lengthSqr() < 1.0E-4) cast.caster.lookAngle else way.normalize(), foes(cast.caster))
    }

    val CODEC: MapCodec<Gust> = MapCodec.unit(Gust)
}

/** Grease under the mark. */
object Slick : Mechanic {
    override val type get() = "slick"

    override fun fits(caster: LivingEntity, target: LivingEntity?): Boolean = target != null && target.onGround()

    override fun apply(cast: SkillCast, subject: LivingEntity) = petty.spill(scheduling, cast.level, cast.caster, cast.impact)

    val CODEC: MapCodec<Slick> = MapCodec.unit(Slick)
}

// ── Seq. 6 ─────────────────────────────────────────────────────────────────────

/**
 * A sheet out of a wild Scribe's notebook: it burns in their hands, and one of [skills], somebody else's technique, comes
 * out of it. The pattern left over them is that power's own.
 */
class PageOf(val skills: List<ResourceKey<CreatureSkill>>) : Mechanic {
    override val type get() = "page"

    override fun apply(cast: SkillCast, subject: LivingEntity) {
        val caster = cast.caster
        val level = cast.level
        val target = cast.target ?: return
        val skill = skills.mapNotNull { Creatures.skill(level, it) }.filter { it.power != null && it.fits(caster, target) }.randomOrNull() ?: return
        val power = skill.power ?: return
        ModChannels.WORLD_EFFECT.sendTo(PlayerLookup.tracking(caster), Page(Page.Kind.CAST, caster.id, power.id))
        sound(level, caster.position(), SoundEvents.BOOK_PAGE_TURN, 0.9f, 0.7f)
        later(scheduling, Page.RELEASE) {
            if (!able(caster, level) || !target.isAlive || target.level() !== level) return@later
            sound(level, caster.position(), SoundEvents.FIRECHARGE_USE, 0.35f, 1.6f)
            Creatures.sequenceOf(caster)?.let { AbilityServices.events.publish(CreatureCast(caster, power, it)) }
            skill.release(caster, target, target.position(), cast.power)
        }
    }

    companion object {
        val CODEC: MapCodec<PageOf> = ResourceKey.codec(CreatureRegistries.SKILL).listOf().fieldOf("skills").xmap(::PageOf, PageOf::skills)
    }
}

// ── Seq. 5 ─────────────────────────────────────────────────────────────────────

/**
 * The Traveller circles: [steps] in a row round the mark, the last of them behind its back, an afterimage left at each.
 * A moment after that comes [then] — time enough to turn round, or to be gone.
 */
class BlinkBehind(val distance: Double, val steps: Int, val then: List<Mechanic>) : Mechanic {
    override val type get() = "blink_behind"

    override fun fits(caster: LivingEntity, target: LivingEntity?): Boolean = target != null && landing(caster, target, steps) != null

    override fun apply(cast: SkillCast, subject: LivingEntity) {
        if (!Prohibitions.bars(cast.caster, BLINK)) step(cast, subject, 1)
    }

    private fun step(cast: SkillCast, foe: LivingEntity, turn: Int) {
        val caster = cast.caster
        val level = cast.level
        if (!able(caster, level) || !foe.isAlive || foe.level() !== level) return
        val to = landing(caster, foe, turn) ?: return
        val from = caster.position()
        val way = from.distanceTo(to)
        val ahead = horizontal(to.subtract(from))
        val flight = ceil(way / SPEED).toInt().coerceIn(MIN_FLIGHT, MAX_FLIGHT)
        val opened = DoorKind.BLINK.opened
        val pale = COLOR.shade(PALE)
        doorway(scheduling, level, to.add(ahead.scale(DOOR_GAP)), ahead.reverse(), flight, pale, DoorKind.BLINK, scale = doorFor(caster))
        if (way >= Step.SHORT) doorway(scheduling, level, from.add(ahead.scale(DOOR_GAP)), ahead.reverse(), flight, pale, DoorKind.BLINK, scale = doorFor(caster))
        ModChannels.WORLD_EFFECT.sendTo(PlayerLookup.tracking(caster), Step(caster.id, from, to, COLOR.packed, opened, flight, 0f, 0f))
        sound(level, from, SoundEvents.AMETHYST_BLOCK_CHIME, 1f, 1.4f)
        later(scheduling, opened) {
            if (!able(caster, level)) return@later
            glide(caster, to, flight, Passage::travelled) {
                Passages.record(Teleported(caster, level, from, level, to))
                sound(level, to, SoundEvents.AMETHYST_BLOCK_CHIME, 1f, 1.6f)
                face(caster, foe.eyePosition)
                if (turn < steps) later(scheduling, BETWEEN) { step(cast, foe, turn + 1) }
                else later(scheduling, STRIKES_AFTER) { strike(cast, foe) }
            }
        }
    }

    private fun strike(cast: SkillCast, foe: LivingEntity) {
        val caster = cast.caster
        if (!able(caster, cast.level) || !foe.isAlive || foe.level() !== caster.level()) return
        face(caster, foe.eyePosition)
        caster.swing(InteractionHand.MAIN_HAND)
        if (caster.boundingBox.inflate(ARM).intersects(foe.boundingBox)) then.forEach { it.apply(cast, foe) }
    }

    /** Where the step number [turn] comes out: to one side of [foe], to the other, and in the end at its back. */
    private fun landing(caster: LivingEntity, foe: LivingEntity, turn: Int): Vec3? {
        val level = caster.level()
        val back = Vec3.directionFromRotation(0f, foe.yHeadRot).reverse().scale((foe.bbWidth + caster.bbWidth) / 2.0 + distance + if (turn == steps) 0.0 else CIRCLE)
        val main = if (turn == steps) 0.0 else if (turn % 2 == 1) ASIDE else -ASIDE
        val chest = foe.position().add(0.0, foe.bbHeight * 0.5, 0.0)
        return AROUND.firstNotNullOfOrNull { more ->
            val spot = foe.position().add(back.yRot(Math.toRadians(main + more).toFloat()))
            HEIGHTS.map { spot.add(0.0, it, 0.0) }.firstOrNull { at ->
                val below = BlockPos.containing(at.x, at.y - 0.1, at.z)
                roomFor(caster, at) && !level.getBlockState(below).getCollisionShape(level, below).isEmpty &&
                    level.clip(ClipContext(chest, at.add(0.0, 1.0, 0.0), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, caster)).type == HitResult.Type.MISS
            }
        }
    }

    companion object {
        private val BLINK = AbilityIdentity.of("door_blink")
        private val AROUND = listOf(0.0, 35.0, -35.0, 70.0, -70.0)
        private val HEIGHTS = listOf(0.0, 1.0, -1.0)
        private const val ASIDE = 105.0
        /** It circles wider than it strikes: one must be able to see it go round. */
        private const val CIRCLE = 1.8
        private const val SPEED = 4.0
        private const val MIN_FLIGHT = 3
        private const val MAX_FLIGHT = 6
        private const val DOOR_GAP = 0.6
        private const val PALE = 0.35
        private const val BETWEEN = 6
        private const val STRIKES_AFTER = 9
        private const val ARM = 1.6

        val CODEC: MapCodec<BlinkBehind> = RecordCodecBuilder.mapCodec { row ->
            row.group(
                Codec.DOUBLE.optionalFieldOf("distance", 0.7).forGetter(BlinkBehind::distance),
                Codec.intRange(1, 3).optionalFieldOf("steps", 1).forGetter(BlinkBehind::steps),
                nested().optionalFieldOf("then", emptyList()).forGetter(BlinkBehind::then),
            ).apply(row) { distance, steps, then -> BlinkBehind(distance, steps, then) }
        }
    }
}

/**
 * A Traveller who is losing leaves by a door, and comes out of another [reach] blocks off. The door stands open a while
 * behind them, for them as for a player: whoever runs in after them is there too.
 */
class ThroughDoor(val reach: Double) : Mechanic {
    override val type get() = "through_door"

    override fun apply(cast: SkillCast, subject: LivingEntity) {
        val caster = cast.caster
        val level = cast.level
        if (Prohibitions.bars(caster, DOOR)) return
        val foe = cast.target?.position() ?: caster.position().add(caster.lookAngle)
        val landing = List(TRIES) { SafeSpots.near(level, caster.position(), reach, caster.random) }.filterNotNull()
            .filter { it.distanceTo(foe) > reach * 0.4 && roomFor(caster, it) }.maxByOrNull { it.distanceToSqr(foe) } ?: return
        val away = horizontal(caster.position().subtract(foe))
        val near = caster.position().add(away.scale(caster.bbWidth / 2 + AHEAD))
        val out = landing.subtract(away.scale(BEHIND_BACK))
        doorway(scheduling, level, near, away, STANDS, COLOR, DoorKind.FREE, DEPTH, scale = doorFor(caster))
        doorway(scheduling, level, out, away.reverse(), STANDS, COLOR, DoorKind.FREE, DEPTH, scale = doorFor(caster))
        later(scheduling, DoorKind.FREE.opened) {
            if (!able(caster, level)) return@later
            glide(caster, near, INTO) {
                jolt(level, near)
                vault(scheduling, caster, landing)
                jolt(level, out)
                sound(level, landing, SoundEvents.PORTAL_TRAVEL, 0.4f, 1.6f)
            }
            val gone = HashSet<ServerPlayer>()
            lasting(scheduling, STANDS, period = 2) {
                val threshold = AABB.ofSize(near.add(0.0, 1.0, 0.0), WIDE, 2.0, WIDE)
                level.players().filter { !it.isSpectator && it.isAlive && it.boundingBox.intersects(threshold) && gone.add(it) }.forEach { body ->
                    jolt(level, near)
                    body.stopRiding()
                    body.connection.teleport(PositionMoveRotation(landing, away.scale(PUSHED_OUT), 0f, 0f), Relative.ROTATION)
                    body.resetFallDistance()
                    jolt(level, out)
                }
                true
            }
        }
    }

    companion object {
        private val DOOR = AbilityIdentity.of("door_travellers_door")
        private const val TRIES = 12
        private const val STANDS = 60
        private const val DEPTH = 5f
        private const val AHEAD = 0.9
        private const val BEHIND_BACK = 0.8
        private const val INTO = 4
        private const val WIDE = 1.0
        private const val PUSHED_OUT = 0.25

        val CODEC: MapCodec<ThroughDoor> = Codec.DOUBLE.fieldOf("reach").xmap(::ThroughDoor, ThroughDoor::reach)
    }
}

/** Unseen fingers take an arrow out of the air on its way to the caster, and send it back to whoever let it go. */
object CatchArrow : Mechanic {
    override val type get() = "catch_arrow"

    override fun fits(caster: LivingEntity, target: LivingEntity?): Boolean = coming(caster) != null

    override fun apply(cast: SkillCast, subject: LivingEntity) {
        val caster = cast.caster
        val arrow = coming(caster) ?: return
        val archer = arrow.owner as? LivingEntity ?: cast.target ?: return
        hand.hang(scheduling, cast.level, caster, arrow, archer.eyePosition.subtract(arrow.position())) {
            if (caster.isAlive) hand.send(cast.level, caster, arrow, archer.eyePosition.add(0.0, 0.1 * archer.distanceTo(arrow) / 10, 0.0).subtract(arrow.position()))
        }
    }

    private fun coming(caster: LivingEntity): AbstractArrow? =
        caster.level().getEntitiesOfClass(AbstractArrow::class.java, caster.boundingBox.inflate(SEEN)) { arrow ->
            val fast = arrow.deltaMovement
            arrow.owner !== caster && fast.length() > IN_FLIGHT &&
                fast.normalize().dot(caster.boundingBox.center.subtract(arrow.position()).normalize()) > STRAIGHT
        }.minByOrNull { it.distanceToSqr(caster) }

    private const val SEEN = 8.0
    private const val IN_FLIGHT = 0.3
    private const val STRAIGHT = 0.9

    val CODEC: MapCodec<CatchArrow> = MapCodec.unit(CatchArrow)
}
