package me.vangoo.mysteries.ability

import me.vangoo.mysteries.modId
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentSyncPredicate
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.fabric.api.event.player.AttackBlockCallback
import net.fabricmc.fabric.api.event.player.AttackEntityCallback
import net.fabricmc.fabric.api.event.player.UseBlockCallback
import net.fabricmc.fabric.api.event.player.UseEntityCallback
import net.fabricmc.fabric.api.event.player.UseItemCallback
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.server.MinecraftServer
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.ai.attributes.AttributeModifier
import net.minecraft.world.entity.ai.attributes.Attributes
import java.util.EnumMap
import java.util.UUID

/**
 * One limb that will not obey, for a moment: the small sister of [Restraints], which takes the whole body. Hands strike and
 * use nothing; legs neither run nor jump, but walk. Everything else about the body stays its own.
 */
object Numbness {

    enum class Limb { HANDS, LEGS }

    /** Bits of the numb [Limb]s, synced to the player they belong to: their client must refuse its own keys. */
    private val NUMB: AttachmentType<Int> by lazy {
        AttachmentRegistry.create(modId("numb")) { it.syncWith(ByteBufCodecs.VAR_INT, AttachmentSyncPredicate.targetOnly()) }
    }

    private class Numbed(val body: LivingEntity) { val until = EnumMap<Limb, Long>(Limb::class.java) }

    private val numbed = HashMap<UUID, Numbed>()
    private val LEAP = modifierId("numbness", "jump")
    private val STRIDE = modifierId("numbness", "stride")

    fun install() {
        NUMB
        ServerTickEvents.END_SERVER_TICK.register(::enforce)
        ServerLivingEntityEvents.ALLOW_DAMAGE.register { _, source, _ -> source.directEntity?.let { !isNumb(it, Limb.HANDS) } ?: true }
        fun refuse(body: Entity): InteractionResult = if (isNumb(body, Limb.HANDS)) InteractionResult.FAIL else InteractionResult.PASS
        UseItemCallback.EVENT.register { player, _, _ -> refuse(player) }
        UseBlockCallback.EVENT.register { player, _, _, _ -> refuse(player) }
        UseEntityCallback.EVENT.register { player, _, _, _, _ -> refuse(player) }
        AttackEntityCallback.EVENT.register { player, _, _, _, _ -> refuse(player) }
        AttackBlockCallback.EVENT.register { player, _, _, _, _ -> refuse(player) }
    }

    fun strike(body: LivingEntity, limb: Limb, ticks: Int) {
        val now = body.level().server?.tickCount?.toLong() ?: return
        val held = numbed[body.uuid]?.takeIf { it.body === body } ?: Numbed(body).also { numbed[body.uuid] = it }
        held.until.merge(limb, now + Potency.ticks(ticks, body), ::maxOf)
        body.setAttached(NUMB, bits(held))
        if (limb == Limb.HANDS) return body.stopUsingItem()
        body.isSprinting = false
        body.grantAttribute(Attributes.JUMP_STRENGTH, LEAP, -1.0, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL)
        // A beast never sprints: its walk is what it runs at.
        if (body is Mob) body.grantAttribute(Attributes.MOVEMENT_SPEED, STRIDE, -0.6, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL)
    }

    @JvmStatic
    fun isNumb(body: Entity, limb: Limb): Boolean = (body.getAttached(NUMB) ?: 0) and (1 shl limb.ordinal) != 0

    private fun bits(of: Numbed): Int = of.until.keys.fold(0) { all, limb -> all or (1 shl limb.ordinal) }

    private fun enforce(server: MinecraftServer) {
        if (numbed.isEmpty()) return
        val now = server.tickCount.toLong()
        numbed.values.removeIf { held ->
            val body = held.body
            val over = body.isRemoved || !body.isAlive
            if (held.until.values.removeIf { over || now >= it }) {
                if (held.until.isEmpty()) body.removeAttached(NUMB) else body.setAttached(NUMB, bits(held))
                if (Limb.LEGS !in held.until) {
                    body.revokeAttribute(Attributes.JUMP_STRENGTH, LEAP)
                    if (body is Mob) body.revokeAttribute(Attributes.MOVEMENT_SPEED, STRIDE)
                }
            }
            // A bow is drawn again the moment it is let go of.
            if (Limb.HANDS in held.until && body.isUsingItem) body.stopUsingItem()
            if (Limb.LEGS in held.until) body.isSprinting = false
            held.until.isEmpty()
        }
    }
}
