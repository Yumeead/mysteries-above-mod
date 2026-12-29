package me.vangoo.mysteries.creature

import com.mojang.datafixers.util.Pair
import com.mojang.serialization.Codec
import com.mojang.serialization.DataResult
import com.mojang.serialization.MapCodec
import com.mojang.serialization.codecs.RecordCodecBuilder
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.context.Scheduling
import me.vangoo.mysteries.ability.grantAttribute
import me.vangoo.mysteries.ability.context.on
import me.vangoo.mysteries.ability.modifierId
import me.vangoo.mysteries.ability.revokeAttribute
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.lasting
import me.vangoo.mysteries.effect.later
import me.vangoo.mysteries.effect.sound
import me.vangoo.mysteries.event.IncomingDamage
import me.vangoo.mysteries.net.payload.TyrantShape
import me.vangoo.mysteries.net.payload.TyrantShape.Voice
import me.vangoo.mysteries.pathways.tyrant.Anger
import me.vangoo.mysteries.pathways.tyrant.Billow
import me.vangoo.mysteries.pathways.tyrant.Blades
import me.vangoo.mysteries.pathways.tyrant.Curtain
import me.vangoo.mysteries.pathways.tyrant.Deluge
import me.vangoo.mysteries.pathways.tyrant.Film
import me.vangoo.mysteries.pathways.tyrant.RagingBlow
import me.vangoo.mysteries.pathways.tyrant.Soaked
import me.vangoo.mysteries.pathways.tyrant.Song
import me.vangoo.mysteries.pathways.tyrant.Spring
import me.vangoo.mysteries.pathways.tyrant.Squall
import me.vangoo.mysteries.pathways.tyrant.SureHand
import me.vangoo.mysteries.pathways.tyrant.Surge
import me.vangoo.mysteries.pathways.tyrant.Thunder
import me.vangoo.mysteries.pathways.tyrant.Whirl
import me.vangoo.mysteries.pathways.tyrant.abilities.IllusoryScales
import me.vangoo.mysteries.pathways.tyrant.abilities.Singing
import me.vangoo.mysteries.pathways.tyrant.present
import me.vangoo.mysteries.pathways.tyrant.tell
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.InteractionHand
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.projectile.arrow.AbstractArrow
import net.minecraft.world.entity.projectile.arrow.ThrownTrident
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.phys.Vec3

/*
 * The sea, the wind and the storm of creatures (Tyrant plan, phase 7). They are the player's own powers, moved by the same code
 * and drawn as the same shapes. Each gathers before everybody's eyes, and each has what a player's has against it: a pillar
 * shelters from a wave, a curtain or a wall stops what flies, fire boils a film away, one leaps from under a lightning, walks
 * out of a song or breaks it off with one heavy blow.
 */

private val scheduling: Scheduling get() = AbilityServices.scheduling

/** For [ticks] all of the caster is in what it does: it neither walks nor calls upon anything else. [tick] is asked no more once it cannot go on. */
private fun engrossed(cast: SkillCast, ticks: Int, end: () -> Unit = {}, tick: (Int) -> Boolean) {
    val mind = Creatures.mindOf(cast.caster)
    mind?.engross(ticks)
    lasting(scheduling, ticks, 1, end = { mind?.engross(0); end() }) { age -> busy(cast.caster, cast.level) && tick(age) }
}

private fun aim(from: LivingEntity, at: LivingEntity): Vec3 = at.boundingBox.center.subtract(from.eyePosition).let { if (it.lengthSqr() < 1e-4) from.lookAngle else it.normalize() }

private fun much(name: String, usual: Float) = Codec.FLOAT.optionalFieldOf(name, usual)

// ── Seq. 9 ─────────────────────────────────────────────────────────────────────

/** The Sea Lunge: on a swell over the ground, or turning like a drill through the water, straight to where the mark was. It goes a little past it, so one step aside is enough. */
class SeaLunge(val contact: Float, val slam: Float) : Mechanic {
    override val type get() = "sea_lunge"

