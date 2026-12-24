package me.vangoo.mysteries.pathways.visionary.abilities

import me.vangoo.domain.PathwayBranding
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.RgbColor
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityMode
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.dreamBubble
import me.vangoo.mysteries.effect.mindAura
import me.vangoo.mysteries.effect.mindDream
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.effect.privateText
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Mind
import me.vangoo.mysteries.pathways.visionary.Alterations
import me.vangoo.mysteries.pathways.visionary.Psyche
import me.vangoo.mysteries.pathways.visionary.Slumber
import me.vangoo.mysteries.pathways.visionary.Visionary
import me.vangoo.mysteries.pathways.visionary.gap
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import me.vangoo.mysteries.world.MindWorld
import net.minecraft.core.GlobalPos
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.util.Mth
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.npc.villager.Villager
import net.minecraft.world.item.ItemStack
import net.minecraft.world.phys.Vec3
import java.util.UUID
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Visionary, Seq. 5 (Dreamwalker): **Guidance** (Visionary plan, §6.16).
 *
 * Seeing someone's dream, the Dreamwalker changes it and leads the sleeper on until they give their deepest secrets away
 * themselves; a dream may be woven inside a dream. Only from inside a dream ([DreamTraversal]). Two modes on the wheel:
 *
 * **Secrets.** Each cast opens a dream within the dream — a smaller bubble swells inside the scene — and every level
 * deeper gives one secret up as things of the dream round the Dreamwalker:
 *
 * | level | secret | risk of waking |
 * |---|---|---|
 * | 1 | what they carry: the things hang round | small |
 * | 2 | where home is (the bed) and what lies in the ender chest | medium |
 * | 3 | where they last died | high |
 *
 * The deeper, the likelier the sleeper wakes, and the smaller the gap of Sequences, the likelier still. Woken, the dream
 * bursts and throws the Dreamwalker into the Sea ([DreamTraversal] already does that for any dream that ends).
 *
 * **Healing.** Inside the dream the mind is set right: whatever a Visionary planted there goes (cues, hypnosis,
 * [Alterations]), and a great deal of sanity comes back — Appeasement, made stronger.
 *
 * The plugin's ten-block leash, the pull and the vanilla portal particles are gone (§6.16).
 */
class Guidance : ActiveAbility(AbilityIdentity.of("visionary_guidance")) {

    override val displayName: Component = Component.literal("Спрямування")

    override val spiritualityCost: Int = COST

    override fun cooldownSeconds(sequence: Sequence): Int = COOLDOWN_SECONDS

    override fun description(sequence: Sequence): Component = Component.literal(
        "Веде сплячого його ж сном, і той сам видає свої таємниці. Або лікує його розум.\n" +
            "▪ Лише всередині сну, у Мандрах снами\n" +
            "▪ Таємниці: кожне застосування відкриває сон у сні, на рівень глибше. Перший показує, що при ньому, " +
            "другий дім і ендер-скриню" + (if (deepest(sequence) == DEEPEST) ", третій місце смерті" else "; глибше вам не зайти") + "\n" +
            "▪ Що глибше, то легше розбудити; прокинувшись, сплячий викидає вас у Море\n" +
            "▪ Лікування: знімає навіяне й видозміни, повертає багато глузду\n" +
            "▪ Відкат $COOLDOWN_SECONDS с",
    )

    override fun modes(sequence: Sequence): List<AbilityMode> = listOf(
        AbilityMode(SECRETS, Component.literal("Таємниці")),
        AbilityMode(HEAL, Component.literal("Лікування")),
    )

    override fun cast(context: CastContext): AbilityOutcome {
        val caster = context.caster
        val dreamer = DreamTraversal.dreamerOf(caster) ?: return AbilityOutcome.failed("Спрямувати можна лише сон, у якому ви є")
        if (mode(context) == HEAL) {
            heal(context, caster, dreamer)
            return AbilityOutcome.Done()
        }

        val depth = (depths[caster.uuid]?.takeIf { it.first == dreamer.uuid }?.second ?: 0) + 1
        if (depth > deepest(context.sequence)) return AbilityOutcome.failed("Глибше цей сон не сягає")
        depths[caster.uuid] = dreamer.uuid to depth

        val heart = MindWorld.bubbleOf(dreamer)
        if (Math.random() < wakeChance(depth, gap(context.beyonders, context.sequence, dreamer))) {
            depths.remove(caster.uuid)
            wake(dreamer)
            return AbilityOutcome.Done()
        }
        // A dream within the dream: a smaller bubble swells in the heart of the scene.
        dreamBubble(caster, heart, MindWorld.BUBBLE_RADIUS * INNER_SHRINK.pow(depth), SECRET_TICKS)
        privateSound(caster, heart, ModSounds.DREAM_CHIME, 0.9f, 0.9f - depth * 0.15f)
        reveal(caster, dreamer, depth)
        return AbilityOutcome.Done()
    }

    /** Off a page the last dream within the dream stays shut. */
    private fun deepest(sequence: Sequence): Int = (DEEPEST * share(sequence, LEARNT)).roundToInt()

    private fun heal(context: CastContext, caster: ServerPlayer, dreamer: LivingEntity) {
        Psyche.cure(dreamer)
        Alterations.clear(dreamer)
        val below = gap(context.beyonders, context.sequence, dreamer).coerceIn(0, MAX_GAP)
        context.beyonders.of(dreamer.uuid)?.decreaseSanityLoss(((HEAL_SANITY + SANITY_PER_GAP * below) * share(context.sequence, LEARNT)).roundToInt())
        mindAura(caster, caster, PathwayBranding.liquidOf(Visionary.NAME), RINGS, HEAL_TICKS)
        privateSound(caster, caster.eyePosition, ModSounds.MIND_PULSE, 0.6f, 0.7f)
    }

