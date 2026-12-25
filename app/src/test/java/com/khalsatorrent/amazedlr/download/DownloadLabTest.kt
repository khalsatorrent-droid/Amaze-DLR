package com.khalsatorrent.amazedlr.download

import com.khalsatorrent.amazedlr.core.ProxyCandidate
import com.khalsatorrent.amazedlr.network.LabProxy
import com.khalsatorrent.amazedlr.network.LabProxy.Behavior
import com.khalsatorrent.amazedlr.network.ProxyFeeds
import com.khalsatorrent.amazedlr.network.ProxyBook
import com.khalsatorrent.amazedlr.network.ProxyScanner
import com.khalsatorrent.amazedlr.network.ScanRequest
import com.khalsatorrent.amazedlr.network.ScanTuning
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.util.Random
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Complete downloads with the real code, over real sockets, through proxies that fail on purpose. */
class DownloadLabTest {
    private val file = ByteArray(10 * 1024 * 1024).also { Random(7L).nextBytes(it) }
    private val received = ByteArray(file.size)
    private val cleanup = ArrayList<AutoCloseable>()
    private val clients = ConcurrentHashMap.newKeySet<String>()

    @After
    fun tearDown() = cleanup.asReversed().forEach { runCatching { it.close() } }

    /** Serves [file] at about 5 Mbps per connection. */
    private fun origin(): String {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.sequenceNumber == 0) clients += request.requestLine + System.nanoTime()
                val (from, to) = request.getHeader("Range")!!.removePrefix("bytes=").split("-").map(String::toInt)
                return MockResponse().setResponseCode(206)
                    .setHeader("Content-Range", "bytes $from-$to/${file.size}")
                    .setBody(Buffer().write(file, from, to - from + 1))
                    .throttleBody(32 * 1024, 50, TimeUnit.MILLISECONDS)
            }
        }
        server.start()
        cleanup += AutoCloseable { server.shutdown() }
        return "http://localhost:${server.port}/file.bin"
    }

    private fun proxies(behavior: Behavior, protocol: String, count: Int, network: Int) =
        List(count) { LabProxy(protocol, behavior, "127.${network + it}.0.1").also { proxy -> cleanup += proxy } }

    private class Outcome(val error: String?, val retired: List<String>, val served: Set<String>)

    private fun download(feeds: ProxyFeeds, fallback: Boolean): Outcome = runBlocking(Dispatchers.Default) {
        val url = origin()
        val chunk = 1024L * 1024L
        val retired = ArrayList<String>()
        val served = ConcurrentHashMap.newKeySet<String>()
        val control = DownloadControl()
        val book = ProxyBook()
        val finder = ProxyFinder(4, book, { request ->
            ProxyScanner(book, feeds, tuning = ScanTuning(checkers = 24)).scan(
                ScanRequest(
                    ProxyScanner.target(url, file.size.toLong(), chunk), "localhost", request.count, 1.0,
                    request.minSpeedMbps, 600, request.skip
                ),
                onFound = request.onFound
            )
        }, { _, reason, _ -> synchronized(retired) { retired += reason } })
        val board = PartBoard(file.size.toLong(), chunk, 10, emptyList())
        val transport = HttpPartTransport(url, { buffer: ByteBuffer, position: Long ->
            val count = buffer.remaining()
            buffer.get(received, position.toInt(), count)
            count
        }, control)
        val listener = object : LaneListener {
            override fun onRoute(lane: Int, proxy: ProxyCandidate?) {
                if (proxy != null) served += proxy.url
            }
        }
        val tuning = LaneTuning(warmUpMs = 200, paceMs = 400, worthTuningMs = 500)
        val error = withTimeout(60_000) {
            val search = launch { finder.run() }
            LaneScheduler(board, transport, finder, 5, fallback, 1.0, { control.shouldStop }, listener, tuning, maxLanes = 32).run()
                .also { search.cancel() }
        }
        Outcome(error, retired, served)
    }

    @Test
    fun failedProxiesAreReplaced_andTheFileIsIdentical() {
        val dying = proxies(Behavior.DIES, "http", 4, network = 20)
        val hanging = proxies(Behavior.HANGS, "socks5", 2, network = 40)
        val good = proxies(Behavior.GOOD, "socks4", 2, network = 60)
        val all = dying + hanging + good
        val outcome = download({ flowOf(all.map { it.candidate }) }, fallback = false)

        assertNull(outcome.error)
        assertArrayEquals(file, received)
        assertTrue("retired: ${outcome.retired}", outcome.retired.isNotEmpty())
        assertTrue("used: ${outcome.served}", outcome.served.size > 4)
        assertTrue("good proxies did the work", good.sumOf { it.bytes } > 2_000_000)
    }

    @Test
    fun withoutAnyProxyTheLanesDownloadDirectly_eachOnItsOwnConnection() {
        val outcome = download({ flowOf(emptyList()) }, fallback = true)
        assertNull(outcome.error)
        assertArrayEquals(file, received)
        assertEquals(emptyList<String>(), outcome.retired)
        // The server gives each connection 5 Mbps, so more than the usual five lanes pay off.
        assertTrue("${clients.size} connections", clients.size > 9)
    }
}
