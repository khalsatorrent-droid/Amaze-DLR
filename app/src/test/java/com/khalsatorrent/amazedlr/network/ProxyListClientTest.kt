package com.khalsatorrent.amazedlr.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProxyListClientTest {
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
}
