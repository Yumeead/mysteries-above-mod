package me.vangoo.mysteries.pathways.whitetower

import me.vangoo.domain.entities.Pathway
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityContext
import me.vangoo.mysteries.ability.PermanentPassiveAbility
import me.vangoo.mysteries.ability.Ticking
import me.vangoo.mysteries.ability.context.Fizzle
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.TowerPayload
import me.vangoo.mysteries.pathways.common.Notebook
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.util.Util
import net.minecraft.world.item.ItemStack
import kotlin.random.Random

/**
 * A power that simply is, taken out of somebody's organ and put into the same one of a Polymath's own (plan, §7.7). Of those not
 * mastered there is room for one ([Library.worn]). A wrapper round the power itself, as [abilities.Imitation]'s copies are, one to a player.
 *
 * | | what everybody sees |
 * |---|---|
 * | put in: [SETS] ticks | the current comes to the organ and sets in brass; till then it does nothing |
 * | it slips: [PAUSE] ticks | the brass there trembles and goes out, and the power with it |
 * | it comes back, it is taken out | the brass shows once more |
 *
 * It feeds on a little spirituality, and slips when there is none: eight of them eat all that comes back to a Polymath. Till it is mastered it slips by itself now and then, and
 * teaches by that as much as [LESSON] ticks of wearing it do. Mastered, it never does.
 */
internal class Worn(private val inner: PermanentPassiveAbility, private var setting: Boolean) :
    PermanentPassiveAbility(AbilityIdentity.of(Notebook.IMITATION_PREFIX + inner.identity.id)), Ticking {

    val power: String = inner.identity.id
    private val level = Notebook.levelOf(inner.identity)
    /** As in a body it is not at home in. */
    private val told = Sequence((level + 1).coerceAtMost(Pathway.SEQUENCE_COUNT - 1))

    /** Whether it works now, and if not, for how much longer. */
    private var live = false
    private var silent = 0
    private var fed = 0
    private var worn = 0
    /** For the tests, that cannot wait for luck. */
    var faulty = false

    override val displayName: Component = Component.literal("${inner.displayName.string} (імітація)")
    override val icon: ItemStack get() = inner.icon
    override val sanityLossMultiplier: Double get() = if (live) inner.sanityLossMultiplier else 1.0
    override val tickPeriodTicks: Int = (inner as? Ticking)?.tickPeriodTicks?.coerceIn(1, TICKS_PER_SECOND) ?: TICKS_PER_SECOND

    override fun description(sequence: Sequence): Component = Component.literal(
        "Чужа сила, вживлена у ваше тіло. Забирає $PRICE духовність за ${MEAL / TICKS_PER_SECOND} с. Доки ви її не опанували, вона часом затихає на ${PAUSE / TICKS_PER_SECOND} с.\n" + inner.description(told).string,
    )

    override fun onActivate(context: AbilityContext) {
        silent = if (setting) SETS else 0
        live = false
        if (setting) show(context.caster, TowerPayload.Worn.State.SETS) else wake(context)
        setting = false
    }

    override fun onDeactivate(context: AbilityContext) = quiet(context)

    private fun retold(context: AbilityContext) = Retold(context, told, context.modes)

    private fun wake(context: AbilityContext) {
        live = true
        inner.onActivate(retold(context))
    }

    private fun quiet(context: AbilityContext) {
        if (!live) return
        live = false
        inner.onDeactivate(retold(context))
        AbilityServices.events.forget(context.caster.uuid, identity)
    }

    override fun tick(context: AbilityContext) {
        if (!live) {
            silent -= tickPeriodTicks
            if (silent > 0) return
            if (!context.beyonder.payUpkeep(PRICE)) { silent = PAUSE; return }
            show(context.caster, TowerPayload.Worn.State.WAKES)
            return wake(context)
        }
        fed += tickPeriodTicks
        if (fed >= MEAL) {
            fed = 0
            if (!context.beyonder.payUpkeep(PRICE)) return slip(context)
        }
        val left = 1 - Library.practice(context.caster, power)
        if (faulty || Random.nextDouble() < left * tickPeriodTicks / (if (Notebook.isHigh(level)) OFTEN * 2 / 3 else OFTEN)) {
            slip(context)
            return learn(context.caster)
        }
        worn += tickPeriodTicks
        if (worn >= LESSON) { worn = 0; learn(context.caster) }
        (inner as? Ticking)?.tick(retold(context))
    }

    private fun slip(context: AbilityContext) {
        faulty = false
        quiet(context)
        silent = PAUSE
        show(context.caster, TowerPayload.Worn.State.SLIPS)
        context.messaging.hint(context.caster, Component.literal("Вживлена сила затихла"), Fizzle.SPARK)
    }

    /** Whoever has left the keyboard learns nothing. */
    private fun learn(wearer: ServerPlayer) {
        if (Util.getMillis() - wearer.lastActionTime > IDLE) return
        if (Library.practise(wearer, power, Library.LESSON / 2)) toAll(wearer, TowerPayload.Mastered(wearer.id, power))
    }

    fun show(wearer: ServerPlayer, state: TowerPayload.Worn.State) = toAll(wearer, TowerPayload.Worn(wearer.id, power, state))

    private fun toAll(wearer: ServerPlayer, payload: TowerPayload) = ModChannels.TOWER.sendTo((PlayerLookup.tracking(wearer) + wearer).distinct(), payload)

    private companion object {
        /** As long as the hands are up on the client (`Currents.SEALS`). */
        const val SETS = 80
        const val PAUSE = 10 * TICKS_PER_SECOND
        const val PRICE = 1
        const val MEAL = 2 * TICKS_PER_SECOND
        const val LESSON = 60 * TICKS_PER_SECOND
        /** Of one that is quite new, on the average. */
        const val OFTEN = 240.0 * TICKS_PER_SECOND
        const val IDLE = 120_000L
    }
}
