package me.vangoo.mysteries.pathways.whitetower

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import me.vangoo.mysteries.creature.Creatures
import me.vangoo.mysteries.event.AbilityCast
import me.vangoo.mysteries.event.CreatureCast
import me.vangoo.mysteries.pathways.common.Notebook
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents
import net.fabricmc.fabric.api.event.player.UseBlockCallback
import net.minecraft.core.BlockPos
import net.minecraft.resources.ResourceKey
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.util.Mth
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityType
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
 * bytes, so ten minutes of twenty players is a couple of megabytes, and the scene can be walked from one moment to the next
 * and out of the door after whoever left. Villagers and Beyonder creatures are kept only while a player is near them.
 */
object Scenes {

    enum class Kind { HURT, DEATH, BROKE, PLACED, TOOK, POWER }

    /** One thing that happened, at [at]: who did it, to whom, and with what. */
    class Moment(
        val kind: Kind, val tick: Long, val level: ResourceKey<Level>, val at: Vec3, val actor: Track?, val victim: Track? = null,
        val block: BlockState? = null, val item: ItemStack = ItemStack.EMPTY, val power: String? = null,
    )

    /** The way of one body through one world, [STEP] ticks from frame to frame; a gap is a break in [starts]. */
    class Track(val id: UUID, val type: EntityType<*>, val name: String, val face: ResolvableProfile?, val level: ResourceKey<Level>) {
        private val runs = ArrayDeque<Run>()
        /** Everything it ever held or wore while it was watched; frames only point here. */
        val things = ArrayList<ItemStack>()
        private var last = -1L

        val isEmpty: Boolean get() = runs.isEmpty()
        val frames: Int get() = runs.sumOf { it.size }

        internal fun add(body: LivingEntity, tick: Long) {
            val run = runs.peekLast()?.takeIf { it.size < RUN && last == tick - STEP } ?: Run(tick, body.position()).also(runs::addLast)
            run.add(body, ::thing)
            last = tick
        }

        internal fun forget(before: Long) {
            while (runs.isNotEmpty() && runs.first.end < before) runs.removeFirst()
        }

        private fun thing(stack: ItemStack): Int {
            if (stack.isEmpty) return NOTHING
            // The one in hand is nearly always the one it was a moment ago.
            for (i in things.indices.reversed()) if (ItemStack.isSameItemSameComponents(things[i], stack)) return i
            if (things.size >= MAX_THINGS) return NOTHING
            things += stack.copyWithCount(1)
            return things.size - 1
        }

        /** Every frame from [from] to [to], oldest first. */
        fun between(from: Long, to: Long): List<Frame> = runs.filter { it.end >= from && it.start <= to }.flatMap { it.between(from, to) }
    }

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

