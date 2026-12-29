package me.vangoo.mysteries.pathways.tyrant

import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.lasting
import me.vangoo.mysteries.effect.later
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.TyrantShape
import me.vangoo.mysteries.net.payload.TyrantShape.Bolt
import me.vangoo.mysteries.net.payload.TyrantShape.Shaft
import me.vangoo.mysteries.pathways.sun.abilities.isProfane
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundSource
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.damagesource.DamageType
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ai.village.poi.PoiManager
import net.minecraft.world.entity.ai.village.poi.PoiTypes
import net.minecraft.world.entity.animal.golem.AbstractGolem
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.level.block.LightningRodBlock
import net.minecraft.world.level.gameevent.GameEvent
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3

/**
 * The lightning of an Ocean Songster (Tyrant, Seq. 5): silver-white, it numbs, and it cleanses. Nobody dodges it once it falls; one
 * can only be elsewhere beforehand, or stand near a lightning rod. It does not tell friend from foe, and goes from the one it
 * struck to everybody wet or clad in metal near by.
 */
object Thunder {

    val HARM: ResourceKey<DamageType> = ResourceKey.create(Registries.DAMAGE_TYPE, modId("thunder"))

    private var ids = 0

    /**
     * Calls it down upon [mark], or upon the place [at] if there is nobody; [age]: how much of the calling is over already. It
     * follows whoever walks or runs; who leaps away at once while the thread rises from their head has left it behind.
     */
    fun call(caster: ServerPlayer, mark: LivingEntity?, at: Vec3, harm: Float, age: Int = 0) {
        val level = caster.level()
        val told = Bolt(++ids, caster.id, mark?.id ?: Bolt.NOBODY, at, age, level.random.nextInt())
        ModChannels.WORLD_EFFECT.sendTo(PlayerLookup.around(level, at, SEEN), told)
        level.playSound(null, at.x, at.y + 3, at.z, ModSounds.THUNDER_GATHERS, SoundSource.PLAYERS, 1.4f, 1f)
        var last = at
        var left = false
        lasting(AbilityServices.scheduling, Bolt.STRIKES - age, 1) { gone ->
            val now = age + gone
            if (mark != null && !left) {
                val there = !mark.isRemoved && mark.isAlive && mark.level() === level && (now <= Bolt.THREAD || mark.position().distanceTo(last) < LEAP)
                if (there) last = mark.position() else left = true
            }
            if (now >= Bolt.STRIKES) fall(AbilityServices.playerOf(caster.uuid) ?: caster, level, last, mark?.takeUnless { left }, harm, told.id)
            true
        }
    }

    private fun fall(caster: ServerPlayer, level: ServerLevel, at: Vec3, mark: LivingEntity?, harm: Float, id: Int) {
        val rod = level.poiManager.findClosest({ it.`is`(PoiTypes.LIGHTNING_ROD) }, BlockPos.containing(at), ROD, PoiManager.Occupancy.ANY).orElse(null)
        val state = rod?.let(level::getBlockState)
        val block = state?.block
        if (rod != null && block is LightningRodBlock) {
            block.onLightningStrike(state, level, rod)
            val top = Vec3.atBottomCenterOf(rod.above())
            tell(level, top, TyrantShape.Discharge(id, top, 2f, emptyList()))
            return resound(level, caster, top)
        }
        val struck = if (mark != null) listOf(mark) else near(level, at, NEAR, caster)
        discharge(caster, level, at, struck, harm, id)
        resound(level, caster, at)
    }

    /**
     * Lets lightning into the world at [at], through all of the [first] and then from body to body: whoever is wet or in metal
     * takes it on, over [REACH] blocks, and over water further. It is a third weaker with every leap.
     */
    fun discharge(caster: ServerPlayer, level: ServerLevel, at: Vec3, first: List<LivingEntity>, harm: Float, id: Int = 0, stun: Int = STUN) {
        val met = first.toMutableSet()
        val links = ArrayList<Int>()
        var wave = first.map { Bolt.NOBODY to it }
        var much = harm
        val water = !level.getFluidState(BlockPos.containing(at)).isEmpty || first.any { it.isInWater }
        val reach = if (water) OVER_WATER else REACH
        while (wave.isNotEmpty()) {
            for ((from, body) in wave) {
                links += from
                links += body.id
                strike(caster, level, body, much, stun)
            }
            val next = ArrayList<Pair<Int, LivingEntity>>()
            for ((_, body) in wave) for (other in near(level, body.boundingBox.center, reach, caster).filter(::conducts)) if (met.size < MOST && Curtain.meets(level, body.boundingBox.center, other.boundingBox.center, caster.uuid) == null && met.add(other)) next += body.id to other
            wave = next
            much *= WEAKER
        }
        tell(level, at, TyrantShape.Discharge(id, at, reach.toFloat(), links))
        level.gameEvent(caster, GameEvent.LIGHTNING_STRIKE, at)
    }

    /** The bodies whose middle is no further from [at] than [reach], nearest first. */
    private fun near(level: ServerLevel, at: Vec3, reach: Double, caster: ServerPlayer): List<LivingEntity> =
        level.getEntitiesOfClass(LivingEntity::class.java, AABB.ofSize(at, reach * 2, reach * 2, reach * 2)) { it !== caster && it.isAlive && !it.isSpectator }
            .map { it to it.boundingBox.center.distanceTo(at) }.filter { it.second <= reach }.sortedBy { it.second }.map { it.first }

