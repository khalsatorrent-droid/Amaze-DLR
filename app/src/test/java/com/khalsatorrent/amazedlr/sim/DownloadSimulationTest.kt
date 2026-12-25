package com.khalsatorrent.amazedlr.sim

import org.junit.AfterClass
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

/**
 * Whole downloads of 150 MB in virtual time: the app's real scheduler, proxy finder and
 * scanner against proxies that break, hang, slow down and disappear, compared with 1.1.0.
 * The table is written to `app/build/reports/download-simulation.md`.
 */
class DownloadSimulationTest {
    private fun average(scenario: Scenario, run: suspend (SimWorld, VirtualTime, Long) -> DownloadResult): List<Double> {
        val results = (1L..RUNS).map { seed ->
            val clock = VirtualTime()
            val world = SimWorld(scenario, seed, clock)
            clock.run { run(world, clock, seed * 31) }
        }
        return listOf(results.map { it.seconds }.average(), results.map { it.laneShare }.average())
    }

    private fun compare(scenario: Scenario): Pair<List<Double>, List<Double>> {
        val before = average(scenario) { world, clock, seed -> LegacyDownload(world, clock, SIZE).run(seed) }
        val after = average(scenario) { world, clock, seed -> SimDownload(world, clock, SIZE).run(seed) }
        rows += String.format(
            Locale.US, "| %s | %.0f s | %.0f%% | %.0f s | %.0f%% |",
            scenario.name, before[0], before[1] * 100, after[0], after[1] * 100
        )
        return before to after
    }

    @Test
    fun replacingFailedProxiesKeepsTheLanesBusy() {
        for (scenario in listOf(BAD_LIMITED, FEW_BAD_LIMITED, GOOD_LIMITED, THROTTLES_LATER)) {
            val (before, after) = compare(scenario)
            assertTrue("${scenario.name}: ${before[0]} s -> ${after[0]} s", after[0] < before[0] * 0.8)
            assertTrue("${scenario.name}: lanes on proxies ${after[1]}", after[1] > before[1])
        }
    }

    @Test
    fun opensMoreDirectLanesWhereTheServerLimitsEachConnection() {
        val (before, after) = compare(BAD_PER_CONNECTION)
        assertTrue("${before[0]} s -> ${after[0]} s", after[0] < before[0] * 0.4)
        // As in the log of a real download: 100 Mbps at home, 3.5 for each connection, which ran at 32 Mbps.
        val fast = average(FAST_PHONE) { world, clock, seed -> SimDownload(world, clock, SIZE).run(seed) }
        val usual = average(FAST_PHONE) { world, clock, seed -> SimDownload(world, clock, SIZE, maxLanes = 8).run(seed) }
        assertTrue("${usual[0]} s with 8 lanes, ${fast[0]} s with more", fast[0] < usual[0] * 0.75)
        // A server that accepts only a few connections: nothing is lost by trying.
        val few = average(FEW_CONNECTIONS) { world, clock, seed -> SimDownload(world, clock, SIZE).run(seed) }
        val asBefore = average(FEW_CONNECTIONS) { world, clock, seed -> SimDownload(world, clock, SIZE, maxLanes = 8).run(seed) }
        assertTrue("${asBefore[0]} s, ${few[0]} s", few[0] < asBefore[0] * 1.1)
    }

    @Test
    fun neverSlowerThanBefore_whenDirectConnectionsAreFast() {
        for (scenario in listOf(BAD_UNLIMITED, GOOD_SLOW_PHONE)) {
            val (before, after) = compare(scenario)
            assertTrue("${scenario.name}: ${before[0]} s -> ${after[0]} s", after[0] < before[0])
        }
    }

    companion object {
        private const val RUNS = 12L
        private const val SIZE = 150L * 1024 * 1024
        private val BAD = Trouble(cuts = 0.8, cutAfterBytes = 700_000.0, lifeSeconds = 60.0, throttles = 0.2)
        private val GOOD = Trouble(cuts = 0.3, cutAfterBytes = 2_000_000.0, lifeSeconds = 400.0, throttles = 0.1)
        private val BASE = Scenario("", proxifly = 0.005, ipLocate = 0.03, both = 0.08)
        private val LIMITED = BASE.copy(directTotal = 4.0, directPerConnection = 4.0)

        private val BAD_LIMITED = LIMITED.copy(name = "bad proxies, server limits each address to 4 Mbps", trouble = BAD)
        private val FEW_BAD_LIMITED = BAD_LIMITED.copy(name = "the same, with few working proxies", proxifly = 0.002, ipLocate = 0.012, both = 0.03)
        private val GOOD_LIMITED = LIMITED.copy(name = "better proxies, server limits each address to 4 Mbps", trouble = GOOD)
        private val THROTTLES_LATER = BASE.copy(
            name = "better proxies, server fast for 10 s and limited then", trouble = GOOD, burstSeconds = 10.0, directTotalAfterBurst = 4.0
        )
        private val BAD_PER_CONNECTION = BASE.copy(name = "bad proxies, 1 Mbps per connection", trouble = BAD, directPerConnection = 1.0)
        private val FAST_PHONE = BASE.copy(name = "phone on 100 Mbps, 3.5 Mbps per connection", trouble = BAD, linkMbps = 100.0, directPerConnection = 3.5, directTotal = 1_000.0, medianMbps = 8.0)
        private val FEW_CONNECTIONS = FAST_PHONE.copy(name = "the same, at most 6 connections", directMax = 6)
        private val BAD_UNLIMITED = BASE.copy(name = "bad proxies, server without limits", trouble = BAD)
        private val GOOD_SLOW_PHONE = BASE.copy(name = "better proxies, phone on 10 Mbps", trouble = GOOD, linkMbps = 10.0)

        private val rows = ArrayList<String>()

        @JvmStatic
        @AfterClass
        fun writeReport() {
            val report = buildString {
                appendLine("| 150 MB download | 1.1.0 time | 1.1.0 lanes on proxies | Now: time | Now: lanes on proxies |")
                appendLine("|---|---|---|---|---|")
                rows.forEach(::appendLine)
            }
            println(report)
            File("build/reports").apply { mkdirs() }.resolve("download-simulation.md").writeText(report)
        }
    }
}
