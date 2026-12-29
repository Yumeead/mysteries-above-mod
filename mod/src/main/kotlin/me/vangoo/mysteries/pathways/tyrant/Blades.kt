package me.vangoo.mysteries.pathways.tyrant

import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.lasting
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.TyrantShape
import me.vangoo.mysteries.net.payload.TyrantShape.Blade
import me.vangoo.mysteries.pathways.common.mayBreak
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentSyncPredicate
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.particles.BlockParticleOption
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.core.registries.Registries
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import net.minecraft.tags.BlockTags
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.damagesource.DamageType
import net.minecraft.world.damagesource.DamageTypes
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.Leashable
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.item.FallingBlockEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.ChainBlock
import net.minecraft.world.level.block.LanternBlock
import net.minecraft.world.level.block.RotatedPillarBlock
import net.minecraft.world.level.block.SugarCaneBlock
import net.minecraft.world.level.block.VegetationBlock
import net.minecraft.world.level.block.VineBlock
import net.minecraft.world.level.block.WebBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.gameevent.GameEvent
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.UUID
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

/**
 * The blades of a Wind-Blessed (Tyrant, Seq. 6). They wait wound round the forearms; a swing in the air lets one go where one
 * looked, lying as the arm went; a blow that lands spends one on whoever it met, and armour does not stop it. What a blade
 * passes over it cuts: grass, leaves, webs, a leash, the chain of a lantern.
 */
object Blades {

    val HARM: ResourceKey<DamageType> = ResourceKey.create(Registries.DAMAGE_TYPE, modId("wind_blade"))

    /** How many are on the forearms. Synced to everybody: the dust that turns there is for all to see. */
    private val HELD: AttachmentType<Int> by lazy {
        AttachmentRegistry.create(modId("wind_blades")) { it.syncWith(ByteBufCodecs.VAR_INT, AttachmentSyncPredicate.all()) }
    }

    class Held(var left: Int, val harm: Float) {
        internal var swung = 0L
        internal var hand = 1
    }

    private val held = HashMap<UUID, Held>()

    fun install() {
        HELD
        ServerLivingEntityEvents.AFTER_DAMAGE.register { victim, source, _, taken, blocked -> if (!blocked && taken > 0f && source.`is`(DamageTypes.PLAYER_ATTACK)) blow(victim, source.directEntity) }
        // A killing blow leaves nobody to cut, but the blade is spent on it no less than on any other.
        ServerLivingEntityEvents.AFTER_DEATH.register { victim, source -> if (source.`is`(DamageTypes.PLAYER_ATTACK)) blow(victim, source.directEntity) }
    }

    fun reset() = held.clear()

    fun of(body: Entity): Int = body.getAttached(HELD) ?: 0

    fun wind(player: ServerPlayer, count: Int, harm: Float): Held = Held(count, harm).also { held[player.uuid] = it; show(player, it.left) }

    /** They are over: spent, or let go. */
    fun unwind(owner: UUID, what: Held, player: ServerPlayer?) {
        if (held[owner] !== what) return
        held.remove(owner)
        player?.let { show(it, 0) }
    }

    private fun show(player: ServerPlayer, left: Int) { if (left > 0) player.setAttached(HELD, left) else player.removeAttached(HELD) }

    /** One of them, if [player]'s arm has come round again since the last; it lies the other way each time, as blows do. */
    private fun spend(player: ServerPlayer, rest: Int): Held? {
        val now = player.level().server.tickCount.toLong()
        val mine = held[player.uuid]?.takeIf { it.left > 0 && now - it.swung >= rest } ?: return null
        mine.swung = now
        mine.left--
        mine.hand = -mine.hand
        show(player, mine.left)
        return mine
    }

    /** [player] strikes at the air. */
    fun swing(player: ServerPlayer) {
        if (player.isSpectator || Restraints.isRestrained(player)) return
        val mine = spend(player, REST) ?: return
        val way = player.lookAngle
        val across = lie(way, mine.hand * TILT)
        val from = player.eyePosition.add(way.scale(0.7)).add(0.0, -0.25, 0.0)
        val solid = reach(player, from, way)
        val water = Curtain.meets(player.level(), from, from.add(way.scale(solid)), player.uuid)
        val reach = water?.at?.distanceTo(from) ?: solid
        ModChannels.WORLD_EFFECT.sendTo(PlayerLookup.tracking(player) + player, Blade(player.id, from, way, across, reach.toFloat()))
        sound(player.level(), from, ModSounds.WIND_BLADE)
        fly(player, from, way, across, reach, mine.harm, water)
    }

