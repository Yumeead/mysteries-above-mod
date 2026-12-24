package me.vangoo.mysteries.item

import me.vangoo.domain.rituals.RiteDomain
import me.vangoo.mysteries.MOD_ID
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.domain.valueobjects.RgbColor
import me.vangoo.mysteries.effect.flash
import me.vangoo.mysteries.effect.privateGlow
import me.vangoo.mysteries.effect.worldText
import me.vangoo.mysteries.event.GameEvent
import me.vangoo.mysteries.event.MobTargeting
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.RitePayload
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Trick
import me.vangoo.mysteries.pathways.door.Veil
import me.vangoo.mysteries.pathways.door.Veils
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.Style
import net.minecraft.network.chat.TextColor
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundSource
import net.minecraft.tags.EntityTypeTags
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.component.DyedItemColor
import net.minecraft.world.item.component.ItemLore
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3

/**
 * A charm (White Tower plan, §5.3): a slip of metal with a drop of a realm's power in it. Crushed in the hand with one word;
 * a moment later it opens. Anybody can use it: the power in it is not theirs.
 */
class CharmItem(properties: Properties) : Item(properties) {

    override fun use(level: Level, player: Player, hand: InteractionHand): InteractionResult {
        val stack = player.getItemInHand(hand)
        val domain = Charms.domain(stack) ?: return InteractionResult.PASS
        if (player !is ServerPlayer) return InteractionResult.SUCCESS
        player.cooldowns.addCooldown(stack, COOLDOWN)
        stack.consume(1, player)
        Charms.crush(player, domain)
        return InteractionResult.SUCCESS_SERVER
    }

    private companion object {
        const val COOLDOWN = 40
    }
}

object Charms {

    fun domain(stack: ItemStack): RiteDomain? = stack.get(ModComponents.CHARM)?.let(RiteDomain::byId)

    fun of(domain: RiteDomain, count: Int = 1): ItemStack = ItemStack(ModItems.CHARM, count).also {
        it.set(ModComponents.CHARM, domain.id)
        it.set(DataComponents.DYED_COLOR, DyedItemColor(colour(domain)))
        it.set(DataComponents.ITEM_NAME, Component.translatable("item.$MOD_ID.charm.${domain.id}").withStyle(Style.EMPTY.withColor(TextColor.fromRgb(colour(domain)))))
        it.set(DataComponents.LORE, ItemLore(listOf(Component.translatable("item.$MOD_ID.charm.${domain.id}.lore"))))
    }

    fun colour(domain: RiteDomain): Int = when (domain) {
        RiteDomain.NIGHT -> 0x7A5AC8
        RiteDomain.SUN -> 0xFFCF4A
        RiteDomain.STORM -> 0x58A6E8
        RiteDomain.KNOWLEDGE -> 0xD0974A
        RiteDomain.MYSTERY -> 0xA6A0B8
    }

    private fun word(domain: RiteDomain): String = when (domain) {
        RiteDomain.NIGHT -> "Спи"
        RiteDomain.SUN -> "Світло"
        RiteDomain.STORM -> "Вітер"
        RiteDomain.KNOWLEDGE -> "Ясність"
        RiteDomain.MYSTERY -> "Туман"
    }

    internal fun crush(player: ServerPlayer, domain: RiteDomain) {
        val level = player.level()
        val at = player.eyePosition.add(player.lookAngle.scale(0.8)).subtract(0.0, 0.25, 0.0)
        ModChannels.RITE.sendTo(PlayerLookup.around(level, at, AUDIENCE), RitePayload.Charm(player.id, domain, at, player.lookAngle))
        level.playSound(null, at.x, at.y, at.z, ModSounds.CHARM_BREAK, SoundSource.PLAYERS, 1f, 1f)
        worldText(AbilityServices.scheduling, level, player.position().add(0.0, 2.5, 0.0), Component.literal(word(domain)).withStyle(Style.EMPTY.withColor(TextColor.fromRgb(colour(domain)))), 30, 3)
        val id = player.uuid
        AbilityServices.scheduling.after(RitePayload.Charm.BREAK) { AbilityServices.playerOf(id)?.takeIf { it.isAlive }?.let { open(it, domain) } }
    }

