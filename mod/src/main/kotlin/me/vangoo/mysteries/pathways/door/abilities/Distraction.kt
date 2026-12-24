package me.vangoo.mysteries.pathways.door.abilities

import me.vangoo.mysteries.effect.sound
import me.vangoo.mysteries.effect.later
import me.vangoo.mysteries.effect.lasting
import me.vangoo.mysteries.effect.trick
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityMode
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.context.Events
import me.vangoo.mysteries.ability.context.Scheduling
import me.vangoo.mysteries.ability.context.on
import me.vangoo.mysteries.effect.flare
import me.vangoo.mysteries.event.MobTargeting
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Trick
import me.vangoo.mysteries.pathways.door.Diversions
import me.vangoo.mysteries.pathways.door.Veil
import me.vangoo.mysteries.pathways.door.Veils
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.BlockParticleOption
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.ai.memory.MemoryModuleType
import net.minecraft.world.entity.monster.Enemy
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.block.LightBlock
import net.minecraft.world.level.gameevent.GameEvent
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.UUID

/**
 * Door, Seq. 8 (Trickmaster): **Distraction**.
 *
 * "They looked at my hand, and I was already gone." Four ways to make everyone look elsewhere, and none of them hurts:
 *
 * - **Flash** blinds whoever was looking. Not the ones who turned away or ducked: it is their own eyes that betray them.
 *   They see nothing but white for [Trick.WHITE_TICKS], and the Trickmaster is elsewhere before it thins.
 * - **Bang**: a blast with nothing in it, wherever the Trickmaster looks. Mobs go to see, those beside it go half deaf.
 * - **Black curtain**: a cloth out of the fist, hanging in the air. Mobs do not see through it; a blow brings it down.
 * - **Fog** out of the sleeve: nobody sees farther than an arm or two in it, the Trickmaster included.
 *
 * Whichever it is, for three seconds everyone is looking elsewhere, and that is what the Vanishing Trick waits for
 * ([Diversions]).
 *
 * What is left standing (a cloth, a fog) outlives the next cast, so it is scheduled ([lasting]) and not a session.
 */
class Distraction : ActiveAbility(AbilityIdentity.of(Diversions.DISTRACTION)) {

    override val displayName: Component = Component.literal("Відволікання")

    override val spiritualityCost: Int = 30

    override fun cooldownSeconds(sequence: Sequence): Int = COOLDOWN_SECONDS

    override fun modes(sequence: Sequence): List<AbilityMode> = listOf(
        AbilityMode(FLASH, Component.literal("Спалах")),
        AbilityMode(BANG, Component.literal("Гуркіт")),
        AbilityMode(CURTAIN, Component.literal("Чорна завіса")),
        AbilityMode(FOG, Component.literal("Туман")),
    )

    override fun description(sequence: Sequence): Component = Component.literal(
        "Поки всі дивляться не туди, ви встигаєте зникнути.\n" +
            "▪ Спалах: сліпить тих, хто дивився на вас, до ${FLASH_RADIUS.toInt()} бл. Рятує відвернутись або присісти\n" +
            "▪ Гуркіт: вибух без вибуху, куди дивитесь, до ${BANG_REACH.toInt()} бл. Істоти йдуть на звук, люди поруч глухнуть\n" +
            "▪ Чорна завіса: тканина в повітрі на ${CURTAIN_TICKS / TICKS_PER_SECOND} с. Істоти крізь неї не бачать, удар її зриває\n" +
            "▪ Туман: ${Trick.FOG_RADIUS.toInt()} бл. довкола на ${FOG_TICKS / TICKS_PER_SECOND} с. Розвіє вітер, у дощ тане вдвічі швидше\n" +
            "▪ Далі ${Diversions.WINDOW_TICKS / TICKS_PER_SECOND} с можна виконати Трюк зі зникненням\n" +
            "▪ Відкат ${COOLDOWN_SECONDS} с",
    )

    override fun cast(context: CastContext): AbilityOutcome {
        when (mode(context)) {
            BANG -> bang(context)
            CURTAIN -> curtain(context)
            FOG -> fog(context)
            else -> flash(context)
        }
        return AbilityOutcome.Done()
    }

    // ── Flash ────────────────────────────────────────────────────────────────────

    private fun flash(context: CastContext) = flash(context.scheduling, context.events, context.level, context.caster) { true }

