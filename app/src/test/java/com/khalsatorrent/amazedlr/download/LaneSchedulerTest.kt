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
            LaneScheduler(board, transport, supply, 8, fallback, 1.0, stop, nowMs = { clock.now }).run()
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
            LaneScheduler(board, transport, Supply(proxies(0)), 8, true, 1.0, { false }, nowMs = { clock.now }).run()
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
}
