package me.vangoo.mysteries.gametest

import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.Ascension
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Mind.Tell
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.visionary.tellsOf
import me.vangoo.mysteries.pathways.visionary.abilities.GoodMemory
import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.core.BlockPos
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.EntityTypes

/** The Visionary's Seq. 9–8 rules (plan §6.1–6.2): what a body gives away, the Telepathist's acting, the memory's limit. */
class VisionaryGameTests {

    /** A badly hurt body trembles, limps and is afraid; a healthy one gives nothing away, even set on the reader: what it wants is for Mind Reading. */
    @GameTest(maxTicks = 20, skyAccess = true)
    fun visionaryTells(helper: GameTestHelper) = withReaders(helper, 9) { reader, _ ->
        val hurt = helper.spawn(EntityTypes.HUSK, BlockPos(2, 1, 4)).also { it.isNoAi = true; it.health = 3f }
        val angry = helper.spawn(EntityTypes.HUSK, BlockPos(6, 1, 4)).also { it.isNoAi = true; it.target = reader }
        val sequence = Sequence(9)
        val hurtTells = tellsOf(reader, hurt, AbilityServices.beyonders, sequence)
        val angryTells = tellsOf(reader, angry, AbilityServices.beyonders, sequence)
        helper.expect(hurtTells.containsAll(listOf(Tell.TREMBLE, Tell.LIMP, Tell.FEAR)), "поранений: $hurtTells")
        helper.expect(angryTells.isEmpty(), "ворожий: $angryTells")
    }

    /** A Telepathist hides behind calm from a weaker Visionary, and not from a stronger one. */
    @GameTest(maxTicks = 20, skyAccess = true)
    fun visionaryActing(helper: GameTestHelper) = withReaders(helper, 9) { reader, actor ->
        Ascension.bestow(actor, ModPathways.byName("Visionary")!!, Sequence(8))
        actor.health = 3f
        helper.expect(tellsOf(reader, actor, AbilityServices.beyonders, Sequence(9)).isEmpty(), "Телепат видав себе Глядачу")
        helper.expect(tellsOf(reader, actor, AbilityServices.beyonders, Sequence(7)).isNotEmpty(), "Психіатр не прочитав Телепата")
    }

    /** At Seq. 9 two faces are kept: a third pushes out the oldest. */
    @GameTest(maxTicks = 20, skyAccess = true)
    fun visionaryMemoryLimit(helper: GameTestHelper) = withReaders(helper, 9) { reader, _ ->
        val memory = GoodMemory.of(AbilityServices.beyonders, reader) ?: throw AssertionError("у Глядача немає пам'яті")
        val faces = (0..2).map { helper.spawn(EntityTypes.VILLAGER, BlockPos(2 + it * 2, 1, 6)).also { v -> v.isNoAi = true } }
        faces.forEach { memory.remember(reader, it, GoodMemory.capacity(Sequence(9))) }
        helper.expect(memory.kept(reader.uuid) == faces.drop(1).map { it.uuid }.toSet(), "пам'ять: ${memory.kept(reader.uuid)}")
    }

    private fun GameTestHelper.expect(condition: Boolean, what: String) {
        if (!condition) throw AssertionError(what)
    }

    /** A Spectator at [level] and a second player, both gone when [body] has run. */
    private fun withReaders(helper: GameTestHelper, level: Int, body: (ServerPlayer, ServerPlayer) -> Unit) {
        helper.floor()
        val reader = helper.player(4, 1, "visionary-reader")
        val other = helper.player(4, 7, "visionary-other")
        try {
            Ascension.bestow(reader, ModPathways.byName("Visionary")!!, Sequence(level))
            body(reader, other)
        } finally {
            for (player in listOf(reader, other)) {
                Ascension.forget(player)
                helper.level.server.playerList.remove(player)
            }
        }
        helper.succeed()
    }
}
