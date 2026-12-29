package me.vangoo.mysteries.pathways.whitetower

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import me.vangoo.mysteries.ability.Disguise
import me.vangoo.mysteries.ability.SelectiveVisibility
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.creature.Creatures
import me.vangoo.mysteries.event.AbilityCast
import me.vangoo.mysteries.event.CreatureCast
import me.vangoo.mysteries.pathways.common.Notebook
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents
import net.fabricmc.fabric.api.event.player.UseBlockCallback
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.resources.ResourceKey
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.util.Mth
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.npc.villager.AbstractVillager
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.inventory.AbstractContainerMenu
import net.minecraft.world.item.BlockItem
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.component.ResolvableProfile
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.state.BlockState
import me.vangoo.mysteries.net.payload.ScenePayload
import java.util.Optional
import net.minecraft.world.phys.Vec3
import java.util.ArrayDeque
import java.util.UUID

/**
 * What happened at a place, for the Detective's Reconstruction (White Tower plan §7.4): how everybody moved, and the
 * moments worth stopping at. Memory only, [WINDOW] ticks of it; it dies with the server.
 *
 * The way of every player is kept whole rather than cut out round each moment: ten times a second a body is some twenty
 * bytes, so twenty minutes of twenty players is some five megabytes, and the scene can be walked from one moment to the next
 * and out of the door after whoever left. Villagers and Beyonder creatures are kept only while a player is near them.
 */
object Scenes {

    /** [LEFT]: gone out of this world by a portal, a power or the door of the game itself. */
    enum class Kind { HURT, DEATH, BROKE, PLACED, TOOK, POWER, LEFT }

    /** One thing that happened, at [at]: who did it, to whom, and with what. */
    class Moment(
        val kind: Kind, val tick: Long, val level: ResourceKey<Level>, val at: Vec3, val actor: Track?, val victim: Track? = null,
        val block: BlockState? = null, val item: ItemStack = ItemStack.EMPTY, val power: String? = null,
        /** Which places of the container's menu the [item] was taken out of. */
        val slots: List<Int> = emptyList(),
    )

    /** The way of one body through one world, [STEP] ticks from frame to frame; a gap is a break in [starts]. */
    class Track(val id: UUID, val type: EntityType<*>, val name: String, val face: ResolvableProfile?, val level: ResourceKey<Level>) {
        private val runs = ArrayDeque<Run>()
        /** Everything it ever held or wore while it was watched; frames only point here. */
        val things = ArrayList<ItemStack>()
        private var last = -1L
        /** Whose face was worn from what moment on; no [Mask.face]: one's own. */
        private val masks = ArrayList<Mask>()

        val isEmpty: Boolean get() = runs.isEmpty()
        val end: Frame? get() = runs.peekLast()?.let { it.between(it.end, it.end).lastOrNull() }
        val frames: Int get() = runs.sumOf { it.size }

        internal fun add(body: LivingEntity, tick: Long) {
            val run = runs.peekLast()?.takeIf { it.size < RUN && last == tick - STEP } ?: Run(tick, body.position()).also(runs::addLast)
            run.add(body, ::thing)
            last = tick
            if (type != EntityTypes.PLAYER) return
            val worn = Disguise.wornBy(id)
            if (masks.lastOrNull()?.face !== worn) masks += Mask(tick, worn, AbilityServices.beyonders.of(id)?.sequence?.level ?: MORTAL)
        }

        /** The face this body was showing at [tick], if it was not its own. */
        fun maskAt(tick: Long): Mask? = masks.lastOrNull { it.from <= tick }?.takeIf { it.face != null }

        /** What anyone looking at it then would have seen. */
        fun faceAt(tick: Long): ResolvableProfile? = maskAt(tick)?.face?.let(Disguise::profileOf) ?: face

        internal fun forget(before: Long) {
            while (runs.isNotEmpty() && runs.first.end < before) runs.removeFirst()
        }

