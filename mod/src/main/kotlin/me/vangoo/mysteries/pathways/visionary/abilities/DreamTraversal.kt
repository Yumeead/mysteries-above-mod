package me.vangoo.mysteries.pathways.visionary.abilities

import kotlin.math.roundToInt
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.RgbColor
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.SessionScope
import me.vangoo.mysteries.ability.context.Fizzle
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.ability.session
import me.vangoo.mysteries.ability.sessionRunning
import me.vangoo.mysteries.ability.stopSession
import me.vangoo.mysteries.effect.ModParticles
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.dreamBubble
import me.vangoo.mysteries.effect.mindSignature
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Bubble
import me.vangoo.mysteries.pathways.visionary.Alterations
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import me.vangoo.mysteries.world.MindWorld
import me.vangoo.mysteries.world.Otherworlds
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.level.TicketType
import net.minecraft.world.level.ChunkPos
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.Vec3
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

/**
 * Visionary, Seq. 5 (Dreamwalker): **Dream Traversal** (Visionary plan, §6.14).
 *
 * The body and the spirit body turn bodiless: the Dreamwalker comes apart into motes and rises into the dream layer of
 * the [MindWorld], right over where they stood. Below lies the grey Sea, above the Sky of Spirituality, and in the fog a
 * bubble glows over everyone who sleeps in the real world. There is no menu: a dream is chosen by flying into it, and
 * inside its film stand the real blocks round the sleeper, carried up and dreamt a little wrong. From the last dream the
 * next may be at most [REACH] blocks away; further out the Sea pulls down. A swing of the hand wakes: inside a dream
 * beside its sleeper, outside it where the journey began.
 *
 * The plugin's menu of sleepers with their play time and kill count, the five-second teleport and the vanilla portal
 * particles are gone (§6.14).
 *
 * ## A dream scene is the Door's carve
 *
 * The blocks round a sleeper are copied into their bubble as the Traveller's Door copies the real world into the white:
 * real geometry, set with every side effect skipped (no water flows, no sand falls: a dream has no gravity), and filled
 * back in when the Dreamwalker flies off or the journey ends. Only for the [SCENES] dreams nearest, within
 * [SCENE_REACH] — what is copied is what is near enough to look into.
 */
class DreamTraversal : ActiveAbility(AbilityIdentity.of("visionary_dream_traversal")) {

    override val displayName: Component = Component.literal("Мандри снами")

    override val spiritualityCost: Int = COST

    override fun periodicCost(sequence: Sequence): Int = UPKEEP_PER_SECOND

    override fun cooldownSeconds(sequence: Sequence): Int = COOLDOWN_SECONDS

    override fun description(sequence: Sequence): Component = Component.literal(
        "Тіло розсипається вогниками, і ви летите шаром снів у Світі Розуму: над кожним сплячим висить його сон.\n" +
            "▪ Влетіть у бульбашку, щоб сховатись у чужому сні\n" +
            "▪ Між снами не далі ${reach(sequence)} бл., далі тягне в Море\n" +
            "▪ Удар рукою: прокинутись біля сплячого або там, звідки пішли\n" +
            "▪ Витрата $UPKEEP_PER_SECOND духовності/с; повторне застосування повертає",
    )

    override fun cast(context: CastContext): AbilityOutcome {
        if (context.sessionRunning) {
            context.stopSession()
            return AbilityOutcome.Done()
        }
        val caster = context.caster
        if (Otherworlds.isAway(caster)) return AbilityOutcome.failed("Звідси сну не досягти")
        val server = context.level.server
        val mind = MindWorld.of(server) ?: return AbilityOutcome.failed("Світ Розуму не відгукується")
        val home = context.level
        val reach = reach(context.sequence)
        if (MindWorld.dreamersNear(home, caster.x, caster.z, reach.toDouble()).isEmpty()) {
            return AbilityOutcome.failed("Поруч ніхто не спить")
        }

        val ticket = context.cast
        val color = context.effects.pathwayColor
        val level = context.sequence.level
        val messaging = context.messaging
        context.session {
            val scenes = LinkedHashMap<UUID, Scene>()
            staged[ownerId] = scenes
            try {
                if (!dissolve(home, color)) return@session
                ticket.complete()
                val walker = owner ?: return@session
                holdDreams(home, walker)
                MindWorld.enter(walker, mind)
                privateSound(walker, walker.eyePosition, ModSounds.DREAM_CHIME, 0.8f, 0.7f)
                if (!journey(home, mind, level, reach.toDouble(), scenes, color)) {
                    messaging.hint(ownerId, Component.literal("Духовності не стало, сон відпускає вас"), Fizzle.EMPTY)
                }
            } finally {
                scenes.values.forEach { it.restore() }
                staged.remove(ownerId)
                dreaming.remove(ownerId)
                owner?.let { if (MindWorld.holds(it)) Otherworlds.leave(it) }
            }
        }
        return AbilityOutcome.Awaiting()
    }

