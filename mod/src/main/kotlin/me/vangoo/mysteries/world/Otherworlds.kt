package me.vangoo.mysteries.world

import com.mojang.serialization.Codec
import com.mojang.serialization.codecs.RecordCodecBuilder
import me.vangoo.mysteries.modId
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.Registries
import net.minecraft.resources.Identifier
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.GameType
import net.minecraft.world.level.Level
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.phys.Vec3
import java.util.Optional
import kotlin.math.floor

/**
 * What the mod's three worlds beyond the vanilla ones share: the Spirit World (Door), the Underworld (Death) and the
 * Mind World (Visionary) all take a body away from where it stood and must give it back, whatever happens meanwhile.
 *
 * ## Coming back survives anything
 *
 * Where to return lies on the player as a persistent attachment from the moment they leave: the dimension, the spot
 * and — for a weightless body — the game mode to give back. A player who logs out on the far side, or a server that
 * crashes with them there, finds them back where they were taken from on the next join ([install]). Dying there needs
 * nothing: the attachment is not copied onto the respawned body.
 */
object Otherworlds {

    private data class Home(val dimension: Identifier, val x: Double, val y: Double, val z: Double, val mode: Optional<GameType>)

    private val HOME_CODEC: Codec<Home> = RecordCodecBuilder.create { row ->
        row.group(
            Identifier.CODEC.fieldOf("dimension").forGetter(Home::dimension),
            Codec.DOUBLE.fieldOf("x").forGetter(Home::x),
            Codec.DOUBLE.fieldOf("y").forGetter(Home::y),
            Codec.DOUBLE.fieldOf("z").forGetter(Home::z),
            GameType.CODEC.optionalFieldOf("mode").forGetter(Home::mode),
        ).apply(row, ::Home)
    }

    /** Lazy: Fabric registers attachments through a mixin, and unit tests have none. */
    private val HOME: AttachmentType<Home> by lazy {
        AttachmentRegistry.create(modId("otherworld_home")) { it.persistent(HOME_CODEC) }
    }

    /** The worlds this keeps: a player found in one with a home to go to is brought back on join. */
    private val worlds = HashSet<ResourceKey<Level>>()

    fun register(world: ResourceKey<Level>) {
        worlds += world
    }

    /** [player] is away from home in one of the worlds beyond. */
    fun isAway(player: ServerPlayer): Boolean = player.hasAttached(HOME)

    /** The world [player] left and the spot in it they left from; `null` — they are at home. */
    fun homeOf(player: ServerPlayer): Pair<ResourceKey<Level>, Vec3>? = player.getAttached(HOME)?.let {
        ResourceKey.create(Registries.DIMENSION, it.dimension) to Vec3(it.x, it.y, it.z)
    }

    /**
     * Takes [player] into [into] at [at]. The first step out remembers home; a step from one far world into another
     * keeps the first home. A [weightless] body flies in adventure mode: a spirit body holds no tool and builds no walls.
     *
     * ⚠ `setGameMode` **resets** the abilities for the new mode (`GameType.updatePlayerAbilities`), so flight is granted
     * after it, not before.
     */
    fun enter(player: ServerPlayer, into: ServerLevel, at: Vec3, weightless: Boolean) {
        if (!player.hasAttached(HOME)) {
            val mode = if (weightless) Optional.of(player.gameMode()) else Optional.empty()
            player.setAttached(HOME, Home(player.level().dimension().identifier(), player.x, player.y, player.z, mode))
        }
        place(player, into, at)
        if (!weightless) return
        player.setGameMode(GameType.ADVENTURE)
        player.abilities.mayfly = true
        player.abilities.setFlyingSpeed(flySpeed(DEFAULT_NOTCH))
        player.onUpdateAbilities()
    }