    override fun fits(caster: LivingEntity, target: LivingEntity?): Boolean = target != null && !Restraints.isRestrained(caster) && Surge.kind(caster) != null

    override fun apply(cast: SkillCast, subject: LivingEntity) {
        val caster = cast.caster
        val kind = Surge.kind(caster) ?: return
        val heart = cast.impact.add(0.0, (cast.target?.bbHeight ?: 1.8f) * 0.5, 0.0)
        val way = heart.subtract(caster.boundingBox.center).let { if (it.lengthSqr() < 1e-4) caster.lookAngle else it }
        face(caster, heart)
        val surge = Surge.start(caster, kind, way, contact * cast.power, slam * cast.power, most = way.length() + PAST)
        engrossed(cast, LONGEST, end = { present(caster)?.let(surge::close) }) { surge.step(caster) }
    }

    companion object {
        private const val PAST = 3.0
        private const val LONGEST = 60

        val CODEC: MapCodec<SeaLunge> = RecordCodecBuilder.mapCodec { row ->
            row.group(much("contact", 6f).forGetter(SeaLunge::contact), much("slam", 5f).forGetter(SeaLunge::slam)).apply(row, ::SeaLunge)
        }
    }
}

/** For [ticks] the scales come up under every blow and take their share of it, more than twice as much in the water: it is worth luring out. Bonds slide off them. */
class Scales(val ticks: Int) : Mechanic {
    override val type get() = "scales"

    override fun apply(cast: SkillCast, subject: LivingEntity) {
        val caster = cast.caster
        val sequence = Sequence.of(Creatures.sequenceOf(caster) ?: 9)
        val slips = Restraints.slippery.add(caster.uuid)
        later(scheduling, ticks) { if (slips) Restraints.slippery -= caster.uuid }
        AbilityServices.events.scopeOf(caster.uuid, SKIN).on<IncomingDamage>(durationTicks = ticks) { blow ->
            if (blow.victim !== caster || blow.isCancelled || blow.amount <= 0f || IllusoryScales.fromWithin(blow)) return@on
            blow.scale(1 - IllusoryScales.share(caster, sequence))
            if (caster.invulnerableTime <= 10) IllusoryScales.rise(caster, blow, cracks = false)
        }
    }

    companion object {
        private val SKIN = AbilityIdentity.of("tyrant_illusory_scales")
        val CODEC: MapCodec<Scales> = Codec.INT.optionalFieldOf("ticks", 100).xmap(::Scales, Scales::ticks)
    }
}

// ── Seq. 8 ─────────────────────────────────────────────────────────────────────

/** Wrath: the eyes burn and the surf goes round the body, and while they do it strikes [harm] harder and runs faster. It goes out by itself: one may keep away till then. */
class Wrath(val ticks: Int, val harm: Double) : Mechanic {
    override val type get() = "wrath"

    override fun fits(caster: LivingEntity, target: LivingEntity?): Boolean = !Anger.of(caster).raging

    override fun apply(cast: SkillCast, subject: LivingEntity) {
        val caster = cast.caster
        caster.grantAttribute(Attributes.ATTACK_DAMAGE, HARDER, harm, Operation.ADD_VALUE)
        caster.grantAttribute(Attributes.MOVEMENT_SPEED, FASTER, 0.3, Operation.ADD_MULTIPLIED_TOTAL)
        Anger.show(caster, Anger.Temper(3, raging = true, charged = false, part = 1f))
        sound(cast.level, caster.position(), ModSounds.WRATH, 1f, 0.9f)
        lasting(scheduling, ticks, 2, end = {
            caster.revokeAttribute(Attributes.ATTACK_DAMAGE, HARDER)
            caster.revokeAttribute(Attributes.MOVEMENT_SPEED, FASTER)
            Anger.show(caster, Anger.Temper(0))
        }) { age ->
            Anger.show(caster, Anger.Temper(3, raging = true, charged = Anger.of(caster).charged, part = 1f - age / ticks.toFloat()))
            if (age % 14 == 0) sound(cast.level, caster.position(), ModSounds.ANGER_HEART, 0.55f, 1.1f)
            caster.isAlive && !caster.isRemoved
        }
    }

