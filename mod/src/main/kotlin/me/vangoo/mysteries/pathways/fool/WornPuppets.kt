package me.vangoo.mysteries.pathways.fool

import me.vangoo.domain.entities.Beyonder
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.SelectiveVisibility
import me.vangoo.mysteries.ability.context.Fizzle
import me.vangoo.mysteries.ability.grantAttribute
import me.vangoo.mysteries.ability.modifierId
import me.vangoo.mysteries.ability.revokeAttribute
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.BeyonderStatus
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.entity.MarionetteEntity
import me.vangoo.mysteries.entity.ModEntities
import me.vangoo.mysteries.net.payload.AbilityRosterPayload
import me.vangoo.mysteries.pathways.ModPathways
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.minecraft.core.registries.Registries
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.component.ResolvableProfile
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * A Marionettist inside one of their puppets: how they get in ([possess]) and out ([eject]), and all that is different
 * about a player while they wear somebody else's body.
 */
object WornPuppets {

    private val possessions = ConcurrentHashMap<UUID, Possession>()

    /**
     * A Marionettist inside one of their puppets.
     *
     * @property vessel the body left standing — a stand-in in the player's face, see [possess]
     */
    private class Possession(
        val puppet: LivingEntity,
        val vessel: MarionetteEntity,
        /** The victim's powers, lent for as long as the driver stays inside. */
        val borrowed: List<AbilityIdentity>,
    )

    /** Owners whose puppet broke under them this tick, ejected on the next [steerPossessed]. */
    private val broken = ConcurrentHashMap.newKeySet<UUID>()

    /** Set while a blow on a possessed puppet is being passed to its driver. */
    private var forwarding = false

    fun isPossessing(ownerId: UUID): Boolean = possessions.containsKey(ownerId)

    /** The puppet [ownerId] is inside of right now. */
    fun wornBy(ownerId: UUID): LivingEntity? = possessions[ownerId]?.puppet

    /** The body [ownerId] left standing to go into a puppet. */
    internal fun vesselOf(ownerId: UUID): MarionetteEntity? = possessions[ownerId]?.vessel

