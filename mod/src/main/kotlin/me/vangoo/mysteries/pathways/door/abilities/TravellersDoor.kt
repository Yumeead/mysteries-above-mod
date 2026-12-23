package me.vangoo.mysteries.pathways.door.abilities

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.RgbColor
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.SessionScope
import me.vangoo.mysteries.ability.context.Fizzle
import me.vangoo.mysteries.ability.context.Messaging
import me.vangoo.mysteries.ability.context.Scheduling
import me.vangoo.mysteries.ability.runtime.LiveTargeting
import me.vangoo.mysteries.ability.session
import me.vangoo.mysteries.ability.sessionRunning
import me.vangoo.mysteries.ability.stopSession
import me.vangoo.mysteries.net.payload.DoorEnd
import me.vangoo.mysteries.net.payload.DoorKind
import me.vangoo.mysteries.net.payload.SpiritMarkPayload
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import me.vangoo.mysteries.schedule.TaskHandle
import me.vangoo.mysteries.world.Otherworlds
import me.vangoo.mysteries.world.SpiritBearings
import me.vangoo.mysteries.world.SpiritWorld
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceKey
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.UUID
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Door, Seq. 5 (Traveller): **The Traveller's Door**.
 *
 * The pathway's main power, and it holds two different verbs separated by sneaking:
 *
 * | how | what | price |
 * |---|---|---|
 * | an ordinary cast | a door into the **Spirit World**: a sea of colour with no ground and no distance | the cast + upkeep |
 * | sneaking, with a lodestone compass | a door **into a point**: an instant passage to the lodestone | the cast |
 *
 * ## A door is a door, not a button
 *
 * The cast moves nothing. It **places a door** — it stands for
 * [DOOR_TICKS] / [TICKS_PER_SECOND] s, and while it stands nothing has happened:
 * [AbilityOutcome.Awaiting] keeps the ticket unsettled, so a Traveller who changed their mind has
 * paid neither spirituality nor a cooldown. The journey begins the moment they **step through** —
 * and that is exactly when the ticket is settled.
 *
 * The first revision switched on spectator mode right in `cast`, and the door was decoration
 * around a teleport. Now it is the passage itself.
 *
 * ## The party is gathered by gaze rather than by a menu
 *
 * While the door stands, looking at a player gives a prompt, and sneaking takes them along
 * ([MARK_RANGE] blocks to look, [FELLOW_RADIUS] blocks at the moment of entry). Those taken cross
 * over with the Traveller and come back with them — they have no door of their own, they are
 * passengers.
 *
 * ## The spirit world is a place, not a mode
 *
 * Behind the door lies [SpiritWorld]: a sea of living colour laid over the real world's own coordinate
 * grid. The Traveller flies it — no walls, no mountains, no water, and those who live there — and
 * comes out exactly where they stop.
 *
 * The way out is a door too: a punch places it in front of them, and **the real world itself
 * comes up round it** as an island — its blocks, at the same coordinates (see [carve]).
 * The Traveller sees whether they are coming out into a field, into an ocean or into somebody's
 * living room **before** they come out.
 *
 * One stays for as long as one can pay for it: [UPKEEP_PER_SECOND] spirituality per second, always
 * more than a Traveller gets back. The last [EBB_SECONDS] s are announced by the sea itself, whose
 * lights go out from the farthest to the nearest. When the spirituality, the connection or
 * the server itself runs out, `finally` brings everyone back, and that is the same single return
 * path that in the plugin was assembled from four static maps.
 */
class TravellersDoor : ActiveAbility(AbilityIdentity.of("door_travellers_door")) {

    override val displayName: Component = Component.literal("Двері Мандрівника")

    override val spiritualityCost: Int = 300

    override fun periodicCost(sequence: Sequence): Int = UPKEEP_PER_SECOND

    override fun cooldownSeconds(sequence: Sequence): Int = COOLDOWN_SECONDS

    override val icon: ItemStack get() = ItemStack(Items.ENDER_EYE)

