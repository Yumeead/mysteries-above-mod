package me.vangoo.mysteries.pathways.door.abilities

import me.vangoo.mysteries.effect.sound
import me.vangoo.mysteries.effect.lasting
import me.vangoo.mysteries.effect.trick
import me.vangoo.mysteries.pathways.common.AntiDivination
import me.vangoo.domain.PathwayBranding
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityMode
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.Disguise
import me.vangoo.mysteries.ability.PendingCast
import me.vangoo.mysteries.ability.SessionScope
import me.vangoo.mysteries.ability.context.Scheduling
import me.vangoo.mysteries.ability.context.Targeting
import me.vangoo.mysteries.ability.session
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.MiniaturePayload
import me.vangoo.mysteries.net.payload.WorldEffectPayload
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Ball
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Omen
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Star
import me.vangoo.mysteries.pathways.fool.Faces
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.item.Items
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.phys.Vec3
import java.util.UUID
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.tan

/**
 * Door, Seq. 7 (Astrologer): **Astrology**.
 *
 * Divination by the stars and by a crystal ball, made one. With a cluster of amethyst in the hand the dark gathers over
 * the Astrologer's palms, stars light in it, and glass closes over it. What is asked is asked with the eyes.
 *
 * | what is asked | what is seen |
 * |---|---|
 * | where someone is | a star for everyone the Astrologer has met ([Faces]) and who is in the world; looked at, it becomes the place they are in, and then stands in the Astrologer's own sky over them |
 * | whether two are one | the likeness of a body looked at, and then that of another, or of somebody met before, out of their star; they close into one, or part |
 * | what was | the place of the last death or of the bed, the same way as a person |
 *
 * ## No coordinates
 *
 * The first revision answered in chat, with numbers. A star is only a direction ([wayTo]): low over the horizon — far,
 * overhead — here. It is seen through cloud and leaves nothing to copy down.
 *
 * ## It can be refused
 *
 * Whoever hides from divination ([AntiDivination]) is a throw of the dice by the difference of Sequences: on a miss the ball
 * fills with fog, or shows some other place as surely as the true one, with a star over it. Either way the hidden one feels it.
 *
 * ## The first likeness is kept
 *
 * Two bodies are not always in sight together, and a mask is put on later. A likeness that found no pair, or was held against
 * the wrong star, stays with the Astrologer for [KEEP_TICKS], and the next ball of that kind begins with it.
 */
class DivinationArts : ActiveAbility(AbilityIdentity.of("door_divination_arts")) {

    override val displayName: Component = Component.literal("Астрологія")

    override val spiritualityCost: Int = 80

    override fun cooldownSeconds(sequence: Sequence): Int = COOLDOWN_SECONDS

    override fun modes(sequence: Sequence): List<AbilityMode> = listOf(
        AbilityMode(STAR, Component.literal("Зоря")),
        AbilityMode(FACES, Component.literal("Два обличчя")),
        AbilityMode(PAST, Component.literal("Минуле")),
    )

    override fun description(sequence: Sequence): Component = Component.literal(
        "Кришталева куля з нічним небом. Потрібна аметистова друза в руці.\n" +
            "▪ Зоря: у кулі горить зірка кожного, кого ви зустрічали. Затримайте на ній погляд, і побачите, де ця людина зараз, " +
            "а зоря на ${STAR_TICKS / TICKS_PER_SECOND / 60} хв стане в небі над нею\n" +
            "▪ Два обличчя: подивіться на когось, і довкола нього в кулі засвітяться зірки тих, кого ви зустрічали. Затримайте погляд " +
            "на зірці або гляньте на іншу людину. Зійдуться, отже це одна людина, хоч би чию личину вона носила. " +
            "Перше обличчя куля пам'ятає ${KEEP_TICKS / TICKS_PER_SECOND / 60} хв\n" +
            "▪ Минуле: місце вашої останньої смерті або ваше ліжко\n" +
            "▪ Далека зоря стоїть низько над обрієм, близька над головою; бачите її лише ви\n" +
            "▪ Хто ховається від ворожіння, може показати туман або чуже місце\n" +
            "▪ Відкат $COOLDOWN_SECONDS с",
    )

    /** What a star in the ball stands for: how it looks there, and where that is now. */
    private class Asked(val mark: Ball.Mark, val person: UUID?, val where: (MinecraftServer) -> Place?)

    private class Place(val level: ServerLevel, val at: Vec3)

