package me.vangoo.mysteries.creature

import com.mojang.datafixers.util.Pair
import com.mojang.serialization.Codec
import com.mojang.serialization.DataResult
import com.mojang.serialization.MapCodec
import com.mojang.serialization.codecs.RecordCodecBuilder
import me.vangoo.domain.spells.Form
import me.vangoo.domain.spells.Spell
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.mysteries.ability.Numbness
import me.vangoo.mysteries.ability.Potency
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.context.Scheduling
import me.vangoo.mysteries.ability.context.on
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.effect.EyeGlow
import me.vangoo.mysteries.effect.Eyes
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.lasting
import me.vangoo.mysteries.effect.later
import me.vangoo.mysteries.effect.sound
import me.vangoo.mysteries.event.AbilityCast
import me.vangoo.mysteries.event.CreatureCast
import me.vangoo.mysteries.event.GameEvent
import me.vangoo.mysteries.event.IncomingDamage
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.ArtPayload
import me.vangoo.mysteries.net.payload.TowerPayload
import me.vangoo.mysteries.net.payload.TowerPayload.Clue
import me.vangoo.mysteries.net.payload.TowerPayload.Made
import me.vangoo.mysteries.net.payload.TowerPayload.Making
import me.vangoo.mysteries.pathways.common.Notebook
import me.vangoo.mysteries.pathways.whitetower.Weakness
import me.vangoo.mysteries.pathways.whitetower.abilities.Analysis
import me.vangoo.mysteries.pathways.whitetower.abilities.Deduction
import me.vangoo.mysteries.pathways.whitetower.abilities.Imitation
import me.vangoo.mysteries.pathways.whitetower.abilities.MirrorCurse
import me.vangoo.mysteries.pathways.whitetower.arts.Arts
import me.vangoo.mysteries.pathways.whitetower.arts.Sources
import me.vangoo.mysteries.pathways.whitetower.arts.Work
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.arrow.AbstractArrow
import net.minecraft.world.entity.projectile.arrow.Arrow
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.phys.Vec3
import java.util.UUID

/*
 * The White Tower's knowledge in a creature's head (White Tower plan, phase 6). As with the Door's tricks, each is the player's
 * own power, carried out and drawn by the same code. All of them answer something the mark has done, and so each is beaten by
 * doing another thing: take another weapon, step off, turn round or lift a shield, get out of sight, strike the one at work.
 */

private val scheduling: Scheduling get() = AbilityServices.scheduling
private val curse = MirrorCurse()

/** What creatures of the Tower have noticed: they have no Library to look it up in. */
object Noticed {

    /** The last blow a creature has taken from [by]: how hard, with what, and whether it flew. */
    class Blow(val by: UUID, val much: Float, val weapon: ItemStack, val flew: Boolean, val tick: Long)

    /** A power somebody has used, and where. */
    class Use(val by: LivingEntity, val power: String, val at: Vec3, val tick: Long)

    private val blows = HashMap<UUID, Blow>()
    private val uses = ArrayDeque<Use>()

    fun onEvent(event: GameEvent) {
        when (event) {
            is IncomingDamage -> {
                val by = event.attacker ?: return
                if (event.amount <= 0f || by === event.victim || Creatures.sequenceOf(event.victim) == null || event.victim is Player) return
                if (blows.size > CROWD) blows.values.removeIf { it.tick < scheduling.tick - FRESH }
                blows[event.victim.uuid] = Blow(by.uuid, event.amount, weaponOf(event).copy(), event.directCause is AbstractArrow, scheduling.tick)
            }
            is AbilityCast -> note(event.caster, event.spec.identity.id)
            is CreatureCast -> note(event.caster, event.power.id)
            else -> {}
        }
    }

    private fun note(by: LivingEntity, id: String) {
        // What somebody has put together themselves is nobody's power.
        if (Notebook.isHandmade(id)) return
        uses.addLast(Use(by, Notebook.source(id), by.position(), scheduling.tick))
        // By age and not by number: on a crowded server others' powers would push out the one that matters.
        while (uses.first().tick < scheduling.tick - KEPT) uses.removeFirst()
    }

    fun blow(body: LivingEntity, by: LivingEntity?): Blow? = blows[body.uuid]?.takeIf { it.by == by?.uuid && it.tick >= scheduling.tick - FRESH }

    /** An answered blow is not answered twice. */
    fun spend(body: LivingEntity) { blows.remove(body.uuid) }

