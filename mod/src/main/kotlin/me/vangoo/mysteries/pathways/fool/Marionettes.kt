package me.vangoo.mysteries.pathways.fool

import com.mojang.serialization.Codec
import me.vangoo.domain.PathwayBranding
import me.vangoo.domain.entities.Beyonder
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.BeyonderStatus
import me.vangoo.mysteries.creature.Creatures
import me.vangoo.mysteries.creature.Owners
import net.minecraft.world.entity.Entity
import me.vangoo.mysteries.entity.MarionetteEntity
import me.vangoo.mysteries.entity.ModEntities
import me.vangoo.mysteries.item.ModItems
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.ThreadSightPayload
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.minecraft.core.UUIDUtil
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.ai.goal.FloatGoal
import net.minecraft.world.item.component.ResolvableProfile
import net.minecraft.world.phys.Vec3
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Who is on whose threads: the whole of Fool Seq. 5 that is not an ability.
 *
 * ## Two kinds of puppet, and only one of them was ever killed
 *
 * The plugin converted **every** target the same way — 10 000 damage, then a Citizens NPC in its
 * place — because Citizens was the only body Spigot let it steer. Here a mob target is never
 * killed: it stays the mob it already was, minus the will to pick its own enemies ([seize]). Only
 * a player, whose body cannot be borrowed, leaves a [MarionetteEntity] behind ([convert]).
 *
 * So a puppet is a plain [LivingEntity] and the few places the two kinds differ branch on the
 * type. That branch buys real pathfinding for mobs, which an `Avatar` cannot have at all.
 *
 * Four files share the work: whose a puppet is, how it is taken and how it ends is here; what it has been told is
 * [PuppetErrands]; the Marionettist inside one is [WornPuppets]; their orders and their HUD are [MarionettistHands].
 *
 * ## The strand clock is the one thing on the wall clock
 *
 * Ten minutes out of control and the puppet dies — the plugin's rule, kept. Like `TheftRegistry`
 * and unlike everything else in the mod, it is measured in real time rather than ticks: a
 * countdown that pauses while the owner is offline would make "out of control" cost nothing.
 *
 * ## Death is where the Characteristic comes from
 *
 * Any death of a puppet made from a Beyonder condenses their Characteristic — stranded, killed by
 * a stranger, killed by its own master, or released. Thirty seconds of the power gathering itself
 * out of the corpse, then a core on the ground. That is why [MarionetteEntity.Capture] holds the
 * pathway and Sequence taken **at conversion**: by the time the puppet falls, the living original
 * is already one Sequence weaker (the Law of Convergence is permanent), and asking them what they
 * are would answer wrong.
 */
object Marionettes : Owners.Holder {

    /** Puppets by owner, in the order they were taken — the order the HUD row shows. */
    private val byOwner = ConcurrentHashMap<UUID, MutableList<LivingEntity>>()

    /** Which one the owner is commanding right now. */
    private val chosen = ConcurrentHashMap<UUID, UUID>()

    /**
     * A seized mob's owner, written with its chunk. Player-made puppets save their own
     * ([MarionetteEntity.ownerId]); a mob is vanilla's, so the mark rides on it as an attachment.
     * Lazy: Fabric registers attachments through a mixin, and unit tests have none.
     */
    private val PUPPET_OF: AttachmentType<UUID> by lazy {
        AttachmentRegistry.create(modId("puppet_of")) { it.persistent(UUIDUtil.CODEC) }
    }

    /**
     * When a puppet out of control dies, in wall-clock millis — on the puppet, so a restart or an
     * unloaded chunk does not wind the ten minutes back.
     */
    private val STRANDED_UNTIL: AttachmentType<Long> by lazy {
        AttachmentRegistry.create(modId("stranded_until")) { it.persistent(Codec.LONG) }
    }

    // ── Registry ────────────────────────────────────────────────────────────────

    fun of(ownerId: UUID): List<LivingEntity> =
        byOwner[ownerId]?.filter { it.isAlive } ?: emptyList()

    fun selected(ownerId: UUID): LivingEntity? {
        val puppets = of(ownerId)
        if (puppets.isEmpty()) return null
        val wanted = chosen[ownerId]
        return puppets.firstOrNull { it.uuid == wanted } ?: puppets.first().also { chosen[ownerId] = it.uuid }
    }

