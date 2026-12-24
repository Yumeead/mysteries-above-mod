package me.vangoo.mysteries.pathways.door.abilities

import me.vangoo.mysteries.effect.sound
import me.vangoo.mysteries.effect.later
import me.vangoo.domain.services.SequenceScaler
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.domain.valueobjects.SequenceBasedSuccessChance
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.session
import me.vangoo.mysteries.ability.sustain
import me.vangoo.mysteries.net.payload.DoorEnd
import me.vangoo.mysteries.net.payload.DoorKind
import me.vangoo.mysteries.net.payload.EdictKind
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Peephole
import me.vangoo.mysteries.pathways.justiciar.Prohibitions
import me.vangoo.mysteries.pathways.justiciar.abilities.AreaOfJurisdiction
import me.vangoo.mysteries.pathways.justiciar.edict
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.LockCode
import net.minecraft.world.entity.PositionMoveRotation
import net.minecraft.world.entity.Relative
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.ChestBlock
import net.minecraft.world.level.block.DoorBlock
import net.minecraft.world.level.block.TrapDoorBlock
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity
import net.minecraft.world.level.block.state.properties.ChestType
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.UUID

/**
 * Door, Seq. 9 (Apprentice): **Door Opening**.
 *
 * The pathway's first and cheapest power, and already it does what the Door is: it shortens
 * distance. The Apprentice steps up to a wall, and for a moment the wall is not there — exactly
 * for its own thickness.
 *
 * ## The passage is not for oneself but **for the party**
 *
 * From Seq. 7 the passage stays open for five seconds, and anyone who comes up walks through it.
 * That is the same threshold as in the plugin, and it is worth it: a power that saves only
 * yourself and a power that takes a party through a wall are different powers, not one stronger
 * one.
 *
 * Each person goes through **once**: without that, a player who stayed standing by the entrance
 * would be shuttled back and forth every tick.
 *
 * ## The door opens before anyone goes through
 *
 * The first revisions moved the Apprentice in the very tick of the cast, so they never saw their
 * own door. Now a crack runs round the arch, the wall's own face swings open on its jambs, and only
 * then — [DoorKind.WALL]'s `opened`, under half a second — does the passage take whoever stands at
 * it (the user's call, 14.11.2026). `Blink` stays instant: it is a dodge, this is a door.
 *
 * ## Whatever is shut
 *
 * A wall is only the largest of the things that open. What the cast opens is what the Apprentice is up against:
 *
 * | up against | what opens |
 * |---|---|
 * | bonds on their own body ([Restraints]) | the bonds: half of what is left of them is gone, once for one hold |
 * | a cobweb, powder snow | that, and they are out of it at once |
 * | an iron door or trapdoor, a locked chest | the lock ([unlock]) |
 * | a wall, crouching, from Seq. 7 | a peephole in it ([Peepholes]) |
 * | a wall | a passage through it |
 *
 * Only the passage carries a body, so only the passage breaks a Prohibition of teleportation.
 */
class DoorOpening : ActiveAbility(AbilityIdentity.of("door_opening")) {

    override val displayName: Component = Component.literal("Відкриття дверей")

    override val spiritualityCost: Int = 50

    override fun cooldownSeconds(sequence: Sequence): Int = COOLDOWN_SECONDS

    /** The novel's Apprentices are rarely trapped: this is the power that lets them out. */
    override val castsWhileRestrained: Boolean get() = true

    override fun description(sequence: Sequence): Component = Component.literal(
        "Примарні двері в тому, що вас не пускає.\n" +
            "▪ Стіна до ${thickness(sequence)} бл. завтовшки: прохід наскрізь\n" +
            "▪ Залізні двері, люк чи замкнена скриня: замок відчиняється\n" +
            "▪ Пута на вас: спадуть удвічі швидше, якщо скував не набагато сильніший\n" +
            "▪ Павутина й сипкий сніг відпускають одразу\n" +
            (
                if (sequence.level <= PEEPHOLE_FROM_SEQUENCE) {
                    "▪ Присівши біля стіни: вічко в кімнату за нею, до ${Peepholes.HOLD_TICKS / TICKS_PER_SECOND} с\n"
                } else {
                    "▪ З Посл. $PEEPHOLE_FROM_SEQUENCE відкриває ще й вічко в стіні\n"
                }
                ) +
            (
                if (sequence.level <= SHARED_FROM_SEQUENCE) {
                    "▪ Прохід лишається на ${PORTAL_TICKS / TICKS_PER_SECOND} с, крізь нього " +
                        "пройде будь-хто поблизу\n"
                } else {
                    "▪ З Посл. $SHARED_FROM_SEQUENCE прохід лишається відкритим для інших\n"
                }
                ) +
            "▪ Відкат ${COOLDOWN_SECONDS} с",
    )

