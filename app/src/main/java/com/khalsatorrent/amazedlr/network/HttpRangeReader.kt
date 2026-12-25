package com.khalsatorrent.amazedlr.network

import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.core.ProxyCandidate
import com.khalsatorrent.amazedlr.core.RequestHeaders
import com.khalsatorrent.amazedlr.core.TransferGuard
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One open HTTP response bound to a single lane. The scheduler reads bytes from
 * [input] and writes them through the storage layer; all protocol validation
 * (206 status, Content-Range start, identity encoding) lives here.
 */
class RangeSession internal constructor(
    private val response: Response,
    private val call: Call,
    private val stopHandle: () -> Unit,
    private val guard: TransferGuard?,
    val responseCode: Int,
    val startOffset: Long,
    val expectedBytes: Long
) : Closeable {
    private val closed = AtomicBoolean(false)
    private val body = response.body ?: throw IOException("Empty response body")
    val input: InputStream = body.byteStream()

    fun read(buffer: ByteArray, offset: Int = 0, length: Int = buffer.size): Int {
        return input.read(buffer, offset, length)
    }

    fun cancel() {
        runCatching { call.cancel() }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            runCatching { response.close() }
            guard?.detach(stopHandle)
        }
    }
}

/**
 * Network-only byte-range reader. It knows how to talk HTTP through a direct or
 * proxy client and hands validated streams to the engine; it never touches files,
 * queues, retries or progress state.
 */
class HttpRangeReader private constructor(
    private val client: OkHttpClient,
    private val url: String,
    private val headers: Map<String, String>
) {
    /**
     * Opens a bounded `Range: bytes=start-endInclusive` request.
     * Requires HTTP 206 and a matching Content-Range start.
     */
    fun openRange(start: Long, endInclusive: Long, guard: TransferGuard? = null): RangeSession {
        require(start >= 0L && endInclusive >= start) { "Invalid byte range" }
        val request = baseRequest()
            .header("Range", "bytes=$start-$endInclusive")
            .build()
        return execute(request, guard, requirePartial = true, requestedStart = start, expectedBytes = endInclusive - start + 1L)
    }

    /**
     * Opens a single-stream response. When [rangeStart] is set the request asks for
     * `bytes=rangeStart-`; the server may still answer 200, which the caller detects
     * via [RangeSession.responseCode] and handles by restarting from byte 0.
     */
    fun openStream(rangeStart: Long? = null, guard: TransferGuard? = null): RangeSession {
        val builder = baseRequest()
        if (rangeStart != null && rangeStart > 0L) builder.header("Range", "bytes=$rangeStart-")
        return execute(
            request = builder.build(),
            guard = guard,
            requirePartial = false,
            requestedStart = rangeStart ?: 0L,
            expectedBytes = -1L
        )
    }

    private fun baseRequest(): Request.Builder = Request.Builder()
        .url(url)
        .withHeaders(url, headers)

    private fun execute(
        request: Request,
        guard: TransferGuard?,
        requirePartial: Boolean,
        requestedStart: Long,
        expectedBytes: Long
    ): RangeSession {
        val call = client.newCall(request)
        val stopHandle: () -> Unit = { call.cancel() }
        guard?.attach(stopHandle)
        try {
            if (guard?.shouldStop == true) throw IOException("Stopped")
            val response = call.execute()
            try {
                val code = response.code
                if (requirePartial) {
                    if (code != 206) throw HttpStatusException(code, HttpStatusException.retryAfter(response.header("Retry-After")))
                } else if (code != 200 && code != 206) {
                    throw HttpStatusException(code, HttpStatusException.retryAfter(response.header("Retry-After")))
                }
                if (code == 206) {
                    val headerStart = Format.parseContentRangeStart(response.header("Content-Range"))
                    if (headerStart != null && headerStart != requestedStart) {
                        throw IOException("Server returned the wrong byte range")
                    }
                }
                val actualStart = if (code == 206) requestedStart else 0L
                return RangeSession(
                    response = response,
                    call = call,
                    stopHandle = stopHandle,
                    guard = guard,
                    responseCode = code,
                    startOffset = actualStart,
                    expectedBytes = expectedBytes
                )
            } catch (e: Exception) {
                runCatching { response.close() }
                throw e
            }
        } catch (e: Exception) {
            guard?.detach(stopHandle)
            throw e
        }
    }

    companion object {
        fun direct(url: String, headers: Map<String, String> = emptyMap()): HttpRangeReader =
            HttpRangeReader(NetworkClients.directDownloadClient(), url, headers)

        fun forLane(url: String, proxy: ProxyCandidate?, headers: Map<String, String> = emptyMap()): HttpRangeReader {
            if (proxy == null) return direct(url, headers)
            check(proxy.protocol == MobileData.PROTOCOL || RequestHeaders.canUseProxies(url, headers)) { "Logins never go through a proxy without encryption" }
            return HttpRangeReader(NetworkClients.proxyDownloadClient(proxy), url, headers)
        }
    }
}
