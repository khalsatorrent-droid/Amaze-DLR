package com.khalsatorrent.amazedlr.stream

import com.khalsatorrent.amazedlr.core.SpeedLimiter
import com.khalsatorrent.amazedlr.core.TransferGuard
import com.khalsatorrent.amazedlr.network.HttpStatusException
import com.khalsatorrent.amazedlr.network.NetworkClients
import com.khalsatorrent.amazedlr.network.withHeaders
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Loads streams (HLS and DASH) and their parts. Several parts are fetched at once, but handed over in
 * order, so the video can be written from beginning to end.
 */
class StreamFetcher(
    private val headers: Map<String, String>,
    private val guard: TransferGuard,
    private val limiter: SpeedLimiter = SpeedLimiter
) {
    private val keys = ConcurrentHashMap<String, ByteArray>()

    /** All qualities of the stream at [url], best first. */
    fun qualities(url: String): List<StreamQuality> {
        val (text, address) = text(url)
        if (!text.trimStart('\uFEFF', ' ', '\r', '\n').startsWith("#EXTM3U")) {
            if ("<MPD" !in text) throw StreamRefused("There is no video stream at this address")
            return DashManifest.parse(text, address)
        }
        return when (val list = HlsPlaylist.parse(text, address)) {
            is HlsPlaylist.Media -> listOf(StreamQuality(0, 0L, listOf(TrackSource.Parts(check(list))), list.seconds))
            HlsPlaylist.Protected -> throw protected()
            is HlsPlaylist.Master -> list.variants
                .map { StreamQuality(it.height, it.bandwidth, listOfNotNull(it.url, it.audioUrl).map(TrackSource::Playlist)) }
                .ifEmpty { throw StreamRefused("This stream has no video") }
        }
    }

    /** The parts a track consists of. */
    fun open(track: TrackSource): HlsPlaylist.Media = when (track) {
        is TrackSource.Parts -> check(track.media)
        is TrackSource.Playlist -> {
            val (text, address) = text(track.url)
            when (val list = HlsPlaylist.parse(text, address)) {
                is HlsPlaylist.Media -> check(list)
                HlsPlaylist.Protected -> throw protected()
                is HlsPlaylist.Master -> throw StreamRefused("This stream cannot be read")
            }
        }
        is TrackSource.File -> {
            val size = if (track.bytes > 0L) track.bytes else sizeOf(track.url)
            HlsPlaylist.Media((0L until size step FILE_PART_BYTES).mapIndexed { index, offset ->
                HlsSegment(track.url, 0.0, index.toLong(), null, offset, minOf(FILE_PART_BYTES, size - offset))
            }, header = null, live = false)
        }
    }

    private fun sizeOf(url: String): Long = get(url, "bytes=0-0") { response ->
        response.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull()?.takeIf { it > 0L }
    } ?: throw IOException("The server does not tell the size of this video")

    private fun check(list: HlsPlaylist.Media): HlsPlaylist.Media = when {
        list.live -> throw StreamRefused("This is a live broadcast. It can be saved once it has ended.")
        list.segments.isEmpty() -> throw StreamRefused("This stream has no video")
        else -> list
    }

    private fun protected() = StreamRefused("This video is copy-protected and cannot be saved")

    private fun text(url: String): Pair<String, String> = get(url) { response ->
        val body = response.body ?: throw IOException("Empty playlist")
        if (body.contentLength() > MAX_PLAYLIST_BYTES) throw StreamRefused("There is no video stream at this address")
        body.string() to response.request.url.toString()
    }

    /** Fetches [segments] from index [first] on and passes each to [write] in order. */
    suspend fun fetch(
        segments: List<HlsSegment>,
        first: Int,
        parallel: Int,
        onBytes: (Int) -> Unit,
        write: (index: Int, data: ByteArray) -> Unit
    ) = coroutineScope {
        val io = Dispatchers.IO.limitedParallelism(parallel)
        val waiting = ArrayDeque<Pair<Int, kotlinx.coroutines.Deferred<ByteArray>>>()
        var next = first
        while (next < segments.size || waiting.isNotEmpty()) {
            if (guard.shouldStop) break
            while (next < segments.size && waiting.size < parallel) {
                val index = next++
                waiting.addLast(index to async(io) { segment(segments[index], onBytes) })
            }
            val (index, data) = waiting.removeFirst()
            write(index, data.await())
        }
        waiting.forEach { it.second.cancel() }
    }

    suspend fun segment(segment: HlsSegment, onBytes: (Int) -> Unit = {}): ByteArray {
        var tries = 0
        while (true) {
            try {
                val data = load(segment, onBytes)
                return segment.key?.let { decrypt(data, it, segment.sequence) } ?: if (segment.length > 0) data else StreamCleaner.clean(data)
            } catch (e: StreamRefused) {
                throw e
            } catch (e: IOException) {
                val hopeless = e is HttpStatusException && e.code in 400..499 && e.code != 429
                if (guard.shouldStop || ++tries >= if (hopeless) 2 else MAX_TRIES) throw e
                delay(400L shl tries)
            }
        }
    }

    private fun load(segment: HlsSegment, onBytes: (Int) -> Unit): ByteArray {
        val range = if (segment.length > 0) "bytes=${segment.offset}-${segment.offset + segment.length - 1}" else null
        return get(segment.url, range) { response ->
            if (range != null && response.code == 200 && response.body?.contentLength() != segment.length) throw StreamRefused("This server only sends whole files")
            val body = response.body ?: throw IOException("Empty part")
            val out = ByteArrayOutputStream(body.contentLength().coerceIn(32_768, 16_000_000).toInt())
            val buffer = ByteArray(32 * 1024)
            val input = body.byteStream()
            var received = 0
            try {
                while (true) {
                    if (guard.shouldStop) throw IOException("Stopped")
                    val read = input.read(buffer)
                    if (read < 0) break
                    limiter.pass(read)
                    out.write(buffer, 0, read)
                    received += read
                    onBytes(read)
                    if (received > MAX_PART_BYTES) throw IOException("A part of the stream is too large")
                }
            } catch (e: IOException) {
                onBytes(-received) // it will be fetched again
                throw e
            }
            out.toByteArray()
        }
    }

    private fun decrypt(data: ByteArray, key: HlsKey, sequence: Long): ByteArray {
        val secret = keys.getOrPut(key.url) { get(key.url) { it.body?.bytes() ?: ByteArray(0) } }
        if (secret.size != 16) throw IOException("The key of this stream could not be loaded")
        // Without an explicit start value the number of the part is used.
        val iv = key.iv ?: ByteArray(16).also { for (i in 0 until 8) it[15 - i] = (sequence shr (8 * i)).toByte() }
        return try {
            Cipher.getInstance("AES/CBC/PKCS5Padding").run {
                init(Cipher.DECRYPT_MODE, SecretKeySpec(secret, "AES"), IvParameterSpec(iv))
                doFinal(data)
            }
        } catch (e: java.security.GeneralSecurityException) {
            throw IOException("A part of the stream could not be decrypted", e)
        }
    }

    private fun <T> get(url: String, range: String? = null, read: (okhttp3.Response) -> T): T {
        val builder = Request.Builder().url(url).withHeaders(url, headersFor(url))
        if (range != null) builder.header("Range", range)
        val call = NetworkClients.directDownloadClient().newCall(builder.build())
        val stop: () -> Unit = { call.cancel() }
        guard.attach(stop)
        try {
            return call.execute().use { response ->
                if (response.code != 200 && response.code != 206) throw HttpStatusException(response.code)
                read(response)
            }
        } catch (e: IllegalArgumentException) {
            throw IOException(e.message, e)
        } finally {
            guard.detach(stop)
        }
    }

    /** The login belongs to the site of the playlist; parts often come from elsewhere. */
    private fun headersFor(url: String): Map<String, String> {
        val host = hostOf(url)
        if (home == null) home = host
        return if (host == home) headers else com.khalsatorrent.amazedlr.core.RequestHeaders.withoutSecrets(headers)
    }

    @Volatile
    private var home: String? = null

    private fun hostOf(url: String) = url.substringAfter("://").substringBefore('/').substringBefore(':').lowercase()

    private companion object {
        const val MAX_TRIES = 6
        const val MAX_PART_BYTES = 200_000_000
        const val MAX_PLAYLIST_BYTES = 20_000_000L
        const val FILE_PART_BYTES = 3L * 1024 * 1024
    }
}
