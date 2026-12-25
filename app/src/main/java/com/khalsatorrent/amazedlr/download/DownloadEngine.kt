package com.khalsatorrent.amazedlr.download

import com.khalsatorrent.amazedlr.core.AppLog
import com.khalsatorrent.amazedlr.core.DownloadItem
import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.core.ProxyCandidate
import com.khalsatorrent.amazedlr.core.SpeedLimiter
import com.khalsatorrent.amazedlr.network.HttpRangeReader
import com.khalsatorrent.amazedlr.network.OkHttpProxyProber
import com.khalsatorrent.amazedlr.network.ProxyProber
import com.khalsatorrent.amazedlr.storage.StorageHandle
import com.khalsatorrent.amazedlr.storage.StorageManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicIntegerArray
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReferenceArray

data class ProgressSnapshot(
    val downloadedBytes: Long,
    val speedBps: Long,
    val proxyBytes: Long = 0L,
    val lanes: List<LaneLive> = emptyList()
)

sealed class EngineOutcome {
    data class Completed(
        val totalBytes: Long,
        val storageUri: String?,
        val localPath: String?,
        /** Set when the file got another name than planned. */
        val fileName: String? = null,
        val mimeType: String? = null,
        /** All files when there are several, as addresses or paths. */
        val files: List<String> = emptyList()
    ) : EngineOutcome()

    /** [downloadedBytes] is null when the completed parts tell the progress. */
    data class Paused(val downloadedBytes: Long?) : EngineOutcome()
    /** [retry] is false when a new attempt cannot help. */
    data class Failed(val message: String, val retry: Boolean = true) : EngineOutcome()
    data object Cancelled : EngineOutcome()
}

private class StopDownloadException : IOException("Stopped")

/**
 * Runs one download from opening the destination file to finalizing it.
 *
 * [LaneScheduler] decides which lane fetches what and through which proxy, [PartBoard]
 * knows which bytes are missing, and [HttpPartTransport] moves them. The engine connects
 * these with the destination file and reports progress twice a second.
 */
