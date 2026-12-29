package me.vangoo.mysteries.pathways.tyrant

import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.net.payload.TyrantShape
import me.vangoo.mysteries.pathways.common.quench
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.minecraft.core.BlockPos
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.CollisionContext

/**
 * A corrosive downpour (Tyrant, Seq. 5) out of a cloud of its own over one place. It is a real rain: whatever is under a roof, a
 * crown of leaves or a ledge stays dry, and one may walk out of it. Whoever does not is wet, hurt every second, and what they
 * wear is eaten away.
 */
internal class Deluge private constructor(private val told: TyrantShape.Deluge, private val harm: Float) {

    private var age = 0

    /** One tick of it, from the first of its gathering; `false`: it has rained itself out. */
    fun step(caster: LivingEntity): Boolean {
        val rains = ++age - TyrantShape.Deluge.HANGS
        if (rains < 0) return true
        if (rains == 0) Billow.sound(caster, told.at, ModSounds.DELUGE_BURSTS)
        if (rains >= TyrantShape.Deluge.RAINS) return false.also { falling -= this }
        falling[this] = caster.level()
        if (rains % TICKS_PER_SECOND == 0) {
            pour(caster)
            caster.level().playSound(null, told.at.x, told.at.y + 1, told.at.z, ModSounds.DELUGE_POURS, SoundSource.PLAYERS, 1.2f, 1f)
        }
        return true
    }

    /** It is dispersed before its time. */
    fun disperse(caster: LivingEntity?) {
        falling -= this
        if (age < TyrantShape.Deluge.HANGS + TyrantShape.Deluge.RAINS) caster?.let { tell(it, TyrantShape.Break(told.id, false)) }
    }

    /** Once a second while it falls. */
    private fun pour(caster: LivingEntity) {
        val level = caster.world
        val at = told.at
        val r = TyrantShape.Deluge.RADIUS
        for (body in level.getEntitiesOfClass(LivingEntity::class.java, AABB(at.x - r, at.y - 5, at.z - r, at.x + r, at.y + told.high, at.z + r)) { takes(caster, it) }) {
            val (dx, dz) = body.x - at.x to body.z - at.z
            if (dx * dx + dz * dz > r * r || !open(level, body.eyePosition)) continue
            Soaked.soak(body)
            body.hurtServer(level, level.damageSources().indirectMagic(caster, caster), harm)
            if (body is Player && body.abilities.invulnerable) continue
            for (slot in WORN) body.getItemBySlot(slot).let { if (it.isDamageableItem) it.hurtAndBreak(EATS, body, slot) }
        }
        // Fire goes out wherever the rain comes to it.
        for (x in -r.toInt()..r.toInt()) for (z in -r.toInt()..r.toInt()) {
            if (x * x + z * z > r * r) continue
            val from = Vec3(at.x + x, at.y + told.high - 0.5, at.z + z)
            val hit = level.clip(ClipContext(from, from.add(0.0, -told.high - 5.0, 0.0), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()))
            val foot = if (hit.type == HitResult.Type.MISS) continue else BlockPos.containing(hit.location.add(0.0, -0.05, 0.0))
            quench(level, foot)
            quench(level, foot.above())
        }
    }

    /** Whether there is nothing between [place] and the cloud. */
    private fun open(level: Level, place: Vec3): Boolean =
        level.clip(ClipContext(place, Vec3(place.x, told.at.y + told.high, place.z), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty())).type == HitResult.Type.MISS

    companion object {
        /** Those that rain now, and in what world. */
        private val falling = HashMap<Deluge, Level>()

        fun reset() = falling.clear()

        /** Whether one of them falls upon [place]. */
        fun wets(level: Level, place: Vec3): Boolean = falling.any { (rain, where) ->
            where === level && place.y in rain.told.at.y - 5..rain.told.at.y + rain.told.high && place.subtract(rain.told.at).horizontalDistance() <= TyrantShape.Deluge.RADIUS && rain.open(level, place)
        }

        /** The ground under [body] that a rain over it would fall upon: one who flies has the cloud above them as well, however far the ground is. */
        fun under(body: LivingEntity): Vec3 = Vec3(body.x, maxOf(Swell.floor(body.world, body, body.position(), 0.6, 12.0) ?: body.y, body.y - FLIES), body.z)

        /** How much room there is over [at] for a cloud; under [LEAST] it has nowhere to gather. */
        fun room(by: LivingEntity, at: Vec3): Double =
            by.level().clip(ClipContext(at.add(0.0, 0.5, 0.0), at.add(0.0, HIGH, 0.0), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, by)).location.y - at.y

        fun gather(caster: LivingEntity, spring: Spring, at: Vec3, harm: Float): Deluge {
            val told = TyrantShape.Deluge(nextWater(), at, (room(caster, at) - 0.2).toFloat())
            tell(caster, TyrantShape.Draw(caster.id, spring.at, GATHERS, lights = false))
            tell(caster, told)
            Billow.sound(caster, at, ModSounds.DELUGE_GATHERS)
            return Deluge(told, harm)
        }

        /** How far below one who flies the rain may end: the cloud has to stay over their head. */
        private const val FLIES = 4.0
        private const val GATHERS = 8
        /** How high the cloud stands where nothing is in its way, and the least it needs. */
        private const val HIGH = 10.0
        const val LEAST = 4.0
        private const val EATS = 4
        private val WORN = listOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)
    }
}
