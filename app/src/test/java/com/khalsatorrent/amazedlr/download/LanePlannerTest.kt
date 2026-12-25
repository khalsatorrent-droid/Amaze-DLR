package com.khalsatorrent.amazedlr.download

import com.khalsatorrent.amazedlr.core.LaneInfo
import com.khalsatorrent.amazedlr.core.ProxyCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LanePlannerTest {
    private val proxy = ProxyCandidate(
        "socks5://10.0.0.1:1080", "socks5", "10.0.0.1", 1080, country = "DE", anonymity = "elite", speedMbps = 2.8
    )

    @Test
    fun start_hasOneDirectLaneAndWaitingLanes_clampedTo8To16() {
        val lanes = LanePlanner.start(8)
        assertEquals(8, lanes.size)
        assertEquals("Lane 01 · Direct", lanes[0].label)
        assertTrue(lanes[0].isDirect && !lanes[0].isFallback && !lanes[0].waiting)
        assertTrue(lanes.drop(1).all { it.waiting && !it.isDirect && !it.isFallback && it.proxyUrl == null })
        assertEquals("Lane 08 · Finding a proxy", lanes[7].label)
        assertEquals(8, LanePlanner.start(2).size)
        assertEquals(16, LanePlanner.start(40).size)
    }

    @Test
    fun start_keepsTotalsOfAnEarlierRunButNotItsProxies() {
        val earlier = LanePlanner.show(LaneInfo(3, ""), LaneLive(proxy, bytes = 900, chunks = 2, proxiesUsed = 5))
        val lanes = LanePlanner.start(8, LanePlanner.start(8).map { if (it.index == 3) earlier else it })
        assertEquals(900, lanes[3].bytesDownloaded)
        assertEquals(2, lanes[3].chunksCompleted)
        assertEquals(5, lanes[3].proxiesUsed)
        assertNull(lanes[3].proxyUrl)
        assertTrue(lanes[3].waiting)
    }

    @Test
    fun show_neverShowsTheSpeedOfAProxyThatIsGone() {
        val onProxy = LanePlanner.show(LaneInfo(1, ""), LaneLive(proxy, proxiesUsed = 1))
        assertEquals("Lane 02 · SOCKS5", onProxy.label)
        assertEquals(2.8, onProxy.speedMbps, 0.0)
        assertFalse(onProxy.isDirect)

        val afterwards = LanePlanner.show(onProxy, LaneLive(proxy = null, bytes = 10, proxiesUsed = 1))
        assertEquals("Lane 02 · Direct fallback", afterwards.label)
        assertTrue(afterwards.isDirect && afterwards.isFallback)
        assertEquals(0.0, afterwards.speedMbps, 0.0)
        assertNull(afterwards.proxyUrl)
        assertNull(afterwards.country)
        assertEquals(10, afterwards.bytesDownloaded)
    }
}