    /** One second of the body coming apart into motes where it stands; `false` — the owner is gone. */
    private suspend fun SessionScope.dissolve(home: ServerLevel, color: RgbColor): Boolean {
        val body = owner ?: return false
        Restraints.hold(body, DISSOLVE_TICKS)
        mindSignature(home, body.eyePosition)
        repeat(DISSOLVE_TICKS / 2) { step ->
            val walker = owner ?: return false
            motes(home, walker.position(), walker.bbHeight * (1f - step * 2f / DISSOLVE_TICKS), color, 3)
            waitTicks(2)
        }
        return owner != null
    }

    /**
     * The journey through the dream layer, until a wake, a recast or an empty tank (`false`). Returns `true` when the
     * Dreamwalker woke on their own.
     */
    private suspend fun SessionScope.journey(
        home: ServerLevel,
        mind: ServerLevel,
        sequence: Int,
        reach: Double,
        scenes: MutableMap<UUID, Scene>,
        color: RgbColor,
    ): Boolean {
        var anchor = owner?.position() ?: return true
        var inside: UUID? = null
        val shown = HashMap<UUID, Vec3>()
        var sinceUpkeep = 0
        var step = 0
        while (true) {
            // Counted in steps, not in ticksAlive: the session starts on whatever tick the cast fell on.
            val refresh = step++ % (SHOW_PERIOD / PERIOD) == 0
            val walker = owner ?: return true
            if (!MindWorld.holds(walker)) return true
            Otherworlds.drift(walker)
            if (refresh) holdDreams(home, walker)

            val dreams = MindWorld.dreamersNear(home, walker.x, walker.z, SIGHT).associateBy { it.uuid }
            if (refresh) show(home, walker, sequence, dreams.values, shown)
            if (step % (FAR_PERIOD / PERIOD) == 1) beckon(home, walker, sequence, anchor, reach)
            stage(home, mind, walker, dreams.values, scenes)

            // Inside a dream whose sleeper woke: the bubble bursts and throws the Dreamwalker into the Sea.
            val holder = inside
            if (holder != null && holder !in dreams) {
                inside = null
                burst(walker, shown[holder] ?: walker.position())
            }
            val entered = dreams.values.firstOrNull { MindWorld.bubbleOf(it).distanceTo(walker.position()) < MindWorld.BUBBLE_RADIUS - 0.5 }
            if (entered != null && entered.uuid != inside) {
                privateSound(walker, walker.eyePosition, ModSounds.DREAM_CHIME, 1f, 1.2f)
                anchor = MindWorld.bubbleOf(entered)
            }
            inside = entered?.uuid
            if (inside != null) dreaming[walker.uuid] = inside else dreaming.remove(walker.uuid)
            if (beyondReach(anchor, walker.position(), reach)) {
                walker.deltaMovement = walker.deltaMovement.add(0.0, -PULL, 0.0)
                walker.hurtMarked = true
            }

            if (walker.swinging) {
                wake(walker, home, entered, color)
                return true
            }

            sinceUpkeep += PERIOD
            if (sinceUpkeep >= TICKS_PER_SECOND) {
                sinceUpkeep -= TICKS_PER_SECOND
                if (!payUpkeep()) return false
            }
            waitTicks(PERIOD)
        }
    }