    /** Steps the selection [delta] places along the row, wrapping — the mouse wheel's whole job. */
    fun cycle(ownerId: UUID, delta: Int) {
        val puppets = of(ownerId)
        if (puppets.isEmpty()) return
        val at = puppets.indexOfFirst { it.uuid == chosen[ownerId] }.coerceAtLeast(0)
        val next = Math.floorMod(at + delta, puppets.size)
        chosen[ownerId] = puppets[next].uuid
    }

    fun select(ownerId: UUID, puppetId: UUID) {
        if (of(ownerId).any { it.uuid == puppetId }) chosen[ownerId] = puppetId
    }

    fun isPuppet(entity: LivingEntity): Boolean = byOwner.values.any { list -> list.any { it === entity } }

    // ── What Spirit Vision sees ─────────────────────────────────────────────────

    /** A grip being taken right now: the victim, whoever weaves it, and how far it has gone. */
    private class Weave(val victim: LivingEntity, val casterId: UUID, val grip: Float)

    private val weaves = ConcurrentHashMap<UUID, Weave>()

    /** Marionette Control reports its progress here, so every Marionettist nearby sees it. */
    fun weave(victim: LivingEntity, caster: ServerPlayer, grip: Float) {
        weaves[victim.uuid] = Weave(victim, caster.uuid, grip)
    }

    fun unweave(victimId: UUID) {
        weaves.remove(victimId)
    }

    /**
     * Every body in [level] that is on someone's threads, or getting there.
     *
     * A possessing owner holds the threads **from inside** the puppet they wear — the player is
     * hidden from everyone else then, so the puppet's id is the one other clients can find. The
     * worn puppet itself is left out: its threads would run from it to itself.
     */
    fun bonds(level: ServerLevel): List<ThreadSightPayload.Bond> {
        val held = byOwner.flatMap { (ownerId, puppets) ->
            val worn = WornPuppets.wornBy(ownerId)
            val holder = worn ?: AbilityServices.playerOf(ownerId)?.takeIf { it.level() === level }
            puppets.filter { it.isAlive && it.level() === level && it !== worn }
                .map { ThreadSightPayload.Bond(it.id, holder?.id ?: ThreadSightPayload.NO_HOLDER, 1f) }
        }
        val woven = weaves.values.filter { it.victim.isAlive && it.victim.level() === level }.map { weave ->
            val caster = AbilityServices.playerOf(weave.casterId)?.takeIf { it.level() === level }
            ThreadSightPayload.Bond(weave.victim.id, caster?.id ?: ThreadSightPayload.NO_HOLDER, weave.grip)
        }
        return held + woven
    }

    override fun ownerOf(body: Entity): UUID? =
        byOwner.entries.firstOrNull { (_, list) -> list.any { it === body } }?.key

    override fun isFoe(body: LivingEntity, owner: UUID, other: LivingEntity): Boolean = PuppetErrands.isFoe(body, owner, other)

    /** How many threads this Marionettist can hold at once: 1, 2 or 3 by mastery — the plugin's tiers. */
    fun limitFor(beyonder: Beyonder): Int = when {
        beyonder.mastery.value >= 100.0 -> 3
        beyonder.mastery.value >= 50.0 -> 2
        else -> 1
    }

    /** How far a thread reaches before it starts to fray: 100 blocks, 200 past half mastery. */
    fun controlRange(beyonder: Beyonder): Double = if (beyonder.mastery.value >= 50.0) 200.0 else 100.0

    /** Every Marionettist and all they hold, the fallen included until the next [sweep]. */
    internal fun eachRow(action: (UUID, List<LivingEntity>) -> Unit) = byOwner.forEach(action)