    override fun description(sequence: Sequence): Component = Component.literal(
        "Двері, які ведуть або в духовний світ, або в точку.\n" +
            "▪ Каст: двері стоять ${DOOR_TICKS / TICKS_PER_SECOND} с, увійдіть, щоб вирушити\n" +
            "▪ Погляд на гравця + присідання: взяти його з собою\n" +
            "▪ У духовному світі: $UPKEEP_PER_SECOND духовності/с, доки вона є; удар рукою відчиняє двері назад\n" +
            "▪ Море гасне, коли духовності лишилось на ${EBB_SECONDS} с\n" +
            "▪ Не дивіться на тамтешніх мешканців довше кількох секунд\n" +
            "▪ Присівши з компасом лодестона: перехід просто до нього\n" +
            "▪ Відкат $COOLDOWN_SECONDS с",
    )

    override fun cast(context: CastContext): AbilityOutcome {
        // A recast means "close", not "open a second one". There is nothing to pay for giving up
        // one's own journey, so this is Failed rather than Done.
        if (context.sessionRunning) {
            context.stopSession()
            return AbilityOutcome.failed("Ви зачиняєте двері")
        }
        if (SpiritWorld.holds(context.caster)) {
            return AbilityOutcome.failed("Тут двері не відчиняються, ви вже поза світом")
        }
        return if (context.caster.isShiftKeyDown) leap(context) else open(context)
    }

    // ── A door into a point ─────────────────────────────────────────────────────

    private fun leap(context: CastContext): AbilityOutcome {
        val tracker = context.caster.mainHandItem.get(DataComponents.LODESTONE_TRACKER)
            ?: return AbilityOutcome.failed("Присідання відкриває двері до лодестона, візьміть його компас")
        val target = tracker.target().orElse(null)
            ?: return AbilityOutcome.failed("Компас нічого не пам'ятає")
        if (target.dimension() != context.level.dimension()) {
            return AbilityOutcome.failed("Лодестон в іншому вимірі, туди двері не ведуть")
        }

        val to = Vec3(target.pos().x + 0.5, target.pos().y + 1.0, target.pos().z + 0.5)
        val forward = horizontal(context.look)
        doorway(
            context.scheduling, context.level, context.origin.add(forward.scale(STEP_OUT)),
            forward, LEAP_DOOR_TICKS, context.effects.pathwayColor, DoorKind.FREE, CORRIDOR_DEPTH,
        )
        context.caster.teleportTo(to.x, to.y, to.z)
        doorway(
            context.scheduling, context.level, to.add(forward.scale(STEP_OUT)),
            forward, LEAP_DOOR_TICKS, context.effects.pathwayColor, DoorKind.FREE, CORRIDOR_DEPTH,
        )
        context.level.playSound(
            null, to.x, to.y, to.z,
            SoundEvents.PORTAL_TRAVEL, SoundSource.PLAYERS, 1.0f, 1.2f,
        )
        return AbilityOutcome.Done()
    }

    // ── A door into the spirit world ────────────────────────────────────────────

    private fun open(context: CastContext): AbilityOutcome {
        val server = context.level.server
        val spirit = SpiritWorld.of(server)
            ?: return AbilityOutcome.failed("Духовний світ не відгукується")

        val forward = horizontal(context.look)
        val footing = context.origin.add(forward.scale(STEP_OUT))
        val home = context.level.dimension()
        val color = context.effects.pathwayColor
        val scheduling = context.scheduling
        val messaging = context.messaging
        // The only thing an ability is allowed to outlive the `cast` call with. Settled at the
        // moment of entry.
        val ticket = context.cast

        // Its corridor ends in the spirit world's sea of colours: you see where it leads before you go.
        doorway(scheduling, context.level, footing, forward, DOOR_TICKS, color, DoorKind.FREE, CORRIDOR_DEPTH, SPIRIT_GLOW, DoorEnd.SPIRIT)
        context.level.playSound(
            null, footing.x, footing.y, footing.z,
            SoundEvents.PORTAL_TRIGGER, SoundSource.PLAYERS, 0.8f, 1.5f,
        )

        context.session {
            val fellowship = LinkedHashSet<UUID>()
            val party = LinkedHashSet<UUID>()
            try {
                if (!awaitEntry(footing, fellowship, messaging)) {
                    messaging.hint(ownerId, Component.literal("Двері зачинились, ніхто не увійшов"))
                    return@session
                }
                ticket.complete()
                (owner?.level() as? ServerLevel)?.let { jolt(it, footing) }

                party += gather(server, fellowship)
                party.forEach { id ->
                    val traveller = server.playerList.getPlayer(id) ?: return@forEach
                    SpiritWorld.enter(traveller, spirit)
                    messaging.hint(
                        traveller,
                        Component.literal("Удар рукою відчиняє двері назад; коліщатко змінює швидкість"),
                    )
                }
                wander(server, spirit, home, party, scheduling, messaging, color)
            } finally {
                val back = server.getLevel(home) ?: server.overworld()
                party.forEach { id ->
                    val traveller = server.playerList.getPlayer(id) ?: return@forEach
                    if (SpiritWorld.holds(traveller)) SpiritWorld.leave(traveller, back)
                }
            }
        }

        return AbilityOutcome.Awaiting()
    }

