package com.khalsatorrent.amazedlr.network

import com.khalsatorrent.amazedlr.core.ProxyCandidate
import kotlinx.coroutines.flow.Flow

/** What a scan tests against: the real file, and how much of it. */
data class ProbeTarget(
    val url: String,
    /** Total size of the file, or 0 when unknown. */
    val fileSize: Long,
    /** Bytes downloaded by the speed test. */
    val testBytes: Long,
    /** Size of one download part, used to judge the speed a real part would see. */
    val partBytes: Long
) {
    val isHttps: Boolean get() = url.startsWith("https://", ignoreCase = true)
}

sealed interface ProxyCheck {
    /** The proxy reached the file and answered a one-byte range correctly. */
    data class Usable(val latencyMs: Long) : ProxyCheck
    data class Rejected(val reason: String) : ProxyCheck
}

sealed interface ProxyMeasure {
    /** [rateMbps] is the body transfer rate; [firstByteMs] the wait before it started. */
    data class Measured(val rateMbps: Double, val firstByteMs: Long) : ProxyMeasure
    data class Rejected(val reason: String) : ProxyMeasure
}

/**
 * The network half of proxy finding. [ProxyScanner] owns all scheduling and only
 * talks to this contract, so the simulator can run the real scheduler against
 * modelled proxies in virtual time. Implementations must stop promptly when the
 * calling coroutine is cancelled.
 */
interface ProxyProber {
    /** Cheapest: does anything answer at this address? Sends nothing. */
    suspend fun knock(candidate: ProxyCandidate): Boolean

    /** Cheap: connect through the proxy and fetch one byte of the file. */
    suspend fun check(candidate: ProxyCandidate, target: ProbeTarget): ProxyCheck

    /** Expensive: time a real range on the connection opened by [check]. */
    suspend fun measure(candidate: ProxyCandidate, target: ProbeTarget, gateMbps: Double): ProxyMeasure
}

/** Emits each proxy list as soon as it arrives. Fails only when every list failed. */
fun interface ProxyFeeds {
    fun lists(): Flow<List<ProxyCandidate>>
}
