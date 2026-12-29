package me.vangoo.mysteries.pathways.tyrant

import com.mojang.serialization.Codec
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.creature.Owners
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.later
import me.vangoo.mysteries.event.MobTargeting
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.TyrantShape
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundSource
import net.minecraft.tags.EntityTypeTags
import net.minecraft.tags.FluidTags
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.PathfinderMob
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal
import net.minecraft.world.entity.monster.Enemy
import net.minecraft.world.entity.monster.zombie.Drowned
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.UUID

/**
 * Whoever answers the call of the sea (Tyrant, Seq. 5): the living of it that are near already, and those who come up out of the
 * depth for as long as they are sung to, and a while after. They fight whom the singer fights, and go back where they came from.
 */
object SeaKin : Owners.Holder {

    /** [came]: out of the depth, and will go back into it. */
    private class Kin(val body: Mob, val singer: UUID, val came: Boolean, var until: Long)

    private val kin = HashMap<UUID, Kin>()

    /** On those who came: a world that was closed over them is not left with them. */
    private val CAME: AttachmentType<Boolean> by lazy { AttachmentRegistry.create(modId("came_from_the_sea")) { it.persistent(Codec.BOOL) } }

    fun install() {
        CAME
        Owners.join(this)
        ServerEntityEvents.ENTITY_LOAD.register { entity, _ -> if (entity.hasAttached(CAME) && entity.uuid !in kin) later(AbilityServices.scheduling, 1) { entity.discard() } }
    }

    fun reset() = kin.clear()

    override fun ownerOf(body: Entity): UUID? = kin[body.uuid]?.singer

    override fun isFoe(body: LivingEntity, owner: UUID, other: LivingEntity): Boolean = other.uuid != owner && !follows(other, owner)

    fun follows(body: Entity, singer: UUID): Boolean = kin[body.uuid]?.singer == singer

    fun onTargeting(event: MobTargeting) {
        val mine = kin[event.mob.uuid] ?: return
        if (!isFoe(event.mob, mine.singer, event.target)) event.deny()
    }

    /** The open face of the water within [REACH] of [singer]; empty: there is no sea here to call. */
    fun shores(singer: ServerPlayer): List<BlockPos> {
        val (level, here) = singer.level() to singer.blockPosition()
        return BlockPos.betweenClosedStream(here.offset(-REACH, -6, -REACH), here.offset(REACH, 3, REACH))
            .filter { level.getFluidState(it).`is`(FluidTags.WATER) && level.getBlockState(it.above()).isAir }.map { it.immutable() }.toList()
    }

    /** Whoever of the sea is near already takes the side of [singer]. */
    fun rally(singer: ServerPlayer) {
        for (body in singer.level().getEntitiesOfClass(Mob::class.java, AABB.ofSize(singer.position(), HEARD, HEARD, HEARD), ::ofSea)) if (body.uuid !in kin && Owners.ownerOf(body) == null) join(body, singer, came = false)
        prolong(singer.uuid)
    }

    /** The [wave]-th wave of the call has gone down into the water at one of the [shores]: a shadow comes up, and then who casts it. */
    fun summon(singer: ServerPlayer, wave: Int, shores: List<BlockPos>) {
        prolong(singer.uuid)
        if (kin.values.count { it.singer == singer.uuid && it.came } >= MOST) return
        val level = singer.level()
        val random = singer.random
        // Where it is deep first, and not right under the feet.
        val spots = shores.filter { it.distSqr(singer.blockPosition()) > 9 }.ifEmpty { shores }
        val deep = spots.filter { level.getFluidState(it.below()).`is`(FluidTags.WATER) }
        val (kind, many) = COMES[(wave - 1).coerceIn(0, COMES.lastIndex)].let { if (deep.isEmpty() && it.first in DEEP) SHALLOW else it }
        repeat(many) {
            val spot = deep.ifEmpty { spots }.let { all -> all[random.nextInt(all.size)] }
            val at = Vec3.atCenterOf(spot).add(0.0, 0.4, 0.0)
            ModChannels.WORLD_EFFECT.sendTo(PlayerLookup.around(level, at, 64.0), TyrantShape.Rise(at, kind.width.coerceAtLeast(0.5f) * 1.6f))
            later(AbilityServices.scheduling, TyrantShape.Rise.TICKS + it * 5) { AbilityServices.playerOf(singer.uuid)?.takeIf { now -> now.level() === level }?.let { now -> rise(level, now, kind, spot) } }
        }
    }