    /** While the door stands: gathering the party by gaze and waiting for the Traveller to cross the threshold. */
    private suspend fun SessionScope.awaitEntry(
        footing: Vec3,
        fellowship: MutableSet<UUID>,
        messaging: Messaging,
    ): Boolean {
        val deadline = ticksAlive + DOOR_TICKS
        val threshold = threshold(footing)
        while (ticksAlive < deadline) {
            val walker = owner ?: return false
            if (walker.boundingBox.intersects(threshold)) return true
            mark(walker, fellowship, messaging)
            waitTicks(WATCH_PERIOD_TICKS)
        }
        return false
    }

    /**
     * The gaze asks, the sneak answers.
     *
     * There is deliberately no separate key here: the server sees sneaking itself
     * (`isShiftKeyDown`), so gathering a party costs neither a packet nor a keybind.
     */
    private fun mark(walker: ServerPlayer, fellowship: MutableSet<UUID>, messaging: Messaging) {
        val seen = LiveTargeting(walker).playerLookingAt(MARK_RANGE) ?: return
        if (!walker.isShiftKeyDown) {
            if (seen.uuid !in fellowship) {
                messaging.hint(
                    walker,
                    Component.literal("Присядьте, щоб узяти ${seen.name.string} із собою"),
                )
            }
            return
        }
        if (!fellowship.add(seen.uuid)) return
        messaging.hint(walker, Component.literal("${seen.name.string} піде з вами"))
        messaging.tell(
            seen,
            Component.literal("Мандрівник бере вас у духовний світ, тримайтесь ближче за ${FELLOW_RADIUS.toInt()} бл."),
        )
        seen.level().playSound(
            null, seen.x, seen.y, seen.z,
            SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.7f, 1.4f,
        )
    }

    /** Who actually went: the Traveller and those of the called who were nearby at the moment of entry. */
    private fun SessionScope.gather(server: MinecraftServer, fellowship: Set<UUID>): Set<UUID> {
        val walker = owner ?: return emptySet()
        val party = LinkedHashSet<UUID>()
        party += walker.uuid
        fellowship.forEach { id ->
            val friend = server.playerList.getPlayer(id) ?: return@forEach
            if (friend.level() === walker.level() && friend.distanceToSqr(walker) <= FELLOW_RADIUS * FELLOW_RADIUS) {
                party += id
            }
        }
        return party
    }

