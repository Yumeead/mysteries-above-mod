package me.vangoo.mysteries.pathways.whitetower

import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityContext
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.context.Targeting
import me.vangoo.mysteries.ability.runtime.AbilityModes
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.Vec3

/**
 * How an imitation goes wrong (White Tower plan, §7.7). The power happens all the same, only it is told a different world:
 * no power is written for, and none is asked.
 */
enum class Mutation {
    /** Whoever cast it is its target. */
    INWARD,
    /** It flies at an angle. */
    ASKEW,
    /** It goes off later, from where its caster stood. */
    LATE,
    /** Another power of the same pathway comes out. */
    OTHER,
    /** The pieces fall, and that is all. */
    CRUMBLED;

    companion object {
        /** What may become of [power]; [kin]: some other power of its pathway is known. */
        fun of(power: String, kin: Boolean): List<Mutation> = entries.filter {
            when (it) {
                INWARD -> power !in OUTWARD && power !in AIMLESS
                ASKEW -> power !in AIMLESS
                OTHER -> kin
                else -> true
            }
        }

        /** They go where the caster looks or strike all round, and never notice who they were told to aim at. */
        internal val OUTWARD = setOf(
            "fool_air_bullet", "fool_burning", "error_mental_disruption", "justiciar_brand_of_restraint", "death_undead_knowledge",
            "tyrant_lightning_bolt_arrow", "tyrant_windblades", "tyrant_water_control", "tyrant_sea_lunge", "tyrant_corrosive_deluge", "sun_sunshine", "door_burning", "door_blink", "door_flash",
        )

        /** They work on the caster or on the whole place: neither a turn nor a target is anything to them. */
        internal val AIMLESS = setOf(
            "death_spirit_vision", "death_corpse_guise", "death_gatekeeper_step", "death_spirit_communication", "death_door_to_the_underworld",
            "door_escape_trick", "door_divination_arts", "door_ritual_magic", "door_travellers_door",
            "error_shadow_theft", "error_decryption", "error_conceptual_attack",
            "fool_shapeshifting", "fool_paper_substitution", "fool_divination_arts", "fool_marionettist_control", "common_ritual_magic",
            "justiciar_psychic_piercing", "justiciar_power_prohibition", "justiciar_area_of_jurisdiction", "justiciar_authority", "justiciar_verdict",
            "sun_holy_wave", "sun_blessing", "sun_halo", "sun_daytime", "sun_night_vision", "sun_holy_oath", "sun_singing",
            "tyrant_singing", "tyrant_sea_tongue", "tyrant_pressure_wave", "tyrant_eavesdrop", "tyrant_water_curtain", "tyrant_wind_flight", "tyrant_wind_sprint",
            "tyrant_wind_imbued_hands", "tyrant_wrath", "tyrant_sea_memory", "tyrant_thunder_voice", "tyrant_restorative_water",
            "visionary_psychological_invisibility", "visionary_intent_reader",
            "whitetower_ritual_magic", "whitetower_crime_reconstruction",
        )
    }
}

/** The world as an imitated power is told it: a [sequence] of its own, the mode picked for the copy, and maybe a target it did not choose. */
internal class Told(base: CastContext, override val sequence: Sequence, override val modes: AbilityModes, self: LivingEntity? = null) : CastContext by base {
    override val targeting: Targeting = if (self == null) base.targeting else object : Targeting by base.targeting {
        override fun livingNear(radius: Double) = listOf(self)
        override fun playersNear(radius: Double) = listOfNotNull(self as? ServerPlayer)
        override fun lookingAt(maxRange: Double) = self
        override fun playerLookingAt(maxRange: Double) = self as? ServerPlayer
    }
    override val look: Vec3 get() = caster.getViewVector(1f)
    override val eye: Vec3 get() = caster.eyePosition
    override val origin: Vec3 get() = caster.position()
}

/** The same for a power already at work that is only asked to change its mode. */
internal class Retold(base: AbilityContext, override val sequence: Sequence, override val modes: AbilityModes) : AbilityContext by base

/** Where somebody stands and which way they look. */
internal class Stance(val at: Vec3, val yaw: Float, val pitch: Float) {
    constructor(body: ServerPlayer) : this(body.position(), body.yRot, body.xRot)

    /**
     * What a power asks of its caster directly, past the context, is asked of a body that stands so for the length of the
     * call. No client hears of it: it is over within the tick.
     */
    fun <T> during(caster: ServerPlayer, block: () -> T): T {
        val was = caster.position()
        val (yRot, xRot, head) = Triple(caster.yRot, caster.xRot, caster.yHeadRot)
        caster.setPos(at)
        turn(caster, yaw, pitch, yaw)
        try {
            return block()
        } finally {
            // A power that carried its caster off has the last word.
            if (caster.position() == at) caster.setPos(was)
            turn(caster, yRot, xRot, head)
        }
    }

    private fun turn(body: ServerPlayer, yaw: Float, pitch: Float, head: Float) {
        body.yRot = yaw
        body.xRot = pitch
        body.yHeadRot = head
        // The gaze is measured from where the head was a tick ago.
        body.yHeadRotO = head
        body.yRotO = yaw
        body.xRotO = pitch
    }
}