        private fun thing(stack: ItemStack): Int {
            if (stack.isEmpty) return NOTHING
            // The one in hand is nearly always the one it was a moment ago.
            for (i in things.indices.reversed()) if (ItemStack.isSameItemSameComponents(things[i], stack)) return i
            if (things.size >= MAX_THINGS) return NOTHING
            things += plain(stack)
            return things.size - 1
        }

        /** Every frame from [from] to [to], oldest first. */
        fun between(from: Long, to: Long): List<Frame> = runs.filter { it.end >= from && it.start <= to }.flatMap { it.between(from, to) }
    }

    /** A face put on, by one of Sequence [level]. */
    class Mask(val from: Long, val face: Disguise.Face?, val level: Int)

    /** [things]: main hand, off hand, head, chest, legs, feet, as places in [Track.things], or [NOTHING]. */
    class Frame(val tick: Long, val at: Vec3, val body: Float, val head: Float, val pitch: Float, val marks: Int, val things: ByteArray)

    /** Half a minute of frames: arrays grown once, so a body standing still costs what a running one does and no more. */
    private class Run(val start: Long, private val base: Vec3) {
        private val at = FloatArray(RUN * 3)
        private val turned = ByteArray(RUN * 3)
        private val marks = ByteArray(RUN)
        private val things = ByteArray(RUN * SLOTS.size)
        var size = 0
            private set
        val end: Long get() = start + (size - 1L) * STEP

        fun add(body: LivingEntity, thing: (ItemStack) -> Int) {
            val n = size++
            at[n * 3] = (body.x - base.x).toFloat()
            at[n * 3 + 1] = (body.y - base.y).toFloat()
            at[n * 3 + 2] = (body.z - base.z).toFloat()
            turned[n * 3] = Mth.packDegrees(body.yBodyRot)
            turned[n * 3 + 1] = Mth.packDegrees(body.yHeadRot)
            turned[n * 3 + 2] = Mth.packDegrees(body.xRot)
            var m = 0
            if (body.isCrouching) m = m or CROUCHED
            if (body.swinging) m = m or SWUNG
            if (body.isUsingItem) m = m or USING
            if (body.isDeadOrDying) m = m or DEAD
            if (body.hurtTime > 0) m = m or STRUCK
            if (body.isInvisible || SelectiveVisibility.inBlindSpot(body, MORTAL)) m = m or UNSEEN
            if (body.onGround()) m = m or GROUNDED
            marks[n] = m.toByte()
            for ((i, slot) in SLOTS.withIndex()) things[n * SLOTS.size + i] = thing(body.getItemBySlot(slot)).toByte()
        }

        fun between(from: Long, to: Long): List<Frame> = (0 until size).filter { start + it * STEP in from..to }.map { n ->
            Frame(
                start + n * STEP, base.add(at[n * 3].toDouble(), at[n * 3 + 1].toDouble(), at[n * 3 + 2].toDouble()),
                Mth.unpackDegrees(turned[n * 3]), Mth.unpackDegrees(turned[n * 3 + 1]), Mth.unpackDegrees(turned[n * 3 + 2]),
                marks[n].toInt(), things.copyOfRange(n * SLOTS.size, (n + 1) * SLOTS.size),
            )
        }
    }

    private class Opened(val menu: AbstractContainerMenu, val at: BlockPos, val held: List<ItemStack>, val own: Map<Item, Int>)

    private val tracks = LinkedHashMap<UUID, Track>()
    /** Tracks of bodies that went elsewhere or are gone, until they grow old. */
    private val gone = ArrayDeque<Track>()
    private val moments = ArrayDeque<Moment>()
    /** Villagers and Beyonder creatures now loaded. */
    private val watched = LinkedHashSet<LivingEntity>()
    private val opened = HashMap<UUID, Opened>()
    private val touched = HashMap<UUID, BlockPos>()
    private val setting = ArrayList<Triple<ServerPlayer, BlockPos, BlockItem>>()
    private var clock: () -> Long = { 0 }

