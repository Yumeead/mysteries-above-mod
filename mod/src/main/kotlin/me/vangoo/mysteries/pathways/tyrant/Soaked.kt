package me.vangoo.mysteries.pathways.tyrant

import me.vangoo.mysteries.ability.Potency
import me.vangoo.mysteries.modId
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentSyncPredicate
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.server.MinecraftServer
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import java.util.UUID

/**
 * Who is wet: the one rule that ties the Tyrant's water, wind and lightning together. Any water does it, a power's, the rain,
 * the sea; it stays for [TICKS] after the last drop. No fire keeps on a wet body, and lightning strikes it harder.
 */
object Soaked {

    /** Synced to everybody: water runs off a wet body for all to see. */
    val WET: AttachmentType<Boolean> by lazy {
        AttachmentRegistry.create(modId("soaked")) { it.syncWith(ByteBufCodecs.BOOL, AttachmentSyncPredicate.all()) }
    }

    const val TICKS = 200

    /** How much harder lightning strikes a wet body. */
    const val CONDUCTS = 1.5

    private class Wet(val body: LivingEntity, var until: Long)

    private val wet = HashMap<UUID, Wet>()

    fun install() {
        WET
        ServerTickEvents.END_SERVER_TICK.register(::dry)
    }

    fun reset() = wet.clear()

    fun soak(body: LivingEntity, ticks: Int = TICKS) {
        val until = (body.level().server ?: return).tickCount.toLong() + Potency.ticks(ticks, body)
        val was = wet[body.uuid]?.takeIf { it.body === body }
        if (was != null) was.until = maxOf(was.until, until) else wet[body.uuid] = Wet(body, until)
        body.setAttached(WET, true)
        body.clearFire()
    }

    fun isWet(body: Entity): Boolean = body.isInWaterOrRain || body.getAttached(WET) == true

    /**
     * Whoever near [caster] is in water or rain now will be wet for a while after it. Nobody but a Tyrant asks about it, so
     * only what is round one is looked at.
     */
    fun nature(caster: LivingEntity) {
        for (body in caster.level().getEntitiesOfClass(LivingEntity::class.java, caster.boundingBox.inflate(REACH)) { it.isInWaterOrRain }) soak(body)
    }

    private fun dry(server: MinecraftServer) {
        if (wet.isEmpty()) return
        val now = server.tickCount.toLong()
        wet.values.removeIf {
            val over = it.body.isRemoved || !it.body.isAlive || now >= it.until
            if (over) it.body.removeAttached(WET) else if (it.body.isOnFire) it.body.clearFire()
            over
        }
    }

    private const val REACH = 32.0
}