    companion object {
        private val HARDER = modifierId("tyrant_wrath", "creature_harm")
        private val FASTER = modifierId("tyrant_wrath", "creature_pace")

        val CODEC: MapCodec<Wrath> = RecordCodecBuilder.mapCodec { row ->
            row.group(
                Codec.INT.optionalFieldOf("ticks", 160).forGetter(Wrath::ticks),
                Codec.DOUBLE.optionalFieldOf("harm", 4.0).forGetter(Wrath::harm),
            ).apply(row, ::Wrath)
        }
    }
}

/**
 * The Raging Blow: the sea gathers in the fist for [CHARGES] ticks, and it is thrown where the mark stood [LOCKS] ticks before
 * the end. No shield is raised against it; stepping aside at the last moment is.
 */
class RagingFist(val contact: Float, val slam: Float) : Mechanic {
    override val type get() = "raging_blow"

    override fun fits(caster: LivingEntity, target: LivingEntity?): Boolean = target != null && caster.hasLineOfSight(target)

    override fun apply(cast: SkillCast, subject: LivingEntity) {
        val caster = cast.caster
        val foe = cast.target ?: return
        fun charge(now: Boolean) = Anger.of(caster).let { was ->
            Anger.show(caster, if (was.raging) Anger.Temper(was.stage, true, now, was.part) else if (now) Anger.Temper(3, raging = false, charged = true, part = 1f) else Anger.Temper(0))
        }
        charge(true)
        sound(cast.level, caster.position(), ModSounds.TIDE_GATHER, 0.8f, 1.3f)
        var way = aim(caster, foe)
        engrossed(cast, CHARGES, end = { charge(false) }) { age ->
            if (age <= CHARGES - LOCKS && foe.isAlive) way = aim(caster, foe)
            face(caster, caster.eyePosition.add(way.scale(4.0)))
            if (age == CHARGES) {
                caster.swing(InteractionHand.MAIN_HAND, true)
                val blow = RagingBlow(caster, way, contact * cast.power, slam * cast.power)
                lasting(scheduling, 20, 1) { present(caster)?.let(blow::step) == true }
            }
            true
        }
    }

    companion object {
        const val CHARGES = 16
        private const val LOCKS = 5

        val CODEC: MapCodec<RagingFist> = RecordCodecBuilder.mapCodec { row ->
            row.group(much("contact", 9f).forGetter(RagingFist::contact), much("slam", 5f).forGetter(RagingFist::slam)).apply(row, ::RagingFist)
        }
    }
}

// ── Seq. 7 ─────────────────────────────────────────────────────────────────────

/** Longer than any wave is on its way. */
private const val ROLLS = 120

/** Lets [billow] gather, roll and break. Struck down or bound while it gathers, the caster has no wave. */
private fun roll(cast: SkillCast, billow: Billow, gathers: Boolean = true) {
    if (gathers) Creatures.mindOf(cast.caster)?.engross(TyrantShape.Wave.GATHER)
    lasting(scheduling, ROLLS, 1, end = { billow.close(present(cast.caster)) }) { age ->
        val by = present(cast.caster)?.takeIf { it.level() === cast.level }
        by != null && (age > TyrantShape.Wave.GATHER || busy(by, cast.level)) && billow.step(by)
    }
}

/** The caster's wave, or several of them in a fan: a wall of water that rolls away from it. There is a dry place behind every pillar. */
class RollWave(val contact: Float, val slam: Float, val slick: Boolean, val fan: Int) : Mechanic {
    override val type get() = "wave"

    override fun fits(caster: LivingEntity, target: LivingEntity?): Boolean =
        target != null && Billow.start(caster, flatDirection(caster.position(), target.position()), full = false) != null