    /** A body looked at: who it is, and which face it had on. [tried]: a star has been held against it, and was not them. */
    private class Likeness(val body: UUID, val look: UUID, val viewer: Int, val at: Long, var tried: Boolean = false)

    private val kept = HashMap<UUID, Likeness>()

    /** The ball that hangs now, by the Astrologer: a session cancelled by the next cast ends only after that cast. */
    private val balls = HashMap<UUID, Any>()

    /** Whose star is up, by the Astrologer: a new one takes the place of the old. */
    private val stars = HashMap<UUID, Any>()

    override fun cast(context: CastContext): AbilityOutcome {
        val caster = context.caster
        if (!caster.mainHandItem.`is`(Items.AMETHYST_CLUSTER)) return AbilityOutcome.failed("Потрібна аметистова друза в руці")
        val mode = mode(context)
        val asked = when (mode) {
            PAST -> past(caster)
            else -> people(context)
        }
        if (mode != FACES && asked.isEmpty()) {
            return AbilityOutcome.failed(if (mode == PAST) "У вас ще немає ні смерті, ні ліжка, до яких вела б зоря" else "Нікого з тих, кого ви зустрічали, зараз немає у світі")
        }

        val level = context.level
        val at = hang(caster, if (mode == FACES) ASIDE_BELOW else BELOW)
        val watching = PlayerLookup.around(level, at, AUDIENCE)
        ModChannels.WORLD_EFFECT.sendTo(watching.filter { it !== caster }, Ball(caster.id, at, emptyList(), BALL_TICKS))
        ModChannels.WORLD_EFFECT.sendTo(caster, Ball(caster.id, at, asked.map { it.mark }, BALL_TICKS, ring = mode == FACES))
        sound(level, at, SoundEvents.AMETHYST_BLOCK_RESONATE, 0.8f, 0.6f)

        val ticket = context.cast
        val hanging = Any()
        balls[caster.uuid] = hanging
        val (scheduling, targeting) = context.scheduling to context.targeting
        val stand = caster.position()
        context.session {
            try {
                waitTicks(Ball.GLASS)
                sound(level, at, SoundEvents.AMETHYST_CLUSTER_PLACE, 0.8f, 1.6f)
                if (mode == FACES) compare(ticket, targeting, scheduling, asked, at, stand) else ask(ticket, scheduling, asked, at, stand)
            } finally {
                // A ball cast over this one has already taken its place, and the crack would be the new one's.
                if (balls.remove(caster.uuid, hanging)) ModChannels.WORLD_EFFECT.sendTo(PlayerLookup.around(level, at, AUDIENCE), Omen(caster.id, Omen.Kind.CRACK))
                sound(level, at, SoundEvents.GLASS_BREAK, 0.5f, 1.5f)
            }
        }
        return AbilityOutcome.Awaiting()
    }

    /** Before the eyes, at arm's length and a little under the line of sight; against a wall, nearer. */
    private fun hang(caster: ServerPlayer, below: Double): Vec3 {
        val eye = caster.eyePosition.subtract(0.0, below, 0.0)
        val ahead = horizontal(caster.lookAngle)
        val hit = caster.level().clip(ClipContext(eye, eye.add(ahead.scale(REACH + Ball.RADIUS)), ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, caster))
        return eye.add(ahead.scale((hit.location.distanceTo(eye) - Ball.RADIUS).coerceAtLeast(NEAREST)))
    }

    // ── A star ─────────────────────────────────────────────────────────────────

    private fun people(context: CastContext): List<Asked> {
        val server = context.level.server
        return Faces.seenBy(context.caster).asSequence()
            .filter { (face, _) -> server.playerList.getPlayer(face.id) != null }
            .take(Ball.MAX_MARKS)
            .map { (face, _) ->
                val color = context.beyonders.of(face.id)?.let { PathwayBranding.liquidOf(it.pathway.name).packed } ?: ORDINARY
                Asked(Ball.Mark(Ball.Mark.Kind.PERSON, color, Disguise.profileOf(face)), face.id) { srv ->
                    srv.playerList.getPlayer(face.id)?.let { Place(it.level(), it.position()) }
                }
            }.toList()
    }

    private fun past(caster: ServerPlayer): List<Asked> = buildList {
        caster.lastDeathLocation.ifPresent { spot ->
            add(Asked(Ball.Mark(Ball.Mark.Kind.DEATH, DEATH), null) { srv -> srv.getLevel(spot.dimension())?.let { Place(it, Vec3.atBottomCenterOf(spot.pos())) } })
        }
        caster.respawnConfig?.respawnData()?.let { bed ->
            add(Asked(Ball.Mark(Ball.Mark.Kind.BED, BED), null) { srv -> srv.getLevel(bed.dimension())?.let { Place(it, Vec3.atBottomCenterOf(bed.pos())) } })
        }
    }

