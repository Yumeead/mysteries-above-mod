package me.vangoo.mysteries.pathways.tyrant

import me.vangoo.mysteries.ability.Potency
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.lasting
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.TyrantShape
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.phys.Vec3

/** Bonds of wind (Tyrant, Seq. 5): a whirl shuts round a body, and with it goes round whatever lay about. A Door opens them like any other bonds. */
internal object Whirl {

    fun bind(caster: ServerPlayer, target: LivingEntity, ticks: Int) {
        val level = target.level() as ServerLevel
        Restraints.hold(target, ticks, caster)
        val long = Potency.ticks(ticks, target)
        tell(level, target, long)
        level.playSound(null, target.x, target.y + 1, target.z, ModSounds.WIND_BINDS, SoundSource.PLAYERS, 1f, 1f)
        var held = true
        lasting(AbilityServices.scheduling, long, 1, end = { if (held) loose(level, target) }) { age ->
            if (!Restraints.isRestrained(target) || !target.isAlive) return@lasting false.also { held = false; loose(level, target) }
            for (thing in level.getEntitiesOfClass(ItemEntity::class.java, target.boundingBox.inflate(REACH, 1.0, REACH))) spin(thing, target, age)
            true
        }
    }

    /** One tick of its way round: drawn to a ring at some height of its own, and pushed along it. */
    private fun spin(thing: ItemEntity, target: LivingEntity, age: Int) {
        val off = thing.position().subtract(target.position())
        val flat = off.multiply(1.0, 0.0, 1.0).let { if (it.lengthSqr() < 1e-3) Vec3(1.0, 0.0, 0.0) else it }
        val out = flat.normalize()
        val high = 0.4 + 0.35 * (thing.id % 4) + 0.15 * kotlin.math.sin(age * 0.2 + thing.id)
        thing.deltaMovement = Vec3(-out.z, 0.0, out.x).scale(0.34).add(out.scale((RING - flat.length()) * 0.25)).add(0.0, (high - off.y) * 0.2 + 0.04, 0.0)
        thing.hurtMarked = true
        thing.setPickUpDelay(5)
    }

    private fun loose(level: ServerLevel, target: LivingEntity) {
        tell(level, target, 0)
        level.playSound(null, target.x, target.y, target.z, ModSounds.WIND_DROPS, SoundSource.PLAYERS, 0.9f, 1f)
    }

    private fun tell(level: ServerLevel, target: LivingEntity, ticks: Int) = ModChannels.WORLD_EFFECT.sendTo(PlayerLookup.around(level, target.position(), 64.0), TyrantShape.Whirl(target.id, ticks))

    private const val REACH = 3.0
    private const val RING = 1.35
}
