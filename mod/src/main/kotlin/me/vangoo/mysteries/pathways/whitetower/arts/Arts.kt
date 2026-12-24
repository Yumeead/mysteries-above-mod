package me.vangoo.mysteries.pathways.whitetower.arts

import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.ArtPayload
import me.vangoo.mysteries.net.payload.WorkshopPayload
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.LecternBlock
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.UUID

/**
 * The server half of the first slice of the Mystic Arts (White Tower plan, phase 0): a lectern opens the workshop, what
 * comes off its skeleton is remembered, and the same power cast anywhere else throws it. Nothing is kept past a restart and
 * nobody but the Master sees the workshop yet; both belong to phase 5.
 */
object Arts {

    private val open = HashMap<UUID, BlockPos>()
    private val known = HashMap<UUID, Spell>()

    fun install() {
        ModChannels.SPELL.receiveOnServer { payload, context ->
            // Only what was put together at a workshop this server opened, and only a spell there is.
            val player = context.player()
            if (open.remove(player.uuid) != null) Spell.of(payload.spell)?.let { known[player.uuid] = it }
        }
    }

    fun reset() {
        open.clear()
        known.clear()
    }

    /** `null`: there is neither a lectern before the caster nor a spell in their head. */
    fun cast(context: CastContext): AbilityOutcome? {
        val caster = context.caster
        val before = open[caster.uuid]
        if (before != null && Vec3.atCenterOf(before).closerThan(caster.position(), NEAR)) {
            ModChannels.WORKSHOP.sendTo(caster, WorkshopPayload(before, false))
            return AbilityOutcome.Awaiting()
        }
        open.remove(caster.uuid)
        val seen = caster.pick(NEAR, 1f, false) as? BlockHitResult
        val state = seen?.let { context.level.getBlockState(it.blockPos) }
        if (state != null && state.block is LecternBlock) {
            if (!state.getValue(LecternBlock.HAS_BOOK)) return AbilityOutcome.failed("На кафедрі немає книги")
            open[caster.uuid] = seen.blockPos.immutable()
            ModChannels.WORKSHOP.sendTo(caster, WorkshopPayload(seen.blockPos, true))
            return AbilityOutcome.Awaiting()
        }
        val spell = known[caster.uuid] ?: return null
        tell(caster, spell, ArtPayload.ASSEMBLE, caster.position(), caster.lookAngle)
        val id = caster.uuid
        val server = context.level.server
        val health = caster.health
        context.scheduling.after(Motion.ASSEMBLY) {
            val now = server.playerList.getPlayer(id)?.takeIf { it.isAlive } ?: return@after
            if (now.health < health) return@after tell(now, spell, ArtPayload.BREAK, now.position(), now.lookAngle)
            when (spell.form) {
                Form.BALL -> ball(context, now, spell)
                Form.RAY -> ray(context, now, spell)
            }
        }
        return AbilityOutcome.Awaiting()
    }

    private fun ball(context: CastContext, caster: ServerPlayer, spell: Spell) {
        val level = caster.level()
        val way = caster.lookAngle
        val from = caster.eyePosition.add(way.scale(0.7))
        tell(caster, spell, ArtPayload.LOOSE, from, way)
        level.playSound(null, from.x, from.y, from.z, if (spell.core == Core.FIRE) SoundEvents.FIRECHARGE_USE else SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.8f, 0.8f)
        fun step(age: Int) {
            val a = Motion.ball(from, way, age.toDouble())
            val b = Motion.ball(from, way, age + 1.0)
            val wall = level.clip(ClipContext(a, b, ClipContext.Block.COLLIDER, if (spell.core == Core.FROST) ClipContext.Fluid.ANY else ClipContext.Fluid.NONE, caster))
            val body = level.getEntitiesOfClass(LivingEntity::class.java, AABB(a, b).inflate(0.4)) { it !== caster && it.isAlive }.minByOrNull { it.distanceToSqr(a) }
            val end = body?.position()?.add(0.0, 0.1, 0.0) ?: wall.location.takeIf { wall.type != HitResult.Type.MISS }
            when {
                end != null -> {
                    val met = level.getEntitiesOfClass(LivingEntity::class.java, AABB.ofSize(end, Motion.BURST * 2, 3.0, Motion.BURST * 2)) { it !== caster && it.isAlive && it.distanceToSqr(end) < Motion.BURST * Motion.BURST }
                    tell(caster, spell, ArtPayload.MEET, end, way, met)
                    level.playSound(null, end.x, end.y, end.z, if (spell.core == Core.FIRE) SoundEvents.DRAGON_FIREBALL_EXPLODE else SoundEvents.GLASS_BREAK, SoundSource.PLAYERS, 0.8f, if (spell.core == Core.FIRE) 1.2f else 0.6f)
                    for (one in met) touch(level, caster, one, spell.core, 6f)
                    if (spell.core == Core.FROST) freeze(level, end, 2)
                }
                age < Motion.BALL_TICKS -> context.scheduling.after(1) { step(age + 1) }
            }
        }
        step(0)
    }