    /**
     * The real world under the Dreamwalker stays loaded and keeps living, as if they still stood there: with its only
     * player gone into the Mind World it would unload, and its sleepers with it — a dream in an unloaded place does not
     * exist. The ticket follows the Dreamwalker over the dream layer, so flying on loads (and generates) the land ahead
     * as a body flying over it would, and the villages that come in show their dreams; within the simulation distance
     * the villagers even walk to bed when night falls. As far as the server's view distance — what a body standing here
     * would load, no more. A pearl's ticket, which expires on its own, renewed while the journey lasts.
     */
    private fun holdDreams(home: ServerLevel, walker: ServerPlayer) {
        val radius = home.server.playerList.viewDistance.coerceIn(MIN_DREAM_CHUNKS, MAX_DREAM_CHUNKS)
        home.chunkSource.addTicketWithRadius(TicketType.ENDER_PEARL, ChunkPos.containing(walker.blockPosition()), radius)
    }
    /** The bubbles in sight, for the Dreamwalker alone; a dream that ended since the last time bursts. */
    private fun show(home: ServerLevel, walker: ServerPlayer, sequence: Int, dreams: Collection<LivingEntity>, shown: MutableMap<UUID, Vec3>) {
        val gone = shown.keys - dreams.map { it.uuid }.toSet()
        for (id in gone) {
            val at = shown.remove(id)!!
            // Only out of sight: it fades, or turns into a light on the horizon; only a dream that ended bursts.
            val still = (home.getEntityInAnyDimension(id) as? LivingEntity)?.let(MindWorld::dreams) == true
            if (!still) dreamBubble(walker, at, MindWorld.BUBBLE_RADIUS, POP_TICKS, Bubble.POP)
        }
        for (dreamer in dreams) {
            val at = MindWorld.bubbleOf(dreamer)
            shown[dreamer.uuid] = at
            // A Beyonder stronger by two Sequences and more dreams darker: the Dreamwalker senses the level on the way in.
            dreamBubble(walker, at, MindWorld.BUBBLE_RADIUS, BUBBLE_TICKS, if (stronger(dreamer, sequence)) Bubble.DARK else 0)
        }
    }

    /**
     * Dreams out of sight but within reach of the last one: a light on the horizon in each one's direction, so the
     * Dreamwalker knows where the next step of the chain lies. Only loaded places dream, so a far villager whom no one
     * stands near is not among them.
     */
    private fun beckon(home: ServerLevel, walker: ServerPlayer, sequence: Int, anchor: Vec3, reach: Double) {
        MindWorld.dreamersNear(home, anchor.x, anchor.z, reach)
            .filter { MindWorld.flat(it.x, it.z, walker.x, walker.z) > SIGHT }
            .take(FAR_DREAMS)
            .forEach { dreamer ->
                val dark = if (stronger(dreamer, sequence)) Bubble.DARK else 0
                dreamBubble(walker, MindWorld.bubbleOf(dreamer), MindWorld.BUBBLE_RADIUS, FAR_TICKS, Bubble.FAR or dark)
            }
    }

    private fun stronger(dreamer: LivingEntity, sequence: Int): Boolean =
        AbilityServices.beyonders.of(dreamer.uuid)?.let { sequence - it.sequence.level >= DARK_GAP } == true

    /** Real blocks for the nearest few dreams; the rest are filled back in. */
    private fun stage(home: ServerLevel, mind: ServerLevel, walker: ServerPlayer, dreams: Collection<LivingEntity>, scenes: MutableMap<UUID, Scene>) {
        val wanted = dreams.filter { MindWorld.bubbleOf(it).distanceTo(walker.position()) <= SCENE_REACH }.take(SCENES).associateBy { it.uuid }
        scenes.entries.removeIf { (id, scene) -> (id !in wanted).also { if (it) scene.restore() } }
        for ((id, dreamer) in wanted) if (id !in scenes) scenes[id] = Scene.carve(home, mind, dreamer)
    }

    private fun burst(walker: ServerPlayer, at: Vec3) {
        val level = walker.level()
        level.playSound(null, at.x, at.y, at.z, SoundEvents.GLASS_BREAK, SoundSource.PLAYERS, 1f, 0.6f)
        walker.teleportTo(walker.x, MindWorld.DREAM_FLOOR - BURST_DROP, walker.z)
        AbilityServices.beyonders.of(walker.uuid)?.increaseSanityLoss(BURST_SANITY)
        AbilityServices.statePump.markDirty(walker.uuid)
    }