    /** Its edge: level, and then turned about [way] by [tilt]. */
    private fun lie(way: Vec3, tilt: Double): Vec3 {
        val side = way.cross(Vec3(0.0, 1.0, 0.0)).let { if (it.lengthSqr() < 1e-4) Vec3(1.0, 0.0, 0.0) else it.normalize() }
        return side.scale(cos(tilt)).add(side.cross(way).scale(sin(tilt)))
    }

    private fun blow(victim: LivingEntity, by: Entity?) {
        val player = by as? ServerPlayer ?: return
        // A sweep that meets three has only the one blade in it.
        val mine = spend(player, 1) ?: return
        val level = player.level()
        val way = victim.boundingBox.center.subtract(player.eyePosition).normalize()
        val across = lie(way, mine.hand * TILT)
        val from = victim.boundingBox.center.subtract(way.scale(0.9))
        ModChannels.WORLD_EFFECT.sendTo(PlayerLookup.tracking(player) + player, Blade(player.id, from, way, across, THROUGH))
        sound(level, victim.position(), ModSounds.WIND_BLADE_CUTS)
        if (victim.isAlive) cut(player, victim, mine.harm)
    }

    private fun cut(player: ServerPlayer, body: LivingEntity, harm: Float) {
        // It comes with the blow itself, and is not lost in the moment of safety that one gives.
        body.invulnerableTime = 0
        body.hurtServer(player.level(), DamageSource(player.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(HARM), player), harm)
    }

    // ── On its way ───────────────────────────────────────────────────────────

    /** As far as there is nothing in its way that it does not cut: said beforehand, so that every client flies it alike. */
    private fun reach(player: ServerPlayer, from: Vec3, way: Vec3): Double {
        val level = player.level()
        var gone = 0.0
        while (gone < Blade.REACH) {
            val at = from.add(way.scale(gone))
            val pos = BlockPos.containing(at)
            val state = level.getBlockState(pos)
            if (!state.isAir && !(gives(state) && player.mayBreak(pos, state)) && state.getCollisionShape(level, pos).toAabbs().any { it.move(pos).contains(at) }) break
            gone += STEP
        }
        return gone.coerceAtLeast(STEP)
    }

    private fun gives(state: BlockState): Boolean =
        state.`is`(BlockTags.LEAVES) || state.block.let { it is VegetationBlock || it is WebBlock || it is VineBlock || it is SugarCaneBlock || it is ChainBlock && state.getValue(RotatedPillarBlock.AXIS) == Direction.Axis.Y } || hangs(state)

    private fun hangs(state: BlockState): Boolean = state.block is LanternBlock && state.getValue(LanternBlock.HANGING)

