package me.vangoo.mysteries.world

import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.SpiritMarkPayload
import me.vangoo.mysteries.net.payload.SpiritVillagePayload
import me.vangoo.mysteries.net.payload.SpiritVillagePayload.House
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.util.Util
import net.minecraft.world.entity.ai.village.poi.PoiManager
import net.minecraft.world.entity.ai.village.poi.PoiTypes
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.EmptyBlockGetter
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.levelgen.structure.BuiltinStructureSets
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece
import net.minecraft.world.level.levelgen.structure.StructureSet
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement
import net.minecraft.world.level.levelgen.structure.pools.SinglePoolElement
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate
import net.minecraft.world.phys.Vec3
import java.util.UUID
import java.util.concurrent.CompletableFuture
import kotlin.math.hypot

/**
 * What one steers by in the Spirit World, where no direction means anything (Door plan, §4.2): "a village is the smallest
 * thing that casts a projection there". Over the place of every real village hangs the outline of its own houses, over a
 * lodestone stands a far light, and a Traveller, who is never lost, sees a thread back to where they came in.
 *
 * ## A village is reckoned, not looked up
 *
 * Its place comes from the seed, its houses from the same jigsaw the world itself would lay there. No chunk is loaded or
 * made, so a village nobody has ever walked to casts its projection too, and it is the very one they will find. Laying it
 * out takes tens of milliseconds, so it is done off the server's thread, as world generation itself does it.
 */
object SpiritBearings {

    private data class Site(val world: ResourceKey<Level>, val chunk: ChunkPos)

    /** What one player has been told, so nothing is sent twice while they are here. */
    private class Told {
        var entry = false
        val villages = HashSet<Site>()
        val scanned = HashSet<ChunkPos>()
    }

    private val villages = HashMap<Site, CompletableFuture<SpiritVillagePayload?>>()
    private val told = HashMap<UUID, Told>()

    fun tick(server: MinecraftServer, spirit: ServerLevel) {
        if (server.tickCount % PERIOD != 0) return
        told.keys.removeIf { id -> spirit.players().none { it.uuid == id } }
        for (player in spirit.players()) {
            val (world, entry) = Otherworlds.homeOf(player) ?: continue
            val home = server.getLevel(world) ?: continue
            val known = told.getOrPut(player.uuid, ::Told)
            if (!known.entry) {
                known.entry = true
                if (neverLost(player)) mark(player, Vec3(entry.x, SpiritWorld.HEIGHT + 0.0, entry.z), SpiritMarkPayload.Kind.ENTRY)
            }
            villagesNear(home, player, known)
            lodestonesNear(home, player, known)
        }
    }

    fun reset() {
        villages.clear()
        told.clear()
    }

    /** The lore's Orientation: a Traveller does not get lost here. */
    private fun neverLost(player: ServerPlayer): Boolean =
        AbilityServices.beyonders.of(player.uuid)?.let { it.pathway.name == "Door" && it.sequence.level <= TRAVELLER } == true

    // ── villages ────────────────────────────────────────────────────────────

    private fun villagesNear(home: ServerLevel, player: ServerPlayer, known: Told) {
        for (chunk in villageSpots(home, player.x, player.z, VILLAGE_REACH)) {
            val site = Site(home.dimension(), chunk)
            if (site in known.villages) continue
            val village = villages.getOrPut(site) { CompletableFuture.supplyAsync({ lay(home, chunk) }, Util.backgroundExecutor()) }
            if (!village.isDone) continue
            known.villages += site
            village.exceptionally { null }.join()?.let { ModChannels.SPIRIT_VILLAGE.sendTo(listOf(player), it) }
        }
    }

    private fun placement(home: ServerLevel): RandomSpreadStructurePlacement? {
        if (!home.structureManager().shouldGenerateStructures()) return null
        // Not every world has villages: the generator lists only the sets its biomes can hold.
        val set = home.chunkSource.generatorState.possibleStructureSets().firstOrNull { it.`is`(BuiltinStructureSets.VILLAGES) }
        return set?.value()?.placement() as? RandomSpreadStructurePlacement
    }

    /** Every chunk within [reach] blocks where the seed allows a village: about one in [placement]'s spacing squared. */
    fun villageSpots(home: ServerLevel, x: Double, z: Double, reach: Double): List<ChunkPos> {
        val placement = placement(home) ?: return emptyList()
        val state = home.chunkSource.generatorState
        val spacing = placement.spacing()
        fun cells(at: Double) = Math.floorDiv(((at - reach) / 16).toInt(), spacing)..Math.floorDiv(((at + reach) / 16).toInt(), spacing)
        return buildList {
            for (cx in cells(x)) for (cz in cells(z)) {
                val chunk = placement.getPotentialStructureChunk(state.levelSeed, cx * spacing, cz * spacing)
                if (hypot(chunk.middleBlockX - x, chunk.middleBlockZ - z) <= reach && placement.isStructureChunk(state, chunk.x, chunk.z)) add(chunk)
            }
        }
    }

