package com.khalsatorrent.amazedlr.network

import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException

/** The server or proxy answered, but not with the requested bytes. */
/** [retryAfterMs] is what the server asks to wait, or 0. */
class HttpStatusException(val code: Int, val retryAfterMs: Long = 0L) : IOException("HTTP $code") {
    companion object {
        /** Reads a Retry-After header; dates are rare and not worth the trouble. */
        fun retryAfter(header: String?): Long = (header?.trim()?.toLongOrNull() ?: 0L).coerceIn(0L, 3_600L) * 1000L
    }
}

/** A problem that no other connection can solve, such as a full disk. */
class FatalTransferException(message: String) : IOException(message)

/** Short, groupable reasons without addresses or links, for the log and the lane display. */
object Failures {
    const val WRONG_CERTIFICATE = "wrong certificate"
    private val links = Regex("""https?://\S+""")
    private val addresses = Regex("""/?\d{1,3}(\.\d{1,3}){3}(:\d+)?""")
    private val connectCode = Regex("""CONNECT: (\d{3})""")

    fun describe(error: Throwable): String {
        val message = error.message.orEmpty()
        return when {
            error is HttpStatusException || error is FatalTransferException -> message
            error is SocketTimeoutException ->
                if (message.contains("connect", ignoreCase = true)) "connect timed out" else "read timed out"
            error is InterruptedIOException -> "timed out"
            error is UnknownHostException -> "unknown host"
            error is ConnectException -> if (message.contains("refused", true)) "connection refused" else "could not connect"
            error is SSLException ->
                if (generateSequence<Throwable>(error) { it.cause }.any { it is CertificateException }) WRONG_CERTIFICATE else "TLS failed"
            error is EOFException || message.contains("unexpected end of stream") -> "connection closed"
            message.contains("reset", true) || message.contains("broken pipe", true) -> "connection reset"
            connectCode.containsMatchIn(message) -> "proxy answered ${connectCode.find(message)!!.groupValues[1]}"
            else -> message.replace(links, "link").replace(addresses, "address").take(80)
                .ifBlank { error.javaClass.simpleName }
        }
    }
}