    /**
     * Brings [player] home: into [into] at [at] when given, otherwise back to the very spot they left from (or to the
     * world spawn if that world is gone). `false` — they were not away.
     */
    fun leave(player: ServerPlayer, into: ServerLevel? = null, at: Vec3? = null): Boolean {
        val home = player.removeAttached(HOME) ?: return false
        val server = player.level().server
        val level = into ?: server.getLevel(ResourceKey.create(Registries.DIMENSION, home.dimension)) ?: server.overworld()
        place(player, level, at ?: Vec3(home.x, home.y, home.z))
        home.mode.ifPresent { mode ->
            player.setGameMode(mode)
            player.abilities.flying = false
            player.abilities.setFlyingSpeed(VANILLA_FLY_SPEED)
            player.onUpdateAbilities()
        }
        return true
    }

    /**
     * Flight speed by the active hotbar slot: beyond the world the scroll wheel has nothing to switch, but the server
     * sees it as a change of slot — no key and no packet of our own is needed for it.
     */
    fun drift(player: ServerPlayer, held: Boolean = false) {
        // Something holds them: whatever the wheel says, they crawl.
        val speed = if (held) HELD_FLY_SPEED else flySpeed(player.inventory.selectedSlot)
        if (player.abilities.flyingSpeed == speed) return
        player.abilities.setFlyingSpeed(speed)
        player.onUpdateAbilities()
    }

    fun flySpeed(notch: Int): Float = SLOWEST_FLY_SPEED + notch.coerceIn(0, NOTCHES - 1) * FLY_SPEED_STEP

    /**
     * The first free height above the ground in this column.
     *
     * ⚠ `Level.getHeight` queries the heightmap **only in a loaded** chunk, and otherwise silently returns
     * `sea_level + 1`: in the spirit world that is the bottom under the whole thickness of calcite, and the player
     * appeared walled in. So the chunk is loaded first (generated if needed), and only then the height is asked for.
     */
    fun surface(level: ServerLevel, x: Double, z: Double): Double {
        val bx = floor(x).toInt()
        val bz = floor(z).toInt()
        level.getChunk(bx shr 4, bz shr 4)
        val top = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz)
        val cursor = BlockPos.MutableBlockPos()
        val ceiling = level.maxY - 2
        var y = top.coerceIn(level.minY + 1, ceiling)
        while (y < ceiling) {
            if (level.getBlockState(cursor.set(bx, y, bz)).isAir && level.getBlockState(cursor.set(bx, y + 1, bz)).isAir) return y.toDouble()
            y++
        }
        return top.toDouble()
    }

    /** A player who left the game on the far side comes back home on the next join. */
    fun install() {
        HOME
        // Not the network's JOIN: that comes before the player is put into their world, and one moved then ends up in two.
        ServerPlayerEvents.JOIN.register(::comeHome)
    }

    /** What a join does: a player found in a world beyond goes home; one found home forgets the way back. */
    fun comeHome(player: ServerPlayer) {
        if (player.level().dimension() in worlds) leave(player) else player.removeAttached(HOME)
    }

    private fun place(player: ServerPlayer, into: ServerLevel, at: Vec3) {
        player.teleportTo(into, at.x, at.y, at.z, emptySet(), player.yRot, player.xRot, true)
        player.resetFallDistance()
    }

    /** How many speed notches the wheel gives: exactly as many as there are hotbar slots. */
    private const val NOTCHES = 9
    private const val DEFAULT_NOTCH = 2
    private const val SLOWEST_FLY_SPEED = 0.05f

    /**
     * ⚠ With the sprint key down a body flies 21.8 times this a tick, and a server throws back whoever crosses ten blocks a
     * tick, or barely six when their packets bunch up: past this every dash is a string of jerks. Chunks do not keep up either.
     */
    private const val FASTEST_FLY_SPEED = 0.257f
    private const val HELD_FLY_SPEED = 0.02f
    private const val FLY_SPEED_STEP = (FASTEST_FLY_SPEED - SLOWEST_FLY_SPEED) / (NOTCHES - 1)
    private const val VANILLA_FLY_SPEED = 0.05f
}
