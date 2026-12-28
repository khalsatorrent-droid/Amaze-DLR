package com.khalsatorrent.amazedlr.network

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.Random

/** Runs the real network code against local mock proxies over real sockets. */
class ProxyLabTest {
    private val file = ByteArray(2 * 1024 * 1024).also { Random(1L).nextBytes(it) }
    private val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
    private val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
    private val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
    private val cleanup = ArrayList<AutoCloseable>()

    @Test
    fun whenTheTestServerIsDownAnotherOneTakesOver() {
        MockWebServer().use { down ->
            MockWebServer().use { up ->
                repeat(2) { down.enqueue(MockResponse().setResponseCode(503)) }
                up.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 0-0/5").setBody("x"))
                val tests = listOf(PoolTest(down.url("/a").toString(), 1L), PoolTest(up.url("/b").toString(), 5L))
                assertEquals(5L, runBlocking { ProxyScanner.poolTest(tests) }.size)
                assertEquals("nobody answers", 1L, runBlocking { ProxyScanner.poolTest(tests.take(1)) }.size)
            }
        }
    }

    @After
    fun tearDown() = cleanup.asReversed().forEach { runCatching { it.close() } }

    private fun origin(https: Boolean): ProbeTarget {
        val server = MockWebServer()
        if (https) server.useHttps(serverTls.sslSocketFactory(), false)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val (from, to) = request.getHeader("Range")!!.removePrefix("bytes=").split("-").map(String::toInt)
                return MockResponse().setResponseCode(206)
                    .setHeader("Content-Range", "bytes $from-$to/${file.size}")
                    .setBody(Buffer().write(file, from, to - from + 1))
            }
        }
        server.start()
        cleanup += AutoCloseable { server.shutdown() }
        val scheme = if (https) "https" else "http"
        return ProbeTarget("$scheme://localhost:${server.port}/file.bin", file.size.toLong(), 524_288L, 524_288L)
    }

    private fun proxy(protocol: String, behavior: LabProxy.Behavior = LabProxy.Behavior.GOOD, address: String = "127.0.0.1") =
        LabProxy(protocol, behavior, address, serverTls.sslSocketFactory()).also { cleanup += it }

    private fun OkHttpClient.trusting(): OkHttpClient =
        newBuilder().sslSocketFactory(tlsFactory, clientTls.trustManager).build()

    // One factory for all clients: OkHttp only reuses a connection when it is the same object.
    private val tlsFactory = clientTls.sslSocketFactory()

    private fun prober() = OkHttpProxyProber(clientFor = { NetworkClients.proxyTestClient(it).trusting() })

    @Test
    fun everyProtocolWorks_andTheSpeedTestReusesTheCheckedConnection() = runBlocking {
        for (https in listOf(true, false)) {
            val target = origin(https)
            for (protocol in if (https) listOf("http", "https", "socks5", "socks4") else listOf("http", "socks5", "socks4")) {
                val label = "$protocol, https=$https"
                val proxy = proxy(protocol)
                val prober = prober()
                val check = prober.check(proxy.candidate, target)
                assertTrue("$label: $check", check is ProxyCheck.Usable)
                val measure = prober.measure(proxy.candidate, target, 1.0)
                assertTrue("$label: $measure", measure is ProxyMeasure.Measured && measure.rateMbps > 5.0)
                assertEquals("$label: connections", 1, proxy.connections)
            }
        }
    }

    @Test
    fun okHttpAloneCannotUseSocks4() {
        // Why Socks4.kt exists: with java.net.Proxy, every SOCKS4 proxy failed in 1.0.1.
        val target = origin(https = true)
        val proxy = proxy("socks4")
        val client = OkHttpClient.Builder()
            .proxy(Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved("127.0.0.1", proxy.port)))
            .build().trusting()
        val call = client.newCall(Request.Builder().url(target.url).header("Range", "bytes=0-0").build())
        assertThrows(IOException::class.java) { call.execute().close() }
        assertEquals(1, proxy.connections)
    }

    @Test
    fun socks4ProxiesNeverShareAConnection() = runBlocking {
        val target = origin(https = true)
        val proxies = List(3) { proxy("socks4") }
        val prober = prober()
        proxies.forEach { assertTrue(prober.check(it.candidate, target) is ProxyCheck.Usable) }
        assertEquals(listOf(1, 1, 1), proxies.map { it.connections })
    }

    @Test
    fun rejectsProxiesThatAnswerWithSomethingElse() = runBlocking {
        val target = origin(https = false)
        val page = prober().check(proxy("http", LabProxy.Behavior.LOGIN_PAGE).candidate, target)
        assertEquals(ProxyCheck.Rejected("HTTP 200"), page)
        val altered = prober().measure(proxy("http", LabProxy.Behavior.ALTERS_CONTENT).candidate, target, 1.0)
        assertEquals(ProxyMeasure.Rejected("Altered content"), altered)
    }

    @Test
    fun givesUpEarlyOnSlowProxies() = runBlocking {
        val target = origin(https = true)
        val slow = proxy("socks5", LabProxy.Behavior.SLOW).candidate
        val prober = prober()
        assertTrue(prober.check(slow, target) is ProxyCheck.Usable)
        val started = System.nanoTime()
        assertEquals(ProxyMeasure.Rejected("Too slow"), prober.measure(slow, target, 1.0))
        assertTrue((System.nanoTime() - started) / 1e9 < 2.5)
    }

    private fun scan(lists: ProxyFeeds, target: ProbeTarget, book: ProxyBook = ProxyBook(), count: Int = 3, stop: () -> Boolean = { false }) =
        runBlocking {
            val started = System.nanoTime()
            val outcome = ProxyScanner(book, lists, prober()).scan(
                ScanRequest(target, "localhost", count, 1.0, maxCandidates = 600), shouldStop = stop
            )
            outcome to (System.nanoTime() - started) / 1e9
        }

    @Test
    fun fullScanFindsTheWorkingProxies_withoutWaitingForStalledOnesOrASlowList() {
        val target = origin(https = true)
        val good = listOf("http", "https", "socks5", "socks4").mapIndexed { i, protocol -> proxy(protocol, address = "127.${10 + i}.0.1") }
        val stalled = (0 until 15).map { proxy("socks5", LabProxy.Behavior.STALLS, "127.${50 + it}.0.1") }
        val closed = (0 until 40).map { proxy("http", address = "127.${100 + it}.0.1").also { p -> p.close() } }
        val lists = ProxyFeeds {
            flow {
                emit((good + stalled + closed).map { it.candidate })
                awaitCancellation() // the other lists never answer
            }
        }
        val book = ProxyBook()
        val (outcome, seconds) = scan(lists, target, book, count = 4)
        assertEquals(good.map { it.candidate.url }.toSet(), outcome.found.map { it.url }.toSet())
        assertTrue("took $seconds s", seconds < 4.0)
        assertEquals(good.map { it.candidate.url }.toSet(), book.candidates("localhost").map { it.url }.toSet())
        assertTrue(closed.all { book.rests(it.candidate.url, "localhost") })
    }

    @Test
    fun stopsAtOnceWhenTheDownloadIsPaused() {
        val stalled = (0 until 20).map { proxy("http", LabProxy.Behavior.STALLS, "127.${50 + it}.0.1").candidate }
        val started = System.nanoTime()
        val (outcome, seconds) = scan({ flowOf(stalled) }, origin(https = true), stop = { System.nanoTime() - started > 500_000_000L })
        assertTrue(outcome.found.isEmpty())
        assertTrue("took $seconds s", seconds < 1.5)
    }

    @Test
    fun noticesALinkThatOnlyWorksFromThisAddress() {
        val server = MockWebServer()
        server.useHttps(serverTls.sslSocketFactory(), false)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(403)
        }
        server.start()
        cleanup += AutoCloseable { server.shutdown() }
        val proxies = (0 until 12).map { proxy("http", address = "127.${10 + it}.0.1").candidate }
        val target = ProbeTarget("https://localhost:${server.port}/file.bin", 5_000_000L, 524_288L, 524_288L)
        val book = ProxyBook()
        val (outcome, _) = scan({ flowOf(proxies) }, target, book)
        assertTrue(outcome.addressBound)
        // The proxies themselves are fine for other servers.
        assertTrue(proxies.any { book.rests(it.url, "localhost") } && proxies.none { book.rests(it.url, "other.example") })
    }

    @Test
    fun knockingTellsOpenFromClosedPorts() = runBlocking {
        val open = proxy("http")
        val closed = proxy("http").also { it.close() }
        assertTrue(Knocker.knock("127.0.0.1", open.port, 1_000))
        assertFalse(Knocker.knock("127.0.0.1", closed.port, 1_000))
        assertFalse(Knocker.knock("not an address", 80, 1_000))
    }
}