    /** What [body] has seen used, the last first. */
    fun seen(body: LivingEntity, ticks: Int): List<Use> =
        uses.filter { it.tick >= scheduling.tick - ticks && it.by !== body && it.by.level() === body.level() && it.at.distanceTo(body.position()) < NEAR }.reversed()

    fun reset() {
        blows.clear()
        uses.clear()
    }

    private const val FRESH = 60
    /** As far back as anything asks. */
    const val KEPT = 300
    private const val CROWD = 128
    private const val NEAR = 24.0
}

private fun weaponOf(blow: IncomingDamage): ItemStack = blow.source.weaponItem ?: blow.attacker?.mainHandItem ?: ItemStack.EMPTY

private fun busy(body: LivingEntity, level: ServerLevel) =
    body.isAlive && !body.isRemoved && body.level() === level && !Restraints.isRestrained(body) && !Numbness.isNumb(body, Numbness.Limb.HANDS)

private fun toAll(body: LivingEntity, payload: TowerPayload) =
    ModChannels.TOWER.sendTo((PlayerLookup.tracking(body) + listOfNotNull(body as? ServerPlayer)).distinct(), payload)

private fun face(body: LivingEntity, at: Vec3) {
    body.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, at)
    body.yHeadRot = body.yRot
    body.yBodyRot = body.yRot
}

private fun reaches(body: LivingEntity, foe: LivingEntity, by: Double) = body.boundingBox.inflate(by).intersects(foe.boundingBox)

/** [body] throws itself at [foe]: some four blocks at the most, so that stepping off is worth it. */
private fun lunge(body: LivingEntity, foe: LivingEntity) {
    val way = flatDirection(body.position(), foe.position()).scale((body.distanceTo(foe) * 0.17).coerceIn(0.2, 0.75))
    body.deltaMovement = Vec3(way.x, 0.26, way.z)
}

/** Calls [struck] at the first blow [body] takes from somebody else in the next [ticks]. */
private fun onBlow(body: LivingEntity, ticks: Int, power: String, struck: (IncomingDamage) -> Unit) =
    AbilityServices.events.scopeOf(body.uuid, AbilityIdentity.of(power)).on<IncomingDamage>(durationTicks = ticks) {
        if (it.victim === body && it.amount > 0 && it.attacker != null && it.attacker !== body) struck(it)
    }

// ── Seq. 9 ─────────────────────────────────────────────────────────────────────

/**
 * A Reader reads the weapon in the mark's hand: it comes apart there before everybody's eyes and goes together again, and for
 * [ticks] a blow with such a weapon does only [share] of its harm. Whoever takes another weapon is a stranger again.
 */
class ReadWeapon(val ticks: Int, val share: Double) : Mechanic {
    override val type get() = "read_weapon"

    override fun fits(caster: LivingEntity, target: LivingEntity?): Boolean =
        target != null && !target.mainHandItem.isEmpty && read[caster.uuid]?.let { it.item === target.mainHandItem.item && it.until > scheduling.tick } != true

    override fun apply(cast: SkillCast, subject: LivingEntity) {
        val caster = cast.caster
        val foe = cast.target ?: return
        val weapon = foe.mainHandItem.copy()
        toAll(foe, TowerPayload.Weapon(caster.id, foe.id, weapon, Vec3.ZERO))
        Eyes.light(caster, EyeGlow.TOWER)
        sound(cast.level, foe.position(), ModSounds.PAGE_RUSTLE, 0.8f, 0.8f)
        later(scheduling, TowerPayload.Weapon.READ) {
            Eyes.dim(caster)
            // Put away in time, there was nothing to finish reading.
            if (!busy(caster, cast.level) || foe.mainHandItem.item !== weapon.item || !caster.hasLineOfSight(foe)) return@later
            read[caster.uuid] = Read(weapon.item, scheduling.tick + ticks)
            sound(cast.level, foe.position(), ModSounds.PIECE_CLICK, 0.8f, 0.7f)
            AbilityServices.events.scopeOf(caster.uuid, READING).on<IncomingDamage>(durationTicks = ticks) { blow ->
                if (blow.victim !== caster || blow.attacker == null || weaponOf(blow).item !== weapon.item) return@on
                blow.scale(share)
                val from = blow.source.sourcePosition ?: return@on
                // Where it came down on the hide.
                val side = flatDirection(caster.position(), from).scale(caster.bbWidth * 0.45)
                toAll(caster, TowerPayload.Weapon(caster.id, TowerPayload.Weapon.TURNED, weapon, Vec3(side.x, caster.bbHeight * (0.5 + caster.random.nextDouble() * 0.2), side.z)))
                sound(cast.level, caster.position(), ModSounds.PLASTER_CRACK, 0.7f, 0.7f)
            }
        }
    }

