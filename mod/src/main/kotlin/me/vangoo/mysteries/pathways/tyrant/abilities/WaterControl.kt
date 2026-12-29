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
import me.vangoo.mysteries.pathways.tyrant.Curtain
import me.vangoo.mysteries.pathways.tyrant.Deluge
import me.vangoo.mysteries.pathways.tyrant.Film
import me.vangoo.mysteries.pathways.tyrant.Slick
import me.vangoo.mysteries.pathways.tyrant.Spring
import me.vangoo.mysteries.pathways.tyrant.Swell
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.Vec3
import java.util.UUID

/**
 * Tyrant, from Seq. 7 (Seafarer) up: **Command of water**. All the great shapes a Tyrant gives to water are one power; which of
 * them, is chosen on the wheel.
 *
 * - **Wave**: azure lights cross before the chest, and a wall of water rises out of them and rolls away ([Billow]).
 * - **Film**: a clot of water flies into a face and closes over the head ([Film]).
 * - **Curtain** (from Seq. 6): a wall of water stands up in an arc where one looks ([Curtain]). Let go, it falls forward and is a wave.
 * - **Deluge** (from Seq. 5): a cloud, a ball of water under it, and a rain that eats whoever it finds in the open ([Deluge]).
 *
 * From Seq. 5 up a wave leaves behind it ground that nobody keeps their feet on ([Slick]).
 *
 * It is drawn from what water there is about ([Spring]); where all is dry it comes out of the palms, and there is a third less
 * of it. Called upon again while its water stands, it lets the water go: that costs nothing.
 */
class WaterControl : ActiveAbility(AbilityIdentity.of("tyrant_water_control")) {

    override val displayName: Component = Component.literal("Володіння водою")

    override val spiritualityCost: Int = 60

    override fun cooldownSeconds(sequence: Sequence): Int = COOLDOWN_SECONDS

    override fun modes(sequence: Sequence): List<AbilityMode> = buildList {
        add(AbilityMode(WAVE, Component.literal("Хвиля")))
        add(AbilityMode(FILM, Component.literal("Плівка")))
        if (sequence.level <= 6) add(AbilityMode(CURTAIN, Component.literal("Завіса")))
        if (sequence.level <= 5) add(AbilityMode(DELUGE, Component.literal("Їдка злива")))
    }

    override fun description(sequence: Sequence): Component = Component.literal(
        "Вода слухається ваших рук. Поруч вода чи дощ: сила повна; сухо: вода виступає з долонь, і її на третину менше.\n" +
            "▪ Хвиля: вал до ${TyrantShape.Wave.reach(true).toInt()} бл. несе всіх із собою, шкода ${contact(sequence)}, об стіну ще ${slam(sequence)}. За стовпом чи блоком від неї можна сховатись\n" +
            (if (sequence.level <= 5) "▪ За хвилею ${Slick.LASTS / TICKS_PER_SECOND} с лишається слизький слід: усі, крім вас, ковзають по ньому, як по синьому льоду\n" else "") +
            "▪ Плівка: до ${FILM_RANGE.toInt()} бл., обтягує голову на ${FILM_TICKS / TICKS_PER_SECOND} с. Повітря тане, далі шкода ${choke(sequence)}/с, а сили голосу зриваються\n" +
            "▪ Плівку знімають вогонь, вода й важкий удар по вас. Нежить і риби не дихають\n" +
            (if (sequence.level <= 6) "▪ Завіса: стіна води перед вами на ${TyrantShape.Curtain.TICKS / TICKS_PER_SECOND} с. Стріли, кулі, леза, промені й закляття нападників у ній в'язнуть, а ваші її минають. Хто пройде крізь неї, той мокрий і сповільнений. Повторне застосування валить її вперед хвилею\n" else "") +
            (if (sequence.level <= 5) "▪ Їдка злива: до ${AIMS.toInt()} бл., над ціллю під прицілом або там, куди дивитесь. За півтори секунди куля води лускає, і ${TyrantShape.Deluge.RAINS / TICKS_PER_SECOND} с у радіусі ${TyrantShape.Deluge.RADIUS.toInt()} бл. ллє дощ. Шкода ${corrodes(sequence)}/с, броня псується, вогонь гасне. Дах від нього рятує, відкат $DELUGE_REST с\n" else "") +
            "▪ Повторне застосування розсіює воду, відкат ${COOLDOWN_SECONDS} с",
    )

    override fun contestedTarget(context: CastContext): LivingEntity? =
        if (mode(context) == FILM && !context.sessionRunning) context.targeting.lookingAt(FILM_RANGE) else null

