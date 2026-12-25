package com.khalsatorrent.amazedlr.download

import com.khalsatorrent.amazedlr.core.ProxyCandidate
import com.khalsatorrent.amazedlr.network.Failures
import com.khalsatorrent.amazedlr.network.FatalTransferException
import com.khalsatorrent.amazedlr.network.HttpStatusException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** Where a transfer puts its bytes. */
interface PartSink {
    val from: Long
    val endExclusive: Long

    /** Bytes that may be read next; 0 means stop. */
    fun room(): Long

    /** Call after [count] bytes were written to the file. */
    fun stored(count: Int)
}

/** Moves bytes from the network into the file. Null [proxy] means a direct connection. */
interface PartTransport {
    /** Returns once [PartSink.room] is 0; throws [IOException] on any failure. Must stop when cancelled. */
    suspend fun fetch(proxy: ProxyCandidate?, sink: PartSink)
}

/** Hands out tested proxies and keeps looking for more while a download runs. */
interface ProxySupply {
    /** Changes whenever [take] might have a different answer. */
    val changes: StateFlow<Int>

    /** Slower proxies are neither handed out nor looked for. */
    var minSpeedMbps: Double

    fun take(): ProxyCandidate?

    /** True when [take] would return a proxy. */
    val available: Boolean

    /** The proxy delivered [mbps] over the last few seconds. */
    fun measured(proxy: ProxyCandidate, mbps: Double) {}

    /** True when the lane should trade [proxy] for the one [take] returns next. */
    fun shouldSwap(proxy: ProxyCandidate): Boolean = false

    /** The proxy worked, but the lane does not need it any more. */
    fun release(proxy: ProxyCandidate) {}

    /** The proxy is of no use to this download any more. [bytes] is what it delivered. */
    fun retire(proxy: ProxyCandidate, reason: String, bytes: Long)
}

interface LaneListener {
    /** The lane now uses [proxy], or a direct connection when null. */
    fun onRoute(lane: Int, proxy: ProxyCandidate?) {}

    /** The lane has nothing to use yet and waits for a proxy. */
    fun onWaiting(lane: Int) {}

    /** What one more direct lane adds, in Mbps, and the speeds it was worked out from. */
    fun onDirectMeasured(extraMbps: Double, oneLaneMbps: Double, allLanesMbps: Double) {}

    /** The direct lanes slowed down; each brings [eachMbps] now. */
    fun onDirectSlower(eachMbps: Double) {}
    fun onBytes(lane: Int, count: Int) {}
    fun onProblem(lane: Int, proxy: ProxyCandidate?, reason: String, bytes: Long, millis: Long) {}
}

/**
 * Runs the lanes of one download.
 *
 * Lane 0 is always direct. Every other lane uses a proxy when one is available. When a
 * proxy fails, stalls or becomes too slow, the lane drops it, keeps everything already
 * downloaded, and takes the next one. Until there is a next one it helps out with a
 * direct connection (if allowed), and switches back to a proxy at the next opportunity.
 *
 * Proxies only help when they are faster than the direct connection they replace, and
 * that depends on the server: some limit each address, others do not. The first seconds
 * of a download find out, by comparing one direct lane with all lanes direct. After that
 * only proxies faster than one more direct lane are used.
 *
 * Trouble with proxies can never fail a download; only the direct connection can.
 */
