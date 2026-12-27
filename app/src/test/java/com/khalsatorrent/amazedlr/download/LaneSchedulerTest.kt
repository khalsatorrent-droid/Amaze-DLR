package com.khalsatorrent.amazedlr.download

import com.khalsatorrent.amazedlr.core.ProxyCandidate
import com.khalsatorrent.amazedlr.network.FatalTransferException
import com.khalsatorrent.amazedlr.network.HttpStatusException
import com.khalsatorrent.amazedlr.sim.VirtualTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Scripted transports in virtual time. */
class LaneSchedulerTest {
    private class Supply(private val stock: ArrayDeque<ProxyCandidate>) : ProxySupply {
        val retired = ArrayList<String>()
        override val changes = MutableStateFlow(0)
        override var minSpeedMbps = 0.0
        override val available get() = stock.isNotEmpty()
        override fun take() = stock.removeFirstOrNull()
        override fun retire(proxy: ProxyCandidate, reason: String, bytes: Long) {
            retired += reason
        }
    }

    private val size = 20L * 1024 * 1024
    private fun proxies(count: Int) = ArrayDeque((1..count).map {
        ProxyCandidate("http://10.$it.0.1:80", "http", "10.$it.0.1", 80, speedMbps = 2.0)
    })

    private fun download(
        supply: Supply,
        fallback: Boolean = true,
        stop: () -> Boolean = { false },
        fetch: suspend (ProxyCandidate?, PartSink) -> Unit
    ): Triple<String?, PartBoard, Double> {
        val clock = VirtualTime()
        val board = PartBoard(size, 1024 * 1024, 20, emptyList())
        val transport = object : PartTransport {
            override suspend fun fetch(proxy: ProxyCandidate?, sink: PartSink) = fetch(proxy, sink)
        }
        val error = clock.run {
            LaneScheduler(board, transport, supply, 8, fallback, 1.0, stop, nowMs = { clock.now }, maxLanes = 32).run()
        }
        return Triple(error, board, clock.now / 1000.0)
    }

    /** 64 KB every 100 ms, about 5 Mbps. */
    private suspend fun flow(sink: PartSink, bytes: Long = Long.MAX_VALUE) {
        var left = bytes
        while (sink.room() > 0 && left > 0) {
            delay(100)
            val count = minOf(sink.room(), left, 65_536L).toInt()
            sink.stored(count)
            left -= count
        }
    }

    @Test
    fun proxiesThatAlwaysFailNeverFailTheDownload() {
        val supply = Supply(proxies(200))
        val (error, board, _) = download(supply, fallback = false) { proxy, sink ->
            if (proxy != null) throw IOException("reset") else flow(sink)
        }
        assertNull(error)
        assertTrue(board.isDone)
        assertTrue(supply.retired.size > 7)
    }

    @Test
    fun aRefusedProxyIsReplacedAtOnce_aBrokenConnectionGetsASecondTry() {
        val refused = Supply(proxies(7))
        download(refused, fallback = false) { proxy, sink -> if (proxy != null) throw HttpStatusException(403) else flow(sink) }
        assertEquals(List(7) { "HTTP 403" }, refused.retired)

        var tries = 0
        val broken = Supply(proxies(1))
        download(broken, fallback = false) { proxy, sink -> if (proxy != null) { tries++; throw IOException("reset") } else flow(sink) }
        assertEquals(2, tries)
    }

    @Test
    fun aProxyThatDeliversBetweenBreaksIsKept() {
        val supply = Supply(proxies(1))
        val (error, _, _) = download(supply, fallback = false) { proxy, sink ->
            if (proxy == null) flow(sink) else { flow(sink, 700_000); throw IOException("reset") }
        }
        assertNull(error)
        assertTrue(supply.retired.isEmpty())
    }

    @Test
    fun aProxyThatTurnsSlowIsDropped() {
        val supply = Supply(proxies(1))
        download(supply, fallback = false) { proxy, sink ->
            if (proxy == null) flow(sink) else while (sink.room() > 0) { delay(500); sink.stored(minOf(sink.room(), 8_192L).toInt()) }
        }
        assertEquals("too slow", supply.retired.first())
    }

    @Test
    fun theDownloadFailsOnlyWhenTheDirectConnectionKeepsFailing() {
        val (error, _, seconds) = download(Supply(proxies(0))) { _, _ -> throw IOException("no route") }
        assertEquals("no route", error)
        assertTrue("gave up after $seconds s", seconds in 25.0..45.0)

        val (expired, _, soon) = download(Supply(proxies(0))) { _, _ -> throw HttpStatusException(410) }
        assertEquals("HTTP 410", expired)
        assertTrue("gave up after $soon s", soon < 12)
    }

