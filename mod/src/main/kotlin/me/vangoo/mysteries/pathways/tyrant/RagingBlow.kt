package me.vangoo.mysteries.pathways.tyrant

import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.payload.TyrantShape
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.sounds.SoundSource
import net.minecraft.world.damagesource.DamageType
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3

/** The Raging Blow on its way from a fist: the same places on the server and on every client ([TyrantShape.Blow]). */
internal class RagingBlow(striker: LivingEntity, private val way: Vec3, contact: Float, slam: Float) {
    private val from = striker.eyePosition.add(0.0, -0.4, 0.0)
    private val swell = Swell(contact, slam, HARM)
    private var gone = TyrantShape.Blow.START

    init {
        tell(striker, TyrantShape.Blow(striker.id, from, way))
        striker.level().playSound(null, striker.x, striker.y + 1, striker.z, ModSounds.RAGING_BLOW, SoundSource.PLAYERS, 1f, 0.95f + striker.random.nextFloat() * 0.1f)
    }

    /** One tick of it; `false`: it is spent. */
    fun step(striker: LivingEntity): Boolean {
        val level = striker.world
        val heart = from.add(way.scale(gone))
        val wall = level.clip(ClipContext(from, heart, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, striker)).type != HitResult.Type.MISS
        if (wall) return false.also { swell.dashAll(striker) }
        Curtain.meets(level, from, heart, striker.uuid)?.let { it.splash(2f); swell.letGo(Vec3.ZERO); return false }
        val wide = 1.5 + 0.4 * gone
        swell.take(striker, AABB.ofSize(heart, wide, 2.2, wide)) { Curtain.meets(level, from, it.add(0.0, 0.8, 0.0), striker.uuid) == null }
        swell.carry(striker, way.scale(TyrantShape.Blow.STEP), heart.add(0.0, -0.9, 0.0))
        gone += TyrantShape.Blow.STEP
        if (gone < TyrantShape.Blow.REACH) return true
        swell.letGo(way.scale(FLING).add(0.0, 0.3, 0.0))
        return false
    }

    companion object {
        val HARM: ResourceKey<DamageType> = ResourceKey.create(Registries.DAMAGE_TYPE, modId("raging_blow"))
        private const val FLING = 0.8
    }
}
