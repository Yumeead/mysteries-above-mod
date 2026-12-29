package me.vangoo.mysteries.pathways.tyrant

import net.minecraft.world.effect.MobEffects
import net.minecraft.world.effect.MobEffectInstance
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.mysteries.ability.Fear
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.context.Scheduling
import me.vangoo.mysteries.ability.grantAttribute
import me.vangoo.mysteries.ability.modifierId
import me.vangoo.mysteries.ability.revokeAttribute
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.creature.Creatures
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.lasting
import me.vangoo.mysteries.effect.later
import me.vangoo.mysteries.effect.ward
import me.vangoo.mysteries.event.IncomingDamage
import me.vangoo.mysteries.event.MobTargeting
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.TyrantShape.Voice
import me.vangoo.domain.PathwayBranding
import me.vangoo.mysteries.pathways.common.soul.Soul
import me.vangoo.mysteries.pathways.tyrant.abilities.SailorBody
import me.vangoo.mysteries.pathways.visionary.Psyche
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentSyncPredicate
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.event.player.AttackEntityCallback
import net.fabricmc.fabric.api.event.player.UseItemCallback
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.network.protocol.game.ClientboundStopSoundPacket
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.PathfinderMob
import net.minecraft.world.entity.ai.attributes.AttributeModifier
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.ai.util.DefaultRandomPos
import net.minecraft.world.phys.Vec3
import java.util.UUID

/**
 * A song of an Ocean Songster (Tyrant, Seq. 5). It strikes at the soul: stopped ears and walls are no help, and distance is. It is
 * led, and it does not take a listener at once: the first wave of the voice only turns their head, the third works, and the
 * fifth has them whole. Whoever is out of the circle by then has got away, and a heavy blow at the singer breaks it off.
 *
 * | voice | from the third wave | from the fifth |
 * |---|---|---|
 * | charm | spirituality runs out, powers slip in the hand | the feet go to the singer by themselves |
 * | discord | no telling friend from foe | no powers at all; one strikes and is struck the harder |
 *
 * Near the singer the voice is a surf: each wave throws back whoever comes on and leaves their legs heavy ([press]), so that one
 * gets there by a leap, a blow from afar or not at all.
 *
 * Thunder is not led but let out at once ([thunder]); who comes at the call of the sea is [SeaKin]'s.
 */
object Song {

    /** The voice of whoever sings now, synced to everybody. */
    private val SINGS: AttachmentType<Int> by lazy {
        AttachmentRegistry.create(modId("sings")) { it.syncWith(ByteBufCodecs.VAR_INT, AttachmentSyncPredicate.all()) }
    }

    /** One song on its way, sung with [force] (1: whole, less off a page): how deep it has gone into each of those who hear it, in waves. */
    class Led(val voice: Voice.Kind, internal val force: Double) {
        internal val heard = HashMap<UUID, Double>()
        internal var wave = 0
        /** A blow has broken it off. */
        var broken = false
            internal set
    }

    private val led = HashMap<UUID, Led>()

    fun install() {
        SINGS
        ServerLivingEntityEvents.AFTER_DAMAGE.register { victim, _, _, taken, _ -> if (taken >= heavy(victim)) led[victim.uuid]?.broken = true }
        // The hands are busy with the song. Both sides, or the client would begin what the server refuses.
        UseItemCallback.EVENT.register { player, _, _ -> if (of(player) != null) InteractionResult.FAIL else InteractionResult.PASS }
        AttackEntityCallback.EVENT.register { player, _, _, target, _ ->
            // Nor does a hand rise against the one to whom the feet go by themselves.
            val charmed = player.getAttached(Psyche.SWAY)?.let { it.kind == Psyche.Sway.Kind.FOLLOW && it.entity == target.id } == true
            if (of(player) != null || charmed) InteractionResult.FAIL else InteractionResult.PASS
        }
    }

    fun reset() = led.clear()

    /** What [body] sings now, or `null`. */
    fun of(body: Entity): Voice.Kind? = body.getAttached(SINGS)?.let(Voice.Kind.entries::getOrNull)

    /** Whether no power comes to [caster]: their hands are busy with a song of their own, somebody's discord has them whole, or a thunder still rings in their ears. */
    fun denies(caster: ServerPlayer, power: AbilityIdentity): Boolean =
        // A copy of the song is named after it, and has to be let through as well: called on again, it ends.
        of(caster) != null && !power.id.endsWith(SINGING.id) || Psyche.has(caster, Psyche.Mark.FRAY) || Psyche.has(caster, Psyche.Mark.DEAF)