    /**
     * The Marionettist steps into a puppet: **they** go where it stands and walk as it, and a
     * vessel in their own face stays where they were.
     *
     * ## Why the player moves, and not the camera
     *
     * The first two versions left the player home and put the camera in the puppet
     * (`setCamera`). Vanilla fought that on every front, because half the client assumes the
     * camera **is** a player: the hand, the run's FOV and bob, the hotbar, the hearts and the
     * block outline all switch off for any other camera, the server snaps the player to the
     * camera every tick anyway, and a sneak hands the camera back without asking. Each of those
     * was a patch of its own. With the player inside, every one of them is simply vanilla.
     *
     * So, for as long as the possession lasts:
     * - the player stands in the puppet's place, hidden from everyone else; the puppet follows
     *   the player every tick ([steerPossessed]) and is what others see and strike — a blow on
     *   it is passed to the player ([ALLOW_DAMAGE] below);
     * - the puppet's things and health **are** the player's: its inventory is loaded in and its
     *   hit points become theirs (a transient max-health modifier). A player's "death" here is
     *   the puppet breaking ([broken]), never the player dying;
     * - the player's own things, health and place wait in a persistent attachment ([BodyStash]),
     *   so a crash mid-possession gives them back on the next join ([restoreStashed]);
     * - the body left behind is a [MarionetteEntity] vessel with the player's own health and
     *   armour: it is seen, pushed and struck like anyone, and if it falls, the player dies.
     *
     * The client adds one thing only: the local player is drawn in the puppet's skin, first
     * person arm included (`AbstractClientPlayerSkinMixin`).
     */
    fun possess(owner: ServerPlayer, puppet: LivingEntity) {
        val level = owner.level()
        val inventory = owner.inventory

        owner.setAttached(
            BodyStash.TYPE,
            BodyStash(
                items = (0 until inventory.containerSize).map { inventory.getItem(it).copy() },
                health = owner.health,
                x = owner.x, y = owner.y, z = owner.z,
                yaw = owner.yRot, pitch = owner.xRot,
                dimension = level.dimension().identifier(),
            ),
        )

        val vessel = MarionetteEntity(ModEntities.MARIONETTE, level)
        vessel.snapTo(owner.x, owner.y, owner.z, owner.yRot, owner.xRot)
        vessel.setProfile(ResolvableProfile.createResolved(owner.gameProfile))
        vessel.inheritHealth(owner.maxHealth.toDouble(), owner.health.toDouble())
        vessel.customName = owner.name
        vessel.isCustomNameVisible = true
        vessel.vesselOf = owner.uuid
        EquipmentSlot.entries.forEach { slot -> vessel.setItemSlot(slot, owner.getItemBySlot(slot).copy()) }
        level.addFreshEntity(vessel)

        // Into the puppet's things. The main hand of a player-made puppet is a copy of one of
        // its hotbar slots, so only the armour and the off hand come from its equipment.
        (0 until inventory.containerSize).forEach { inventory.setItem(it, ItemStack.EMPTY) }
        (puppet as? MarionetteEntity)?.capture?.inventory?.forEachIndexed { slot, stack ->
            if (slot < MAIN_SLOTS) inventory.setItem(slot, stack.copy())
        }
        WORN.forEach { slot -> owner.setItemSlot(slot, puppet.getItemBySlot(slot).copy()) }
        if (puppet !is MarionetteEntity) owner.setItemSlot(EquipmentSlot.MAINHAND, puppet.mainHandItem.copy())

        owner.grantAttribute(Attributes.MAX_HEALTH, BORROWED_HEALTH, (puppet.maxHealth - owner.maxHealth).toDouble())
        owner.health = puppet.health

        (puppet as? MarionetteEntity)?.driverId = owner.uuid
        (puppet as? Mob)?.isNoAi = true
        owner.teleportTo(level, puppet.x, puppet.y, puppet.z, emptySet(), puppet.yRot, puppet.xRot, true)
        level.players().filter { it !== owner }.forEach { SelectiveVisibility.hide(owner, it) }

        possessions[owner.uuid] = Possession(puppet, vessel, lend(owner, puppet))
        pull(level, vessel, puppet, driver = owner)
        BeyonderStatus.pushRoster(owner)
        MarionettistHands.pushState(owner)
    }

    /**
     * The victim's powers, for as long as the driver is wearing their body.
     *
     * This is what the Law of Convergence is **for**: the Characteristic did not evaporate when it
     * left its owner, it moved into the puppet, and whoever is inside the puppet is holding it.
     * The seam already exists — `Beyonder.grantOffPathway` is what Error's theft casts through —
     * so nothing new is needed to make somebody else's Sequence castable.
     *
     * A power the driver already has of their own is not lent and, crucially, not taken back on
     * the way out: only what this possession actually added is recorded.
     */
    private fun lend(owner: ServerPlayer, puppet: LivingEntity): List<AbilityIdentity> {
        val capture = (puppet as? MarionetteEntity)?.capture ?: return emptyList()
        val pathway = capture.pathway?.let(ModPathways::byName) ?: return emptyList()
        val sequence = capture.sequence ?: return emptyList()
        val beyonder = AbilityServices.beyonders.of(owner.uuid) ?: return emptyList()

        val lent = Sequence(sequence).getAllSequencesUpToCurrent()
            .flatMap(pathway::abilitiesFor)
            .filter { beyonder.grantOffPathway(it) }
            .map { it.identity }

        if (lent.isNotEmpty()) {
            AbilityServices.passives.activate(owner)
            AbilityServices.messaging.tell(
                owner,
                Component.literal("Крізь це тіло вам відкрились сили ${capture.name}: ${lent.size}"),
            )
        }
        return lent
    }

