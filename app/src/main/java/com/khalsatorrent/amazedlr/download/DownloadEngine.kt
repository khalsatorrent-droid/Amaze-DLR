package com.khalsatorrent.amazedlr.download

import com.khalsatorrent.amazedlr.core.DownloadItem
import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.core.LaneInfo
import com.khalsatorrent.amazedlr.core.ProxyCandidate
import com.khalsatorrent.amazedlr.network.HttpRangeReader
import com.khalsatorrent.amazedlr.storage.StorageHandle
import com.khalsatorrent.amazedlr.storage.StorageManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicIntegerArray
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.min

data class LaneSpec(
    val info: LaneInfo,
    val proxy: ProxyCandidate?
)

data class ProgressSnapshot(
    val downloadedBytes: Long,
    val speedBps: Long,
    val laneBytes: LongArray,
    val laneChunks: IntArray,
    val laneSpeeds: LongArray,
    val laneFallback: BooleanArray,
    val laneAlive: BooleanArray
)

sealed class EngineOutcome {
    data class Completed(
        val totalBytes: Long,
        val storageUri: String?,
        val localPath: String?
    ) : EngineOutcome()

    data class Paused(val downloadedBytes: Long) : EngineOutcome()
    data class Failed(val message: String) : EngineOutcome()
    data object Cancelled : EngineOutcome()
}

private class StopDownloadException : IOException("Stopped")

private class ProgressTracker(
    laneCount: Int,
    initialCompletedBytes: Long
) {
    val laneBytes = Array(laneCount) { AtomicLong(0L) }
    val laneChunks = Array(laneCount) { AtomicInteger(0) }
    private val completedBytes = AtomicLong(initialCompletedBytes)
    private val inFlightBytes = AtomicLong(0L)

    fun onBytes(lane: Int, delta: Long) {
        laneBytes[lane].addAndGet(delta)
        inFlightBytes.addAndGet(delta)
    }

    fun onAttemptFailed(lane: Int, delta: Long) {
        laneBytes[lane].addAndGet(-delta)
        inFlightBytes.addAndGet(-delta)
    }

    fun onChunkComplete(lane: Int, chunkBytes: Long) {
        inFlightBytes.addAndGet(-chunkBytes)
        completedBytes.addAndGet(chunkBytes)
        laneChunks[lane].incrementAndGet()
    }

    fun downloaded(): Long = (completedBytes.get() + inFlightBytes.get()).coerceAtLeast(0L)
}

/**
 * Scheduling boundary for one download run.
 *
 * The engine owns chunk queues, retries, lane fallback and progress reporting.
 * It never builds HTTP requests, reads sockets or touches FileChannels: bytes
 * flow from [HttpRangeReader]/[RangeSession] (network) into [StorageHandle]
 * positional writes (storage). That keeps transport, scheduling and destination
 * storage independently testable and replaceable.
 */