    override fun apply(cast: SkillCast, subject: LivingEntity) {
        val caster = cast.caster
        val spring = Spring.near(caster)
        val ahead = flatDirection(caster.position(), cast.impact)
        face(caster, cast.impact.add(0.0, 1.0, 0.0))
        for (k in 0 until fan) {
            val way = ahead.yRot((SPREAD * (k - (fan - 1) / 2.0)).toFloat())
            val from = Billow.start(caster, way, spring.full) ?: continue
            roll(cast, Billow.gather(caster, spring, from, way, contact * spring.share * cast.power, slam * spring.share * cast.power, slick))
        }
    }

    companion object {
        private const val SPREAD = 1.0

        val CODEC: MapCodec<RollWave> = RecordCodecBuilder.mapCodec { row ->
            row.group(
                much("contact", 7f).forGetter(RollWave::contact), much("slam", 7f).forGetter(RollWave::slam),
                Codec.BOOL.optionalFieldOf("slick", false).forGetter(RollWave::slick),
                Codec.intRange(1, 5).optionalFieldOf("fan", 1).forGetter(RollWave::fan),
            ).apply(row, ::RollWave)
        }
    }
}

/** The film: a clot of water flies into the face of the mark and closes over its head. Fire near by boils it away, the sea takes it, and so does a heavy blow at whoever holds it. */
class WrapFilm(val ticks: Int, val harm: Float) : Mechanic {
    override val type get() = "water_film"

    override fun fits(caster: LivingEntity, target: LivingEntity?): Boolean =
        target != null && !target.isInWater && !Film.covers(target) && Film.breathes(target) && caster.hasLineOfSight(target)

    override fun apply(cast: SkillCast, subject: LivingEntity) {
        val caster = cast.caster
        val foe = cast.target ?: return
        val spring = Spring.near(caster)
        tell(caster, TyrantShape.Draw(caster.id, spring.at, Film.GATHERS, lights = false))
        sound(cast.level, caster.position(), ModSounds.WATER_DRAWN, 1f, 1f)
        engrossed(cast, Film.GATHERS) { age ->
            if (foe.isAlive) face(caster, foe.eyePosition)
            if (age == Film.GATHERS && foe.isAlive && Film.send(caster, foe)) later(scheduling, TyrantShape.Clot.FLIGHT) {
                present(caster)?.let { Film.close(foe, it, (ticks * spring.share).toInt(), harm * cast.power) }
            }
            true
        }
    }

    companion object {
        val CODEC: MapCodec<WrapFilm> = RecordCodecBuilder.mapCodec { row ->
            row.group(
                Codec.INT.optionalFieldOf("ticks", 120).forGetter(WrapFilm::ticks),
                Codec.FLOAT.optionalFieldOf("harm", 3f).forGetter(WrapFilm::harm),
            ).apply(row, ::WrapFilm)
        }
    }
}

/** A sure-handed throw: a trident is raised, and goes after the mark as it runs. It is a trident all the same: a shield, a wall, a curtain of water and a gust of wind stop it. */
class SureThrow : Mechanic {
    override val type get() = "sure_throw"

    override fun fits(caster: LivingEntity, target: LivingEntity?): Boolean = target != null && caster.hasLineOfSight(target)

    override fun apply(cast: SkillCast, subject: LivingEntity) {
        val caster = cast.caster
        val foe = cast.target ?: return
        // Only shown: there is nothing in its hand to be dropped or taken.
        val trident = ItemStack(Items.TRIDENT)
        show(caster, trident)
        engrossed(cast, RAISED, end = { later(scheduling, 4) { show(caster, caster.mainHandItem) } }) { age ->
            if (!foe.isAlive || foe.level() !== cast.level) return@engrossed false
            face(caster, foe.boundingBox.center)
            if (age == RAISED) fly(cast, foe, trident)
            true
        }
    }

