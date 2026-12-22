package me.vangoo.mysteries.pathways.door.abilities

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.RgbColor
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.SelectiveVisibility
import me.vangoo.mysteries.ability.context.on
import me.vangoo.mysteries.effect.ModParticles
import me.vangoo.mysteries.event.IncomingDamage
import me.vangoo.mysteries.event.MobTargeting
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Trick
import me.vangoo.mysteries.pathways.death.Spirits
import me.vangoo.mysteries.pathways.door.Diversions
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.PositionMoveRotation
import net.minecraft.world.entity.Relative
import net.minecraft.world.entity.decoration.Mannequin
import net.minecraft.world.item.component.ResolvableProfile
import net.minecraft.world.phys.Vec3

/**
 * Door, Seq. 8 (Trickmaster): **Vanishing Trick**.
 *
 * Nobody sees the Trickmaster go, because while everyone is looking elsewhere somebody still stands in their place: the
 * same face, the same clothes, finishing the same step. Two seconds later the clothes turn out to be empty. A blow
 * scatters them at once.
 *
 * ## Only while they look elsewhere
 *
 * The trick has no strength of its own: with every eye on the Trickmaster the hand closes on nothing. It wants a
 * distraction, their own or anybody's ([Diversions]) — the novel's tricks work in pairs, and this is the second half.
 *
 * ## A real body for a decoy
 *
 * The one left behind is a vanilla [Mannequin] with the player's profile and clothes. Mobs turn on it, arrows stick in
 * it, the client draws it like any player, so there is nothing to tell it by except that it says nothing and does not
 * turn round. It is [Spirits.EPHEMERAL]: one caught by a server stop never comes back from disk.
 */
class EscapeTrick : ActiveAbility(AbilityIdentity.of("door_escape_trick")) {

    override val displayName: Component = Component.literal("Трюк зі зникненням")

    override val spiritualityCost: Int = 35

    override fun cooldownSeconds(sequence: Sequence): Int = COOLDOWN_SECONDS

    override fun description(sequence: Sequence): Component = Component.literal(
        "Ви вже там, куди дивились, а на старому місці досі хтось стоїть.\n" +
            "▪ Діє лише коли всі відволіклись: одразу після Відволікання, вибуху, грому, рогу чи чужої сили поруч\n" +
            "▪ Переносить на ${reach(sequence).toInt()} бл. у бік погляду\n" +
            "▪ Двійник стоїть ${"${DECOY_TICKS / TICKS_PER_SECOND.toDouble()}".replace('.', ',')} с, істоти нападають на нього. Удар його розсипає\n" +
            "▪ Відкат ${COOLDOWN_SECONDS} с",
    )

    override fun cast(context: CastContext): AbilityOutcome {
        val caster = context.caster
        val level = context.level
        if (!Diversions.open(caster)) return AbilityOutcome.failed("Усі дивляться на вас")

        val look = context.look
        // A step back from the wall: the player does not fit exactly in its plane.
        val aim = caster.pick(reach(context.sequence), 1f, false).location.subtract(look.scale(CLEARANCE))
        val landing = safeSpot(level, aim) ?: return AbilityOutcome.failed("Там немає безпечного місця")
        if (landing.distanceTo(context.origin) < CLOSEST) return AbilityOutcome.failed("Тут немає куди зникнути")

        trick(caster, Trick(Trick.Kind.FOLD, landing, entity = caster.id, ticks = FOLD_TICKS))
        // The sight folds shut first, and only then the body is elsewhere.
        later(context.scheduling, FOLD_TICKS / 2) {
            if (caster.isAlive && !caster.isRemoved && caster.level() === level) swap(context, level, caster, landing)
        }
        return AbilityOutcome.Done()
    }

    private fun swap(context: CastContext, level: ServerLevel, caster: ServerPlayer, landing: Vec3) {
        val from = caster.position()
        val decoy = decoy(level, caster)
        // Their clients would draw the body sliding from one place to the other. It is not there to be seen until it has.
        val watching = PlayerLookup.tracking(caster).filter { it !== caster }
        watching.forEach { SelectiveVisibility.hide(caster, it) }
        caster.connection.teleport(PositionMoveRotation(landing, Vec3.ZERO, 0f, 0f), Relative.ROTATION)
        caster.resetFallDistance()
        sound(level, from, SoundEvents.BOOK_PAGE_TURN, 0.5f, 0.7f)
        later(context.scheduling, UNSEEN_TICKS) {
            if (!caster.isRemoved) watching.filter { !it.isRemoved && it.level() === caster.level() }.forEach { SelectiveVisibility.show(caster, it) }
        }
        standIn(context, level, caster, decoy)
    }