    private fun fly(player: ServerPlayer, from: Vec3, way: Vec3, across: Vec3, reach: Double, harm: Float, water: Curtain.Met?) {
        val level = player.level()
        val met = HashSet<UUID>()
        // A leash of one's own hand is not cut by it.
        val led = level.getEntitiesOfClass(Entity::class.java, AABB(from, from.add(way.scale(reach))).inflate(LEASH)) { it is Leashable && it.leashHolder != null && it.leashHolder !== player }
        var gone = 0.0
        lasting(AbilityServices.scheduling, ceil(reach / Blade.SPEED).toInt() + 1, 1) {
            val owner = AbilityServices.playerOf(player.uuid)
            val until = (gone + Blade.SPEED).coerceAtMost(reach)
            while (gone <= until && owner != null && owner.level() === level) {
                val at = from.add(way.scale(gone))
                val (left, right) = at.subtract(across.scale(Blade.HALF)) to at.add(across.scale(Blade.HALF))
                for (body in level.getEntitiesOfClass(LivingEntity::class.java, AABB(left, right).inflate(0.4)) { it !== owner && it.isAlive && !it.isSpectator && it.uuid !in met }) {
                    val box = body.boundingBox.inflate(0.15)
                    if (!box.contains(at) && box.clip(left, right).isEmpty) continue
                    // Whoever it has gone through already has taken some of it upon themselves.
                    cut(owner, body, harm * (1 - 0.25f * met.size).coerceAtLeast(0.25f))
                    met += body.uuid
                    sound(level, at, ModSounds.WIND_BLADE_CUTS)
                }
                for (body in led) if (body is Leashable) body.leashHolder?.let { holder ->
                    val (a, b) = body.boundingBox.center to holder.getRopeHoldPosition(1f)
                    if ((0..ROPE).any { k -> val p = a.lerp(b, k / ROPE.toDouble()); val off = p.subtract(at).dot(across).coerceIn(-Blade.HALF, Blade.HALF); at.add(across.scale(off)).distanceToSqr(p) < 0.16 }) body.dropLeash()
                }
                var off = -Blade.HALF
                while (off <= Blade.HALF) {
                    mow(level, owner, BlockPos.containing(at.add(across.scale(off))))
                    off += 0.3
                }
                gone += STEP
            }
            if (gone < reach) return@lasting true
            if (water != null) water.splash(1.5f) else if (reach < Blade.REACH) strike(level, from.add(way.scale(reach + 0.1)), way)
            false
        }
    }

    private fun mow(level: ServerLevel, player: ServerPlayer, pos: BlockPos) {
        val state = level.getBlockState(pos)
        if (state.isAir || !gives(state) || !player.mayBreak(pos, state)) return
        if (hangs(state)) return drop(level, pos, state)
        if (state.block is VegetationBlock) return fell(level, player, pos, state)
        level.destroyBlock(pos, true, player)
        // What hung upon the chain has nothing to hang upon now.
        if (state.block !is ChainBlock) return
        var under = pos.below()
        while (level.getBlockState(under).block is ChainBlock) { level.destroyBlock(under, true, player); under = under.below() }
        level.getBlockState(under).let { if (hangs(it)) drop(level, under, it) }
    }

    /** Grass is laid without the burst and the noise of a block broken: a whole meadow of them would hide the blade itself. */
    private fun fell(level: ServerLevel, player: ServerPlayer, pos: BlockPos, state: BlockState) {
        Block.dropResources(state, level, pos, null, player, ItemStack.EMPTY)
        level.setBlockAndUpdate(pos, level.getFluidState(pos).createLegacyBlock())
        level.gameEvent(player, GameEvent.BLOCK_DESTROY, pos)
        level.sendParticles(BlockParticleOption(ParticleTypes.BLOCK, state), pos.x + 0.5, pos.y + 0.2, pos.z + 0.5, 1, 0.2, 0.05, 0.2, 0.0)
    }

    /** The novel's chandelier: it comes down upon whoever is under it. */
    private fun drop(level: ServerLevel, pos: BlockPos, state: BlockState) {
        FallingBlockEntity.fall(level, pos, state.setValue(LanternBlock.HANGING, false)).setHurtsEntities(2f, 12)
        sound(level, Vec3.atCenterOf(pos), ModSounds.WIND_BLADE_CUTS)
    }

    private fun strike(level: ServerLevel, at: Vec3, way: Vec3) {
        val state = level.getBlockState(BlockPos.containing(at))
        val near = at.subtract(way.scale(0.2))
        if (!state.isAir) level.sendParticles(BlockParticleOption(ParticleTypes.BLOCK, state), near.x, near.y, near.z, 14, 0.25, 0.25, 0.25, 0.1)
        sound(level, near, ModSounds.WIND_BLADE_STRIKES)
    }

    private fun sound(level: ServerLevel, at: Vec3, sound: SoundEvent) = level.playSound(null, at.x, at.y, at.z, sound, SoundSource.PLAYERS, 0.9f, 0.92f + level.random.nextFloat() * 0.16f)

    /** Ticks before the arm lets another go. */
    private const val REST = 4
    private const val TILT = 0.62
    private const val STEP = 0.35
    private const val THROUGH = 1.9f
    private const val LEASH = 10.0
    private const val ROPE = 24
}