    private fun fly(cast: SkillCast, foe: LivingEntity, trident: ItemStack) {
        val caster = cast.caster
        caster.swing(InteractionHand.MAIN_HAND, true)
        val thrown = ThrownTrident(cast.level, caster, trident)
        thrown.pickup = AbstractArrow.Pickup.DISALLOWED
        val to = foe.boundingBox.center.subtract(thrown.position())
        thrown.shoot(to.x, to.y + to.horizontalDistance() * 0.06, to.z, SPEED, 1f)
        cast.level.addFreshEntity(thrown)
        SureHand.send(thrown, foe)
        sound(cast.level, caster.position(), SoundEvents.TRIDENT_THROW.value(), 1f, 0.9f)
        // It was made of the sea, and lying there it is water again.
        later(scheduling, LIES) {
            if (thrown.isRemoved) return@later
            cast.level.sendParticles(ParticleTypes.SPLASH, thrown.x, thrown.y + 0.2, thrown.z, 24, 0.3, 0.2, 0.3, 0.05)
            thrown.discard()
        }
    }

    private fun show(caster: LivingEntity, item: ItemStack) {
        val packet = ClientboundSetEquipmentPacket(caster.id, listOf(Pair.of(EquipmentSlot.MAINHAND, item)))
        PlayerLookup.tracking(caster).forEach { it.connection.send(packet) }
    }

    companion object {
        private const val RAISED = 14
        private const val SPEED = 1.8f
        private const val LIES = 100

        val CODEC: MapCodec<SureThrow> = MapCodec.unit(::SureThrow)
    }
}

/** Living water runs up the body and closes its wounds, [amount] in all over [ticks]: strike harder than it heals. A wet body drinks half as much again; so does lightning. */
class LivingWater(val amount: Float, val ticks: Int) : Mechanic {
    override val type get() = "living_water"

    override fun apply(cast: SkillCast, subject: LivingEntity) {
        val body = cast.caster
        val whole = amount * if (Soaked.isWet(body)) 1.5f else 1f
        body.clearFire()
        tell(body, TyrantShape.Stream(body.id, ticks))
        sound(cast.level, body.position(), ModSounds.LIVING_WATER, 1f, 1f)
        lasting(scheduling, TyrantShape.Stream.CLIMB + ticks, 10) { age ->
            if (!body.isAlive || body.isRemoved) return@lasting false
            if (age < TyrantShape.Stream.CLIMB) return@lasting true
            Soaked.soak(body)
            body.removeEffect(MobEffects.POISON)
            body.heal(whole * 10 / ticks)
            true
        }
    }

    companion object {
        val CODEC: MapCodec<LivingWater> = RecordCodecBuilder.mapCodec { row ->
            row.group(
                Codec.FLOAT.fieldOf("amount").forGetter(LivingWater::amount),
                Codec.INT.optionalFieldOf("ticks", 80).forGetter(LivingWater::ticks),
            ).apply(row, ::LivingWater)
        }
    }
}

// ── Seq. 6 ─────────────────────────────────────────────────────────────────────

/** Blades of wind: they wind round the forearms one after another, for all to count, and fly one after another, each at where the mark is then. */
class WindBlades(val count: Int, val harm: Float) : Mechanic {
    override val type get() = "wind_blades"

    override fun fits(caster: LivingEntity, target: LivingEntity?): Boolean = target != null && caster.hasLineOfSight(target)

    override fun apply(cast: SkillCast, subject: LivingEntity) {
        val caster = cast.caster
        val foe = cast.target ?: return
        val wound = count * WINDS
        sound(cast.level, caster.position(), ModSounds.WIND_BLADES, 0.9f, 1f)
        engrossed(cast, wound + count * RESTS, end = { Blades.show(caster, 0) }) { age ->
            if (!foe.isAlive || foe.level() !== cast.level) return@engrossed false
            face(caster, foe.boundingBox.center)
            if (age <= wound) Blades.show(caster, 1 + (age - 1) / WINDS)
            else if ((age - wound) % RESTS == 0) {
                val gone = (age - wound) / RESTS
                Blades.show(caster, count - gone)
                caster.swing(if (gone % 2 == 0) InteractionHand.OFF_HAND else InteractionHand.MAIN_HAND, true)
                Blades.loose(caster, aim(caster, foe), if (gone % 2 == 0) 1 else -1, harm * cast.power)
            }
            true
        }
    }

