package me.vangoo.mysteries.pathways.whitetower.arts

import me.vangoo.domain.spells.Essence
import me.vangoo.domain.spells.Limits
import me.vangoo.mysteries.ability.Numbness
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.grantAttribute
import me.vangoo.mysteries.ability.modifierId
import me.vangoo.mysteries.ability.revokeAttribute
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.creature.Creatures
import me.vangoo.mysteries.effect.flare
import me.vangoo.mysteries.event.IncomingDamage
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundEvents
import net.minecraft.tags.BlockTags
import net.minecraft.tags.DamageTypeTags
import net.minecraft.tags.EntityTypeTags
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.ai.attributes.AttributeModifier
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.BoneMealItem
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.BaseFireBlock
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.FarmlandBlock
import net.minecraft.world.level.block.LeavesBlock
import net.minecraft.world.level.block.LightningRodBlock
import net.minecraft.world.level.block.RedStoneWireBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.gamerules.GameRules
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.UUID

/**
 * What each essence does with a touch (Mystic Arts design §4 and §5), however it was brought: to a body, to the ground and the
 * air, to whoever wears it, and in what hangs in the air after it. `harm` is the budget of the one touch.
 */
object Essences {

    private class Frost(val layers: Int, val until: Long)
    private val frozen = HashMap<UUID, Frost>()
    /** When each may be held, silenced or lifted again, and how much each has been given back this second. */
    private val rested = HashMap<UUID, Long>()
    private val healed = HashMap<UUID, Pair<Long, Float>>()
    private val now: Long get() = AbilityServices.scheduler.tick

    fun reset() { frozen.clear(); rested.clear(); healed.clear() }

    // ── A body ──────────────────────────────────────────────────────────────

    /** [from]: the place it bursts from, `null` when it goes along [way]. */
    fun touch(w: Work, e: Essence, who: LivingEntity, harm: Double, from: Vec3?, way: Vec3) {
        val out = from?.let { who.boundingBox.center.subtract(it.add(0.0, 0.3, 0.0)) }?.takeIf { it.lengthSqr() > 0.01 }?.normalize() ?: way
        val undead = who.type.builtInRegistryHolder().`is`(EntityTypeTags.SENSITIVE_TO_SMITE)
        fun hurt(share: Double) = hurt(w, who, harm * share)
        fun lasting(effect: net.minecraft.core.Holder<net.minecraft.world.effect.MobEffect>, ticks: Int, level: Int = 0) { who.addEffect(MobEffectInstance(effect, ticks, level, false, false)) }
        when (e) {
            Essence.FIRE -> { hurt(0.65); who.igniteForSeconds(3f); panic(who, w.owner, 50) }
            Essence.FROST -> { hurt(0.75); freeze(w, who) }
            Essence.WIND -> { hurt(0.45); push(who, out.scale(1.15).add(0.0, 0.32, 0.0)) }
            Essence.LIGHT -> {
                hurt(if (undead) 1.35 else 0.55)
                who.removeEffect(MobEffects.INVISIBILITY)
                blind(who, 50, MobEffects.BLINDNESS)
            }
            Essence.STONE -> { hurt(0.85); weigh(w, who, 80) }
            Essence.LIGHTNING -> {
                hurt(0.95)
                (who as? ServerPlayer)?.let { if (it.isBlocking) it.cooldowns.addCooldown(it.useItem, 60) }
                who.stopUsingItem()
                Numbness.strike(who, Numbness.Limb.HANDS, 14)
                (who as? Mob)?.navigation?.stop()
            }
            Essence.LIFE -> if (undead) hurt(1.2) else heal(who, harm * 0.8)
            Essence.SMOULDER -> { hurt(0.7); who.clearFire(); lasting(MobEffects.WEAKNESS, 100); lasting(MobEffects.SLOWNESS, 60) }
            Essence.THIRST -> { hurt(0.7); if (who is ServerPlayer) who.causeFoodExhaustion(14f); lasting(MobEffects.HUNGER, 120, 1); lasting(MobEffects.MINING_FATIGUE, 80) }
            // Along a line it hooks and draws in; from a place the hanging pull does the work.
            Essence.PULL -> { hurt(0.45); if (from == null) push(who, out.scale(-1.0).add(0.0, 0.3, 0.0)) }
            Essence.DARK -> { hurt(0.6); blind(who, 60, MobEffects.DARKNESS) }
            Essence.LIFT -> {
                hurt(0.45)
                if (mayHold(w, who)) {
                    lasting(MobEffects.LEVITATION, Limits.LIFT_TICKS, 5)
                    w.later(Limits.LIFT_TICKS) { if (who.isAlive && !heavy(who)) who.addEffect(MobEffectInstance(MobEffects.SLOW_FALLING, 60, 0, false, false)) }
                }
            }
            Essence.HUSH -> {
                hurt(0.45)
                if (mayHold(w, who)) {
                    if (who is ServerPlayer) {
                        AbilityServices.cooldowns.lockAll(who.uuid, Limits.HUSH_TICKS / TICKS_PER_SECOND)
                        AbilityServices.statePump.pushNow(who.uuid)
                    } else Numbness.strike(who, Numbness.Limb.HANDS, Limits.HUSH_TICKS)
                    if (!who.isSilent) { who.isSilent = true; w.later(Limits.HUSH_TICKS) { who.isSilent = false } }
                }
            }
            Essence.WITHER -> { val before = who.health; hurt(0.85); w.caster?.let { heal(it, (before - who.health) * 0.5) } }
            Essence.STEAM -> { hurt(0.75); lasting(MobEffects.SLOWNESS, 40) }
            Essence.WHIRL -> { hurt(0.65); who.igniteForSeconds(3f); push(who, out.scale(0.4).add(0.0, 0.35, 0.0)) }
            Essence.EMBER -> { hurt(0.85); who.igniteForSeconds(1.5f) }
            Essence.BLIZZARD -> { hurt(0.65); freeze(w, who); blind(who, 24, MobEffects.BLINDNESS) }
            Essence.CRYSTAL -> { hurt(1.0) }
            Essence.STORM -> { hurt(0.75); Numbness.strike(who, Numbness.Limb.HANDS, 10) }
            Essence.ROOTS -> { hurt(0.6); if (mayHold(w, who)) Restraints.hold(who, 40, w.caster) else Numbness.strike(who, Numbness.Limb.LEGS, 30) }
            Essence.DAWN -> if (undead) { hurt(1.3); who.igniteForSeconds(2f) } else heal(who, harm * 0.6)
        }
    }

