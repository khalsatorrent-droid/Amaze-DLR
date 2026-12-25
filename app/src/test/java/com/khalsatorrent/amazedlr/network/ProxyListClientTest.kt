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
        assertTrue(client.parsePlainFeed("1.2.3.4:8080\n", "ftp").isEmpty())
        assertEquals("https://1.2.3.4:8080", client.parsePlainFeed("1.2.3.4:8080\n", "https").single().url)
    }

    @Test
    fun parsePlainFeed_neverTakesPrivateAddresses() {
        val body = listOf("192.168.1.1", "10.0.0.7", "172.16.0.1", "127.0.0.1", "169.254.1.1", "100.64.0.1", "0.0.0.0", "224.0.0.1", "8.8.8.8")
            .joinToString("\n") { "$it:8080" }
        assertEquals(listOf("8.8.8.8"), ProxyListClient().parsePlainFeed(body, "http").map { it.host })
        assertTrue(ProxyListClient().parsePlainFeed("", "http").isEmpty())
    }
}
