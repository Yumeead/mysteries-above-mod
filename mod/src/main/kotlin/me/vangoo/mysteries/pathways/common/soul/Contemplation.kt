package me.vangoo.mysteries.pathways.common.soul

import com.mojang.serialization.Codec
import me.vangoo.domain.PathwayBranding
import me.vangoo.domain.entities.Beyonder
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.ability.runtime.LiveTargeting
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.effect.privateText
import me.vangoo.mysteries.event.AbilityCast
import me.vangoo.mysteries.event.GameEvent
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.pathways.fool.abilities.ExpressionControl
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentSyncPredicate
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.minecraft.network.chat.Component
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.phys.Vec3
import java.util.UUID

/**
 * Cogitation, the first thing any Beyonder is taught: to crouch with empty hands and keep still. There is no key for it and
 * no ability in the wheel; the body does it. The Spirit Body gathers, so spirituality comes back [TIMES] times as fast; and
 * once it is gathered, Spirit Vision opens and the light round the living is seen ([Auras]).
 *
 * The price is that one sits there: a step, a blow, a power or a wound ends it, and the sounds of the world are far away.
 */
object Contemplation {

    /** How deep in it somebody is, and the colour of their spirit: what [SYNC] carries to every client. */
    @JvmInline
    value class Depth(val bits: Int) {
        constructor(stage: Int, color: Int) : this(stage or (color shl 2))

        /** 1: settling down, 2: the spirit gathers, 3: the sight is open. */
        val stage: Int get() = bits and 3
        val color: Int get() = bits ushr 2 and 0xFFFFFF
    }

    val SYNC: AttachmentType<Int> by lazy {
        AttachmentRegistry.create(modId("contemplation")) { it.syncWith(ByteBufCodecs.INT, AttachmentSyncPredicate.all()) }
    }

    /** The last day of the world on which sanity came back this way. Being there at all, it says they know how it is done. */
    private val CALMED: AttachmentType<Long> by lazy {
        AttachmentRegistry.create(modId("contemplated")) { it.persistent(Codec.LONG).copyOnDeath() }
    }

    private class Sitting(val at: Vec3) { var ticks = 0 }

    private val sitting = HashMap<UUID, Sitting>()
    private val told = HashSet<UUID>()

    fun install() {
        SYNC
        CALMED
        ServerTickEvents.END_SERVER_TICK.register(::tick)
        ServerLivingEntityEvents.AFTER_DAMAGE.register { body, _, _, _, _ -> disturb(body) }
        ServerPlayConnectionEvents.DISCONNECT.register { handler, _ -> sitting.remove(handler.player.uuid); told.remove(handler.player.uuid) }
    }

    fun onEvent(event: GameEvent) { if (event is AbilityCast) disturb(event.caster) }

    fun reset() {
        sitting.clear()
        told.clear()
    }

    fun of(body: Entity): Depth = Depth(body.getAttached(SYNC) ?: 0)

    /** Whatever [body] had gathered, it has to begin anew. */
    fun disturb(body: Entity) {
        if (sitting.remove(body.uuid) != null) body.removeAttached(SYNC)
    }

    private fun tick(server: MinecraftServer) {
        for (beyonder in AbilityServices.beyonders.online) {
            val player = server.playerList.getPlayer(beyonder.playerId) ?: continue
            if (!still(player)) {
                disturb(player)
                if (server.tickCount % TICKS_PER_SECOND == 0) teach(player, beyonder)
                continue
            }
            val sits = sitting.getOrPut(player.uuid) { Sitting(player.position()) }
            sits.ticks++
            show(player, beyonder, sits.ticks)
            if (sits.ticks >= CALM_TICKS) gather(player, beyonder, sits.ticks)
            if (sits.ticks >= SIGHT_TICKS && sits.ticks % Auras.EVERY_TICKS == 0 && !Auras.isKeen(player.uuid)) {
                Auras.show(player, LiveTargeting(player).livingNear(REACH), Auras.Sight(beyonder.sequenceLevel, own = false))
            }
        }
    }

