package me.vangoo.mysteries.pathways.whitetower.arts

import me.vangoo.mysteries.ability.session
import me.vangoo.domain.spells.Bend
import me.vangoo.domain.spells.Detail
import me.vangoo.domain.spells.Essence
import me.vangoo.domain.spells.Form
import me.vangoo.domain.spells.Joint
import me.vangoo.domain.spells.Spell
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.TowerPayload
import me.vangoo.mysteries.effect.EyeGlow
import me.vangoo.mysteries.effect.Eyes
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.Registries
import net.minecraft.server.level.ServerPlayer
import net.minecraft.tags.BlockTags
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.enchantment.EnchantmentHelper
import net.minecraft.world.item.enchantment.Enchantments
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.LightningRodBlock
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.UUID

/**
 * Where details come from (Mystic Arts design §8): from a power one has mastered, or out of nature, by standing near what has
 * it while Analysis draws it out. A spell somebody has just used gives one as well.
 */
object Sources {

    private val POWERS: Map<Detail, List<String>> = mapOf(
        Form.RAY to listOf("sun_holy_light_summoning"),
        Form.BALL to listOf("fool_air_bullet"),
        Form.WALL to listOf("tyrant_water_curtain"),
        Form.ARMOUR to listOf("visionary_dragon_scale", "tyrant_illusory_scales"),
        Form.SEAL to listOf("justiciar_brand_of_restraint"),
        Form.TOUCH to listOf("justiciar_psychic_lashing"),
        // The Door's petty tricks know both.
        Essence.FIRE to listOf("fool_burning", "door_burning"),
        Essence.FROST to listOf("door_burning"),
        Essence.WIND to listOf("tyrant_wind_binding", "tyrant_wind_flight", "tyrant_wind_pull", "tyrant_wind_sprint", "tyrant_windblades", "tyrant_wind_imbued_hands"),
        Essence.LIGHT to listOf("sun_daytime", "sun_fire_of_light", "sun_halo", "sun_sunshine", "sun_holy_wave"),
        Essence.LIGHTNING to listOf("tyrant_lightning_strike", "tyrant_lightning_bolt_arrow"),
        Essence.LIFE to listOf("tyrant_restorative_water"),
    )

    fun behind(powers: Set<String>): Set<Detail> = POWERS.filterValues { it.any(powers::contains) }.keys

    private val BODIES: Map<EntityType<*>, Detail> = mapOf(
        EntityTypes.GUARDIAN to Form.RAY, EntityTypes.ELDER_GUARDIAN to Form.RAY, EntityTypes.GHAST to Form.BALL, EntityTypes.SHULKER to Form.ARMOUR,
        EntityTypes.EVOKER to Form.SEAL, EntityTypes.IRON_GOLEM to Form.TOUCH, EntityTypes.BLAZE to Essence.FIRE, EntityTypes.STRAY to Essence.FROST,
        EntityTypes.BREEZE to Essence.WIND, EntityTypes.SILVERFISH to Essence.STONE, EntityTypes.AXOLOTL to Essence.LIFE,
        EntityTypes.WARDEN to Bend.ECHO, EntityTypes.ENDERMAN to Bend.LEAP, EntityTypes.SLIME to Bend.SPLIT, EntityTypes.CAT to Bend.QUIET,
        EntityTypes.PUFFERFISH to Joint.HURT,
    )
    private val BLOCKS: Map<Block, Detail> = mapOf(Blocks.BEACON to Essence.LIGHT, Blocks.TRIPWIRE_HOOK to Joint.STRUCK, Blocks.REPEATER to Joint.LATER, Blocks.LEVER to Joint.CLICK)
    private val THINGS: Map<Item, Detail> = mapOf(Items.SHIELD to Form.WALL, Items.TRIPWIRE_HOOK to Joint.STRUCK, Items.REPEATER to Joint.LATER, Items.LEVER to Joint.CLICK, Items.BEACON to Essence.LIGHT)

    /** Every detail there is a way to, for the tests: none may be out of reach. */
    val all: Set<Detail> get() = POWERS.keys + BODIES.values + BLOCKS.values + THINGS.values + setOf(Essence.LIGHTNING, Bend.RETURN, Bend.INVERT)

    fun of(body: LivingEntity): Detail? = BODIES[body.type]

