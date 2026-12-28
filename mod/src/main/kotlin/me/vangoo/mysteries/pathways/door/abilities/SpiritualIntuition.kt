package me.vangoo.mysteries.pathways.door.abilities

import me.vangoo.mysteries.pathways.common.Notebook
import me.vangoo.mysteries.pathways.common.AntiDivination
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityContext
import me.vangoo.mysteries.ability.PermanentPassiveAbility
import me.vangoo.mysteries.ability.Ticking
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.DoorShape
import me.vangoo.mysteries.pathways.common.DangerSense
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.tags.BlockTags
import net.minecraft.tags.FluidTags
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.monster.Enemy
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3

/**
 * Door, Seq. 7 (Astrologer): **Spiritual Intuition**.
 *
 * The sense of harm the Seer and the Sheriff have too ([DangerSense]), and the Door's own on top of it: **their doors warn
 * them**. What waits beyond a passage, a blink or the door back is felt before anyone goes through ([Threat.beyond]): the
 * rim reddens and the leaves tremble ([wary]).
 *
 * A warning would be worth little if the door carried its owner off all the same: a wary passage waits for them to walk
 * into it, and a blink into certain death wants to be asked twice (`DoorOpening`, `Blink`).
 */
class SpiritualIntuition : PermanentPassiveAbility(IDENTITY), Ticking {

    override val tickPeriodTicks: Int = DangerSense.SCAN_PERIOD_TICKS

    override val displayName: Component = Component.literal("Духовна інтуїція")

    override fun description(sequence: Sequence): Component = Component.literal(
        "Передчуваєте загрозу, а ваші двері попереджають про те, що за ними.\n" +
            "▪ Снаряд, натягнутий лук, озброєний ворог чи моб, що біжить до вас: обрис, дзвін і стрілка біля прицілу, видно лише вам\n" +
            "▪ Якщо за дверима ворог, лава чи прірва, обвід червоніє, а стулки тремтять\n" +
            "▪ Такі двері не затягують: щоб пройти, ступіть у них самі\n" +
            "▪ Миттєвий крок у лаву чи прірву спершу лише покаже червоні двері; повторіть, щоб ступити",
    )

    private val sense = DangerSense()

    override fun onActivate(context: AbilityContext) = sense.activate(context)

    override fun onDeactivate(context: AbilityContext) = sense.deactivate(context.caster.uuid)

    override fun tick(context: AbilityContext) = sense.scan(context)

    companion object {
        val IDENTITY: AbilityIdentity = AbilityIdentity.of("door_spiritual_intuition")
    }
}

/** What waits on the far side of a door. */
internal enum class Threat {
    NONE,

    /** Somebody who means harm. */
    FOE,

    /** The place itself kills: lava, fire, a fall. */
    DEADLY;

    companion object {
        private const val FOE_REACH = 6.0
        private const val DEADLY_FALL = 8

        /** What [owner] would feel of the spot at [feet], standing on this side; [NONE] for one without the intuition. */
        fun beyond(owner: ServerPlayer, level: ServerLevel, feet: BlockPos): Threat {
            if (AbilityServices.beyonders.of(owner.uuid)?.abilities.orEmpty().none { Notebook.source(it.identity.id) == SpiritualIntuition.IDENTITY.id }) return NONE
            // One who flies does not fall: over the Spirit World's void every blink would be "into a pit".
            val flies = level === owner.level() && owner.abilities.flying
            if (deadly(level, feet, flies)) return DEADLY
            val near = AABB.ofSize(Vec3.atCenterOf(feet), FOE_REACH * 2, FOE_REACH, FOE_REACH * 2)
            val foe = level.getEntitiesOfClass(LivingEntity::class.java, near) { it !== owner && it.isAlive && hostile(it, owner) }.any()
            return if (foe) FOE else NONE
        }

        /** A monster; or a player who struck the owner last. One hidden from divination is not felt. */
        private fun hostile(body: LivingEntity, owner: ServerPlayer): Boolean =
            body is Enemy || body is ServerPlayer && owner.lastHurtByMob === body && !AntiDivination.hides(body.uuid)

        /** Straight down to where they would stand: water breaks a fall, ground ends it, and what has neither is a pit. */
        private fun deadly(level: ServerLevel, feet: BlockPos, flies: Boolean): Boolean {
            for (down in 0..DEADLY_FALL) {
                val at = feet.below(down)
                val state = level.getBlockState(at)
                if (!state.fluidState.isEmpty) return state.fluidState.`is`(FluidTags.LAVA)
                if (state.`is`(BlockTags.FIRE)) return true
                val floor = at.below()
                if (level.getBlockState(floor).getCollisionShape(level, floor).isEmpty) continue
                return level.getBlockState(floor).`is`(Blocks.MAGMA_BLOCK) ||
                    BlockPos.betweenClosed(at.offset(-1, -1, -1), at.offset(1, 1, 1)).any { level.getFluidState(it).`is`(FluidTags.LAVA) }
            }
            return !flies
        }
    }
}

/** The door standing at [footing] feels what is beyond it: [owner] alone sees it redden and tremble. */
internal fun wary(owner: ServerPlayer, footing: Vec3) {
    ModChannels.WORLD_EFFECT.sendTo(owner, DoorShape.Jolt(footing, wary = true))
    privateSound(owner, footing.add(0.0, 1.0, 0.0), SoundEvents.NOTE_BLOCK_BELL.value(), 0.8f, 0.5f)
}