class LaneScheduler(
    private val board: PartBoard,
    private val transport: PartTransport,
    private val supply: ProxySupply,
    private val laneCount: Int,
    private val directFallback: Boolean,
    private val gateMbps: Double,
    private val shouldStop: () -> Boolean,
    private val listener: LaneListener = object : LaneListener {},
    private val tuning: LaneTuning = LaneTuning(),
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L }
) {
    private enum class Phase { ONE_DIRECT, ALL_DIRECT, DECIDED }

    @Volatile
    private var phase = if (directFallback && laneCount > 2) Phase.ONE_DIRECT else Phase.DECIDED

    private val directBytes = AtomicLong()

    /** Direct lanes other than lane 0, and what they brought. */
    private val fallbackLanes = AtomicInteger()
    private val fallbackBytes = AtomicLong()

    @Volatile
    private var fatal: String? = null

    /** Direct failures since any lane last received a byte. */
    private val directFailures = AtomicInteger()

    @Volatile
    private var lastByteAt = nowMs()

    /** Returns null when the file is complete or the download was stopped, otherwise the error. */
    suspend fun run(): String? = coroutineScope {
        val measuring = launch {
            if (phase != Phase.DECIDED) {
                measureDirect()
                watchDirect()
            }
        }
        List(laneCount) { lane -> launch { runLane(lane) } }.joinAll()
        measuring.cancel()
        fatal
    }

    private suspend fun measureDirect() {
        suspend fun speedOver(millis: Long): Double {
            delay(tuning.warmUpMs)
            val before = directBytes.get()
            delay(millis)
            return (directBytes.get() - before) * 8.0 / 1000.0 / millis
        }
        val one = speedOver(tuning.measureOneMs)
        phase = Phase.ALL_DIRECT
        val all = speedOver(tuning.measureAllMs)
        val extra = ((all - one) / (laneCount - 1)).coerceAtLeast(0.0)
        supply.minSpeedMbps = maxOf(gateMbps, extra)
        listener.onDirectMeasured(extra, one, all)
        phase = Phase.DECIDED
    }

    /**
     * Many servers are fast for a few seconds and slow down then. The first measurement is
     * therefore corrected whenever the direct lanes turn out to bring less than it promised.
     */
    private suspend fun watchDirect() {
        var low = 0
        while (true) {
            val lanesBefore = fallbackLanes.get()
            val before = fallbackBytes.get()
            delay(tuning.watchMs)
            val lanes = (lanesBefore + fallbackLanes.get()) / 2.0
            if (lanes < 1.0) continue
            val each = (fallbackBytes.get() - before) * 8.0 / 1000.0 / tuning.watchMs / lanes
            low = if (each < supply.minSpeedMbps * 0.7 && supply.minSpeedMbps > gateMbps) low + 1 else 0
            if (low >= 2) {
                low = 0
                supply.minSpeedMbps = maxOf(gateMbps, each)
                listener.onDirectSlower(each)
            }
        }
    }

    private val running: Boolean get() = !board.isDone && fatal == null && !shouldStop()

    private suspend fun CoroutineScope.runLane(lane: Int) {
        var proxy: ProxyCandidate? = null
        var delivered = 0L
        var strikes = 0
        var bytesPerMs = if (lane == 0) tuning.assumedDirectSpeed else 0.0
        var announced = false
        var claimed: ProxyCandidate? = null
        var refusals = 0

        while (running) {
            if (lane > 0 && proxy == null) {
                val version = supply.changes.value
                proxy = claimed ?: if (phase == Phase.DECIDED) supply.take() else null
                claimed = null
                if (proxy != null) {
                    delivered = 0L
                    strikes = 0
                    bytesPerMs = proxy.speedMbps * 125.0
                    listener.onRoute(lane, proxy)
                    announced = true
                } else if (!mayGoDirect()) {
                    listener.onWaiting(lane)
                    announced = false
                    withTimeoutOrNull(tuning.pollMs) { supply.changes.first { it != version } }
                    continue
                }
            }
            if (proxy == null && !announced) {
                bytesPerMs = tuning.assumedDirectSpeed
                listener.onRoute(lane, null)
                announced = true
            }

            val piece = board.next(lane, nowMs()) ?: board.help(lane, nowMs(), bytesPerMs)
            if (piece == null) {
                delay(tuning.idleMs)
                continue
            }
            val transfer = Transfer(lane, piece, proxy)
            val began = nowMs()
            val helping = lane > 0 && proxy == null
            if (helping) fallbackLanes.incrementAndGet()
            val problem = try {
                transfer(proxy, transfer)
            } finally {
                if (helping) fallbackLanes.decrementAndGet()
            }
            val millis = (nowMs() - began).coerceAtLeast(1L)
            delivered += transfer.bytes
            if (transfer.bytes > 0L) refusals = 0
            if (transfer.bytes >= PartBoard.MIN_SPLIT) bytesPerMs = transfer.bytes.toDouble() / millis
            board.giveBack(piece)
            claimed = transfer.claimed
            if (proxy != null && transfer.swap && problem == null) {
                supply.release(proxy)
                proxy = null
                announced = false
                continue
            }
            if (problem == null || !running) continue

            listener.onProblem(lane, proxy, problem.reason, transfer.bytes, millis)
            if (proxy != null) {
                // A connection that delivered something before it broke is worth another try.
                strikes = if (transfer.bytes >= tuning.worthKeepingBytes) 0 else strikes + 1
                if (problem.final || strikes >= tuning.maxStrikes) {
                    supply.retire(proxy, problem.reason, delivered)
                    proxy = null
                    announced = false
                }
            } else {
                countDirectFailure(problem)
                // Some servers allow only a few connections: ask again less and less often.
                val resumeAt = nowMs() + (tuning.directBackoffMs shl refusals.coerceAtMost(5))
                refusals++
                while (running && nowMs() < resumeAt && !(lane > 0 && supply.available)) delay(tuning.idleMs)
            }
        }
    }

    private fun mayGoDirect(): Boolean = directFallback && phase != Phase.ONE_DIRECT

    private class Problem(val reason: String, val final: Boolean)

    /** Runs one transfer. Returns null when the piece ended normally. */
    private suspend fun CoroutineScope.transfer(proxy: ProxyCandidate?, transfer: Transfer): Problem? {
        val job = async {
            try {
                transport.fetch(proxy, transfer)
                null
            } catch (e: FatalTransferException) {
                fatal = e.message
                null
            } catch (e: HttpStatusException) {
                Problem(Failures.describe(e), final = true)
            } catch (e: IOException) {
                Problem(Failures.describe(e), final = false)
            }
        }
        transfer.piece.abort = { job.cancel() }
        job.join()
        transfer.piece.abort = null
        @OptIn(ExperimentalCoroutinesApi::class)
        return when {
            job.isCancelled -> Problem("stalled", final = true)
            transfer.tooSlow -> Problem("too slow", final = true)
            else -> job.getCompleted()
        }
    }

    private fun countDirectFailure(problem: Problem) {
        val patience = if (problem.final) tuning.refusedPatienceMs else tuning.brokenPatienceMs
        if (directFailures.incrementAndGet() >= MIN_FAILURES && nowMs() - lastByteAt >= patience) fatal = problem.reason
    }

    private inner class Transfer(
        private val lane: Int,
        val piece: PartBoard.Piece,
        private val proxy: ProxyCandidate?
    ) : PartSink {
        override val from: Long get() = piece.from
        override val endExclusive: Long get() = piece.endExclusive

        var bytes = 0L
            private set
        var tooSlow = false
            private set

        /** A clearly faster proxy waits for this lane. */
        var swap = false
            private set
        private var windowStart = nowMs()
        private var windowBytes = 0L

        /** A proxy that became ready while this lane was helping out directly. */
        var claimed: ProxyCandidate? = null
            private set

        override fun room(): Long {
            if (tooSlow || swap || claimed != null || shouldStop()) return 0L
            if (lane > 0 && proxy == null && phase == Phase.DECIDED && bytes >= PartBoard.MIN_SPLIT && supply.available) {
                claimed = supply.take()
                if (claimed != null) return 0L
            }
            return board.room(piece)
        }

        override fun stored(count: Int) {
            val now = nowMs()
            val counted = board.stored(piece, count, now)
            bytes += counted
            directFailures.set(0)
            lastByteAt = now
            if (counted > 0) listener.onBytes(lane, counted)
            if (proxy == null) {
                directBytes.addAndGet(counted.toLong())
                if (lane > 0) fallbackBytes.addAndGet(counted.toLong())
                return
            }
            windowBytes += count
            val elapsed = now - windowStart
            if (elapsed >= tuning.speedWindowMs) {
                val mbps = windowBytes * 8.0 / 1000.0 / elapsed
                if (mbps < maxOf(gateMbps, supply.minSpeedMbps) * tuning.minGateShare) tooSlow = true
                supply.measured(proxy, mbps)
                if (!tooSlow && supply.shouldSwap(proxy)) swap = true
                windowStart = now
                windowBytes = 0L
            }
        }
    }

    private companion object {
        const val MIN_FAILURES = 5
    }
}

