package me.vangoo.mysteries.pathways.tyrant

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.mysteries.ability.grantAttribute
import me.vangoo.mysteries.ability.modifierId
import me.vangoo.mysteries.ability.revokeAttribute
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.sound
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.ProhibitionSign
import me.vangoo.mysteries.net.payload.TyrantShape
import me.vangoo.mysteries.pathways.common.Prohibitions
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentSyncPredicate
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.fabricmc.fabric.api.entity.event.v1.EntityElytraEvents
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.core.BlockPos
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.server.level.ServerPlayer
import net.minecraft.tags.FluidTags
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.shapes.CollisionContext
import net.minecraft.world.phys.shapes.EntityCollisionContext
import net.minecraft.world.phys.shapes.Shapes
import net.minecraft.world.phys.shapes.VoxelShape
import java.util.UUID

/**
 * The wind under the feet of a Wind-Blessed, and what it does for them: it hurries a run and bears it over water, lifts, takes
 * a fall upon itself, and where it may not lift any more it still lets nobody drop ([State.GLIDES]). Everybody's client is told
 * of it by [WIND]: it is the client that moves its own player, and it is there that the end of a flight is foretold.
 */
object WindWalk {

    enum class State { NONE, UNDERFOOT, FLIES, GLIDES }

    /** [left]: ticks of flight there are still, never more than [FULL]. */
    @JvmInline
    value class Air(val bits: Int) {
        constructor(state: State, left: Int) : this(state.ordinal or (left.coerceIn(0, FULL) shl 2))

        val state: State get() = State.entries[bits and 3]
        val left: Int get() = bits shr 2
    }

    private val WIND: AttachmentType<Int> by lazy {
        AttachmentRegistry.create(modId("wind_underfoot")) { it.syncWith(ByteBufCodecs.VAR_INT, AttachmentSyncPredicate.all()) }
    }

    /** How much flight was left in it when, by the server's clock: it gathers again whether or not the wind is called upon. */
    private class Store(val left: Int, val at: Long)

    private val stores = HashMap<UUID, Store>()

    /** Whose flight somebody has stolen. */
    val grounded = HashSet<UUID>()

    fun install() {
        WIND
        EntityElytraEvents.CUSTOM.register { body, _ -> of(body).state == State.GLIDES }
    }

    fun reset() {
        stores.clear()
        grounded.clear()
    }

    fun of(body: Entity): Air = Air(body.getAttached(WIND) ?: 0)

    /** Whether it is this wind and not a pair of wings that [body] glides on: no law against flight has a word for that. */
    fun glides(body: Entity): Boolean = of(body).state == State.GLIDES

    /** Water bears whoever runs with the wind. Asked on both sides. */
    @JvmStatic
    fun surface(water: BlockState, at: BlockPos, context: CollisionContext): VoxelShape? {
        // The body first: the game asks for the shape of every block once before there are any tags.
        val body = (context as? EntityCollisionContext)?.entity as? LivingEntity ?: return null
        if (!water.fluidState.`is`(FluidTags.WATER)) return null
        if (!body.isSprinting || body.isShiftKeyDown || body.isInWater || of(body).state == State.NONE) return null
        // ponytail: running water is lower than this and weeds have a block of their own; both let the runner through.
        return SKIN.takeIf { context.isAbove(it, at, true) }
    }

    /** The wind of one player from when it is called until it is let go. [least]: whether it runs out by itself, or with the spirituality only. */
    class Wind(private val owner: UUID, private val power: AbilityIdentity, private val least: Boolean, private val share: Double) {
        private var left = 0
        private var began = false
        private var hurries = false
        private var fell = 0.0
        private var flew = false