    /** The village the world lays at [chunk], as columns of its houses; `null` — the land there is not one for a village. */
    fun lay(home: ServerLevel, chunk: ChunkPos): SpiritVillagePayload? {
        val source = home.chunkSource
        val set: StructureSet = home.registryAccess().lookupOrThrow(Registries.STRUCTURE_SET).getOrThrow(BuiltinStructureSets.VILLAGES).value()
        val templates = home.server.structureManager
        // Each kind of village asks for biomes of its own, so at most one of them comes out.
        val start = set.structures().firstNotNullOfOrNull { entry ->
            val structure = entry.structure()
            structure.value().generate(
                structure, home.dimension(), home.registryAccess(), source.generator, source.generator.biomeSource, source.randomState(),
                templates, home.seed, chunk, 0, home,
            ) { biome -> structure.value().biomes().contains(biome) }.takeIf { it.isValid }
        } ?: return null

        val middle = start.boundingBox.center
        val base = start.pieces.first().boundingBox.minY()
        val houses = start.pieces.mapNotNull { piece ->
            val element = (piece as? PoolElementStructurePiece)?.element as? SinglePoolElement ?: return@mapNotNull null
            val box = piece.boundingBox
            if (box.xSpan > SpiritVillagePayload.MAX_SIDE || box.zSpan > SpiritVillagePayload.MAX_SIDE) return@mapNotNull null
            // A street clings to the ground wherever it runs, so its own height says nothing.
            val street = element.projection == StructureTemplatePool.Projection.TERRAIN_MATCHING
            columns(templates.getOrCreate(element.templateLocation), piece, middle, if (street) piece.position.y else base, street)
        }
        val height = SpiritWorld.HEIGHT.toInt() - BELOW - Math.floorMod(chunk.hashCode(), SPREAD)
        return SpiritVillagePayload(BlockPos(middle.x, height, middle.z), houses.take(SpiritVillagePayload.MAX_HOUSES))
    }

    private fun columns(template: StructureTemplate, piece: PoolElementStructurePiece, middle: BlockPos, base: Int, street: Boolean): House? {
        val box = piece.boundingBox
        val (width, depth) = box.xSpan to box.zSpan
        val low = ByteArray(width * depth)
        val high = ByteArray(width * depth)
        val tint = ShortArray(width * depth)
        val settings = StructurePlaceSettings().setRotation(piece.rotation)
        val blocks = template.palettes.firstOrNull()?.blocks() ?: return null
        for (block in blocks) {
            val state = block.state()
            if (state.isAir || state.canBeReplaced() || state.`is`(Blocks.STRUCTURE_VOID) || state.`is`(Blocks.JIGSAW)) continue
            val at = StructureTemplate.calculateRelativePosition(settings, block.pos()).offset(piece.position)
            val (cx, cz) = at.x - box.minX() to at.z - box.minZ()
            if (cx !in 0 until width || cz !in 0 until depth) continue
            val i = cx * depth + cz
            val y = if (street) 0 else (at.y - base).coerceIn(-100, 100)
            val empty = low[i] == high[i]
            if (empty || y < low[i]) low[i] = y.toByte()
            if (empty || y >= high[i]) {
                high[i] = (y + 1).toByte()
                val rgb = state.getMapColor(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).col
                tint[i] = ((rgb shr 19 and 0x1F shl 11) or (rgb shr 10 and 0x3F shl 5) or (rgb shr 3 and 0x1F)).toShort()
            }
        }
        return House(box.minX() - middle.x, box.minZ() - middle.z, width, depth, low, high, tint)
    }

    // ── lodestones ──────────────────────────────────────────────────────────

    /** The game keeps every lodestone in a list of its own by chunk; it is read a few chunks at a time, nearest first. */
    private fun lodestonesNear(home: ServerLevel, player: ServerPlayer, known: Told) {
        val here = player.chunkPosition()
        var left = CHUNKS_A_TURN
        for ((dx, dz) in ROUND) {
            val chunk = ChunkPos(here.x + dx, here.z + dz)
            if (!known.scanned.add(chunk)) continue
            home.poiManager.getInChunk({ it.`is`(PoiTypes.LODESTONE) }, chunk, PoiManager.Occupancy.ANY).forEach { stone ->
                mark(player, Vec3(stone.pos.x + 0.5, SpiritWorld.HEIGHT - 4, stone.pos.z + 0.5), SpiritMarkPayload.Kind.LODESTONE)
            }
            if (--left == 0) return
        }
    }

    /** Tells [travellers] the sea is about to let go of them, or that it holds them again. */
    fun ebb(travellers: List<ServerPlayer>, ends: Boolean) =
        ModChannels.SPIRIT_MARK.sendTo(travellers, SpiritMarkPayload(Vec3.ZERO, if (ends) SpiritMarkPayload.Kind.EBB else SpiritMarkPayload.Kind.FLOW))

    private fun mark(player: ServerPlayer, at: Vec3, kind: SpiritMarkPayload.Kind) =
        ModChannels.SPIRIT_MARK.sendTo(listOf(player), SpiritMarkPayload(at, kind))

    private const val TRAVELLER = 5
    private const val PERIOD = 5
    private const val VILLAGE_REACH = 800.0

    /** A projection hangs a little under one's feet, so its roofs are seen, and no two at one height. */
    private const val BELOW = 14
    private const val SPREAD = 22

    private const val CHUNKS_A_TURN = 60
    private const val LODESTONE_REACH = 24
    private val ROUND: List<Pair<Int, Int>> =
        (-LODESTONE_REACH..LODESTONE_REACH).flatMap { x -> (-LODESTONE_REACH..LODESTONE_REACH).map { z -> x to z } }
            .filter { (x, z) -> x * x + z * z <= LODESTONE_REACH * LODESTONE_REACH }.sortedBy { (x, z) -> x * x + z * z }
}