    /** The journey through the Spirit World: until the spirituality runs out — or until a door back is found. */
    private suspend fun SessionScope.wander(
        server: MinecraftServer,
        spirit: ServerLevel,
        home: ResourceKey<Level>,
        party: Set<UUID>,
        scheduling: Scheduling,
        messaging: Messaging,
        color: RgbColor,
    ) {
        val back = server.getLevel(home) ?: server.overworld()
        var exit: Exit? = null
        var exitOpens = 0L
        var exitCloses = 0L
        var upkeepAt = ticksAlive + TICKS_PER_SECOND
        var ebbing = false
        var had = beyonder?.spirituality?.current ?: 0
        var was = owner?.position() ?: return

        try {
            while (true) {
                val walker = owner ?: return
                if (!SpiritWorld.holds(walker)) return
                // The terrain appears **around** the door, i.e. where the party is standing too: a
                // neighbouring column may turn out higher than the one the door was opened in, and
                // a block is born right inside a traveller. In adventure mode that is suffocation,
                // so anyone walled in is pushed upwards.
                party.forEach { id ->
                    val traveller = server.playerList.getPlayer(id) ?: return@forEach
                    if (SpiritWorld.holds(traveller) && traveller.isInWall) {
                        traveller.teleportTo(traveller.x, traveller.y + 1.0, traveller.z)
                    }
                }
                val open = exit
                if (open == null) {
                    // A punch rather than sneaking: sneaking is how one flies down. The server sees the
                    // swing itself (`swinging` holds for a few ticks after the packet), so no key
                    // of our own is needed here — and nobody who lives there can be hit by accident.
                    if (walker.swinging) {
                        exit = openExit(scheduling, spirit, back, walker, color)
                        exitOpens = ticksAlive + DoorKind.FREE.opened
                        exitCloses = ticksAlive + EXIT_TICKS
                        // It catches one in flight: nobody is carried through a door they have not seen yet.
                        walker.deltaMovement = Vec3.ZERO
                        walker.hurtMarked = true
                        messaging.hint(
                            walker,
                            Component.literal("Двері назад відчинено, за ними ваше місце виходу"),
                        )
                    }
                } else if (ticksAlive >= exitCloses) {
                    open.close()
                    exit = null
                } else if (ticksAlive >= exitOpens && crossed(open.threshold, was, walker)) {
                    return
                }
                was = walker.position()

                if (ticksAlive >= upkeepAt) {
                    upkeepAt += TICKS_PER_SECOND
                    if (!payUpkeep()) {
                        messaging.hint(ownerId, Component.literal("Духовності не стало, духовний світ виштовхує вас"), Fizzle.EMPTY)
                        return
                    }
                    // Reckoned by what the last second took, so it holds whatever feeds them; a cast is not a leak.
                    val left = beyonder?.spirituality?.current ?: 0
                    val ends = left - UPKEEP_PER_SECOND < (had - left).coerceAtMost(UPKEEP_PER_SECOND) * EBB_SECONDS
                    if (ends != ebbing) SpiritBearings.ebb(party.mapNotNull(server.playerList::getPlayer), ends)
                    ebbing = ends
                    had = left
                }
                // By an open door every tick counts: a flier is through it in one.
                waitTicks(if (exit == null) WATCH_PERIOD_TICKS else 1)
            }
        } finally {
            // The island is real blocks in a real world. Not taking it back means leaving it hanging
            // there, and that is the only thing in this ability that outlives the server.
            exit?.close()
        }
    }

    /** They stand in the doorway or went through it since the last look at them, [was] being where they were then. */
    private fun crossed(threshold: AABB, was: Vec3, walker: ServerPlayer): Boolean {
        val middle = Vec3(0.0, walker.bbHeight / 2.0, 0.0)
        return walker.boundingBox.intersects(threshold) || threshold.clip(was.add(middle), walker.position().add(middle)).isPresent
    }

    /** An opened door back: the threshold to step into, and the island to take back. */
    private class Exit(val threshold: AABB, val close: () -> Unit)

    private fun openExit(
        scheduling: Scheduling,
        spirit: ServerLevel,
        home: ServerLevel,
        walker: ServerPlayer,
        color: RgbColor,
    ): Exit {
        val forward = horizontal(walker.getViewVector(1.0f))
        val footing = walker.position().add(forward.scale(EXIT_AHEAD))
        doorway(scheduling, spirit, footing, forward, EXIT_TICKS, color, DoorKind.FREE, CORRIDOR_DEPTH, color)
        val out = BlockPos.containing(footing.x, Otherworlds.surface(home, footing.x, footing.z), footing.z)
        if (Threat.beyond(walker, home, out) != Threat.NONE) wary(walker, footing)
        spirit.playSound(
            null, footing.x, footing.y, footing.z,
            SoundEvents.PORTAL_TRIGGER, SoundSource.PLAYERS, 0.8f, 0.9f,
        )
        return Exit(threshold(footing), carve(scheduling, spirit, home, footing))
    }