    @Test
    fun aShortNetworkOutageDoesNotFailTheDownload() {
        val clock = VirtualTime()
        val board = PartBoard(size, 1024 * 1024, 20, emptyList())
        val transport = object : PartTransport {
            override suspend fun fetch(proxy: ProxyCandidate?, sink: PartSink) {
                while (sink.room() > 0) {
                    delay(100)
                    if (clock.now in 3_000L..20_000L) throw IOException("network is unreachable")
                    sink.stored(minOf(sink.room(), 65_536L).toInt())
                }
            }
        }
        val error = clock.run {
            LaneScheduler(board, transport, Supply(proxies(0)), 8, true, 1.0, { false }, nowMs = { clock.now }, maxLanes = 32).run()
        }
        assertNull(error)
        assertTrue(board.isDone)
    }

    @Test
    fun aFullDiskStopsTheDownloadImmediately() {
        val (error, _, seconds) = download(Supply(proxies(3))) { _, _ -> throw FatalTransferException("No space left") }
        assertEquals("No space left", error)
        assertTrue(seconds < 2)
    }

    @Test
    fun proxiesMustBeatOneMoreDirectLane() {
        // Every direct connection gets 5 Mbps, so more direct lanes help and 2 Mbps proxies do not.
        val unlimited = Supply(proxies(0))
        download(unlimited) { _, sink -> flow(sink) }
        assertTrue("${unlimited.minSpeedMbps}", unlimited.minSpeedMbps in 4.0..6.0)

        // The server gives this address 5 Mbps in total: any proxy is welcome.
        val limited = Supply(proxies(0))
        var direct = 0
        download(limited) { _, sink ->
            direct++
            try {
                while (sink.room() > 0) { delay(100L * direct); sink.stored(minOf(sink.room(), 65_536L).toInt()) }
            } finally {
                direct--
            }
        }
        assertEquals(1.0, limited.minSpeedMbps, 0.0)
    }

    @Test
    fun aSilentConnectionIsReplacedWithinSeconds() {
        // The second direct connection never says anything; the network library would wait 20 s.
        var opened = 0
        val (error, board, seconds) = download(Supply(proxies(0))) { _, sink ->
            if (++opened == 2) delay(600_000) else flow(sink)
        }
        assertNull(error)
        assertTrue(board.isDone)
        assertTrue("$seconds s", seconds < 12)
    }

    @Test
    fun aProxyThatFadesMakesRoomForTheNext() {
        val supply = Supply(proxies(9))
        val used = HashMap<String, Long>()
        download(supply, fallback = false) { proxy, sink ->
            if (proxy == null) while (sink.room() > 0) { delay(500); sink.stored(minOf(sink.room(), 16_384L).toInt()) }
            else {
                var got = 0L
                while (sink.room() > 0) {
                    delay(100)
                    // 10 Mbps at first, then 2, which is still above the limit of 1; 7 lanes, 9 proxies.
                    val count = minOf(sink.room(), if (used.getOrDefault(proxy.url, 0L) + got < 2_000_000L) 131_072L else 25_000L).toInt()
                    sink.stored(count)
                    got += count
                }
                used.merge(proxy.url, got, Long::plus)
            }
        }
        assertTrue("${supply.retired}", "slowed down" in supply.retired)
        assertEquals(9, used.size)
    }

    @Test
    fun withoutProxies_everyLaneIsDirect() {
        val clock = VirtualTime()
        val board = PartBoard(size * 4, 1024 * 1024, 80, emptyList())
        val supply = object : ProxySupply {
            override val wanted get() = false
            override val changes = MutableStateFlow(0)
            override var minSpeedMbps = 0.0
            override val available get() = false
            override fun take(): ProxyCandidate? = null
            override fun retire(proxy: ProxyCandidate, reason: String, bytes: Long) = Unit
        }
        var most = 0
        var now = 0
        val transport = object : PartTransport {
            override suspend fun fetch(proxy: ProxyCandidate?, sink: PartSink) {
                assertNull(proxy)
                most = maxOf(most, ++now)
                try { flow(sink) } finally { now-- }
            }
        }
        // Even when the user otherwise wants proxies only.
        val error = clock.run { LaneScheduler(board, transport, supply, 8, false, 1.0, { false }, nowMs = { clock.now }, maxLanes = 32).run() }
        assertNull(error)
        assertTrue(board.isDone)
        assertEquals(32, most)
    }

    @Test
    fun extraLanesCloseWhenTheyBringNothing() {
        // The server gives this address 40 Mbps, however many connections there are.
        var now = 0
        val open = ArrayList<Int>()
        val clock = VirtualTime()
        val board = PartBoard(size * 8, 1024 * 1024, 160, emptyList())
        val transport = object : PartTransport {
            override suspend fun fetch(proxy: ProxyCandidate?, sink: PartSink) {
                now++
                try {
                    while (sink.room() > 0) {
                        delay(100)
                        open += now
                        sink.stored(minOf(sink.room(), 500_000L / now).toInt())
                    }
                } finally { now-- }
            }
        }
        assertNull(clock.run { LaneScheduler(board, transport, Supply(proxies(0)), 8, true, 1.0, { false }, nowMs = { clock.now }, maxLanes = 32).run() })
        assertEquals(16, open.max())
        assertTrue("mostly the usual lanes", open.count { it <= 8 } > open.size / 2)
    }