    override fun cast(context: CastContext): AbilityOutcome {
        if (Restraints.isRestrained(context.caster)) return unbind(context)
        workFree(context)?.let { return it }
        val touched = context.caster.pick(ACTIVATION_RANGE, 1.0f, false) as? BlockHitResult
        if (touched != null && touched.type == HitResult.Type.BLOCK) unlock(context, touched)?.let { return it }
        val hit = touched?.takeIf { it.type == HitResult.Type.BLOCK && context.level.getBlockState(it.blockPos).isSolid }
            ?: return AbilityOutcome.failed("Підійдіть упритул до суцільної стіни")
        if (context.caster.isShiftKeyDown && context.sequence.level <= PEEPHOLE_FROM_SEQUENCE) return peep(context, hit)
        return passage(context, hit)
    }

    private fun passage(context: CastContext, hit: BlockHitResult): AbilityOutcome {
        // The passage runs square through the face that was touched, not along the gaze: a door
        // stands square in its wall, and its leaves are that wall's own face.
        val outward = hit.direction
        if (outward.axis.isVertical) return AbilityOutcome.failed("Двері відчиняються лише в стіні")
        val through = Vec3(-outward.stepX.toDouble(), 0.0, -outward.stepZ.toDouble())
        // A door stands on the floor the Apprentice stands on, not at the height their eyes met the
        // wall: a glance straight ahead strikes the block above the floor.
        val feet = context.caster.blockPosition().y
        val wall = hit.blockPos.let { if (it.y == feet + 1 && context.level.getBlockState(it.below()).isSolid) it.below() else it }

        val maxThickness = thickness(context.sequence)
        val exit = exitBehind(context.level, wall, outward.opposite, maxThickness)
            ?: run {
                context.level.playSound(
                    null, context.origin.x, context.origin.y, context.origin.z,
                    SoundEvents.CHEST_LOCKED, SoundSource.PLAYERS, 1.0f, 0.5f,
                )
                return AbilityOutcome.failed(
                    "Ця стіна товща за $maxThickness бл. або за нею немає місця",
                )
            }
        if (Prohibitions.bars(context.caster, identity)) return AbilityOutcome.failed(FORBIDDEN)

        // Both doors stand at the same height, so the two halves of the passage are level with each
        // other: one on the face in front, one on the far face behind the exit, opening the other way.
        val shared = context.sequence.level <= SHARED_FROM_SEQUENCE
        val hold = if (shared) PORTAL_TICKS else DOOR_FLASH_TICKS
        val depth = corridor(context.sequence)
        val color = context.effects.pathwayColor
        val entrance = Vec3.atBottomCenterOf(wall).subtract(through.scale(0.5))
        val far = Vec3.atBottomCenterOf(exit).subtract(through.scale(0.5))
        // From the Astrologer on, their doors look out into the dark between places.
        val end = if (context.sequence.level <= STARS_FROM_SEQUENCE) DoorEnd.STARS else DoorEnd.GLOW
        doorway(context.scheduling, context.level, entrance, through, hold, color, DoorKind.WALL, depth, end = end)
        doorway(context.scheduling, context.level, far, through.reverse(), hold, color, DoorKind.WALL, depth, end = end)

        // What waits out there is felt before anyone goes through. Such a door does not carry its owner off: they walk in.
        val threatened = Threat.beyond(context.caster, context.level, exit) != Threat.NONE
        if (threatened) {
            wary(context.caster, entrance)
            wary(context.caster, far)
        }

        // Who has already gone through. State of one cast, not a field of the ability: the ability
        // instance is shared by every Apprentice on the server.
        val passed = HashSet<UUID>()
        context.session {
            // The leaves open first: a door is walked through, it is not a button.
            waitTicks(DoorKind.WALL.opened)
            sustain(periodTicks = WATCH_PERIOD_TICKS, durationTicks = hold) { opener ->
                val level = opener.level() as? ServerLevel ?: return@sustain
                val reach = AABB.ofSize(entrance, ENTRY_RADIUS * 2, ENTRY_RADIUS * 2, ENTRY_RADIUS * 2)
                // Up to Seq. 7 the door is the Apprentice's alone; from it, anyone who comes up walks through.
                val walkers = if (shared) level.getEntitiesOfClass(ServerPlayer::class.java, reach) else listOf(opener)
                walkers.forEach { walker ->
                    if (threatened && walker === opener && !walker.lastClientInput.forward()) return@forEach
                    if (walker.boundingBox.intersects(reach) && passed.add(walker.uuid) && step(walker, exit)) {
                        jolt(level, entrance)
                        jolt(level, far)
                    }
                }
            }
        }

        return AbilityOutcome.Done()
    }

