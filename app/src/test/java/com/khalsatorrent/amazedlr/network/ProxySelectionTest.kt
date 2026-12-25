package com.khalsatorrent.amazedlr.network

import com.khalsatorrent.amazedlr.core.ProxyCandidate
import org.junit.Assert.assertEquals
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
    fun parsePlainFeed_parsesIpLocateLinesAndRejectsJunk() {
        val body = """
            # IPLocate plain-text list
            18.230.23.72:42125
            8.213.195.191:8443

            not-a-proxy
            1.2.3.4:0
            1.2.3.4:70000
            300.1.1.1:8080
            1.2.3.4:8080:90
            5.6.7.8:3128
        """.trimIndent() + "\r\n\r\n"

        val parsed = ProxyListClient().parsePlainFeed(body, "socks5")

        assertEquals(
            listOf("18.230.23.72:42125", "8.213.195.191:8443", "5.6.7.8:3128"),
            parsed.map { it.displayHost }
        )
        assertEquals("socks5://18.230.23.72:42125", parsed.first().url)
        assertTrue(parsed.all { it.protocol == "socks5" })
        assertTrue(parsed.all { it.source == ProxyListClient.IPLOCATE_LABEL })
        assertTrue(parsed.all { it.anonymity == "anonymous" })
    }

    @Test
    fun parsePlainFeed_skipsUnsupportedTlsToProxyProtocol() {
        val client = ProxyListClient()
        assertTrue(client.parsePlainFeed("1.2.3.4:8080\n", "https").isEmpty())
        assertTrue(client.parsePlainFeed("", "http").isEmpty())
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
