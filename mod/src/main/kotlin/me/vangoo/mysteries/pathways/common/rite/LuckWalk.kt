package me.vangoo.mysteries.pathways.common.rite

import me.vangoo.mysteries.ability.PendingCast
import me.vangoo.mysteries.ability.SessionScope
import me.vangoo.mysteries.ability.context.Fizzle
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.worldText
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.chat.Component
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.atan2

/**
 * The rite that needs no altar (Klein's own): bread in the four corners of a square, and a walk round them against the sun,
 * a line of the incantation at each. A gray wisp rises over the corner one is to go to.
 */
internal class LuckWalk(private val corners: List<ItemEntity>, private val strong: Boolean, private val pending: PendingCast) {

    suspend fun run(scope: SessionScope) {
        var next = 0
        var left = PATIENCE
        while (next < corners.size) {
            val player = scope.owner ?: return
            val level = player.level()
            if (corners.any { !it.isAlive }) return off(player, "Хліб забрано")
            if (--left <= 0 || player.position().distanceTo(corners[next].position()) > AWAY) return off(player, "Коло не пройдено")
            corners.forEach { it.setPickUpDelay(20) }
            val at = corners.indexOfFirst { near(player, it) }
            // A corner already passed may be stood on; one ahead of its turn may not.
            if (at > next) return off(player, "Не той кут")
            if (at == next) {
                val spot = corners[next].position()
                worldText(AbilityServices.scheduling, level, spot.add(0.0, 1.5, 0.0), Component.literal(Prayers.LUCK[next]), 50, 8)
                level.playSound(null, spot.x, spot.y, spot.z, ModSounds.RITE_LUCK, SoundSource.PLAYERS, 0.8f, 0.8f + next * 0.12f)
                level.sendParticles(ParticleTypes.WHITE_SMOKE, spot.x, spot.y + 0.4, spot.z, 14, 0.15, 0.3, 0.15, 0.01)
                next++
                left = PATIENCE
            } else if (left % 4 == 0) {
                val spot = corners[next].position()
                level.sendParticles(ParticleTypes.WHITE_SMOKE, spot.x, spot.y + 0.3, spot.z, 0, 0.0, 0.35, 0.0, 0.12)
            }
            scope.waitTicks(1)
        }
        val player = scope.owner ?: return
        pending.complete()
        // The bread stays where it lay, gray and dry: nobody will want it, so it goes.
        corners.forEach { bread ->
            player.level().sendParticles(ParticleTypes.ASH, bread.x, bread.y + 0.2, bread.z, 20, 0.15, 0.1, 0.15, 0.0)
            if (bread.item.count > 1) bread.item = bread.item.copyWithCount(bread.item.count - 1) else bread.discard()
        }
        RiteGifts.bless(player, strong)
    }

    private fun near(player: ServerPlayer, corner: ItemEntity): Boolean =
        player.position().subtract(corner.position()).let { it.x * it.x + it.z * it.z } < REACH * REACH

    private fun off(player: ServerPlayer, why: String) = AbilityServices.messaging.hint(player, Component.literal(why), Fizzle.SPARK)

    companion object {
        private const val REACH = 0.9
        private const val AWAY = 16.0
        private const val PATIENCE = 300
        private const val SQUARE = 18.0

        /** Four pieces of bread that stand as a square about their middle, against the sun from the one nearest to [from]; or `null`. */
        fun square(level: ServerLevel, breads: List<String>, from: Vec3): List<ItemEntity>? {
            // Wider than an altar: one begins at a corner, and the far one is a whole square away.
            val laid = level.getEntitiesOfClass(ItemEntity::class.java, AABB.ofSize(from, SQUARE, 4.0, SQUARE)) { BuiltInRegistries.ITEM.getKey(it.item.item).path in breads }
            if (laid.size != 4) return null
            val middle = laid.fold(Vec3.ZERO) { sum, it -> sum.add(it.position()) }.scale(0.25)
            fun angle(it: ItemEntity) = atan2(-(it.z - middle.z), it.x - middle.x)
            val round = laid.sortedBy(::angle)
            if (laid.any { it.position().distanceTo(middle) < 1.0 }) return null
            for (i in 0..3) {
                val gap = (angle(round[(i + 1) % 4]) - angle(round[i]) + 2 * PI) % (2 * PI)
                if (gap !in PI / 4..PI * 0.75) return null
            }
            val first = round.indices.minBy { round[it].position().distanceToSqr(from) }
            return List(4) { round[(first + it) % 4] }
        }
    }
}