    /** Seconds until this one's thread snaps, or 0 while it holds. */
    internal fun strandSeconds(puppet: LivingEntity): Int =
        puppet.getAttached(STRANDED_UNTIL)?.let { ((it - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L).toInt() } ?: 0

    // ── Taking a body ───────────────────────────────────────────────────────────

    /** A mob goes on the threads without dying: its will goes ([tame]), its body stays. */
    fun seize(owner: ServerPlayer, mob: Mob) {
        tame(mob)
        // Nor what to pick up: whatever it holds is what it was seized with.
        mob.setCanPickUpLoot(false)
        mob.setPersistenceRequired()
        mob.setAttached(PUPPET_OF, owner.uuid)
        register(owner.uuid, mob)
    }

    /**
     * A player goes on the threads the only way a player can: their body dies and a puppet wearing
     * their face gets up in its place.
     *
     * Their things travel **into the puppet** and are cleared before the killing blow — the
     * plugin's own measured fix against duplicating the inventory, kept as it was.
     */
    fun convert(owner: ServerPlayer, victim: ServerPlayer): MarionetteEntity {
        val level = victim.level()
        val beyonder = AbilityServices.beyonders.of(victim.uuid)
        val capture = MarionetteEntity.Capture(
            victimId = victim.uuid,
            name = victim.gameProfile.name,
            pathway = beyonder?.pathway?.name,
            sequence = beyonder?.sequence?.level,
            // Slot for slot, empties included: the first nine are the hotbar the driver sees.
            inventory = victim.inventory.nonEquipmentItems.map { it.copy() },
        )

        val puppet = MarionetteEntity(ModEntities.MARIONETTE, level)
        puppet.snapTo(victim.x, victim.y, victim.z, victim.yRot, victim.xRot)
        puppet.setProfile(ResolvableProfile.createResolved(victim.gameProfile))
        puppet.inheritHealth(victim.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH), victim.health.toDouble())
        puppet.customName = Component.literal(capture.name)
        puppet.isCustomNameVisible = true
        puppet.capture = capture
        EquipmentSlot.entries.forEach { slot -> puppet.setItemSlot(slot, victim.getItemBySlot(slot).copy()) }

        victim.inventory.clearContent()
        level.addFreshEntity(puppet)
        register(owner.uuid, puppet)

        victim.kill(level)

        // The Law of Convergence, and it is permanent: the Characteristic has left the original
        // and now lives in the puppet. It comes back into the world only when the puppet falls.
        if (beyonder != null && beyonder.sequence.canDemote()) {
            beyonder.demote()
            AbilityServices.messaging.tell(
                victim.uuid,
                Component.literal("Вашу Характеристику вирвано в маріонетку. Послідовність ослабла до ${beyonder.sequence.level}"),
            )
            AbilityServices.beyonders.of(victim.uuid)?.let { BeyonderStatus.pushRoster(victim) }
        }
        return puppet
    }

    /**
     * A puppet back from disk — a loaded chunk or a restart. Goals are not saved, so a mob gets
     * its will back on load and loses it again here; the selection and orders are left alone.
     */
    private fun adopt(puppet: LivingEntity) {
        val ownerId = (puppet as? MarionetteEntity)?.takeIf { it.capture != null }?.ownerId
            ?: puppet.getAttached(PUPPET_OF)
            ?: return
        (puppet as? Mob)?.let {
            tame(it)
            // Saved mid-possession by a crash: a possession never survives a restart, its NoAI must not either.
            it.isNoAi = false
        }
        val puppets = byOwner.computeIfAbsent(ownerId) { mutableListOf() }
        if (puppets.none { it === puppet }) puppets += puppet
    }

    /**
     * Everything the mob did of its own accord is taken from it: choosing an enemy, wandering,
     * grazing, looking round, running from danger, its brain's whole day. It is left standing.
     *
     * What stays is how its body fights ([PuppetGoal.fights]), which wakes only when the threads
     * name a target, the creature engine's own goals (they already know an owned body has no will),
     * and the float that keeps it from drowning. [PuppetGoal] does all the rest. Goals are not saved,
     * so a mob that comes back from disk is tamed again in [adopt].
     */
    private fun tame(mob: Mob) {
        mob.targetSelector.removeAllGoals { true }
        mob.goalSelector.removeAllGoals { goal ->
            !(goal is FloatGoal || PuppetGoal.fights(goal) || goal.javaClass.packageName.startsWith(CREATURE_GOALS))
        }
        mob.brain.removeAllBehaviors()
        Creatures.aim(mob, null)
        mob.navigation.stop()
        mob.goalSelector.addGoal(PuppetGoal.PRIORITY, PuppetGoal(mob))
    }

    private fun register(ownerId: UUID, puppet: LivingEntity) {
        byOwner.computeIfAbsent(ownerId) { mutableListOf() } += puppet
        chosen[ownerId] = puppet.uuid
        PuppetErrands.forget(puppet.uuid)
        if (puppet is MarionetteEntity) puppet.ownerId = ownerId
    }

