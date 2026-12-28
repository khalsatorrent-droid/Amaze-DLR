package com.khalsatorrent.amazedlr.download

import com.khalsatorrent.amazedlr.core.ProxyCandidate
import com.khalsatorrent.amazedlr.network.Failures
import com.khalsatorrent.amazedlr.network.FatalTransferException
import com.khalsatorrent.amazedlr.network.HttpStatusException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.min

/** Where a transfer puts its bytes. */
interface PartSink {
    /** What is being fetched right now. */
    val piece: Piece
    val from: Long

    /** As far as the request should reach. The transfer may end earlier: see [room]. */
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

    /** False while the user wants none; lanes on proxies then go direct. */
    val wanted: Boolean get() = true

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

    /**
     * The proxy has tired: it worked and then became slow or silent. Free proxies often do
     * that after some seconds and recover. Returns true when it will be handed out again
     * after a rest. [bytes] is what it delivered since it was taken.
     */
    fun rest(proxy: ProxyCandidate, reason: String, bytes: Long): Boolean {
        retire(proxy, reason, bytes)
        return false
    }

    /** The proxy is of no use to this download any more. [bytes] is what it delivered. */
    fun retire(proxy: ProxyCandidate, reason: String, bytes: Long)
}

/** A second network of the phone, next to the one everything else uses. */
interface MobileRoute {
    /** Stands for the network, or null while it must not be used. May change at any time. */
    fun route(): ProxyCandidate?

    /** Records [bytes] of use. False when the user's limit is reached. */
    fun spend(bytes: Int): Boolean

    /** Lanes it may have at most. */
    val maxLanes: Int
}

interface LaneListener {
    /** The lane now uses [proxy], or a direct connection when null. */
    fun onRoute(lane: Int, proxy: ProxyCandidate?) {}

    /** The lane has nothing to use yet and waits for a proxy. */
    fun onWaiting(lane: Int) {}

    /** What one more direct lane adds, in Mbps, next to what each brought before and what all bring now. */
    fun onDirectMeasured(extraMbps: Double, eachMbps: Double, allMbps: Double) {}

    /** The direct lanes slowed down; each brings [eachMbps] now. */
    fun onDirectSlower(eachMbps: Double) {}

    /** [extra] direct lanes are open beyond the usual ones, because of [reason]. */
    fun onExtraLanes(extra: Int, reason: String) {}

