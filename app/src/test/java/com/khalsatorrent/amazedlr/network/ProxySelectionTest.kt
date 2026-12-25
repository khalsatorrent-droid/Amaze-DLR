package com.khalsatorrent.amazedlr.network

import com.khalsatorrent.amazedlr.core.ProxyCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProxySelectionTest {

    private fun candidate(
        host: String,
        port: Int = 1080,
        protocol: String = "socks5",
        anonymity: String = "transparent",
        speed: Double = 3.0
    ) = ProxyCandidate(
        url = "$protocol://$host:$port",
        protocol = protocol,
        host = host,
        port = port,
        anonymity = anonymity,
        speedMbps = speed,
        lastTestedAt = 1L
    )

    @Test
    fun buildCandidates_deduplicatesAndPrefersSocks5ForHttpsTargets() {
        val client = ProxyListClient()
        val socks = listOf(candidate("10.0.0.1", 1080, "socks5"), candidate("10.0.0.2", 1080, "socks5"))
        val httpElite = listOf(candidate("20.0.0.1", 8080, "http", "elite"))
        val httpTransparent = listOf(candidate("30.0.0.1", 8080, "http", "transparent"))
        val socks4 = listOf(candidate("40.0.0.1", 1081, "socks4"))

        val ordered = client.buildCandidates(
            lists = listOf(httpTransparent, socks, httpElite, socks4),
            targetIsHttps = true,
            seed = 7L
        )

        assertEquals(5, ordered.size)
        assertEquals(5, ordered.map { it.url }.distinct().size)
        assertEquals(setOf("10.0.0.1", "10.0.0.2"), ordered.take(2).map { it.host }.toSet())
        assertEquals("20.0.0.1", ordered[2].host)
        assertEquals("30.0.0.1", ordered[3].host)
        assertEquals("40.0.0.1", ordered[4].host)
    }

    @Test
    fun buildCandidates_prefersHttpEliteForPlainHttpTargets() {
        val client = ProxyListClient()
        val lists = listOf(
            listOf(candidate("10.0.0.1", 1080, "socks5")),
            listOf(candidate("20.0.0.1", 8080, "http", "transparent")),
            listOf(candidate("30.0.0.1", 8080, "http", "elite")),
            listOf(candidate("10.0.0.1", 1080, "socks5"))
        )

        val ordered = client.buildCandidates(lists, targetIsHttps = false, seed = 3L)

        assertEquals(3, ordered.size)
        assertEquals("30.0.0.1", ordered[0].host)
        assertEquals("20.0.0.1", ordered[1].host)
        assertEquals("10.0.0.1", ordered[2].host)
    }

    @Test
    fun buildCandidates_isDeterministicForSameSeedAndShufflesWithinTier() {
        val client = ProxyListClient()
        val socks = (0 until 12).map { candidate("10.1.0.$it", 1080 + it, "socks5") }
        val lists = listOf(socks)

        val first = client.buildCandidates(lists, targetIsHttps = true, seed = 99L)
        val second = client.buildCandidates(lists, targetIsHttps = true, seed = 99L)
        val different = client.buildCandidates(lists, targetIsHttps = true, seed = 100L)

        assertEquals(first.map { it.url }, second.map { it.url })
        assertNotEquals(first.map { it.url }, different.map { it.url })
    }

    @Test
    fun selectDiverse_prefersSpeedButSpreadsAcrossSubnets() {
        val found = listOf(
            candidate("10.0.1.1", speed = 5.0),
            candidate("10.0.2.2", speed = 4.8),
            candidate("20.1.1.1", speed = 4.0),
            candidate("30.2.2.2", speed = 3.0)
        )

        val selected = ProxyScanner.selectDiverse(found, 3)
        assertEquals(listOf("10.0.1.1", "20.1.1.1", "30.2.2.2"), selected.map { it.host })
    }

    @Test
    fun selectDiverse_fillsSecondPassWhenSubnetsRunOut() {
        val found = listOf(
            candidate("10.0.1.1", speed = 5.0),
            candidate("10.0.2.2", speed = 4.8),
            candidate("20.1.1.1", speed = 4.0)
        )

        val selected = ProxyScanner.selectDiverse(found, 3)
        assertEquals(3, selected.size)
        assertEquals(setOf("10.0.1.1", "10.0.2.2", "20.1.1.1"), selected.map { it.host }.toSet())
    }

    @Test
    fun selectDiverse_handlesEmptyAndZeroRequests() {
        assertTrue(ProxyScanner.selectDiverse(emptyList(), 5).isEmpty())
        val found = listOf(candidate("10.0.1.1"))
        assertTrue(ProxyScanner.selectDiverse(found, 0).isEmpty())
        assertEquals(1, ProxyScanner.selectDiverse(found, 8).size)
    }
}
