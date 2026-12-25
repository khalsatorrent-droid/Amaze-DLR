package com.khalsatorrent.amazedlr.download

import com.khalsatorrent.amazedlr.network.LabProxy
import com.khalsatorrent.amazedlr.network.LabProxy.Behavior
import com.khalsatorrent.amazedlr.network.OkHttpProxyProber
import com.khalsatorrent.amazedlr.network.ProxyBook
import com.khalsatorrent.amazedlr.network.ProxyScanner
import com.khalsatorrent.amazedlr.network.ScanRequest
import com.khalsatorrent.amazedlr.network.ScanTuning
import com.khalsatorrent.amazedlr.stream.StreamFetcher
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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Random
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** A whole encrypted stream with the real code, over real sockets, through proxies that fail on purpose. */
class StreamLabTest {
    @get:Rule
    val temp = TemporaryFolder()
    private val cleanup = ArrayList<AutoCloseable>()
    private val key = ByteArray(16) { (it * 7).toByte() }
    private val plain = Random(9).let { random -> List(PARTS) { ByteArray(180_000 + random.nextInt(60_000)).also(random::nextBytes) } }

    @After
    fun tearDown() = cleanup.asReversed().forEach { runCatching { it.close() } }

    private fun encrypted(part: Int): ByteArray = Cipher.getInstance("AES/CBC/PKCS5Padding").run {
        init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(ByteArray(16).also { it[15] = part.toByte() }))
        doFinal(plain[part])
    }

    private fun server(): String {
        val parts = List(PARTS, ::encrypted)
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl!!.encodedPath
                if (path == "/list.m3u8") return MockResponse().setBody(
                    "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"secret\"\n" + parts.indices.joinToString("") { "#EXTINF:4,\n$it.ts\n" } + "#EXT-X-ENDLIST\n"
                )
                if (path == "/secret") return MockResponse().setBody(Buffer().write(key))
                val data = parts[path.removePrefix("/").removeSuffix(".ts").toInt()]
                val range = request.getHeader("Range")?.removePrefix("bytes=")?.split("-")
                val from = range?.get(0)?.toInt() ?: 0
                val to = minOf(range?.get(1)?.toIntOrNull() ?: data.lastIndex, data.lastIndex)
                return MockResponse().setResponseCode(if (range == null) 200 else 206)
                    .apply { if (range != null) setHeader("Content-Range", "bytes $from-$to/${data.size}") }
                    .setBody(Buffer().write(data, from, to - from + 1))
                    .throttleBody(16 * 1024, 40, TimeUnit.MILLISECONDS) // about 3 Mbps
            }
        }
        server.start()
        cleanup += AutoCloseable { server.shutdown() }
        return "http://localhost:${server.port}/list.m3u8"
    }

    private fun proxies(behavior: Behavior, protocol: String, count: Int, network: Int) =
        List(count) { LabProxy(protocol, behavior, "127.${network + it}.0.1").also { proxy -> cleanup += proxy } }

    private class Outcome(val error: String?, val video: ByteArray, val leftovers: Set<String>, val lanes: Int)

    private fun download(proxies: List<LabProxy>, stopAfter: Int = Int.MAX_VALUE, link: String = server()): Outcome = runBlocking(Dispatchers.Default) {
        val control = DownloadControl()
        val fetcher = StreamFetcher(emptyMap(), control)
        val tracks = fetcher.qualities(link).first().tracks.map(fetcher::open)
        val store = SegmentStore(temp.root, tracks)
        val done = store.resume(fetcher::whole)
        val board = SegmentBoard(store.segments.size, done)
        val saved = AtomicInteger()
        val transport = SegmentTransport(fetcher, board, store, control, onPart = { if (saved.incrementAndGet() >= stopAfter) control.paused = true })
        val book = ProxyBook()
        val sample = store.segments.first().url
        val size = fetcher.sizeOf(sample)
        val prober = SampleProber(OkHttpProxyProber(wholeFiles = true), board, transport)
        val finder = ProxyFinder(4, book, { request ->
            ProxyScanner(book, { flowOf(proxies.map { it.candidate }) }, prober, ScanTuning(checkers = 24)).scan(
                ScanRequest(ProxyScanner.target(sample, size, size), "localhost", request.count, 1.0, request.minSpeedMbps, 600, request.skip),
                onFound = request.onFound
            )
        })
        var lanes = 0
        val listener = object : LaneListener {
            override fun onRoute(lane: Int, proxy: com.khalsatorrent.amazedlr.core.ProxyCandidate?) { synchronized(control) { lanes = maxOf(lanes, lane + 1) } }
        }
        val error = withTimeout(90_000) {
            val search = launch { finder.run() }
            LaneScheduler(
                board, transport, finder, 5, proxies.isEmpty(), 1.0, { control.shouldStop }, listener,
                LaneTuning(warmUpMs = 200, paceMs = 400, worthTuningMs = 300), maxLanes = 32
            ).run().also { search.cancel() }
        }
        Outcome(error, store.files.single().readBytes(), temp.root.list()!!.toSet(), lanes)
    }

    private val whole get() = plain.fold(ByteArray(0)) { all, part -> all + part }

    @Test
    fun partsThroughFailingAndGoodProxiesBecomeTheSameVideo() {
        val good = proxies(Behavior.GOOD, "socks4", 3, network = 60)
        val outcome = download(proxies(Behavior.DIES, "http", 3, network = 20) + proxies(Behavior.HANGS, "socks5", 2, network = 40) + good)
        assertNull(outcome.error)
        assertArrayEquals(whole, outcome.video)
        assertTrue("good proxies did the work: ${good.map { it.bytes }}", good.sumOf { it.bytes } > 1_500_000)
        assertEquals(setOf("track0.part", "track0.part.done"), outcome.leftovers)
    }

    @Test
    fun withoutProxiesMoreDirectLanesOpen_andAPausedStreamContinues() {
        val link = server()
        val paused = download(emptyList(), stopAfter = 12, link = link)
        assertTrue("something is missing", paused.video.size < whole.size)
        val outcome = download(emptyList(), link = link)
        assertNull(outcome.error)
        assertArrayEquals(whole, outcome.video)
        assertTrue("${outcome.lanes} lanes", outcome.lanes > 5)
    }

    private companion object {
        const val PARTS = 60
    }
}
