package com.khalsatorrent.amazedlr.network

import com.khalsatorrent.amazedlr.core.ProxyCandidate
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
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
        return ProbeTarget("$scheme://localhost:${server.port}/file.bin", file.size.toLong(), 262_144L, 262_144L)
    }

    private fun proxy(protocol: String, behavior: LabProxy.Behavior = LabProxy.Behavior.GOOD, address: String = "127.0.0.1") =
        LabProxy(protocol, behavior, address).also { cleanup += it }

    private fun OkHttpClient.trusting(): OkHttpClient =
        newBuilder().sslSocketFactory(tlsFactory, clientTls.trustManager).build()

    // One factory for all clients: OkHttp only reuses a connection when it is the same object.
    private val tlsFactory = clientTls.sslSocketFactory()

    private fun prober() = OkHttpProxyProber(clientFor = { NetworkClients.proxyTestClient(it).trusting() })

    @Test
    fun everyProtocolWorks_andTheSpeedTestReusesTheCheckedConnection() = runBlocking {
        for (https in listOf(true, false)) {
            val target = origin(https)
            for (protocol in listOf("http", "socks5", "socks4")) {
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

    @Test
    fun fullScanFindsTheWorkingProxies_withoutWaitingForStalledOnesOrASlowList() = runBlocking {
        val target = origin(https = true)
        val good = listOf("http", "socks5", "socks4").mapIndexed { i, protocol -> proxy(protocol, address = "127.${10 + i}.0.1") }
        val stalled = (0 until 40).map { proxy("socks5", LabProxy.Behavior.STALLS, "127.${50 + it}.0.1") }
        val lists = object : ProxyFeeds {
            override fun lists(): Flow<List<ProxyCandidate>> = flow {
                emit((good + stalled).map { it.candidate })
                awaitCancellation() // the other lists never answer
            }
        }
        val started = System.nanoTime()
        val outcome = ProxyScanner(lists, prober()).scan(target.url, target.fileSize, 3, 1.0, 600, target.partBytes)
        val seconds = (System.nanoTime() - started) / 1e9
        assertEquals(good.map { it.candidate.url }.toSet(), outcome.selected.map { it.url }.toSet())
        assertTrue("took $seconds s", seconds < 3.0)
    }

    @Test
    fun stopsAtOnceWhenTheDownloadIsPaused() = runBlocking {
        val target = origin(https = true)
        val stalled = (0 until 20).map { proxy("http", LabProxy.Behavior.STALLS, "127.${50 + it}.0.1").candidate }
        val started = System.nanoTime()
        val outcome = ProxyScanner({ flowOf(stalled) }, prober()).scan(
            target.url, target.fileSize, 3, 1.0, 600, target.partBytes,
            shouldStop = { System.nanoTime() - started > 500_000_000L }
        )
        assertTrue(outcome.selected.isEmpty())
        assertTrue((System.nanoTime() - started) / 1e9 < 1.5)
    }

    @Test
    fun reportsWhichSavedProxiesStoppedWorking() = runBlocking {
        val target = origin(https = true)
        val alive = proxy("http", address = "127.10.0.1").candidate
        val gone = proxy("http", address = "127.11.0.1").also { it.close() }.candidate
        val outcome = ProxyScanner({ flowOf(emptyList()) }, prober())
            .scan(target.url, target.fileSize, 3, 1.0, 600, target.partBytes, cached = listOf(gone, alive))
        assertEquals(listOf(alive.url), outcome.selected.map { it.url })
        assertEquals(setOf(gone.url), outcome.failedWarm)
    }
}