    // ── The clock ───────────────────────────────────────────────────────────────

    fun install() {
        PUPPET_OF
        STRANDED_UNTIL
        Owners.join(this)

        // The registry is rebuilt from the world: whatever loads with a mark rejoins its owner's
        // row, whatever unloads leaves it until it loads again.
        ServerEntityEvents.ENTITY_LOAD.register { entity, _ -> (entity as? LivingEntity)?.let(::adopt) }
        ServerEntityEvents.ENTITY_UNLOAD.register { entity, _ ->
            byOwner.values.forEach { list -> list.removeIf { it === entity } }
        }
        ModChannels.MARIONETTE_ORDER.receiveOnServer { payload, context -> MarionettistHands.handle(context.player(), payload) }

        ServerTickEvents.END_SERVER_TICK.register { server ->
            WornPuppets.steerPossessed()
            if (server.tickCount % DRIVE_PERIOD_TICKS == 0) PuppetErrands.drive()
            if (server.tickCount % TICKS_PER_SECOND == 0) sweep()
        }

        // A puppet falling is the only way a Characteristic ever comes back into the world.
        ServerLivingEntityEvents.AFTER_DEATH.register { entity, _ -> onDeath(entity) }

        // The Marionettist left the game: nobody is holding the threads, so every puppet starts
        // the same ten-minute clock a puppet out of range does. The rule is one. The possession
        // ends first, so the player is saved with their own things on.
        ServerPlayConnectionEvents.DISCONNECT.register { handler, _ ->
            val id = handler.player.uuid
            WornPuppets.eject(handler.player)
            of(id).forEach { strand(it) }
        }

        PuppetErrands.install()
        WornPuppets.install()
    }

    /** Once a second: who has drifted out of reach, and whose ten minutes have run out. */
    private fun sweep() {
        byOwner.forEach { (ownerId, puppets) ->
            puppets.removeIf { !it.isAlive }
            val owner = AbilityServices.playerOf(ownerId)
            val beyonder = AbilityServices.beyonders.of(ownerId)
            val range = beyonder?.let(::controlRange) ?: 0.0

            puppets.forEach { puppet ->
                val inReach = owner != null &&
                    owner.level() === puppet.level() &&
                    owner.distanceToSqr(puppet) <= range * range
                when {
                    inReach -> recover(puppet, owner)
                    else -> strand(puppet)
                }
            }

            val deadline = System.currentTimeMillis()
            puppets.filter { (it.getAttached(STRANDED_UNTIL) ?: Long.MAX_VALUE) <= deadline }
                .forEach { it.kill(it.level() as ServerLevel) }

            // The row of threads is redrawn on the same beat the numbers on it change: health,
            // distance and the strand countdown all move on their own, so there is nothing here
            // for a dirty flag to save.
            owner?.let(MarionettistHands::pushState)
        }
        byOwner.values.removeIf { it.isEmpty() }
    }

    private fun strand(puppet: LivingEntity) {
        if (puppet.hasAttached(STRANDED_UNTIL)) return
        puppet.setAttached(STRANDED_UNTIL, System.currentTimeMillis() + STRAND_MILLIS)
        ownerOf(puppet)?.let { ownerId ->
            AbilityServices.messaging.tell(
                ownerId,
                Component.literal("Нитка натягнулась до краю: ${nameOf(puppet)} поза зоною контролю. За десять хвилин вона обірветься."),
            )
        }
    }

    private fun recover(puppet: LivingEntity, owner: ServerPlayer?) {
        if (puppet.removeAttached(STRANDED_UNTIL) == null) return
        owner?.let {
            AbilityServices.messaging.tell(it, Component.literal("Нитка знову тримає: ${nameOf(puppet)}"))
        }
    }

    // ── Death and condensation ──────────────────────────────────────────────────

    /** Cutting the thread. The puppet does not walk away free — a body with no threads falls. */
    fun release(puppet: LivingEntity) {
        val level = puppet.level() as? ServerLevel ?: return
        puppet.kill(level)
    }

