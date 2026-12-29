package me.vangoo.mysteries.pathways.whitetower.abilities

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.session
import me.vangoo.mysteries.ability.sessionRunning
import me.vangoo.mysteries.ability.stopSession
import me.vangoo.mysteries.ability.sustain
import me.vangoo.mysteries.ability.Disguise
import me.vangoo.mysteries.effect.EyeGlow
import me.vangoo.mysteries.effect.Eyes
import me.vangoo.mysteries.effect.privateText
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.CrimePayload
import me.vangoo.mysteries.net.payload.TowerPayload
import me.vangoo.mysteries.net.payload.TyrantShape
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.common.AntiDivination
import me.vangoo.mysteries.pathways.common.Faces
import me.vangoo.mysteries.pathways.whitetower.Library
import me.vangoo.mysteries.pathways.whitetower.Scenes
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.phys.Vec3
import net.minecraft.world.item.component.ResolvableProfile
import java.util.Optional
import java.util.UUID

/**
 * White Tower, Seq. 7 (Detective): **Reconstruction** (plan, §7.4).
 *
 * The place gives back what it saw ([Scenes]). Dust runs together out of the walls and the floor and stands up as casts of
 * plaster, and they do again what was done here: strike, steal, break, walk away. The Detective turns the time with the
 * wheel, forwards and back, from one moment to the next; everybody near sees it with them.
 *
 * | what the Detective does | what it gives |
 * |---|---|
 * | looks at a cast for a second | the way it left by: white footprints out of the scene |
 * | …and has met that face before | its colours and name, and [Deduction] starts with one conclusion about them ready |
 * | lets a power be used before them | its sign goes on the shelf of the Library, though it was used long ago |
 *
 * A mask cracks before a Detective not weaker than its wearer. Whoever hides from divination is there, but blurred: no face,
 * no things and no trail. Whoever was unseen then is an empty place the dust goes round.
 */
class CrimeReconstruction : ActiveAbility(IDENTITY) {

    override val displayName: Component = Component.literal("Реконструкція")

    override val spiritualityCost: Int = 0

    override fun periodicCost(sequence: Sequence): Int = 4

    override fun cooldownSeconds(sequence: Sequence): Int = 20

    override fun description(sequence: Sequence): Component = Component.literal(
        "Місце події пригадує, що тут сталося: з пилу встають гіпсові зліпки й повторюють усе знову. Час крутить коліщатко миші, сцену бачать усі поруч.\n" +
            "▪ Радіус ${radius(sequence).toInt()} бл., останні ${back(sequence) / 60 / TICKS_PER_SECOND} хв, до $SECONDS с\n" +
            "▪ Затримайте погляд на зліпку, і проступлять сліди, якими він пішов\n" +
            "▪ Знайоме обличчя ви впізнаєте, і Дедукція проти цієї людини почнеться з готовим висновком\n" +
            "▪ Сила, застосована в сцені, стає на полицю Бібліотеки\n" +
            "▪ Витрата ${periodicCost(sequence)} духовності/с; повторне застосування завершує",
    )

    /** A scene that stands: what is played and how far, and what its Detective has made of it. */
    private class Stand(val by: Int, val story: Scenes.Story, var now: Float, val veiled: List<Int>, val days: List<CrimePayload.Episode>) {
        var told = now
        val gazed = IntArray(story.parts.size)
        val answers = ArrayList<CrimePayload.Told>()
        val watchers = HashSet<UUID>()
        val shown = HashSet<Int>()

        fun open(leads: Boolean) = CrimePayload.Open(by, leads, story.scene, days, veiled, now)
    }

    override fun cast(context: CastContext): AbilityOutcome {
        if (context.sessionRunning) {
            context.stopSession()
            return AbilityOutcome.Done()
        }
        val caster = context.caster
        val level = context.level
        // Where water has washed the traces away there is nothing to be told, only that it was here.
        for (spot in Scenes.washedNear(level, caster.position(), radius(context.sequence))) ModChannels.WORLD_EFFECT.sendTo(listOf(caster), TyrantShape.Wash(spot.at, Vec3(0.0, 1.0, 0.0), old = true))
        val story = Scenes.story(level, caster.position(), radius(context.sequence), back(context.sequence), caster.uuid)
            ?: return AbilityOutcome.failed("Тут нічого не сталося")
        val hour = level.overworldClockTime - context.scheduling.tick
        val veiled = story.parts.indices.filter { AntiDivination.hides(story.parts[it].track.id) }
        val stand = Stand(caster.id, story, story.begin.toFloat(), veiled, story.episodes.map { CrimePayload.Episode(it.start, it.length, Math.floorMod(hour + it.from, 24000L).toInt()) })
        val rank = context.sequence.level
        val middle = story.scene.at

        context.session {
            stands[ownerId] = stand
            try {
                owner?.let { Eyes.light(it, EyeGlow.TOWER) }
                sustain(periodTicks = 1, upkeep = periodicCost, upkeepPeriodTicks = TICKS_PER_SECOND, durationTicks = SECONDS * TICKS_PER_SECOND) { player ->
                    if (player.level() !== level || player.position().distanceTo(middle) > LEAVES) {
                        stands.remove(ownerId)
                        context.scheduling.stop(ownerId, IDENTITY)
                        return@sustain
                    }
                    if (ticksAlive % 10 == 0L) for (near in level.players()) {
                        if (near.position().distanceTo(middle) > SEEN || !stand.watchers.add(near.uuid)) continue
                        ModChannels.SCENE.sendTo(listOf(near), stand.open(near === player))
                        for (told in stand.answers) ModChannels.SCENE.sendTo(listOf(near), told)
                    }
                    if (ticksAlive < CrimePayload.RISE) return@sustain
                    turn(player, stand)
                    gaze(player, stand, rank)
                }
            } finally {
                stands.remove(ownerId, stand)
                ModChannels.SCENE.sendTo(watchers(level.server.playerList.players, stand), CrimePayload.Shut(stand.by))
                owner?.let(Eyes::dim)
            }
        }
        return AbilityOutcome.Done()
    }