    fun hurt(w: Work, who: LivingEntity, harm: Double) {
        if (harm <= 0) return
        // Many small touches of one spell are one budget: none of them is lost to the half-second after a blow.
        who.invulnerableTime = 0
        who.hurtServer(w.level, w.striker?.let { w.level.damageSources().indirectMagic(it, it) } ?: w.level.damageSources().magic(), harm.toFloat())
    }

    fun heal(who: LivingEntity, much: Double) {
        val second = now / TICKS_PER_SECOND
        val before = healed[who.uuid]?.takeIf { it.first == second }?.second ?: 0f
        val give = minOf(much.toFloat(), Limits.HEAL_A_SECOND - before)
        if (give <= 0f) return
        healed[who.uuid] = second to before + give
        who.heal(give)
    }

    fun push(who: LivingEntity, by: Vec3) {
        val easy = 1 - (who.getAttributeValue(Attributes.KNOCKBACK_RESISTANCE)).coerceIn(0.0, 1.0)
        val v = who.deltaMovement.add(by.scale(easy))
        who.deltaMovement = if (v.length() > Limits.PUSH) v.normalize().scale(Limits.PUSH) else v
        who.hurtMarked = true
        who.needsSync = true
    }

    /** Layer by layer; at the third the body stands in ice, and the ice is new after that. */
    private fun freeze(w: Work, who: LivingEntity) {
        who.clearFire()
        val before = frozen[who.uuid]?.takeIf { it.until > now }?.layers ?: 0
        val layers = before + 1
        who.ticksFrozen = (who.ticksRequiredToFreeze * layers / 3).coerceAtLeast(who.ticksFrozen)
        if (layers >= LAYERS && mayHold(w, who)) {
            frozen.remove(who.uuid)
            Restraints.hold(who, Limits.HOLD_TICKS, w.caster)
            w.level.playSound(null, who.x, who.y, who.z, SoundEvents.GLASS_PLACE, w.caster?.soundSource ?: net.minecraft.sounds.SoundSource.PLAYERS, 1f, 0.6f)
            return
        }
        frozen[who.uuid] = Frost(layers.coerceAtMost(LAYERS - 1), now + 160)
        who.addEffect(MobEffectInstance(MobEffects.SLOWNESS, 70, (layers * 2 - 1).coerceAtMost(3), false, false))
    }

