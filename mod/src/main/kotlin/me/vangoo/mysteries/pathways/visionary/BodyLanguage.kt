package me.vangoo.mysteries.pathways.visionary

import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.Disguise
import me.vangoo.mysteries.ability.context.Beyonders
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Mind
import net.minecraft.tags.ItemTags
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import java.util.EnumSet

/*
 * What a body gives away, read the way the Spectator reads it: off the body, not off a status screen. Shared by Body
 * Language (Seq. 9), which reads it, and Mind Reading (Seq. 8), which reads one step further, into what comes next.
 */

/** The Seq. at which a Telepathist knows which face to show: their tells read as calm to any Visionary not above them. */
const val ACTING_SEQUENCE = 8

/** What [body]'s body language tells [reader] (a Visionary at [sequence]) right now. */
fun tellsOf(reader: Entity, body: LivingEntity, beyonders: Beyonders, sequence: Sequence): Set<Mind.Tell> {
    val actor = beyonders.of(body.uuid)
    if (actor != null && actor.pathway.name == Visionary.NAME && actor.sequence.level <= ACTING_SEQUENCE &&
        actor.sequence.level <= sequence.level
    ) return emptySet()

    val health = body.health / body.maxHealth.coerceAtLeast(1f)
    val tells = EnumSet.noneOf(Mind.Tell::class.java)
    if (health < 0.5f) tells += Mind.Tell.TREMBLE
    if (health < 0.25f) tells += Mind.Tell.LIMP
    if (body is Player && body.foodData.foodLevel < HUNGRY) tells += Mind.Tell.HUNGER
    if (health < 0.25f || (body.isSprinting && movingAway(body, reader))) tells += Mind.Tell.FEAR
    if (hostileTo(body, reader)) tells += Mind.Tell.HOSTILE
    if (body.isInvisible || Disguise.isWorn(body.uuid) || Psyche.has(body, Psyche.Mark.CUE) || Alterations.of(body).isNotEmpty()) tells += Mind.Tell.HIDDEN
    return tells
}

/** Whether [body] means [other] harm: a mob set on them, or a player looking straight at them with a weapon drawn. */
fun hostileTo(body: LivingEntity, other: Entity): Boolean = when (body) {
    is Mob -> body.target === other
    is Player -> looksAt(body, other) && isArmed(body.mainHandItem)
    else -> false
}

/** Whether [body]'s gaze rests on [other]: within a few degrees of their middle. */
fun looksAt(body: LivingEntity, other: Entity): Boolean {
    val toOther = other.boundingBox.center.subtract(body.eyePosition)
    return toOther.lengthSqr() > 1e-6 && toOther.normalize().dot(body.getViewVector(1f)) > GAZE_DOT
}

/** Whether [body] went away from [from] over its last tick. */
fun movingAway(body: Entity, from: Entity): Boolean {
    val dx = body.x - body.xo
    val dz = body.z - body.zo
    return dx * (body.x - from.x) + dz * (body.z - from.z) > 0 && dx * dx + dz * dz > MOVING * MOVING
}

/** Something one uses on someone: a weapon, or what burns and blows up. */
fun isArmed(stack: ItemStack): Boolean =
    !stack.isEmpty && (stack.typeHolder().`is`(ItemTags.SWORDS) || stack.typeHolder().`is`(ItemTags.AXES) ||
        stack.typeHolder().`is`(ItemTags.SPEARS) || stack.item in DANGEROUS)

private val DANGEROUS: Set<Item> = setOf(
    Items.BOW, Items.CROSSBOW, Items.TRIDENT, Items.MACE, Items.TNT, Items.TNT_MINECART, Items.SPLASH_POTION,
    Items.LINGERING_POTION, Items.LAVA_BUCKET, Items.FIRE_CHARGE, Items.FLINT_AND_STEEL, Items.END_CRYSTAL,
)

private const val HUNGRY = 6
private const val GAZE_DOT = 0.97
private const val MOVING = 0.05