    private class Opened(val menu: AbstractContainerMenu, val at: BlockPos, val held: Map<Item, Int>, val own: Map<Item, Int>)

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
            val held = count(open.menu, own = false)
            val own = count(player)
            for ((item, had) in open.held) {
                val lost = had - (held[item] ?: 0)
                val got = (own[item] ?: 0) - (open.own[item] ?: 0)
                val n = minOf(lost, got)
                if (n > 0) add(Moment(Kind.TOOK, now, player.level().dimension(), Vec3.atCenterOf(open.at), trackOf(player), item = ItemStack(item, n)))
            }
        }
        val at = touched[player.uuid] ?: return
        if (menu !== player.inventoryMenu && menu.slots.any { it.container !is Inventory }) opened[player.uuid] = Opened(menu, at, count(menu, own = false), count(player))
    }

    private fun count(menu: AbstractContainerMenu, own: Boolean): Map<Item, Int> =
        menu.slots.filter { (it.container is Inventory) == own && it.hasItem() }.groupingBy { it.item.item }.fold(0) { n, slot -> n + slot.item.count }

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
        tracks[body.uuid]?.let { if (it.level == level) return it else gone.addLast(it) }
        val face = (body as? ServerPlayer)?.let { ResolvableProfile.createResolved(it.gameProfile) }
        return Track(body.uuid, body.type, body.name.string, face, level).also { tracks[body.uuid] = it }
    }

    private fun worthWatching(body: LivingEntity): Boolean = body is AbstractVillager || Creatures.isCreature(body)

    /** The moments round [center], oldest first. */
    fun near(level: ServerLevel, center: Vec3, radius: Double): List<Moment> =
        moments.filter { it.level == level.dimension() && it.at.distanceToSqr(center) <= radius * radius }

    /** Everyone whose way led through the place between [from] and [to]. */
    fun passing(level: ServerLevel, center: Vec3, radius: Double, from: Long, to: Long): Map<Track, List<Frame>> =
        (gone + tracks.values).filter { it.level == level.dimension() }.associateWith { track ->
            track.between(from, to).filter { it.at.distanceToSqr(center) <= radius * radius }
        }.filterValues { it.isNotEmpty() }

    /** The last [back] ticks round [center], as the client is told them, without [asker]: a cast of oneself stands in one's own eyes. */
    fun payload(level: ServerLevel, center: Vec3, radius: Double, back: Long, asker: UUID? = null): ScenePayload =
        payload(level, center, radius, clock() - back, clock(), asker).first

    /** The same for the time between [from] and [now]; beside it, whose way each of its actors is. */
    fun payload(level: ServerLevel, center: Vec3, radius: Double, from: Long, now: Long, asker: UUID?): Pair<ScenePayload, List<UUID>> {
        val seen = passing(level, center, radius, from, now).filterKeys { it.id != asker }
            // A client reads no more than this many; in a crowd those stay who were here longest.
            .entries.sortedByDescending { it.value.size }.take(ScenePayload.MAX_ACTORS).associate { it.key to it.value }
        val places = seen.keys.withIndex().associate { (i, track) -> track to i }
        val actors = seen.map { (track, frames) ->
            val at = ShortArray(frames.size * 3)
            val rest = ByteArray(frames.size * ScenePayload.REST)
            for ((n, f) in frames.withIndex()) {
                val rel = f.at.subtract(center).scale(ScenePayload.FINE)
                at[n * 3] = rel.x.toInt().toShort(); at[n * 3 + 1] = rel.y.toInt().toShort(); at[n * 3 + 2] = rel.z.toInt().toShort()
                rest[n * ScenePayload.REST] = Mth.packDegrees(f.body)
                rest[n * ScenePayload.REST + 1] = Mth.packDegrees(f.head)
                rest[n * ScenePayload.REST + 2] = Mth.packDegrees(f.pitch)
                rest[n * ScenePayload.REST + 3] = f.marks.toByte()
                f.things.copyInto(rest, n * ScenePayload.REST + 4)
            }
            ScenePayload.Actor(track.type, Optional.ofNullable(track.face), track.things.toList(), IntArray(frames.size) { (frames[it].tick - from).toInt() }, at, rest)
        }
        val told = near(level, center, radius).filter { it.tick in from..now }.takeLast(256).map { m ->
            ScenePayload.Moment(m.kind.ordinal, (m.tick - from).toInt(), m.at, places[m.actor] ?: -1, places[m.victim] ?: -1, m.block?.let(Block::getId) ?: 0, m.item)
        }
        return ScenePayload(center, radius.toFloat(), (now - from).toInt(), actors, told) to seen.keys.map { it.id }
    }

    fun reset() {
        tracks.clear()
        gone.clear()
        moments.clear()
        watched.clear()
        opened.clear()
        touched.clear()
        setting.clear()
    }

    const val WINDOW = 10L * 60 * 20
    const val STEP = 2L
    const val CROUCHED = 1
    const val SWUNG = 2
    const val USING = 4
    const val DEAD = 8
    const val STRUCK = 16
    const val NOTHING = -1
    val SLOTS = listOf(EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND, EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)
    private const val RUN = 300
    private const val MAX_THINGS = 120
    private const val CAPACITY = 4096
    private const val NEAR = 48.0
    private const val SWEEP = 100L
    private const val BRAWL = 20
}