    /**
     * Back into one's own body: the puppet stays where it stands, the threads stay tied.
     *
     * The single way out, whatever caused it — a recast, a broken puppet, a fallen body, leaving
     * the game, the server stopping — so the puppet's things, the lent powers and the player's
     * own inventory are always put right here and nowhere else.
     */
    fun eject(owner: ServerPlayer, reason: Component? = null) {
        val possession = possessions.remove(owner.uuid) ?: return
        // Out in the very tick it broke: the mark must not wait for the next possession.
        broken -= owner.uuid
        val puppet = possession.puppet
        val vessel = possession.vessel

        handBack(owner, puppet)
        puppet.health = owner.health.coerceAtMost(puppet.maxHealth)
        (puppet as? MarionetteEntity)?.driverId = null
        (puppet as? Mob)?.isNoAi = false
        owner.revokeAttribute(Attributes.MAX_HEALTH, BORROWED_HEALTH)

        // The borrowed powers go back with the body. Only what this possession lent is taken —
        // a power the driver owns in their own right was never on the list — and anything still
        // running from one of them is stopped, or it would outlive the body it came from.
        val beyonder = AbilityServices.beyonders.of(owner.uuid)
        possession.borrowed.forEach {
            AbilityServices.scheduling.stop(owner.uuid, it)
            beyonder?.remove(it)
        }
        if (possession.borrowed.isNotEmpty()) AbilityServices.passives.refresh(owner)

        val stash = owner.getAttached(BodyStash.TYPE)
        if (stash != null) {
            restore(owner, stash, vessel.health, vessel.x, vessel.y, vessel.z, vessel.yRot, vessel.xRot)
        }
        vessel.discard()

        owner.level().players().filter { it !== owner }.forEach { SelectiveVisibility.show(owner, it) }
        if (puppet !is MarionetteEntity && puppet.isAlive) SelectiveVisibility.show(puppet, owner)
        pull(owner.level(), owner, puppet)
        reason?.let { AbilityServices.messaging.hint(owner, it, Fizzle.NONE) }
        BeyonderStatus.pushRoster(owner)
        MarionettistHands.pushState(owner)
    }

    /** What the player carried as the puppet goes back into the puppet. */
    private fun handBack(owner: ServerPlayer, puppet: LivingEntity) {
        val inventory = owner.inventory
        (WORN + EquipmentSlot.MAINHAND).forEach { slot -> puppet.setItemSlot(slot, owner.getItemBySlot(slot).copy()) }
        val capture = (puppet as? MarionetteEntity)?.capture
        if (capture != null) {
            capture.inventory = (0 until MAIN_SLOTS).map { inventory.getItem(it).copy() }
            return
        }
        // A beast has hands and armour and nothing else: whatever else was picked up falls.
        val level = puppet.level() as? ServerLevel ?: return
        (0 until MAIN_SLOTS).filter { it != inventory.selectedSlot }.map(inventory::getItem).filterNot { it.isEmpty }
            .forEach { stack ->
                net.minecraft.world.entity.item.ItemEntity(level, puppet.x, puppet.y + 0.5, puppet.z, stack.copy())
                    .also(level::addFreshEntity)
            }
    }

    /** The player's own things, health and place, out of the stash — which is then cleared. */
    private fun restore(
        owner: ServerPlayer,
        stash: BodyStash,
        health: Float,
        x: Double, y: Double, z: Double,
        yaw: Float, pitch: Float,
    ) {
        val inventory = owner.inventory
        (0 until inventory.containerSize).forEach { slot ->
            inventory.setItem(slot, stash.items.getOrNull(slot)?.copy() ?: ItemStack.EMPTY)
        }
        val server = owner.level().server
        val level = server.getLevel(ResourceKey.create(Registries.DIMENSION, stash.dimension)) ?: owner.level()
        owner.teleportTo(level, x, y, z, emptySet(), yaw, pitch, true)
        owner.health = health.coerceIn(1f, owner.maxHealth)
        owner.removeAttached(BodyStash.TYPE)
    }