    /** Down, with nothing in the hand, on the ground, and where they were: the eyes may wander. */
    private fun still(player: ServerPlayer): Boolean =
        player.isShiftKeyDown && player.mainHandItem.isEmpty && player.onGround() && player.isAlive && !player.isSpectator &&
            !player.isPassenger && !player.swinging && !player.isUsingItem &&
            sitting[player.uuid]?.let { it.at.distanceToSqr(player.position()) < STILL * STILL } != false

    private fun show(player: ServerPlayer, beyonder: Beyonder, ticks: Int) {
        val stage = if (ticks >= SIGHT_TICKS) 3 else if (ticks >= CALM_TICKS) 2 else if (ticks >= SETTLE_TICKS) 1 else return
        // Behind a Clown's mask not even this is given away.
        val masked = AbilityServices.beyonders.isToggled(player.uuid, ExpressionControl.IDENTITY)
        val depth = Depth(stage, if (masked) PLAIN else PathwayBranding.liquidOf(beyonder.pathway.name).packed and 0xFFFFFF)
        if (of(player) == depth) return
        if (stage == 3) privateSound(player, player.eyePosition, ModSounds.SPIRIT_OPENS, 0.5f, 1f)
        player.setAttached(SYNC, depth.bits)
    }

    private fun gather(player: ServerPlayer, beyonder: Beyonder, ticks: Int) {
        // The mod's own clock gives the first share of every second.
        if ((ticks - CALM_TICKS) % TICKS_PER_SECOND == 0 && !beyonder.spirituality.isFull()) {
            repeat(TIMES - 1) { beyonder.regenerateSpirituality() }
            AbilityServices.statePump.markDirty(player.uuid)
        }
        val today = player.level().server.overworld().levelData.gameTime / DAY
        if (ticks >= SOLACE_TICKS && beyonder.sanityLoss.scale > 0 && player.getAttached(CALMED) != today) {
            player.setAttached(CALMED, today)
            beyonder.decreaseSanityLoss(SOLACE)
            AbilityServices.statePump.markDirty(player.uuid)
            privateSound(player, player.eyePosition, ModSounds.SPIRIT_OPENS, 0.7f, 0.7f)
        } else if (ticks == SIGHT_TICKS && player.getAttached(CALMED) == null) {
            player.setAttached(CALMED, NEVER)
        }
    }

    /** Nobody finds it by a key, so whoever first runs dry is told once, in the air before them. */
    private fun teach(player: ServerPlayer, beyonder: Beyonder) {
        if (!beyonder.spirituality.isCritical() || player.getAttached(CALMED) != null || !told.add(player.uuid)) return
        privateText(player, player.eyePosition.add(player.lookAngle.scale(LESSON_AHEAD)), Component.literal(LESSON), LESSON_TICKS)
    }

    private const val LESSON = "Присядьте з порожніми руками й завмріть: дух збереться сам"
    private const val LESSON_AHEAD = 2.5
    private const val LESSON_TICKS = 140

    /** An ordinary crouch is shorter than this, and nothing is heard of it. */
    private const val SETTLE_TICKS = 12
    const val CALM_TICKS = 3 * TICKS_PER_SECOND
    const val SIGHT_TICKS = 8 * TICKS_PER_SECOND
    const val SOLACE_TICKS = 60 * TICKS_PER_SECOND

    /** How many times as fast spirituality comes back. */
    const val TIMES = 3
    private const val REACH = 12.0

    /** How far one may be nudged and still be where they sat down. */
    private const val STILL = 0.15

    /** Less than a night's sleep gives, and once a day. */
    const val SOLACE = 2
    private const val DAY = 24_000L
    private const val NEVER = -1L
    private const val PLAIN = 0xDCE2EA
}