    /** Wet, or with metal on it. */
    fun conducts(body: LivingEntity): Boolean = Soaked.isWet(body) || body is AbstractGolem || ARMOUR.any { metal(BuiltInRegistries.ITEM.getKey(body.getItemBySlot(it).item).path) }

    private fun metal(item: String) = METALS.any(item::startsWith)

    private fun strike(caster: ServerPlayer, level: ServerLevel, body: LivingEntity, harm: Float, stun: Int) {
        val much = harm * (if (Soaked.isWet(body)) Soaked.CONDUCTS else 1.0) * (if (body.isProfane(AbilityServices.beyonders)) CLEANSES else 1.0)
        // A blow a moment ago is no shelter from it.
        body.invulnerableTime = 0
        val taken = body.hurtServer(level, DamageSource(level.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(HARM), caster), much.toFloat())
        if (!taken || !body.isAlive) return
        Restraints.hold(body, stun)
        // What lightning does to a creeper, a pig or a villager is the game's own business.
        if (body !is Player && stun >= STUN) EntityTypes.LIGHTNING_BOLT.create(level, EntitySpawnReason.TRIGGERED)?.let {
            it.cause = caster
            body.thunderHit(level, it)
            body.clearFire()
        }
    }

    /** Lightning that harms nobody: it goes into the ground at [at], and brings [words] to the one who is [called]. */
    fun herald(called: ServerPlayer, at: Vec3, words: TyrantShape.Herald) {
        val level = called.level()
        val told = Bolt(++ids, Bolt.NOBODY, Bolt.NOBODY, at, Bolt.THREAD - 2, level.random.nextInt())
        tell(level, at, told)
        later(AbilityServices.scheduling, Bolt.STRIKES - told.age) {
            tell(level, at, TyrantShape.Discharge(told.id, at, 2.5f, emptyList()))
            resound(level, called, at)
            ModChannels.WORLD_EFFECT.sendTo(listOf(called), words)
        }
    }

    /** An arrow of [caster] with lightning in it: the sky falls upon it in its flight, and what was an arrow is a line through everybody. */
    fun shaft(caster: ServerPlayer, arrow: Projectile, harm: Float) {
        val level = caster.level()
        val from = arrow.position()
        val way = arrow.deltaMovement.normalize()
        val far = from.add(way.scale(Shaft.REACH))
        val solid = level.clip(net.minecraft.world.level.ClipContext(from, far, net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE, arrow)).location
        val water = Curtain.meets(level, from, solid, caster.uuid)
        val to = water?.at ?: solid
        val told = Shaft(++ids, caster.id, from, to, level.random.nextInt())
        ModChannels.WORLD_EFFECT.sendTo(PlayerLookup.around(level, from.lerp(to, 0.5), SEEN), told)
        later(AbilityServices.scheduling, Shaft.FALLS) {
            arrow.discard()
            water?.splash(2.5f)
            val struck = level.getEntitiesOfClass(LivingEntity::class.java, AABB(from, to).inflate(1.0)) {
                it !== caster && it.isAlive && !it.isSpectator && (it.boundingBox.inflate(BREADTH).let { box -> box.contains(from) || box.clip(from, to).isPresent })
            }
            discharge(caster, level, to, struck, harm, told.id)
            resound(level, caster, from.lerp(to, 0.5))
        }
    }

    /** The crack of it, at once for whoever is near; the further, the later, and the lower. */
    private fun resound(level: ServerLevel, caster: ServerPlayer, at: Vec3) {
        for (player in level.players()) {
            val far = player.position().distanceTo(at)
            if (far > HEARD) continue
            val sound = if (far < CRACK) ModSounds.THUNDER_STRIKES else ModSounds.THUNDER_ROLLS
            // From its own side, and near enough to be heard, however far that is.
            val from = player.eyePosition.add(at.subtract(player.eyePosition).normalize().scale(minOf(far, 12.0)))
            later(AbilityServices.scheduling, (far / SOUND).toInt()) { if (!player.isRemoved) privateSound(player, from, sound, (1.6 - far / HEARD).toFloat(), 0.92f + 0.16f * caster.random.nextFloat()) }
        }
    }

    private fun tell(level: ServerLevel, at: Vec3, shape: TyrantShape) = ModChannels.WORLD_EFFECT.sendTo(PlayerLookup.around(level, at, SEEN), shape)

    fun reset() { ids = 0 }

    const val REACH = 5.0
    const val OVER_WATER = 8.0
    const val STUN = 20
    private const val ROD = 8
    private const val NEAR = 1.8
    private const val MOST = 16
    private const val WEAKER = 0.67f

    /** How much harder it strikes the dead and the unclean. */
    private const val CLEANSES = 2.0

    /** A body that is so many blocks off a tick later did not run there. */
    private const val LEAP = 3.0
    private const val BREADTH = 0.5
    private const val SEEN = 128.0
    private const val HEARD = 160.0
    private const val CRACK = 24.0

    /** Blocks a tick: far slower than in truth, or nobody would notice that it lags. */
    private const val SOUND = 4.0
    private val METALS = listOf("iron_", "golden_", "chainmail_", "copper_", "netherite_")
    private val ARMOUR = listOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)
}
