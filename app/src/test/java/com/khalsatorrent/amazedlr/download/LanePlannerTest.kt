package com.khalsatorrent.amazedlr.download

import com.khalsatorrent.amazedlr.core.LaneInfo
import com.khalsatorrent.amazedlr.core.ProxyCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LanePlannerTest {

    private fun proxy(host: String, speed: Double, protocol: String = "socks5", port: Int = 1080) =
        ProxyCandidate(
            url = "$protocol://$host:$port",
            protocol = protocol,
            host = host,
            port = port,
            country = "DE",
            anonymity = "elite",
            speedMbps = speed,
            lastTestedAt = 100L
        )

    @Test
    fun plan_alwaysStartsWithDirectLaneThenFastestProxiesThenFallbacks() {
        val plan = LanePlanner.plan(
            connections = 8,
            foundProxies = listOf(
                proxy("10.0.0.2", 3.0),
                proxy("10.0.0.1", 5.0, protocol = "http", port = 8080)
            ),
            directFallback = true
        )

        assertEquals(8, plan.lanes.size)
        assertEquals(8, plan.lanes.map { it.index }.distinct().size)
        assertTrue(plan.lanes[0].isDirect)
        assertFalse(plan.lanes[0].isFallback)
        assertNull(plan.proxyByLane[0])

        assertEquals("10.0.0.1", plan.proxyByLane[1]?.host)
        assertEquals("10.0.0.2", plan.proxyByLane[2]?.host)
        assertEquals(5.0, plan.lanes[1].speedMbps, 0.0001)
        assertFalse(plan.lanes[1].isDirect)

        plan.lanes.drop(3).forEach { lane ->
            assertTrue(lane.isDirect)
            assertTrue(lane.isFallback)
            assertTrue(lane.label.contains("Direct fallback"))
        }
        assertEquals(2, plan.proxyByLane.size)
    }

    @Test
    fun plan_withoutFallbackOnlyBuildsLaneOnePlusValidProxies() {
        val plan = LanePlanner.plan(
            connections = 10,
            foundProxies = listOf(
                proxy("10.0.0.1", 4.0),
                proxy("10.0.0.2", 0.0),
                proxy("10.0.0.3", 3.0)
            ),
            directFallback = false
        )

        assertEquals(3, plan.lanes.size)
        assertEquals(setOf(1, 2), plan.proxyByLane.keys)
        assertTrue(plan.lanes.none { it.isFallback })
    }

    @Test
    fun plan_clampsConnectionCountToSupportedRange() {
        val tooFew = LanePlanner.plan(2, emptyList(), directFallback = false)
        assertEquals(1, tooFew.lanes.size)

        val tooMany = LanePlanner.plan(40, emptyList(), directFallback = true)
        assertEquals(16, tooMany.lanes.size)
    }

    @Test
    fun plan_neverExceedsLaneCountEvenWithManyProxies() {
        val proxies = (0 until 30).map { proxy("10.1.$it.1", 5.0 + it) }
        val plan = LanePlanner.plan(12, proxies, directFallback = true)
        assertEquals(12, plan.lanes.size)
        assertEquals(11, plan.proxyByLane.size)
        assertEquals(34.0, plan.proxyByLane[1]?.speedMbps ?: 0.0, 0.0001)
    }

    @Test
    fun proxyFromLane_rebuildsCandidateForResume() {
        val lane = LaneInfo(
            index = 3,
            label = "Lane 04 · SOCKS5",
            proxyUrl = "socks5://203.0.113.9:1080",
            protocol = "SOCKS5",
            country = "NL",
            anonymity = "elite",
            speedMbps = 4.2,
            isDirect = false
        )

        val candidate = LanePlanner.proxyFromLane(lane)
        assertNotNull(candidate)
        assertEquals("socks5", candidate?.protocol)
        assertEquals("203.0.113.9", candidate?.host)
        assertEquals(1080, candidate?.port)
        assertEquals("NL", candidate?.country)
        assertEquals(4.2, candidate?.speedMbps ?: 0.0, 0.0001)
    }

    @Test
    fun proxyFromLane_handlesBracketedIpv6AndRejectsMalformedUrls() {
        val ipv6 = LaneInfo(
            index = 1,
            label = "Lane 02 · HTTP",
            proxyUrl = "http://[2001:db8::1]:8080",
            protocol = "http",
            isDirect = false
        )
        assertEquals("2001:db8::1", LanePlanner.proxyFromLane(ipv6)?.host)
        assertEquals(8080, LanePlanner.proxyFromLane(ipv6)?.port)

        assertNull(LanePlanner.proxyFromLane(ipv6.copy(proxyUrl = "http://missing-port")))
        assertNull(LanePlanner.proxyFromLane(ipv6.copy(proxyUrl = "http://host:99999")))
        assertNull(LanePlanner.proxyFromLane(ipv6.copy(proxyUrl = null)))
    }

    @Test
    fun proxyMapFromLanes_skipsDirectAndFallbackLanes() {
        val plan = LanePlanner.plan(
            connections = 8,
            foundProxies = listOf(proxy("10.0.0.1", 3.5)),
            directFallback = true
        )
        val map = LanePlanner.proxyMapFromLanes(plan.lanes)
        assertEquals(setOf(1), map.keys)
        assertEquals("10.0.0.1", map[1]?.host)
    }
}