    companion object {
        private const val WINDS = 5
        private const val RESTS = 7

        val CODEC: MapCodec<WindBlades> = RecordCodecBuilder.mapCodec { row ->
            row.group(
                Codec.intRange(1, 6).optionalFieldOf("count", 3).forGetter(WindBlades::count),
                Codec.FLOAT.fieldOf("harm").forGetter(WindBlades::harm),
            ).apply(row, ::WindBlades)
        }
    }
}

/** The Squall: the chest fills, and everybody near is thrown away by what comes out of it. Whoever keeps off while it draws breath feels none of it. */
class BreatheSquall(val harm: Float) : Mechanic {
    override val type get() = "squall"

    override fun apply(cast: SkillCast, subject: LivingEntity) {
        Squall.breathe(cast.caster, harm * cast.power)
        engrossed(cast, TyrantShape.Squall.IN) { true }
    }

    companion object {
        val CODEC: MapCodec<BreatheSquall> = Codec.FLOAT.fieldOf("harm").xmap(::BreatheSquall, BreatheSquall::harm)
    }
}

/** The curtain stands between the caster and the mark for [ticks], stops whatever flies, and then falls forward as a wave: one goes round it, and not up to it. */
class RaiseCurtain(val ticks: Int, val contact: Float, val slam: Float) : Mechanic {
    override val type get() = "water_curtain"

    override fun fits(caster: LivingEntity, target: LivingEntity?): Boolean =
        target != null && caster.uuid !in Curtain.standing && Curtain.place(caster, flatDirection(caster.position(), target.position())) != null

    override fun apply(cast: SkillCast, subject: LivingEntity) {
        val caster = cast.caster
        val foe = cast.target ?: return
        val spring = Spring.near(caster)
        val way = flatDirection(caster.position(), foe.position())
        val from = Curtain.place(caster, way) ?: return
        val curtain = Curtain.raise(caster, spring, from, way)
        lasting(scheduling, TyrantShape.Curtain.TICKS, 1, end = { curtain.drop(present(caster)) }) { age ->
            val by = present(caster)?.takeIf { it.isAlive } ?: return@lasting false
            if (age >= ticks) curtain.falls = true
            if (curtain.step(by)) return@lasting true
            if (curtain.falls && by.level() === cast.level) {
                curtain.drop(by, forward = true)
                roll(cast, Billow.of(by, from, way, spring.full, contact * spring.share * cast.power, slam * spring.share * cast.power, slick = false), gathers = false)
            }
            false
        }
    }

    companion object {
        val CODEC: MapCodec<RaiseCurtain> = RecordCodecBuilder.mapCodec { row ->
            row.group(
                Codec.INT.optionalFieldOf("ticks", 70).forGetter(RaiseCurtain::ticks),
                much("contact", 7f).forGetter(RaiseCurtain::contact), much("slam", 7f).forGetter(RaiseCurtain::slam),
            ).apply(row, ::RaiseCurtain)
        }
    }
}

// ── Seq. 5 ─────────────────────────────────────────────────────────────────────

/** Bonds of wind: the mark hangs in a whirl for [ticks]. They are bonds like any other, and a door opens them. */
class WindBonds(val ticks: Int) : Mechanic {
    override val type get() = "wind_bonds"

    override fun fits(caster: LivingEntity, target: LivingEntity?): Boolean = target != null && !Restraints.isRestrained(target)

    override fun apply(cast: SkillCast, subject: LivingEntity) = Whirl.bind(cast.caster, subject, ticks)

    companion object {
        val CODEC: MapCodec<WindBonds> = Codec.INT.optionalFieldOf("ticks", 50).xmap(::WindBonds, WindBonds::ticks)
    }
}

/** Lightning falls upon the mark, unless it leaps away as the thread rises from its head. [count] above one: upon the places it goes over, one after another, and then one only has to keep going. */
class CallLightning(val harm: Float, val count: Int) : Mechanic {
    override val type get() = "lightning"

    override fun apply(cast: SkillCast, subject: LivingEntity) {
        val foe = cast.target ?: return
        if (count == 1) return Thunder.call(cast.caster, foe, foe.position(), harm * cast.power)
        lasting(scheduling, count * APART, APART) {
            val by = present(cast.caster)?.takeIf { it.isAlive && it.level() === cast.level && foe.level() === cast.level } ?: return@lasting false
            Thunder.call(by, null, foe.position(), harm * cast.power)
            true
        }
    }

