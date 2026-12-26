package me.vangoo.mysteries.gametest

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Spirituality
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.client.hud.Dread
import me.vangoo.mysteries.client.render.WheelLayout
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.net.payload.SanityThreatPayload
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.client.sounds.SoundEventListener
import net.minecraft.server.level.ServerPlayer
import org.lwjgl.glfw.GLFW
import java.util.concurrent.CopyOnWriteArrayList

/** The edges of the sight and the heart while a deed threatens the mind, and when it is paid for. */
@Suppress("UnstableApiUsage")
class DreadClientGameTest : FabricClientGameTest {

    override fun runTest(context: ClientGameTestContext) {
        if (skipped()) return
        context.worldBuilder().create().use { world ->
            world.connection.waitForChunksRender()
            val server = world.server
            for (line in listOf("time set noon", "fill ~-8 ~-1 ~-8 ~8 ~-1 ~24 minecraft:grass_block", "tp @a ~ ~ ~ 0 0", "mysteries become WhiteTower 6 @a")) server.runCommand(line)
            context.waitTicks(20)
            fun on(act: (ServerPlayer) -> Unit) = server.runOnServer<Throwable> { act(it.playerList.players.first()) }
            fun series(name: String, vararg steps: Int) { var now = 0; for (at in steps) { context.waitTicks(at - now); now = at; context.takeScreenshot("dread-$name-%03d".format(at)) } }
            fun period(): Int? = context.computeOnClient<Int?, Throwable> { Dread.beatPeriod() }
            fun lose(player: ServerPlayer, amount: Int) = AbilityServices.beyonders.of(player.uuid)!!.increaseSanityLoss(amount)

            // What the sound engine really was given to play, and how loud with the file's own volume.
            val heard = CopyOnWriteArrayList<Float>()
            val ear = SoundEventListener { sound, _, _ -> if (sound.identifier == ModSounds.HEARTBEAT.location()) heard += sound.volume }
            context.runOnClient<Throwable> { it.soundManager.addListener(ear) }

            check(period() == null) { "Серце б'ється без причини" }
            // Something looks back, comes nearer, and is paid for.
            on { SanityThreatPayload.over(it, 16, ticks = 80) }
            series("threat", 8, 20)
            val early = period()
            series("threat-late", 20, 40, 50)
            val late = period()
            check(early != null && late != null && late < early) { "Серце не пришвидшилось: $early, $late" }
            check(heard.size >= 3 && heard.all { it >= 0.7f }) { "Серця під загрозою не чути: $heard" }
            heard.clear()
            on { lose(it, 12); SanityThreatPayload.lift(it) }
            series("paid", 2, 4, 7, 11, 16, 24)
            context.waitTicks(20)
            check(period() == null) { "Серце не заспокоїлось" }
            check(heard.isNotEmpty() && heard.first() >= 0.9f) { "Удару розплати не чути: $heard" }
            context.runOnClient<Throwable> { it.soundManager.removeListener(ear) }

            // Held as it is, it is not still: the vessels sway, and every beat runs along them.
            on { SanityThreatPayload.over(it, 16, 0.8f) }
            context.waitTicks(25)
            series("alive", 1, 3, 5, 7, 9, 11, 13, 15, 45, 75, 105)
            on { SanityThreatPayload.lift(it) }
            context.waitTicks(30)

            // The eyes are turned away in time: it goes as it came.
            on { SanityThreatPayload.over(it, 8, 0.5f) }
            series("small", 20)
            on { SanityThreatPayload.lift(it) }
            series("left", 5, 12, 25)

            // What another has done to the mind: no warning, only the beat.
            context.waitTicks(20)
            on { lose(it, 4) }
            series("blow", 3, 8)
            context.waitTicks(30)

            // The tank is all but empty: the picked power says so once, and the wheel says it of the card under the hand.
            fun drain() = on { player ->
                AbilityServices.beyonders.of(player.uuid)!!.let { it.setSpirituality(Spirituality(it.maxSpirituality / 20 + 20, it.maxSpirituality)) }
                AbilityServices.statePump.pushNow(player.uuid)
            }
            on { AbilityRequests.select(it, AbilityIdentity.of("whitetower_analysis")) }
            drain()
            series("reminder", 8, 30)
            check(period() != null) { "Сила коштує глузду, а серце мовчить" }
            context.waitTicks(60)
            check(period() == null) { "Нагадування не згасло" }
            context.input.holdKey(GLFW.GLFW_KEY_R)
            context.waitTicks(10)
            for (card in 0..1) {
                drain()
                val at = context.computeOnClient<DoubleArray, Throwable> { client ->
                    val (dx, dy) = WheelLayout.offset(card, WheelLayout.PAGE_SIZE)
                    val window = client.window
                    doubleArrayOf((window.guiScaledWidth / 2 + dx) * window.guiScale.toDouble(), (window.guiScaledHeight / 2 + dy) * window.guiScale.toDouble())
                }
                context.input.setCursorPos(at[0] + 2, at[1] + 2)
                context.waitTick()
                context.input.setCursorPos(at[0], at[1])
                series("wheel-$card", 20)
                // The first card is dear, the second leaves enough behind.
                check((period() != null) == (card == 0)) { "Картка $card: ${period()}" }
            }
            context.input.releaseKey(GLFW.GLFW_KEY_R)
            context.waitTicks(20)
            check(period() == null) { "Колесо закрите, а серце б'ється" }
        }
    }
}