    /** An extra lane has ended. */
    fun onClosed(lane: Int) {}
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
 * Many servers limit each connection. There, more direct lanes are opened, up to
 * [maxLanes], for as long as every new one really adds speed, until the phone's own
 * connection is full or the server turns connections away.
 *
 * Proxies only help when they are faster than the direct connection they replace. The
 * first step above shows what one more direct lane adds, and only proxies faster than
 * that are used.
 *
 * With a [mobile] route, one lane starts over mobile data next to the direct Wi-Fi lane, and
 * more are added only while each adds speed. For the server that is another address with
 * limits of its own, so these lanes are counted and tuned on their own.
 *
 * Trouble with proxies or mobile data can never fail a download; only the direct connection can.
 */
class LaneScheduler(
    private val board: WorkBoard,
    private val transport: PartTransport,
    private val supply: ProxySupply,
    private val laneCount: Int,
    private val directFallback: Boolean,
    private val gateMbps: Double,
    private val shouldStop: () -> Boolean,
    private val listener: LaneListener = object : LaneListener {},
    private val tuning: LaneTuning = LaneTuning(),
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
    /** Lanes from [laneCount] on are always direct and only open while they add speed. */
    private val maxLanes: Int = laneCount,
    /** Mobile data next to Wi-Fi. Its lanes come after all others, one at first. */
    private val mobile: MobileRoute? = null,
    /** True while the user limits the speed. Then slowness says nothing about a connection. */
    private val limited: () -> Boolean = { false }
) {
    /** True once it is known what a direct lane is worth; until then no lane takes a proxy. */
    @Volatile
    private var decided = !directFallback && supply.wanted

    /** Lanes that share one address: what they brought, how many are at work, and what the server thinks of it. */
    private inner class Group(val first: Int, val base: Int, val limit: Int) {
        val bytes = AtomicLong()
        val busy = AtomicInteger()
        val refusals = AtomicInteger()

        /** Lanes with this number and above close. */
        @Volatile
        var open = first + base

        /** Connections the server accepts at once, as far as known, and when to try one more. */
        @Volatile
        private var accepted = Int.MAX_VALUE
        private var tryMoreAt = 0L
        private var patience = 0

        /** Takes one of the connections the server accepts. */
        fun enter(): Boolean {
            if (accepted != Int.MAX_VALUE) synchronized(this) {
                val now = nowMs()
                if (now >= tryMoreAt) {
                    accepted++
                    tryMoreAt = now + tuning.moreAfterMs
                    if (accepted >= limit) accepted = Int.MAX_VALUE
                }
            }
            while (true) {
                val at = busy.get()
                if (at >= accepted) return false
                if (busy.compareAndSet(at, at + 1)) return true
            }
        }

        fun leave() = busy.decrementAndGet()

        /** The server turned a connection away while others were [running]. */
        fun refused(running: Int, retryAfterMs: Long) = synchronized(this) {
            refusals.incrementAndGet()
            if (running < 1 && retryAfterMs <= 0L) return@synchronized
            val now = nowMs()
            // One wave of refusals counts once.
            if (accepted == Int.MAX_VALUE || running < accepted) {
                accepted = running.coerceAtLeast(1)
                patience = (patience + 1).coerceAtMost(4)
            }
            tryMoreAt = now + maxOf(tuning.moreAfterMs * patience, retryAfterMs.coerceAtMost(tuning.longestRetryAfterMs))
        }
    }

    private val direct = Group(0, laneCount, maxLanes - laneCount)
    private val cellular = Group(maxLanes, MOBILE_LANES, ((mobile?.maxLanes ?: 0) - MOBILE_LANES).coerceAtLeast(0))

    /** The server does not serve this download on the other network. */
    @Volatile
    private var mobileRefused = false

    private val mayGoDirect: Boolean get() = directFallback || !supply.wanted

    private val transfers = ConcurrentHashMap<Int, Transfer>()

    @Volatile
    private var fatal: String? = null

    /** Direct failures since any lane last received a byte. */
    private val directFailures = AtomicInteger()

    @Volatile
    private var lastByteAt = nowMs()

    /** Returns null when the file is complete or the download was stopped, otherwise the error. */
    suspend fun run(): String? = coroutineScope {
        val watching = launch { watchSilence() }
        val measuring = launch {
            while (!mayGoDirect) delay(tuning.pollMs)
            tune(direct) { runLane(it) }
        }
        val overMobile = if (mobile == null) null else launch {
            repeat(MOBILE_LANES) { launch { runMobileLane(cellular.first + it, mobile) } }
            while (cellular.bytes.get() == 0L) delay(tuning.pollMs)
            tune(cellular) { runMobileLane(it, mobile) }
        }
        List(laneCount) { lane -> launch { runLane(lane) } }.joinAll()
        overMobile?.cancel()
        measuring.cancel()
        watching.cancel()
        fatal
    }

    /** Direct lanes over a short time: how many worked, and how fast. */
    private class Pace(val lanes: Double, val mbps: Double, val refusals: Int) {
        val each: Double get() = if (lanes < 0.5) 0.0 else mbps / lanes
    }

    private suspend fun pace(group: Group, millis: Long): Pace {
        val bytes = group.bytes.get()
        val refusals = group.refusals.get()
        var lanes = 0
        var samples = 0
        val until = nowMs() + millis
        val began = nowMs()
        while (nowMs() < until) {
            delay(tuning.idleMs)
            lanes += group.busy.get()
            samples++
        }
        val took = (nowMs() - began).coerceAtLeast(1L)
        return Pace(lanes.toDouble() / samples, (group.bytes.get() - bytes) * 8.0 / 1000.0 / took, group.refusals.get() - refusals)
    }

    /**
     * Opens more direct lanes while each new one adds speed, and closes the last ones again
     * when they did not. Conditions change, so it tries again from time to time.
     *
     * What a direct lane brings is also what a proxy has to beat. Many servers are fast for
     * a few seconds and slow down then, so that is corrected later.
     */
    private suspend fun CoroutineScope.tune(group: Group, open: suspend CoroutineScope.(lane: Int) -> Unit) {
        val isDirect = group === direct
        val name = if (isDirect) "" else "mobile data: "
        val jobs = HashMap<Int, Job>()
        var extra = 0
        var step = group.base
        var hold = tuning.holdMs
        var low = 0
        delay(tuning.warmUpMs)
        var before = pace(group, tuning.paceMs)
        var waited = 0
        while (before.mbps <= 0.0) { // a server that takes its time to answer
            if (++waited == 2 && isDirect) decide(gateMbps, before, before, 0.0)
            before = pace(group, tuning.paceMs)
        }
        while (true) {
            val more = min(step, group.limit - extra)
            if (more > 0 && (mayGoDirect || !isDirect) && !limited() && before.refusals == 0 && before.each > 0.0 && worthwhile(before)) {
                group.open = group.first + group.base + extra + more
                for (lane in group.first + group.base until group.open) {
                    if (jobs[lane]?.isActive != true) jobs[lane] = launch { open(lane) }
                }
                delay(tuning.warmUpMs)
                var after = pace(group, tuning.paceMs)
                var brings = brings(before, after)
                if (after.refusals == 0 && brings < before.each * tuning.worthOpening) {
                    // New connections may need longer to get going.
                    after = pace(group, tuning.paceMs)
                    brings = brings(before, after)
                }
                if (isDirect) decide(if (after.refusals > 0) gateMbps else worth(before), before, after, brings)
                if (after.refusals == 0 && brings >= before.each * tuning.worthOpening) {
                    extra += more
                    step = group.base * 2
                    hold = tuning.holdMs
                    listener.onExtraLanes(extra, name + "each adds speed: ${mbps(after)}")
                    before = after
                    continue
                }
                group.open = group.first + group.base + extra
                listener.onExtraLanes(extra, name + if (after.refusals > 0) "the server refuses more" else "more do not help: ${mbps(before)}, then ${mbps(after)}")
            } else if (isDirect) {
                decide(worth(before), before, before, 0.0)
            }
            // Watch what is there until the next attempt.
            val next = nowMs() + hold
            hold = (hold * 2).coerceAtMost(tuning.longestHoldMs)
            step = tuning.nextStep
            while (nowMs() < next) {
                before = pace(group, tuning.watchMs)
                if (before.lanes < 1.0 || !isDirect) continue
                low = if (before.each < supply.minSpeedMbps * 0.7 && supply.minSpeedMbps > gateMbps) low + 1 else 0
                if (low >= 2) {
                    low = 0
                    supply.minSpeedMbps = maxOf(gateMbps, before.each)
                    listener.onDirectSlower(before.each)
                }
            }
        }
    }

    /** What each lane opened between [before] and [after] added. */
    private fun brings(before: Pace, after: Pace): Double {
        val added = after.lanes - before.lanes
        // Proxies may have taken over some lanes meanwhile; then the speed of each tells.
        return (if (added >= 1.0) (after.mbps - before.mbps) / added else after.each).coerceIn(0.0, before.each)
    }

    /** From now on lanes take proxies, if they bring [needed]. Only the first call counts. */
    private fun decide(needed: Double, before: Pace, after: Pace, brings: Double) {
        if (decided) return
        supply.minSpeedMbps = needed
        listener.onDirectMeasured(brings, before.each, after.mbps)
        decided = true
    }

    /**
     * What a proxy has to beat: the direct lane it replaces. Where the server turns some
     * away already, there is no such lane, and anything a proxy brings is a gain.
     */
    private fun worth(pace: Pace) = if (pace.refusals > 0) gateMbps else maxOf(gateMbps, pace.each)

    /** Opening lanes for the last seconds of a file only costs connections. */
    private fun worthwhile(pace: Pace) = board.missing * 8.0 / 1000.0 / pace.mbps > tuning.worthTuningMs

    private fun mbps(pace: Pace) = "%.1f Mbps on %.0f".format(Locale.US, pace.mbps, pace.lanes)

    /**
     * Ends transfers that went silent long before the network library gives up on them. The
     * lane keeps what it has and goes on with a new connection.
     */
    private suspend fun watchSilence() {
        while (true) {
            delay(tuning.idleMs * 3)
            val now = nowMs()
            for ((lane, transfer) in transfers) {
                if (closing(lane) && board.divisible || now - transfer.movedAt > transfer.patienceMs(now)) transfer.piece.abort?.invoke()
            }
        }
    }

    private fun closing(lane: Int) = if (lane < cellular.first) lane >= direct.open else lane >= cellular.open || mobileRefused || mobile?.route() == null

    private val running: Boolean get() = !board.isDone && fatal == null && !shouldStop()

    private suspend fun CoroutineScope.runLane(lane: Int) {
        var proxy: ProxyCandidate? = null
        var delivered = 0L
        var strikes = 0
        var bytesPerMs = if (lane == 0) tuning.assumedDirectSpeed else 0.0
        var announced = false
        var claimed: ProxyCandidate? = null
        var refusals = 0
        var silences = 0
        val gauge = Gauge()

        while (running && !closing(lane)) {
            if (lane in 1 until laneCount && proxy == null) {
                val version = supply.changes.value
                proxy = claimed ?: if (decided) supply.take() else null
                claimed = null
                if (proxy != null) {
                    delivered = 0L
                    strikes = 0
                    gauge.reset()
                    silences = 0
                    bytesPerMs = proxy.speedMbps * 125.0
                    listener.onRoute(lane, proxy)
                    announced = true
                } else if (!mayGoDirect) {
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

            // The server accepts only so many connections: wait for one to end instead of asking again and again.
            if (proxy == null && !direct.enter()) {
                delay(tuning.idleMs)
                continue
            }
            val piece = board.next(lane, nowMs()) ?: board.help(lane, nowMs(), bytesPerMs)
            if (piece == null) {
                if (proxy == null) direct.leave()
                delay(tuning.idleMs)
                continue
            }
            val transfer = Transfer(lane, piece, proxy, gauge, silences)
            val began = nowMs()
            transfers[lane] = transfer
            val problem = try {
                transfer(proxy, transfer)
            } finally {
                transfers.remove(lane)
                if (proxy == null) direct.leave()
            }
            if (problem != null) gauge.pause()
            val millis = (nowMs() - began).coerceAtLeast(1L)
            delivered += transfer.bytes
            if (transfer.bytes > 0L) {
                refusals = 0
                silences = 0
            }
            if (transfer.bytes >= PartBoard.MIN_SPLIT) bytesPerMs = transfer.bytes.toDouble() / millis
            board.giveBack(transfer.piece, refused = problem?.final == true && !problem.tired)
            claimed = transfer.claimed
            if (proxy != null && (transfer.swap || !supply.wanted) && problem == null) {
                supply.release(proxy)
                proxy = null
                announced = false
                continue
            }
            if (problem == null || !running || closing(lane) || transfer.piece.superseded) continue

            listener.onProblem(lane, proxy, problem.reason, transfer.bytes, millis)
            if (proxy != null) {
                // A connection that delivered something before it broke is worth another try.
                strikes = if (transfer.bytes >= tuning.worthKeepingBytes) 0 else strikes + 1
                val tired = problem.tired
                // One that has not sent a single byte gets no second try while another is waiting.
                val useless = delivered == 0L && supply.available
                if (problem.final || strikes >= tuning.maxStrikes || useless || tired && supply.available) {
                    if (tired) supply.rest(proxy, problem.reason, delivered) else supply.retire(proxy, problem.reason, delivered)
                    proxy = null
                    announced = false
                }
            } else {
                if (problem.tired) silences++ else if (problem.final) direct.refused(receiving(direct), problem.retryAfterMs)
                countDirectFailure(problem)
                if (lane >= laneCount && !problem.tired) break // the server does not want this many
                // Some servers allow only a few connections: ask again less and less often.
                val resumeAt = nowMs() + (tuning.directBackoffMs shl refusals.coerceAtMost(5))
                refusals++
                while (running && nowMs() < resumeAt && !(lane in 1 until laneCount && supply.available)) delay(tuning.idleMs)
            }
        }
        if (lane >= laneCount) listener.onClosed(lane)
    }

    /** Lanes over [group]'s address that are getting something right now. */
    private fun receiving(group: Group): Int {
        val now = nowMs()
        return transfers.count { (lane, transfer) -> (lane >= cellular.first) == (group === cellular) && transfer.usesOwnAddress && transfer.bytes > 0L && now - transfer.movedAt < 1_000L }
    }

    /** A lane over mobile data. It only ever helps: whatever goes wrong here, the others go on. */
    private suspend fun CoroutineScope.runMobileLane(lane: Int, mobile: MobileRoute) {
        var shown = false
        var failures = 0
        var bytesPerMs = tuning.assumedDirectSpeed / 4
        while (running && !mobileRefused && lane < cellular.open) {
            val route = mobile.route()
            if (route == null) {
                if (shown) listener.onClosed(lane)
                shown = false
                delay(tuning.pollMs)
                continue
            }
            if (!shown) listener.onRoute(lane, route)
            shown = true
            if (!cellular.enter()) {
                delay(tuning.idleMs)
                continue
            }
            val piece = board.next(lane, nowMs()) ?: board.help(lane, nowMs(), bytesPerMs)
            if (piece == null) {
                cellular.leave()
                delay(tuning.idleMs)
                continue
            }
            val transfer = Transfer(lane, piece, route, Gauge(), silences = 0, mobile = mobile)
            val began = nowMs()
            transfers[lane] = transfer
            val problem = try {
                transfer(route, transfer)
            } finally {
                transfers.remove(lane)
                cellular.leave()
            }
            val millis = (nowMs() - began).coerceAtLeast(1L)
            if (transfer.bytes >= PartBoard.MIN_SPLIT) bytesPerMs = transfer.bytes.toDouble() / millis
            if (transfer.bytes > 0L) failures = 0
            board.giveBack(transfer.piece, refused = problem?.final == true)
            if (problem == null || !running || closing(lane) || transfer.piece.superseded) continue
            listener.onProblem(lane, route, problem.reason, transfer.bytes, millis)
            when {
                // The link belongs to the address it was made for.
                problem.code in BOUND_TO_ADDRESS && cellular.bytes.get() == 0L -> mobileRefused = true
                problem.final -> cellular.refused(receiving(cellular), problem.retryAfterMs)
            }
            failures++
            delay(tuning.directBackoffMs shl failures.coerceAtMost(6))
        }
        if (shown) listener.onClosed(lane)
    }

    /** [tired]: it worked before and went slow or silent. */
    private class Problem(val reason: String, val final: Boolean, val tired: Boolean = false, val code: Int = 0, val retryAfterMs: Long = 0L)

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
                Problem(Failures.describe(e), final = true, code = e.code, retryAfterMs = e.retryAfterMs)
            } catch (e: IOException) {
                Problem(Failures.describe(e), final = false)
            }
        }
        transfer.piece.abort = { job.cancel() }
        job.join()
        transfer.piece.abort = null
        @OptIn(ExperimentalCoroutinesApi::class)
        return when {
            job.isCancelled -> Problem("stalled", final = false, tired = true)
            transfer.tooSlow -> Problem("too slow", final = true, tired = true)
            transfer.fading -> Problem("slowed down", final = false, tired = true)
            else -> job.getCompleted()
        }
    }

