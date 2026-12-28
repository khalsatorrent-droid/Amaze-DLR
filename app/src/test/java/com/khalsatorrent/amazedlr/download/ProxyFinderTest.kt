package com.khalsatorrent.amazedlr.download

import com.khalsatorrent.amazedlr.core.ProxyCandidate
import com.khalsatorrent.amazedlr.network.ProxyBook
import com.khalsatorrent.amazedlr.network.ScanOutcome
import com.khalsatorrent.amazedlr.sim.VirtualTime
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProxyFinderTest {
    private val clock = VirtualTime()
    private val book = ProxyBook { clock.now }
    private var next = 0

    private fun proxy(id: Int, mbps: Double = 5.0) = ProxyCandidate("http://10.${id % 250}.0.1:$id", "http", "10.${id % 250}.0.1", id, speedMbps = mbps)

    /** Every search finds what it was asked for, one proxy every 100 ms. */
    private fun finder(allowed: () -> Boolean = { true }) = ProxyFinder(7, book, { request ->
        repeat(request.count) {
            delay(100)
            request.onFound(proxy(++next))
        }
        ScanOutcome(emptyList())
    }, allowed = allowed, nowMs = { clock.now })

    private fun with(finder: ProxyFinder, test: suspend () -> Unit) = clock.run {
        coroutineScope {
            val search = launch { finder.run() }
            test()
            search.cancel()
        }
    }

    @Test
    fun collectsThreeGoodProxiesForEveryLane() {
        val finder = finder()
        with(finder) {
            delay(1_000)
            repeat(7) { assertNotNull(finder.take()) }
            delay(20_000)
            assertEquals(7, finder.activeCount)
            assertEquals(14, finder.readyCount)
        }
        assertTrue("enough is enough: $next", next <= 23)
    }

    @Test
    fun deadProxiesLeaveTheReserveBeforeALaneGetsThem() {
        val dead = HashSet<String>()
        val finder = ProxyFinder(7, book, { request ->
            repeat(request.count) {
                delay(100)
                request.onFound(proxy(++next))
            }
            ScanOutcome(emptyList())
        }, verify = { it.url !in dead }, nowMs = { clock.now })
        with(finder) {
            delay(20_000)
            assertTrue(finder.readyCount >= 14)
            (1..next step 2).forEach { dead += proxy(it).url }
            delay(120_000)
            val given = generateSequence { finder.take() }.take(7).toList()
            assertEquals(7, given.size)
            assertTrue(given.none { it.url in dead })
        }
    }

    @Test
    fun withoutANetworkTheReserveIsNotThrownAwayAtOnce() {
        var online = true
        val finder = ProxyFinder(7, book, { request ->
            if (online) repeat(request.count) { request.onFound(proxy(++next)) }
            ScanOutcome(emptyList())
        }, verify = { online }, nowMs = { clock.now })
        with(finder) {
            delay(5_000)
            val before = finder.readyCount
            delay(42_000)
            online = false
            delay(5_000)
            assertEquals(before, finder.readyCount)
        }
    }

    @Test
    fun aTiredProxyComesBackAfterARest_aUselessOneDoesNot() {
        val finder = finder()
        with(finder) {
            delay(1_000)
            val good = finder.take()!!
            val useless = finder.take()!!
            assertTrue(finder.rest(good, "slowed down", 5_000_000))
            assertFalse(finder.rest(useless, "stalled", 10_000))
            assertEquals(1, finder.restingCount)
            assertTrue(book.rests(useless.url, "any.example"))
            assertFalse(book.rests(good.url, "any.example"))
            delay(16_000)
            val again = generateSequence { finder.take() }.map { it.url }.toList()
            assertTrue(good.url in again)
            assertFalse(useless.url in again)
        }
    }

    @Test
    fun aUsefulProxyThatBrokeMayBeFoundAgain() {
        val skipped = ArrayList<Set<String>>()
        val finder = ProxyFinder(7, book, { request ->
            skipped += request.skip
            repeat(request.count) { delay(100); request.onFound(proxy(++next)) }
            ScanOutcome(emptyList())
        }, nowMs = { clock.now })
        with(finder) {
            delay(1_000)
            val useful = finder.take()!!
            val useless = finder.take()!!
            finder.retire(useful, "stalled", 5_000_000)
            finder.retire(useless, "stalled", 0)
            delay(30_000)
            repeat(12) { finder.take() }
            delay(30_000)
            assertFalse(useful.url in skipped.last())
            assertTrue(useless.url in skipped.last())
        }
    }

    @Test
    fun switchedOffItHandsOutNothing_andTheReserveIsOpenToOtherDownloads() {
        var allowed = true
        val finder = finder { allowed }
        with(finder) {
            delay(3_000)
            val mine = finder.take()!!
            assertFalse("at work for one download only", book.reserve(mine.url))
            assertTrue("in reserve for all", book.reserve(proxy(if (mine.port == 1) 2 else 1).url))
            allowed = false
            assertFalse(finder.available)
            assertNull(finder.take())
            allowed = true
            assertNotNull(finder.take())
        }
        assertEquals("everything is given back", 0, (1..next).count { it > 2 && book.isBusy(proxy(it).url) })
    }
}
