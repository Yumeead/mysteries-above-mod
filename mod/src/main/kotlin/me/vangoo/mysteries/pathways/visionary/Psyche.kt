package me.vangoo.mysteries.pathways.visionary

import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.modId
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentSyncPredicate
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.fabric.api.event.player.UseItemCallback
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.network.codec.StreamCodec
import net.minecraft.server.MinecraftServer
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import java.util.EnumMap
import java.util.UUID

/**
 * What a Visionary has done to a mind, for as long as it lasts: a frenzy, the awe of the dragon, a cue planted, the
 * clarity one keeps on oneself. One registry, so that Appeasement — which works on the mind, not the body — takes all of
 * it away in one call, and Body Language can tell that something is hidden.
 *
 * Every power that reacts to a mark (the frenzied take more damage, the cued will not strike) asks [has] when it fires,
 * so clearing a mark here is the whole of undoing it: no subscription needs to be found and cancelled.
 *
 * A mark may bend its body's own input ([Sway]): the frenzied cannot crouch, the panicked cannot walk at the dragon, the
 * cued walk where they were told for as long as they do not resist. That much is synced to the body's own client alone.
 */
object Psyche {

    /** [TRANCE] is a battle hypnosis: a short false order of the world, which a mind soon sees through. */
    enum class Mark { FRENZY, AWE, CUE, CLARITY, TRANCE }

    /**
     * How a body's own client bends its input: no crouching, no step towards [entity], a walk to [at] it does not resist,
     * or a walk after [entity] that keeps a few blocks behind it.
     */
    data class Sway(val kind: Kind, val entity: Int = -1, val at: BlockPos = BlockPos.ZERO) {
        enum class Kind { FRENZY, AVOID, WALK, FOLLOW }

        companion object {
            val CODEC: StreamCodec<RegistryFriendlyByteBuf, Sway> = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, { it.kind.ordinal },
                ByteBufCodecs.VAR_INT, Sway::entity,
                BlockPos.STREAM_CODEC, Sway::at,
            ) { kind, entity, at -> Sway(Kind.entries[kind.coerceIn(0, Kind.entries.lastIndex)], entity, at) }
        }
    }

    /** Synced to the body's own client alone: only it bends its own keys. */
    val SWAY: AttachmentType<Sway> by lazy {
        AttachmentRegistry.create(modId("mind_sway")) { it.syncWith(Sway.CODEC, AttachmentSyncPredicate.targetOnly()) }
    }

    private class Held(val body: LivingEntity) {
        val until = EnumMap<Mark, Long>(Mark::class.java)
        val sways = EnumMap<Mark, Sway>(Mark::class.java)
        val by = EnumMap<Mark, UUID>(Mark::class.java)
        val ends = EnumMap<Mark, () -> Unit>(Mark::class.java)
    }

    private val held = HashMap<UUID, Held>()

    fun install() {
        SWAY
        ServerTickEvents.END_SERVER_TICK.register(::sweep)
        ServerLivingEntityEvents.AFTER_DEATH.register { entity, _ -> forget(entity) }
        ServerPlayConnectionEvents.DISCONNECT.register { handler, _ -> forget(handler.player) }
        // Both sides: a frenzied mind does not think to cover itself. The client refuses before the shield goes up.
        UseItemCallback.EVENT.register { player, _, hand ->
            val frenzied = player.getAttached(SWAY)?.kind == Sway.Kind.FRENZY || has(player, Mark.FRENZY)
            if (frenzied && player.getItemInHand(hand).has(DataComponents.BLOCKS_ATTACKS)) InteractionResult.FAIL else InteractionResult.PASS
        }
    }

    /**
     * Marks [body] with [mark] for [ticks] from now, planted by [by]; [sway] bends its own input for as long. [onEnd] undoes
     * whatever the mark did to the world, once, however it ends: run out, cured, replaced by a new [mark], or the body gone.
     */
    fun mark(body: LivingEntity, mark: Mark, ticks: Int, by: UUID? = null, sway: Sway? = null, onEnd: (() -> Unit)? = null) {
        val server = body.level().server ?: return
        val entry = held[body.uuid]?.takeIf { it.body === body } ?: Held(body).also { held[body.uuid] = it }
        entry.ends.remove(mark)?.invoke()
        if (onEnd != null) entry.ends[mark] = onEnd
        entry.until[mark] = server.tickCount.toLong() + ticks
        if (by != null) entry.by[mark] = by else entry.by.remove(mark)
        if (sway != null) entry.sways[mark] = sway else entry.sways.remove(mark)
        if (mark == Mark.FRENZY && body.isBlocking) body.stopUsingItem()
        resync(entry)
    }

    fun has(body: Entity, mark: Mark): Boolean {
        val entry = held[body.uuid] ?: return false
        val until = entry.until[mark] ?: return false
        return until > (body.level().server?.tickCount?.toLong() ?: return false)
    }

    /** Who planted [mark] on [body], if anyone did and it is still there. */
    fun by(body: Entity, mark: Mark): UUID? = if (has(body, mark)) held[body.uuid]?.by?.get(mark) else null

    fun remove(body: Entity, mark: Mark) {
        val entry = held[body.uuid] ?: return
        if (mark == Mark.AWE && entry.until.containsKey(Mark.AWE)) Restraints.release(body)
        entry.ends.remove(mark)?.invoke()
        entry.until.remove(mark)
        entry.sways.remove(mark)
        entry.by.remove(mark)
        resync(entry)
        if (entry.until.isEmpty()) held.remove(body.uuid)
    }

    /**
     * Takes from [body] everything a Visionary set in its mind except the clarity it keeps itself; `true` if there was
     * anything to take. Appeasement's whole cure.
     */
    fun cure(body: Entity): Boolean {
        val marks = held[body.uuid]?.until?.keys?.filter { it != Mark.CLARITY && has(body, it) }.orEmpty()
        marks.forEach { remove(body, it) }
        return marks.isNotEmpty()
    }

    private fun forget(body: Entity) {
        held.remove(body.uuid)?.ends?.values?.forEach { it() }
        body.removeAttached(SWAY)
    }

    private fun resync(entry: Held) {
        val sway = entry.sways.entries.firstOrNull { (mark, _) -> entry.until.containsKey(mark) }?.value
        if (sway == null) entry.body.removeAttached(SWAY) else if (entry.body.getAttached(SWAY) != sway) entry.body.setAttached(SWAY, sway)
    }

    private fun sweep(server: MinecraftServer) {
        if (held.isEmpty()) return
        val now = server.tickCount.toLong()
        for (entry in held.values.toList()) {
            if (entry.body.isRemoved) {
                forget(entry.body)
                continue
            }
            entry.until.filterValues { it <= now }.keys.forEach { remove(entry.body, it) }
        }
    }
}
