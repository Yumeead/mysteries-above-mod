package me.vangoo.mysteries.pathways.door.abilities

import me.vangoo.mysteries.effect.sound
import kotlin.math.roundToInt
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
import me.vangoo.mysteries.ability.context.Subscription
import me.vangoo.mysteries.ability.context.on
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.ability.session
import me.vangoo.mysteries.ability.sessionRunning
import me.vangoo.mysteries.ability.stopSession
import me.vangoo.mysteries.event.AbilityCast
import me.vangoo.mysteries.event.IncomingDamage
import me.vangoo.mysteries.event.MobTargeting
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.DoorEnd
import me.vangoo.mysteries.net.payload.DoorKind
import me.vangoo.mysteries.net.payload.SpiritMarkPayload
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Trick
import me.vangoo.mysteries.pathways.door.Passages
import me.vangoo.mysteries.pathways.justiciar.Prohibitions
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import me.vangoo.mysteries.schedule.TaskHandle
import me.vangoo.mysteries.world.Otherworlds
import me.vangoo.mysteries.world.SpiritBearings
import me.vangoo.mysteries.world.SpiritWorld
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceKey
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.PositionMoveRotation
import net.minecraft.world.entity.Relative
import net.minecraft.world.entity.projectile.Projectile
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
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Door, Seq. 5 (Traveller): **The Traveller's Door**.
 *
 * The pathway's main power, and the world itself says where it leads:
 *
 * | how | where to |
 * |---|---|
 * | an ordinary cast | the **Spirit World**: a sea of colour with no ground and no distance |
 * | looking at a scar with Spiritual Vision open | **where that passage led**: the chase after whoever fled ([Passages]) |
 * | sneaking, with a lodestone compass | the lodestone |
 * | under a Prohibition of teleportation | nowhere: the way is barred, and the Traveller slips into the edge between worlds |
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
 * around a teleport. Now it is the passage itself, the lodestone's too.
 *
 * ## Whoever follows, follows
 *
 * Behind the Traveller the door stands [FOLLOW_TICKS] / [TICKS_PER_SECOND] s more, and whoever walks in after them has gone
 * with them: a step is the consent, nobody is asked anything. A friend is a passenger; so is an enemy at their heels.
 *
 * ## A chase is heard
 *
 * A door opened on a scar opens at its other end at the same moment, and lets nobody through for the first
 * [NOTICE_TICKS] ticks: whoever fled hears it click and has that long to be elsewhere.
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

    /** Off a page the bond with the spirit world is weaker, so the same journey costs more and ends sooner. */
    override fun periodicCost(sequence: Sequence): Int = (UPKEEP_PER_SECOND / share(sequence, LEARNT)).roundToInt()

    override fun cooldownSeconds(sequence: Sequence): Int = COOLDOWN_SECONDS

    override val icon: ItemStack get() = ItemStack(Items.ENDER_EYE)

    override fun description(sequence: Sequence): Component = Component.literal(
        "Двері, у які треба увійти. Стоять ${DOOR_TICKS / TICKS_PER_SECOND} с, а після вас ще ${FOLLOW_TICKS / TICKS_PER_SECOND} с: хто встиг слідом, той із вами.\n" +
            "▪ Ведуть у духовний світ. Там витрата ${periodicCost(sequence)} духовності/с, удар рукою відчиняє двері назад\n" +
            "▪ Море гасне, коли духовності лишилось на ${EBB_SECONDS} с. Не дивіться на тамтешніх мешканців довше кількох секунд\n" +
            "▪ Погоня: з відкритим Духовним баченням погляньте на шрам, і двері поведуть туди, куди пройшов утікач, до ${CHASE_REACH.toInt()} бл. Він почує клац\n" +
            "▪ Присівши з компасом лодестона: двері до нього\n" +
            "▪ Під Забороною телепортації двері не відчиняться, зате на ${GLASS_TICKS / TICKS_PER_SECOND} с ви станете відбитком за склом: снаряди летять крізь вас, істоти здалеку не бачать. Удар чи сила повертає вас\n" +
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
        // A breach of the law all the same, and the rusted leaf comes down; but a Traveller has one more place to be.
        if (Prohibitions.bars(context.caster, context.ability.identity, brief = true)) return slip(context)
        if (context.caster.isShiftKeyDown) return toLodestone(context)
        if (context.beyonders.isToggled(context.caster.uuid, SpiritualVision.IDENTITY)) {
            Passages.gazed(context.level, context.eye, context.look, GAZE_REACH, context.caster.uuid)?.let { return chase(context, it) }
        }
        return open(context)
    }

    // ── A door into a point ─────────────────────────────────────────────────────

    private fun toLodestone(context: CastContext): AbilityOutcome {
        val tracker = context.caster.mainHandItem.get(DataComponents.LODESTONE_TRACKER)
            ?: return AbilityOutcome.failed("Присідання відкриває двері до лодестона, візьміть його компас")
        val target = tracker.target().orElse(null)
            ?: return AbilityOutcome.failed("Компас нічого не пам'ятає")
        if (target.dimension() != context.level.dimension()) {
            return AbilityOutcome.failed("Лодестон в іншому вимірі, туди двері не ведуть")
        }
        val landing = safeSpot(context.level, Vec3.atBottomCenterOf(target.pos().above()))
            ?: return AbilityOutcome.failed("Біля лодестона немає місця для дверей")
        val forward = horizontal(context.look)
        val color = context.effects.pathwayColor
        return lead(context, context.origin.add(forward.scale(STEP_OUT)), forward, landing, color.shade(FAR_SHADE))
    }

    /** Opens [scar] again: a door on it, and another at its far end, where whoever passed came out. */
    private fun chase(context: CastContext, scar: Passages.Passage): AbilityOutcome {
        if (scar.farLevel != context.level.dimension()) return AbilityOutcome.failed("Слід губиться в іншому світі")
        if (scar.far.distanceTo(scar.at) > CHASE_REACH) return AbilityOutcome.failed("Слід веде задалеко")
        val landing = safeSpot(context.level, scar.far) ?: return AbilityOutcome.failed("На тому кінці немає місця для дверей")
        // The scar lies across the way they went; the door opens in it from whichever side the Traveller comes.
        val way = Vec3(cos(scar.yaw.toDouble()), 0.0, sin(scar.yaw.toDouble()))
        val forward = if (way.dot(scar.at.subtract(context.origin)) < 0) way.reverse() else way
        return lead(context, scar.at, forward, landing, Passages.color(scar))
    }

    /**
     * A door at [near] and another at [landing]: the Traveller who walks into the first comes out of the second, and so does
     * whoever walks in after them. [far] is the light at the end of the corridor.
     */
    private fun lead(context: CastContext, near: Vec3, forward: Vec3, landing: Vec3, far: RgbColor): AbilityOutcome {
        val level = context.level
        val color = context.effects.pathwayColor
        val messaging = context.messaging
        val ticket = context.cast
        val entrance = doorway(context.scheduling, level, near, forward, DOOR_TICKS, color, DoorKind.FREE, CORRIDOR_DEPTH, far)
        val exit = doorway(context.scheduling, level, landing.subtract(forward.scale(BEHIND_BACK)), forward.reverse(), DOOR_TICKS, color, DoorKind.FREE, CORRIDOR_DEPTH, far)
        // At the far end it is heard before anybody comes, some fifty blocks round: whoever fled has moved on a little.
        level.playSound(null, landing.x, landing.y + 1.0, landing.z, SoundEvents.IRON_TRAPDOOR_OPEN, SoundSource.PLAYERS, 3f, 0.6f)
        if (Threat.beyond(context.caster, level, BlockPos.containing(landing)) != Threat.NONE) wary(context.caster, near)

        fun carry(body: ServerPlayer) {
            jolt(level, near)
            body.stopRiding()
            body.connection.teleport(PositionMoveRotation(landing, forward.scale(PUSHED_OUT), 0f, 0f), Relative.ROTATION)
            body.resetFallDistance()
            jolt(level, exit.footing)
            level.playSound(null, landing.x, landing.y, landing.z, SoundEvents.PORTAL_TRAVEL, SoundSource.PLAYERS, 0.4f, 1.6f)
        }

        context.session {
            var stands = 0
            try {
                waitTicks(NOTICE_TICKS)
                if (!awaitEntry(near, DOOR_TICKS - NOTICE_TICKS)) {
                    messaging.hint(ownerId, Component.literal("Двері зачинились, ніхто не увійшов"))
                    return@session
                }
                ticket.complete()
                owner?.let(::carry)
                stands = FOLLOW_TICKS
                entrance.shut(stands)
                exit.shut(stands)
                val gone = hashSetOf(ownerId)
                repeat(FOLLOW_TICKS / FOLLOW_PERIOD_TICKS) {
                    waitTicks(FOLLOW_PERIOD_TICKS)
                    followers(level, near, gone).forEach(::carry)
                }
            } finally {
                // Closed by its own Traveller before anybody went in.
                if (stands == 0) {
                    entrance.shut(0)
                    exit.shut(0)
                }
            }
        }
        return AbilityOutcome.Awaiting()
    }

    /** Who is walking through the door at [footing] just now, besides those already [gone]; they are gone too then. */
    private fun followers(level: ServerLevel, footing: Vec3, gone: MutableSet<UUID>): List<ServerPlayer> {
        val threshold = threshold(footing)
        return level.players().filter { !it.isSpectator && it.isAlive && it.boundingBox.intersects(threshold) && gone.add(it.uuid) }
    }

    // ── The edge between worlds ─────────────────────────────────────────────────

    /**
     * Cut off from every other place, a Traveller hides in the edge between them: a reflection behind glass. Missiles pass
     * through it and creatures lose sight of it from more than [GLASS_NEAR] blocks off, but whoever stands beside it can strike it,
     * and the Traveller's own blow or power brings them back whole. Weaker than being unseen, on purpose: a Judge's law is not
     * to be laughed at.
     */
    private fun slip(context: CastContext): AbilityOutcome {
        val caster = context.caster
        val id = caster.uuid
        val scheduling = context.scheduling
        val power = context.ability.identity
        val until = scheduling.tick + GLASS_TICKS
        var hidden = true
        fun show(body: ServerPlayer, ticks: Int) =
            ModChannels.WORLD_EFFECT.sendTo(PlayerLookup.tracking(body) + body, Trick(Trick.Kind.GLASS, body.position(), entity = body.id, ticks = ticks))

        show(caster, GLASS_TICKS)
        sound(context.level, caster.position(), SoundEvents.AMETHYST_BLOCK_RESONATE, 1f, 1.7f)
        sound(context.level, caster.position(), SoundEvents.GLASS_PLACE, 0.8f, 0.6f)
        context.level.getEntitiesOfClass(Mob::class.java, caster.boundingBox.inflate(LOST_SIGHT)) { it.target?.uuid == id && it.distanceTo(caster) > GLASS_NEAR }
            .forEach { it.target = null }

        val subscriptions = ArrayList<Subscription>()
        fun back() {
            if (!hidden) return
            hidden = false
            subscriptions.forEach(Subscription::cancel)
            val body = AbilityServices.playerOf(id) ?: return
            if (scheduling.tick < until) show(body, 1)
            sound(body.level(), body.position(), SoundEvents.GLASS_BREAK, 0.5f, 1.5f)
        }
        subscriptions += context.events.on<MobTargeting>(GLASS_TICKS) { if (it.target.uuid == id && it.mob.distanceTo(it.target) > GLASS_NEAR) it.deny() }
        subscriptions += context.events.on<IncomingDamage>(GLASS_TICKS) { blow ->
            if (blow.victim.uuid == id && blow.source.directEntity is Projectile) blow.cancel()
            else if (blow.source.entity?.uuid == id && blow.victim.uuid != id) back()
        }
        // The cast that hides them is announced after this, and is not a power used from hiding.
        subscriptions += context.events.on<AbilityCast>(GLASS_TICKS) { if (it.caster.uuid == id && it.spec.identity != power) back() }
        scheduling.after(GLASS_TICKS, ::back)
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
        val door = doorway(scheduling, context.level, footing, forward, DOOR_TICKS, color, DoorKind.FREE, CORRIDOR_DEPTH, SPIRIT_GLOW, DoorEnd.SPIRIT)
        context.level.playSound(
            null, footing.x, footing.y, footing.z,
            SoundEvents.PORTAL_TRIGGER, SoundSource.PLAYERS, 0.8f, 1.5f,
        )

        context.session {
            val party = LinkedHashSet<UUID>()
            var stands = 0
            try {
                if (!awaitEntry(footing, DOOR_TICKS)) {
                    messaging.hint(ownerId, Component.literal("Двері зачинились, ніхто не увійшов"))
                    return@session
                }
                ticket.complete()
                stands = FOLLOW_TICKS
                door.shut(stands)
                fun take(traveller: ServerPlayer) {
                    jolt(traveller.level(), footing)
                    party += traveller.uuid
                    SpiritWorld.enter(traveller, spirit)
                }
                take(owner ?: return@session)
                messaging.hint(ownerId, Component.literal("Удар рукою відчиняє двері назад; коліщатко змінює швидкість"))
                val followUntil = ticksAlive + FOLLOW_TICKS
                wander(server, spirit, home, party, scheduling, messaging, color) {
                    if (ticksAlive >= followUntil) false
                    else {
                        followers(server.getLevel(home) ?: server.overworld(), footing, party.toHashSet()).forEach(::take)
                        true
                    }
                }
            } finally {
                if (stands == 0) door.shut(0)
                val back = server.getLevel(home) ?: server.overworld()
                party.forEach { id ->
                    val traveller = server.playerList.getPlayer(id) ?: return@forEach
                    if (SpiritWorld.holds(traveller)) SpiritWorld.leave(traveller, back)
                }
            }
        }

        return AbilityOutcome.Awaiting()
    }

    /** Waits up to [ticks] for the Traveller to cross the threshold of the door at [footing]. */
    private suspend fun SessionScope.awaitEntry(footing: Vec3, ticks: Int): Boolean {
        val deadline = ticksAlive + ticks
        val threshold = threshold(footing)
        var was = owner?.position() ?: return false
        while (ticksAlive < deadline) {
            val walker = owner ?: return false
            if (crossed(threshold, was, walker)) return true
            was = walker.position()
            waitTicks(1)
        }
        return false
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
        /** Lets in whoever comes through the door after them; `false` — it has shut. */
        admit: () -> Boolean,
    ) {
        var ajar = true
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
                ajar = ajar && admit()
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
                } else if (ticksAlive >= exitOpens) {
                    if (crossed(open.threshold, was, walker)) return
                    // Whoever came along may leave before them, alone.
                    party.mapNotNull(server.playerList::getPlayer)
                        .filter { it.uuid != ownerId && SpiritWorld.holds(it) && it.boundingBox.intersects(open.threshold) }
                        .forEach { SpiritWorld.leave(it, back) }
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
                    val ends = left - periodicCost < (had - left).coerceAtMost(periodicCost) * EBB_SECONDS
                    if (ends != ebbing) SpiritBearings.ebb(party.mapNotNull(server.playerList::getPlayer), ends)
                    ebbing = ends
                    had = left
                }
                // By an open door every tick counts: a flier is through it in one.
                waitTicks(if (exit != null) 1 else if (ajar) FOLLOW_PERIOD_TICKS else WATCH_PERIOD_TICKS)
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
        const val LEARNT = 5
        const val EBB_SECONDS = SpiritMarkPayload.EBB_TICKS / TICKS_PER_SECOND

        /** How long the door waits for whoever will step into it. */
        const val DOOR_TICKS = 10 * TICKS_PER_SECOND
        /** How long a door back stands: the circle appears in ~1.5 s, the rest is for looking around. */
        const val EXIT_TICKS = 15 * TICKS_PER_SECOND
        /** How far a Traveller's door seems to run: a corridor, not a pane. */
        const val CORRIDOR_DEPTH = 6f
        /** What the sea of colours at the end throws on the corridor's frames. */
        val SPIRIT_GLOW = RgbColor.of(178, 160, 255)

        const val WATCH_PERIOD_TICKS = 4
        /** How long the door waits for others once the Traveller is through, and how often it looks who is in it. */
        const val FOLLOW_TICKS = 3 * TICKS_PER_SECOND
        const val FOLLOW_PERIOD_TICKS = 2

        /** How long a door to a place is heard at its far end before it lets anybody through. */
        const val NOTICE_TICKS = TICKS_PER_SECOND
        /** How near a scar must be to be opened, and how far it may lead. */
        const val GAZE_REACH = 16.0
        const val CHASE_REACH = 500.0
        /** The far door stands this far behind whoever comes out, and pushes them on this hard. */
        const val BEHIND_BACK = 0.7
        const val PUSHED_OUT = 0.25
        const val FAR_SHADE = 0.45

        const val GLASS_TICKS = 5 * TICKS_PER_SECOND
        const val GLASS_NEAR = 4.0
        const val LOST_SIGHT = 48.0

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