    private val data = ProxyCandidate("mobile://data", "mobile", "mobile data", 0)

    private inner class Mobile(var on: Boolean = true, val limit: Long = Long.MAX_VALUE) : MobileRoute {
        var used = 0L
        override val maxLanes = 12
        override fun route() = data.takeIf { on && used < limit }
        override fun spend(bytes: Int): Boolean { used += bytes; return used < limit }
    }

    private fun boosted(mobile: Mobile, parts: Int = 80, fetch: suspend (ProxyCandidate?, PartSink, VirtualTime) -> Unit): Pair<String?, Double> {
        val clock = VirtualTime()
        val board = PartBoard(parts * 1024L * 1024, 1024 * 1024, parts, emptyList())
        val transport = object : PartTransport {
            override suspend fun fetch(proxy: ProxyCandidate?, sink: PartSink) = fetch(proxy, sink, clock)
        }
        val error = clock.run {
            LaneScheduler(board, transport, Supply(proxies(0)), 8, true, 1.0, { false }, nowMs = { clock.now }, maxLanes = 32, mobile = mobile).run()
        }
        assertTrue(error != null || board.isDone)
        return error to clock.now / 1000.0
    }

    @Test
    fun mobileDataAddsItsSpeed_andTheLimitIsKept() {
        // Each address gets 20 Mbps, however many connections it has.
        val lanes = HashMap<Boolean, Int>()
        suspend fun shared(proxy: ProxyCandidate?, sink: PartSink) {
            val mobile = proxy != null
            lanes.merge(mobile, 1, Int::plus)
            try {
                while (sink.room() > 0) {
                    delay(100)
                    sink.stored(minOf(sink.room(), 250_000L / lanes.getValue(mobile)).toInt())
                }
            } finally { lanes.merge(mobile, -1, Int::plus) }
        }
        val (_, alone) = boosted(Mobile(on = false)) { proxy, sink, _ -> shared(proxy, sink) }
        val (_, both) = boosted(Mobile()) { proxy, sink, _ -> shared(proxy, sink) }
        assertTrue("$alone s, $both s with mobile data", both < alone * 0.6)

        val limited = Mobile(limit = 10_000_000)
        boosted(limited) { proxy, sink, _ -> shared(proxy, sink) }
        assertTrue("${limited.used}", limited.used in 10_000_000L..11_000_000L)
    }

    @Test
    fun boostStartsWithOneMobileLane() {
        val clock = VirtualTime()
        val board = PartBoard(80L * 1024 * 1024, 1024 * 1024, 80, emptyList())
        val mobile = Mobile()
        val mobileRoutes = LinkedHashMap<Int, Long>()
        val listener = object : LaneListener {
            override fun onRoute(lane: Int, proxy: ProxyCandidate?) {
                if (proxy?.protocol == "mobile") mobileRoutes.putIfAbsent(lane, clock.now)
            }
        }
        val transport = object : PartTransport {
            override suspend fun fetch(proxy: ProxyCandidate?, sink: PartSink) {
                while (sink.room() > 0) {
                    delay(100)
                    sink.stored(minOf(sink.room(), 65_536L).toInt())
                }
            }
        }
        val error = clock.run {
            LaneScheduler(
                board, transport, Supply(proxies(0)), 8, true, 1.0, { false }, listener,
                nowMs = { clock.now }, maxLanes = 32, mobile = mobile
            ).run()
        }
        assertNull(error)
        assertEquals(setOf(32), mobileRoutes.filterValues { it == 0L }.keys)
        assertTrue("${mobile.used}", mobile.used > 0L)
    }

    @Test
    fun aLinkForOneAddressStaysOnWifi() {
        var asked = 0
        val (error, _) = boosted(Mobile()) { proxy, sink, _ -> if (proxy != null) { asked++; throw HttpStatusException(403) } else flow(sink) }
        assertNull(error)
        assertTrue("$asked", asked in 1..4)
    }

    @Test
    fun aServerThatAcceptsFewConnectionsIsNotAskedAgainAndAgain() {
        var open = 0
        var refused = 0
        val (error, _) = boosted(Mobile(on = false), parts = 160) { _, sink, _ ->
            if (open >= 5) { delay(200); refused++; throw HttpStatusException(503) }
            open++
            try { flow(sink) } finally { open-- }
        }
        assertNull(error)
        assertTrue("$refused refusals", refused <= 15)
    }

    @Test
    fun aPauseTheServerAsksForIsRespected() {
        var open = 0
        val refusals = ArrayList<Long>()
        val (error, _) = boosted(Mobile(on = false), parts = 160) { _, sink, clock ->
            if (open >= 5) { refusals += clock.now; throw HttpStatusException(429, retryAfterMs = 60_000) }
            open++
            try { flow(sink) } finally { open-- }
        }
        assertNull(error)
        assertTrue("$refusals", refusals.count { it in 1_000L..55_000L } <= 1)
    }
}