/** Defaults chosen with the simulator in `src/test/.../sim`. */
data class LaneTuning(
    /** Time a connection gets to reach full speed before it is measured. */
    val warmUpMs: Long = 1_000L,
    val measureOneMs: Long = 2_000L,
    val measureAllMs: Long = 3_000L,

    /** How often the direct lanes are compared with the first measurement. */
    val watchMs: Long = 4_000L,
    /** Failures in a row without real progress before a proxy is dropped. */
    val maxStrikes: Int = 2,
    /** A connection that delivered this much before breaking does not count as a failure. */
    val worthKeepingBytes: Long = 512L * 1024L,
    val speedWindowMs: Long = 5_000L,
    /** A proxy is dropped when it runs below this share of the speed asked for. */
    val minGateShare: Double = 0.5,
    /** The download fails when no lane received anything for this long, for example without a network. */
    val brokenPatienceMs: Long = 25_000L,
    /** The same when the server answers but refuses, for example because the link has expired. */
    val refusedPatienceMs: Long = 6_000L,
    val directBackoffMs: Long = 250L,
    val pollMs: Long = 500L,
    val idleMs: Long = 100L,
    /** Bytes per millisecond a direct lane is assumed to reach until it has been measured. */
    val assumedDirectSpeed: Double = 500.0
)