    /**
     * **An island in the sea of colour**: behind the door stands not a hologram but a real piece of the
     * real world — its blocks, inserted into the Spirit World at **the very same coordinates**.
     *
     * ## Why not a "portal"
     *
     * Real portal rendering means a second world in the client's memory, streaming its chunks and
     * a second camera pass clipped by the door's plane: a subsystem the size of a separate mod.
     * The client **already** knows how to draw the blocks of the world it is standing in — so the
     * blocks are brought there. The island has real geometry, real textures, real depth and parallax.
     * The price is that it is a **copy**, taken at the moment of opening: without entities and
     * without anyone else's changes.
     *
     * ## A circle, not a cone
     *
     * The Traveller needs not to peek through a crack but to **recognise the terrain**: where they are
     * coming out, what is nearby, whether this is the place at all. So a circle of about [CARVE_RADIUS]
     * around the door is copied, column by column from the door outwards; and because there is nothing
     * under it, it is a floating island: ragged at the rim, deep at the middle, its underside the
     * very earth and stone that lie there.
     *
     * The heights are taken from the real world's ground: the [Otherworlds.surface] level lands on
     * the threshold, so what stands on the ground there stands on the threshold here.
     *
     * Returns what the island is taken back with. Calling it is **mandatory** — this is the
     * only thing this ability leaves behind in the world.
     */
    private fun carve(
        scheduling: Scheduling,
        spirit: ServerLevel,
        home: ServerLevel,
        footing: Vec3,
    ): () -> Unit {
        // ponytail: reading another world loads (and generates if needed) its chunks
        // synchronously. One pause for one door — and it would have happened a moment later
        // anyway, when the player steps through.
        val ground = Otherworlds.surface(home, footing.x, footing.z).toInt()
        val base = BlockPos(floor(footing.x).toInt(), floor(footing.y).toInt(), floor(footing.z).toInt())
        // By column, in the order they came: they go back from the rim inwards.
        val placed = ArrayList<List<Pair<BlockPos, BlockState>>>()

        val columns = buildList {
            for (dx in -CARVE_RADIUS..CARVE_RADIUS) {
                for (dz in -CARVE_RADIUS..CARVE_RADIUS) {
                    val depth = depthAt(dx, dz, base)
                    if (depth > 0) add(Triple(dx, dz, depth))
                }
            }
        }.sortedBy { (dx, dz) -> dx * dx + dz * dz }

        var next = 0
        lateinit var handle: TaskHandle
        // Column by column across ticks, not all at once: a 50-block circle is seven by seven
        // chunks of the real world, and generating them all in one tick means seconds of a frozen
        // server.
        handle = scheduling.every(1, delayTicks = 0) {
            if (next >= columns.size) return@every handle.cancel()
            repeat(minOf(COLUMNS_PER_TICK, columns.size - next)) {
                val (dx, dz, depth) = columns[next++]
                placed += column(spirit, home, base, ground, dx, dz, depth)
            }
        }

        fun takeBack(count: Int) = repeat(minOf(count, placed.size)) {
            placed.removeLast().forEach { (spot, was) -> spirit.setBlock(spot, was, CARVE_FLAGS) }
        }
        return {
            handle.cancel()
            // With nobody left to see it, or no more ticks to come, it goes at once.
            if (spirit.players().isEmpty() || !spirit.server.isRunning) takeBack(placed.size)
            else handle = scheduling.every(1, delayTicks = 0) {
                takeBack(if (spirit.players().isEmpty()) placed.size else COLUMNS_PER_TICK)
                if (placed.isEmpty()) handle.cancel()
            }
        }
    }

    /** How deep the island is at a column off its middle; nothing past its ragged rim. */
    private fun depthAt(dx: Int, dz: Int, base: BlockPos): Int {
        val angle = atan2(dz.toDouble(), dx.toDouble())
        val turn = Math.floorMod(base.hashCode(), 628) / 100.0
        val rim = CARVE_RADIUS * (0.86 + 0.07 * sin(angle * 5 + turn) + 0.05 * sin(angle * 11 + turn * 3) + 0.02 * sin(angle * 23))
        val out = hypot(dx.toDouble(), dz.toDouble()) / rim
        if (out >= 1) return 0
        // Teeth of rock hanging under it, a few blocks wide each.
        val teeth = 0.5 + 0.25 * sin(dx * 0.55 + turn) + 0.25 * sin(dz * 0.61 - turn) * sin(dx * 0.23)
        return (SKIN + (1 - out * out) * (THICK + TEETH * teeth)).toInt()
    }

