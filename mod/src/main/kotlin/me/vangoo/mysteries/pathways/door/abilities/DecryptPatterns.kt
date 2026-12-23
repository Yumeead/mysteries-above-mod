package me.vangoo.mysteries.pathways.door.abilities

import me.vangoo.domain.abilities.AbilitySpec
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityContext
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.PermanentPassiveAbility
import me.vangoo.mysteries.ability.context.on
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.event.AbilityCast
import me.vangoo.mysteries.event.CreatureCast
import me.vangoo.mysteries.net.payload.WorldEffectPayload
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.door.Patterns
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.LivingEntity

/**
 * Door, Seq. 6 (Scribe): **Decrypt Patterns**, the Scribe's eye.
 *
 * A power used in front of the Scribe leaves its pattern in the air over whoever used it, and only the Scribe sees it
 * ([Patterns]). It says what was used without a word, and it is what [Record] writes down. A person's powers and a wild
 * Beyonder's techniques leave the same trace; what cannot be written ([Record.isRecordable]) leaves none.
 */
class DecryptPatterns : PermanentPassiveAbility(AbilityIdentity.of("door_decrypt_patterns")) {

    override val displayName: Component = Component.literal("Розшифрування патернів")

    override fun description(sequence: Sequence): Component = Component.literal(
        "Чужа сила лишає над своїм власником візерунок, і ви його бачите.\n" +
            "▪ Застосована у вас на очах, не далі ${Patterns.RANGE.toInt()} бл.\n" +
            "▪ Візерунок тримається ${WorldEffectPayload.Pattern.TICKS / TICKS_PER_SECOND} с\n" +
            "▪ Що сильніший за вас його власник, то непевніші лінії",
    )

    override fun onActivate(context: AbilityContext) {
        val owner = context.caster.uuid
        fun notice(body: LivingEntity, power: AbilitySpec?, sequence: Int) {
            if (body.uuid == owner || power == null || !Record.isRecordable(power)) return
            val reader = AbilityServices.playerOf(owner) ?: return
            Patterns.show(reader, body, power as ActiveAbility, sequence)
        }
        val beyonders = context.beyonders
        context.events.on<AbilityCast> { event ->
            notice(event.caster, event.spec, beyonders.of(event.caster.uuid)?.sequenceLevel ?: return@on)
        }
        context.events.on<CreatureCast> { event -> notice(event.caster, ModPathways.ability(event.power), event.sequence) }
    }
}