    // ── What holds the Apprentice themselves ───────────────────────────────────

    /** Little doors open in the bonds, and what is left of them is halved. */
    private fun unbind(context: CastContext): AbilityOutcome {
        val caster = context.caster
        val binder = Restraints.binderOf(caster)
            ?: return AbilityOutcome.failed("Вас тримають не пута, відчиняти нічого")
        val stronger = context.sequence.level - (context.beyonders.of(binder)?.sequenceLevel ?: context.sequence.level)
        if (stronger >= UNYIELDING_GAP) return AbilityOutcome.failed("Ці пута міцніші за вашу силу")
        val left = Restraints.loosen(caster)
            ?: return AbilityOutcome.failed("Ці пута вже відчинено, далі вони тримають самі")

        val level = context.level
        val color = context.effects.pathwayColor
        edict(level, caster, EdictKind.LOOSEN, color, left)
        // One on each band of the body the bonds go round: ankles, belt, chest.
        val into = Vec3.directionFromRotation(0f, caster.yBodyRot).reverse()
        for ((i, height) in BONDS_AT.withIndex()) {
            val at = caster.position().add(0.0, caster.bbHeight * height, 0.0).subtract(into.scale(caster.bbWidth / 2 + 0.12))
            later(context.scheduling, i * 2) {
                latch(level, at, into, color)
                sound(level, at.subtract(0.0, 1.0, 0.0), SoundEvents.CHAIN_BREAK, 0.7f, 1.3f + 0.15f * i)
            }
        }
        sound(level, caster.position(), SoundEvents.AMETHYST_BLOCK_CHIME, 0.7f, 1.5f)
        return AbilityOutcome.Done()
    }

    /** Out of a cobweb or out of powder snow; `null` — the caster is stuck in neither. */
    private fun workFree(context: CastContext): AbilityOutcome? {
        val caster = context.caster
        val level = context.level
        val touching = BlockPos.betweenClosed(caster.boundingBox).map { it.immutable() }
        val color = context.effects.pathwayColor

        val webs = touching.filter { level.getBlockState(it).`is`(Blocks.COBWEB) && level.mayInteract(caster, it) }
        if (webs.isNotEmpty()) {
            val into = horizontal(caster.lookAngle)
            latch(level, caster.position().add(0.0, 1.0, 0.0).add(into.scale(0.7)), into, color)
            webs.forEach { level.destroyBlock(it, true, caster) }
            sound(level, caster.position(), SoundEvents.AMETHYST_BLOCK_CHIME, 0.6f, 1.5f)
            return AbilityOutcome.Done()
        }

        if (touching.none { level.getBlockState(it).`is`(Blocks.POWDER_SNOW) }) return null
        // The nearest firm ground: up through the snow is no use, one only sinks again.
        val firm = BlockPos.findClosestMatch(caster.blockPosition(), SNOW_REACH, SNOW_REACH) { spot ->
            fits(level, spot) && level.getBlockState(spot.below()).isFaceSturdy(level, spot.below(), Direction.UP)
        }.orElse(null) ?: return AbilityOutcome.failed("Поруч немає твердого місця, куди вийти зі снігу")
        if (Prohibitions.bars(caster, identity)) return AbilityOutcome.failed(FORBIDDEN)
        val at = Vec3.atBottomCenterOf(firm)
        val way = horizontal(at.subtract(caster.position()))
        caster.connection.teleport(PositionMoveRotation(at, Vec3.ZERO, 0f, 0f), Relative.ROTATION)
        doorway(context.scheduling, level, at.subtract(way.scale(0.6)), way.reverse(), 6, color, DoorKind.BLINK)
        sound(level, at, SoundEvents.AMETHYST_BLOCK_CHIME, 0.7f, 1.5f)
        return AbilityOutcome.Done()
    }