    fun onEvent(event: Any) {
        when (event) {
            is IncomingDamage -> {
                if (Psyche.has(event.victim, Psyche.Mark.FRAY)) event.scale(FRAYED)
                event.directCause?.let { if (it === event.attacker && Psyche.has(it, Psyche.Mark.FRAY)) event.scale(FRAYED) }
            }
            // The one who sings is for them only a sound that comes from everywhere.
            is MobTargeting -> if (Psyche.by(event.mob, Psyche.Mark.DISCORD) == event.target.uuid) event.deny()
        }
    }

    fun begin(singer: LivingEntity, voice: Voice.Kind, force: Double): Led {
        val song = Led(voice, force)
        led[singer.uuid] = song
        singer.setAttached(SINGS, voice.ordinal)
        singer.stopUsingItem()
        singer.isSprinting = false
        singer.grantAttribute(Attributes.MOVEMENT_SPEED, PACE, -0.25, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL)
        singer.level().playSound(null, singer, melody(voice), SoundSource.PLAYERS, LOUD, 1f)
        return song
    }

    /** The mouth of [singer] is stopped: whatever they were singing breaks off. */
    fun hush(singer: LivingEntity) { led[singer.uuid]?.broken = true }

    /** So hard a blow breaks off the song of [singer]. What lives in the sea has many times the health of a man, and no harder a breath to lose. */
    private fun heavy(singer: LivingEntity): Float = maxOf(Film.HEAVY, singer.maxHealth * BREAKS).let { if (singer is ServerPlayer) it else it.coerceAtMost(BEAST) }

    /** [whole]: it was sung to its end. */
    fun end(owner: UUID, song: Led, singer: LivingEntity?, whole: Boolean) {
        if (led[owner] !== song) return
        led.remove(owner)
        singer ?: return
        singer.removeAttached(SINGS)
        singer.revokeAttribute(Attributes.MOVEMENT_SPEED, PACE)
        if (whole) return
        val all = PlayerLookup.around(singer.world, singer.position(), EARSHOT)
        val stop = ClientboundStopSoundPacket(melody(song.voice).location(), SoundSource.PLAYERS)
        all.forEach { it.connection.send(stop) }
        ModChannels.WORLD_EFFECT.sendTo(all, Voice(singer.id, song.voice, Voice.BROKEN))
        singer.level().playSound(null, singer, ModSounds.SONG_BREAKS, SoundSource.PLAYERS, 1f, 1f)
    }

    /** The next wave of it goes out of the mouth of [singer], and takes everybody within its reach a step further. */
    fun wave(singer: LivingEntity, song: Led) {
        song.wave++
        tell(singer, Voice(singer.id, song.voice, song.wave))
        press(singer, song)
        if (song.voice == Voice.Kind.SEA) return
        val hear = hears(singer, warn = song.wave == 1)
        // Who has left the circle has got away, and begins anew if they come back.
        song.heard.keys.retainAll(hear.mapTo(HashSet()) { it.uuid })
        for (body in hear) {
            val was = song.heard[body.uuid] ?: 0.0
            val now = was + if (hardened(body)) 0.5 else 1.0
            song.heard[body.uuid] = now
            // It is there when the wave is: a block nearer or further is heard in the order they stand.
            later(AbilityServices.scheduling, (body.distanceTo(singer) / Voice.SPEED).toInt()) { if (body.isAlive && !singer.isRemoved) reach(singer, song, body, was, now, hear) }
        }
    }

    /** Whoever is near the singer is thrown back as the wave comes to them, the harder the nearer, and goes heavily until the next. Those it leads are let in. */
    private fun press(singer: LivingEntity, song: Led) {
        for (body in singer.world.getEntitiesOfClass(LivingEntity::class.java, singer.boundingBox.inflate(Voice.NEAR)) { takes(singer, it) && !SeaKin.follows(it, singer.uuid) }) {
            later(AbilityServices.scheduling, (body.distanceTo(singer) / Voice.SPEED).toInt()) {
                val far = body.distanceTo(singer)
                if (!body.isAlive || singer.isRemoved || body.level() !== singer.level() || far > Voice.NEAR || Restraints.isRestrained(body) || led(body, singer)) return@later
                val force = song.force * (if (hardened(body)) 0.6 else 1.0) * (1 - body.getAttributeValue(Attributes.KNOCKBACK_RESISTANCE)).coerceAtLeast(0.0)
                val away = body.position().subtract(singer.position()).multiply(1.0, 0.0, 1.0).let { if (it.lengthSqr() < 1e-4) singer.lookAngle.multiply(1.0, 0.0, 1.0) else it }.normalize()
                Swell.push(body, away.scale((0.55 + 0.75 * (1 - far / Voice.NEAR)) * force).add(0.0, 0.17 * force, 0.0))
                body.addEffect(MobEffectInstance(MobEffects.SLOWNESS, HOLDS, 2, false, false, false))
            }
        }
    }

