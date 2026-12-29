package me.vangoo.mysteries.gametest

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents
import net.fabricmc.loader.api.FabricLoader
import kotlin.io.path.writeText

/**
 * One run of the client tests, as a whole. Two ways it used to be green for nothing: a word of `-Ponly` that no test has, and
 * a game that went down halfway while gradle said "successful". The third is an error the mod caught and only logged.
 */
internal object TestRun {
    private val words = System.getProperty("mysteries.gametest.only")?.split(",")?.map { it.trim().replace("_", "") }
    private val unmet = words.orEmpty().toMutableSet()
    private val began = mutableListOf<Pair<String, Long>>()

    /** Whether the test [name] is one of those asked for. */
    fun begins(name: String): Boolean {
        val lower = name.lowercase()
        val met = words?.filter { it in lower }
        if (met != null && met.isEmpty()) return false
        unmet -= met.orEmpty().toSet()
        if (began.isEmpty()) {
            AbilityGameTests.Errors.install()
            // The client sets the pace, see TestPace; the server only must not hold it back.
            ServerLifecycleEvents.SERVER_STARTED.register { it.tickRateManager().setTickRate(1000f) }
        }
        began += name to System.nanoTime()
        println("CLIENT TEST $name")
        return true
    }

    fun end() {
        val now = System.nanoTime()
        val took = began.mapIndexed { i, (name, at) -> name to ((began.getOrNull(i + 1)?.second ?: now) - at) / 1_000_000_000 }
        println("CLIENT TESTS: ${took.sumOf { it.second }} s; " + took.sortedByDescending { it.second }.joinToString { (name, s) -> "${name.removeSuffix("ClientGameTest")} $s" })
        check(began.isNotEmpty()) { "No client test is called $words" }
        // The first word of several may be the server's alone: its filter takes only that one.
        val missed = unmet - if (words != null && words.size > 1) setOf(words.first()) else emptySet()
        check(missed.isEmpty()) { "No client test is called $missed" }
        val errors = AbilityGameTests.Errors.since(0)
        check(errors.isEmpty()) { "The mod logged errors: " + errors.joinToString("\n") { "${it.message.formattedMessage}: ${it.thrown}" } }
        FabricLoader.getInstance().gameDir.resolve(DONE).writeText("${began.size}")
    }

    /** Read and deleted by `runClientGameTest` in `build.gradle.kts`. */
    private const val DONE = "client-tests-done"
}

/** The last entry in `fabric.mod.json`: only a run that came to its end gets here. */
@Suppress("UnstableApiUsage")
class RunEndClientGameTest : FabricClientGameTest {
    override fun runTest(context: ClientGameTestContext) = TestRun.end()
}