    override fun cast(context: CastContext): AbilityOutcome {
        if (context.sessionRunning) {
            // A curtain does not run off when it is let go: it goes on as a wave.
            val stands = Curtain.standing[context.caster.uuid]
            if (stands != null) stands.falls = true else context.stopSession()
            // The ticket is never settled: to let go of what is one's own is free.
            return AbilityOutcome.Awaiting()
        }
        val spring = Spring.near(context.caster)
        return when (mode(context)) {
            FILM -> film(context, spring)
            CURTAIN -> curtain(context, spring)
            DELUGE -> deluge(context, spring)
            else -> wave(context, spring)
        }
    }

    // ── The wave ─────────────────────────────────────────────────────────────

    private fun wave(context: CastContext, spring: Spring): AbilityOutcome {
        val caster = context.caster
        val way = level(context)
        val ahead = caster.position().add(way.scale(if (spring.full) 3.0 else 2.3))
        // Before a wall there is nowhere for it to stand up: it rises where its caster is.
        val from = Swell.floor(context.level, caster, ahead, 1.2, 4.0)?.let { Vec3(ahead.x, it, ahead.z) }
            ?: Swell.floor(context.level, caster, caster.position(), 0.6, 4.0)?.let { Vec3(caster.x, it, caster.z) }
            ?: return AbilityOutcome.failed("Хвилі нізвідки здійнятися: під ногами порожньо")
        val share = if (spring.full) 1f else DRY
        val told = TyrantShape.Wave(--waves, from, way, spring.full, slick(context))
        val billow = Billow(told, Swell(contact(context.sequence) * share, slam(context.sequence) * share, key = told.id))

        tell(caster, TyrantShape.Draw(caster.id, spring.at, TyrantShape.Wave.GATHER, lights = true))
        tell(caster, told)
        sound(caster, caster.position(), ModSounds.TIDE_GATHER)
        held(context) {
            roll(told, billow)
        }
        return AbilityOutcome.Done()
    }

