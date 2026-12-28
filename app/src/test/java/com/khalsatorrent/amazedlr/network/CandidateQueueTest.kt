package com.khalsatorrent.amazedlr.network

import com.khalsatorrent.amazedlr.core.ProxyCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CandidateQueueTest {
    private fun candidate(host: String, port: Int = 1080, protocol: String = "socks5", source: String = "Proxifly", country: String? = null) =
        ProxyCandidate("$protocol://$host:$port", protocol, host, port, country = country, source = source)

    private fun many(count: Int, protocol: String, source: String, first: Int) =
        (0 until count).map { candidate("$first.${it / 250}.${it % 250}.1", protocol = protocol, source = source) }

    private fun CandidateQueue.drain(limit: Int = Int.MAX_VALUE): List<ProxyCandidate> =
        generateSequence { next() }.take(limit).toList()

    @Test
    fun everyKindOfProxyIsTriedEarly() {
        // 1.0.1 would have spent the whole scan on the 5,000 SOCKS5 entries.
        val queue = CandidateQueue(seed = 5L)
        queue.offer(many(5000, "socks5", "Proxifly", 10))
        queue.offer(many(3000, "http", "IPLocate", 20))
        queue.offer(many(300, "socks4", "Proxifly", 30))
        val kinds = queue.drain(150).groupingBy { it.protocol }.eachCount()
        assertTrue(kinds.toString(), listOf("socks5", "http", "socks4").all { (kinds[it] ?: 0) >= 25 })
    }

    @Test
    fun shiftsTowardsTheGroupThatWorks() {
        val queue = CandidateQueue(seed = 9L)
        queue.offer(many(3000, "socks5", "Proxifly", 10))
        queue.offer(many(3000, "http", "IPLocate", 20))
        repeat(300) {
            val next = queue.next()!!
            queue.report(next, quality = if (next.protocol == "http" && it % 10 == 0) 2 else 0)
        }
        val http = queue.drain(200).count { it.protocol == "http" }
        assertTrue("only $http of 200", http > 140)
    }

    @Test
    fun mergesDuplicatesAndPrefersEntriesSeenOnBothLists() {
        val queue = CandidateQueue(seed = 1L)
        queue.offer(listOf(candidate("1.1.1.1", source = "IPLocate"), candidate("2.2.2.2", source = "IPLocate")))
        queue.offer(listOf(candidate("1.1.1.1", source = "Proxifly", country = "DE")))
        assertEquals(2, queue.size)
        val all = queue.drain()
        assertEquals(listOf("1.1.1.1", "2.2.2.2"), all.map { it.host }.sorted())
        assertEquals("DE", all.single { it.host == "1.1.1.1" }.country)
        assertEquals(0, queue.size)
    }

    @Test
    fun theMoreListsAProxyIsOn_theSoonerItIsTried() {
        val queue = CandidateQueue(seed = 7L)
        val all = many(2000, "socks5", "Proxifly", 10)
        queue.offer(all)
        for (list in listOf("IPLocate", "Databay", "Monosans")) queue.offer(all.take(100).map { it.copy(source = list) })
        queue.offer(all.take(100).map { it.copy(source = "Monosans") }) // the same list again proves nothing
        val often = all.take(100).map { it.url }.toSet()
        assertTrue(queue.drain(120).count { it.url in often } > 80)
    }

    @Test
    fun proxiesReachedOverTlsComeFirst_untilTheyDisappoint() {
        val queue = CandidateQueue(seed = 5L)
        queue.offer(many(3000, "socks4", "Databay", 10))
        queue.offer(many(600, "https", "Proxifly", 60))
        assertTrue(queue.drain(30).count { it.protocol == "https" } > 20)
        repeat(200) { queue.report(queue.next()!!, quality = 0) }
        assertTrue(queue.drain(50).count { it.protocol == "https" } < 45)
    }

    @Test
    fun remembersWhatWorkedInEarlierSearches() {
        fun offered(before: Map<String, CandidateQueue.Rate>) = CandidateQueue(seed = 9L, before).apply {
            offer(many(3000, "socks5", "Proxifly", 10))
            offer(many(3000, "http", "IPLocate", 20))
        }
        val first = offered(emptyMap())
        repeat(300) {
            val next = first.next()!!
            first.report(next, quality = if (next.protocol == "http" && it % 10 == 0) 2 else 0)
        }
        val http = offered(first.results()).drain(200).count { it.protocol == "http" }
        assertTrue("only $http of 200", http > 130)
    }

    @Test
    fun capsHostsWithManyPortsAndCrowdedNetworks() {
        val queue = CandidateQueue(seed = 2L)
        queue.offer((1..60).map { candidate("3.21.247.154", port = 1000 + it) })
        queue.offer((1..60).map { candidate("69.174.54.$it") })
        val all = queue.drain()
        assertEquals(CandidateQueue.MAX_PER_HOST, all.count { it.host == "3.21.247.154" })
        assertEquals(CandidateQueue.MAX_PER_NETWORK, all.count { it.host.startsWith("69.174.54.") })
    }

    @Test
    fun webServerPortsComeLast() {
        val queue = CandidateQueue(seed = 6L)
        queue.offer((0 until 1000).map { candidate("10.${it / 250}.${it % 250}.1", port = 80, protocol = "http") })
        queue.offer((0 until 1000).map { candidate("20.${it / 250}.${it % 250}.1", port = 3128, protocol = "http") })
        assertTrue(queue.drain(100).count { it.port == 3128 } > 65)
    }

    @Test
    fun restingProxiesAreSkipped() {
        val queue = CandidateQueue(seed = 6L) { it.host == "1.1.1.1" }
        queue.offer(listOf(candidate("1.1.1.1"), candidate("2.2.2.2")))
        assertEquals(listOf("2.2.2.2"), queue.drain().map { it.host })
    }

    @Test
    fun excludedAddressesAreNotOfferedAgain() {
        val queue = CandidateQueue(seed = 3L)
        queue.exclude(candidate("1.1.1.1"))
        queue.offer(listOf(candidate("1.1.1.1"), candidate("2.2.2.2")))
        assertEquals(listOf("2.2.2.2"), queue.drain().map { it.host })
        assertNull(queue.next())
    }

    @Test
    fun sameSeedGivesTheSameOrder() {
        fun order(seed: Long) = CandidateQueue(seed).apply { offer(many(200, "socks5", "Proxifly", 10)) }.drain().map { it.url }
        assertEquals(order(4L), order(4L))
        assertNotEquals(order(4L), order(5L))
    }
}
