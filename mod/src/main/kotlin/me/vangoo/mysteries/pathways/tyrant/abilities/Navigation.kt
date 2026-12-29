package me.vangoo.mysteries.pathways.tyrant.abilities

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.session
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.TyrantShape
import me.vangoo.mysteries.pathways.tyrant.Anger
import me.vangoo.mysteries.pathways.tyrant.SureHand
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import kotlinx.coroutines.isActive
import net.minecraft.core.GlobalPos
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundSource
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.MapItem
import net.minecraft.world.item.component.LodestoneTracker
import net.minecraft.world.phys.Vec3
import java.util.Optional

/**
 * Tyrant, from Seq. 7 (Seafarer) up: **Navigation**. The Seafarer never loses their way: a wind gets up and blows past them to
 * where they want to go, round the hills and over the water, and nobody else sees it.
 *
 * Where to, is said by what is in the hand:
 *
 * | in the hand | where the wind goes |
 * |---|---|
 * | nothing of these | home, to the bed |
 * | a plain compass | nowhere: the compass remembers this place |
 * | a compass that remembers | to that place |
 * | a recovery compass | to where one died last |
 * | a map with a mark on it | to the mark |
 *
 * The rest of it are the hands themselves, which do not miss ([SureHand]): that needs no casting.
 */
class Navigation : ActiveAbility(AbilityIdentity.of("tyrant_sea_memory")) {

    override val displayName: Component = Component.literal("Навігація")

    override val spiritualityCost: Int = 15

    override fun cooldownSeconds(sequence: Sequence): Int = COOLDOWN_SECONDS

    override fun description(sequence: Sequence): Component = Component.literal(
        "Лише для ваших очей здіймається вітер: ${TICKS / TICKS_PER_SECOND} с трава, листя й крони дерев хиляться туди, куди вам треба. Куди саме, каже річ у руці.\n" +
            "▪ Порожня рука: додому, до ліжка\n" +
            "▪ Компас: запам'ятає це місце, а далі вестиме до нього\n" +
            "▪ Компас відновлення: туди, де ви востаннє загинули\n" +
            "▪ Карта скарбу чи дослідника: до позначки\n" +
            "▪ Точна рука, діє завжди: кинуте вами летить у того, на кого дивитесь, до ${SureHand.RANGE.toInt()} бл.",
    )

    override fun cast(context: CastContext): AbilityOutcome {
        Anger.unsteady(context.caster)?.let { return it }
        val caster = context.caster
        val level = context.level
        val thing = caster.mainHandItem
        if (thing.`is`(Items.COMPASS) && remembered(thing) == null) {
            thing.set(DataComponents.LODESTONE_TRACKER, LodestoneTracker(Optional.of(GlobalPos.of(level.dimension(), caster.blockPosition())), false))
            level.playSound(null, caster.x, caster.eyeY, caster.z, ModSounds.PLACE_REMEMBERED, SoundSource.PLAYERS, 0.8f, 1f)
            return AbilityOutcome.Done()
        }
        val place = when {
            thing.`is`(Items.COMPASS) -> remembered(thing)
            thing.`is`(Items.RECOVERY_COMPASS) -> caster.lastDeathLocation.orElse(null) ?: return AbilityOutcome.failed("Ви ще не помирали")
            thing.`is`(Items.FILLED_MAP) -> marked(context, thing) ?: return AbilityOutcome.failed("На цій карті немає позначки")
            else -> (caster.respawnConfig?.respawnData() ?: level.server.overworld().respawnData).globalPos()
        } ?: return AbilityOutcome.failed("Компас нічого не пам'ятає")
        if (place.dimension() != level.dimension()) return AbilityOutcome.failed("Це місце в іншому світі, вітер туди не дме")
        val to = Vec3.atBottomCenterOf(place.pos())
        if (flat(to, caster.position()) < THERE) return AbilityOutcome.failed("Ви вже на місці")

        val scheduling = context.scheduling
        ModChannels.WORLD_EFFECT.sendTo(listOf(caster), TyrantShape.Guide(to, TICKS))
        privateSound(caster, caster.eyePosition, ModSounds.WIND_GUIDES, 0.8f)
        context.session {
            try {
                while (ticksAlive < TICKS) {
                    waitTicks(LOOKS)
                    val guided = owner ?: break
                    if (guided.level() !== level || flat(to, guided.position()) < THERE) break
                    if (ticksAlive % GUST < LOOKS) privateSound(guided, guided.eyePosition.add(to.subtract(guided.position()).normalize().scale(4.0)), ModSounds.WIND_GUIDES, 0.5f, 0.9f + guided.random.nextFloat() * 0.2f)
                }
            } finally {
                // Another wind may be blowing already in place of this one.
                if (isActive || !scheduling.isRunning(ownerId, identity)) owner?.let { ModChannels.WORLD_EFFECT.sendTo(listOf(it), TyrantShape.Guide(null, 0)) }
            }
        }
        return AbilityOutcome.Done()
    }

    private fun remembered(compass: ItemStack): GlobalPos? = compass.get(DataComponents.LODESTONE_TRACKER)?.target()?.orElse(null)

    /** The nearest of the marks the map was drawn with, or of the banners put on it since. */
    private fun marked(context: CastContext, map: ItemStack): GlobalPos? {
        val here = context.caster.position()
        val drawn = MapItem.getSavedData(map, context.level)
        val marks = map.get(DataComponents.MAP_DECORATIONS)?.decorations()?.values.orEmpty().map { Vec3(it.x(), here.y, it.z()) } +
            drawn?.banners.orEmpty().map { Vec3.atBottomCenterOf(it.pos()) }
        return marks.minByOrNull { flat(it, here) }?.let { GlobalPos.of(drawn?.dimension ?: context.level.dimension(), net.minecraft.core.BlockPos.containing(it)) }
    }

    private fun flat(a: Vec3, b: Vec3): Double = a.subtract(b).horizontalDistance()

    private companion object {
        const val COOLDOWN_SECONDS = 8
        const val TICKS = 600
        const val LOOKS = 5
        /** How often it is heard. */
        const val GUST = 100
        const val THERE = 4.0
    }
}
