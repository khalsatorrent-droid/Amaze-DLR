package com.khalsatorrent.amazedlr.network

import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.core.TransferGuard
import okhttp3.Request
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

data class ProbeResult(
    val finalUrl: String,
    val fileName: String,
    val mimeType: String,
    val totalBytes: Long,
    val supportsRanges: Boolean,
    val responseCode: Int
)

class ProbeException(message: String) : IOException(message)

/**
 * Network-only metadata probe. It reads headers from a one-byte Range request
 * and never schedules work, opens files or mutates download state. Cancellation
 * is cooperative through [TransferGuard].
 */
object DirectProbe {
    fun probe(url: String, guard: TransferGuard? = null): ProbeResult {
        val client = NetworkClients.directProbeClient()
        val request = Request.Builder()
            .url(url)
            .header("Range", "bytes=0-0")
            .header("Accept-Encoding", "identity")
            .header("User-Agent", NetworkClients.USER_AGENT)
            .header("Accept", "*/*")
            .build()
        val call = client.newCall(request)
        val stopHandle: () -> Unit = { call.cancel() }
        guard?.attach(stopHandle)
        try {
            if (guard?.shouldStop == true) throw ProbeException("Stopped")
            call.execute().use { response ->
                if (guard?.shouldStop == true) throw ProbeException("Stopped")
                val code = response.code
                if (code != 200 && code != 206) throw ProbeException(httpErrorMessage(code))

                val finalUrl = response.request.url.toString()
                val mimeHeader = Format.cleanMimeType(response.header("Content-Type"))
                val disposition = Format.parseContentDisposition(response.header("Content-Disposition"))
                val urlName = finalUrl.substringBefore('?').substringBefore('#')
                    .substringAfterLast('/').takeIf { it.isNotBlank() }
                val rawName = disposition ?: urlName ?: "download.bin"
                var fileName = Format.sanitizeFileName(rawName)
                val mime = mimeHeader ?: Format.mimeFromExtension(fileName)
                fileName = Format.ensureExtension(fileName, mime)

                val totalFromRange = Format.parseContentRangeTotal(response.header("Content-Range"))
                val contentLength = response.body?.contentLength() ?: -1L
                val supportsRanges: Boolean
                val totalBytes: Long
                if (code == 206) {
                    supportsRanges = totalFromRange != null && totalFromRange > 0L
                    totalBytes = totalFromRange ?: -1L
                } else {
                    supportsRanges = false
                    totalBytes = if (contentLength >= 0L) contentLength else -1L
                }
                return ProbeResult(
                    finalUrl = finalUrl,
                    fileName = fileName,
                    mimeType = mime,
                    totalBytes = totalBytes,
                    supportsRanges = supportsRanges,
                    responseCode = code
                )
            }
        } catch (e: ProbeException) {
            throw e
        } catch (e: IOException) {
            if (guard?.shouldStop == true) throw ProbeException("Stopped")
            throw ProbeException(friendlyNetworkError(e))
        } finally {
            guard?.detach(stopHandle)
        }
    }

    private fun httpErrorMessage(code: Int): String = when (code) {
        400 -> "Bad request (HTTP 400)"
        401 -> "Login required (HTTP 401)"
        403 -> "Access denied (HTTP 403) — the link may have expired or need a login"
        404 -> "File not found (HTTP 404)"
        405 -> "Method not allowed (HTTP 405)"
        408 -> "Server timed out (HTTP 408)"
        416 -> "Server rejected the range request (HTTP 416)"
        429 -> "Too many requests (HTTP 429)"
        in 500..599 -> "Server error (HTTP $code)"
        else -> "Server returned HTTP $code"
    }

    private fun friendlyNetworkError(e: IOException): String = when (e) {
        is UnknownHostException -> "Could not resolve host — check the link or your connection"
        is SocketTimeoutException -> "Connection timed out"
        is SSLException -> "Secure connection failed (TLS)"
        else -> e.message ?: "Network error"
    }
}