    /** Waits for a star to be looked at long enough, and shows what it stands for. */
    private suspend fun SessionScope.ask(ticket: PendingCast, scheduling: Scheduling, asked: List<Asked>, at: Vec3, stand: Vec3) {
        var on = -1
        var dwelt = 0
        while (dwelt < Ball.DWELL) {
            waitTicks(1)
            val me = owner ?: return
            if (ticksAlive > SEARCH_TICKS || me.position().distanceTo(stand) > LEASH) return
            val gazed = Ball.gazed(at, me.eyePosition, me.lookAngle, asked.size, ticksAlive.toFloat())
            dwelt = if (gazed >= 0 && gazed == on) dwelt + 1 else 0
            if (gazed >= 0 && gazed != on) privateSound(me, at, SoundEvents.AMETHYST_BLOCK_CHIME, 0.5f, 1.2f + 0.08f * gazed)
            on = gazed
        }
        val me = owner ?: return
        val chosen = asked[on]
        ticket.complete()
        ModChannels.WORLD_EFFECT.sendTo(me, Omen(me.id, Omen.Kind.CHOSEN, on))
        privateSound(me, at, SoundEvents.AMETHYST_BLOCK_RESONATE, 1f, 1.2f)

        val server = me.level().server
        val refused = chosen.person?.let { refused(me, it, at) } ?: false
        // A lie looks exactly like the truth: another place, and a star that leads there.
        val lie = if (refused && me.random.nextFloat() >= FOG_SHARE) astray(me) else null
        val place = if (refused) lie else chosen.where(server)
        if (place == null || !land(place.level, BlockPos.containing(place.at))) return fog()

        // Out in the wild a lie has no floor of its own until its land has loaded.
        val seen = if (lie == null) place.at else place.level.let { land ->
            val x = place.at.x.toInt()
            val z = place.at.z.toInt()
            Vec3(place.at.x, land.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z).toDouble(), place.at.z)
        }
        val watcher = owner ?: return
        ModChannels.MINIATURE.sendTo(watcher, MiniaturePayload(at, Farsight.SIDE, Farsight.TALL, Farsight.around(place.level, BlockPos.containing(seen)), PLACE_TICKS, PLACE_SPAN))
        waitTicks(PLACE_TICKS)

