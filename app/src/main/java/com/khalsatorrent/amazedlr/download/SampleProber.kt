package com.khalsatorrent.amazedlr.download

import com.khalsatorrent.amazedlr.core.ProxyCandidate
import com.khalsatorrent.amazedlr.core.SpeedMeter
import com.khalsatorrent.amazedlr.network.Failures
import com.khalsatorrent.amazedlr.network.ProbeTarget
import com.khalsatorrent.amazedlr.network.ProxyMeasure
import com.khalsatorrent.amazedlr.network.ProxyProber
import com.khalsatorrent.amazedlr.network.ProxyScanner
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

/**
 * Tests proxies on parts of the file that are still missing, so the test itself brings
 * the download forward and nothing is fetched for the bin.
 *
 * Only for https links: there the content cannot be altered on the way. For http links
 * the ordinary test with its comparison is used.
 */
class SampleProber(
    private val base: ProxyProber,
    private val board: WorkBoard,
    private val transport: PartTransport,
    private val onBytes: (Int) -> Unit = {},
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L }
) : ProxyProber by base {
    override suspend fun measure(candidate: ProxyCandidate, target: ProbeTarget, gateMbps: Double): ProxyMeasure {
        if (!target.isHttps) return base.measure(candidate, target, gateMbps)
        val piece = board.sample(ProxyScanner.TEST_BYTES, nowMs())
            ?: return ProxyMeasure.Rejected("the download is almost done")
        // Parts of a stream are fetched whole and do not say beforehand how large they are.
        val expected = if (board.divisible) piece.endExclusive - piece.from else maxOf(target.partBytes, 1L)
        val meter = SpeedMeter(expected, nowMs())
        val sink = object : PartSink {
            override val piece = piece
            override val from = piece.from
            override val endExclusive = if (board.divisible) piece.endExclusive else board.reach(piece)
            override fun room() = if (hopeless()) 0L else board.room(piece)
            override fun stored(count: Int) {
                val now = nowMs()
                meter.add(count, now)
                board.stored(piece, count, now).let { if (it > 0) onBytes(it) }
            }

            private fun hopeless() = meter.runningMs > HOPELESS_AFTER_MS && meter.mbps() < gateMbps / 3
        }
        val limitMs = FIRST_BYTE_ALLOWANCE_MS + (expected * 8.0 / 1000.0 / gateMbps * 1.2).toLong()
        try {
            val ended = withTimeoutOrNull(limitMs) { transport.fetch(candidate, sink) }
            if (ended == null || meter.bytes < minOf(MIN_BYTES, expected / 4) || meter.mbps() < gateMbps / 3) return ProxyMeasure.Rejected("too slow")
            return ProxyMeasure.Measured(meter.mbps(), meter.firstByteMs)
        } catch (e: IOException) {
            return ProxyMeasure.Rejected(Failures.describe(e))
        } finally {
            board.giveBack(piece)
        }
    }

    private companion object {
        const val FIRST_BYTE_ALLOWANCE_MS = 3_000L
        const val HOPELESS_AFTER_MS = 2_000L
        const val MIN_BYTES = 64L * 1024L
    }
}