    private class Read(val item: Item, val until: Long)

    companion object {
        private val READING = AbilityIdentity.of("whitetower_reading")
        private val read = HashMap<UUID, Read>()

        fun reset() = read.clear()

        val CODEC: MapCodec<ReadWeapon> = RecordCodecBuilder.mapCodec { row ->
            row.group(
                Codec.INT.optionalFieldOf("ticks", 300).forGetter(ReadWeapon::ticks),
                Codec.DOUBLE.optionalFieldOf("share", 0.5).forGetter(ReadWeapon::share),
            ).apply(row, ::ReadWeapon)
        }
    }
}

// ── Seq. 8 ─────────────────────────────────────────────────────────────────────

/**
 * It apes the last blow it was dealt: the same weapon is in its hand for as long as it takes, and the same blow comes back, no
 * harder than [most]. What was shot at it is shot back.
 */
class Ape(val most: Float) : Mechanic {
    override val type get() = "ape"

    override fun fits(caster: LivingEntity, target: LivingEntity?): Boolean =
        target != null && Noticed.blow(caster, target)?.let { it.flew || reaches(caster, target, LEAP) } == true

    override fun apply(cast: SkillCast, subject: LivingEntity) {
        val caster = cast.caster
        val foe = cast.target ?: return
        val blow = Noticed.blow(caster, foe) ?: return
        Noticed.spend(caster)
        // Only shown: there is nothing in its hand to be dropped or taken.
        show(caster, blow.weapon)
        toAll(caster, TowerPayload.Weapon(caster.id, TowerPayload.Weapon.RAISED, blow.weapon, Vec3.ZERO))
        face(caster, foe.eyePosition)
        sound(cast.level, caster.position(), ModSounds.PIECE_CLICK, 0.9f, 0.8f)
        // The weapon is seen a moment longer than the blow.
        lasting(scheduling, RAISED + FLIES, 1, end = { later(scheduling, LOWERED) { show(caster, caster.mainHandItem) } }) { age ->
            if (!busy(caster, cast.level) || !foe.isAlive || foe.level() !== cast.level) return@lasting false
            when {
                age < RAISED -> face(caster, foe.eyePosition)
                age == RAISED && blow.flew -> shoot(caster, foe, blow)
                age == RAISED -> lunge(caster, foe)
                !blow.flew && age <= RAISED + FLIES && reaches(caster, foe, ARM) -> {
                    caster.swing(InteractionHand.MAIN_HAND, true)
                    foe.hurtServer(cast.level, cast.level.damageSources().mobAttack(caster), blow.much.coerceAtMost(most) * cast.power)
                    return@lasting false
                }
            }
            true
        }
    }

    private fun shoot(caster: LivingEntity, foe: LivingEntity, blow: Noticed.Blow) {
        val level = caster.level() as ServerLevel
        caster.swing(InteractionHand.MAIN_HAND, true)
        val arrow = Arrow(level, caster, ItemStack(Items.ARROW), null)
        arrow.pickup = AbstractArrow.Pickup.DISALLOWED
        val to = foe.boundingBox.center.subtract(arrow.position())
        arrow.shoot(to.x, to.y + to.horizontalDistance() * 0.08, to.z, SPEED, 1f)
        arrow.setBaseDamage((blow.much.coerceAtMost(most) / SPEED).toDouble())
        level.addFreshEntity(arrow)
        sound(level, caster.position(), net.minecraft.sounds.SoundEvents.ARROW_SHOOT, 1f, 0.8f)
    }

    private fun show(caster: LivingEntity, item: ItemStack) {
        val packet = ClientboundSetEquipmentPacket(caster.id, listOf(Pair.of(EquipmentSlot.MAINHAND, item)))
        PlayerLookup.tracking(caster).forEach { it.connection.send(packet) }
    }

    companion object {
        /** It stands with the weapon raised: time to be gone. */
        const val RAISED = TowerPayload.Weapon.UP
        private const val FLIES = 10
        private const val LOWERED = 6
        private const val LEAP = 5.0
        private const val ARM = 1.0
        private const val SPEED = 1.6f

        val CODEC: MapCodec<Ape> = Codec.FLOAT.optionalFieldOf("most", 14f).xmap(::Ape, Ape::most)
    }
}

