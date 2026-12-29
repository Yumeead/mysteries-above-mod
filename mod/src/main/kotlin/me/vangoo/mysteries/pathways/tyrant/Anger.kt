package me.vangoo.mysteries.pathways.tyrant

import kotlin.math.roundToInt
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.effect.EyeGlow
import me.vangoo.mysteries.effect.Eyes
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.TyrantShape
import me.vangoo.mysteries.pathways.tyrant.abilities.SailorBody
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentSyncPredicate
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.fabric.api.event.player.AttackEntityCallback
import net.fabricmc.fabric.api.event.player.UseItemCallback
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.ItemUseAnimation
import java.util.UUID

/**
 * The anger of a Folk of Rage (Tyrant, Seq. 8). It grows by itself with every wound given, and twice as fast with every wound
 * taken, from the first blow of a fight on: no key has to be pressed for it. Left in peace it goes. How much of it there is
 * nobody is told in numbers: the body shows it to everybody ([Temper]). `Wrath` lets all of it out at once.
 */
object Anger {

    /**
     * What a body shows of its anger: [stage] 0..3, whether it is let out ([raging]), whether the next blow is a crushing one
     * ([charged]), and [part], 0 → 1: how far it is to the next stage, or, let out, how much of it is left.
     */
    @JvmInline
    value class Temper(val bits: Int) {
        constructor(stage: Int, raging: Boolean, charged: Boolean, part: Float) : this(stage or (if (raging) 4 else 0) or (if (charged) 8 else 0) or ((part.coerceIn(0f, 1f) * PARTS).roundToInt() shl 4))

        val stage: Int get() = bits and 3
        val raging: Boolean get() = bits and 4 != 0
        val charged: Boolean get() = bits and 8 != 0
        val part: Float get() = (bits shr 4) / PARTS

        private companion object { const val PARTS = 15f }
    }

    private val TEMPER: AttachmentType<Int> by lazy {
        AttachmentRegistry.create(modId("temper")) { it.syncWith(ByteBufCodecs.VAR_INT, AttachmentSyncPredicate.all()) }
    }

    private class Heat(var much: Float, var fed: Long)

    /** Anger that has been let out: which blow in a row this one is, and whether a crushing one has just been struck. */
    class Rage internal constructor(val stage: Int) {
        private var landed = 0
        internal var charged = stage == STAGES.size
            private set
        private var struck = false
        /** How much of its time is left, 1 → 0. */
        var left = 1f

        internal fun land(full: Boolean) {
            if (charged) return release()
            if (full && ++landed == BEFORE_CRUSHING) charged = true
        }

        internal fun release() {
            if (!charged) return
            charged = false
            landed = 0
            struck = true
        }

        /** Once for every crushing blow. */
        fun strikes(): Boolean = struck.also { struck = false }
    }

    private val heats = HashMap<UUID, Heat>()
    private val rages = HashMap<UUID, Rage>()

    /** When a Storm Heart may strike again. */
    private val rested = HashMap<UUID, Long>()

    fun install() {
        TEMPER
        ServerLivingEntityEvents.AFTER_DAMAGE.register { victim, source, _, taken, _ ->
            if (taken > 0f && victim is ServerPlayer) storm(victim)
            val foe = source.entity as? LivingEntity
            if (taken > 0f && foe != null && foe !== victim) {
                feed(victim, taken * WOUNDED)
                feed(foe, taken)
            }
        }
        // A killing blow is told of here only.
        ServerLivingEntityEvents.AFTER_DEATH.register { victim, source ->
            heats.remove(victim.uuid)
            (source.entity as? LivingEntity)?.let { if (it !== victim) feed(it, FELLED) }
        }
        AttackEntityCallback.EVENT.register { player, _, _, target, _ ->
            if (player is ServerPlayer && target is LivingEntity && !player.isSpectator && !Restraints.isRestrained(player)) rages[player.uuid]?.let {
                // Blows rained down without a swing behind them are no blows.
                it.land(player.getAttackStrengthScale(0.5f) > FULL_SWING)
                show(player)
            }
            InteractionResult.PASS
        }
        // The client refuses by itself, or it would begin a meal that the server knows nothing of.
        UseItemCallback.EVENT.register { player, _, hand -> if (player is ServerPlayer && tooFine(player, player.getItemInHand(hand))) InteractionResult.FAIL else InteractionResult.PASS }
        ServerPlayConnectionEvents.DISCONNECT.register { handler, _ -> heats.remove(handler.player.uuid) }
        ServerTickEvents.END_SERVER_TICK.register(::tick)
    }

    fun reset() {
        heats.clear()
        rages.clear()
        rested.clear()
    }

    fun of(body: Entity): Temper = Temper(body.getAttached(TEMPER) ?: 0)

    /** Whether [body] has an anger of its own; without it `Wrath` is a copy of somebody else's. */
    fun grows(body: Entity): Boolean = (SailorBody.of(body) ?: 9) <= 8

    /** Hands in a rage hold no shield, no spoon and no flask. */
    fun tooFine(body: LivingEntity, thing: ItemStack): Boolean = of(body).raging && thing.useAnimation in FINE

    /** For a power that wants a steady hand: why it does not come now, or `null`. */
    fun unsteady(caster: Entity): AbilityOutcome.Failed? = if (of(caster).raging) AbilityOutcome.failed(UNSTEADY) else null

    /** [player] strikes at nothing alive: a crushing blow does not need anybody within reach of the hand. */
    fun swing(player: ServerPlayer) {
        if (player.isSpectator || Restraints.isRestrained(player)) return
        rages[player.uuid]?.release()
        show(player)
    }