    /** A scrap of flash paper in the hand of [caster]: it blinds whoever was looking, of those it [blinds] at all. */
    internal fun flash(scheduling: Scheduling, events: Events, level: ServerLevel, caster: LivingEntity, blinds: (LivingEntity) -> Boolean) {
        trick(level, Trick(Trick.Kind.PAPER, caster.eyePosition, entity = caster.id))
        sound(level, caster.position(), SoundEvents.FLINTANDSTEEL_USE, 0.5f, 1.8f)
        later(scheduling, Trick.FLARE_TICKS) {
            if (caster.isRemoved) return@later
            // The hand is where the light is: just ahead of the eyes, not in them.
            val light = caster.eyePosition.add(caster.lookAngle.scale(0.6))
            flare(scheduling, level, BlockPos.containing(light), FLARE_LIGHT_TICKS, FLARE_LIGHT)
            level.playSound(null, light.x, light.y, light.z, SoundEvents.FIREWORK_ROCKET_BLAST, SoundSource.PLAYERS, 1.2f, 1.7f)
            val caught = level.getEntitiesOfClass(LivingEntity::class.java, AABB.ofSize(light, FLASH_RADIUS * 2, FLASH_RADIUS * 2, FLASH_RADIUS * 2)) {
                it !== caster && it.isAlive && blinds(it) && saw(it, caster, light)
            }
            dazzled(events, caught.filterIsInstance<Mob>())
            caught.filterIsInstance<ServerPlayer>().forEach {
                trick(it, Trick(Trick.Kind.DAZZLE, light, ticks = DAZZLE_TICKS))
            }
        }
    }

    /** Whether the light got into [body]'s eyes: near, open to it, and turned that way. Ducking hides them. */
    internal fun saw(body: LivingEntity, caster: LivingEntity, light: Vec3 = caster.eyePosition): Boolean {
        val way = light.subtract(body.eyePosition)
        return way.length() <= FLASH_RADIUS && !body.isCrouching &&
            body.getViewVector(1f).dot(way.normalize()) > FIELD_OF_VIEW && body.hasLineOfSight(caster)
    }

    // ── Bang ─────────────────────────────────────────────────────────────────────

    private fun bang(context: CastContext) {
        val level = context.level
        val hit = context.caster.pick(BANG_REACH, 1f, false)
        val at = hit.location.subtract(context.look.scale(0.4))
        blast(level, context.caster, at)
        val curious = level.getEntitiesOfClass(Mob::class.java, AABB.ofSize(at, HEARD * 2, HEARD * 2, HEARD * 2)) { it is Enemy && it.isAlive }
        dazzled(context.events, curious)
        curious.forEach { mob ->
            mob.lookControl.setLookAt(at.x, at.y, at.z)
            mob.navigation.moveTo(at.x, at.y, at.z, 1.1)
        }
    }

    /** The blast itself, with nothing in it: noise, dust, and ringing ears for whoever stands by. */
    internal fun blast(level: ServerLevel, caster: LivingEntity, at: Vec3) {
        trick(level, Trick(Trick.Kind.BANG, at))
        level.playSound(null, at.x, at.y, at.z, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.PLAYERS, 4f, 0.9f)
        // Sculk and wardens hear it as they would a blast.
        level.gameEvent(GameEvent.EXPLODE, at, GameEvent.Context.of(caster))
        shakeDust(level, at)
        level.players().filter { it !== caster && it.position().distanceTo(at) <= DEAFENED }
            .forEach { trick(it, Trick(Trick.Kind.DEAF, at, ticks = DEAF_TICKS)) }
    }

    /** Dust off whatever surfaces are near: the only thing a blast that was not there leaves. */
    private fun shakeDust(level: ServerLevel, at: Vec3) {
        val centre = BlockPos.containing(at)
        for (pos in BlockPos.betweenClosed(centre.offset(-3, -3, -3), centre.offset(3, 3, 3))) {
            val state = level.getBlockState(pos)
            if (state.isAir || level.random.nextInt(3) != 0) continue
            val below = level.getBlockState(pos.below()).isAir
            if (!below && !level.getBlockState(pos.above()).isAir) continue
            val y = if (below) pos.y - 0.05 else pos.y + 1.05
            level.sendParticles(BlockParticleOption(ParticleTypes.FALLING_DUST, state), pos.x + 0.5, y, pos.z + 0.5, 2, 0.3, 0.0, 0.3, 0.0)
        }
    }

    // ── Curtain ──────────────────────────────────────────────────────────────────

    private fun curtain(context: CastContext) {
        val level = context.level
        val ahead = horizontal(context.look)
        val chest = context.origin.add(0.0, 1.2, 0.0)
        val wall = level.clip(ClipContext(chest, chest.add(ahead.scale(CURTAIN_AHEAD)), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, context.caster))
        val gap = if (wall.type == HitResult.Type.MISS) CURTAIN_AHEAD else (wall.location.distanceTo(chest) - 0.2).coerceAtLeast(0.4)
        val at = context.origin.add(ahead.scale(gap))
        val veil = Veil(level, at, ahead)
        trick(level, Trick(Trick.Kind.CURTAIN, at, ahead, context.caster.id, CURTAIN_TICKS))
        sound(level, at, SoundEvents.WOOL_PLACE, 1f, 0.6f)
        sound(level, at, SoundEvents.ARMOR_EQUIP_LEATHER.value(), 1f, 0.6f)

        hide(context, veil, CURTAIN_TICKS) { age ->
            if (age < Trick.CLOTH_OPEN) return@hide
            val struck = torn(veil) ?: return@hide
            Veils.lower(veil)
            trick(level, Trick(Trick.Kind.RIP, at, struck))
            sound(level, at, SoundEvents.WOOL_BREAK, 1.2f, 0.7f)
            sound(level, at, SoundEvents.SHEEP_SHEAR, 0.8f, 0.7f)
        }
        later(context.scheduling, CURTAIN_TICKS) { if (Veils.stands(veil)) sound(level, at, SoundEvents.WOOL_FALL, 1f, 0.6f) }
    }