        /** One tick of it. [lasts]: for how many ticks of flight there is spirituality; [runs]: whether there is enough of it to run. What it costs now is up to the [State] and whether they run. */
        fun tick(player: ServerPlayer, lasts: Int, runs: Boolean): State {
            val now = player.level().server.tickCount.toLong()
            val full = (FULL * share).toInt()
            if (!began) {
                began = true
                left = stores[owner]?.let { (it.left + (now - it.at) * GATHERS).coerceAtMost(full.toLong()).toInt() } ?: full
                player.grantAttribute(Attributes.FALL_DAMAGE_MULTIPLIER, modifierId(power.id, "fall"), -1.0)
            }
            val abilities = player.abilities
            val own = player.gameMode().isSurvival
            if (abilities.flying) left-- else if (player.onGround()) left += GATHERS
            left = left.coerceIn(0, full)
            stores[owner] = Store(left, now)

            val law = Prohibitions.over(player, ProhibitionSign.FLIGHT)?.takeIf { it.enforcer != owner }
            val much = if (least) minOf(left, lasts) else lasts
            // Once it has dropped it does not catch at once: the feet have to touch the ground.
            val may = law == null && owner !in grounded && much > (if (abilities.mayfly) 0 else CATCHES)
            // One who flies in the face of a law is brought down by the law itself.
            if (own && may != abilities.mayfly && !(law != null && abilities.flying)) {
                abilities.mayfly = may
                if (!may) abilities.flying = false
                player.onUpdateAbilities()
            }

            val airborne = !player.onGround() && !player.isInWater && !player.isPassenger && !player.onClimbable()
            val was = of(player).state
            val state = when {
                own && abilities.flying -> State.FLIES
                airborne && own && !abilities.mayfly && (flew || was == State.GLIDES || player.fallDistance > DROPS) -> State.GLIDES
                else -> State.UNDERFOOT
            }
            flew = state == State.FLIES
            val air = Air(state, much)
            if (state != was || kotlin.math.abs(of(player).left - air.left) >= SAYS || air.left == 0 && of(player).left != 0) player.setAttached(WIND, air.bits)
            if (state == State.GLIDES && !player.isFallFlying) player.startFallFlying()
            if (state != State.GLIDES && was == State.GLIDES && player.isFallFlying) player.stopFallFlying()

            hurry(player, runs && player.isSprinting && state == State.UNDERFOOT && !player.isInWater)
            if (player.onGround()) {
                if (fell > CUSHIONS) land(player, fell)
                fell = 0.0
            } else fell = if (state == State.FLIES || player.isInWater) 0.0 else maxOf(player.fallDistance, if (state == State.GLIDES) CUSHIONS + 0.5 else 0.0)
            return state
        }

        private fun hurry(player: ServerPlayer, runs: Boolean) {
            if (runs == hurries) return
            hurries = runs
            if (runs) {
                player.grantAttribute(Attributes.MOVEMENT_SPEED, modifierId(power.id, "run"), TWICE, Operation.ADD_MULTIPLIED_TOTAL)
                player.grantAttribute(Attributes.STEP_HEIGHT, modifierId(power.id, "step"), STEPS)
            } else {
                player.revokeAttribute(Attributes.MOVEMENT_SPEED, modifierId(power.id, "run"))
                player.revokeAttribute(Attributes.STEP_HEIGHT, modifierId(power.id, "step"))
            }
        }

        private fun land(player: ServerPlayer, fell: Double) {
            val hard = ((fell - CUSHIONS) / 14).coerceIn(0.15, 1.0).toFloat()
            ModChannels.WORLD_EFFECT.sendTo(PlayerLookup.tracking(player) + player, TyrantShape.Cushion(player.position(), hard))
            sound(player.level(), player.position().add(0.0, -1.0, 0.0), ModSounds.WIND_CUSHION, 0.5f + 0.5f * hard, 1.1f - 0.2f * hard)
        }

        /** It is let go. */
        fun leave(player: ServerPlayer) {
            hurry(player, false)
            player.revokeAttribute(Attributes.FALL_DAMAGE_MULTIPLIER, modifierId(power.id, "fall"))
            if (of(player).state == State.GLIDES) player.stopFallFlying()
            player.removeAttached(WIND)
            if (player.gameMode().isSurvival && player.abilities.mayfly) {
                player.abilities.mayfly = false
                player.abilities.flying = false
                player.onUpdateAbilities()
            }
        }
    }

    /** Forty-five seconds, and how many of its ticks the wind gathers in one on the ground. */
    const val FULL = 900
    private const val GATHERS = 3

    /** The flight must be worth so much before it lifts one again. */
    private const val CATCHES = 60

    /** From so many ticks before its end the wind gives notice. */
    const val FAILING = 300
    const val FALTERS = 100

    private const val SAYS = 10
    private const val DROPS = 2.0
    private const val CUSHIONS = 2.5
    private const val TWICE = 1.0
    private const val STEPS = 0.5

    /** A hair over the water's own face, or the feet would be in it, and in water one swims. */
    private val SKIN = Shapes.box(0.0, 0.0, 0.0, 1.0, 0.9, 1.0)
}