    /** Back to the real world: beside the sleeper whose dream holds the Dreamwalker, or home where the journey began. */
    private fun wake(walker: ServerPlayer, home: ServerLevel, dreamer: LivingEntity?, color: RgbColor) {
        val landing = dreamer?.let { beside(home, it) }
        if (landing != null) Otherworlds.leave(walker, home, landing) else Otherworlds.leave(walker)
        val level = walker.level() as ServerLevel
        motes(level, walker.position(), walker.bbHeight, color, 24)
        privateSound(walker, walker.eyePosition, ModSounds.DREAM_CHIME, 0.8f, 0.6f)
    }

    /** A free spot next to [dreamer]'s bed: two free cells over a floor; the sleeper's own spot if there is none. */
    private fun beside(level: ServerLevel, dreamer: LivingEntity): Vec3 {
        val base = dreamer.blockPosition()
        for ((dx, dz) in AROUND) {
            for (dy in 0 downTo -1) {
                val feet = base.offset(dx, dy, dz)
                if (free(level, feet) && free(level, feet.above()) && !free(level, feet.below())) {
                    return Vec3(feet.x + 0.5, feet.y.toDouble(), feet.z + 0.5)
                }
            }
        }
        return dreamer.position()
    }

    private fun free(level: ServerLevel, at: BlockPos): Boolean = level.getBlockState(at).let { it.isAir || it.`is`(Blocks.LIGHT) }

    /** Motes coming off a body of [height] at [at], each swimming its own way: what onlookers see of a mind leaving. */
    private fun motes(level: ServerLevel, at: Vec3, height: Float, color: RgbColor, count: Int) {
        repeat(count) {
            val a = Math.random() * Math.PI * 2
            level.sendParticles(
                ModParticles.thought(color),
                at.x + cos(a) * 0.3, at.y + Math.random() * height, at.z + sin(a) * 0.3,
                0, cos(a) * 0.05, 0.03, sin(a) * 0.05, 1.0,
            )
        }
    }

    /**
     * A sleeper's dream: the sphere of real blocks round them, carried into their bubble and dreamt a little wrong —
     * some blocks hang loose in the air, some are swapped for the dream's own pale palette. [restore] fills it back in.
     */
    private class Scene(private val mind: ServerLevel, private val saved: MutableMap<BlockPos, BlockState>) {

        fun restore() = saved.forEach { (spot, state) -> mind.setBlock(spot, state, FLAGS) }

        /**
         * The dream answers what was changed in it (§6.15): flowers come up for an affection, the blocks crack and darken
         * for a dread, cobwebs hang for a habit. Filled back in with the rest of the scene.
         */
        fun answer(kind: Alterations.Kind) {
            for (spot in saved.keys.toList()) {
                val roll = Math.floorMod(spot.hashCode() * HASH + kind.ordinal, 100)
                val placed = mind.getBlockState(spot)
                if (placed.isAir || roll >= ANSWERED) continue
                when (kind) {
                    Alterations.Kind.DREAD -> mind.setBlock(spot, GLOOM[roll % GLOOM.size], FLAGS)
                    else -> {
                        val above = spot.above()
                        if (!mind.getBlockState(above).isAir || !placed.isCollisionShapeFullBlock(mind, spot)) continue
                        saved.putIfAbsent(above, mind.getBlockState(above))
                        val growth = if (kind == Alterations.Kind.AFFECTION) BLOOM[roll % BLOOM.size] else Blocks.COBWEB.defaultBlockState()
                        mind.setBlock(above, growth, FLAGS)
                    }
                }
            }
        }

        companion object {
            fun carve(home: ServerLevel, mind: ServerLevel, dreamer: LivingEntity): Scene {
                val source = dreamer.blockPosition()
                val centre = BlockPos.containing(MindWorld.bubbleOf(dreamer))
                val saved = HashMap<BlockPos, BlockState>()
                val r = SCENE_RADIUS
                for (dx in -r..r) for (dy in -r..r) for (dz in -r..r) {
                    if (dx * dx + dy * dy + dz * dz > r * r) continue
                    var state = home.getBlockState(source.offset(dx, dy, dz))
                    // A chest without its own entity is a block that breaks everything walking over it; bedrock is no one's dream.
                    if (state.isAir || state.hasBlockEntity() || state.getDestroySpeed(home, source) < 0f) continue
                    val roll = Math.floorMod(source.offset(dx, dy, dz).hashCode() * HASH, 100)
                    var lift = 0
                    if (roll < SWAPPED) state = PALETTE[roll % PALETTE.size]
                    else if (roll < SWAPPED + LOOSE && dy * dy + dx * dx + dz * dz < (r - 1) * (r - 1)) lift = 1 + roll % 2
                    val spot = centre.offset(dx, dy + lift, dz)
                    val was = mind.getBlockState(spot)
                    if (was == state) continue
                    saved.putIfAbsent(spot, was)
                    mind.setBlock(spot, state, FLAGS)
                }
                return Scene(mind, saved)
            }
        }
    }