    fun layers(who: LivingEntity): Int = frozen[who.uuid]?.takeIf { it.until > now }?.layers ?: 0

    private fun weigh(w: Work, who: LivingEntity, ticks: Int) {
        who.removeEffect(MobEffects.LEVITATION)
        who.removeEffect(MobEffects.SLOW_FALLING)
        who.grantAttribute(Attributes.GRAVITY, HEAVY, 1.5, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL)
        who.grantAttribute(Attributes.JUMP_STRENGTH, HEAVY, -1.0, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL)
        who.addEffect(MobEffectInstance(MobEffects.SLOWNESS, ticks, 1, false, false))
        val until = now + ticks
        heavy[who.uuid] = until
        w.later(ticks) {
            if ((heavy[who.uuid] ?: 0) > until) return@later
            heavy.remove(who.uuid)
            who.revokeAttribute(Attributes.GRAVITY, HEAVY)
            who.revokeAttribute(Attributes.JUMP_STRENGTH, HEAVY)
        }
    }
    private val heavy = HashMap<UUID, Long>()
    private fun heavy(who: LivingEntity) = who.uuid in heavy

    private fun blind(who: LivingEntity, ticks: Int, how: net.minecraft.core.Holder<net.minecraft.world.effect.MobEffect>) {
        who.addEffect(MobEffectInstance(how, ticks, 0, false, false))
        if (who is Mob) { who.target = null; who.navigation.stop() }
    }

    /** On fire they run from whoever lit them, not at them. */
    private fun panic(who: LivingEntity, from: UUID, ticks: Int) {
        val mob = who as? Mob ?: return
        val lit = mob.level().server?.playerList?.getPlayer(from) ?: return
        me.vangoo.mysteries.effect.lasting(AbilityServices.scheduling, ticks, 10) {
            val away = mob.position().subtract(lit.position()).normalize().yRot((mob.getRandom().nextFloat() - 0.5f) * 2)
            mob.navigation.moveTo(mob.x + away.x * 6, mob.y, mob.z + away.z * 6, 1.35)
            mob.isAlive && mob.isOnFire
        }
    }

    /** Holding, silencing and lifting: not whoever is stronger, and not the same one twice in a row. */
    private fun mayHold(w: Work, who: LivingEntity): Boolean {
        val theirs = AbilityServices.beyonders.of(who.uuid)?.sequenceLevel ?: who.getAttached(Creatures.PERSONA)?.sequence ?: 9
        if (theirs < w.sequence || (rested[who.uuid] ?: 0) > now) return false
        rested[who.uuid] = now + Limits.HOLD_REST
        return true
    }

    // ── The ground and the air ──────────────────────────────────────────────

    private fun mayChange(w: Work, pos: BlockPos): Boolean =
        w.level.gameRules.get(GameRules.MOB_GRIEFING) && ((w.caster as? ServerPlayer)?.let { w.level.mayInteract(it, pos) } ?: true)

