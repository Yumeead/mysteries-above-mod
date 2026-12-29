package me.vangoo.mysteries.pathways.common.soul

import me.vangoo.mysteries.ability.Potency
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.mindLens
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.CommonShape
import me.vangoo.mysteries.net.payload.VisionaryShape.Mind
import me.vangoo.mysteries.pathways.common.AntiDivination
import me.vangoo.mysteries.pathways.common.SoulWard
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundSource
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.decoration.Mannequin
import net.minecraft.world.phys.Vec3
import java.util.UUID

/**
 * The soul of a body, in its four layers, for a power that strikes past the flesh. Two things are asked of it: how much of a
 * blow at a layer comes through ([reaching]), and to strike it ([strike]). Armour, walls and paper dolls guard none of them.
 *
 * What everybody sees is a see-through double thrown out of the body and drawn back into it: so it is known that it was not
 * the flesh that was struck.
 */
object Soul {

    enum class Layer {
        /** The vital force, outermost: struck, the body is weak. */
        ETHER,

        /** Thought. What becomes of it is the business of the power that struck; whoever gathers their spirit loses hold of it. */
        MIND,

        /** Feeling, divination and the rites: for a while questions are answered with fog, and a rite under way is torn. */
        ASTRAL,

        /** Spirituality itself: some of it runs out, and the next power slips in the hand. */
        SPIRIT,
    }

    private val shaken = Array(Layer.entries.size) { HashMap<UUID, Long>() }

    fun install() = ServerPlayConnectionEvents.DISCONNECT.register { handler, _ -> shaken.forEach { it.remove(handler.player.uuid) } }

    fun reset() = shaken.forEach { it.clear() }

    /** What share of a blow at the [layer] of [body] comes through, 0 → 1. */
    fun reaching(body: LivingEntity, layer: Layer): Double = when {
        body is ArmorStand || body is Mannequin || !body.isAlive -> 0.0
        // Traded for a corpse's: there is nothing there to strike.
        layer == Layer.SPIRIT && SoulWard.isWarded(body.uuid, now()) -> 0.0
        layer == Layer.ASTRAL && AntiDivination.hides(body.uuid) -> 0.0
        // Gathered, it is at its firmest.
        layer == Layer.SPIRIT && Contemplation.of(body).stage == 3 -> GATHERED
        else -> 1.0
    }

    /** Whether the [layer] of [body] has not come to rest since it was struck. */
    fun isShaken(body: UUID, layer: Layer): Boolean = (shaken[layer.ordinal][body] ?: 0L) > now()

    /** Strikes the [layer] of [body] from [from] with [force], 0 → 1; `false`: it was guarded, and nothing happened. */
    fun strike(body: LivingEntity, layer: Layer, from: Vec3, force: Double = 1.0): Boolean {
        val level = body.level() as? ServerLevel ?: return false
        val struck = force * reaching(body, layer)
        if (struck <= 0.0) return false
        // Effects and holds ask for the strength of the power by themselves; the rest has it from here.
        val much = struck * Potency.reaching(body)
        shaken[layer.ordinal].entries.removeIf { it.value <= now() }
        val ticks = (SHAKEN_TICKS * much).toInt().coerceAtLeast(MIN_TICKS)
        shaken[layer.ordinal][body.uuid] = now() + ticks
        Contemplation.disturb(body)
        when (layer) {
            Layer.ETHER -> body.addEffect(MobEffectInstance(MobEffects.WEAKNESS, (SHAKEN_TICKS * struck).toInt().coerceAtLeast(1)))
            Layer.SPIRIT -> {
                AbilityServices.beyonders.of(body.uuid)?.let {
                    it.setSpirituality(it.spirituality.decrement((it.maxSpirituality * DRAIN * much).toInt()))
                    AbilityServices.statePump.markDirty(body.uuid)
                }
                // A creature has no hand for a power to slip in: it stands empty for a moment.
                if (body is Mob) Restraints.hold(body, (EMPTY_TICKS * struck).toInt().coerceAtLeast(1))
            }
            Layer.MIND, Layer.ASTRAL -> Unit
        }
        val away = body.position().subtract(from).multiply(1.0, 0.0, 1.0).let { if (it.lengthSqr() < 1e-4) body.lookAngle.multiply(-1.0, 0.0, -1.0) else it }
        ModChannels.WORLD_EFFECT.sendTo(PlayerLookup.around(level, body.position(), AUDIENCE), CommonShape.Knock(body.id, Math.toDegrees(kotlin.math.atan2(away.z, away.x)).toFloat()))
        // One does not see one's own double: to the one struck the world leaps aside and comes back.
        if (body is ServerPlayer) mindLens(body, Mind.Lens.STRUCK, CommonShape.Knock.TICKS)
        level.playSound(null, body.x, body.eyeY, body.z, ModSounds.SOUL_STRUCK, SoundSource.PLAYERS, 0.9f, 1f)
        return true
    }

    /** The power [caster] calls for slips out of a spirit that was struck. One slip for one blow. */
    fun slips(caster: ServerPlayer): Boolean {
        val slips = isShaken(caster.uuid, Layer.SPIRIT)
        shaken[Layer.SPIRIT.ordinal].remove(caster.uuid)
        return slips
    }

    private fun now(): Long = AbilityServices.scheduling.tick

    private const val SHAKEN_TICKS = 100
    private const val MIN_TICKS = 10
    private const val EMPTY_TICKS = 15

    /** The share of all their spirituality that a full blow lets out. */
    private const val DRAIN = 0.12
    private const val GATHERED = 0.5
    private const val AUDIENCE = 48.0
}