    private fun countDirectFailure(problem: Problem) {
        val patience = if (problem.final) tuning.refusedPatienceMs else tuning.brokenPatienceMs
        if (directFailures.incrementAndGet() >= MIN_FAILURES && nowMs() - lastByteAt >= patience) fatal = problem.reason
    }

    /** Speed of one proxy, across the pieces it fetches one after the other. */
    private class Gauge {
        /** Its best speed so far. */
        var peak = 0.0
            private set
        private var since = -1L
        private var bytes = 0L

        /** Returns the speed each time [windowMs] have passed. */
        fun add(count: Int, now: Long, windowMs: Long): Double? {
            if (since < 0L) since = now
            bytes += count
            val elapsed = now - since
            if (elapsed < windowMs) return null
            val mbps = bytes * 8.0 / 1000.0 / elapsed
            peak = maxOf(peak, mbps)
            since = now
            bytes = 0L
            return mbps
        }

        /** The connection ended; the next one starts a new window. */
        fun pause() {
            since = -1L
            bytes = 0L
        }

        fun reset() {
            pause()
            peak = 0.0
        }
    }

    private inner class Transfer(
        private val lane: Int,
        first: Piece,
        private val proxy: ProxyCandidate?,
        private val gauge: Gauge,
        /** Connections before this one that never said anything. */
        private val silences: Int,
        /** Set when this runs over mobile data; [proxy] then only stands for it. */
        private val mobile: MobileRoute? = null
    ) : PartSink {
        val usesOwnAddress get() = proxy == null || mobile != null

        /** What this transfer works on; it goes on with the next part when that is still free. */
        @Volatile
        override var piece: Piece = first
            private set
        override val from: Long = first.from
        override val endExclusive: Long = board.reach(first)

        @Volatile
        var bytes = 0L
            private set
        var tooSlow = false
            private set

        /** Far slower than it was a moment ago: a new connection may bring the speed back. */
        var fading = false
            private set

        @Volatile
        var movedAt = nowMs()
            private set

        /** A clearly faster proxy waits for this lane. */
        var swap = false
            private set
        /** A proxy that became ready while this lane was helping out directly. */
        var claimed: ProxyCandidate? = null
            private set

        override fun room(): Long {
            if (shouldStop() || tooSlow && !board.nearlyDone(piece)) return 0L
            // Work that cannot be left half-way is finished first; the lane changes after it.
            if (board.divisible && (fading || swap || claimed != null || closing(lane))) return 0L
            if (board.divisible && lane in 1 until laneCount && proxy == null && decided && bytes >= PartBoard.MIN_SPLIT && supply.available) {
                claimed = supply.take()
                if (claimed != null) return 0L
            }
            if (proxy != null && mobile == null && !supply.wanted && board.divisible) {
                swap = true
                return 0L
            }
            val left = board.room(piece)
            if (left > 0L) return left
            val next = board.follow(piece, endExclusive, nowMs()) ?: return 0L
            next.abort = piece.abort
            piece.abort = null
            piece = next
            return board.room(next)
        }

        override fun stored(count: Int) {
            val now = nowMs()
            val counted = board.stored(piece, count, now)
            bytes += counted
            directFailures.set(0)
            lastByteAt = now
            if (counted > 0) listener.onBytes(lane, counted)
            movedAt = now
            if (mobile != null) {
                cellular.bytes.addAndGet(counted.toLong())
                mobile.spend(count)
                return
            }
            if (proxy == null) {
                direct.bytes.addAndGet(counted.toLong())
                return
            }
            val mbps = gauge.add(count, now, tuning.speedWindowMs) ?: return
            if (limited()) return
            if (mbps < maxOf(gateMbps, supply.minSpeedMbps) * tuning.minGateShare) tooSlow = true
            else if (mbps < gauge.peak * tuning.fadingShare) fading = true
            supply.measured(proxy, mbps)
            if (!tooSlow && !fading && supply.shouldSwap(proxy)) swap = true
        }

        /** How long this connection may be silent. */
        fun patienceMs(now: Long): Long = when {
            // Only when others receive something: without a network, waiting is all one can do.
            now - lastByteAt > 1_000L || limited() -> Long.MAX_VALUE
            proxy != null && mobile == null -> if (bytes > 0L) tuning.proxySilenceMs else tuning.proxyAnswerMs
            else -> tuning.directSilenceMs shl silences.coerceAtMost(2)
        }
    }