    private fun ray(context: CastContext, caster: ServerPlayer, spell: Spell) {
        tell(caster, spell, ArtPayload.LOOSE, caster.eyePosition, caster.lookAngle)
        val id = caster.uuid
        val server = caster.level().server
        val met = HashSet<Int>()
        fun step(age: Int) {
            val now = server.playerList.getPlayer(id)?.takeIf { it.isAlive } ?: return
            val level = now.level()
            val eye = now.eyePosition
            val far = eye.add(now.lookAngle.scale(Motion.RAY_REACH))
            val wall = level.clip(ClipContext(eye, far, ClipContext.Block.COLLIDER, if (spell.core == Core.FROST) ClipContext.Fluid.ANY else ClipContext.Fluid.NONE, now)).location
            if (age % 5 == 0) {
                level.playSound(null, now.x, now.eyeY, now.z, if (spell.core == Core.FIRE) SoundEvents.BLAZE_SHOOT else SoundEvents.POWDER_SNOW_STEP, SoundSource.PLAYERS, 0.35f, 1.3f)
                for (one in level.getEntitiesOfClass(LivingEntity::class.java, AABB(eye, wall).inflate(0.5)) { it !== now && it.isAlive && it.boundingBox.inflate(0.25).clip(eye, wall).isPresent }) {
                    touch(level, now, one, spell.core, 1.5f)
                    if (met.add(one.id)) tell(now, spell, ArtPayload.MEET, one.position(), now.lookAngle, listOf(one))
                }
                if (spell.core == Core.FROST) freeze(level, wall, 1)
            }
            if (age < Motion.RAY_TICKS) context.scheduling.after(1) { step(age + 1) }
        }
        step(0)
    }

    private fun touch(level: ServerLevel, caster: ServerPlayer, body: LivingEntity, core: Core, harm: Float) {
        when (core) {
            Core.FIRE -> {
                body.hurtServer(level, level.damageSources().indirectMagic(caster, caster), harm)
                body.igniteForSeconds(4f)
            }
            Core.FROST -> {
                body.hurtServer(level, level.damageSources().indirectMagic(caster, caster), harm * 0.7f)
                body.clearFire()
                body.addEffect(MobEffectInstance(MobEffects.SLOWNESS, 80, 3, false, false))
            }
        }
    }

    /** Water under the cold skins over with the ice of Frost Walker, which melts by itself. */
    private fun freeze(level: ServerLevel, at: Vec3, reach: Int) {
        val middle = BlockPos.containing(at.x, at.y - 0.2, at.z)
        for (pos in BlockPos.betweenClosed(middle.offset(-reach, -1, -reach), middle.offset(reach, 0, reach))) {
            if (level.getFluidState(pos).isSource && level.getBlockState(pos).`is`(Blocks.WATER) && level.getBlockState(pos.above()).isAir) {
                level.setBlockAndUpdate(pos, Blocks.FROSTED_ICE.defaultBlockState())
                level.scheduleTick(pos.immutable(), Blocks.FROSTED_ICE, 60 + level.random.nextInt(60))
            }
        }
    }

    private fun tell(caster: ServerPlayer, spell: Spell, stage: Int, at: Vec3, way: Vec3, met: List<LivingEntity> = emptyList()) {
        val near = caster.level().players().filter { it.distanceToSqr(at) < SEEN * SEEN }
        ModChannels.ART.sendTo(near, ArtPayload(caster.id, spell.code, stage, at, way, met.take(32).map { it.id }))
    }

    private const val NEAR = 4.5
    private const val SEEN = 64.0
}
