package me.vangoo.mysteries.world

import me.vangoo.mysteries.modId
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.Level
import net.minecraft.world.phys.Vec3

/**
 * The **spirit world** — the first of the mod's worlds beyond the three vanilla ones.
 *
 * A white, soundless mirror of the real world: the same coordinate grid, but without a single
 * one of its blocks. The Traveller enters through a door, crosses the white plain on foot and
 * leaves wherever they chose — and leaves **at the very same X/Z** they would be looking at
 * standing here.
 *
 * ## A world is data, not code
 *
 * Everything it is lies in `data/mysteries_above/`: `dimension_type` (white haze, an eternal
 * noon, `coordinate_scale: 1.0` — the same grid), `dimension` (the generator and the biome),
 * `worldgen/noise_settings` (calcite under a snow crust, the surface waving ±4 blocks around
 * y = 64) and `worldgen/biome` (no features, no spawns). Taking the body in and giving it back is
 * [Otherworlds]'s, shared with the Underworld and the Mind World.
 *
 * ## A 1-to-1 ratio — in X and Z, not in Y
 *
 * The vertical is deliberately not mirrored: a real cave at y = -40 would be emptiness under the
 * white world's floor. The player lands on the white surface at the same X/Z and gets a new Y —
 * and gets it anew again on the way out.
 */
object SpiritWorld {

    val LEVEL: ResourceKey<Level> = ResourceKey.create(Registries.DIMENSION, modId("spirit_world"))

    fun of(server: MinecraftServer): ServerLevel? = server.getLevel(LEVEL)

    fun holds(player: ServerPlayer): Boolean = player.level().dimension() == LEVEL

    /** Takes the player into the white: the same X/Z, the surface instead of the height, a weightless body. */
    fun enter(player: ServerPlayer, spirit: ServerLevel) =
        Otherworlds.enter(player, spirit, Vec3(player.x, Otherworlds.surface(spirit, player.x, player.z), player.z), weightless = true)

    /** Takes the player back to [home] — again to the same X/Z, in their own mode and their own weight. */
    fun leave(player: ServerPlayer, home: ServerLevel) {
        Otherworlds.leave(player, home, Vec3(player.x, Otherworlds.surface(home, player.x, player.z), player.z))
    }

    fun install() = Otherworlds.register(LEVEL)
}