/**
 * Deduction: what the mark is doing says where it is weak. The place turns to plaster on it, and [WATCHED] ticks later the
 * creature is on it: for [damage], and with what a broken hand, knee, back or head costs. A shield stops it, and so does not
 * being there; and whoever stands still, facing it and unhurt has given nothing away.
 */
class WeakSpot(val damage: Float) : Mechanic {
    override val type get() = "weak_spot"

    override fun fits(caster: LivingEntity, target: LivingEntity?): Boolean =
        target != null && reaches(caster, target, LEAP) && caster.hasLineOfSight(target) && betrayed(caster, target) != null

    override fun apply(cast: SkillCast, subject: LivingEntity) {
        val caster = cast.caster
        val foe = cast.target ?: return
        val part = betrayed(caster, foe) ?: return
        fun tell(stage: Clue.Stage) = toAll(foe, Clue(foe.id, part, stage, 0))
        tell(Clue.Stage.WEAK)
        Eyes.light(caster, EyeGlow.TOWER)
        sound(cast.level, foe.position(), ModSounds.BRASS_TOLL, 0.6f, 1.2f)
        lasting(scheduling, WATCHED + FLIES, 1, end = {
            Eyes.dim(caster)
            // ponytail: it also closes the study a player may have of the same body; a study of its own for each reader, if that is ever seen.
            tell(Clue.Stage.OVER)
        }) { age ->
            if (!busy(caster, cast.level) || !foe.isAlive || foe.level() !== cast.level) return@lasting false
            if (age < WATCHED) face(caster, foe.eyePosition)
            if (age == WATCHED) lunge(caster, foe)
            if (age <= WATCHED || !reaches(caster, foe, ARM)) return@lasting true
            caster.swing(InteractionHand.MAIN_HAND)
            // Turned to face it, a back is only a breast.
            val behind = part != Weakness.BACK || away(caster, foe)
            val hurt = damage * cast.power * if (part == Weakness.BACK && behind) 2f else 1f
            if (foe.hurtServer(cast.level, cast.level.damageSources().mobAttack(caster), hurt) && behind) Deduction.crack(part, foe)
            false
        }
    }

    private fun away(caster: LivingEntity, foe: LivingEntity) =
        Vec3.directionFromRotation(0f, foe.yBodyRot).dot(flatDirection(foe.position(), caster.position())) < -0.3

    private fun betrayed(caster: LivingEntity, foe: LivingEntity): Weakness? = when {
        foe.isUsingItem && !foe.isBlocking || foe.swinging || Noticed.seen(caster, JUST).any { it.by === foe } -> Weakness.HAND
        away(caster, foe) -> Weakness.BACK
        foe.isSprinting || !foe.onGround() -> Weakness.KNEE
        foe.hurtTime > 0 -> Weakness.HEAD
        else -> null
    }

    companion object {
        const val WATCHED = 18
        private const val FLIES = 10
        private const val LEAP = 5.5
        private const val ARM = 0.8
        private const val JUST = 10

        val CODEC: MapCodec<WeakSpot> = Codec.FLOAT.fieldOf("damage").xmap(::WeakSpot, WeakSpot::damage)
    }
}

// ── Seq. 6 ─────────────────────────────────────────────────────────────────────

/**
 * A Polymath winds between the palms what it has just seen used, by whomever, or else one of [known]. It is [share] of the real
 * thing; a blow knocks it out of the hands, and now and then it tangles and turns on whoever made it.
 */
class Imitate(val known: List<ResourceKey<CreatureSkill>>, val share: Double, val risk: Double) : Mechanic {
    override val type get() = "imitate"

    override fun fits(caster: LivingEntity, target: LivingEntity?): Boolean = target != null && pick(caster, target) != null

