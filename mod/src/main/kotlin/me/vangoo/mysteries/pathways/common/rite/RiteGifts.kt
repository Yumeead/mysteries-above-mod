package me.vangoo.mysteries.pathways.common.rite

import com.mojang.serialization.Codec
import me.vangoo.domain.rituals.RiteDomain
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.event.GameEvent
import me.vangoo.mysteries.event.IncomingDamage
import me.vangoo.mysteries.modId
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundSource
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects

/** What outlives a rite on its caster: how much each realm owes them, and a day of luck. */
object RiteGifts {

    /** Lazy, and touched in [install]: Fabric registers attachments through a mixin, unit tests have none. */
    private val FAVOUR: AttachmentType<Map<String, Int>> by lazy {
        AttachmentRegistry.create(modId("favour")) { it.persistent(Codec.unboundedMap(Codec.STRING, Codec.INT)).copyOnDeath() }
    }

    /** The end of the lucky day, in game time. Death ends it. */
    private val LUCKY: AttachmentType<Long> by lazy { AttachmentRegistry.create(modId("lucky")) { it.persistent(Codec.LONG) } }

    fun install() {
        FAVOUR
        LUCKY
    }

    fun favour(player: ServerPlayer, domain: RiteDomain): Int = player.getAttached(FAVOUR)?.get(domain.id) ?: 0

    fun remember(player: ServerPlayer, domain: RiteDomain, worth: Int) {
        val now = (favour(player, domain) + worth).coerceIn(0, MOST)
        player.setAttached(FAVOUR, player.getAttached(FAVOUR).orEmpty() + (domain.id to now))
    }

    fun bless(player: ServerPlayer, strong: Boolean) {
        player.setAttached(LUCKY, player.level().gameTime + DAY)
        player.addEffect(MobEffectInstance(MobEffects.LUCK, DAY, if (strong) 2 else 1, false, false, true))
    }

    /** Luck is not only a better catch: now and then a blow simply misses. */
    fun onEvent(event: GameEvent) {
        if (event !is IncomingDamage || event.isCancelled || event.source.entity == null) return
        val lucky = event.victim as? ServerPlayer ?: return
        val until = lucky.getAttached(LUCKY) ?: return
        val level = lucky.level()
        if (level.gameTime > until || lucky.random.nextFloat() >= MISS) return
        event.cancel()
        level.sendParticles(ParticleTypes.WHITE_SMOKE, lucky.x, lucky.eyeY - 0.4, lucky.z, 10, 0.35, 0.4, 0.35, 0.02)
        level.playSound(null, lucky.x, lucky.y, lucky.z, ModSounds.RITE_LUCK, SoundSource.PLAYERS, 0.7f, 1.3f)
    }

    /** What a charm costs a realm's memory: one treasure, or three things merely dear. */
    const val DEBT = 150
    private const val MOST = 900
    private const val DAY = 24_000
    private const val MISS = 0.12f
}
