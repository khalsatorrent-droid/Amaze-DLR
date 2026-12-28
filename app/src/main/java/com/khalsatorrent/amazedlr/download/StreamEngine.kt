package com.khalsatorrent.amazedlr.download

import com.khalsatorrent.amazedlr.core.AppLog
import com.khalsatorrent.amazedlr.core.DownloadItem
import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.core.SpeedLimiter
import com.khalsatorrent.amazedlr.network.Failures
import com.khalsatorrent.amazedlr.network.OkHttpProxyProber
import com.khalsatorrent.amazedlr.network.ProbeTarget
import com.khalsatorrent.amazedlr.network.ProxyProber
import com.khalsatorrent.amazedlr.network.ProxyScanner
import com.khalsatorrent.amazedlr.storage.StorageManager
import com.khalsatorrent.amazedlr.stream.Container
import com.khalsatorrent.amazedlr.stream.HlsPlaylist
import com.khalsatorrent.amazedlr.stream.MediaJoiner
import com.khalsatorrent.amazedlr.stream.StreamFetcher
import com.khalsatorrent.amazedlr.stream.StreamQuality
import com.khalsatorrent.amazedlr.stream.StreamRefused
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/** How far a stream is. [total] is an estimate until every part tells its size. */
class StreamProgress(
    val bytes: Long, val total: Long, val speed: Long, val note: String,
    val lanes: List<LaneLive> = emptyList(), val proxyBytes: Long = 0L, val mobileBytes: Long = 0L
)

/**
 * Saves a video that comes in parts or as separate picture and sound. The parts come over
 * the same lanes as files do, collect in the app's cache, where an interrupted download
 * continues later, and then become one file in Downloads.
 */