    override fun apply(cast: SkillCast, subject: LivingEntity) {
        val caster = cast.caster
        val foe = cast.target ?: return
        val skill = pick(caster, foe) ?: return
        val power = skill.power ?: return
        val crooked = caster.random.nextDouble() < risk
        var struck = false
        Eyes.light(caster, EyeGlow.TOWER)
        val blow = onBlow(caster, WINDS + 1, SOURCE) { struck = true }
        toAll(caster, Making(caster.id, power.id, WINDS, 0.5f, crooked))
        fun over(end: Made.End) = toAll(caster, Made(caster.id, end, caster.eyePosition, caster.yRot, caster.xRot))
        lasting(scheduling, WINDS, 1, end = { blow.cancel(); Eyes.dim(caster) }) { age ->
            if (caster.isRemoved || !caster.isAlive) return@lasting false
            if (struck || !busy(caster, cast.level)) {
                over(Made.End.STRUCK)
                sound(cast.level, caster.position(), ModSounds.PLASTER_CRACK, 0.8f, 1.2f)
                return@lasting false
            }
            face(caster, foe.eyePosition)
            if (age < WINDS) return@lasting true
            when {
                !foe.isAlive || foe.level() !== cast.level -> over(Made.End.BACK)
                crooked -> {
                    over(Made.End.INWARD)
                    later(scheduling, INTO) {
                        if (caster.isAlive) caster.hurtServer(cast.level, cast.level.damageSources().magic(), (caster.maxHealth * 0.08f).coerceIn(2f, 16f))
                    }
                }
                else -> {
                    over(Made.End.OUT)
                    Creatures.sequenceOf(caster)?.let { AbilityServices.publish(CreatureCast(caster, power, it)) }
                    Potency.at(share) { skill.release(caster, foe, foe.position(), cast.power) }
                }
            }
            true
        }
    }

    private fun pick(caster: LivingEntity, foe: LivingEntity): CreatureSkill? {
        val level = caster.level() as ServerLevel
        fun fit(skill: CreatureSkill) = skill.power?.let { Imitation.copyable(it.id) } == true && (skill.range ?: FAR) >= caster.distanceTo(foe) &&
            // Its own pathway it knows without imitating.
            Imitation.pathwayOf(skill.power.id)?.name != "WhiteTower" && skill.fits(caster, foe)
        val all = level.registryAccess().lookupOrThrow(CreatureRegistries.SKILL)
        for (use in Noticed.seen(caster, REMEMBERED).distinctBy { it.power }) {
            all.listElements().map { it.value() }.filter { it.power?.id == use.power && fit(it) }.findFirst().orElse(null)?.let { return it }
        }
        // One and the same answer for this moment: it is asked for twice.
        return known.mapNotNull { Creatures.skill(level, it) }.filter(::fit).let { it.getOrNull(((scheduling.tick / WINDS) % it.size.coerceAtLeast(1)).toInt()) }
    }

    companion object {
        const val WINDS = 28
        private const val SOURCE = "whitetower_imitation"
        private const val REMEMBERED = Noticed.KEPT
        private const val FAR = 14.0
        /** As long as the client leads it back into the breast. */
        private const val INTO = 11

        val CODEC: MapCodec<Imitate> = RecordCodecBuilder.mapCodec { row ->
            row.group(
                ResourceKey.codec(CreatureRegistries.SKILL).listOf().optionalFieldOf("known", emptyList()).forGetter(Imitate::known),
                Codec.DOUBLE.optionalFieldOf("share", 0.6).forGetter(Imitate::share),
                Codec.DOUBLE.optionalFieldOf("risk", 0.2).forGetter(Imitate::risk),
            ).apply(row, ::Imitate)
        }
    }
}

/**
 * Analysis: a power has just been used, and the beast follows its current through the body with its eyes for [FOLLOWS] ticks.
 * Out of its sight, or with a blow at it, the thread is lost; else the current is torn for [ticks].
 */
class Tear(val ticks: Int) : Mechanic {
    override val type get() = "tear"

    override fun fits(caster: LivingEntity, target: LivingEntity?): Boolean =
        target != null && caster.hasLineOfSight(target) && !Analysis.sawThrough(caster.uuid, target.uuid) && used(caster, target) != null

    override fun apply(cast: SkillCast, subject: LivingEntity) {
        val caster = cast.caster
        val foe = cast.target ?: return
        val power = used(caster, foe) ?: return
        var struck = false
        val blow = onBlow(caster, FOLLOWS + 1, "whitetower_analysis") { struck = true }
        Eyes.light(caster, EyeGlow.TOWER)
        // The current stands out in the body while it is looked at, for whoever is by.
        toAll(foe, TowerPayload.Used(foe.id, power, foreign = false, known = false))
        sound(cast.level, foe.position(), ModSounds.MIND_PULSE, 0.8f, 0.7f)
        lasting(scheduling, FOLLOWS, 1, end = { blow.cancel(); Eyes.dim(caster) }) { age ->
            if (struck || !busy(caster, cast.level) || !foe.isAlive || foe.level() !== cast.level || !caster.hasLineOfSight(foe)) return@lasting false
            face(caster, foe.boundingBox.center)
            if (age % 10 == 0) sound(cast.level, foe.position(), ModSounds.PIECE_CLICK, 0.5f, 0.8f + age * 0.012f)
            if (age == FOLLOWS) {
                Analysis.tear(caster, foe, power, ticks)
                sound(cast.level, foe.position(), ModSounds.RITE_TEAR, 0.9f, 0.8f)
            }
            true
        }
    }