    /** Whether the feet of [body] go to [singer] by themselves already. */
    private fun led(body: LivingEntity, singer: LivingEntity): Boolean =
        led[singer.uuid]?.let { it.voice == Voice.Kind.CHARM && (it.heard[body.uuid] ?: 0.0) >= WHOLE } == true

    private fun reach(singer: LivingEntity, song: Led, body: LivingEntity, was: Double, now: Double, all: List<LivingEntity>) {
        if (was < 1 && now >= 1 || was == 0.0) turn(body, singer)
        if (now < WORKS) return
        val force = song.force * if (hardened(body)) 0.5 else 1.0
        when (song.voice) {
            Voice.Kind.CHARM -> {
                Soul.strike(body, Soul.Layer.SPIRIT, singer.eyePosition, SIPS * force)
                if (now >= WHOLE) draw(body, singer)
            }
            Voice.Kind.DISCORD -> {
                if (was < WORKS) Soul.strike(body, Soul.Layer.ASTRAL, singer.eyePosition, force)
                val ticks = Fear.ticks(body, LINGERS)
                Psyche.mark(body, Psyche.Mark.DISCORD, ticks, singer.uuid, Psyche.Sway(Psyche.Sway.Kind.SHADOWS))
                if (now >= WHOLE) Psyche.mark(body, Psyche.Mark.FRAY, ticks, singer.uuid)
                if (body is Mob) turnOn(body, all.filter { it !== body && it.isAlive })
            }
            else -> Unit
        }
    }

    /** The head goes round to where the voice comes from. */
    private fun turn(body: LivingEntity, singer: LivingEntity) {
        if (body is Mob) lasting(AbilityServices.scheduling, 16, 1) { body.lookControl.setLookAt(singer, 20f, 30f); body.isAlive }
        else Psyche.mark(body, Psyche.Mark.SONG, 14, singer.uuid, Psyche.Sway(Psyche.Sway.Kind.TURN, singer.id))
    }

    /** The feet go to the singer. A wave holds them for as long as till the next, so whoever is led out of the circle is free at once. */
    private fun draw(body: LivingEntity, singer: LivingEntity) {
        Psyche.mark(body, Psyche.Mark.SONG, HOLDS, singer.uuid, Psyche.Sway(Psyche.Sway.Kind.FOLLOW, singer.id))
        if (body !is Mob) return
        body.target = null
        lasting(AbilityServices.scheduling, HOLDS, 2) {
            if (body.distanceToSqr(singer) > 6.0) body.navigation.moveTo(singer, 1.4) else body.navigation.stop()
            body.lookControl.setLookAt(singer, 20f, 30f)
            body.isAlive && Psyche.has(body, Psyche.Mark.SONG)
        }
    }

    private fun turnOn(mob: Mob, others: List<LivingEntity>) {
        val prey = others.filter { it !is ServerPlayer || !it.isCreative }.minByOrNull { it.distanceToSqr(mob) } ?: return
        Creatures.mindOf(mob)?.threat?.add(prey.uuid, GRUDGE)
        if (mob.target !== prey) mob.target = prey
    }

    // ── Thunder ──────────────────────────────────────────────────────────────