class StreamEngine(
    private val item: DownloadItem,
    private val control: DownloadControl,
    private val storage: StorageManager,
    private val folder: File,
    /** Known already for sites with a reader of their own; otherwise the link is asked. */
    private val quality: StreamQuality? = null,
    /** Creates the finder that supplies proxies which can load the target. */
    private val finderFor: (target: ProbeTarget, allowed: Boolean, prober: ProxyProber) -> ProxyFinder,
    private val maxLanes: Int = 0,
    /** Mobile data next to Wi-Fi, when this stream may use it. */
    private val mobile: MobileRoute? = null,
    private val onProgress: (StreamProgress) -> Unit
) {
    private val tag = "dl ${item.id.take(4)}"
    private val fetcher = StreamFetcher(item.headers, control)

    suspend fun run(): EngineOutcome = withContext(Dispatchers.IO) {
        try {
            putTogether()?.let { return@withContext it }
            val chosen = quality ?: choose()
            val tracks = chosen.tracks.map(fetcher::open)
            AppLog.log { "$tag stream quality=${chosen.label} parts=${tracks.map { it.segments.size }} seconds=${chosen.seconds.toInt()} keys=${tracks.any { it.segments.any { part -> part.key != null } }}" }
            val store = SegmentStore(folder, tracks)
            val error = collect(tracks, store, chosen.label)
            when {
                control.cancelled -> EngineOutcome.Cancelled.also { folder.deleteRecursively() }
                control.paused -> EngineOutcome.Paused(null)
                error != null -> EngineOutcome.Failed(error)
                else -> save(store.files, chosen.container, store.savedBytes, isTs = tracks.first().run { header == null && bytes < 0L })
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            when {
                control.cancelled -> EngineOutcome.Cancelled.also { folder.deleteRecursively() }
                control.paused -> EngineOutcome.Paused(null)
                e is StreamRefused || e is IllegalArgumentException -> EngineOutcome.Failed(e.message ?: "This stream cannot be saved", retry = false)
                else -> EngineOutcome.Failed(Failures.describe(e))
            }
        }
    }

    /** Best first. A chosen height is a limit: a little smaller is better than much larger. */
    private fun choose(): StreamQuality {
        val list = fetcher.qualities(item.resolvedUrl ?: item.url)
        val wanted = item.streamHeight
        return list.firstOrNull { wanted <= 0 || it.height in 1..wanted } ?: list.last()
    }

    /** Returns null when every part is there or the user stopped it, otherwise the error. */
    private suspend fun collect(tracks: List<HlsPlaylist.Media>, store: SegmentStore, label: String): String? = coroutineScope {
        val done = store.resume(fetcher::whole)
        val parts = store.segments
        if (done.size == parts.size) return@coroutineScope null
        val board = SegmentBoard(parts.size, done, if (done.isEmpty()) PART_BYTES else store.savedBytes / done.size)
        val lanes = LaneMeter(item, tag, maxLanes, mobile?.maxLanes ?: 0)
        val transport = SegmentTransport(fetcher, board, store, control, onPart = lanes::chunkDone)
        val sample = parts[parts.indices.first { it !in done }].url
        val prober = SampleProber(OkHttpProxyProber(item.headers, wholeFiles = true), board, transport, lanes::onSample)
        // Without encryption a proxy could change the video, so it has to show a part that is
        // compared with the real one. That needs a server that tells sizes and sends ranges.
        val size = if (sample.startsWith("https://", true) || !fetcher.allowsProxies(sample)) null else runCatching { fetcher.sizeOf(sample) }.getOrNull()
        val target = if (size == null) ProxyScanner.target(sample, 0L, PART_BYTES) else ProxyScanner.target(sample, size, size)
        val finder = finderFor(target, fetcher.allowsProxies(sample) && (target.isHttps || size != null), prober)
        val exact = tracks.sumOf { it.bytes }.takeIf { tracks.all { track -> track.bytes > 0L } }

        fun progress(speed: Long, live: List<LaneLive>): StreamProgress {
            val complete = board.doneParts
            val bytes = store.savedBytes + board.activeBytes
            val estimate = exact ?: if (complete > 0) store.savedBytes / complete * parts.size else 0L
            return StreamProgress(bytes, maxOf(estimate, bytes), speed, "$label · part $complete of ${parts.size}", live, lanes.viaProxies.get(), lanes.viaMobile.get())
        }

        val scheduler = LaneScheduler(
            board = board,
            transport = transport,
            supply = finder,
            laneCount = lanes.usual,
            directFallback = item.directFallback || !finder.enabled,
            gateMbps = item.minProxySpeedMbps,
            shouldStop = { control.shouldStop },
            listener = lanes,
            maxLanes = lanes.count,
            mobile = mobile,
            limited = { SpeedLimiter.bytesPerSecond > 0L }
        )
        val startedAt = System.nanoTime()
        AppLog.log {
            "$tag start stream host=${Format.hostOf(sample)} https=${sample.startsWith("https", true)} parts=${parts.size} done=${done.size} " +
                "lanes=${lanes.usual}..${lanes.count} proxies=${finder.wanted} gate=${item.minProxySpeedMbps} fallback=${item.directFallback}"
        }
        val search = launch { finder.run() }
        val ticker = launch { lanes.watch(finder, { board.doneParts * 100L / parts.size }) { speed, live -> onProgress(progress(speed, live)) } }
        val error = scheduler.run()
        search.cancel()
        ticker.cancel()
        onProgress(progress(0L, lanes.idle(finder)))
        lanes.logEnd(control, error, startedAt)
        error ?: if (board.isDone || control.shouldStop) null else "All lanes stopped before the video was complete"
    }

    /** Continues with a video that was complete when the app was interrupted while saving it. */
    private fun putTogether(): EngineOutcome? {
        val joined = Container.entries.firstOrNull { File(folder, "$JOINED.${it.extension}.ok").isFile } ?: return null
        val file = File(folder, "$JOINED.${joined.extension}")
        return if (file.isFile) publish(file, joined, transport = false) else null
    }

    private fun save(parts: List<File>, container: Container, bytes: Long, isTs: Boolean): EngineOutcome {
        onProgress(StreamProgress(bytes, bytes, 0L, "Putting the video together…"))
        val joined = File(folder, "$JOINED.${container.extension}")
        val made = MediaJoiner.join(parts, joined, container) { control.shouldStop }
        if (control.cancelled) return EngineOutcome.Cancelled.also { folder.deleteRecursively() }
        if (control.paused) return EngineOutcome.Paused(null)
        if (!made && parts.size > 1) {
            return EngineOutcome.Failed("This phone cannot join the picture and sound of this video. Try another quality.", retry = false)
        }
        // Players open the collected parts as they are, too.
        if (!made) return publish(parts.first(), container, transport = isTs)
        // The parts are of no more use. Without them, saving needs only twice the space of the video.
        File(joined.path + ".ok").writeText("")
        parts.forEach(File::delete)
        return publish(joined, container, transport = false)
    }

    /** Copies the finished video to where the user wants it. */
    private fun publish(source: File, container: Container, transport: Boolean): EngineOutcome {
        val name = item.fileName.substringBeforeLast('.') + if (transport) ".ts" else ".${container.extension}"
        val handle = storage.open(item.copy(fileName = name, mimeType = if (transport) "video/mp2t" else container.mime), source.length())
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
        /** Usual size of a part, until some have arrived. */
        const val PART_BYTES = 1_000_000L
        const val JOINED = "joined"
    }
}