class DownloadEngine(
    private val item: DownloadItem,
    private val lanes: List<LaneSpec>,
    private val control: DownloadControl,
    private val storageManager: StorageManager,
    private val onProgress: (ProgressSnapshot) -> Unit,
    private val onChunkCompleted: (chunkIndex: Int, completedBytes: Long) -> Unit,
    private val onStorageReady: (storageUri: String?, localPath: String?) -> Unit
) {
    private val sourceUrl: String = item.resolvedUrl ?: item.url

    suspend fun run(): EngineOutcome {
        return if (item.multipart && item.supportsRanges && item.totalBytes > 0L && item.chunkSize > 0L) {
            runMultipart()
        } else {
            runSingle()
        }
    }

    // ------------------------------------------------------------ multipart

    private suspend fun runMultipart(): EngineOutcome {
        val totalBytes = item.totalBytes
        val chunkSize = item.chunkSize
        val totalChunks = item.totalChunks
        val handle = try {
            storageManager.open(item, totalBytes)
        } catch (e: Exception) {
            return EngineOutcome.Failed(e.message ?: "Could not open the destination file")
        }
        onStorageReady(handle.uri, handle.localPath)

        val completed: MutableSet<Int> = ConcurrentHashMap.newKeySet()
        completed.addAll(item.completedChunks)
        val pending = ConcurrentLinkedQueue<Int>()
        for (index in 0 until totalChunks) {
            if (!completed.contains(index)) pending.add(index)
        }
        val initialCompletedBytes = Format.completedBytes(completed, chunkSize, totalBytes)
        val tracker = ProgressTracker(lanes.size, initialCompletedBytes)
        val inFlight = AtomicInteger(0)
        val fatalError = AtomicReference<String?>(null)
        val chunkAttempts = ConcurrentHashMap<Int, AtomicInteger>()
        val fallbackFlags = AtomicIntegerArray(lanes.size)
        val aliveFlags = AtomicIntegerArray(lanes.size)
        for (i in lanes.indices) aliveFlags.set(i, 1)

        fun snapshot(speedBps: Long, laneSpeeds: LongArray): ProgressSnapshot {
            val laneBytes = LongArray(lanes.size) { tracker.laneBytes[it].get() }
            val laneChunks = IntArray(lanes.size) { tracker.laneChunks[it].get() }
            val fallback = BooleanArray(lanes.size) { fallbackFlags.get(it) == 1 }
            val alive = BooleanArray(lanes.size) { aliveFlags.get(it) == 1 }
            return ProgressSnapshot(
                downloadedBytes = tracker.downloaded(),
                speedBps = speedBps,
                laneBytes = laneBytes,
                laneChunks = laneChunks,
                laneSpeeds = laneSpeeds,
                laneFallback = fallback,
                laneAlive = alive
            )
        }

        return try {
            coroutineScope {
                val ticker = launch {
                    var lastTime = System.nanoTime()
                    var lastBytes = tracker.downloaded()
                    val lastLaneBytes = LongArray(lanes.size)
                    while (isActive) {
                        delay(500)
                        val now = System.nanoTime()
                        val bytes = tracker.downloaded()
                        val dt = (now - lastTime).coerceAtLeast(1L)
                        val speed = ((bytes - lastBytes).coerceAtLeast(0L) * 1_000_000_000L) / dt
                        val laneBytes = LongArray(lanes.size) { tracker.laneBytes[it].get() }
                        val laneSpeeds = LongArray(lanes.size) { index ->
                            ((laneBytes[index] - lastLaneBytes[index]).coerceAtLeast(0L) * 1_000_000_000L) / dt
                        }
                        onProgress(snapshot(speed, laneSpeeds))
                        lastTime = now
                        lastBytes = bytes
                        for (i in laneBytes.indices) lastLaneBytes[i] = laneBytes[i]
                    }
                }

                val workers = lanes.indices.map { laneIndex ->
                    launch(Dispatchers.IO) {
                        runMultipartWorker(
                            laneIndex = laneIndex,
                            lanes = lanes,
                            item = item,
                            control = control,
                            handle = handle,
                            pending = pending,
                            inFlight = inFlight,
                            completed = completed,
                            chunkAttempts = chunkAttempts,
                            tracker = tracker,
                            fallbackFlags = fallbackFlags,
                            aliveFlags = aliveFlags,
                            fatalError = fatalError,
                            sourceUrl = sourceUrl,
                            onChunkCompleted = onChunkCompleted
                        )
                    }
                }
                workers.joinAll()
                ticker.cancel()
                onProgress(snapshot(0L, LongArray(lanes.size)))

                when {
                    control.cancelled -> {
                        handle.deleteFile()
                        EngineOutcome.Cancelled
                    }
                    control.paused -> {
                        handle.close()
                        EngineOutcome.Paused(Format.completedBytes(completed, chunkSize, totalBytes))
                    }
                    fatalError.get() != null -> {
                        handle.close()
                        EngineOutcome.Failed(fatalError.get() ?: "Download failed")
                    }
                    completed.size >= totalChunks -> {
                        handle.finalizeFile()
                        EngineOutcome.Completed(totalBytes, handle.uri, handle.localPath)
                    }
                    else -> {
                        handle.close()
                        EngineOutcome.Failed("All lanes stopped before the file was complete")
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

    private suspend fun runMultipartWorker(
        laneIndex: Int,
        lanes: List<LaneSpec>,
        item: DownloadItem,
        control: DownloadControl,
        handle: StorageHandle,
        pending: ConcurrentLinkedQueue<Int>,
        inFlight: AtomicInteger,
        completed: MutableSet<Int>,
        chunkAttempts: ConcurrentHashMap<Int, AtomicInteger>,
        tracker: ProgressTracker,
        fallbackFlags: AtomicIntegerArray,
        aliveFlags: AtomicIntegerArray,
        fatalError: AtomicReference<String?>,
        sourceUrl: String,
        onChunkCompleted: (Int, Long) -> Unit
    ) {
        val spec = lanes[laneIndex]
        val proxy = spec.proxy.takeIf { !spec.info.isDirect && !spec.info.isFallback }
        var usingDirect = proxy == null
        var reader = if (proxy != null) {
            HttpRangeReader.viaProxy(sourceUrl, proxy)
        } else {
            HttpRangeReader.direct(sourceUrl)
        }
        var laneAlive = true
        val chunkSize = item.chunkSize
        val totalBytes = item.totalBytes

        while (!control.shouldStop && fatalError.get() == null) {
            val chunk = pending.poll()
            if (chunk == null) {
                if (inFlight.get() == 0 && pending.isEmpty()) break
                delay(20)
                continue
            }
            inFlight.incrementAndGet()
            val start = chunk.toLong() * chunkSize
            val end = min(totalBytes - 1L, start + chunkSize - 1L)
            val expected = end - start + 1L
            var success = false
            var lastError: String? = null
            var proxyTries = 0
            var directTries = 0

            while (!success && !control.shouldStop && fatalError.get() == null) {
                try {
                    downloadChunk(
                        reader = reader,
                        start = start,
                        end = end,
                        expected = expected,
                        handle = handle,
                        tracker = tracker,
                        laneIndex = laneIndex,
                        control = control
                    )
                    success = true
                } catch (e: Exception) {
                    if (control.shouldStop) break
                    lastError = e.message ?: e.javaClass.simpleName
                    if (!usingDirect) {
                        proxyTries++
                        if (proxyTries >= 2) {
                            if (item.directFallback) {
                                usingDirect = true
                                fallbackFlags.set(laneIndex, 1)
                                reader = HttpRangeReader.direct(sourceUrl)
                                proxyTries = 0
                            } else {
                                laneAlive = false
                                aliveFlags.set(laneIndex, 0)
                                break
                            }
                        } else {
                            delay(150)
                        }
                    } else {
                        directTries++
                        if (directTries >= 3) break
                        delay(250L * directTries)
                    }
                }
            }

            if (success) {
                completed.add(chunk)
                tracker.onChunkComplete(laneIndex, expected)
                onChunkCompleted(chunk, tracker.downloaded())
            } else if (!control.shouldStop && fatalError.get() == null) {
                val attempts = chunkAttempts.computeIfAbsent(chunk) { AtomicInteger(0) }.incrementAndGet()
                if (attempts >= Format.MAX_CHUNK_ATTEMPTS) {
                    fatalError.compareAndSet(null, lastError ?: "A part of the file failed to download")
                    control.cancelActiveCalls()
                } else {
                    pending.add(chunk)
                }
            }
            inFlight.decrementAndGet()
            if (!laneAlive) break
        }
        if (!laneAlive) aliveFlags.set(laneIndex, 0)
    }

    /**
     * Copies one validated network byte range into its final file position.
     * Network validation lives in [HttpRangeReader]; durable positioning lives
     * in [StorageHandle.writeAt]. This function only moves bytes and accounts
     * for progress/rollback on failed attempts.
     */
    private fun downloadChunk(
        reader: HttpRangeReader,
        start: Long,
        end: Long,
        expected: Long,
        handle: StorageHandle,
        tracker: ProgressTracker,
        laneIndex: Int,
        control: DownloadControl
    ): Long {
        var written = 0L
        try {
            val session = reader.openRange(start, end, control)
            session.use { stream ->
                val buffer = ByteArray(COPY_BUFFER_BYTES)
                val byteBuffer = ByteBuffer.wrap(buffer)
                var offset = 0L
                while (offset < expected) {
                    if (control.shouldStop) throw StopDownloadException()
                    val want = min(buffer.size.toLong(), expected - offset).toInt()
                    val read = stream.read(buffer, 0, want)
                    if (read == -1) break
                    byteBuffer.clear()
                    byteBuffer.limit(read)
                    var position = start + offset
                    while (byteBuffer.hasRemaining()) {
                        val n = handle.writeAt(byteBuffer, position)
                        if (n <= 0) throw IOException("Could not write to the destination file")
                        position += n
                    }
                    offset += read
                    written += read
                    tracker.onBytes(laneIndex, read.toLong())
                }
                if (offset != expected) throw IOException("Short read: got $offset of $expected bytes")
            }
            return written
        } catch (e: Exception) {
            if (written > 0L) tracker.onAttemptFailed(laneIndex, written)
            throw e
        }
    }

    // ------------------------------------------------------------ single stream

    private suspend fun runSingle(): EngineOutcome {
        val handle = try {
            storageManager.open(item, item.totalBytes)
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
                            ProgressSnapshot(
                                downloadedBytes = current,
                                speedBps = speed,
                                laneBytes = longArrayOf(current),
                                laneChunks = intArrayOf(0),
                                laneSpeeds = longArrayOf(speed),
                                laneFallback = booleanArrayOf(false),
                                laneAlive = booleanArrayOf(true)
                            )
                        )
                        lastTime = now
                        lastBytes = current
                    }
                }
                val result = async(Dispatchers.IO) { downloadSingleBlocking(handle, bytes, resumeOffset) }
                val outcome = result.await()
                ticker.cancel()
                onProgress(
                    ProgressSnapshot(
                        downloadedBytes = bytes.get(),
                        speedBps = 0L,
                        laneBytes = longArrayOf(bytes.get()),
                        laneChunks = intArrayOf(0),
                        laneSpeeds = longArrayOf(0L),
                        laneFallback = booleanArrayOf(false),
                        laneAlive = booleanArrayOf(true)
                    )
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
        val reader = HttpRangeReader.direct(sourceUrl)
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
