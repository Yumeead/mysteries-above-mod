package me.vangoo.mysteries.pathways.visionary.abilities

import kotlin.math.roundToInt
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityMode
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.effect.ModParticles
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.pathways.visionary.Alterations
import me.vangoo.mysteries.pathways.visionary.Alterations.Kind
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import me.vangoo.mysteries.world.MindWorld
import net.minecraft.core.BlockPos
import net.minecraft.core.GlobalPos
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.npc.villager.Villager
import net.minecraft.world.phys.Vec3

/**
 * Visionary, Seq. 5 (Dreamwalker): **Alteration** (Visionary plan, §6.15).
 *
 * The Dreamwalker changes a target's dream, and for a long while after the target unwittingly does what it would not
 * have done: through the dream the change settles in the subconscious. Gentler than Hypnosis, so it takes on the
 * stronger too. Only from inside a dream ([DreamTraversal]): the mode picked on the wheel is what gets planted, and the
 * dream scene answers it — flowers come up, the blocks crack and darken, cobwebs hang. The target wakes seeing nothing.
 * What it does and how long it holds is [Alterations].
 *
 * The plugin's two menus (trigger, then effect), six potion effects and three minutes without sleep are gone (§6.15).
 * A dread is planted where the Dreamwalker looks in the dream: the scene is the real place carried up, so the block under
 * the gaze in it stands for the one under the sleeper's feet in the real world.
 */
class Alteration : ActiveAbility(AbilityIdentity.of("visionary_alteration")) {

    override val displayName: Component = Component.literal("Видозміна")

    override val spiritualityCost: Int = COST

    override fun cooldownSeconds(sequence: Sequence): Int = COOLDOWN_SECONDS

    override fun description(sequence: Sequence): Component = Component.literal(
        "Змінює чужий сон, і прокинувшись, ціль ще довго робить те, чого інакше не зробила б.\n" +
            "▪ Лише всередині сну, у Мандрах снами\n" +
            "▪ Прихильність: гравець не може вас поранити, житель торгує з вами дешевше\n" +
            "▪ Страх місця: там, куди ви дивитесь у сні, цілі моторошно й гасне глузд\n" +
            "▪ Звичка: удар цілі зривається, а від болю підкошуються ноги, до ${(Alterations.HABIT_CHARGES * share(sequence, LEARNT)).roundToInt()} разів\n" +
            "▪ Тривалість: ${(Alterations.DAY_TICKS * share(sequence, LEARNT)).roundToInt() / TICKS_PER_SECOND / 60} хв, відкат $COOLDOWN_SECONDS с",
    )

    override fun modes(sequence: Sequence): List<AbilityMode> = listOf(
        AbilityMode(AFFECTION, Component.literal("Прихильність")),
        AbilityMode(DREAD, Component.literal("Страх місця")),
        AbilityMode(HABIT, Component.literal("Звичка")),
    )

    override fun cast(context: CastContext): AbilityOutcome {
        val caster = context.caster
        val dreamer = DreamTraversal.dreamerOf(caster) ?: return AbilityOutcome.failed("Змінити можна лише сон, у якому ви є")
        val kind = when (mode(context)) {
            DREAD -> Kind.DREAD
            HABIT -> Kind.HABIT
            else -> Kind.AFFECTION
        }
        if (dreamer is Villager && kind != Kind.AFFECTION) return AbilityOutcome.failed("Жителю таке не насниться")

        val place = if (kind == Kind.DREAD) GlobalPos(dreamer.level().dimension(), realSpot(context, dreamer)) else null
        Alterations.plant(dreamer, kind, caster.uuid, place, share(context.sequence, LEARNT))
        DreamTraversal.answer(caster, dreamer, kind)
        settle(context, MindWorld.bubbleOf(dreamer))
        return AbilityOutcome.Done()
    }

    /** The real block for the one under the gaze in the dream scene; the sleeper's own spot when the gaze finds none. */
    private fun realSpot(context: CastContext, dreamer: LivingEntity): BlockPos {
        val seen = context.targeting.blockLookingAt(GAZE) ?: return dreamer.blockPosition()
        val centre = BlockPos.containing(MindWorld.bubbleOf(dreamer))
        return dreamer.blockPosition().offset(seen.subtract(centre))
    }

    /** A memory-mote taken from the hand and set into the heart of the dream: what the Dreamwalker sees of the change. */
    private fun settle(context: CastContext, heart: Vec3) {
        val caster = context.caster
        val from = caster.eyePosition.add(caster.lookAngle.scale(0.6)).add(0.0, -0.3, 0.0)
        val way = heart.subtract(from)
        val mote = ModParticles.thought(context.effects.pathwayColor)
        for (i in 0 until MOTES) {
            val at = from.add(way.scale(i.toDouble() / MOTES))
            context.level.sendParticles(caster, mote, true, false, at.x, at.y, at.z, 0, way.x * 0.01, way.y * 0.01, way.z * 0.01, 1.0)
        }
        privateSound(caster, heart, ModSounds.DREAM_CHIME, 1f, 0.5f)
    }

    private companion object {
        const val AFFECTION = "affection"
        const val DREAD = "dread"
        const val HABIT = "habit"
        const val LEARNT = 5
        const val COST = 120
        const val COOLDOWN_SECONDS = 60
        const val GAZE = 12.0
        const val MOTES = 10
    }
}