    /** The block [player] last used: what a menu open now stands on. */
    fun touchedBy(player: ServerPlayer): BlockPos? = touched[player.uuid]

    fun install(tick: () -> Long) {
        clock = tick
        ServerTickEvents.END_SERVER_TICK.register(::tick)
        ServerEntityEvents.ENTITY_LOAD.register { entity, _ -> if (entity is LivingEntity && entity !is ServerPlayer && worthWatching(entity)) watched += entity }
        ServerEntityEvents.ENTITY_UNLOAD.register { entity, _ -> watched.remove(entity) }
        ServerPlayConnectionEvents.DISCONNECT.register { handler, _ -> tracks.remove(handler.player.uuid)?.let { gone.addLast(it); left(it) } }
        ServerLivingEntityEvents.AFTER_DAMAGE.register { victim, source, _, taken, _ -> if (taken > 0f) blow(Kind.HURT, victim, source.entity) }
        ServerLivingEntityEvents.AFTER_DEATH.register { victim, source -> blow(Kind.DEATH, victim, source.entity) }
        PlayerBlockBreakEvents.AFTER.register { level, player, pos, state, _ ->
            if (player is ServerPlayer) add(Moment(Kind.BROKE, clock(), level.dimension(), Vec3.atCenterOf(pos), trackOf(player), block = state))
        }
        UseBlockCallback.EVENT.register { player, _, hand, hit ->
            if (player is ServerPlayer) {
                touched[player.uuid] = hit.blockPos.immutable()
                (player.getItemInHand(hand).item as? BlockItem)?.let { block ->
                    // Whether it was really set down shows only once the click is over.
                    setting += Triple(player, hit.blockPos.immutable(), block)
                    setting += Triple(player, hit.blockPos.relative(hit.direction), block)
                }
            }
            InteractionResult.PASS
        }
    }

    fun record(event: AbilityCast) =
        add(Moment(Kind.POWER, clock(), event.caster.level().dimension(), event.caster.position(), trackOf(event.caster), power = Notebook.source(event.spec.identity.id)))

    fun record(event: CreatureCast) =
        add(Moment(Kind.POWER, clock(), event.caster.level().dimension(), event.caster.position(), trackOf(event.caster), power = event.power.id))

    /** Everybody's place this tick. */
    fun tick(server: MinecraftServer) {
        val now = clock()
        for ((player, pos, item) in setting) {
            if (player.level().getBlockState(pos).block === item.block) add(Moment(Kind.PLACED, now, player.level().dimension(), Vec3.atCenterOf(pos), trackOf(player), block = player.level().getBlockState(pos)))
        }
        setting.clear()
        val players = server.playerList.players
        for (player in players) taken(player, now)
        if (now % STEP == 0L) sample(players, now)
        if (now % SWEEP == 0L) forget(now - WINDOW)
    }

    fun sample(players: List<ServerPlayer>, now: Long) {
        for (player in players) if (!player.isSpectator) trackOf(player).add(player, now)
        for (body in watched) {
            if (players.any { it.level() === body.level() && it.distanceToSqr(body) < NEAR * NEAR }) trackOf(body).add(body, now)
        }
    }

    fun forget(before: Long) {
        while (moments.isNotEmpty() && moments.first.tick < before) moments.removeFirst()
        for (track in tracks.values) track.forget(before)
        for (track in gone) track.forget(before)
        gone.removeAll { it.isEmpty }
        tracks.values.removeAll { it.isEmpty }
    }