    // ── Locks ──────────────────────────────────────────────────────────────────

    /**
     * An iron door or trapdoor opens and shuts itself again after [LOCK_OPEN_TICKS]; a locked chest shows what is in it and stays
     * locked for everyone else. `null` — [hit] is nothing that is shut with a lock.
     *
     * On a Sheriff's ground a lock is held by more than its iron: it answers by the difference of Sequences.
     */
    private fun unlock(context: CastContext, hit: BlockHitResult): AbilityOutcome? {
        val level = context.level
        val caster = context.caster
        val pos = hit.blockPos
        val state = level.getBlockState(pos)
        val block = state.block
        val door = block is DoorBlock && !block.type().canOpenByHand() && !state.getValue(DoorBlock.OPEN)
        val hatch = state.`is`(Blocks.IRON_TRAPDOOR) && !state.getValue(TrapDoorBlock.OPEN)
        val locked = chests(level, pos).filter { it.isLocked && !it.canOpen(caster) }
        if (!door && !hatch && locked.isEmpty()) return null

        val color = context.effects.pathwayColor
        val face = hit.direction.unitVec3
        latch(level, hit.location, face.reverse(), color)

        val sheriff = AreaOfJurisdiction.sheriffOver(level, hit.location)?.takeIf { it != caster.uuid }?.let(context.beyonders::of)
        if (sheriff != null && !SequenceBasedSuccessChance(context.sequence.level, sheriff.sequenceLevel).rollSuccess()) {
            // It was tried, and the law held: paid for like any resisted power.
            sound(level, hit.location, SoundEvents.CHEST_LOCKED, 1f, 0.5f)
            return AbilityOutcome.Done()
        }

        // The little door stands open in the lock first, and only then does the lock give.
        later(context.scheduling, LOCK_GIVES) {
            sound(level, hit.location.subtract(0.0, 1.0, 0.0), SoundEvents.IRON_TRAPDOOR_OPEN, 0.5f, 1.8f)
            if (locked.isNotEmpty()) open(caster, level, pos, locked) else swing(level, pos, open = true)
        }
        if (locked.isEmpty()) {
            context.scheduling.after(LOCK_GIVES + LOCK_OPEN_TICKS) { swing(level, pos, open = false) }
        }
        return AbilityOutcome.Done()
    }

    /** Turns the iron door or trapdoor at [pos], unless somebody already has, or redstone holds it. */
    private fun swing(level: ServerLevel, pos: BlockPos, open: Boolean) {
        val state = level.getBlockState(pos)
        val block = state.block
        when {
            block is DoorBlock -> if (open || !state.getValue(DoorBlock.POWERED)) block.setOpen(null, level, state, pos, open)
            state.`is`(Blocks.IRON_TRAPDOOR) -> {
                if (state.getValue(TrapDoorBlock.OPEN) == open || (!open && state.getValue(TrapDoorBlock.POWERED))) return
                level.setBlock(pos, state.setValue(TrapDoorBlock.OPEN, open), Block.UPDATE_ALL)
                level.playSound(null, pos, if (open) SoundEvents.IRON_TRAPDOOR_OPEN else SoundEvents.IRON_TRAPDOOR_CLOSE, SoundSource.BLOCKS, 1f, 1f)
            }
        }
    }

    /** The container at [pos], and the other half if it is a double chest: each half has a lock of its own. */
    private fun chests(level: ServerLevel, pos: BlockPos): List<BaseContainerBlockEntity> {
        val state = level.getBlockState(pos)
        val other = if (state.block is ChestBlock && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) ChestBlock.getConnectedBlockPos(pos, state) else null
        return listOfNotNull(pos, other).mapNotNull { level.getBlockEntity(it) as? BaseContainerBlockEntity }
    }

    /** Shows [caster] what is inside: the locks give way for as long as the menu takes to be made, and not a moment longer. */
    private fun open(caster: ServerPlayer, level: ServerLevel, pos: BlockPos, locked: List<BaseContainerBlockEntity>) {
        if (caster.isRemoved || caster.level() !== level) return
        val keys = locked.map { it.lockKey }
        locked.forEach { it.lockKey = LockCode.NO_LOCK }
        try {
            level.getBlockState(pos).getMenuProvider(level, pos)?.let(caster::openMenu)
        } finally {
            locked.forEachIndexed { i, chest -> chest.lockKey = keys[i] }
        }
    }

