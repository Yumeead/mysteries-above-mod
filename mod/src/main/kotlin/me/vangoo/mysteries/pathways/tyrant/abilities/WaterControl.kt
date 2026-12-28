package me.vangoo.mysteries.pathways.tyrant.abilities

import me.vangoo.domain.services.SequenceScaler
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityMode
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.SessionScope
import me.vangoo.mysteries.ability.session
import me.vangoo.mysteries.ability.sessionRunning
import me.vangoo.mysteries.ability.stopSession
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.TyrantShape
import me.vangoo.mysteries.pathways.tyrant.Billow
import me.vangoo.mysteries.pathways.tyrant.Film
import me.vangoo.mysteries.pathways.tyrant.Spring
import me.vangoo.mysteries.pathways.tyrant.Swell
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.Vec3

/**
 * Tyrant, from Seq. 7 (Seafarer) up: **Command of water**. All the great shapes a Tyrant gives to water are one power; which of
 * them, is chosen on the wheel.
 *
 * - **Wave**: azure lights cross before the chest, and a wall of water rises out of them and rolls away ([Billow]).
 * - **Film**: a clot of water flies into a face and closes over the head ([Film]).
 *
 * It is drawn from what water there is about ([Spring]); where all is dry it comes out of the palms, and there is a third less
 * of it. Called upon again while its water stands, it lets the water go: that costs nothing.
 */
class WaterControl : ActiveAbility(AbilityIdentity.of("tyrant_water_control")) {

    override val displayName: Component = Component.literal("Володіння водою")

    override val spiritualityCost: Int = 60

    override fun cooldownSeconds(sequence: Sequence): Int = COOLDOWN_SECONDS

    override fun modes(sequence: Sequence): List<AbilityMode> = listOf(
        AbilityMode(WAVE, Component.literal("Хвиля")),
        AbilityMode(FILM, Component.literal("Плівка")),
    )

    override fun description(sequence: Sequence): Component = Component.literal(
        "Вода слухається ваших рук. Поруч вода чи дощ: сила повна; сухо: вода виступає з долонь, і її на третину менше.\n" +
            "▪ Хвиля: вал до ${TyrantShape.Wave.reach(true).toInt()} бл. несе всіх із собою, шкода ${contact(sequence)}, об стіну ще ${slam(sequence)}. За стовпом чи блоком від неї можна сховатись\n" +
            "▪ Плівка: до ${FILM_RANGE.toInt()} бл., обтягує голову на ${FILM_TICKS / TICKS_PER_SECOND} с. Повітря тане, далі шкода ${choke(sequence)}/с, а сили голосу зриваються\n" +
            "▪ Плівку знімають вогонь, вода й важкий удар по вас. Нежить і риби не дихають\n" +
            "▪ Повторне застосування розсіює воду, відкат ${COOLDOWN_SECONDS} с",
    )

    override fun contestedTarget(context: CastContext): LivingEntity? =
        if (mode(context) == FILM && !context.sessionRunning) context.targeting.lookingAt(FILM_RANGE) else null

    override fun cast(context: CastContext): AbilityOutcome {
        if (context.sessionRunning) {
            context.stopSession()
            // The ticket is never settled: to let go of what is one's own is free.
            return AbilityOutcome.Awaiting()
        }
        val spring = Spring.near(context.caster)
        return if (mode(context) == FILM) film(context, spring) else wave(context, spring)
    }

    // ── The wave ─────────────────────────────────────────────────────────────

