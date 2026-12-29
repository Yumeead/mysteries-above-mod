package me.vangoo.mysteries.pathways.tyrant.abilities

import me.vangoo.mysteries.pathways.tyrant.Curtain
import me.vangoo.domain.services.SequenceScaler
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.grantAttribute
import me.vangoo.mysteries.ability.modifierId
import me.vangoo.mysteries.ability.revokeAttribute
import me.vangoo.mysteries.ability.session
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.TyrantShape
import me.vangoo.mysteries.pathways.tyrant.Anger
import me.vangoo.mysteries.pathways.tyrant.Swell
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.core.registries.Registries
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import net.minecraft.world.damagesource.DamageType
import net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.Locale

/**
 * Tyrant, Seq. 8 (Folk of Rage): **Wrath**. Everything the fight has gathered in the blood ([Anger]) is let out at once, and the
 * more there was of it, the longer it lasts. Every third blow is the **Raging Blow** of the novel: the sea comes out of the
 * fist, takes everybody before it along and throws them; no shield is raised against it.
 *
 * The price is the hands: while it lasts they can do nothing that wants care ([Anger.tooFine], [Anger.unsteady]).
 *
 * From Seq. 5 up the heart itself does it: close to death it strikes once, and the whole anger is there ([Anger]).
 *
 * A page or an imitation has no anger behind it and gives the least of the three.
 */
class Wrath : ActiveAbility(AbilityIdentity.of("tyrant_wrath")) {

    override val displayName: Component = Component.literal("Лють")

    override val spiritualityCost: Int = 50

    override fun cooldownSeconds(sequence: Sequence): Int = COOLDOWN_SECONDS

    override fun description(sequence: Sequence): Component = Component.literal(
        "Бій розпалює у вас гнів, а каст вивільняє його весь одразу.\n" +
            "▪ Гнів росте від завданої шкоди, а від дістаної вдвічі швидше. Без бою за 10 с починає спадати\n" +
            "▪ Його три ступені видно на тілі: вода обвиває вас одним, двома, трьома витками, а на третьому палають очі\n" +
            "▪ Лють триває ${LASTS.joinToString(", ")} с, що більше було гніву, то довше\n" +
            "▪ Шкода ударів +${short(strength(sequence))}, ви бігаєте й б'єте швидше\n" +
            "▪ Кожен третій удар нищівний: хвиля з кулака на ${REACH.toInt()} бл. завдає ${contact(sequence)} шкоди, об стіну ще ${slam(sequence)}, і щит від неї не рятує. Найбільший гнів починає з нищівного\n" +
            (if (sequence.level <= 5) "▪ Штормове Серце: удар, що лишає вам менше ${(Anger.LITTLE * 100).toInt()} % здоров'я, одразу підіймає гнів до найбільшого, раз на хвилину\n" else "") +
            "▪ У люті не можна їсти, пити, закриватись щитом і робити тонку роботу",
    )

    override fun cast(context: CastContext): AbilityOutcome {
        val caster = context.caster
        val stage = Anger.of(caster).stage
        if (stage == 0 && Anger.grows(caster)) return AbilityOutcome.failed("Гніву ще замало, його розпалює бій")

        val (contact, slam) = contact(context.sequence).toFloat() to slam(context.sequence).toFloat()
        val gifts = listOf(
            Triple(Attributes.ATTACK_DAMAGE, strength(context.sequence), Operation.ADD_VALUE),
            Triple(Attributes.MOVEMENT_SPEED, 0.3, Operation.ADD_MULTIPLIED_TOTAL),
            Triple(Attributes.ATTACK_SPEED, 0.25, Operation.ADD_MULTIPLIED_TOTAL),
        )
        for ((attribute, much, how) in gifts) caster.grantAttribute(attribute, idOf(attribute.registeredName), much, how)
        val rage = Anger.unleash(caster, stage.coerceAtLeast(1))
        sound(caster, ModSounds.WRATH)

        context.session {
            fun calm() {
                // Another rage may have begun meanwhile: what it was given is its own.
                if (Anger.settle(ownerId, rage, owner)) owner?.let { for ((attribute) in gifts) it.revokeAttribute(attribute, idOf(attribute.registeredName)) }
            }
            try {
                var blow: Blow? = null
                val whole = LASTS[rage.stage - 1] * 20
                var left = whole
                while (left > 0 || blow != null) {
                    val player = owner?.takeIf { it.isAlive } ?: break
                    if (rage.strikes()) blow = Blow(player, contact, slam)
                    blow = blow?.takeIf { it.run(player) }
                    if (--left == 0) calm()
                    rage.left = left / whole.toFloat()
                    waitTicks(1)
                }
            } finally {
                calm()
            }
        }
        return AbilityOutcome.Done(Component.empty())
    }

    /** The Raging Blow on its way from the fist: the same places on the server and on every client ([TyrantShape.Blow]). */
    private class Blow(player: ServerPlayer, contact: Float, slam: Float) {
        private val way = player.lookAngle.normalize()
        private val from = player.eyePosition.add(0.0, -0.4, 0.0)
        private val swell = Swell(contact, slam, RAGING_BLOW)
        private var gone = TyrantShape.Blow.START

        init {
            ModChannels.WORLD_EFFECT.sendTo(PlayerLookup.tracking(player) + player, TyrantShape.Blow(player.id, from, way))
            sound(player, ModSounds.RAGING_BLOW)
        }

        /** One tick of it; `false`: it is spent. */
        fun run(player: ServerPlayer): Boolean {
            val level = player.level()
            val heart = from.add(way.scale(gone))
            val wall = level.clip(ClipContext(from, heart, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)).type != HitResult.Type.MISS
            if (wall) return false.also { swell.dashAll(player) }
            Curtain.meets(level, from, heart, player.uuid)?.let { it.splash(2f); swell.letGo(Vec3.ZERO); return false }
            val wide = 1.5 + 0.4 * gone
            swell.take(player, AABB.ofSize(heart, wide, 2.2, wide)) { Curtain.meets(level, from, it.add(0.0, 0.8, 0.0), player.uuid) == null }
            swell.carry(player, way.scale(TyrantShape.Blow.STEP), heart.add(0.0, -0.9, 0.0))
            gone += TyrantShape.Blow.STEP
            if (gone < REACH) return true
            swell.letGo(way.scale(FLING).add(0.0, 0.3, 0.0))
            return false
        }
    }

    private fun strength(sequence: Sequence): Double = scale(3, sequence, SequenceScaler.ScalingStrategy.MODERATE).toDouble()
    private fun contact(sequence: Sequence): Int = scale(7, sequence, SequenceScaler.ScalingStrategy.MODERATE)
    private fun slam(sequence: Sequence): Int = scale(4, sequence, SequenceScaler.ScalingStrategy.MODERATE)
    private fun short(value: Double) = "%.1f".format(Locale.ROOT, value).removeSuffix(".0")
    private fun idOf(attribute: String) = modifierId(identity.id, attribute.substringAfter(':').replace('.', '_'))

    companion object {
        val RAGING_BLOW: ResourceKey<DamageType> = ResourceKey.create(Registries.DAMAGE_TYPE, modId("raging_blow"))

        private const val COOLDOWN_SECONDS = 20
        private const val REACH = TyrantShape.Blow.REACH
        private const val FLING = 0.8
        private val LASTS = listOf(5, 8, 12)

        private fun sound(at: ServerPlayer, sound: SoundEvent) =
            at.level().playSound(null, at.x, at.y + 1, at.z, sound, SoundSource.PLAYERS, 1f, 0.95f + at.random.nextFloat() * 0.1f)
    }
}
