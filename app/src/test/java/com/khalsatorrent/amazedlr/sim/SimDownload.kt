package com.khalsatorrent.amazedlr.sim

import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.core.ProxyCandidate
import com.khalsatorrent.amazedlr.core.ProxyGate
import com.khalsatorrent.amazedlr.download.FinderTuning
import com.khalsatorrent.amazedlr.download.LaneListener
import com.khalsatorrent.amazedlr.download.LaneScheduler
import com.khalsatorrent.amazedlr.download.LaneTuning
import com.khalsatorrent.amazedlr.download.PartBoard
import com.khalsatorrent.amazedlr.download.PartSink
import com.khalsatorrent.amazedlr.download.PartTransport
import com.khalsatorrent.amazedlr.download.ProxyFinder
import com.khalsatorrent.amazedlr.download.SampleProber
import com.khalsatorrent.amazedlr.download.SegmentBoard
import com.khalsatorrent.amazedlr.network.ProxyBook
import com.khalsatorrent.amazedlr.network.ProxyScanner
import com.khalsatorrent.amazedlr.network.ScanRequest
import com.khalsatorrent.amazedlr.network.ScanTuning
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.IOException
import kotlin.math.min

/** What one simulated download looked like. */
class DownloadResult(
    val seconds: Double,
    val viaProxies: Double,
    /** Average share of proxy lanes that were really running on a proxy. */
    val laneShare: Double,
    val wastedBytes: Double,
    val retired: Int
)

internal const val LANES = 8
private const val GATE = 1.0

/** Mobile data without a limit. */
object SimMobile : com.khalsatorrent.amazedlr.download.MobileRoute {
    private val data = ProxyCandidate("mobile://data", "mobile", "data", 0)
    override fun route() = data
    override fun spend(bytes: Int) = true
    override val maxLanes = 12
}

/** Runs the app's real scheduler, proxy finder and scanner against [SimWorld]. */
class SimDownload(
    private val world: SimWorld,
    private val clock: VirtualTime,
    private val fileSize: Long,
    private val lanes: LaneTuning = LaneTuning(),
    private val finder: FinderTuning = FinderTuning(),
    private val fallback: Boolean = true,
    private val book: ProxyBook = ProxyBook { clock.now },
    private val maxLanes: Int = 32,
    private val boost: Boolean = false
) {
    suspend fun run(seed: Long): DownloadResult = coroutineScope {
        val chunk = Format.computeChunkSize(fileSize, LANES)
        val board = PartBoard(fileSize, chunk, Format.chunkCount(fileSize, chunk), emptyList())
        var proxyBytes = 0L
        var laneTime = 0.0
        var retired = 0
        val onProxySince = LongArray(maxLanes + 32) { -1L }
        val listener = object : LaneListener {
            override fun onRoute(lane: Int, proxy: ProxyCandidate?) {
                if (onProxySince[lane] >= 0) laneTime += clock.now - onProxySince[lane]
                onProxySince[lane] = if (proxy != null) clock.now else -1L
            }
        }
        val transport = object : PartTransport {
            override suspend fun fetch(proxy: ProxyCandidate?, sink: PartSink) {
                val wanted = sink.endExclusive - sink.from
                world.download(proxy, wanted, 5_000L, 8_000L) { count ->
                    var left = count.toLong()
                    while (left > 0) {
                        val useful = min(left, sink.room())
                        if (useful <= 0) break
                        if (proxy != null && proxy.protocol != "mobile") proxyBytes += useful
                        sink.stored(useful.toInt())
                        left -= useful
                    }
                    sink.room() > 0
                }
            }
        }
        val prober = SampleProber(world, board, transport, nowMs = { clock.now })
        val supply = ProxyFinder(LANES - 1, book, { request ->
            ProxyScanner(book, world, prober, ScanTuning.background(request.round), clock, { clock.now }, { seed + request.round }).scan(
                ScanRequest(
                    target = ProxyScanner.target(world.target.url, fileSize, 4_194_304L),
                    server = "files.example",
                    count = request.count,
                    gateMbps = GATE,
                    neededMbps = request.minSpeedMbps,
                    maxCandidates = ProxyGate.DEFAULT_SCAN_LIMIT,
                    skip = request.skip
                ),
                onFound = request.onFound
            )
        }, { _, _, _ -> retired++ }, finder, nowMs = { clock.now })
        val started = clock.now
        val search = launch { supply.run() }
        val error = LaneScheduler(board, transport, supply, LANES, fallback, GATE, { false }, listener, lanes, { clock.now }, maxLanes, if (boost) SimMobile else null).run()
        search.cancel()
        check(error == null) { "download failed: $error" }
        check(board.isDone)
        for (lane in onProxySince.indices) if (onProxySince[lane] >= 0) laneTime += clock.now - onProxySince[lane]
        val millis = (clock.now - started).toDouble()
        DownloadResult(millis / 1000, proxyBytes.toDouble() / fileSize, laneTime / millis / (LANES - 1), 0.0, retired)
    }
}