    // ── The peephole ───────────────────────────────────────────────────────────

    private fun peep(context: CastContext, hit: BlockHitResult): AbilityOutcome {
        if (hit.direction.axis.isVertical) return AbilityOutcome.failed("Вічко відчиняється лише в стіні")
        val spot = Peepholes.spot(context.caster, hit.location, hit.direction, PEEPHOLE_THICKNESS)
            ?: return AbilityOutcome.failed("За цією стіною немає порожнього місця, ближчого за $PEEPHOLE_THICKNESS бл.")
        val level = context.level
        val color = context.effects.pathwayColor
        val scheduling = context.scheduling
        context.session { with(Peepholes) { look(level, spot, color, scheduling) } }
        return AbilityOutcome.Done()
    }

    // ── The passage ────────────────────────────────────────────────────────────

    /**
     * The first place beyond the wall, straight through it along [through], where the player fits:
     * air is needed under the feet and under the head. No footing is required — the Apprentice
     * comes out where the passage comes out, not where it is convenient.
     */
    private fun exitBehind(
        level: ServerLevel,
        wall: BlockPos,
        through: Direction,
        maxThickness: Int,
    ): BlockPos? = (1..maxThickness)
        .map { wall.relative(through, it) }
        .firstOrNull { fits(level, it) }

    private fun fits(level: ServerLevel, at: BlockPos): Boolean = open(level, at) && open(level, at.above())

    /** Air, or the door's own light: the far door kindles one right in the exit. */
    private fun open(level: ServerLevel, at: BlockPos): Boolean =
        level.getBlockState(at).let { it.isAir || it.`is`(Blocks.LIGHT) }

    /** Carries [walker] to the far side; `false` — they stayed where they were. */
    private fun step(walker: ServerPlayer, exit: BlockPos): Boolean {
        val level = walker.level() as? ServerLevel ?: return false
        // Someone may have walled the far side up while the leaves were opening.
        if (!fits(level, exit)) return false
        val at = Vec3.atBottomCenterOf(exit)
        level.playSound(null, at.x, at.y, at.z, SoundEvents.IRON_DOOR_OPEN, SoundSource.PLAYERS, 1.0f, 1.5f)
        walker.teleportTo(at.x, at.y, at.z)
        return true
    }

    /** How far the corridor behind the leaves seems to run: deeper than the wall, and deeper the higher the Sequence. */
    private fun corridor(sequence: Sequence): Float = 1.5f + (9 - sequence.level) * 1.125f

    /** The pathway's specialty, hence `STRONG`: this is what the Door is kept for. */
    private fun thickness(sequence: Sequence): Int =
        scale(BASE_THICKNESS, sequence, SequenceScaler.ScalingStrategy.STRONG)

    private companion object {
        const val BASE_THICKNESS = 10
        const val ACTIVATION_RANGE = 2.5
        const val COOLDOWN_SECONDS = 15
        const val SHARED_FROM_SEQUENCE = 7
        const val PEEPHOLE_FROM_SEQUENCE = 7
        const val STARS_FROM_SEQUENCE = 7
        /** Through a thicker wall than this the hole would show nothing but the wall. */
        const val PEEPHOLE_THICKNESS = 4
        /** Bonds of someone this many Sequences stronger do not give. */
        const val UNYIELDING_GAP = 2
        /** Where on the body the bonds are opened, as shares of its height. */
        val BONDS_AT = listOf(0.14, 0.52, 0.74)
        /** How far off firm ground may be for someone sunk in powder snow. */
        const val SNOW_REACH = 5
        const val LOCK_GIVES = Peephole.CUT_TICKS + Peephole.SWING_TICKS + 2
        const val LOCK_OPEN_TICKS = 5 * TICKS_PER_SECOND
        const val FORBIDDEN = "Тут це заборонено"
        const val PORTAL_TICKS = 5 * TICKS_PER_SECOND
        /** How long the door stands open when it is the Apprentice's alone. */
        const val DOOR_FLASH_TICKS = 2 * TICKS_PER_SECOND
        const val WATCH_PERIOD_TICKS = 5
        const val ENTRY_RADIUS = 3.0
    }
}