    /**
     * A join with a stash still attached: the server went down mid-possession. The vessel did not
     * survive it (it is never saved) and the puppet came back driverless, so the player simply gets
     * their own back.
     */
    private fun restoreStashed(owner: ServerPlayer) {
        val stash = owner.getAttached(BodyStash.TYPE) ?: return
        owner.revokeAttribute(Attributes.MAX_HEALTH, BORROWED_HEALTH)
        restore(owner, stash, stash.health, stash.x, stash.y, stash.z, stash.yaw, stash.pitch)
    }

    // ── What a possession changes about the world ───────────────────────────────

    internal fun install() {
        BodyStash.register()

        // The ability book heads the list with the pathway the lent powers come from.
        BeyonderStatus.wornBody = { ownerId ->
            (possessions[ownerId]?.puppet as? MarionetteEntity)?.capture?.let { capture ->
                val pathway = capture.pathway ?: return@let null
                val sequence = capture.sequence ?: return@let null
                AbilityRosterPayload.Worn(pathway, Sequence(sequence))
            }
        }

        // Inside a puppet one speaks with its mouth. Chat resolves the speaker's name from the
        // real profile on the server, so the line is refused and said again under the puppet's
        // name — `Disguise`'s own move. Registered before `Disguise.install`, and Fabric's ALLOW
        // events stop at the first refusal, so a possession outranks a mask worn underneath it.
        ServerMessageEvents.ALLOW_CHAT_MESSAGE.register { message, sender, _ ->
            val puppet = possessions[sender.uuid]?.puppet ?: return@register true
            sender.level().server.playerList.broadcastSystemMessage(
                Component.translatable("chat.type.text", Component.literal(Marionettes.nameOf(puppet)), message.decoratedContent()),
                false,
            )
            false
        }

        // Ready Fabric hooks for everything a possession changes about damage; no mixin.
        //
        // A blow on a possessed puppet is a blow on its driver, who stands inside it: the puppet
        // itself only follows. Passed on with the attacker's own source, so kills are credited.
        ServerLivingEntityEvents.ALLOW_DAMAGE.register { entity, source, amount ->
            if (forwarding) return@register true
            val driver = possessions.entries.firstOrNull { it.value.puppet === entity }?.key?.let(AbilityServices::playerOf)
                ?: return@register true
            forwarding = true
            try {
                driver.hurtServer(driver.level(), source, amount)
            } finally {
                forwarding = false
            }
            false
        }

        // The driver's hit points are the puppet's while inside it, so running out of them breaks
        // the puppet, not the player: they are thrown back into their own body instead of dying.
        ServerLivingEntityEvents.ALLOW_DEATH.register { entity, _, _ ->
            if (entity !is ServerPlayer || !isPossessing(entity.uuid)) return@register true
            entity.health = 1f
            broken += entity.uuid
            false
        }

        // The driver cannot see their own body being struck, so they hear it.
        ServerLivingEntityEvents.AFTER_DAMAGE.register { entity, _, _, taken, _ ->
            val owner = (entity as? MarionetteEntity)?.vesselOf?.let(AbilityServices::playerOf) ?: return@register
            if (taken <= 0f) return@register
            // From where the body stands: the direction is the whole message.
            privateSound(owner, entity.position(), ModSounds.HEARTBEAT, 1.4f, 0.7f)
        }

        // A crash mid-possession: the stash is still on the player, and it goes back first thing.
        ServerPlayConnectionEvents.JOIN.register { handler, _, _ -> restoreStashed(handler.player) }

        // Before the player list is saved, not after.
        ServerLifecycleEvents.SERVER_STOPPING.register { server ->
            possessions.keys.toList().forEach { id -> server.playerList.getPlayer(id)?.let { eject(it) } }
        }
    }