    /** What the body left behind does until it falls: finishes the step, draws the blows, gives itself away. */
    private fun standIn(context: CastContext, level: ServerLevel, caster: ServerPlayer, decoy: Mannequin) {
        val stride = caster.knownMovement.multiply(1.0, 0.0, 1.0).let { if (it.length() > MAX_STRIDE) it.normalize().scale(MAX_STRIDE) else it }
        level.getEntitiesOfClass(Mob::class.java, decoy.boundingBox.inflate(FOLLOWED)) { it.target === caster }.forEach { it.target = decoy }
        context.events.on<MobTargeting>(DECOY_TICKS) { if (!decoy.isRemoved && it.target === caster) it.deny() }
        context.events.on<IncomingDamage>(DECOY_TICKS + 1) { event ->
            if (event.victim !== decoy) return@on
            event.cancel()
            if (!decoy.isRemoved) scatter(level, decoy)
        }
        lasting(context.scheduling, DECOY_TICKS, period = 1, end = { if (!decoy.isRemoved) collapse(level, decoy) }) { age ->
            if (age <= STRIDE_TICKS) decoy.setDeltaMovement(stride.x, decoy.deltaMovement.y, stride.z)
            !decoy.isRemoved
        }
    }

    private fun decoy(level: ServerLevel, caster: ServerPlayer): Mannequin {
        val decoy = Mannequin(EntityTypes.MANNEQUIN, level)
        decoy.snapTo(caster.x, caster.y, caster.z, caster.yRot, caster.xRot)
        decoy.setYBodyRot(caster.yBodyRot)
        decoy.setYHeadRot(caster.yHeadRot)
        decoy.setComponent(DataComponents.PROFILE, ResolvableProfile.createResolved(caster.gameProfile))
        decoy.setHideDescription(true)
        decoy.customName = caster.displayName
        decoy.isCustomNameVisible = true
        decoy.mainArm = caster.mainArm
        decoy.pose = caster.pose
        EquipmentSlot.entries.forEach { slot -> decoy.setItemSlot(slot, caster.getItemBySlot(slot).copy()) }
        level.addFreshEntity(decoy)
        decoy.addTag(Spirits.EPHEMERAL)
        return decoy
    }

    /** Its time is up: there was nobody in the clothes. */
    private fun collapse(level: ServerLevel, decoy: Mannequin) {
        trick(level, Trick(Trick.Kind.HUSK, decoy.position(), entity = decoy.id))
        sound(level, decoy.position(), SoundEvents.ARMOR_EQUIP_LEATHER.value(), 0.8f, 0.6f)
        decoy.discard()
    }

    /** It was struck: black scraps, and nobody there. */
    private fun scatter(level: ServerLevel, decoy: Mannequin) {
        val middle = decoy.position().add(0.0, decoy.bbHeight * 0.55, 0.0)
        level.sendParticles(ModParticles.scrap(BLACK), middle.x, middle.y, middle.z, 46, 0.22, 0.5, 0.22, 0.09)
        level.sendParticles(ModParticles.scrap(LINING), middle.x, middle.y, middle.z, 10, 0.22, 0.5, 0.22, 0.09)
        sound(level, decoy.position(), SoundEvents.WOOL_BREAK, 1f, 0.8f)
        decoy.discard()
    }

    private fun reach(sequence: Sequence): Double = if (sequence.level <= FARTHER_FROM_SEQUENCE) FAR_REACH else NEAR_REACH

    companion object {
        private const val COOLDOWN_SECONDS = 10
        private const val NEAR_REACH = 6.0
        private const val FAR_REACH = 12.0
        private const val FARTHER_FROM_SEQUENCE = 7
        private const val CLEARANCE = 0.6
        private const val CLOSEST = 1.5
        private const val FOLD_TICKS = 5
        private const val UNSEEN_TICKS = 4
        /** Long enough to outlast the white of a flash ([Trick.WHITE_TICKS]): whoever was blinded must still find somebody there. */
        const val DECOY_TICKS = 70
        private const val STRIDE_TICKS = 10
        private const val MAX_STRIDE = 0.28
        private const val FOLLOWED = 32.0
        private val BLACK = RgbColor.of(22, 20, 28)
        private val LINING = RgbColor.of(86, 62, 120)
    }
}
