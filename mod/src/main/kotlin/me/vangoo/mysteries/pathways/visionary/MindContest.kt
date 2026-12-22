package me.vangoo.mysteries.pathways.visionary

import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.SessionScope
import me.vangoo.mysteries.ability.context.Beyonders
import me.vangoo.mysteries.effect.EyeGlow
import me.vangoo.mysteries.effect.Eyes
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity

/*
 * How a blow at a mind is met (plan §2.5): it is seen coming, and whoever knew in advance is ready for it. The caster's
 * pupils widen through a wind-up of a few ticks; a target who looked into them saw the blow coming, one who also crouched
 * braced for it, and a mind two Sequences above the caster's is out of its reach. Shared by Frenzy and Awe now, and by
 * the Hypnotist's powers next.
 */

/** How a mind met the blow. */
enum class Guard {
    /** Taken unawares. */
    OPEN,

    /** Looked the caster in the eye through the wind-up: the eyes are a window, and the blow came in through them. */
    MET,

    /** Looked, and crouched to brace: ready for it. */
    PREPARED,

    /** A cue planted beforehand holds the mind ([Cues.Cue.STEADY]): the blow shatters against it, and the cue with it. */
    HELD,

    /** Two Sequences or more above the caster: out of reach. */
    ABOVE,
}

/** One target watched through a wind-up. */
class Watch(val target: LivingEntity) {
    var met = false
    var prepared = false
}

/**
 * The wind-up: the caster's pupils widen for [ticks] while each of [targets] is watched for whether it looks into them,
 * and whether it crouches while it does. `null` if the caster is gone meanwhile. The eyes stay wide: [settle] dims them
 * once the blow has landed.
 */
suspend fun SessionScope.windup(ticks: Int, targets: List<LivingEntity>): List<Watch>? {
    val watches = targets.map(::Watch)
    owner?.let { Eyes.light(it, EyeGlow.VISIONARY) }
    repeat(ticks) {
        waitTicks(1)
        val caster = owner ?: return null
        for (watch in watches) {
            if (!looksAt(watch.target, caster)) continue
            watch.met = true
            if (watch.target.isShiftKeyDown) watch.prepared = true
        }
    }
    return watches
}

/** The pupils go back once the blow has landed, unless another power has lit the eyes since. */
fun settle(caster: Entity?) {
    if (caster != null && caster.getAttached(Eyes.GLOW) == EyeGlow.VISIONARY) Eyes.dim(caster)
}

/** How [watch]'s mind met the blow of a Visionary at [caster]. Asked once per blow: a cue that holds is spent by it. */
fun guardOf(beyonders: Beyonders, caster: Sequence, watch: Watch): Guard = when {
    gap(beyonders, caster, watch.target) <= -ABOVE_BY -> Guard.ABOVE
    Cues.steadied(watch.target) -> Guard.HELD
    watch.prepared -> Guard.PREPARED
    watch.met -> Guard.MET
    else -> Guard.OPEN
}

/** How many Sequences [target] stands below a Visionary at [caster]: negative when above. Anyone not a Beyonder is a 10. */
fun gap(beyonders: Beyonders, caster: Sequence, target: Entity): Int =
    (beyonders.of(target.uuid)?.sequence?.level ?: MORTAL) - caster.level

/** Glassy eyes on [body] for [ticks]: someone else is in that mind. Every player sees them; mobs have no eye layer. */
fun glaze(body: Entity, ticks: Int, scheduling: me.vangoo.mysteries.ability.context.Scheduling) {
    Eyes.light(body, EyeGlow.GLASSY)
    scheduling.after(ticks) { if (body.getAttached(Eyes.GLOW) == EyeGlow.GLASSY) Eyes.dim(body) }
}

private const val ABOVE_BY = 2
private const val MORTAL = 10
