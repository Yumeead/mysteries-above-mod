package me.vangoo.mysteries.world

import me.vangoo.mysteries.entity.SpiritDwellers
import me.vangoo.mysteries.modId
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.level.Level
import net.minecraft.world.phys.Vec3

/**
 * The **Spirit World** (Door plan, §4): a sea of living colour with no ground, no sky and no direction, the real world's
 * own X and Z laid over it. The Traveller enters through a door, flies, and leaves wherever they have got to.
 *
 * ## A world is data, not code
 *
 * What it is lies in `data/mysteries_above/`: an empty dimension 512 high with a skylight (without one a shader pack
 * draws an island's underside black), and one rare structure, the castle. What it looks like is the client's
 * (`post/spirit_sea`), who lives in it is [SpiritDwellers]', what one steers by is [SpiritBearings]'. Taking the body in and
 * giving it back is [Otherworlds]', shared with the Underworld and the Mind World.
 *
 * The dimension is called `spirit_sea` because `spirit_world` was the white plain of the first port: its chunks still lie
 * in old saves under that name, and nothing looks at them any more.
 *
 * ## A 1-to-1 ratio — in X and Z, not in Y
 *
 * Height means nothing here: one enters at [HEIGHT] and is given the ground's own height on the way out.
 */
object SpiritWorld {

    val LEVEL: ResourceKey<Level> = ResourceKey.create(Registries.DIMENSION, modId("spirit_sea"))

    /** Where one enters, and the middle of everything there is to see. */
    const val HEIGHT = 400.0

    /** Past these the sea gently turns one back: further on there is nothing, not even blocks. */
    const val DEPTHS = 330.0
    const val HEIGHTS = 465.0

    fun of(server: MinecraftServer): ServerLevel? = server.getLevel(LEVEL)

    fun holds(player: ServerPlayer): Boolean = player.level().dimension() == LEVEL

    /** Takes the player into the sea at the same X/Z, weightless and already afloat: there is nothing to stand on. */
    fun enter(player: ServerPlayer, spirit: ServerLevel) {
        Otherworlds.enter(player, spirit, Vec3(player.x, clear(spirit, player.x, player.z), player.z), weightless = true)
        keepAfloat(player)
    }

    /** Takes the player back to [home] — again to the same X/Z, in their own mode and their own weight. */
    fun leave(player: ServerPlayer, home: ServerLevel) {
        Otherworlds.leave(player, home, Vec3(player.x, Otherworlds.surface(home, player.x, player.z), player.z))
        // Only the sight this world lent: a longer one is the player's own.
        player.getEffect(MobEffects.NIGHT_VISION)?.let { if (it.isAmbient && it.duration in 0..SIGHT_TICKS) player.removeEffect(MobEffects.NIGHT_VISION) }
    }

    /** The first height from [HEIGHT] up with room for a body: the castle may stand right here. */
    private fun clear(spirit: ServerLevel, x: Double, z: Double): Double {
        val at = BlockPos.containing(x, HEIGHT, z).mutable()
        while (at.y < spirit.maxY - 2 && !(spirit.getBlockState(at).isAir && spirit.getBlockState(at.above()).isAir)) at.move(0, 1, 0)
        return at.y.toDouble()
    }

    fun install() {
        Otherworlds.register(LEVEL)
        ServerTickEvents.END_SERVER_TICK.register { server ->
            val spirit = of(server) ?: return@register
            // Even when nobody is there: that is how it learns the last one has left.
            SpiritBearings.tick(server, spirit)
            for (player in spirit.players()) if (!player.isSpectator) {
                keepAfloat(player)
                // Whoever is here flies by the wheel, called along or not; what has hold of them slows them.
                Otherworlds.drift(player, held = player.uuid in SpiritDwellers.held)
            }
            SpiritDwellers.tick(spirit)
        }
        ServerLifecycleEvents.SERVER_STOPPED.register { SpiritBearings.reset(); SpiritDwellers.reset() }
    }

    /** The world's own rules for a body in it: it cannot fall, cannot leave the sea by its height, and sees. */
    private fun keepAfloat(player: ServerPlayer) {
        if (!player.abilities.flying && player.abilities.mayfly) {
            player.abilities.flying = true
            player.onUpdateAbilities()
        }
        val off = if (player.y < DEPTHS) DEPTHS - player.y else if (player.y > HEIGHTS) HEIGHTS - player.y else 0.0
        if (off != 0.0) {
            player.deltaMovement = Vec3(0.0, (off * RETURN).coerceIn(-RETURN_SPEED, RETURN_SPEED), 0.0)
            player.hurtMarked = true
        }
        // Under a shader pack nothing but night vision keeps an island's shaded side from going black.
        val sight = player.getEffect(MobEffects.NIGHT_VISION)
        if (sight == null || sight.duration in 0..SIGHT_TICKS / 2 + 1) {
            player.addEffect(MobEffectInstance(MobEffects.NIGHT_VISION, SIGHT_TICKS, 0, true, false, false))
        }
    }

    private const val RETURN = 0.05
    private const val RETURN_SPEED = 0.6

    /** Longer than the last ten seconds of the effect, in which vanilla makes it flicker. */
    private const val SIGHT_TICKS = 500
}