    private fun onDeath(puppet: LivingEntity) {
        if (WornPuppets.onDeath(puppet)) return

        val ownerId = ownerOf(puppet) ?: return
        val level = puppet.level() as? ServerLevel ?: return
        val where = puppet.position()

        byOwner[ownerId]?.removeIf { it === puppet }
        PuppetErrands.forget(puppet.uuid)
        if (WornPuppets.wornBy(ownerId) === puppet) {
            AbilityServices.playerOf(ownerId)?.let { WornPuppets.eject(it, Component.literal("Маріонетку розбито, вас викинуло у власне тіло")) }
        }

        val capture = (puppet as? MarionetteEntity)?.capture
        AbilityServices.messaging.tell(
            ownerId,
            Component.literal("Маріонетку ${capture?.name ?: nameOf(puppet)} знищено"),
        )
        // Its pockets and what it wore — the main hand is a copy of a pocket, so not that.
        val worn = if (capture != null) WornPuppets.WORN.map(puppet::getItemBySlot) else emptyList()
        (capture?.inventory.orEmpty() + worn).filterNot { it.isEmpty }.forEach { stack ->
            net.minecraft.world.entity.item.ItemEntity(level, where.x, where.y + 0.5, where.z, stack.copy()).also(level::addFreshEntity)
        }

        val pathway = capture?.pathway ?: return
        val sequence = capture.sequence ?: return
        condense(level, where, pathway, sequence)
    }

    /**
     * Thirty seconds of a power gathering itself out of a corpse, then a core on the ground.
     *
     * The wait is the point: a Characteristic is the scarcest thing in the game, and anyone who
     * saw the puppet fall has half a minute to reach the spot and take it. The plugin condensed
     * instantly, into an invulnerable drop — the invulnerability is kept, the instant is not.
     */
    private fun condense(level: ServerLevel, where: Vec3, pathway: String, sequence: Int) {
        val scheduling = AbilityServices.scheduling
        val core = where.add(0.0, CORE_HEIGHT, 0.0)
        spool(level, core, PathwayBranding.liquidOf(pathway), CONDENSE_TICKS)
        var ticks = 0
        lateinit var handle: me.vangoo.mysteries.schedule.TaskHandle
        handle = scheduling.every(CONDENSE_STEP_TICKS) {
            ticks += CONDENSE_STEP_TICKS
            val progress = ticks.toFloat() / CONDENSE_TICKS
            level.playSound(
                null, where.x, where.y, where.z, SoundEvents.AMETHYST_BLOCK_CHIME,
                SoundSource.AMBIENT, 0.7f, 0.5f + progress,
            )
            if (ticks < CONDENSE_TICKS) return@every

            handle.cancel()
            level.playSound(
                null, where.x, where.y, where.z, SoundEvents.BEACON_ACTIVATE, SoundSource.AMBIENT, 1.2f, 0.6f,
            )
            // The ball closes on it: no word needed, the core is lying there.
            val item = net.minecraft.world.entity.item.ItemEntity(
                level, core.x, core.y, core.z, ModItems.characteristicOf(pathway, sequence),
            )
            // The scarcest thing in the game does not burn away in a lava pool it happened to fall in.
            item.setUnlimitedLifetime()
            item.isInvulnerable = true
            item.setDeltaMovement(Vec3.ZERO)
            level.addFreshEntity(item)
        }
    }

    fun nameOf(puppet: LivingEntity): String =
        (puppet as? MarionetteEntity)?.capture?.name ?: puppet.name.string

    /** Server shutdown or a fresh world. The puppets themselves are on disk and rejoin on load. */
    fun reset() {
        byOwner.clear()
        chosen.clear()
        weaves.clear()
        PuppetErrands.reset()
        WornPuppets.reset()
        MarionettistHands.reset()
    }

    /** Ten minutes, on the wall clock. See the class comment. */
    private const val STRAND_MILLIS = 10L * 60L * 1000L

    private const val CONDENSE_TICKS = 30 * TICKS_PER_SECOND
    /** The chime rises once a second while the ball winds. */
    private const val CONDENSE_STEP_TICKS = TICKS_PER_SECOND
    private const val CORE_HEIGHT = 0.6

    /** How often the longer errands are turned into moves. */
    private const val DRIVE_PERIOD_TICKS = 5

    /** The creature engine's goals: kept on a seized creature, they already know it has no will. */
    private const val CREATURE_GOALS = "me.vangoo.mysteries.creature"
}