    /** The wave [told] of, from the first of its gathering to the last of its foam. */
    private suspend fun SessionScope.roll(told: TyrantShape.Wave, billow: Billow) {
        var end = Billow.End.SPENT
        var at = told.from
        try {
            waitTicks(TyrantShape.Wave.GATHER)
            owner?.let { sound(it, at, ModSounds.WAVE_ROLLS) }
            var gone = 0.0
            var tick = 0
            while (true) {
                val by = owner ?: break
                end = billow.roll(by)
                if (told.slick) Slick.lay(by.level(), by.uuid, billow.under())
                gone += TyrantShape.Wave.pace(tick++, gone, told.full)
                at = told.from.add(told.way.scale(gone))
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

    // ── The curtain ──────────────────────────────────────────────────────────

    private fun curtain(context: CastContext, spring: Spring): AbilityOutcome {
        val caster = context.caster
        val way = level(context)
        val ahead = caster.position().add(way.scale(2.4))
        val foot = Swell.floor(context.level, caster, ahead, 1.2, 3.0) ?: return AbilityOutcome.failed("Завісі нема на чому стояти: попереду порожньо")
        val told = TyrantShape.Curtain(--waves, Vec3(ahead.x, foot, ahead.z), way, spring.full, caster.id)
        val share = if (spring.full) 1f else DRY
        val swell = { key: Int -> Swell(contact(context.sequence) * share, slam(context.sequence) * share, key = key) }

        tell(caster, TyrantShape.Draw(caster.id, spring.at, GATHERS, lights = false))
        tell(caster, told)
        sound(caster, told.from, ModSounds.CURTAIN_RISES)
        val curtain = Curtain(told, caster)
        val slick = slick(context)
        held(context) {
            Curtain.standing[ownerId] = curtain
            var open = true
            fun end(falls: Boolean) {
                if (!open) return
                open = false
                Curtain.standing.remove(ownerId, curtain)
                curtain.fall()
                owner?.let { tell(it, TyrantShape.Break(told.id, falls)) }
            }
            try {
                var age = 0
                while (age < TyrantShape.Curtain.TICKS && !(curtain.falls && age >= TyrantShape.Curtain.RISES)) {
                    val by = owner?.takeIf { it.level() === context.level } ?: return@held
                    // Until it has stood up there is nothing to be caught in.
                    if (++age > TyrantShape.Curtain.RISES / 2) curtain.tick(by, age)
                    waitTicks(1)
                }
                if (!curtain.falls) return@held
                end(falls = true)
                val wave = TyrantShape.Wave(--waves, told.from, way, told.full, slick)
                owner?.let { tell(it, wave) }
                roll(wave, Billow(wave, swell(wave.id)))
            } finally {
                end(falls = false)
            }
        }
        return AbilityOutcome.Done()
    }

    private fun slick(context: CastContext) = context.sequence.level <= 5

    // ── The deluge ───────────────────────────────────────────────────────────

    private fun deluge(context: CastContext, spring: Spring): AbilityOutcome {
        val caster = context.caster
        val level = context.level
        // Whoever is looked at has the cloud right above them; it is only over nobody that the look goes on to the ground.
        val mark = context.targeting.lookingAt(AIMS)
        // Looked at from afar the place may be a wall or nothing at all: the rain is meant for the ground before it.
        val near = mark?.position() ?: level.clip(ClipContext(context.eye, context.eye.add(context.look.scale(AIMS)), ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, caster)).location.subtract(context.look.scale(0.3))
        val ground = Swell.floor(level, mark ?: caster, near, 0.6, 12.0)
        // One who flies has it above them as well, however far the ground is.
        val foot = if (mark != null) maxOf(ground ?: near.y, near.y - FLIES) else ground ?: return AbilityOutcome.failed("Там немає землі, на яку впав би дощ")
        val at = Vec3(near.x, foot, near.z)
        val roof = level.clip(ClipContext(at.add(0.0, 0.5, 0.0), at.add(0.0, Deluge.HIGH, 0.0), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, caster)).location.y - foot
        if (roof < Deluge.LEAST) return AbilityOutcome.failed("Під таким дахом хмарі ніде зібратись")
        val told = TyrantShape.Deluge(--waves, at, (roof - 0.2).toFloat())
        val deluge = Deluge(told, corrodes(context.sequence).toFloat() * if (spring.full) 1f else DRY)

        tell(caster, TyrantShape.Draw(caster.id, spring.at, GATHERS, lights = false))
        tell(caster, told)
        sound(caster, at, ModSounds.DELUGE_GATHERS)
        held(context, DELUGE_REST) {
            var over = false
            try {
                waitTicks(TyrantShape.Deluge.HANGS - 1)
                owner?.let { sound(it, at, ModSounds.DELUGE_BURSTS) }
                repeat(TyrantShape.Deluge.RAINS / TICKS_PER_SECOND) {
                    val by = owner?.takeIf { it.level() === level } ?: return@held
                    deluge.pour(by)
                    level.playSound(null, at.x, at.y + 1, at.z, ModSounds.DELUGE_POURS, SoundSource.PLAYERS, 1.2f, 1f)
                    waitTicks(TICKS_PER_SECOND)
                }
                over = true
            } finally {
                if (!over) owner?.let { tell(it, TyrantShape.Break(told.id, false)) }
            }
        }
        return AbilityOutcome.Done()
    }

    /** Where one looks, along the ground. */
    private fun level(context: CastContext): Vec3 =
        context.look.multiply(1.0, 0.0, 1.0).let { if (it.lengthSqr() < 1e-4) Vec3.directionFromRotation(0f, context.caster.yRot) else it.normalize() }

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
    private fun held(context: CastContext, rest: Int = COOLDOWN_SECONDS, body: suspend SessionScope.() -> Unit) {
        val cooldowns = context.cooldowns
        context.session {
            try {
                waitTicks(1)
                cooldowns.clear(ownerId, identity)
                body()
            } finally {
                cooldowns.set(ownerId, identity, (rest - ticksAlive.toInt() / TICKS_PER_SECOND).coerceAtLeast(1))
            }
        }
    }

    private fun tell(caster: ServerPlayer, shape: TyrantShape) = ModChannels.WORLD_EFFECT.sendTo(PlayerLookup.tracking(caster) + caster, shape)

    private fun sound(caster: ServerPlayer, at: Vec3, sound: SoundEvent) =
        caster.level().playSound(null, at.x, at.y, at.z, sound, SoundSource.PLAYERS, 1f, 0.95f + caster.random.nextFloat() * 0.1f)

    private fun contact(sequence: Sequence): Int = scale(4, sequence, SequenceScaler.ScalingStrategy.MODERATE)
    private fun slam(sequence: Sequence): Int = scale(6, sequence, SequenceScaler.ScalingStrategy.MODERATE)
    private fun corrodes(sequence: Sequence): Int = scale(2, sequence, SequenceScaler.ScalingStrategy.MODERATE)
    private fun choke(sequence: Sequence): Int = scale(2, sequence, SequenceScaler.ScalingStrategy.MODERATE)

    companion object {
        const val WAVE = "wave"
        const val FILM = "film"
        const val CURTAIN = "curtain"
        const val DELUGE = "deluge"
        private const val AIMS = 24.0
        /** How far below one who flies the rain may end: the cloud has to stay over their head. */
        private const val FLIES = 4.0
        private const val DELUGE_REST = 25
        private const val COOLDOWN_SECONDS = 15
        private const val FILM_RANGE = 20.0
        private const val FILM_TICKS = 160
        private const val GATHERS = 8
        private const val DRY = 2 / 3f
        private var waves = 0

        fun reset() = Curtain.standing.clear()
    }
}