    fun place(w: Work, s: Work.Strand, at: Vec3, way: Vec3, reach: Double) {
        val level = w.level
        val e = s.essence
        val middle = BlockPos.containing(at.x, at.y - 0.05, at.z)
        val r = reach.toInt().coerceIn(1, 3)
        fun near(down: Int = 1, up: Int = 1) = BlockPos.betweenClosed(middle.offset(-r, -down, -r), middle.offset(r, up, r)).map { it.immutable() }
            .filter { it.distToCenterSqr(at) <= (reach + 0.9) * (reach + 0.9) }.sortedBy { it.distToCenterSqr(at) }
        when (e) {
            Essence.FIRE, Essence.WHIRL -> {
                light(w, near())
                thaw(w, near())
                if (e == Essence.FIRE) near().filter { level.getBlockState(it).isAir && BaseFireBlock.canBePlacedAt(level, it, Direction.UP) && mayChange(w, it) }.take(if (reach > 1.5) 3 else 1)
                    .forEach { level.setBlockAndUpdate(it, BaseFireBlock.getState(level, it)) }
            }
            Essence.EMBER -> {
                thaw(w, near())
                near(1, 0).filter { level.getBlockState(it.above()).canBeReplaced() && Conjured.fits(level, it, ground = true) && mayChange(w, it) }.take(if (reach > 1.5) 14 else 2)
                    .forEach { Conjured.put(level, it, e, Blocks.MAGMA_BLOCK.defaultBlockState(), 90 + level.getRandom().nextInt(30), 6) }
                w.stay(s, e, at.add(0.0, 0.1, 0.0), reach.coerceAtLeast(1.0), 90)
            }
            Essence.FROST, Essence.BLIZZARD -> for (pos in near(2)) if (level.getBlockState(pos).`is`(Blocks.WATER) && level.getFluidState(pos).isSource && level.getBlockState(pos.above()).isAir) {
                // The ice of Frost Walker melts by itself.
                level.setBlockAndUpdate(pos, Blocks.FROSTED_ICE.defaultBlockState())
                level.scheduleTick(pos, Blocks.FROSTED_ICE, 120 + level.getRandom().nextInt(80))
            } else if (level.getBlockState(pos).`is`(Blocks.FIRE)) level.removeBlock(pos, false)
            Essence.WIND -> {
                val flat = Vec3(way.x, 0.0, way.z).let { if (it.lengthSqr() < 0.01) Vec3(1.0, 0.0, 0.0) else it.normalize() }
                for (pos in near()) if (level.getBlockState(pos).`is`(BlockTags.FIRE)) {
                    level.removeBlock(pos, false)
                    // Fanned, not put out: it is over there now.
                    val over = pos.offset((flat.x * 2.4).toInt(), 0, (flat.z * 2.4).toInt())
                    if (level.getBlockState(over).isAir && BaseFireBlock.canBePlacedAt(level, over, Direction.UP) && mayChange(w, over)) level.setBlockAndUpdate(over, BaseFireBlock.getState(level, over))
                } else snuff(w, pos, candlesOnly = true)
                Traces.turnAside(level, AABB.ofSize(at, reach * 2, 3.0, reach * 2), at)
                for (item in level.getEntitiesOfClass(ItemEntity::class.java, AABB.ofSize(at, reach * 2, 2.0, reach * 2))) { item.deltaMovement = item.deltaMovement.add(flat.scale(0.35)).add(0.0, 0.15, 0.0); item.needsSync = true }
            }
            // It stays a minute, but not at every step of a ray.
            Essence.LIGHT -> if (s.trail.size % 6 == 0 || s.trail.isEmpty()) flare(AbilityServices.scheduling, level, middle.above(), 60 * TICKS_PER_SECOND, 14)
            Essence.STONE -> if (s.trail.size % 4 == 1 || s.trail.isEmpty()) boulder(w, at, middle)
            Essence.LIGHTNING, Essence.STORM -> if (e == Essence.LIGHTNING) conduct(w, s, middle)
            Essence.LIFE, Essence.DAWN -> {
                var grown = 0
                for (pos in near()) if ((if (reach > 1.5) 9 else 3) > grown && BoneMealItem.growCrop(ItemStack(Items.BONE_MEAL), level, pos)) { grown++; level.levelEvent(BONE_MEAL, pos, 0) }
            }
            Essence.SMOULDER -> near().forEach { snuff(w, it) }
            Essence.THIRST -> {
                var left = if (reach > 1.5) 16 else 4
                for (pos in near(2)) {
                    if (left <= 0 || !mayChange(w, pos)) continue
                    val state = level.getBlockState(pos)
                    when {
                        state.`is`(Blocks.WATER) -> { level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL); left-- }
                        state.`is`(Blocks.WET_SPONGE) -> level.setBlockAndUpdate(pos, Blocks.SPONGE.defaultBlockState())
                        state.`is`(Blocks.FARMLAND) -> level.setBlockAndUpdate(pos, state.setValue(FarmlandBlock.MOISTURE, 0))
                    }
                }
            }
            Essence.CRYSTAL -> if (s.trail.size % 5 == 1 || s.trail.isEmpty()) {
                // A prism to shine through.
                val foot = Motion.ground(level, middle) ?: return
                for (up in 0..1) if (Conjured.fits(level, foot.above(up)) && level.getEntitiesOfClass(LivingEntity::class.java, AABB(foot.above(up))) { true }.isEmpty()) Conjured.put(level, foot.above(up), e, Blocks.AMETHYST_BLOCK.defaultBlockState(), 180, 7)
            }
            Essence.HUSH -> for (pos in near(1, 2)) level.getBlockState(pos).let { if (it.`is`(Blocks.REDSTONE_WIRE) && it.getValue(RedStoneWireBlock.POWER) > 0) level.setBlock(pos, it.setValue(RedStoneWireBlock.POWER, 0), Block.UPDATE_ALL) }
            Essence.PULL -> w.stay(s, e, at, (reach + 1.8).coerceAtMost(5.0), 16)
            Essence.DARK, Essence.LIFT, Essence.WITHER, Essence.STEAM, Essence.ROOTS -> {}
        }
    }

    /** What stays in the air where it burst: for how long, and how wide. */
    fun lingers(e: Essence): Pair<Int, Double>? = when (e) {
        Essence.STEAM -> 160 to 3.0
        Essence.WHIRL -> 90 to 1.5
        Essence.BLIZZARD -> 120 to 3.2
        Essence.STORM -> 160 to 2.6
        Essence.DARK -> 110 to 3.0
        Essence.DAWN -> 60 to 3.6
        else -> null
    }

    /** One beat of what hangs in the air. */
    fun stay(w: Work, zone: Traces.Zone, age: Int) {
        val level = w.level
        val e = zone.essence
        fun inside(self: Boolean = false, more: Double = 0.0) = w.bodies(AABB.ofSize(zone.at.add(0.0, 0.8, 0.0), (zone.size + more) * 2, 3.6, (zone.size + more) * 2), self) { zone.at.distanceToSqr(it.position()) < (zone.size + more) * (zone.size + more) }
        val harm = zone.strand.harm
        when (e) {
            Essence.STEAM, Essence.DARK -> if (age % 5 == 0) {
                val hidden = inside(true).toSet()
                for (mob in level.getEntitiesOfClass(Mob::class.java, AABB.ofSize(zone.at, 40.0, 16.0, 40.0))) if (mob.target in hidden && mob.target!!.distanceToSqr(mob) > 9) mob.target = null
                if (e == Essence.DARK && age % 20 == 0) for (one in hidden) if (!w.friend(one)) one.addEffect(MobEffectInstance(MobEffects.DARKNESS, 45, 0, false, false))
                if (e == Essence.STEAM && age == 20) for (one in hidden) if (!w.friend(one)) hurt(w, one, harm * 0.15)
            }
            Essence.WHIRL -> {
                // It walks on by itself, and up what it cannot walk through.
                val next = zone.at.add(zone.way.scale(0.13))
                Motion.ground(level, BlockPos.containing(next))?.let { zone.at = Vec3(next.x, it.y.toDouble(), next.z) }
                if (age % 10 == 0) {
                    for (one in inside()) if (!w.friend(one)) { one.igniteForSeconds(2f); push(one, Vec3(0.0, 0.3, 0.0)); if (zone.struck.merge(one.uuid, 1, Int::plus)!! <= 2) hurt(w, one, harm * 0.12) }
                    light(w, listOf(BlockPos.containing(zone.at)))
                    // With something to burn under it, it leaves fire behind.
                    val pos = BlockPos.containing(zone.at)
                    if (level.getBlockState(pos).isAir && level.getBlockState(pos.below()).ignitedByLava() && mayChange(w, pos)) level.setBlockAndUpdate(pos, BaseFireBlock.getState(level, pos))
                }
            }
            Essence.EMBER -> if (age % 15 == 0) for (one in inside()) if (one.onGround() && !w.friend(one) && zone.struck.merge(one.uuid, 1, Int::plus)!! <= 3) { hurt(w, one, harm * 0.12); one.igniteForSeconds(1f) }
            Essence.BLIZZARD -> if (age % 40 == 0) for (one in inside()) if (!w.friend(one)) { freeze(w, one); hurt(w, one, harm * 0.1) }
            Essence.STORM -> if (age > 15 && age % 4 == 0) for (one in inside(more = 0.6)) {
                if (w.friend(one)) continue
                val before = zone.seen.put(one.uuid, one.position()) ?: continue
                if (before.distanceToSqr(one.position()) < 0.01 || (zone.struck[one.uuid] ?: 0) > age) continue
                zone.struck[one.uuid] = age + 30
                hurt(w, one, harm * 0.3)
                Numbness.strike(one, Numbness.Limb.HANDS, 10)
                w.tell(zone.strand, me.vangoo.mysteries.net.payload.ArtPayload.Stage.MEET, zone.at.add(0.0, zone.size * 0.8, 0.0), Vec3.ZERO, Work.HELD, part = zone.part, size = 0f, met = listOf(one), essence = Essence.STORM)
                val (sound, pitch) = voice(Essence.LIGHTNING, false)
                if (!zone.strand.quiet) w.sound(sound, one.position(), 0.7f, pitch)
            }
            Essence.DAWN -> if (age % 20 == 0) for (one in inside(true)) if (one.type.builtInRegistryHolder().`is`(EntityTypeTags.SENSITIVE_TO_SMITE)) hurt(w, one, harm * 0.15) else heal(one, harm * 0.12)
            Essence.PULL -> if (age % 2 == 0) {
                for (one in inside()) if (!w.friend(one)) {
                    val to = zone.at.add(0.0, 0.2, 0.0).subtract(one.position())
                    if (to.length() > 0.8) push(one, to.normalize().scale(0.24).add(0.0, 0.04, 0.0))
                }
                for (item in level.getEntitiesOfClass(ItemEntity::class.java, AABB.ofSize(zone.at, zone.size * 2, 3.0, zone.size * 2))) { item.deltaMovement = zone.at.subtract(item.position()).scale(0.15); item.needsSync = true }
            }
            else -> {}
        }
    }

    private fun light(w: Work, where: List<BlockPos>) = where.forEach { pos ->
        val state = w.level.getBlockState(pos)
        val lit = BlockStateProperties.LIT
        if ((state.`is`(BlockTags.CANDLES) || state.`is`(BlockTags.CAMPFIRES) || state.`is`(BlockTags.CANDLE_CAKES)) && !state.getValue(lit) && state.fluidState.isEmpty && mayChange(w, pos)) w.level.setBlockAndUpdate(pos, state.setValue(lit, true))
    }

    private fun snuff(w: Work, pos: BlockPos, candlesOnly: Boolean = false) {
        val state = w.level.getBlockState(pos)
        val lit = BlockStateProperties.LIT
        if (!candlesOnly && state.`is`(BlockTags.FIRE)) w.level.removeBlock(pos, false)
        else if ((state.`is`(BlockTags.CANDLES) || state.`is`(BlockTags.CANDLE_CAKES) || !candlesOnly && state.`is`(BlockTags.CAMPFIRES)) && state.getValue(lit) && mayChange(w, pos)) w.level.setBlockAndUpdate(pos, state.setValue(lit, false))
    }

    private fun thaw(w: Work, where: List<BlockPos>) = where.forEach { pos ->
        val state = w.level.getBlockState(pos)
        when {
            state.`is`(Blocks.FROSTED_ICE) -> w.level.setBlockAndUpdate(pos, Blocks.WATER.defaultBlockState())
            state.`is`(Blocks.ICE) && mayChange(w, pos) -> w.level.setBlockAndUpdate(pos, Blocks.WATER.defaultBlockState())
            state.`is`(Blocks.SNOW) && mayChange(w, pos) -> w.level.removeBlock(pos, false)
        }
    }

    /** Out of what is underfoot. */
    private fun boulder(w: Work, at: Vec3, middle: BlockPos) {
        val foot = Motion.ground(w.level, middle) ?: return
        val under = w.level.getBlockState(foot.below())
        val look = stone(under)
        val shape = listOf(BlockPos.ZERO, BlockPos(0, 1, 0), BlockPos(1, 0, 0), BlockPos(0, 0, -1))
        for (off in shape) {
            val pos = foot.offset(off)
            if (Conjured.fits(w.level, pos) && w.level.getEntitiesOfClass(LivingEntity::class.java, AABB(pos)) { true }.isEmpty()) Conjured.put(w.level, pos, Essence.STONE, look, 180)
        }
    }

    private fun stone(under: BlockState): BlockState = when {
        under.block === Conjured.BLOCK || !under.isSolidRender -> Blocks.COBBLESTONE.defaultBlockState()
        under.`is`(Blocks.GRASS_BLOCK) -> Blocks.DIRT.defaultBlockState()
        else -> under.block.defaultBlockState()
    }

    /** Through water, copper and the ice over water, to everybody who stands in it. */
    private fun conduct(w: Work, s: Work.Strand, from: BlockPos) {
        val level = w.level
        fun carries(pos: BlockPos) = level.getBlockState(pos).let { it.`is`(Blocks.WATER) || it.`is`(Blocks.FROSTED_ICE) || it.`is`(BlockTags.COPPER) || !it.fluidState.isEmpty && it.fluidState.isSource && it.`is`(Blocks.WATER) }
        for (pos in listOf(from, from.above(), from.below())) wake(w, pos)
        val seen = LinkedHashSet<BlockPos>()
        val next = ArrayDeque(listOf(from, from.below(), from.above()).filter(::carries))
        while (next.isNotEmpty() && seen.size < CURRENT) {
            val pos = next.removeFirst()
            if (!seen.add(pos)) continue
            wake(w, pos)
            for (way in Direction.entries) pos.relative(way).let { if (it !in seen && carries(it) && it.closerThan(from, 12.0)) next += it }
        }
        if (seen.isEmpty()) return
        val box = AABB.encapsulatingFullBlocks(from, from).inflate(13.0)
        for (one in w.bodies(box) { !w.friend(it) && (it.blockPosition() in seen || it.blockPosition().below() in seen || it.blockPosition().above() in seen) }) w.touch(s, one, one.position(), Vec3(0.0, 1.0, 0.0))
        for (pos in seen.toList().filterIndexed { i, _ -> i % 7 == 0 }.take(6)) w.tell(s, me.vangoo.mysteries.net.payload.ArtPayload.Stage.MEET, Vec3.atCenterOf(pos).add(0.0, 0.5, 0.0), Vec3.ZERO, 14, part = 50, size = 1.2f)
    }

    private fun wake(w: Work, pos: BlockPos) {
        val state = w.level.getBlockState(pos)
        for (way in Direction.entries) {
            val by = pos.relative(way)
            val wire = w.level.getBlockState(by)
            if (!wire.`is`(Blocks.REDSTONE_WIRE)) continue
            w.level.setBlock(by, wire.setValue(RedStoneWireBlock.POWER, 15), Block.UPDATE_ALL)
            w.later(12) { w.level.getBlockState(by).let { if (it.`is`(Blocks.REDSTONE_WIRE)) { w.level.setBlock(by, it.setValue(RedStoneWireBlock.POWER, 0), Block.UPDATE_ALL) } } }
        }
        (state.block as? LightningRodBlock)?.onLightningStrike(state, w.level, pos)
    }

    // ── Whoever wears it ────────────────────────────────────────────────────

    /** Put on and taken off: what it changes while it is silent. */
    fun dress(e: Essence, wearer: LivingEntity, on: Boolean) {
        if (e != Essence.STONE) return
        if (on) {
            wearer.grantAttribute(Attributes.MOVEMENT_SPEED, ARMOUR, -0.2, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL)
            wearer.grantAttribute(Attributes.ATTACK_DAMAGE, ARMOUR, 3.0)
            wearer.grantAttribute(Attributes.KNOCKBACK_RESISTANCE, ARMOUR, 0.7)
        } else for (what in listOf(Attributes.MOVEMENT_SPEED, Attributes.ATTACK_DAMAGE, Attributes.KNOCKBACK_RESISTANCE)) wearer.revokeAttribute(what, ARMOUR)
    }

    /** The wearer is struck: what it does for them. What the striker gets is a touch like any other. */
    fun worn(w: Work, e: Essence, wearer: LivingEntity, blow: IncomingDamage, harm: Double) {
        when (e) {
            // The crust goes instead of them.
            Essence.FROST -> { blow.amount = 0f; w.sound(SoundEvents.GLASS_BREAK, wearer.position(), 1f, 0.7f) }
            Essence.WIND -> if (blow.source.`is`(DamageTypeTags.IS_PROJECTILE)) blow.amount = 0f else blow.amount *= 0.8f
            Essence.STONE, Essence.CRYSTAL, Essence.EMBER -> blow.amount *= 0.7f
            Essence.LIFE, Essence.DAWN -> w.later(1) { if (wearer.isAlive) heal(wearer, harm * 1.2) }
            Essence.STEAM, Essence.DARK -> w.stay(w.Strand(0, w.spell.first), e, wearer.position(), 2.6, 80)
            else -> blow.amount *= 0.9f
        }
    }

    // ── What it sounds and stands like ──────────────────────────────────────

    /** What a wall of it is built of; `null`: of nothing one could stand on. */
    fun wall(e: Essence, ground: BlockState): BlockState? = when (e) {
        Essence.FROST -> Blocks.PACKED_ICE.defaultBlockState()
        Essence.STONE -> stone(ground)
        Essence.CRYSTAL -> Blocks.AMETHYST_BLOCK.defaultBlockState()
        Essence.EMBER -> Blocks.MAGMA_BLOCK.defaultBlockState()
        Essence.ROOTS -> Blocks.MANGROVE_ROOTS.defaultBlockState()
        Essence.LIFE -> Blocks.FLOWERING_AZALEA_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true)
        else -> null
    }

    fun voice(e: Essence, setsOut: Boolean): Pair<SoundEvent, Float> = when (e) {
        Essence.FIRE, Essence.WHIRL -> if (setsOut) SoundEvents.FIRECHARGE_USE to 0.9f else SoundEvents.DRAGON_FIREBALL_EXPLODE to 1.2f
        Essence.EMBER -> SoundEvents.LAVA_EXTINGUISH to if (setsOut) 1.3f else 0.7f
        Essence.FROST, Essence.BLIZZARD -> if (setsOut) SoundEvents.POWDER_SNOW_STEP to 0.7f else SoundEvents.GLASS_BREAK to 0.6f
        Essence.WIND -> (if (setsOut) SoundEvents.BREEZE_SHOOT else SoundEvents.BREEZE_WIND_CHARGE_BURST.value()) to 1.1f
        Essence.PULL -> SoundEvents.BREEZE_INHALE to 0.7f
        Essence.LIGHT, Essence.DAWN -> SoundEvents.BEACON_POWER_SELECT to if (setsOut) 1.9f else 1.6f
        Essence.STONE -> (if (setsOut) SoundEvents.DEEPSLATE_PLACE else SoundEvents.DEEPSLATE_BREAK) to 0.6f
        Essence.LIGHTNING, Essence.STORM -> if (setsOut) SoundEvents.TRIDENT_RIPTIDE_1.value() to 1.8f else SoundEvents.LIGHTNING_BOLT_IMPACT to 1.7f
        Essence.LIFE -> (if (setsOut) SoundEvents.AZALEA_LEAVES_PLACE else SoundEvents.BONE_MEAL_USE) to 1f
        Essence.ROOTS -> SoundEvents.ROOTED_DIRT_BREAK to 0.6f
        Essence.CRYSTAL -> (if (setsOut) SoundEvents.AMETHYST_BLOCK_CHIME else SoundEvents.AMETHYST_CLUSTER_BREAK) to 0.9f
        Essence.STEAM, Essence.SMOULDER, Essence.THIRST -> SoundEvents.FIRE_EXTINGUISH to if (setsOut) 1.3f else 0.7f
        Essence.DARK -> SoundEvents.SCULK_CLICKING to 0.5f
        Essence.HUSH -> SoundEvents.WOOL_PLACE to 0.5f
        Essence.LIFT -> SoundEvents.AMETHYST_BLOCK_RESONATE to 1.6f
        Essence.WITHER -> SoundEvents.SOUL_ESCAPE.value() to 0.7f
    }

    private val HEAVY = modifierId("arts", "heavy")
    private val ARMOUR = modifierId("arts", "stone_armour")
    private const val LAYERS = 3
    private const val CURRENT = 90
    private const val BONE_MEAL = 1505
}