    private companion object {
        const val MIN_FAILURES = 5
        /** One mobile-data lane starts with Boost; tuning opens more when each adds speed. */
        const val MOBILE_LANES = 1
        val BOUND_TO_ADDRESS = setOf(401, 403, 404, 410)
    }
}

/** Defaults chosen with the simulator in `src/test/.../sim`. */
data class LaneTuning(
    /** Time a connection gets to reach full speed before it is measured. */
    val warmUpMs: Long = 1_000L,

    /** How often the direct lanes are compared with the first measurement. */
    val watchMs: Long = 4_000L,

    /** How many extra direct lanes a later attempt opens, and how long each step is measured. */
    val nextStep: Int = 4,
    val paceMs: Long = 1_500L,
    /** New lanes stay when each adds this share of what a lane brought before. */
    val worthOpening: Double = 0.4,
    /** With less than this left to go, everything stays as it is. */
    val worthTuningMs: Long = 4_000L,
    /** Pause after an attempt that did not help; doubles each time. */
    val holdMs: Long = 15_000L,
    val longestHoldMs: Long = 60_000L,

    /** After a refusal: pause before the server is asked for one more connection again. */
    val moreAfterMs: Long = 10_000L,
    val longestRetryAfterMs: Long = 120_000L,

    /** Silence after which a connection is given up. */
    val proxySilenceMs: Long = 3_000L,
    val proxyAnswerMs: Long = 5_000L,
    val directSilenceMs: Long = 6_000L,
    /** Failures in a row without real progress before a proxy is dropped. */
    val maxStrikes: Int = 2,
    /** A connection that delivered this much before breaking does not count as a failure. */
    val worthKeepingBytes: Long = 512L * 1024L,
    val speedWindowMs: Long = 2_500L,
    /** A proxy is dropped when it runs below this share of the speed asked for. */
    val minGateShare: Double = 0.5,
    /** Below this share of its own best speed a proxy gets a new connection, or a rest. */
    val fadingShare: Double = 0.35,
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