    private fun watchers(all: List<ServerPlayer>, stand: Stand) = all.filter { it.uuid in stand.watchers }

    /** The clock has gone from where it was to where it is: the others see it, and every power it passed is a power seen. */
    private fun turn(player: ServerPlayer, stand: Stand) {
        val now = stand.now
        val from = minOf(stand.told, now)
        for ((n, m) in stand.story.scene.moments.withIndex()) {
            if (m.power.isEmpty() || n in stand.shown || m.tick < from || m.tick > maxOf(stand.told, now)) continue
            stand.shown += n
            if (ModPathways.ability(AbilityIdentity.of(m.power))?.let(Library::shelved) != true) continue
            if (Library.learn(player, mapOf(m.power to Library.Degree.SEEN)).isNotEmpty()) ModChannels.TOWER.sendTo(listOf(player), TowerPayload.Learned(m.power, m.at.add(0.0, 1.25, 0.0)))
        }
        if (now != stand.told) ModChannels.SCENE.sendTo(watchers(player.level().players(), stand) - player, CrimePayload.Clock(stand.by, now))
        stand.told = now
    }

    /** Whom the eyes rest on, and what comes of it after a second. */
    private fun gaze(player: ServerPlayer, stand: Stand, rank: Int) {
        val eye = player.eyePosition
        val look = player.getViewVector(1f)
        val scene = stand.story.scene
        val on = scene.actors.indices.mapNotNull { n ->
            val at = scene.actors[n].at(stand.now) ?: return@mapNotNull null
            val to = scene.at.add(at).add(0.0, scene.actors[n].type.height * 0.6, 0.0).subtract(eye)
            val off = to.cross(look).length()
            if (to.dot(look) < 0.3 || off > 0.45 + 0.02 * to.length()) null else n to off
        }.minByOrNull { it.second }?.first
        for (n in stand.gazed.indices) if (stand.gazed[n] < GAZE) stand.gazed[n] = if (n == on) stand.gazed[n] + 1 else maxOf(0, stand.gazed[n] - 2)
        if (on == null || stand.gazed[on] != GAZE) return
        stand.gazed[on]++
        tell(player, stand, on, rank)
    }

    private fun tell(player: ServerPlayer, stand: Stand, n: Int, rank: Int) {
        val part = stand.story.parts[n]
        val hidden = n in stand.veiled
        val person = part.track.type == EntityTypes.PLAYER
        val cracked = !hidden && part.mask != null && rank <= part.mask.level
        val face = when {
            hidden || !person -> null
            part.mask != null && !cracked -> part.mask.face
            else -> null
        }
        val id = face?.id ?: part.track.id
        val seen = !hidden && person && (id == player.uuid || Faces.seenBy(player).any { it.first.id == id })
        val profile: ResolvableProfile? = if (seen) face?.let(Disguise::profileOf) ?: part.track.face else null
        val told = CrimePayload.Told(stand.by, n, seen || !person && !hidden, Optional.ofNullable(profile), cracked)
        stand.answers += told
        ModChannels.SCENE.sendTo(watchers(player.level().players(), stand), told)
        if (seen) {
            // It is the one behind the face the Detective will meet, whatever they were called here.
            if (face == null) met.getOrPut(player.uuid, ::HashSet) += id
            val at = stand.story.scene.at.add(stand.story.scene.actors[n].at(stand.now) ?: return)
            privateText(player, at.add(0.0, part.track.type.height + 0.45, 0.0), Component.literal(face?.name ?: part.track.name), 70)
        }
        if (hidden) return
        val way = Scenes.way(part, CrimePayload.STEPS.toLong())
        if (way.isNotEmpty()) ModChannels.SCENE.sendTo(listOf(player), CrimePayload.Steps(stand.by, n, way))
    }

    companion object {
        val IDENTITY: AbilityIdentity = AbilityIdentity.of("whitetower_crime_reconstruction")

        private val stands = HashMap<UUID, Stand>()
        /** Whom each Detective has recognised in a scene. */
        private val met = HashMap<UUID, HashSet<UUID>>()

        fun install() = ModChannels.SCENE_CLOCK.receiveOnServer { payload, context -> turn(context.player(), payload.now) }

        /** The wheel of [player], if there is a scene of theirs for it to turn. */
        fun turn(player: ServerPlayer, now: Float) {
            val stand = stands[player.uuid] ?: return
            if (now.isFinite()) stand.now = now.coerceIn(0f, stand.story.scene.length.toFloat())
        }

        /** How long the scene [player] stands in is, or `null`: they have none. */
        fun lengthOf(player: ServerPlayer): Int? = stands[player.uuid]?.story?.scene?.length

        /** [whom] was recognised by [player] in a scene. */
        fun knows(player: ServerPlayer, whom: UUID): Boolean = whom in met[player.uuid].orEmpty()

        fun reset() {
            stands.clear()
            met.clear()
        }

        private fun radius(sequence: Sequence): Double = 16.0 + (7 - sequence.level).coerceAtLeast(0) * 4
        private fun back(sequence: Sequence): Long = if (sequence.level <= 5) Scenes.WINDOW else Scenes.WINDOW / 2

        const val GAZE = 20
        private const val SECONDS = 60
        private const val SEEN = 48.0
        private const val LEAVES = 40.0
    }
}
