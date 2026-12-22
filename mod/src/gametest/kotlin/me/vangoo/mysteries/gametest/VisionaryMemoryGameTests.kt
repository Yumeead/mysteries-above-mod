package me.vangoo.mysteries.gametest

import com.mojang.serialization.JsonOps
import me.vangoo.mysteries.pathways.visionary.MemoryMaps
import me.vangoo.mysteries.pathways.visionary.Recollections
import me.vangoo.mysteries.pathways.visionary.Recollections.Dream
import me.vangoo.mysteries.pathways.visionary.Recollections.Recollection
import me.vangoo.mysteries.pathways.visionary.Whereabouts
import me.vangoo.mysteries.pathways.visionary.Whereabouts.Fear
import me.vangoo.mysteries.pathways.visionary.Whereabouts.Place
import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.core.BlockPos
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.world.entity.EntityTypes
import java.util.UUID

/**
 * The Visionary's Memory (plan §8.10): what Telepathy reads is kept on a card, the card survives a save, a remembered
 * home gets its map fragment drawn, and the fear a mind carries is whoever hurt it last. `-Ponly=visionarymemory`.
 */
class VisionaryMemoryGameTests {

    /** A card with a full dream comes back from the save as it went in. */
    @GameTest(maxTicks = 5)
    fun visionaryMemoryCardOutlivesTheSave(helper: GameTestHelper) {
        val place = Place(BlockPos(10, 64, -20), "minecraft:overworld")
        val card = Recollection(
            UUID.randomUUID(), "Doctor", "minecraft:player", true, 1_700_000_000_000L, false,
            Dream(place, Place(BlockPos(-3, 12, 40), "minecraft:the_nether"), "minecraft:diamond", "Sun", 1,
                Fear(UUID.randomUUID(), "Zombie", false, "minecraft:zombie"), listOf(place, place.copy(pos = BlockPos(30, 70, 2))), 5L),
        )
        val codec = Recollections.RECOLLECTION.listOf()
        val read = codec.parse(JsonOps.INSTANCE, codec.encodeStart(JsonOps.INSTANCE, listOf(card, card.copy(dream = null))).getOrThrow()).getOrThrow()
        helper.assertTrue(read == listOf(card, card.copy(dream = null)), "збережене повернулось іншим: $read")
        helper.succeed()
    }

    /** A dream read is kept on the reader's card, and the land round the home is drawn as a map. */
    @GameTest(maxTicks = 80)
    fun visionaryMemoryDrawsTheHome(helper: GameTestHelper) {
        helper.floor()
        val reader = helper.player(3, 3, "visionary-reader")
        val villager = helper.spawn(EntityTypes.VILLAGER, BlockPos(5, 1, 5)).also { it.isNoAi = true }
        val home = Place(helper.absolutePos(BlockPos(4, 1, 4)), helper.level.dimension().identifier().toString())
        for (dx in -2..2) for (dz in -2..2) helper.setBlock(4 + dx, 3, 4 + dz, net.minecraft.world.level.block.Blocks.GOLD_BLOCK)
        Recollections.dreamt(reader, villager, Dream(home, null, "minecraft:emerald", null, 0, null, emptyList(), 1L))
        val card = Recollections.of(reader).firstOrNull { it.id == villager.uuid }
        helper.assertTrue(card?.dream?.home == home, "сон не записано на картку: $card")
        helper.runAfterDelay(40) {
            val map = MemoryMaps.of(reader, MemoryMaps.key(villager.uuid, Recollections.HOME))
            helper.level.server.playerList.remove(reader)
            helper.assertTrue(map != null && map.size == MemoryMaps.SIZE * MemoryMaps.SIZE, "карту дому не намальовано")
            helper.assertTrue(map!!.count { it.toInt() != 0 } > MemoryMaps.SIZE, "карта порожня: земля не потрапила на неї")
            val middle = (map[MemoryMaps.SIZE / 2 * MemoryMaps.SIZE + MemoryMaps.SIZE / 2].toInt() and 0xFF) / 4
            helper.assertTrue(middle == net.minecraft.world.level.material.MapColor.GOLD.id, "посередині карти не дах дому, а колір $middle")
            helper.succeed()
        }
    }

    /** Whoever hurt a villager last is what it fears. */
    @GameTest(maxTicks = 5)
    fun visionaryFearIsWhoHurtLast(helper: GameTestHelper) {
        helper.floor()
        val villager = helper.spawn(EntityTypes.VILLAGER, BlockPos(3, 1, 3)).also { it.isNoAi = true }
        val zombie = helper.spawn(EntityTypes.ZOMBIE, BlockPos(5, 1, 5)).also { it.isNoAi = true }
        villager.hurtServer(helper.level, helper.level.damageSources().mobAttack(zombie), 1f)
        val fear = Whereabouts.fearOf(villager.uuid)
        helper.assertTrue(fear?.id == zombie.uuid && fear.kind == "minecraft:zombie", "страх не той: $fear")
        helper.succeed()
    }
}