    /** Where the cloth is struck this tick: something flying through it, or a blow swung across it. */
    private fun torn(veil: Veil): Vec3? {
        val near = AABB.ofSize(veil.at.add(0.0, 1.5, 0.0), 12.0, 8.0, 12.0)
        veil.level.getEntitiesOfClass(Projectile::class.java, near).forEach { shot ->
            veil.crossing(Vec3(shot.xo, shot.yo, shot.zo), shot.position().add(shot.deltaMovement))?.let { return it }
        }
        veil.level.getEntitiesOfClass(LivingEntity::class.java, near) { it.swinging && it.swingTime == 1 }.forEach { body ->
            veil.crossing(body.eyePosition, body.eyePosition.add(body.lookAngle.scale(BLOW_REACH)))?.let { return it }
        }
        return null
    }

    // ── Fog ──────────────────────────────────────────────────────────────────────

    private fun fog(context: CastContext) {
        val at = context.origin
        val ticks = if (context.level.isRainingAt(context.caster.blockPosition().above())) FOG_TICKS / 2 else FOG_TICKS
        trick(context.level, Trick(Trick.Kind.FOG, at, entity = context.caster.id, ticks = ticks))
        sound(context.level, at, SoundEvents.BREEZE_IDLE_GROUND, 1f, 0.6f)
        sound(context.level, at, SoundEvents.FIRE_EXTINGUISH, 0.3f, 0.5f)
        hide(context, Veil(context.level, at, null), ticks) {}
    }

    // ── What mobs lose sight of ──────────────────────────────────────────────────

    /** Raises [veil] for [ticks]: mobs whose mark is behind it lose it, and cannot find it again while it stands. */
    private fun hide(context: CastContext, veil: Veil, ticks: Int, each: (Int) -> Unit) {
        Veils.raise(veil)
        context.events.on<MobTargeting>(ticks) { event ->
            if (event.mob.level() === veil.level && Veils.stands(veil) && veil.hides(event.mob.eyePosition, event.target.eyePosition)) event.deny()
        }
        lasting(context.scheduling, ticks, period = 1, end = { Veils.lower(veil) }) { age ->
            if (Veils.stands(veil)) each(age)
            if (age % SIGHT_PERIOD == 0) {
                veil.level.getEntitiesOfClass(Mob::class.java, AABB.ofSize(veil.at, HEARD * 2, HEARD * 2, HEARD * 2)).forEach { mob ->
                    val mark = mob.target ?: mob.brain.getMemoryInternal(MemoryModuleType.ATTACK_TARGET)?.orElse(null) ?: return@forEach
                    if (veil.hides(mob.eyePosition, mark.eyePosition)) forget(mob)
                }
            }
            Veils.stands(veil)
        }
    }

    /** [mobs] forget whom they were after and cannot pick anyone for [DAZZLE_TICKS]. */
    private fun dazzled(events: Events, mobs: List<Mob>) {
        if (mobs.isEmpty()) return
        val blind: Set<UUID> = mobs.mapTo(HashSet()) { it.uuid }
        mobs.forEach(::forget)
        events.on<MobTargeting>(DAZZLE_TICKS) { if (it.mob.uuid in blind) it.deny() }
    }

    private fun forget(mob: Mob) {
        mob.target = null
        mob.brain.eraseMemory(MemoryModuleType.ATTACK_TARGET)
        mob.navigation.stop()
    }

    companion object {
        const val FLASH = "flash"
        const val BANG = "bang"
        const val CURTAIN = "curtain"
        const val FOG = "fog"

        private const val COOLDOWN_SECONDS = 10
        internal const val FLASH_RADIUS = 12.0
        /** The cosine of how far off centre a light still blinds: sixty degrees. */
        private const val FIELD_OF_VIEW = 0.5
        private const val DAZZLE_TICKS = 4 * TICKS_PER_SECOND
        private const val FLARE_LIGHT_TICKS = 5
        private const val FLARE_LIGHT = LightBlock.MAX_LEVEL
        private const val BANG_REACH = 15.0
        private const val HEARD = 24.0
        private const val DEAFENED = 8.0
        private const val DEAF_TICKS = 3 * TICKS_PER_SECOND
        private const val CURTAIN_TICKS = 8 * TICKS_PER_SECOND
        private const val CURTAIN_AHEAD = 2.2
        private const val BLOW_REACH = 3.2
        private const val FOG_TICKS = 10 * TICKS_PER_SECOND
        private const val SIGHT_PERIOD = 5
    }
}