    private fun open(player: ServerPlayer, domain: RiteDomain) {
        val level = player.level()
        val at = player.eyePosition
        val look = player.lookAngle
        fun around(reach: Double) = level.getEntitiesOfClass(LivingEntity::class.java, AABB.ofSize(at, reach * 2, reach * 2, reach * 2)) {
            it !== player && it.isAlive && !it.isSpectator && it.position().distanceTo(player.position()) <= reach
        }
        when (domain) {
            RiteDomain.SUN -> {
                flash(level, at.add(look), 9.0, 1f, RgbColor(0xFFE08C))
                for (body in around(9.0)) {
                    if (body.type.builtInRegistryHolder().`is`(EntityTypeTags.SENSITIVE_TO_SMITE)) {
                        body.hurtServer(level, level.damageSources().indirectMagic(player, player), BURN)
                        body.igniteForSeconds(5f)
                    } else if (body.hasLineOfSight(player) && at.subtract(body.eyePosition).normalize().dot(body.lookAngle) > 0.2) {
                        body.addEffect(MobEffectInstance(MobEffects.BLINDNESS, 60, 0, false, false, true))
                        (body as? Mob)?.target = null
                    }
                }
            }
            RiteDomain.STORM -> {
                fun swept(point: Vec3): Boolean = point.subtract(at).let { it.length() < GUST && it.normalize().dot(look) > 0.5 }
                for (body in around(GUST).filter { swept(it.boundingBox.center) }) {
                    body.deltaMovement = look.scale(1.7).add(0.0, 0.55, 0.0)
                    body.hurtMarked = true
                }
                level.getEntitiesOfClass(Projectile::class.java, AABB.ofSize(at, GUST * 2, GUST * 2, GUST * 2)) { it.owner !== player && swept(it.position()) }.forEach {
                    it.deltaMovement = look.scale(it.deltaMovement.length().coerceAtLeast(0.6))
                    it.hurtMarked = true
                }
                Veils.scatter(level, at, look, GUST)
                for (n in 1..3) at.add(look.scale(n * 2.6)).let { level.sendParticles(ParticleTypes.GUST, it.x, it.y, it.z, 1, 0.0, 0.0, 0.0, 0.0) }
                // Underfoot it is a step up into the air.
                if (look.y < -0.7) {
                    player.deltaMovement = Vec3(player.deltaMovement.x, 1.1, player.deltaMovement.z)
                    player.hurtMarked = true
                    player.resetFallDistance()
                }
            }
            RiteDomain.NIGHT -> around(SLUMBER).filter { it.position().subtract(player.position()).normalize().dot(look.multiply(1.0, 0.0, 1.0).normalize()) > 0.25 }.forEach {
                Restraints.hold(it, if (it is Player) 50 else 120)
                it.addEffect(MobEffectInstance(MobEffects.DARKNESS, 60, 0, false, false, true))
                (it as? Mob)?.target = null
            }
            RiteDomain.KNOWLEDGE -> {
                listOf(MobEffects.BLINDNESS, MobEffects.DARKNESS, MobEffects.NAUSEA, MobEffects.SLOWNESS, MobEffects.WEAKNESS).forEach(player::removeEffect)
                privateGlow(player, around(28.0), 240)
                player.addEffect(MobEffectInstance(MobEffects.NIGHT_VISION, 400, 0, false, false, true))
            }
            RiteDomain.MYSTERY -> mist(player)
        }
    }

    // ── The mist ────────────────────────────────────────────────────────────

    private val mists = ArrayList<Veil>()

    private fun mist(player: ServerPlayer) {
        val level = player.level()
        val veil = Veil(level, player.position(), null)
        Veils.raise(veil)
        mists += veil
        ModChannels.WORLD_EFFECT.sendTo(PlayerLookup.around(level, veil.at, AUDIENCE), Trick(Trick.Kind.FOG, veil.at, entity = player.id, ticks = MIST))
        level.getEntitiesOfClass(Mob::class.java, AABB.ofSize(veil.at, 48.0, 24.0, 48.0)).forEach { mob -> if (mob.target?.let { veil.hides(mob.eyePosition, it.eyePosition) } == true) mob.target = null }
        AbilityServices.scheduling.after(MIST) {
            Veils.lower(veil)
            mists -= veil
        }
    }

    fun onEvent(event: GameEvent) {
        if (event is MobTargeting && mists.any { it.level === event.mob.level() && Veils.stands(it) && it.hides(event.mob.eyePosition, event.target.eyePosition) }) event.deny()
    }

    fun reset() = mists.clear()

    private const val AUDIENCE = 64.0
    private const val BURN = 14f
    private const val GUST = 11.0
    private const val SLUMBER = 8.0
    private const val MIST = 200
}
