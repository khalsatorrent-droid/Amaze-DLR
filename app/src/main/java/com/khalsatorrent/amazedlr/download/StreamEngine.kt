package com.khalsatorrent.amazedlr.download

import com.khalsatorrent.amazedlr.core.AppLog
import com.khalsatorrent.amazedlr.core.DownloadItem
import com.khalsatorrent.amazedlr.network.Failures
import com.khalsatorrent.amazedlr.storage.StorageManager
import com.khalsatorrent.amazedlr.stream.HlsFetcher
import com.khalsatorrent.amazedlr.stream.HlsPlaylist
import com.khalsatorrent.amazedlr.stream.HlsVariant
import com.khalsatorrent.amazedlr.stream.Mp4Maker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Saves a video stream (HLS). The parts are collected in the app's cache, where an
 * interrupted download continues later, and then become one MP4 file in Downloads.
 */
class StreamEngine(
    private val item: DownloadItem,
    private val control: DownloadControl,
    private val storage: StorageManager,
    private val folder: File,
    private val onProgress: (bytes: Long, estimatedTotal: Long, speed: Long, note: String) -> Unit
) {
    private class Refused(message: String) : IOException(message)

    private val received = AtomicLong()
    private val fetcher = HlsFetcher(item.headers, control)

    suspend fun run(): EngineOutcome = withContext(Dispatchers.IO) {
        try {
            val variant = choose()
            val video = playlist(variant.url)
            val sound = variant.audioUrl?.let(::playlist)
            AppLog.log { "dl ${item.id.take(4)} stream quality=${variant.label} parts=${video.segments.size} sound=${sound != null} seconds=${video.seconds.toInt()}" }
            folder.mkdirs()
            val tracks = listOfNotNull(video to File(folder, "video.part"), sound?.to(File(folder, "sound.part")))
            collect(tracks, variant.label)
            when {
                control.cancelled -> EngineOutcome.Cancelled.also { folder.deleteRecursively() }
                control.paused -> EngineOutcome.Paused(null)
                else -> save(tracks.map { it.second }, isMp4 = video.header != null)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            when {
                control.cancelled -> EngineOutcome.Cancelled.also { folder.deleteRecursively() }
                control.paused -> EngineOutcome.Paused(null)
                e is Refused || e is IllegalArgumentException -> EngineOutcome.Failed(e.message ?: "This stream cannot be saved", retry = false)
                else -> EngineOutcome.Failed(Failures.describe(e))
            }
        }
    }

    private fun choose(): HlsVariant {
        val url = item.resolvedUrl ?: item.url
        val whole = HlsVariant(url, 0L, 0, null)
        val list = (fetcher.playlist(url) as? HlsPlaylist.Master)?.variants ?: return whole
        val wanted = item.streamHeight
        // Best first. A chosen height is a limit: a little smaller is better than much larger.
        return list.firstOrNull { wanted <= 0 || it.height in 1..wanted } ?: list.lastOrNull() ?: throw Refused("This stream has no video")
    }

    private fun playlist(url: String): HlsPlaylist.Media = when (val list = fetcher.playlist(url)) {
        is HlsPlaylist.Media -> when {
            list.live -> throw Refused("This is a live broadcast. It can be saved once it has ended.")
            list.segments.isEmpty() -> throw Refused("This stream has no video")
            else -> list
        }
        HlsPlaylist.Protected -> throw Refused("This video is copy-protected and cannot be saved")
        is HlsPlaylist.Master -> throw Refused("This stream cannot be read")
    }

    private suspend fun collect(tracks: List<Pair<HlsPlaylist.Media, File>>, label: String) = coroutineScope {
        val total = tracks.sumOf { it.first.segments.size }
        val done = AtomicInteger()
        val ticker = launch {
            var last = received.get()
            while (isActive) {
                delay(500)
                val now = received.get()
                val parts = done.get()
                val estimate = if (parts > 0) now * total / parts else 0L
                onProgress(now, maxOf(estimate, now), (now - last).coerceAtLeast(0L) * 2, "$label · part $parts of $total")
                last = now
            }
        }
        for ((list, file) in tracks) {
            // The small file next to it tells how many parts are complete, how long they are and how many there should be.
            val mark = File(file.path + ".done")
            val saved = runCatching { mark.readText().split(' ').map(String::toLong) }.getOrNull()?.takeIf { it.size == 3 && it[2] == list.segments.size.toLong() }
            val parts = saved?.get(0)?.toInt() ?: 0
            val length = saved?.get(1) ?: 0L
            RandomAccessFile(file, "rw").use { out ->
                val valid = parts in 1..list.segments.size && out.length() >= length
                out.setLength(if (valid) length else 0L)
                out.seek(out.length())
                if (valid) done.addAndGet(parts)
                received.addAndGet(out.length())
                if (!valid) list.header?.let { out.write(fetcher.segment(it)) }
                fetcher.fetch(list.segments, if (valid) parts else 0, PARALLEL, { received.addAndGet(it.toLong()) }) { index, data ->
                    out.write(data)
                    done.incrementAndGet()
                    if (index % 5 == 4 || index == list.segments.lastIndex) mark.writeText("${index + 1} ${out.filePointer} ${list.segments.size}")
                }
            }
            if (control.shouldStop) break
        }
        ticker.cancel()
    }

    private fun save(parts: List<File>, isMp4: Boolean): EngineOutcome {
        onProgress(received.get(), received.get(), 0L, "Putting the video together…")
        val joined = File(folder, "video.mp4")
        val made = Mp4Maker.make(parts, joined) { control.shouldStop }
        if (control.cancelled) return EngineOutcome.Cancelled.also { folder.deleteRecursively() }
        if (control.paused) return EngineOutcome.Paused(null)
        if (!made && parts.size > 1) {
            return EngineOutcome.Failed("The sound of this video could not be added on this phone", retry = false)
        }
        // Players open the collected parts as they are, too.
        val source = if (made) joined else parts.first()
        val name = if (made || isMp4) item.fileName else item.fileName.substringBeforeLast('.') + ".ts"
        val handle = storage.open(item.copy(fileName = name, mimeType = if (made || isMp4) "video/mp4" else "video/mp2t"), source.length())
        try {
            source.inputStream().channel.use { input ->
                val buffer = ByteBuffer.allocate(256 * 1024)
                var position = 0L
                while (input.read(buffer) >= 0) {
                    buffer.flip()
                    while (buffer.hasRemaining()) position += handle.writeAt(buffer, position)
                    buffer.clear()
                }
            }
            handle.finalizeFile()
        } catch (e: IOException) {
            handle.deleteFile()
            throw e
        }
        val size = source.length()
        folder.deleteRecursively()
        return EngineOutcome.Completed(size, handle.uri, handle.localPath, name)
    }

    private companion object {
        const val PARALLEL = 6
    }
}