        val diviner = owner ?: return
        val goal: () -> Place? = if (lie == null) ({ chosen.where(server) }) else ({ Place(lie.level, seen) })
        raise(scheduling, diviner, at, chosen.mark.color, goal)
    }

    private suspend fun SessionScope.fog() {
        owner?.let { ModChannels.WORLD_EFFECT.sendTo(it, Omen(it.id, Omen.Kind.FOG)) }
        waitTicks(FOG_TICKS)
    }

    /**
     * Whether [person] slips out of the ball. Only for one who hides from divination; and whether they do or not, they feel
     * it: an eye of darkness opens over them, on the side the Astrologer looks from.
     */
    private fun SessionScope.refused(diviner: ServerPlayer, person: UUID, at: Vec3): Boolean {
        val target = diviner.level().server.playerList.getPlayer(person) ?: return false
        val odds = AntiDivination.odds(beyonder ?: return false, person) ?: return false
        val away = if (target.level() === diviner.level()) horizontal(at.subtract(target.position())) else horizontal(target.lookAngle)
        val eye = target.eyePosition.add(away.scale(EYE_AHEAD)).add(0.0, EYE_ABOVE, 0.0)
        trick(target, WorldEffectPayload.Trick(WorldEffectPayload.Trick.Kind.EYE, eye, target.eyePosition.subtract(eye).normalize(), target.id, EYE_TICKS))
        privateSound(target, eye, SoundEvents.SCULK_CLICKING, 1f, 0.5f)
        return target.random.nextDouble() >= odds.successProbability()
    }

    /** Some other place, as far off as a person may well be. */
    private fun astray(diviner: ServerPlayer): Place {
        val angle = diviner.random.nextDouble() * 2 * PI
        val far = ASTRAY_NEAR + diviner.random.nextDouble() * (ASTRAY_FAR - ASTRAY_NEAR)
        return Place(diviner.level(), diviner.position().add(cos(angle) * far, 0.0, sin(angle) * far))
    }

    /** Waits until the land round [at] is there to be looked at; `false` — it did not come in time. */
    private suspend fun SessionScope.land(level: ServerLevel, at: BlockPos): Boolean {
        repeat(PATIENCE / LAND_STEP) {
            if (Farsight.ready(level, at)) return true
            waitTicks(LAND_STEP)
        }
        return Farsight.ready(level, at)
    }

    /**
     * The star leaves the ball for the Astrologer's own sky and follows [goal] for [STAR_TICKS]. It outlives the cast: it
     * belongs to the sky, not to the ball, and only another star takes its place.
     */
    private fun raise(scheduling: Scheduling, diviner: ServerPlayer, from: Vec3, color: Int, goal: () -> Place?) {
        val id = diviner.uuid
        val server = diviner.level().server
        fun way(me: ServerPlayer): Vec3? = goal()?.takeIf { it.level === me.level() }?.let { wayTo(me.eyePosition, it.at) }
        val first = way(diviner)
        ModChannels.WORLD_EFFECT.sendTo(diviner, Star(first ?: Vec3(0.0, -1.0, 0.0), color, if (first == null) Star.Kind.SINK else Star.Kind.RISE, from))
        privateSound(diviner, from, SoundEvents.FIREWORK_ROCKET_LAUNCH, 0.5f, 1.7f)
        if (first == null) return

        val token = Any()
        stars[id] = token
        var last: Vec3 = first
        lasting(scheduling, STAR_TICKS, STAR_STEP, end = {
            if (stars.remove(id, token)) server.playerList.getPlayer(id)?.let { ModChannels.WORLD_EFFECT.sendTo(it, Star(last, color, Star.Kind.FALL)) }
        }) {
            val me = server.playerList.getPlayer(id)
            val next = me?.let(::way)
            if (stars[id] !== token || me == null || next == null) return@lasting false
            last = next
            ModChannels.WORLD_EFFECT.sendTo(me, Star(next, color, Star.Kind.STAND))
            true
        }
    }

    // ── Two faces ──────────────────────────────────────────────────────────────

    /**
     * The first is always a body before the Astrologer's eyes. The second is another body, or somebody the Astrologer has met
     * and remembers: a star in the ring round the first, with that person's own face behind it.
     */
    private suspend fun SessionScope.compare(
        ticket: PendingCast, targeting: Targeting, scheduling: Scheduling, asked: List<Asked>, at: Vec3, stand: Vec3,
    ) {
        val me = owner ?: return
        var first = kept[me.uuid]?.takeIf { it.viewer == me.id && scheduling.tick - it.at < KEEP_TICKS }
        if (first != null) tell(Omen.Kind.KEPT)
        var second: UUID? = null
        var guessed = false
        while (second == null) {
            val known = first
            val seen = study(targeting, at, stand, if (known == null) 0 else asked.size) { body ->
                known == null || likeness(body, me, 0).let { it.body != known.body || it.look != known.look }
            } ?: return
            val body = seen.body
            when {
                body == null -> {
                    tell(Omen.Kind.GUESS, seen.star)
                    second = asked[seen.star].person
                    guessed = true
                }
                // One whose stars have been tried in vain gives way to whoever is looked at next.
                known == null || known.tried -> {
                    tell(Omen.Kind.FIRST, body.id)
                    first = likeness(body, me, scheduling.tick).also { kept[me.uuid] = it }
                }
                else -> {
                    tell(Omen.Kind.SECOND, body.id)
                    second = body.uuid
                }
            }
        }
        val suspect = first?.body ?: return
        ticket.complete()
        waitTicks(FALL_IN_TICKS)
        // A hiding covers a face as well as a place.
        val diviner = owner ?: return
        if (setOf(suspect, second).any { refused(diviner, it, at) }) return fog()
        val same = second == suspect
        // Not this one: the next ball may try another star without the suspect in sight.
        if (!same && guessed) first.tried = true else kept.remove(diviner.uuid)
        tell(if (same) Omen.Kind.SAME else Omen.Kind.OTHERS)
        privateSound(diviner, diviner.eyePosition, if (same) SoundEvents.AMETHYST_BLOCK_RESONATE else SoundEvents.AMETHYST_CLUSTER_BREAK, 1f, if (same) 1.4f else 0.7f)
        waitTicks(VERDICT_TICKS)
    }

    private fun likeness(body: LivingEntity, viewer: ServerPlayer, now: Long) =
        Likeness(body.uuid, Disguise.wornBy(body.uuid)?.id ?: body.uuid, viewer.id, now)

    private fun SessionScope.tell(kind: Omen.Kind, value: Int = 0) {
        owner?.let { ModChannels.WORLD_EFFECT.sendTo(it, Omen(it.id, kind, value)) }
    }

    /** What the eyes were kept on: a [body], or else a [star] in the ball. */
    private class Studied(val body: LivingEntity?, val star: Int)

    /** Waits until the Astrologer keeps their eyes on a body that [fits], or on one of [stars] in the ball at [at]. */
    private suspend fun SessionScope.study(targeting: Targeting, at: Vec3, stand: Vec3, stars: Int, fits: (LivingEntity) -> Boolean): Studied? {
        var on: Any? = null
        var held = 0
        while (true) {
            waitTicks(1)
            val me = owner ?: return null
            if (ticksAlive > 2 * SEARCH_TICKS || me.position().distanceTo(stand) > LEASH) return null
            val eye = me.eyePosition
            val star = if (stars == 0) -1 else Ball.gazed(at, eye, me.lookAngle, stars, ticksAlive.toFloat(), ring = true)
            // Eyes on the ball are not on whoever stands behind it.
            val within = stars > 0 && at.subtract(eye).let { it.normalize().dot(me.lookAngle) > cos(atan2(Ball.RADIUS, it.length())) }
            val seen: Any? = if (star >= 0) star else if (within) null else targeting.lookingAt(FACE_RANGE)?.takeIf { fits(it) && me.hasLineOfSight(it) }
            held = if (seen != null && seen == on) held + 1 else 0
            if (star >= 0 && seen != on) privateSound(me, at, SoundEvents.AMETHYST_BLOCK_CHIME, 0.5f, 1.2f + 0.08f * star)
            on = seen
            if (held >= (if (star >= 0) Ball.DWELL else STUDY_TICKS)) return Studied(seen as? LivingEntity, star)
        }
    }

    companion object {
        const val STAR = "star"
        const val FACES = "faces"
        const val PAST = "past"

        private const val COOLDOWN_SECONDS = 40
        private const val AUDIENCE = 48.0

        /** Where the ball hangs; for two faces, lower, so as not to stand between the eyes and whom they study. */
        private const val REACH = 1.7
        private const val NEAREST = 0.75
        private const val BELOW = 0.12
        private const val ASIDE_BELOW = 0.72

        /** How far the Astrologer may step from where they stood, and how long the ball waits for an answer. */
        private const val LEASH = 4.0
        private const val SEARCH_TICKS = 15 * TICKS_PER_SECOND
        /** The longest a ball can stand: the search, the land loading, the place, and a little over. */
        private const val BALL_TICKS = 40 * TICKS_PER_SECOND

        private const val PLACE_TICKS = 4 * TICKS_PER_SECOND
        private const val PLACE_SPAN = 0.54f
        private const val FOG_TICKS = 50
        private const val FOG_SHARE = 0.4f
        private const val PATIENCE = 200
        private const val LAND_STEP = 4

        private const val ASTRAY_NEAR = 150.0
        private const val ASTRAY_FAR = 600.0

        private const val EYE_AHEAD = 2.6
        private const val EYE_ABOVE = 1.5
        private const val EYE_TICKS = 36

        const val STAR_TICKS = 3 * 60 * TICKS_PER_SECOND
        private const val STAR_STEP = 10

        private const val FACE_RANGE = 24.0
        private const val STUDY_TICKS = 12
        private const val FALL_IN_TICKS = 22
        private const val VERDICT_TICKS = 40
        private const val KEEP_TICKS = 10 * 60 * TICKS_PER_SECOND

        /** A person with no pathway is a plain white star. */
        private const val ORDINARY = 0xF4F6FF
        private const val DEATH = 0xE2574C
        private const val BED = 0xFFD27F

        /** A star over someone this near stands almost overhead, and it never sinks below [LOWEST]. */
        private const val STAR_HEIGHT = 64.0
        private val LOWEST = Math.toRadians(14.0)

        /** Which way a star over [at] stands for an [eye]: the farther, the lower, never under the hills. */
        internal fun wayTo(eye: Vec3, at: Vec3): Vec3 {
            val away = Vec3(at.x - eye.x, 0.0, at.z - eye.z)
            val far = hypot(away.x, away.z)
            if (far < 1.0) return Vec3(0.0, 1.0, 0.0)
            val rise = atan2(STAR_HEIGHT, far).coerceAtLeast(LOWEST)
            return away.normalize().add(0.0, tan(rise), 0.0).normalize()
        }
    }
}