    private fun reach(sequence: Sequence): Int =
        if (sequence.level >= LEARNT) (REACH * share(sequence, LEARNT)).roundToInt() else REACH * (1 shl (5 - sequence.level))

    companion object {
        /** Each Dreamwalker's way in: whose dream holds them now. */
        private val dreaming = HashMap<UUID, UUID>()
        private val staged = HashMap<UUID, Map<UUID, Scene>>()

        /** The sleeper whose dream [walker] is inside right now, if any and if it still dreams. */
        fun dreamerOf(walker: ServerPlayer): LivingEntity? {
            val id = dreaming[walker.uuid] ?: return null
            return (walker.level().server.overworld().getEntityInAnyDimension(id) as? LivingEntity)?.takeIf(MindWorld::dreams)
        }

        /** [dreamer]'s dream scene round [walker] answers a change of [kind], if its blocks are carried up. */
        fun answer(walker: ServerPlayer, dreamer: LivingEntity, kind: Alterations.Kind) {
            staged[walker.uuid]?.get(dreamer.uuid)?.answer(kind)
        }

        /** From the last dream the Dreamwalker was in (or where they set off), the next one is at most [reach] away. */
        fun beyondReach(anchor: Vec3, at: Vec3, reach: Double): Boolean = MindWorld.flat(anchor.x, anchor.z, at.x, at.z) > reach

        private const val LEARNT = 5
        private const val REACH = 500
        private const val COST = 40
        private const val UPKEEP_PER_SECOND = 6
        private const val COOLDOWN_SECONDS = 30
        private const val DISSOLVE_TICKS = 20
        private const val PERIOD = 2
        private const val SHOW_PERIOD = 10
        private const val FAR_PERIOD = 40
        private const val FAR_TICKS = 50
        private const val FAR_DREAMS = 12
        private const val BUBBLE_TICKS = 30
        private const val POP_TICKS = 12

        /** How far round the Dreamwalker dreams are shown: as far as the grey fog lets one see. */
        private const val SIGHT = 96.0
        private const val SCENE_REACH = 64.0
        /** At least as far as the bubbles are seen ([SIGHT]); at most as far as a large server lets a player see. */
        private const val MIN_DREAM_CHUNKS = 7
        private const val MAX_DREAM_CHUNKS = 16
        private const val SCENES = 4
        private const val SCENE_RADIUS = 6
        private const val DARK_GAP = 2
        private const val PULL = 0.25
        private const val BURST_DROP = 20.0
        private const val BURST_SANITY = 3

        private const val HASH = 0x2C9277B5
        private const val SWAPPED = 7
        private const val LOOSE = 9
        private const val ANSWERED = 22
        private val BLOOM by lazy { listOf(Blocks.POPPY, Blocks.CORNFLOWER, Blocks.OXEYE_DAISY, Blocks.ALLIUM).map { it.defaultBlockState() } }
        private val GLOOM by lazy { listOf(Blocks.BLACKSTONE, Blocks.DEEPSLATE, Blocks.TINTED_GLASS).map { it.defaultBlockState() } }
        private val PALETTE by lazy { listOf(Blocks.CALCITE, Blocks.AMETHYST_BLOCK, Blocks.SMOOTH_QUARTZ, Blocks.PACKED_ICE).map { it.defaultBlockState() } }

        private val AROUND = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1, 1 to 1, -1 to -1, 1 to -1, -1 to 1)
        private const val FLAGS = Block.UPDATE_CLIENTS or Block.UPDATE_SKIP_ALL_SIDEEFFECTS
    }
}