    /**
     * What was taken: when a container shuts, what it lost and the player's own hands gained. Both halves are asked, or a
     * hopper under the chest and a second thief at it would be put down to whoever closed it.
     */
    private fun taken(player: ServerPlayer, now: Long) {
        val menu = player.containerMenu
        val open = opened[player.uuid]
        if (open?.menu === menu) return
        if (open != null) {
            opened.remove(player.uuid)
            val held = held(open.menu)
            val own = count(player)
            for ((item, before) in open.held.filter { !it.isEmpty }.groupBy { it.item }) {
                val lost = before.sumOf { it.count } - held.filter { it.item === item }.sumOf { it.count }
                val got = (own[item] ?: 0) - (open.own[item] ?: 0)
                val n = minOf(lost, got)
                if (n <= 0) continue
                val slots = open.held.indices.filter { open.held[it].item === item && (held[it].item !== item || held[it].count < open.held[it].count) }
                add(Moment(Kind.TOOK, now, player.level().dimension(), Vec3.atCenterOf(open.at), trackOf(player), item = plain(before.first()).copyWithCount(n), slots = slots))
            }
        }
        val at = touched[player.uuid] ?: return
        if (menu !== player.inventoryMenu && menu.slots.any { it.container !is Inventory }) opened[player.uuid] = Opened(menu, Keepsakes.whole(player.level(), at), held(menu), count(player))
    }

    /** Every place of [menu] as it is now, the player's own left empty. */
    private fun held(menu: AbstractContainerMenu): List<ItemStack> = menu.slots.map { if (it.container is Inventory) ItemStack.EMPTY else it.item.copy() }

    /** A thing as it is remembered: how it looked, not what was in it. */
    private fun plain(stack: ItemStack): ItemStack = stack.copyWithCount(1).apply { INSIDES.forEach { remove(it) } }

    private fun count(player: ServerPlayer): Map<Item, Int> {
        val own = HashMap<Item, Int>()
        for (i in 0 until player.inventory.containerSize) player.inventory.getItem(i).let { if (!it.isEmpty) own.merge(it.item, it.count, Int::plus) }
        player.containerMenu.carried.let { if (!it.isEmpty) own.merge(it.item, it.count, Int::plus) }
        return own
    }

    private fun blow(kind: Kind, victim: LivingEntity, by: Entity?) {
        if (victim !is ServerPlayer && victim !in watched) return
        val level = victim.level() as? ServerLevel ?: return
        val now = clock()
        val hurt = trackOf(victim)
        val actor = (by as? LivingEntity)?.let(::trackOf)
        // A brawl is one moment, not a dozen: the next blow of the same hand within a second belongs to the first.
        val before = moments.peekLast()
        if (kind == Kind.HURT && before != null && before.kind == kind && before.victim === hurt && before.actor === actor && now - before.tick < BRAWL) return
        add(Moment(kind, now, level.dimension(), victim.position(), actor, hurt))
    }

    private fun add(moment: Moment) {
        if (moments.size >= CAPACITY) moments.removeFirst()
        moments.addLast(moment)
    }

    private fun trackOf(body: LivingEntity): Track {
        val level = body.level().dimension()
        tracks[body.uuid]?.let { track ->
            if (track.level == level) return track
            gone.addLast(track)
            left(track)
        }
        val face = (body as? ServerPlayer)?.let { ResolvableProfile.createResolved(it.gameProfile) }
        return Track(body.uuid, body.type, body.name.string, face, level).also { tracks[body.uuid] = it }
    }

    /** Where [track] breaks off. */
    private fun left(track: Track) {
        val at = track.end ?: return
        add(Moment(Kind.LEFT, at.tick, track.level, at.at, track))
    }

    private fun worthWatching(body: LivingEntity): Boolean = body is AbstractVillager || Creatures.isCreature(body)

    /** A place washed clean of what had been done there up to [tick]. */
    class Washed(val level: ResourceKey<Level>, val at: Vec3, val radius: Double, val tick: Long)

    private val washed = ArrayDeque<Washed>()

    /** Water has gone over the ground round [at]: whatever was done there before is not to be seen again, only that it is wet. */
    fun wash(level: ServerLevel, at: Vec3, radius: Double) {
        washed.removeIf { it.tick < clock() - WINDOW }
        washed += Washed(level.dimension(), at, radius, clock())
        moments.removeIf { it.level == level.dimension() && it.at.distanceToSqr(at) <= radius * radius }
    }

