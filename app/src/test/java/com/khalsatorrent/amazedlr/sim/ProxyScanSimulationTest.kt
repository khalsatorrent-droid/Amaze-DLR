package com.khalsatorrent.amazedlr.sim

import com.khalsatorrent.amazedlr.core.ProxyCandidate
import com.khalsatorrent.amazedlr.core.ProxyGate
import com.khalsatorrent.amazedlr.network.ProxyScanner
import com.khalsatorrent.amazedlr.network.ScanTuning
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

/**
 * Runs the real [ProxyScanner] against modelled proxies in virtual time and compares
 * it with the 1.0.1 algorithm. The table is written to
 * `app/build/reports/proxy-simulation.md`.
 *
 * Absolute numbers depend on the assumptions in [Scenario]. What the tests protect
 * is the comparison, which has to hold even when those assumptions are wrong.
 */
class ProxyScanSimulationTest {
    private class Summary(val seconds: Double, val found: Double, val trulyFast: Double, val slowest: Double)

    private fun average(
        scenario: Scenario,
        scan: suspend (SimWorld, VirtualTime, Long) -> List<ProxyCandidate>
    ): Summary {
        var seconds = 0.0
        var found = 0.0
        var fast = 0.0
        var slowest = 0.0
        for (seed in 1L..RUNS) {
            val clock = VirtualTime()
            val world = SimWorld(scenario, seed, clock)
            val (result, took) = clock.run {
                val result = scan(world, clock, seed * 31)
                result to clock.now / 1000.0
            }
            seconds += took
            slowest = maxOf(slowest, took)
            found += result.size
            fast += result.count { world.reallyFast(it, GATE) }
        }
        return Summary(seconds / RUNS, found / RUNS, fast / RUNS, slowest)
    }

    private fun current(scenario: Scenario, warm: (SimWorld) -> List<ProxyCandidate> = { emptyList() }) =
        average(scenario) { world, clock, seed ->
            ProxyScanner(world, world, ScanTuning(), clock, { clock.now }, { seed }).scan(
                testUrl = world.target.url,
                fileSize = world.target.fileSize,
                targetCount = LANES,
                minSpeedMbps = GATE,
                maxCandidates = ProxyGate.DEFAULT_SCAN_LIMIT,
                partBytes = world.target.partBytes,
                cached = warm(world)
            ).selected
        }

    private fun legacy(scenario: Scenario, warm: (SimWorld) -> List<ProxyCandidate> = { emptyList() }) =
        average(scenario) { world, _, seed ->
            LegacyScanner(world).scan(LANES, GATE, ProxyGate.LEGACY_SCAN_LIMIT, warm(world), seed)
        }

    private fun record(name: String, before: Summary, after: Summary) {
        rows += String.format(
            Locale.US, "| %s | %.0f s | %.1f | %.0f s | %.1f |",
            name, before.seconds, before.found, after.seconds, after.found
        )
    }

    @Test
    fun findsMoreFastProxiesInLessTime_whicheverListIsBetter() {
        for (scenario in listOf(TYPICAL, REVERSED, FLAT, SOCKS5_POOR, SLOW_LINK, SCARCE)) {
            val before = legacy(scenario)
            val after = current(scenario)
            record(scenario.name, before, after)
            assertTrue("${scenario.name}: ${after.seconds} s", after.seconds < before.seconds / 3)
            assertTrue("${scenario.name}: found ${after.found}", after.found >= 6.0)
            assertEquals("${scenario.name}: slow proxies let through", after.found, after.trulyFast, 0.1)
        }
    }

    @Test
    fun staysWithinTheTimeBudgetWhenAlmostNothingWorks() {
        val before = legacy(ALMOST_NONE)
        val after = current(ALMOST_NONE)
        record(ALMOST_NONE.name, before, after)
        assertTrue("slowest ${after.slowest} s", after.slowest <= ScanTuning().timeBudgetMs / 1000.0 + 0.5)
        assertTrue("found ${after.found}", after.found > before.found)
    }

    @Test
    fun usesProxiesThatWorkedEarlier() {
        val before = legacy(TYPICAL) // 1.0.1 ignored anything older than 20 minutes
        val after = current(TYPICAL) { it.warmPool(size = 60, survival = 0.1) }
        record("typical, with 60 saved proxies of which 10% still work", before, after)
        assertTrue("${after.seconds} s", after.seconds < current(TYPICAL).seconds)
        assertTrue("found ${after.found}", after.found >= 6.5)
    }

    companion object {
        private const val RUNS = 25L
        private const val LANES = 7
        private const val GATE = 1.0

        private val TYPICAL = Scenario("typical", proxifly = 0.005, ipLocate = 0.03, both = 0.08)
        private val REVERSED = Scenario("Proxifly better than IPLocate", proxifly = 0.03, ipLocate = 0.005, both = 0.03)
        private val FLAT = Scenario("no list better than another", proxifly = 0.013, ipLocate = 0.013, both = 0.013)
        private val SOCKS5_POOR = Scenario("SOCKS5 mostly dead", 0.006, 0.03, 0.08, socks5Factor = 0.25)
        private val SLOW_LINK = Scenario("phone on 8 Mbps", 0.005, 0.03, 0.08, linkMbps = 8.0)
        private val SCARCE = Scenario("few working proxies", proxifly = 0.002, ipLocate = 0.012, both = 0.03)
        private val ALMOST_NONE = Scenario("almost nothing works", proxifly = 0.0005, ipLocate = 0.003, both = 0.008)

        private val rows = ArrayList<String>()

        @JvmStatic
        @AfterClass
        fun writeReport() {
            val report = buildString {
                appendLine("| Scenario | 1.0.1 time | 1.0.1 found | Now: time | Now: found |")
                appendLine("|---|---|---|---|---|")
                rows.forEach(::appendLine)
            }
            println(report)
            File("build/reports").apply { mkdirs() }.resolve("proxy-simulation.md").writeText(report)
        }
    }
}
