package com.khalsatorrent.amazedlr.download

import com.khalsatorrent.amazedlr.core.AppLog
import com.khalsatorrent.amazedlr.core.DownloadItem
import com.khalsatorrent.amazedlr.core.Format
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
import java.util.concurrent.atomic.AtomicLong

data class ProgressSnapshot(
    val downloadedBytes: Long,
    val speedBps: Long,
    val proxyBytes: Long = 0L,
    val lanes: List<LaneLive> = emptyList(),
    val mobileBytes: Long = 0L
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
    private var item: DownloadItem,
    private val control: DownloadControl,
    private val storageManager: StorageManager,
    /** Creates the finder that supplies the proxy lanes; null for single-stream downloads. */
    private val finderFor: ((ProxyProber) -> ProxyFinder)?,
    private val onProgress: (ProgressSnapshot) -> Unit,
    private val onChunkCompleted: (chunkIndex: Int) -> Unit,
    /** Direct lanes are opened up to this number while they add speed. */
    private val maxLanes: Int = 0,
    /** Mobile data next to Wi-Fi, when this download may use it. */
    private val mobile: MobileRoute? = null,
    /** For files that arrive encrypted. */
    private val transform: ((ByteBuffer, Long) -> ByteBuffer)? = null,
    /** Called with the open file. When it had to be created, nothing of an earlier run is there any more. */
    private val onStorageReady: (StorageHandle) -> Unit
) {
    private val sourceUrl: String = item.resolvedUrl ?: item.url
    private val tag = "dl ${item.id.take(4)}"

    suspend fun run(): EngineOutcome {
        return if (finderFor != null) runMultipart(finderFor) else runSingle()
    }

    /**
     * Opens the destination. Its file can be gone, because the user or Android has deleted it.
     * Then all of it is missing, and what was finished before must not count.
     */
    private fun openFile(): StorageHandle {
        val handle = storageManager.open(item, item.totalBytes)
        handle.transform = transform
        if (handle.created && (item.downloadedBytes > 0L || item.completedChunks.isNotEmpty())) {
            AppLog.log { "$tag the unfinished file is gone, starting again" }
            item = item.fromScratch()
        }
        onStorageReady(handle)
        return handle
    }

    // ------------------------------------------------------------ multipart

    private suspend fun runMultipart(finderFor: (ProxyProber) -> ProxyFinder): EngineOutcome {
        val totalBytes = item.totalBytes
        val handle = try {
            openFile()
        } catch (e: Exception) {
            return EngineOutcome.Failed(e.message ?: "Could not open the destination file")
        }

        val before = Format.completedBytes(item.completedChunks, item.chunkSize, totalBytes)
        val lanes = LaneMeter(item, tag, maxLanes, mobile?.maxLanes ?: 0)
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
            mobile = mobile,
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
                    lanes.watch(finder, { (before + lanes.received.get()) * 100 / totalBytes }) { speed, live ->
                        onProgress(ProgressSnapshot(before + lanes.received.get(), speed, lanes.viaProxies.get(), live, lanes.viaMobile.get()))
                    }
                }
                val error = scheduler.run()
                search.cancel()
                ticker.cancel()
                onProgress(ProgressSnapshot(before + lanes.received.get(), 0L, lanes.viaProxies.get(), lanes.idle(finder), lanes.viaMobile.get()))
                lanes.logEnd(control, error, startedAt)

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
            openFile()
        } catch (e: Exception) {
            return EngineOutcome.Failed(e.message ?: "Could not open the destination file")
        }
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
    }
}