    /** Where round [center] the water has been. */
    fun washedNear(level: ServerLevel, center: Vec3, radius: Double): List<Washed> =
        washed.filter { it.level == level.dimension() && it.tick >= clock() - WINDOW && it.at.distanceToSqr(center) <= radius * radius }

    /** The moments round [center], oldest first. */
    fun near(level: ServerLevel, center: Vec3, radius: Double): List<Moment> =
        moments.filter { it.level == level.dimension() && it.at.distanceToSqr(center) <= radius * radius }

    /** Everyone whose way led through the place between [from] and [to]. */
    fun passing(level: ServerLevel, center: Vec3, radius: Double, from: Long, to: Long): Map<Track, List<Frame>> {
        val clean = washedNear(level, center, radius + 4)
        return (gone + tracks.values).filter { it.level == level.dimension() }.associateWith { track ->
            track.between(from, to).filter { f -> f.at.distanceToSqr(center) <= radius * radius && clean.none { f.tick <= it.tick && f.at.distanceToSqr(it.at) <= it.radius * it.radius } }
        }.filterValues { it.isNotEmpty() }
    }

    /** The last [back] ticks round [center], as the client is told them, without [asker]: a cast of oneself stands in one's own eyes. */
    fun payload(level: ServerLevel, center: Vec3, radius: Double, back: Long, asker: UUID? = null): ScenePayload =
        payload(level, center, radius, clock() - back, clock(), asker).first

    /** The same for the time between [from] and [now]; beside it, whose way each of its actors is. */
    fun payload(level: ServerLevel, center: Vec3, radius: Double, from: Long, now: Long, asker: UUID?): Pair<ScenePayload, List<UUID>> {
        val seen = passing(level, center, radius, from, now).filterKeys { it.id != asker }
            // A client reads no more than this many; in a crowd those stay who were here longest.
            .entries.sortedByDescending { it.value.size }.take(ScenePayload.MAX_ACTORS).associate { it.key to it.value }
        val places = seen.keys.withIndex().associate { (i, track) -> track to i }
        val actors = seen.map { (track, frames) -> actor(track, frames, center, track.faceAt(now)) { (it - from).toInt() } }
        val told = near(level, center, radius).filter { it.tick in from..now }.takeLast(256).map { m ->
            ScenePayload.Moment(m.kind.ordinal, (m.tick - from).toInt(), m.at, places[m.actor] ?: -1, places[m.victim] ?: -1, m.block?.let(Block::getId) ?: 0, m.item, m.power.orEmpty())
        }
        return ScenePayload(center, radius.toFloat(), (now - from).toInt(), actors, told) to seen.keys.map { it.id }
    }

    /** [frames] of [track] as they travel, with only those of its things it has in them. */
    private fun actor(track: Track, frames: List<Frame>, center: Vec3, face: ResolvableProfile?, tick: (Long) -> Int): ScenePayload.Actor {
        val used = frames.flatMapTo(sortedSetOf()) { f -> f.things.filter { it >= 0 } }.toList()
        val at = ShortArray(frames.size * 3)
        val rest = ByteArray(frames.size * ScenePayload.REST)
        for ((n, f) in frames.withIndex()) {
            val rel = f.at.subtract(center).scale(ScenePayload.FINE)
            at[n * 3] = rel.x.toInt().toShort(); at[n * 3 + 1] = rel.y.toInt().toShort(); at[n * 3 + 2] = rel.z.toInt().toShort()
            rest[n * ScenePayload.REST] = Mth.packDegrees(f.body)
            rest[n * ScenePayload.REST + 1] = Mth.packDegrees(f.head)
            rest[n * ScenePayload.REST + 2] = Mth.packDegrees(f.pitch)
            rest[n * ScenePayload.REST + 3] = f.marks.toByte()
            for ((i, thing) in f.things.withIndex()) rest[n * ScenePayload.REST + 4 + i] = used.indexOf(thing).toByte()
        }
        return ScenePayload.Actor(track.type, Optional.ofNullable(face), used.map { track.things[it.toInt()] }, IntArray(frames.size) { tick(frames[it].tick) }, at, rest)
    }