    companion object {
        private const val APART = 12

        val CODEC: MapCodec<CallLightning> = RecordCodecBuilder.mapCodec { row ->
            row.group(
                Codec.FLOAT.fieldOf("harm").forGetter(CallLightning::harm),
                Codec.intRange(1, 8).optionalFieldOf("count", 1).forGetter(CallLightning::count),
            ).apply(row, ::CallLightning)
        }
    }
}

/** The deluge: a cloud over the mark, a ball of water that bursts, and a rain that eats at whoever stays in it. A roof keeps it off, and so does walking out. */
class PourDeluge(val harm: Float) : Mechanic {
    override val type get() = "deluge"

    override fun fits(caster: LivingEntity, target: LivingEntity?): Boolean =
        target != null && Deluge.under(target).let { Deluge.room(caster, it) >= Deluge.LEAST && !Deluge.wets(target.level(), it) }

    override fun apply(cast: SkillCast, subject: LivingEntity) {
        val caster = cast.caster
        val foe = cast.target ?: return
        val spring = Spring.near(caster)
        val deluge = Deluge.gather(caster, spring, Deluge.under(foe), harm * spring.share * cast.power)
        lasting(scheduling, TyrantShape.Deluge.HANGS + TyrantShape.Deluge.RAINS + 1, 1, end = { deluge.disperse(present(caster)) }) {
            present(caster)?.takeIf { it.isAlive && it.level() === cast.level }?.let(deluge::step) == true
        }
    }

    companion object {
        val CODEC: MapCodec<PourDeluge> = Codec.FLOAT.fieldOf("harm").xmap(::PourDeluge, PourDeluge::harm)
    }
}

/**
 * It sings, by the rule every Songster is bound by ([Song]): the first wave turns a head, the third works, the fifth has the
 * listener whole, and whoever is out of the circle by then has got away. It stands still for it and does nothing else, and a
 * heavy blow or water over its mouth breaks it off.
 */
class Sing(val voice: Voice.Kind, val waves: Int) : Mechanic {
    override val type get() = "song"

    override fun fits(caster: LivingEntity, target: LivingEntity?): Boolean = target != null && caster.distanceTo(target) < Voice.RADIUS - 2

    override fun apply(cast: SkillCast, subject: LivingEntity) {
        val singer = cast.caster
        val song = Song.begin(singer, voice, 1.0)
        val thunder = voice == Voice.Kind.THUNDER
        val ends = if (thunder) Singing.BREATH + Singing.RINGS else Singing.FIRST + waves * Singing.EVERY
        var whole = false
        engrossed(cast, ends, end = { Song.end(singer.uuid, song, present(singer), whole) }) { age ->
            if (song.broken) return@engrossed false
            cast.target?.takeIf { it.isAlive && it.level() === cast.level }?.let { face(singer, it.eyePosition) }
            if (thunder) { if (age == Singing.BREATH) Song.thunder(singer, song) }
            else if (age < ends && age >= Singing.FIRST && (age - Singing.FIRST) % Singing.EVERY == 0) Song.wave(singer, song)
            whole = age == ends
            true
        }
    }

    companion object {
        private val VOICE: Codec<Voice.Kind> = Codec.STRING.comapFlatMap(
            { name -> Voice.Kind.entries.firstOrNull { it.name.lowercase() == name }?.let { DataResult.success(it) } ?: DataResult.error { "Немає такого голосу: «$name»" } },
            { it.name.lowercase() },
        )

        val CODEC: MapCodec<Sing> = RecordCodecBuilder.mapCodec { row ->
            row.group(
                VOICE.fieldOf("voice").forGetter(Sing::voice),
                Codec.intRange(1, 12).optionalFieldOf("waves", Singing.WAVES).forGetter(Sing::waves),
            ).apply(row, ::Sing)
        }
    }
}
