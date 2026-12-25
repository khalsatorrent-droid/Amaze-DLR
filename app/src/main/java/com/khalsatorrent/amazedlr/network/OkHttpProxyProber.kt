package com.khalsatorrent.amazedlr.network

import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.core.ProxyCandidate
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.math.min

/**
 * Tests proxies with real requests for the target file.
 *
 * Both steps use the same connection settings as a download lane, so the
 * connection opened by [check] is reused by [measure] and then by the lane.
 */
class OkHttpProxyProber(
    private val clientFor: (ProxyCandidate) -> OkHttpClient = NetworkClients::proxyTestClient,
    private val directClient: () -> OkHttpClient = NetworkClients::directProbeClient,
    private val io: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(MAX_THREADS)
) : ProxyProber {
    private val referenceLock = Mutex()
    private var referenceLoaded = false
    private var reference: ByteArray? = null

    override suspend fun check(candidate: ProxyCandidate, target: ProbeTarget): ProxyCheck {
        val started = System.nanoTime()
        val problem = request(candidate, target, lastByte = 0L) { response ->
            response.problemWith(target) ?: run {
                val body = response.body ?: return@run "Empty body"
                if (body.byteStream().readBytes(limit = 2) == 1) null else "Wrong length"
            }
        }
        return if (problem == null) {
            ProxyCheck.Usable((System.nanoTime() - started) / 1_000_000L)
        } else {
            ProxyCheck.Rejected(problem)
        }
    }

    override suspend fun measure(candidate: ProxyCandidate, target: ProbeTarget, gateMbps: Double): ProxyMeasure {
        // An http:// response is not protected in transit, so compare it with the real bytes.
        val expected = if (target.isHttps) null else referenceDigest(target)
        var result: ProxyMeasure = ProxyMeasure.Rejected("No response")
        val asked = System.nanoTime()
        val limitMs = FIRST_BYTE_ALLOWANCE_MS + (target.testBytes * 8.0 / 1000.0 / gateMbps * 1.15).toLong()
        val problem = request(candidate, target, lastByte = target.testBytes - 1L, limitMs = limitMs) { response ->
            response.problemWith(target) ?: run {
                val body = response.body ?: return@run "Empty body"
                result = body.byteStream().use { input ->
                    val digest = expected?.let { MessageDigest.getInstance("SHA-256") }
                    val buffer = ByteArray(16 * 1024)
                    var total = 0L
                    var firstRead = 0
                    var firstAt = asked
                    while (total < target.testBytes) {
                        val read = input.read(buffer, 0, min(buffer.size.toLong(), target.testBytes - total).toInt())
                        if (read == -1) break
                        digest?.update(buffer, 0, read)
                        total += read
                        val now = System.nanoTime()
                        if (firstRead == 0) {
                            firstRead = read
                            firstAt = now
                        } else if (hopeless(total - firstRead, now - firstAt, gateMbps)) {
                            return@run "Too slow"
                        }
                    }
                    if (total < target.testBytes) return@run "Short body"
                    if (digest != null && !digest.digest().contentEquals(expected)) return@run "Altered content"
                    val transferNs = (System.nanoTime() - firstAt).coerceAtLeast(1_000_000L)
                    // Bytes that arrived with the first read were already on their way: do not count them.
                    ProxyMeasure.Measured(
                        rateMbps = (total - firstRead) * 8.0 * 1000.0 / transferNs,
                        firstByteMs = (firstAt - asked) / 1_000_000L
                    )
                }
                null
            }
        }
        return if (problem == null) result else ProxyMeasure.Rejected(problem)
    }

    /** After a second of data, a rate under half the gate will not recover. */
    private fun hopeless(bytes: Long, elapsedNs: Long, gateMbps: Double): Boolean =
        elapsedNs > 1_000_000_000L && bytes * 8.0 * 1000.0 / elapsedNs < gateMbps / 2

    private fun Response.problemWith(target: ProbeTarget): String? {
        if (code != 206) return "HTTP $code"
        val range = header("Content-Range")
        if (Format.parseContentRangeStart(range) != 0L) return "Wrong range"
        val total = Format.parseContentRangeTotal(range)
        if (target.fileSize > 0L && total != null && total != target.fileSize) return "Different file"
        return null
    }

    private suspend fun referenceDigest(target: ProbeTarget): ByteArray? = referenceLock.withLock {
        if (!referenceLoaded) {
            referenceLoaded = true
            reference = directClient().newCall(rangeRequest(target, target.testBytes - 1L)).executeCancellable(io) { response ->
                val bytes = if (response.code == 206) response.body?.bytes() else null
                bytes?.takeIf { it.size.toLong() == target.testBytes }
                    ?.let { MessageDigest.getInstance("SHA-256").digest(it) }
            }.getOrNull()
        }
        reference
    }

    private fun rangeRequest(target: ProbeTarget, lastByte: Long): Request = Request.Builder()
        .url(target.url)
        .header("Range", "bytes=0-$lastByte")
        .header("Accept-Encoding", "identity")
        .header("User-Agent", NetworkClients.USER_AGENT)
        .header("Accept", "*/*")
        .build()

    /** Runs one request; returns null when [handle] was satisfied, otherwise the problem. */
    private suspend fun request(
        candidate: ProxyCandidate,
        target: ProbeTarget,
        lastByte: Long,
        limitMs: Long? = null,
        handle: (Response) -> String?
    ): String? {
        val call = try {
            clientFor(candidate).newCall(rangeRequest(target, lastByte))
        } catch (e: IllegalArgumentException) {
            return e.message ?: "Unusable proxy address"
        }
        if (limitMs != null) call.timeout().timeout(limitMs, TimeUnit.MILLISECONDS)
        return call.executeCancellable(io, handle).getOrElse { it.message ?: "Connection failed" }
    }

    private fun java.io.InputStream.readBytes(limit: Int): Int {
        var count = 0
        while (count < limit && read() != -1) count++
        return count
    }

    private companion object {
        const val MAX_THREADS = 128
        const val FIRST_BYTE_ALLOWANCE_MS = 2_000L
    }
}