    /** All the anger is out: from here on it is a [Rage] of that [stage], until [settle]. */
    fun unleash(player: ServerPlayer, stage: Int): Rage {
        heats.remove(player.uuid)
        val rage = Rage(stage)
        rages[player.uuid] = rage
        if (player.isUsingItem && player.useItem.useAnimation in FINE) player.stopUsingItem()
        show(player)
        return rage
    }

    /** The rage is over. `false`: it was over already, or another has taken its place. */
    fun settle(owner: UUID, rage: Rage, player: ServerPlayer?): Boolean {
        if (rages[owner] !== rage) return false
        rages.remove(owner)
        player?.let(::show)
        return true
    }

    internal fun feed(body: LivingEntity, much: Float) {
        if (body !is ServerPlayer || body.uuid in rages || !body.isAlive || !grows(body)) return
        val heat = heats.getOrPut(body.uuid) { Heat(0f, 0) }
        val was = stage(heat.much)
        heat.much = (heat.much + much).coerceAtMost(STAGES.last() + SPARE)
        heat.fed = body.level().server.tickCount.toLong()
        val now = stage(heat.much)
        if (now > was) sound(body, ModSounds.ANGER_RISES, 0.5f + 0.2f * now, 0.8f + 0.12f * now)
        show(body)
    }

    /** All at once it is at least as high as [stage]. */
    internal fun raise(player: ServerPlayer, stage: Int) {
        val lacks = STAGES[stage - 1] - (heats[player.uuid]?.much ?: 0f)
        if (lacks > 0f) feed(player, lacks) else heats[player.uuid]?.fed = player.level().server.tickCount.toLong()
    }

    /** The Storm Heart of an Ocean Songster (Seq. 5): a blow that leaves little of them raises all their anger, once a minute. */
    private fun storm(player: ServerPlayer) {
        if ((SailorBody.of(player) ?: 9) > 5 || player.uuid in rages || !player.isAlive || player.health >= player.maxHealth * LITTLE) return
        val now = player.level().server.tickCount.toLong()
        if (now < (rested[player.uuid] ?: 0L)) return
        rested[player.uuid] = now + STORM_REST
        raise(player, STAGES.size)
        ModChannels.WORLD_EFFECT.sendTo(PlayerLookup.tracking(player) + player, TyrantShape.Heart(player.id))
        sound(player, ModSounds.STORM_HEART, 1.2f, 1f)
    }

    private fun stage(much: Float): Int = STAGES.count { much >= it }

    private fun temper(much: Float): Temper = stage(much).let { stage ->
        val from = if (stage == 0) 0f else STAGES[stage - 1]
        Temper(stage, raging = false, charged = false, part = if (stage == STAGES.size) 1f else (much - from) / (STAGES[stage] - from))
    }

    private fun show(player: ServerPlayer) {
        val rage = rages[player.uuid]
        show(player, if (rage != null) Temper(rage.stage, true, rage.charged, rage.left) else temper(heats[player.uuid]?.much ?: 0f))
    }

    /** [body] shows [temper] to everybody. A creature's is only what it shows: nothing gathers it in its blood. */
    internal fun show(body: LivingEntity, temper: Temper) {
        if (of(body) != temper) if (temper.bits == 0) body.removeAttached(TEMPER) else body.setAttached(TEMPER, temper.bits)
        val lit = body.getAttached(Eyes.GLOW)
        if (temper.raging || temper.stage == STAGES.size) { if (lit == null || lit == EyeGlow.SEA) Eyes.light(body, EyeGlow.FURY) } else if (lit == EyeGlow.FURY) Eyes.dim(body)
    }

    private fun tick(server: MinecraftServer) {
        if (heats.isEmpty() && rages.isEmpty()) return
        val now = server.tickCount.toLong()
        val gone = ArrayList<UUID>()
        for ((id, heat) in heats) {
            val player = server.playerList.getPlayer(id)
            if (now - heat.fed > PEACE) heat.much -= COOLS
            if (player == null || heat.much <= 0f || !grows(player)) gone += id
        }
        for (id in gone) heats.remove(id)
        for (id in heats.keys + rages.keys + gone) server.playerList.getPlayer(id)?.let { player ->
            show(player)
            val temper = of(player)
            // Heard close by, and by the one whose heart it is.
            if (temper.stage == STAGES.size || temper.raging) if (now % (if (temper.raging) 14 else 22) == 0L) sound(player, ModSounds.ANGER_HEART, 0.55f, if (temper.raging) 1.15f else 1f)
        }
    }

    private fun sound(at: ServerPlayer, sound: SoundEvent, volume: Float, pitch: Float) = at.level().playSound(null, at.x, at.y + 1, at.z, sound, SoundSource.PLAYERS, volume, pitch)

    const val UNSTEADY = "Лють не дає рукам тонкої роботи"

    /** Wounds, in health, given or (doubled) taken: two or three good blows, five, eight. */
    private val STAGES = listOf(14f, 30f, 50f)
    private const val SPARE = 5f
    private const val WOUNDED = 2f
    private const val FELLED = 5f

    /** Ticks without a wound either way before it begins to go, and how much of it goes in one. */
    private const val PEACE = 200
    private const val COOLS = 0.15f
    private const val FULL_SWING = 0.8f

    /** The share of health under which the heart strikes, and the ticks it rests for then. */
    const val LITTLE = 0.4f
    private const val STORM_REST = 1200L

    /** How many blows land before a crushing one. */
    private const val BEFORE_CRUSHING = 2
    private val FINE = setOf(ItemUseAnimation.EAT, ItemUseAnimation.DRINK, ItemUseAnimation.BLOCK)
}