class DownloadEngine(
    private val item: DownloadItem,
    private val control: DownloadControl,
    private val storageManager: StorageManager,
    /** Creates the finder that supplies the proxy lanes; null for single-stream downloads. */
    private val finderFor: ((ProxyProber) -> ProxyFinder)?,
    private val onProgress: (ProgressSnapshot) -> Unit,
    private val onChunkCompleted: (chunkIndex: Int) -> Unit,
    /** Direct lanes are opened up to this number while they add speed. */
    private val maxLanes: Int = 0,
    /** For files that arrive encrypted. */
    private val transform: ((ByteBuffer, Long) -> ByteBuffer)? = null,
    private val onStorageReady: (storageUri: String?, localPath: String?) -> Unit
) {
    private val sourceUrl: String = item.resolvedUrl ?: item.url
    private val tag = "dl ${item.id.take(4)}"

    suspend fun run(): EngineOutcome {
        return if (finderFor != null) runMultipart(finderFor) else runSingle()
    }

    // ------------------------------------------------------------ multipart

    /** Live counters of the lanes, starting from what an earlier run of this download reached. */
    private inner class Lanes : LaneListener {
        /** Usual lanes, and with the extra direct ones that open when they add speed. */
        val usual = item.lanes.size
        val count = maxOf(usual, maxLanes)
        private val bytes = Array(count) { AtomicLong(item.lanes.getOrNull(it)?.bytesDownloaded ?: 0L) }
        private val chunks = Array(count) { AtomicInteger(item.lanes.getOrNull(it)?.chunksCompleted ?: 0) }
        private val used = Array(count) { AtomicInteger(item.lanes.getOrNull(it)?.proxiesUsed ?: 0) }
        private val closed = AtomicIntegerArray(count)

        /** Lanes shown: extra ones from the moment they first open. */
        private val shown = AtomicInteger(usual)
        private val proxies = AtomicReferenceArray<ProxyCandidate?>(count)
        private val waiting = AtomicIntegerArray(count)
        val problems = ConcurrentHashMap<String, AtomicInteger>()
        val received = AtomicLong()
        val viaProxies = AtomicLong(item.proxyBytes)

        override fun onRoute(lane: Int, proxy: ProxyCandidate?) {
            proxies.set(lane, proxy)
            waiting.set(lane, 0)
            closed.set(lane, 0)
            shown.accumulateAndGet(lane + 1, ::maxOf)
            if (proxy != null) {
                used[lane].incrementAndGet()
                AppLog.log { "$tag lane=${lane + 1} uses ${proxy.url} mbps=${Format.round1(proxy.speedMbps)}" }
            } else if (lane in 1 until usual) {
                AppLog.log { "$tag lane=${lane + 1} goes direct" }
            }
        }

        override fun onWaiting(lane: Int) {
            proxies.set(lane, null)
            waiting.set(lane, 1)
        }

        override fun onBytes(lane: Int, count: Int) {
            bytes[lane].addAndGet(count.toLong())
            received.addAndGet(count.toLong())
            if (proxies.get(lane) != null) viaProxies.addAndGet(count.toLong())
        }

        override fun onProblem(lane: Int, proxy: ProxyCandidate?, reason: String, bytes: Long, millis: Long) {
            val who = if (proxy == null) "direct" else "proxy"
            problems.computeIfAbsent("$who: $reason") { AtomicInteger() }.incrementAndGet()
            AppLog.log { "$tag lane=${lane + 1} problem ${proxy?.url ?: "direct"} \"$reason\" got=$bytes ms=$millis" }
        }

        override fun onDirectMeasured(extraMbps: Double, eachMbps: Double, allMbps: Double) {
            AppLog.log {
                "$tag direct each=${Format.round1(eachMbps)} all=${Format.round1(allMbps)} oneMoreLaneBrings=${Format.round1(extraMbps)} Mbps"
            }
        }

        override fun onExtraLanes(extra: Int, reason: String) {
            AppLog.log { "$tag extraLanes=$extra ($reason)" }
        }

        override fun onClosed(lane: Int) = closed.set(lane, 1)

        override fun onDirectSlower(eachMbps: Double) {
            AppLog.log { "$tag direct slowed down to ${Format.round1(eachMbps)} Mbps per lane" }
        }

        /** Bytes that a proxy brought while it was being tested. */
        fun onSample(count: Int) {
            received.addAndGet(count.toLong())
            viaProxies.addAndGet(count.toLong())
        }

        fun chunkDone(lane: Int) {
            if (lane >= 0) chunks[lane].incrementAndGet()
        }

        fun totals() = LongArray(count) { bytes[it].get() }

        fun live(speeds: LongArray, wantsProxies: Boolean) = List(shown.get()) {
            LaneLive(proxies.get(it), waiting.get(it) == 1, bytes[it].get(), chunks[it].get(), speeds[it], used[it].get(), it >= usual, closed.get(it) == 1, !wantsProxies)
        }

        /** Direct lanes at work and their speed together, for the log. */
        fun direct(speeds: LongArray): Pair<Int, Long> {
            val at = (0 until count).filter { proxies.get(it) == null && speeds[it] > 0L }
            return at.size to at.sumOf { speeds[it] }
        }
    }

    private suspend fun runMultipart(finderFor: (ProxyProber) -> ProxyFinder): EngineOutcome {
        val totalBytes = item.totalBytes
        val handle = try {
            storageManager.open(item, totalBytes).also { it.transform = transform }
        } catch (e: Exception) {
            return EngineOutcome.Failed(e.message ?: "Could not open the destination file")
        }
        onStorageReady(handle.uri, handle.localPath)

        val before = Format.completedBytes(item.completedChunks, item.chunkSize, totalBytes)
        val lanes = Lanes()
        val board = PartBoard(totalBytes, item.chunkSize, item.totalChunks, item.completedChunks) { lane, chunk ->
            lanes.chunkDone(lane)
            onChunkCompleted(chunk)
        }
        val transport = HttpPartTransport(sourceUrl, handle::writeAt, control, item.headers)
        val finder = finderFor(SampleProber(OkHttpProxyProber(item.headers), board, transport, lanes::onSample))
        val scheduler = LaneScheduler(
            board = board,
            transport = transport,
            supply = finder,
            laneCount = lanes.usual,
            directFallback = item.directFallback,
            gateMbps = item.minProxySpeedMbps,
            shouldStop = { control.shouldStop },
            listener = lanes,
            maxLanes = lanes.count,
            limited = { SpeedLimiter.bytesPerSecond > 0L }
        )
        val startedAt = System.nanoTime()
        AppLog.log {
            "$tag start host=${Format.hostOf(sourceUrl)} https=${sourceUrl.startsWith("https", true)} bytes=$totalBytes done=$before " +
                "part=${item.chunkSize} lanes=${lanes.usual}..${lanes.count} proxies=${finder.wanted} gate=${item.minProxySpeedMbps} fallback=${item.directFallback}"
        }

        return try {
            coroutineScope {
                val search = launch { finder.run() }
                val ticker = launch {
                    var lastTime = System.nanoTime()
                    var last = lanes.totals()
                    var lastReceived = lanes.received.get()
                    var ticks = 0
                    while (isActive) {
                        delay(500)
                        val now = System.nanoTime()
                        val seconds = (now - lastTime).coerceAtLeast(1L) / 1e9
                        val totals = lanes.totals()
                        val speeds = LongArray(totals.size) { ((totals[it] - last[it]).coerceAtLeast(0L) / seconds).toLong() }
                        val received = lanes.received.get()
                        val total = ((received - lastReceived) / seconds).toLong()
                        lastReceived = received
                        onProgress(ProgressSnapshot(before + received, total, lanes.viaProxies.get(), lanes.live(speeds, finder.wanted)))
                        if (++ticks % LOG_EVERY_TICKS == 0) {
                            AppLog.log {
                                "$tag progress ${(before + lanes.received.get()) * 100 / totalBytes}% speed=${Format.formatSpeed(total)} " +
                                    lanes.direct(speeds).let { (count, speed) -> "directLanes=$count bringing ${Format.formatSpeed(speed)} " } +
                                    "proxyLanes=${finder.activeCount}/${lanes.usual - 1} ready=${finder.readyCount} resting=${finder.restingCount}"
                            }
                        }
                        lastTime = now
                        last = totals
                    }
                }
                val error = scheduler.run()
                search.cancel()
                ticker.cancel()
                val idle = LongArray(lanes.count)
                onProgress(ProgressSnapshot(before + lanes.received.get(), 0L, lanes.viaProxies.get(), lanes.live(idle, finder.wanted)))
                AppLog.log {
                    val seconds = (System.nanoTime() - startedAt) / 1e9
                    val result = when {
                        control.cancelled -> "cancelled"
                        control.paused -> "paused"
                        error != null -> "failed \"$error\""
                        else -> "finished"
                    }
                    "$tag $result seconds=${Format.round1(seconds)} received=${lanes.received.get()} viaProxies=${lanes.viaProxies.get()} | " +
                        lanes.problems.entries.sortedByDescending { it.value.get() }.joinToString { "${it.key}=${it.value.get()}" }
                }

                when {
                    control.cancelled -> {
                        handle.deleteFile()
                        EngineOutcome.Cancelled
                    }
                    board.isDone -> {
                        handle.finalizeFile()
                        EngineOutcome.Completed(totalBytes, handle.uri, handle.localPath)
                    }
                    control.paused -> {
                        handle.close()
                        EngineOutcome.Paused(null)
                    }
                    else -> {
                        handle.close()
                        EngineOutcome.Failed(error ?: "All lanes stopped before the file was complete")
                    }
                }
            }
        } catch (e: CancellationException) {
            handle.close()
            throw e
        } catch (e: Exception) {
            handle.close()
            EngineOutcome.Failed(e.message ?: "Download engine error")
        }
    }

    // ------------------------------------------------------------ single stream

    private suspend fun runSingle(): EngineOutcome {
        val handle = try {
            storageManager.open(item, item.totalBytes).also { it.transform = transform }
        } catch (e: Exception) {
            return EngineOutcome.Failed(e.message ?: "Could not open the destination file")
        }
        onStorageReady(handle.uri, handle.localPath)
        val resumeOffset = if (item.supportsRanges && item.totalBytes > 0L) {
            item.downloadedBytes.coerceIn(0L, item.totalBytes)
        } else {
            0L
        }
        val bytes = AtomicLong(resumeOffset)

        return try {
            coroutineScope {
                val ticker = launch {
                    var lastTime = System.nanoTime()
                    var lastBytes = bytes.get()
                    while (isActive) {
                        delay(500)
                        val now = System.nanoTime()
                        val current = bytes.get()
                        val dt = (now - lastTime).coerceAtLeast(1L)
                        val speed = ((current - lastBytes).coerceAtLeast(0L) * 1_000_000_000L) / dt
                        onProgress(
                            ProgressSnapshot(current, speed, lanes = listOf(LaneLive(bytes = current, speedBps = speed)))
                        )
                        lastTime = now
                        lastBytes = current
                    }
                }
                val result = async(Dispatchers.IO) { downloadSingleBlocking(handle, bytes, resumeOffset) }
                val outcome = result.await()
                ticker.cancel()
                onProgress(
                    ProgressSnapshot(bytes.get(), 0L, lanes = listOf(LaneLive(bytes = bytes.get(), speedBps = 0L)))
                )
                outcome
            }
        } catch (e: CancellationException) {
            handle.close()
            throw e
        } catch (e: Exception) {
            handle.close()
            EngineOutcome.Failed(e.message ?: "Download engine error")
        }
    }

    private fun downloadSingleBlocking(
        handle: StorageHandle,
        bytes: AtomicLong,
        resumeOffset: Long
    ): EngineOutcome {
        val reader = HttpRangeReader.direct(sourceUrl, item.headers)
        var position = resumeOffset
        return try {
            if (control.shouldStop) throw StopDownloadException()
            val session = reader.openStream(rangeStart = resumeOffset.takeIf { it > 0L }, guard = control)
            session.use { stream ->
                if (stream.responseCode == 200 && resumeOffset > 0L) {
                    // The server ignored our Range header and started over at byte 0.
                    handle.truncate(0L)
                    position = 0L
                    bytes.set(0L)
                }
                val buffer = ByteArray(COPY_BUFFER_BYTES)
                val byteBuffer = ByteBuffer.wrap(buffer)
                while (true) {
                    if (control.shouldStop) throw StopDownloadException()
                    val read = stream.read(buffer, 0, buffer.size)
                    if (read == -1) break
                    SpeedLimiter.pass(read)
                    byteBuffer.clear()
                    byteBuffer.limit(read)
                    var writePosition = position
                    while (byteBuffer.hasRemaining()) {
                        val n = handle.writeAt(byteBuffer, writePosition)
                        if (n <= 0) throw IOException("Could not write to the destination file")
                        writePosition += n
                    }
                    position += read
                    bytes.set(position)
                }
            }
            val expectedTotal = item.totalBytes
            if (expectedTotal > 0L && position != expectedTotal) {
                throw IOException(
                    "Incomplete download: got ${Format.formatBytes(position)} of ${Format.formatBytes(expectedTotal)}"
                )
            }
            handle.finalizeFile()
            EngineOutcome.Completed(position, handle.uri, handle.localPath)
        } catch (e: Exception) {
            if (control.cancelled) {
                handle.deleteFile()
                EngineOutcome.Cancelled
            } else if (control.paused || e is StopDownloadException) {
                handle.close()
                EngineOutcome.Paused(position)
            } else {
                handle.close()
                EngineOutcome.Failed(e.message ?: "Download failed")
            }
        }
    }

    private companion object {
        const val COPY_BUFFER_BYTES = 64 * 1024
        const val LOG_EVERY_TICKS = 20
    }
}