    /** The one blow of a thunderous voice: it throws, numbs for a moment, shakes out of everybody whatever they were about, and leaves them deaf to their powers for [DEAFENS] more. */
    fun thunder(singer: LivingEntity, song: Led) {
        tell(singer, Voice(singer.id, Voice.Kind.THUNDER, 1))
        for (body in hears(singer, warn = true)) {
            val far = body.distanceTo(singer).toDouble()
            val force = song.force * (1 - 0.5 * far / Voice.RADIUS) * if (hardened(body)) 0.5 else 1.0
            Soul.strike(body, Soul.Layer.MIND, singer.eyePosition, force)
            unprepare(body)
            val away = body.position().subtract(singer.position()).multiply(1.0, 0.0, 1.0).let { if (it.lengthSqr() < 1e-4) singer.lookAngle.multiply(1.0, 0.0, 1.0) else it }.normalize()
            if (!Restraints.isRestrained(body)) Swell.push(body, away.scale(1.15 * force * (1 - body.getAttributeValue(Attributes.KNOCKBACK_RESISTANCE)).coerceAtLeast(0.0)).add(0.0, 0.34 * force, 0.0))
            // Bonds hold a body where it is, so they wait until it has been thrown.
            later(AbilityServices.scheduling, 6) { if (body.isAlive) Restraints.hold(body, Fear.ticks(body, NUMBS)) }
            Psyche.mark(body, Psyche.Mark.DEAF, 6 + Fear.ticks(body, NUMBS) + DEAFENS, singer.uuid)
            if (body is Mob) flee(body, singer.position(), AbilityServices.scheduling)
        }
    }

    /** What the hands and the mind had only begun is gone. */
    private fun unprepare(body: LivingEntity) {
        body.stopUsingItem()
        if (body is Mob) { Creatures.mindOf(body)?.interrupt(); hush(body) }
        if (body is ServerPlayer) for (session in AbilityServices.scheduling.live.toList()) if (session.owner == body.uuid && AbilityServices.scheduling.tick - session.since <= BEGUN) session.stop()
    }

    private fun flee(mob: Mob, from: Vec3, scheduling: Scheduling) {
        mob.target = null
        val runner = mob as? PathfinderMob ?: return
        lasting(scheduling, 60, 10) {
            DefaultRandomPos.getPosAway(runner, 14, 6, from)?.let { to -> runner.navigation.moveTo(to.x, to.y, to.z, 1.4) }
            runner.isAlive
        }
    }

    // ── Who hears ────────────────────────────────────────────────────────────

    /** Everybody within reach but those who stand two Sequences above the singer; [warn]: it is seen that it does not take them. */
    private fun hears(singer: LivingEntity, warn: Boolean): List<LivingEntity> {
        val mine = Creatures.sequenceOf(singer) ?: 5
        return singer.world.getEntitiesOfClass(LivingEntity::class.java, singer.boundingBox.inflate(Voice.RADIUS)) {
            takes(singer, it) && it.distanceTo(singer) <= Voice.RADIUS && !SeaKin.follows(it, singer.uuid) && Soul.reaching(it, Soul.Layer.MIND) > 0
        }.filter { body ->
            val theirs = AbilityServices.beyonders.of(body.uuid) ?: return@filter true
            val above = theirs.sequence.level <= mine - 2
            if (above && warn) ward(body, PathwayBranding.liquidOf(theirs.pathway.name))
            !above
        }
    }

    /** A spirit used to terror, or to the sea: it goes in half as fast. */
    private fun hardened(body: LivingEntity): Boolean =
        body.uuid in Fear.steady || SailorBody.of(body) != null || AbilityServices.beyonders.of(body.uuid)?.abilities?.any { it.identity == UNSHAKEN } == true

    private fun melody(voice: Voice.Kind): SoundEvent = when (voice) {
        Voice.Kind.CHARM -> ModSounds.SONG_CHARM
        Voice.Kind.DISCORD -> ModSounds.SONG_DISCORD
        Voice.Kind.THUNDER -> ModSounds.SONG_THUNDER
        Voice.Kind.SEA -> ModSounds.SONG_SEA
    }

    /** The Sun's Resistance to Horror. */
    private val UNSHAKEN = AbilityIdentity.of("sun_resistance_to_horror")
    val SINGING: AbilityIdentity = AbilityIdentity.of("tyrant_singing")

    /** Waves until it works, and until it has a listener whole. */
    const val WORKS = 3
    const val WHOLE = 5
    private val PACE = modifierId("tyrant_singing", "pace")

    /** The share of a full blow at the spirit that each wave of a charm is. */
    private const val SIPS = 0.6
    private const val HOLDS = 24
    private const val LINGERS = 50
    private const val FRAYED = 1.25
    private const val GRUDGE = 1000.0
    private const val NUMBS = 14
    /** Ticks without powers after the numbness of a thunder is over. */
    const val DEAFENS = 40

    /** The share of the singer's health that a blow has to take to break a song off. */
    private const val BREAKS = 0.15f

    /** And no creature stands a blow harder than this. */
    private const val BEAST = 12f

    /** A power called so few ticks ago is still being made ready. */
    private const val BEGUN = 40
    private const val LOUD = 2f
    private const val EARSHOT = 48.0
}