    private fun used(caster: LivingEntity, foe: LivingEntity): String? =
        Noticed.seen(caster, JUST).firstOrNull { it.by === foe && Imitation.copyable(it.power) }?.power

    companion object {
        const val FOLLOWS = 40
        private const val JUST = 100

        val CODEC: MapCodec<Tear> = Codec.INT.optionalFieldOf("ticks", 300).xmap(::Tear, Tear::ticks)
    }
}

// ── Seq. 5 ─────────────────────────────────────────────────────────────────────

/** The Mirror Curse: the mark is caught in a mirror with the wounds it has, and they are torn open again for [share] of what they were. */
class HoldMirror(val share: Float) : Mechanic {
    override val type get() = "hold_mirror"

    override fun fits(caster: LivingEntity, target: LivingEntity?): Boolean = target != null && curse.sees(caster, target)

    override fun apply(cast: SkillCast, subject: LivingEntity) {
        cast.target?.let { curse.hold(cast.caster, it, share) }
    }

    companion object {
        val CODEC: MapCodec<HoldMirror> = Codec.FLOAT.optionalFieldOf("share", 0.7f).xmap(::HoldMirror, HoldMirror::share)
    }
}

/** A composed spell, one of [spells], goes together in the palm and flies. A blow meanwhile scatters it. A Magister who sees it may draw a detail out of it. */
class Compose(val spells: List<Spell>) : Mechanic {
    override val type get() = "compose"

    override fun apply(cast: SkillCast, subject: LivingEntity) {
        val caster = cast.caster
        val foe = cast.target ?: return
        val worn = caster.health > caster.maxHealth * 0.7f
        // Armour is for whoever has begun to need it.
        val spell = spells.filter { it.first.form != Form.ARMOUR || !worn }.ifEmpty { spells }.let { it[caster.random.nextInt(it.size)] }
        var struck = false
        fun tell(stage: ArtPayload.Stage, lasts: Int) = Work.say(
            cast.level, caster.position(),
            ArtPayload(caster.id, 0, 0, 0, spell.code, spell.first.carries.ordinal, stage, caster.position(), caster.lookAngle, lasts, 1f, ArtPayload.NO_TINT, emptyList(), emptyList()),
        )
        Eyes.light(caster, EyeGlow.TOWER)
        val blow = onBlow(caster, GATHERS + 1, SOURCE) { struck = true }
        tell(ArtPayload.Stage.ASSEMBLE, GATHERS)
        Sources.witness(caster, spell)
        lasting(scheduling, GATHERS, 1, end = { blow.cancel(); Eyes.dim(caster) }) { age ->
            if (struck || !busy(caster, cast.level)) {
                tell(ArtPayload.Stage.BREAK, 0)
                return@lasting false
            }
            if (foe.isAlive && foe.level() === cast.level) face(caster, foe.boundingBox.center)
            if (age % 4 == 0) sound(cast.level, caster.position(), ModSounds.PIECE_CLICK, 0.45f, 0.9f + 0.7f * age / GATHERS)
            if (age == GATHERS) Arts.conjure(cast.level, caster, spell, Creatures.sequenceOf(caster) ?: MAGISTER, SOURCE)
            true
        }
    }

    companion object {
        const val GATHERS = 22
        private const val SOURCE = "whitetower_spellcasting"
        private const val MAGISTER = 5

        private val SPELL: Codec<Spell> = Codec.STRING.comapFlatMap({ code -> Spell.of(code)?.let { DataResult.success(it) } ?: DataResult.error { "Немає такого заклинання: «$code»" } }, Spell::code)

        val CODEC: MapCodec<Compose> = SPELL.listOf(1, 16).fieldOf("spells").xmap(::Compose, Compose::spells)
    }
}

/** Forgets everything creatures of the Tower have noticed and read. */
internal fun resetTower() {
    Noticed.reset()
    ReadWeapon.reset()
}