    // ── A crime ─────────────────────────────────────────────────────────────

    /** One stretch of a [Story]: [length] ticks of it from [start], as they went from the tick [from] on. */
    class Episode(val start: Int, val length: Int, val from: Long)

    /** Whoever is in a [Story], behind one face: with a mask put on half way the same body is there twice. [last]: when they last had a hand in it. */
    class Part(val track: Track, val mask: Mask?, val last: Long)

    /** [scene] has no faces in it; [begin] is where it is worth looking first. */
    class Story(val scene: ScenePayload, val episodes: List<Episode>, val parts: List<Part>, val begin: Int)

    /**
     * What happened round [center] in the last [back] ticks, with the empty hours cut out: a few seconds before every
     * moment and a few after, the graver ones first while there is room. What [asker] did alone is no riddle to them.
     */
    fun story(level: ServerLevel, center: Vec3, radius: Double, back: Long, asker: UUID): Story? {
        val now = clock()
        fun others(m: Moment) = listOfNotNull(m.actor, m.victim).any { it.id != asker }
        val found = near(level, center, radius).filter { it.tick >= now - back && others(it) }
        val spans = ArrayList<LongRange>()
        // Somebody leaving the world is only the end of what they did before, and is told when it came soon after.
        val asides = found.filter { it.kind == Kind.LEFT }.mapNotNull { m ->
            found.lastOrNull { it.kind != Kind.LEFT && it.actor === m.actor && it.tick in m.tick - 200..m.tick }?.let { it.tick..minOf(now, m.tick + 10) }
        }
        val deeds = found.filter { it.kind != Kind.LEFT }.sortedWith(compareByDescending<Moment> { grave(it.kind) }.thenByDescending { it.tick }).map { m ->
            val dull = grave(m.kind) == 0
            m.tick - (if (dull) 30 else 60)..minOf(now, m.tick + if (dull) 40 else 100)
        }
        for (span in deeds + asides) {
            val all = join(spans + listOf(span))
            if (all.sumOf { it.last - it.first } > LONGEST) continue
            spans.clear()
            spans += all
        }
        if (spans.isEmpty()) return null
        var at = 0
        val episodes = spans.map { Episode(at, (it.last - it.first).toInt(), it.first).also { e -> at += e.length + PAUSE } }
        fun place(tick: Long): Int = episodes.firstOrNull { tick in it.from..it.from + it.length }?.let { it.start + (tick - it.from).toInt() } ?: -1
        val told = found.filter { place(it.tick) >= 0 }.takeLast(MOST_MOMENTS)

        val seen = LinkedHashMap<Pair<Track, Mask?>, MutableList<Frame>>()
        for (e in episodes) for ((track, frames) in passing(level, center, radius + ROUND, e.from, e.from + e.length)) for (f in frames) seen.getOrPut(track to track.maskAt(f.tick), ::ArrayList) += f
        val hands = HashMap<Pair<Track, Mask?>, Long>()
        for (m in told) if (m.kind != Kind.LEFT) for (who in listOfNotNull(m.actor, m.victim)) hands[who to who.maskAt(m.tick)] = m.tick
        val cast = seen.entries.sortedWith(compareByDescending<Map.Entry<Pair<Track, Mask?>, List<Frame>>> { it.key in hands }.thenByDescending { it.value.size }).take(MOST_ACTORS)
        val parts = cast.map { (who, frames) -> Part(who.first, who.second, hands[who] ?: frames.last().tick) }
        val actors = cast.map { (who, frames) -> actor(who.first, frames, center, null, ::place) }
        fun part(who: Track?, tick: Long): Int = if (who == null) -1 else parts.indexOfFirst { it.track === who && it.mask === who.maskAt(tick) }
        val moments = told.map { m -> ScenePayload.Moment(m.kind.ordinal, place(m.tick), m.at, part(m.actor, m.tick), part(m.victim, m.tick), m.block?.let(Block::getId) ?: 0, m.item, m.power.orEmpty()) }
        val first = told.filter { it.kind != Kind.LEFT }.maxWith(compareBy({ grave(it.kind) }, { it.tick }))
        val begin = (place(first.tick) - 50).coerceAtLeast(episodes.last { it.start <= place(first.tick) }.start)
        return Story(ScenePayload(center, radius.toFloat(), at - PAUSE, actors, moments), episodes, parts, begin)
    }