    fun of(stack: ItemStack, player: ServerPlayer): Detail? {
        if (stack.item === Items.TRIDENT) {
            val loyalty = player.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.LOYALTY)
            return Bend.RETURN.takeIf { EnchantmentHelper.getItemEnchantmentLevel(loyalty, stack) > 0 }
        }
        return THINGS[stack.item]
    }

    // ── A spell that has just been used ─────────────────────────────────────

    private class Seen(val spell: Spell, val from: UUID, val at: Vec3, val until: Long)
    private val seen = HashMap<UUID, Seen>()

    /** [caster] has cast [spell]: whoever may work on it and is near enough remembers it for a while. */
    fun witness(caster: LivingEntity, spell: Spell) {
        for (one in PlayerLookup.around(caster.level() as net.minecraft.server.level.ServerLevel, caster.position(), 30.0)) {
            if (one !== caster && Repertoire.isMagister(one) && one.hasLineOfSight(caster)) seen[one.uuid] = Seen(spell, caster.uuid, caster.boundingBox.center, AbilityServices.scheduler.tick + WITNESSED)
        }
    }

    fun reset() = seen.clear()

    // ── Drawing it out ──────────────────────────────────────────────────────

    /** Analysis turned on something that has a detail to give; `null`: there is nothing of the kind before [context]'s caster. */
    fun draw(context: CastContext): AbilityOutcome? {
        val caster = context.caster
        if (!Repertoire.isMagister(caster)) return null
        val known = Repertoire.details(caster)
        seen.remove(caster.uuid)?.takeIf { it.until >= AbilityServices.scheduler.tick }?.let { now ->
            val detail = now.spell.details.filter { it !in known && it != Bend.INVERT }.minByOrNull { it.id.hashCode() } ?: return@let
            return begin(context, detail, SPELL, now.at) { null }
        }
        val body = context.targeting.lookingAt(REACH)
        body?.let(::of)?.takeIf { it !in known }?.let { detail ->
            return begin(context, detail, NATURE, body.boundingBox.center, body) { reader -> body.boundingBox.center.takeIf { body.isAlive && body.level() === reader.level() && faces(reader, it, 0.7) } }
        }
        val spot = caster.pick(5.0, 1f, false) as? BlockHitResult
        if (spot != null && spot.type != HitResult.Type.MISS) {
            val pos = spot.blockPos.immutable()
            val state = context.level.getBlockState(pos)
            val detail = BLOCKS[state.block] ?: Essence.LIGHTNING.takeIf { state.`is`(BlockTags.LIGHTNING_RODS) && (state.getValue(LightningRodBlock.POWERED) || struck(context, pos)) }
            if (detail != null && detail !in known) return begin(context, detail, NATURE, Vec3.atCenterOf(pos)) { reader -> Vec3.atCenterOf(pos).takeIf { reader.level().getBlockState(pos).block === state.block && faces(reader, it, 0.7) } }
        }
        for (stack in listOf(caster.mainHandItem, caster.offhandItem)) {
            val detail = of(stack, caster)?.takeIf { it !in known } ?: continue
            val item = stack.item
            return begin(context, detail, NATURE, caster.eyePosition.add(caster.lookAngle.scale(0.9))) { reader ->
                if (reader.mainHandItem.item === item || reader.offhandItem.item === item) reader.eyePosition.add(reader.lookAngle.scale(0.9)).add(0.0, -0.25, 0.0) else null
            }
        }
        return null
    }

    /** The bolt is gone in a blink, so the rods it has found are remembered for ten seconds. */
    private val rods = HashMap<Pair<net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level>, BlockPos>, Long>()
    private fun struck(context: CastContext, pos: BlockPos): Boolean = (rods[context.level.dimension() to pos] ?: 0) >= AbilityServices.scheduler.tick
    fun strike(level: net.minecraft.server.level.ServerLevel, at: BlockPos) {
        for (pos in BlockPos.betweenClosed(at.offset(-1, -2, -1), at.offset(1, 1, 1))) if (level.getBlockState(pos).`is`(BlockTags.LIGHTNING_RODS)) rods[level.dimension() to pos.immutable()] = AbilityServices.scheduler.tick + WITNESSED
    }

    private fun faces(reader: ServerPlayer, at: Vec3, how: Double): Boolean {
        val to = at.subtract(reader.eyePosition)
        return to.length() < REACH + 3 && (to.length() < 1.5 || to.normalize().dot(reader.lookAngle) > how)
    }

    /** [where]: the place it comes out of now, `null` when the thread is broken; a spell of the past only has where it was. */
    private fun begin(context: CastContext, detail: Detail, ticks: Int, at: Vec3, body: LivingEntity? = null, where: (ServerPlayer) -> Vec3?): AbilityOutcome {
        val pending = context.cast
        val past = ticks == SPELL
        fun tell(whom: ServerPlayer, end: Int) = ModChannels.TOWER.sendTo((PlayerLookup.tracking(whom) + whom).distinct(), TowerPayload.Drawn(whom.id, body?.id ?: -1, at, detail.id, ticks, end))
        context.session {
            var done = false
            try {
                owner?.let { Eyes.light(it, EyeGlow.TOWER); tell(it, 0) }
                for (tick in 1..ticks) {
                    waitTicks(1)
                    val reader = owner ?: return@session
                    if (!past && where(reader) == null) return@session
                    if (tick % 20 == 0) me.vangoo.mysteries.effect.sound(reader.level(), at.add(0.0, -1.0, 0.0), ModSounds.PIECE_CLICK, 0.4f, 0.8f + 0.5f * tick / ticks)
                }
                done = true
                owner?.let { reader -> pending.complete(); Repertoire.find(reader, detail) }
            } finally {
                owner?.let { Eyes.dim(it); tell(it, if (done) 1 else 2) }
            }
        }
        return AbilityOutcome.Awaiting()
    }

    private const val REACH = 9.0
    private const val NATURE = 100
    private const val SPELL = 40
    private const val WITNESSED = 200L
}
