package me.vangoo.mysteries.effect

import me.vangoo.domain.PathwayBranding
import me.vangoo.mysteries.ability.context.Scheduling
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.DoorKind
import me.vangoo.mysteries.net.payload.DoorShape
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.BlockParticleOption
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.server.level.ServerLevel
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.Vec3
import kotlin.math.atan2

/**
 * A Prohibition of teleportation as the Door meets it: [caster]'s own door only begins to run, and a heavy rusted leaf
 * comes down across it. It lets nobody through and hurts nobody; it is the refusal itself, and everyone near sees it.
 * It bars the way for [stands] ticks.
 */
internal fun rustedDoor(scheduling: Scheduling, caster: LivingEntity, stands: Int = RUST_TICKS) {
    val level = caster.level() as? ServerLevel ?: return
    val ahead = Vec3.directionFromRotation(0f, caster.yRot)
    // At arm's length, or against the wall if that is nearer: it must not fall inside one.
    val chest = caster.position().add(0.0, 1.0, 0.0)
    val hit = level.clip(ClipContext(chest, chest.add(ahead.scale(RUST_REACH)), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, caster))
    val reach = (hit.location.distanceTo(chest) - RUST_CLEARANCE).coerceAtLeast(RUST_CLOSEST)
    val footing = caster.position().add(ahead.scale(reach))
    val color = PathwayBranding.liquidOf("Door")
    ModChannels.WORLD_EFFECT.sendTo(
        PlayerLookup.around(level, footing, AUDIENCE),
        DoorShape.Door(footing, atan2(ahead.z, ahead.x).toFloat(), DoorKind.RUSTED, stands, 0f, color.packed, color.packed),
    )
    sound(level, footing, SoundEvents.AMETHYST_BLOCK_CHIME, 0.45f, CHIME_PITCH)
    later(scheduling, DoorKind.RUSTED.opened) {
        sound(level, footing, SoundEvents.ANVIL_LAND, 0.9f, 0.5f)
        sound(level, footing, SoundEvents.IRON_DOOR_CLOSE, 1.2f, 0.5f)
        val ground = level.getBlockState(BlockPos.containing(footing.subtract(0.0, 0.1, 0.0)))
        if (!ground.isAir) level.sendParticles(BlockParticleOption(ParticleTypes.BLOCK, ground), footing.x, footing.y + 0.05, footing.z, 26, 0.45, 0.02, 0.45, 0.12)
    }
    later(scheduling, DoorKind.RUSTED.opened + stands) { sound(level, footing, SoundEvents.GRAVEL_BREAK, 0.6f, 0.6f) }
}

private const val AUDIENCE = 64.0
private const val CHIME_PITCH = 1.15f

/** How far ahead the rusted door falls, how far off a wall it keeps, how near it may come, how long it stands. */
private const val RUST_REACH = 2.2
private const val RUST_CLEARANCE = 0.3
private const val RUST_CLOSEST = 0.7
internal const val RUST_TICKS = 44

/** In front of a Traveller it crumbles sooner: behind it there is a reflection to be seen. */
internal const val RUST_BRIEF_TICKS = 10