    /**
     * One column of the island: [depth] blocks of the ground there and everything standing on it
     * (`WORLD_SURFACE` catches both a tree and a roof). Answers what was there before.
     */
    private fun column(
        spirit: ServerLevel,
        home: ServerLevel,
        base: BlockPos,
        ground: Int,
        dx: Int,
        dz: Int,
        depth: Int,
    ): List<Pair<BlockPos, BlockState>> {
        val x = base.x + dx
        val z = base.z + dz
        // The same chunk-before-heightmap as in Otherworlds.surface: an unloaded chunk returns
        // sea_level + 1, and the whole column would land in the wrong place.
        home.getChunk(x shr 4, z shr 4)
        val top = home.getHeight(Heightmap.Types.WORLD_SURFACE, x, z)
        val solid = home.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z)

        val was = ArrayList<Pair<BlockPos, BlockState>>()
        for (ry in (solid - depth) until top) {
            val state = home.getBlockState(BlockPos(x, ry, z))
            // Air is what the sea is made of. A chest without its own entity is a block that breaks
            // everything walking over it.
            if (state.isAir || state.hasBlockEntity()) continue
            val spot = BlockPos(x, base.y + (ry - ground), z)
            // Room for the door and those before it: a slope or a tree born round a body would shove it over the threshold.
            if (dx * dx + dz * dz <= CLEARING * CLEARING && spot.y - base.y in 0 until CLEARING_HEIGHT) continue
            was += spot to spirit.getBlockState(spot)
            spirit.setBlock(spot, state, CARVE_FLAGS)
        }
        return was
    }

    /** The threshold: the volume one must step into for the door to fire. */
    private fun threshold(footing: Vec3): AABB =
        AABB.ofSize(
            footing.add(0.0, THRESHOLD_HEIGHT / 2.0, 0.0),
            THRESHOLD_WIDTH, THRESHOLD_HEIGHT, THRESHOLD_WIDTH,
        )

    private companion object {
        const val COOLDOWN_SECONDS = 50
        /** A Traveller regains six to nine a second: below that one would never have to leave. */
        const val UPKEEP_PER_SECOND = 14
        const val EBB_SECONDS = SpiritMarkPayload.EBB_TICKS / TICKS_PER_SECOND

        /** How long the door waits for whoever will step into it. */
        const val DOOR_TICKS = 10 * TICKS_PER_SECOND
        /** How long a door back stands: the circle appears in ~1.5 s, the rest is for looking around. */
        const val EXIT_TICKS = 15 * TICKS_PER_SECOND
        const val LEAP_DOOR_TICKS = 3 * TICKS_PER_SECOND
        /** How far a Traveller's door seems to run: a corridor, not a pane. */
        const val CORRIDOR_DEPTH = 6f
        /** What the sea of colours at the end throws on the corridor's frames. */
        val SPIRIT_GLOW = RgbColor.of(178, 160, 255)

        const val WATCH_PERIOD_TICKS = 4
        const val MARK_RANGE = 12.0
        const val FELLOW_RADIUS = 10.0

        /** A step forward: the door must stand in front of the Traveller, not on them. */
        const val STEP_OUT = 1.6
        /** The door back stands further off: there is no ground to stop one on. */
        const val EXIT_AHEAD = 3.0
        const val THRESHOLD_WIDTH = 1.3
        const val THRESHOLD_HEIGHT = 2.2

        /** The radius of the terrain circle around the door — all around, not only forwards. */
        const val CARVE_RADIUS = 50
        /** How many columns per tick: the circle appears in ~26 ticks. */
        const val COLUMNS_PER_TICK = 300
        /** How deep the island is at its rim, how much deeper at its middle, and how long its hanging teeth are. */
        const val SKIN = 2
        const val THICK = 9
        const val TEETH = 9
        const val CLEARING = 5
        const val CLEARING_HEIGHT = 4

        /**
         * `UPDATE_CLIENTS or UPDATE_SKIP_ALL_SIDEEFFECTS` (2 + 816).
         *
         * The client sees the block while the world does not notice its "appearance" at all. Each
         * addend here closes its own failure, and the most expensive is `UPDATE_SKIP_ON_PLACE`
         * (512): without it `LevelChunk.setBlockState` calls `onPlace`, `LiquidBlock.onPlace`
         * schedules a spread tick, and carried water flows into cells nobody will take back —
         * i.e. stays there **forever**.
         */
        const val CARVE_FLAGS = Block.UPDATE_CLIENTS or Block.UPDATE_SKIP_ALL_SIDEEFFECTS
    }
}