/** 1.1.0: scan first, then two tries per proxy from the start of the part, then direct for good. */
class LegacyDownload(private val world: SimWorld, private val clock: VirtualTime, private val fileSize: Long) {
    suspend fun run(seed: Long): DownloadResult = coroutineScope {
        val chunk = (fileSize / (LANES * 8) / 65_536L).coerceIn(1L, 128L) * 65_536L
        val started = clock.now
        val proxies = ProxyScanner(ProxyBook { clock.now }, world, world, ScanTuning(), clock, { clock.now }, { seed }).scan(
            ScanRequest(ProxyScanner.target(world.target.url, fileSize, chunk), "files.example", LANES - 1, GATE, maxCandidates = ProxyGate.DEFAULT_SCAN_LIMIT)
        ).found
        val pending = ArrayDeque((0 until Format.chunkCount(fileSize, chunk)).toList())
        var running = 0
        var proxyBytes = 0L
        var wasted = 0.0
        var laneTime = 0.0
        var lost = 0
        repeat(LANES) { lane ->
            launch {
                var proxy = if (lane == 0) null else proxies.getOrNull(lane - 1)
                val since = clock.now
                if (proxy != null) running++
                while (true) {
                    val part = pending.removeFirstOrNull() ?: break
                    val length = Format.chunkLength(part, chunk, fileSize)
                    var tries = 0
                    while (true) {
                        var got = 0L
                        try {
                            world.download(proxy, length, 8_000L, 20_000L) { got += it; true }
                            if (proxy != null) proxyBytes += length
                            break
                        } catch (_: IOException) {
                            wasted += got
                            if (++tries >= 2 && proxy != null) {
                                laneTime += clock.now - since
                                proxy = null
                                lost++
                            } else {
                                delay(150)
                            }
                        }
                    }
                }
                if (proxy != null) laneTime += clock.now - since
            }
        }.let { }
        coroutineContext[kotlinx.coroutines.Job]!!.children.forEach { it.join() }
        val millis = (clock.now - started).toDouble()
        DownloadResult(millis / 1000, proxyBytes.toDouble() / fileSize, laneTime / millis / (LANES - 1), wasted, lost)
    }
}

/** A video stream of [parts] small files over the app's lanes. */
class SimStream(private val world: SimWorld, private val clock: VirtualTime, private val parts: Int, private val partBytes: Long, private val maxLanes: Int = 32) {
    suspend fun run(seed: Long): DownloadResult = coroutineScope {
        val board = SegmentBoard(parts, emptySet())
        val book = ProxyBook { clock.now }
        var proxyBytes = 0L
        var retired = 0
        val transport = object : PartTransport {
            override suspend fun fetch(proxy: ProxyCandidate?, sink: PartSink) {
                board.expect(sink.piece, partBytes)
                var got = 0L
                world.download(proxy, partBytes, 5_000L, 8_000L) { count ->
                    got += count
                    sink.stored(count)
                    sink.room() > 0
                }
                if (got >= partBytes && board.arrived(sink.piece)) {
                    board.finish(sink.piece.chunk)
                    if (proxy != null) proxyBytes += partBytes
                }
            }
        }
        val prober = SampleProber(world, board, transport, nowMs = { clock.now })
        val supply = ProxyFinder(LANES - 1, book, { request ->
            ProxyScanner(book, world, prober, ScanTuning.background(request.round), clock, { clock.now }, { seed + request.round }).scan(
                ScanRequest(
                    ProxyScanner.target(world.target.url, 0L, 1_000_000L), "files.example", request.count, GATE,
                    request.minSpeedMbps, ProxyGate.DEFAULT_SCAN_LIMIT, request.skip
                ),
                onFound = request.onFound
            )
        }, { _, _, _ -> retired++ }, nowMs = { clock.now })
        val started = clock.now
        val search = launch { supply.run() }
        val error = LaneScheduler(board, transport, supply, LANES, true, GATE, { false }, nowMs = { clock.now }, maxLanes = maxLanes).run()
        search.cancel()
        check(error == null) { "stream failed: $error" }
        DownloadResult((clock.now - started) / 1000.0, proxyBytes.toDouble() / (parts * partBytes), 0.0, 0.0, retired)
    }
}

/** 1.7.0: six parts at a time over direct connections, written in order, so the slowest holds up the rest. */
class LegacyStream(private val world: SimWorld, private val clock: VirtualTime, private val parts: Int, private val partBytes: Long) {
    suspend fun run(): DownloadResult = coroutineScope {
        val started = clock.now
        val waiting = ArrayDeque<kotlinx.coroutines.Job>()
        var next = 0
        while (next < parts || waiting.isNotEmpty()) {
            while (next < parts && waiting.size < 6) {
                next++
                waiting.addLast(launch {
                    var tries = 0
                    while (true) try {
                        world.download(null, partBytes, 15_000L, 20_000L) { true }
                        break
                    } catch (_: IOException) {
                        delay(400L shl ++tries)
                    }
                })
            }
            waiting.removeFirst().join()
        }
        DownloadResult((clock.now - started) / 1000.0, 0.0, 0.0, 0.0, 0)
    }
}