    private fun rise(level: ServerLevel, singer: ServerPlayer, kind: EntityType<out Mob>, spot: BlockPos) {
        val body = kind.create(level, EntitySpawnReason.MOB_SUMMONED) ?: return
        val deep = level.getFluidState(spot.below()).`is`(FluidTags.WATER)
        body.snapTo(spot.x + 0.5, spot.y + if (deep) -0.6 else 0.0, spot.z + 0.5, singer.yRot, 0f)
        body.setAttached(CAME, true)
        join(body, singer, came = true)
        level.addFreshEntity(body)
        // Those who can walk leap out to the shore where the singer stands.
        val shore = singer.position().subtract(body.position()).multiply(1.0, 0.0, 1.0)
        body.deltaMovement = (if (body is Drowned) shore.scale((LEAP / shore.length().coerceAtLeast(1.0)).coerceAtMost(0.09)) else Vec3.ZERO).add(0.0, if (body is Drowned) 0.62 else 0.42, 0.0)
        splash(level, body)
    }

    private fun join(body: Mob, singer: ServerPlayer, came: Boolean) {
        kin[body.uuid] = Kin(body, singer.uuid, came, now() + STAYS)
        body.target = null
        if (!came) return
        // Whom they go for is for the singer to say.
        body.targetSelector.removeAllGoals { true }
        // By day a drowned one goes for nobody who stands on dry land, and burns there. This one was asked to.
        if (body is Drowned) {
            body.setSearchingForLand(true)
            body.goalSelector.removeAllGoals { true }
            body.goalSelector.addGoal(1, MeleeAttackGoal(body as PathfinderMob, 1.15, true))
        }
    }

    private fun prolong(singer: UUID) = kin.values.forEach { if (it.singer == singer) it.until = now() + STAYS }

    fun tick() {
        if (kin.isEmpty() || now() % BEAT != 0L) return
        kin.values.removeIf { one ->
            val body = one.body
            if (body.isRemoved || !body.isAlive) return@removeIf true
            val singer = AbilityServices.playerOf(one.singer)
            if (now() >= one.until || singer == null || singer.level() !== body.level()) {
                body.target = null
                if (one.came) {
                    splash(body.level() as ServerLevel, body)
                    body.discard()
                }
                return@removeIf true
            }
            if (body is Drowned) Soaked.soak(body, 2 * BEAT)
            val foe = foe(singer, body)
            if (body.target !== foe) body.target = foe
            if (foe == null && body is Drowned && body.distanceToSqr(singer) > 36) body.navigation.moveTo(singer, 1.0)
            false
        }
    }

    /** Whom the singer strikes, then who strikes the singer, then what is no friend to anybody. */
    private fun foe(singer: ServerPlayer, body: Mob): LivingEntity? {
        fun good(it: LivingEntity?) = it?.takeIf { it.isAlive && it.level() === body.level() && it.distanceToSqr(body) < SIGHT * SIGHT && isFoe(body, singer.uuid, it) && !(it is ServerPlayer && (it.isCreative || it.isSpectator)) }
        return good(singer.lastHurtMob) ?: good(singer.lastHurtByMob)
            ?: body.level().getEntitiesOfClass(Mob::class.java, body.boundingBox.inflate(SIGHT)) { it is Enemy && good(it) != null }.minByOrNull { it.distanceToSqr(body) }
    }

    private fun splash(level: ServerLevel, body: Mob) {
        level.sendParticles(ParticleTypes.SPLASH, body.x, body.y + 0.6, body.z, 26, body.bbWidth * 0.5, 0.2, body.bbWidth * 0.5, 0.1)
        level.playSound(null, body.x, body.y, body.z, ModSounds.SEA_ANSWERS, SoundSource.PLAYERS, 0.8f, 1.2f - body.bbWidth * 0.3f)
    }

    /** Water-dwellers, and the few of its kin that the game's own list leaves out. */
    private fun ofSea(body: Mob): Boolean = body.isAlive && (body.type.builtInRegistryHolder().`is`(EntityTypeTags.AQUATIC) || body.type === EntityTypes.DROWNED || body.type === EntityTypes.TURTLE)

    private fun now(): Long = AbilityServices.scheduling.tick

    private const val REACH = 14
    private const val LEAP = 0.7
    private const val HEARD = 48.0
    private const val SIGHT = 18.0
    private const val BEAT = 10
    private const val MOST = 9

    /** Ticks they stay when nobody sings to them any more. */
    const val STAYS = 400

    /** Who comes with which wave: small ones first, and then those who can fight. */
    private val COMES: List<Pair<EntityType<out Mob>, Int>> = listOf(
        EntityTypes.COD to 3, EntityTypes.DROWNED to 1, EntityTypes.DOLPHIN to 1, EntityTypes.DROWNED to 1, EntityTypes.GUARDIAN to 1, EntityTypes.DROWNED to 1, EntityTypes.DOLPHIN to 1, EntityTypes.GUARDIAN to 1,
    )
    private val DEEP = setOf(EntityTypes.DOLPHIN, EntityTypes.GUARDIAN)
    private val SHALLOW: Pair<EntityType<out Mob>, Int> = EntityTypes.DROWNED to 1
}