    /**
     * Every tick: the puppet follows its driver, wears what they hold and moves as they move.
     *
     * The driver is the one walking (see [possess]); the puppet is what everyone else sees, so it
     * copies position, look, pose, sprint, swing and equipment. The player is hidden from everyone
     * else each tick, which also catches anyone who walked into range since. The driver's own
     * client keeps the puppet (it needs its face for the skin) and simply neither draws nor aims at
     * it — see [MarionetteEntity.hiddenForDriver].
     */
    internal fun steerPossessed() {
        possessions.forEach { (ownerId, possession) ->
            val owner = AbilityServices.playerOf(ownerId) ?: return@forEach
            val puppet = possession.puppet
            if (broken.remove(ownerId)) {
                eject(owner, Component.literal("Маріонетку розбито, вас викинуло у власне тіло"))
                Marionettes.release(puppet)
                return@forEach
            }
            if (!puppet.isAlive) {
                eject(owner, Component.literal("Маріонетку розбито, вас викинуло у власне тіло"))
                return@forEach
            }
            if (owner.level() !== puppet.level()) {
                eject(owner, Component.literal("Нитка не тягнеться в інший світ"))
                return@forEach
            }

            puppet.snapTo(owner.x, owner.y, owner.z, owner.yRot, owner.xRot)
            puppet.yHeadRot = owner.yHeadRot
            puppet.yBodyRot = owner.yBodyRot
            puppet.pose = owner.pose
            puppet.isShiftKeyDown = owner.isShiftKeyDown
            puppet.isSprinting = owner.isSprinting
            if (owner.swinging && !puppet.swinging) puppet.swing(owner.swingingArm ?: InteractionHand.MAIN_HAND)
            EquipmentSlot.entries.forEach { slot ->
                val worn = owner.getItemBySlot(slot)
                if (!ItemStack.matches(puppet.getItemBySlot(slot), worn)) puppet.setItemSlot(slot, worn.copy())
            }
            puppet.health = owner.health.coerceIn(0.5f, puppet.maxHealth)

            owner.level().players().forEach { if (it !== owner) SelectiveVisibility.hide(owner, it) }
            // A beast has no face to lend and no flag of ours to hide behind: just take it off
            // the driver's client for the duration.
            if (puppet !is MarionetteEntity) SelectiveVisibility.hide(puppet, owner)
        }
    }

    /**
     * Death reaching a possession from either end. True when it was the body left behind that fell: that death is the
     * player's own, and no puppet's.
     */
    internal fun onDeath(fallen: LivingEntity): Boolean {
        // The body fell while its owner was away in a puppet. Nothing saves them — that is the
        // whole price of possession — so they are put back into it and die there, where their
        // own things drop.
        val bodyOf = (fallen as? MarionetteEntity)?.vesselOf?.let(AbilityServices::playerOf)
        if (bodyOf != null && possessions[bodyOf.uuid]?.vessel === fallen) {
            eject(bodyOf, Component.literal("Ваше тіло загинуло, поки вас у ньому не було"))
            bodyOf.kill(bodyOf.level())
            return true
        }
        // Anything that killed the player past `ALLOW_DEATH`: the possession ends all the same.
        if (fallen is ServerPlayer && isPossessing(fallen.uuid)) eject(fallen)
        return false
    }

    internal fun reset() {
        possessions.clear()
        broken.clear()
    }

    /** The player inventory's main part: hotbar plus the three rows above it. */
    private const val MAIN_SLOTS = 36

    /** What a body wears, as opposed to what it carries. */
    internal val WORN = listOf(
        EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.OFFHAND,
    )

    /** The driver's max health, stretched or shrunk to the puppet's while inside it. */
    private val BORROWED_HEALTH = modifierId("fool_marionette_possession", "max_health")
}