    private fun wave(context: CastContext, spring: Spring): AbilityOutcome {
        val caster = context.caster
        val look = context.look
        val way = Vec3(look.x, 0.0, look.z).let { if (it.lengthSqr() < 1e-4) Vec3.directionFromRotation(0f, caster.yRot) else it.normalize() }
        val ahead = caster.position().add(way.scale(if (spring.full) 3.0 else 2.3))
        // Before a wall there is nowhere for it to stand up: it rises where its caster is.
        val from = Swell.floor(context.level, caster, ahead, 1.2, 4.0)?.let { Vec3(ahead.x, it, ahead.z) }
            ?: Swell.floor(context.level, caster, caster.position(), 0.6, 4.0)?.let { Vec3(caster.x, it, caster.z) }
            ?: return AbilityOutcome.failed("Хвилі нізвідки здійнятися: під ногами порожньо")
        val share = if (spring.full) 1f else DRY
        val told = TyrantShape.Wave(--waves, from, way, spring.full)
        val billow = Billow(told, Swell(contact(context.sequence) * share, slam(context.sequence) * share, key = told.id))

        tell(caster, TyrantShape.Draw(caster.id, spring.at, TyrantShape.Wave.GATHER, lights = true))
        tell(caster, told)
        sound(caster, caster.position(), ModSounds.TIDE_GATHER)
        held(context) {
            var end = Billow.End.SPENT
            var at = from
            try {
                waitTicks(TyrantShape.Wave.GATHER)
                owner?.let { sound(it, at, ModSounds.WAVE_ROLLS) }
                var gone = 0.0
                var tick = 0
                while (true) {
                    end = billow.roll(owner ?: break)
                    gone += TyrantShape.Wave.pace(tick++, gone, told.full)
                    at = from.add(way.scale(gone))
                    if (end != Billow.End.ROLLS) break
                    waitTicks(1)
                }
            } finally {
                if (end == Billow.End.ROLLS) billow.fall()
                owner?.let {
                    tell(it, TyrantShape.Break(told.id, end == Billow.End.WALL))
                    sound(it, at, ModSounds.TIDE_CRASH)
                }
            }
        }
        return AbilityOutcome.Done()
    }

    // ── The film ─────────────────────────────────────────────────────────────

    private fun film(context: CastContext, spring: Spring): AbilityOutcome {
        val caster = context.caster
        val prey = context.targeting.lookingAt(FILM_RANGE) ?: return AbilityOutcome.failed("Немає цілі на лінії зору")
        if (!Film.breathes(prey)) return AbilityOutcome.failed("Ціль не дихає, плівка їй не завадить")
        if (prey.isInWater) return AbilityOutcome.failed("У воді плівка розчиниться")
        val ticks = (FILM_TICKS * if (spring.full) 1f else DRY).toInt()
        val harm = choke(context.sequence).toFloat()

        tell(caster, TyrantShape.Draw(caster.id, spring.at, GATHERS, lights = false))
        sound(caster, caster.position(), ModSounds.WATER_DRAWN)
        held(context) {
            try {
                waitTicks(GATHERS)
                owner?.let {
                    tell(it, TyrantShape.Clot(it.id, prey.id))
                    waitTicks(TyrantShape.Clot.FLIGHT)
                }
                val by = owner ?: return@held
                if (!prey.isAlive || prey.level() !== by.level()) return@held
                Film.wrap(prey, by, ticks, harm)
                sound(by, prey.eyePosition, ModSounds.FILM_CLOSES)
                while (Film.covers(prey)) waitTicks(1)
            } finally {
                Film.takeOff(prey)
            }
        }
        return AbilityOutcome.Done()
    }

    // ── Both ─────────────────────────────────────────────────────────────────

    /** As long as the water stands it may be let go, so the cooldown waits for it and is then as much shorter. */
    private fun held(context: CastContext, body: suspend SessionScope.() -> Unit) {
        val cooldowns = context.cooldowns
        context.session {
            try {
                waitTicks(1)
                cooldowns.clear(ownerId, identity)
                body()
            } finally {
                cooldowns.set(ownerId, identity, (COOLDOWN_SECONDS - ticksAlive.toInt() / TICKS_PER_SECOND).coerceAtLeast(1))
            }
        }
    }

    private fun tell(caster: ServerPlayer, shape: TyrantShape) = ModChannels.WORLD_EFFECT.sendTo(PlayerLookup.tracking(caster) + caster, shape)

    private fun sound(caster: ServerPlayer, at: Vec3, sound: SoundEvent) =
        caster.level().playSound(null, at.x, at.y, at.z, sound, SoundSource.PLAYERS, 1f, 0.95f + caster.random.nextFloat() * 0.1f)

    private fun contact(sequence: Sequence): Int = scale(4, sequence, SequenceScaler.ScalingStrategy.MODERATE)
    private fun slam(sequence: Sequence): Int = scale(6, sequence, SequenceScaler.ScalingStrategy.MODERATE)
    private fun choke(sequence: Sequence): Int = scale(2, sequence, SequenceScaler.ScalingStrategy.MODERATE)

    companion object {
        const val WAVE = "wave"
        const val FILM = "film"
        private const val COOLDOWN_SECONDS = 15
        private const val FILM_RANGE = 20.0
        private const val FILM_TICKS = 160
        private const val GATHERS = 8
        private const val DRY = 2 / 3f
        private var waves = 0
    }
}