    /** One secret per level, as things of the dream round the Dreamwalker, each lying the way it points. */
    private fun reveal(viewer: ServerPlayer, dreamer: LivingEntity, depth: Int) {
        when (depth) {
            1 -> ring(viewer, carried(dreamer))
            2 -> {
                Telepathy.homeOf(dreamer)?.let { toward(viewer, dreamer, Mind.Dream.BED, it) }
                (dreamer as? ServerPlayer)?.let { player -> ring(viewer, stacks((0 until player.enderChestInventory.containerSize).map(player.enderChestInventory::getItem))) }
            }
            // ponytail: the lore's "who frightens them most" needs a killer DeathTraces does not keep; the grave stands alone.
            else -> (dreamer as? ServerPlayer)?.lastDeathLocation?.orElse(null)?.let { toward(viewer, dreamer, Mind.Dream.GRAVE, it) }
        }
    }

    /** Up to [SHOWN] things in an arc before the viewer's eyes, the rarest in the middle: a ring would hide most behind them. */
    private fun ring(viewer: ServerPlayer, items: List<ItemStack>) {
        val shown = items.take(SHOWN)
        shown.forEachIndexed { i, stack ->
            val side = (i + 1) / 2 * if (i % 2 == 0) 1 else -1
            mindDream(viewer, viewer, Mind.Dream.KEEPSAKE, viewer.yRot + side * ARC_STEP, SECRET_TICKS, stack.item)
        }
    }

    /** A thing pointing towards [place] in the real world, with how far it lies from the sleeper. */
    private fun toward(viewer: ServerPlayer, dreamer: LivingEntity, thing: Mind.Dream, place: GlobalPos) {
        if (place.dimension() != dreamer.level().dimension()) return
        val target = Vec3.atCenterOf(place.pos())
        // The scene hangs right over the sleeper: a heading from the Dreamwalker in it is the heading in the real world.
        val yaw = (Mth.RAD_TO_DEG * atan2(-(target.x - viewer.x), target.z - viewer.z)).toFloat()
        mindDream(viewer, viewer, thing, yaw, SECRET_TICKS)
        val along = Vec3(-sin(Math.toRadians(yaw.toDouble())), 0.0, cos(Math.toRadians(yaw.toDouble())))
        val label = viewer.position().add(along.scale(LABEL_REACH)).add(0.0, viewer.bbHeight * 0.5 - LABEL_DROP, 0.0)
        privateText(viewer, label, Component.literal("${target.distanceTo(dreamer.position()).roundToInt()} бл."), SECRET_TICKS, LABEL_TINT)
    }

    private fun carried(body: LivingEntity): List<ItemStack> = stacks(
        when (body) {
            is ServerPlayer -> body.inventory.nonEquipmentItems.toList()
            is Villager -> (0 until body.inventory.containerSize).map(body.inventory::getItem)
            else -> emptyList()
        } + body.mainHandItem,
    )

    private fun stacks(all: List<ItemStack>): List<ItemStack> =
        all.filter { !it.isEmpty }.distinctBy { it.item }.sortedWith(compareByDescending<ItemStack> { it.rarity.ordinal }.thenByDescending { it.count })

    /** The sleeper wakes: its dream ends, and the Dreamwalker's journey bursts the bubble round them. */
    private fun wake(dreamer: LivingEntity) {
        Slumber.wake(dreamer)
        when {
            !dreamer.isSleeping -> {}
            dreamer is ServerPlayer -> dreamer.stopSleepInBed(true, true)
            else -> dreamer.stopSleeping()
        }
    }

    /** The deeper, the likelier; a sleeper far below the Dreamwalker sleeps sounder: a mortal does not stir before the third level. */
    private fun wakeChance(depth: Int, below: Int): Double =
        (RISK[depth - 1] - RISK_PER_GAP * below.coerceIn(-MAX_GAP, MAX_GAP)).coerceIn(MIN_RISK, MAX_RISK)

    private fun Double.pow(n: Int): Double = Math.pow(this, n.toDouble())

    private companion object {
        const val SECRETS = "secrets"
        const val HEAL = "heal"
        const val COST = 80
        const val COOLDOWN_SECONDS = 20
        const val LEARNT = 5
        const val DEEPEST = 3
        const val INNER_SHRINK = 0.45
        const val ARC_STEP = 24f
        const val SECRET_TICKS = 10 * TICKS_PER_SECOND
        const val HEAL_TICKS = 2 * TICKS_PER_SECOND
        const val SHOWN = 8
        const val LABEL_REACH = 1.8
        const val LABEL_DROP = 0.45
        const val RINGS = 3
        const val HEAL_SANITY = 30
        const val SANITY_PER_GAP = 5
        const val MAX_GAP = 5
        const val RISK_PER_GAP = 0.06
        const val MIN_RISK = 0.0
        const val MAX_RISK = 0.9
        val RISK = doubleArrayOf(0.1, 0.3, 0.55)
        val LABEL_TINT: RgbColor = RgbColor.of(200, 210, 230)

        /** How deep each Dreamwalker has gone into which dream; a new dream starts at the top again. */
        val depths = HashMap<UUID, Pair<UUID, Int>>()
    }
}