    private fun grave(kind: Kind): Int = when (kind) {
        Kind.DEATH -> 3
        Kind.TOOK, Kind.POWER -> 2
        Kind.HURT -> 1
        else -> 0
    }

    private fun join(spans: List<LongRange>): List<LongRange> {
        val out = ArrayList<LongRange>()
        for (span in spans.sortedBy { it.first }) {
            val last = out.lastOrNull()
            if (last != null && span.first <= last.last + PAUSE) out[out.size - 1] = last.first..maxOf(last.last, span.last) else out += span
        }
        return out
    }

    /** The way [part] left by: a step every so often, for [ticks] from the last thing they did here. */
    fun way(part: Part, ticks: Long): List<Pair<Vec3, Float>> {
        val out = ArrayList<Pair<Vec3, Float>>()
        for (f in part.track.between(part.last, part.last + ticks)) {
            if (f.marks and GROUNDED == 0 || f.marks and (UNSEEN or DEAD) != 0) continue
            val before = out.lastOrNull()?.first
            if (before != null && before.distanceTo(f.at) < STRIDE) continue
            val way = before?.let { f.at.subtract(it) }
            out += f.at to (way?.let { Math.toDegrees(Mth.atan2(-it.x, it.z)).toFloat() } ?: f.body)
        }
        // One who stood still has left nobody a trail.
        return if (out.size < 3) emptyList() else out.take(MOST_STEPS)
    }

    /** What others than [asker] took out of the container at [at], place by place, the latest last. */
    fun takenFrom(level: ServerLevel, at: BlockPos, asker: UUID): List<Moment> {
        val spot = Vec3.atCenterOf(at)
        return moments.filter { it.kind == Kind.TOOK && it.level == level.dimension() && it.at == spot && it.actor?.id != asker }
    }

    fun reset() {
        tracks.clear()
        gone.clear()
        moments.clear()
        watched.clear()
        opened.clear()
        touched.clear()
        setting.clear()
        washed.clear()
    }

    const val WINDOW = 20L * 60 * 20
    const val STEP = 2L
    const val CROUCHED = 1
    const val SWUNG = 2
    const val USING = 4
    const val DEAD = 8
    const val STRUCK = 16
    const val UNSEEN = 32
    const val GROUNDED = 64
    const val NOTHING = -1
    val SLOTS = listOf(EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND, EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)
    /** What a thing has inside it: heavy, and nobody else's to read. */
    private val INSIDES = listOf(DataComponents.CONTAINER, DataComponents.BUNDLE_CONTENTS, DataComponents.WRITTEN_BOOK_CONTENT, DataComponents.WRITABLE_BOOK_CONTENT, DataComponents.BLOCK_ENTITY_DATA)
    private const val MORTAL = 10
    private const val RUN = 300
    private const val MAX_THINGS = 120
    private const val CAPACITY = 4096
    private const val NEAR = 48.0
    private const val SWEEP = 100L
    private const val BRAWL = 20
    /** Between two episodes the casts fall and rise again. */
    private const val PAUSE = 16
    private const val LONGEST = 1800
    private const val MOST_MOMENTS = 200
    private const val MOST_ACTORS = 24
    private const val ROUND = 8.0
    private const val STRIDE = 0.8
    private const val MOST_STEPS = 400
}
