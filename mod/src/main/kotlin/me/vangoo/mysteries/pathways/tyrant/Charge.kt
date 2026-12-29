package me.vangoo.mysteries.pathways.tyrant

import me.vangoo.mysteries.ability.Potency
import me.vangoo.mysteries.modId
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentSyncPredicate
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.damagesource.DamageTypes
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.entity.projectile.arrow.AbstractArrow
import net.minecraft.world.entity.projectile.arrow.ThrownTrident
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.ProjectileWeaponItem
import net.minecraft.world.item.TridentItem
import java.util.UUID

/**
 * Lightning let into what the hand holds (Tyrant, Seq. 5). What becomes of it is the thing's own business: a blade or a fist gives
 * it away blow by blow, a string lays it all into one arrow, a trident carries it to where it lands.
 */
object Charge {

    enum class Into {
        /** Anything one strikes with. */
        HAND,
        BOW,
        TRIDENT;

        companion object {
            fun of(thing: ItemStack): Into = when (thing.item) {
                is ProjectileWeaponItem -> BOW
                is TridentItem -> TRIDENT
                else -> HAND
            }
        }
    }

    /** Synced to everybody: sparks run over it for all to see. */
    private val HELD: AttachmentType<Int> by lazy {
        AttachmentRegistry.create(modId("charge")) { it.syncWith(ByteBufCodecs.VAR_INT, AttachmentSyncPredicate.all()) }
    }

    /** [left] discharges in [into], of [harm] each. */
    class Held(val into: Into, val thing: Item, val harm: Float, var left: Int) { internal var struck = -1 }

    private class Flight(val trident: ThrownTrident, val by: ServerPlayer, val harm: Float) { var age = 0 }

    private val held = HashMap<UUID, Held>()
    private val flights = ArrayList<Flight>()

    fun install() {
        HELD
        ServerLivingEntityEvents.AFTER_DAMAGE.register { victim, source, _, taken, blocked -> if (!blocked && taken > 0f && source.`is`(DamageTypes.PLAYER_ATTACK)) blow(victim, source.directEntity) }
        ServerLivingEntityEvents.AFTER_DEATH.register { victim, source -> if (source.`is`(DamageTypes.PLAYER_ATTACK)) blow(victim, source.directEntity) }
    }

    fun reset() {
        held.clear()
        flights.clear()
    }

    /** What the lightning on [body] sits in, or `null`: there is none. */
    fun of(body: Entity): Into? = body.getAttached(HELD)?.let(Into.entries::getOrNull)

    fun lay(player: ServerPlayer, harm: Float, count: Int): Held {
        val thing = player.mainHandItem
        val into = Into.of(thing)
        // The events that spend it know nothing of whose copy it is.
        val mine = Held(into, thing.item, harm * Potency.share.toFloat(), if (into == Into.HAND) count else 1)
        held[player.uuid] = mine
        player.setAttached(HELD, into.ordinal)
        return mine
    }

    /** It is spent, or has run out into the air. */
    fun lift(owner: UUID, what: Held, player: ServerPlayer?) {
        if (held[owner] !== what) return
        held.remove(owner)
        player?.removeAttached(HELD)
    }

    /** One discharge of it, if it sits in [into] and that is what the hand holds now. */
    private fun spend(player: ServerPlayer, into: Into): Held? {
        val mine = held[player.uuid]?.takeIf { it.into == into && it.left > 0 && (into == Into.BOW || player.mainHandItem.`is`(it.thing) || into == Into.TRIDENT) } ?: return null
        val now = player.level().server.tickCount
        // A sweep that meets three is one blow.
        if (mine.struck == now) return null
        mine.struck = now
        mine.left--
        return mine
    }

    private fun blow(victim: LivingEntity, by: Entity?) {
        val player = by as? ServerPlayer ?: return
        val mine = spend(player, Into.HAND) ?: return
        Thunder.discharge(player, player.level(), victim.boundingBox.center, listOf(victim), mine.harm, stun = STUN)
        val at = victim.position()
        player.level().playSound(null, at.x, at.y + 1, at.z, me.vangoo.mysteries.effect.ModSounds.CHARGE_STRIKES, net.minecraft.sounds.SoundSource.PLAYERS, 1f, 0.9f + 0.2f * player.random.nextFloat())
    }

    fun launched(thing: Projectile) {
        val player = thing.owner as? ServerPlayer ?: return
        if (thing is ThrownTrident) flights += Flight(thing, player, (spend(player, Into.TRIDENT) ?: return).harm)
        // What a half-drawn string lets go of carries as much less.
        else if (thing is AbstractArrow) Thunder.shaft(player, thing, (spend(player, Into.BOW) ?: return).harm * (thing.deltaMovement.length() / FULL_DRAW).coerceIn(0.3, 1.0).toFloat())
    }

    fun tick() = flights.removeIf { one ->
        val thing = one.trident
        if (thing.isRemoved || !one.by.isAlive || one.by.level() !== thing.level() || ++one.age > LONGEST) return@removeIf true
        // It has met something: a wall stops it, a body all but stops it.
        if (one.age < 2 || thing.deltaMovement.length() > STOPPED) return@removeIf false
        val mark = thing.level().getEntitiesOfClass(LivingEntity::class.java, thing.boundingBox.inflate(1.4)) { it !== one.by && it.isAlive && !it.isSpectator }.minByOrNull { it.distanceToSqr(thing) }
        Thunder.call(one.by, mark, mark?.position() ?: thing.position(), one.harm, age = me.vangoo.mysteries.net.payload.TyrantShape.Bolt.THREAD)
        true
    }

    private const val STUN = 10
    private const val FULL_DRAW = 2.9
    private const val STOPPED = 0.35
    private const val LONGEST = 200
}
