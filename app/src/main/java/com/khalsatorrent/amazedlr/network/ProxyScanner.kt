package com.khalsatorrent.amazedlr.network

import com.khalsatorrent.amazedlr.core.AppLog
import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.core.ProxyCandidate
import com.khalsatorrent.amazedlr.core.ProxyGate
import com.khalsatorrent.amazedlr.core.ProxyScanState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import kotlin.math.min

/** Scheduling knobs. The defaults were chosen with the simulator in `src/test/.../sim`. */
data class ScanTuning(
    /** Addresses knocked at at once. Most free proxies never answer, so this sets the pace. */
    val knockers: Int = 100,
    /** One-byte checks in flight, for those that answered. Most take seconds, waiting for the proxy. */
    val checkers: Int = 32,
    /** Speed tests in flight. Kept low so tests do not compete for the phone's own bandwidth. */
    val speedTesters: Int = 8,
    /** One search never takes longer than this. */
    val timeBudgetMs: Long = 45_000L
) {
    companion object {
        /** The first search of a download runs at full speed; replacements are looked for quietly. */
        fun background(round: Int): ScanTuning =
            if (round == 0) ScanTuning() else ScanTuning(knockers = 60, checkers = 16, speedTesters = 3)
    }
}

class PoolTest(val url: String, val size: Long)

/** What a search looks for. */
data class ScanRequest(
    val target: ProbeTarget,
    /** Host of the file; servers that turn a proxy away are remembered separately. */
    val server: String,
    val count: Int,
    /** The user's limit: slower proxies are of no use. */
    val gateMbps: Double,
    /** What this search needs, at least the gate. Proxies in between are remembered but not returned. */
    val neededMbps: Double = gateMbps,
    val maxCandidates: Int,
    /** Proxies this download has used already. */
    val skip: Set<String> = emptySet()
)

/** [found] is every proxy that passed, fastest first. */
data class ScanOutcome(
    val found: List<ProxyCandidate>,
    /** Working proxies were turned away again and again: the link only works from this phone's address. */
    val addressBound: Boolean = false
)

/**
 * Finds free proxies that can really serve the target file at the required speed.
 *
 * It is a continuous pipeline:
 *
 * 1. **Knock** - many addresses at once are asked whether anything is there.
 * 2. **Check** - those that answer fetch a single byte of the file. They get plenty of
 *    time, because busy proxies are slow to start and often fine afterwards.
 * 3. **Measure** - a few at a time show how fast they deliver the file.
 *
 * Proxies the [book] knows go first, lists are used as soon as each one arrives, and
 * everything still in flight is cancelled the moment enough proxies qualify.
 */
class ProxyScanner(
    private val book: ProxyBook,
    private val feeds: ProxyFeeds = ProxyListClient(),
    private val prober: ProxyProber = OkHttpProxyProber(),
    private val tuning: ScanTuning = ScanTuning(),
    private val scheduler: CoroutineContext = Dispatchers.Default.limitedParallelism(1),
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val seed: () -> Long = System::nanoTime
) {
    suspend fun scan(
        request: ScanRequest,
        shouldStop: () -> Boolean = { false },
        onFound: (ProxyCandidate) -> Unit = {},
        onState: (ProxyScanState) -> Unit = {}
    ): ScanOutcome {
        if (request.count <= 0) return ScanOutcome(emptyList())
        return withContext(scheduler) { Run(request, shouldStop, onFound, onState).execute() }
    }

    private class Usable(val candidate: ProxyCandidate, val known: Boolean)

    /** State of one scan. Only touched from the single-threaded [scheduler]. */
    private inner class Run(
        private val request: ScanRequest,
        private val shouldStop: () -> Boolean,
        private val onFound: (ProxyCandidate) -> Unit,
        private val onState: (ProxyScanState) -> Unit
    ) {
        private val target = request.target
        private val targetCount = request.count
        private val maxCandidates = request.maxCandidates.coerceAtLeast(1)
        private val gate = ProxyGate.sanitize(request.gateMbps)
        private val needed = maxOf(gate, request.neededMbps)
        private val startedAt = nowMs()
        private val queue = CandidateQueue(seed(), book.experience()) { proxy ->
            proxy.url in request.skip || book.isBusy(proxy.url) || book.rests(proxy.url, request.server) ||
                (proxy.protocol == "https" && !target.isHttps)
        }
        private val remembered = ArrayDeque<ProxyCandidate>()
        private val found = ArrayList<ProxyCandidate>()
        private val enough = CompletableDeferred<Unit>()

        /** Bumped whenever new candidates arrive or the lists are finished. */
        private val feedVersion = MutableStateFlow(0)
        private var feedsDone = false
        private var feedError: Exception? = null
        private var known = 0
        private var started = 0
        private var tested = 0
        private var usable = 0
        private var refused = 0
        private var addressBound = false
        private var dirty = false

        /** Why proxies were turned down, for the log. */
        private val reasons = HashMap<String, Int>()

        suspend fun execute(): ScanOutcome = coroutineScope {
            val answered = Channel<Usable>(ANSWERED_BUFFER)
            for (proxy in book.candidates(request.server)) {
                queue.exclude(proxy)
                if (proxy.url !in request.skip && proxy.speedMbps >= needed) remembered.add(proxy)
            }
            known = remembered.size
            AppLog.log {
                "scan start need=$targetCount gate=$gate needed=${Format.round1(needed)} known=$known skip=${request.skip.size} limit=$maxCandidates"
            }
            publish(active = true)

            val work = launch { pipeline(answered) }
            val watcher = launch {
                while (true) {
                    if (shouldStop()) enough.complete(Unit)
                    delay(TICK_MS)
                    if (dirty) publish(active = true)
                }
            }
            withTimeoutOrNull(tuning.timeBudgetMs) { enough.await() }
            watcher.cancelAndJoin()
            work.cancelAndJoin()
            book.learn(queue)
            publish(active = false)
            AppLog.log {
                val why = reasons.entries.sortedByDescending { it.value }.take(12).joinToString { "${it.key}=${it.value}" }
                "scan end found=${found.size}/$targetCount tested=$tested usable=$usable addressBound=$addressBound ms=${nowMs() - startedAt} | $why | ${queue.summary()}"
            }
            ScanOutcome(found.sortedByDescending { it.speedMbps }, addressBound)
        }

        private suspend fun pipeline(answered: Channel<Usable>) = coroutineScope {
            launch { loadFeeds() }
            // Short on purpose: while enough wait for their speed test, checks and knocks pause. Otherwise
            // hundreds of them take the bandwidth away from the tests, and good proxies look slow.
            val checked = Channel<Usable>(CHECKED_BUFFER)
            val knocks = List(tuning.knockers) { launch { knockLoop(answered) } }
            val checks = List(tuning.checkers) { launch { checkLoop(answered, checked) } }
            repeat(tuning.speedTesters) { launch { measureLoop(checked) } }
            knocks.joinAll()
            answered.close()
            checks.joinAll()
            checked.close()
        }.also { enough.complete(Unit) }

        private suspend fun loadFeeds() {
            try {
                feeds.lists().collect { list ->
                    queue.offer(list)
                    AppLog.log { "scan list ${list.firstOrNull()?.let { "${it.source}/${it.protocol}" }} size=${list.size} ms=${nowMs() - startedAt}" }
                    feedVersion.value++
                    dirty = true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                feedError = e
            } finally {
                feedsDone = true
                feedVersion.value++
            }
        }

        private suspend fun knockLoop(answered: Channel<Usable>) {
            while (true) {
                val before = remembered.removeFirstOrNull()
                val candidate = before ?: takeNext() ?: return
                if (prober.knock(candidate)) {
                    book.answered()
                    answered.send(Usable(candidate, known = before != null)) // waits while enough others are in line
                } else {
                    book.dead(candidate.url)
                    reject(candidate, "no answer", quality = 0)
                }
            }
        }

        private suspend fun takeNext(): ProxyCandidate? {
            while (true) {
                if (started >= maxCandidates) return null
                val version = feedVersion.value
                queue.next()?.let { started++; return it }
                if (feedsDone) return null
                feedVersion.first { it != version }
            }
        }

        private suspend fun checkLoop(answered: Channel<Usable>, checked: Channel<Usable>) {
            for (item in answered) {
                val candidate = item.candidate
                when (val check = prober.check(candidate, target)) {
                    is ProxyCheck.Usable -> {
                        usable++
                        book.answered()
                        // Its speed is known from real work not long ago: no need to measure again.
                        val fresh = item.known && System.currentTimeMillis() - candidate.lastTestedAt < SPEED_IS_FRESH_MS
                        if (fresh) accept(book.alive(candidate.url) ?: candidate) else checked.send(item)
                    }
                    is ProxyCheck.Rejected -> {
                        if (check.reason.startsWith("HTTP ")) {
                            book.refused(candidate.url, request.server)
                            noteRefusal(check.reason)
                        } else if (check.reason == Failures.WRONG_CERTIFICATE) {
                            book.hostile(candidate.url)
                        } else {
                            book.dead(candidate.url)
                        }
                        reject(candidate, check.reason, quality = 0)
                    }
                }
            }
        }

        /**
         * Inside TLS an answer really comes from the file server. When it turns away one
         * working proxy after the other, the link belongs to this phone's address.
         */
        private fun noteRefusal(reason: String) {
            if (!target.isHttps || reason.removePrefix("HTTP ").toIntOrNull() !in ADDRESS_BOUND_CODES) return
            refused++
            if (refused >= ADDRESS_BOUND_AFTER && usable == 0) {
                addressBound = true
                enough.complete(Unit)
            }
        }

        private suspend fun measureLoop(checked: Channel<Usable>) {
            for (item in checked) {
                val candidate = item.candidate
                val measure = prober.measure(candidate, target, gate)
                if (measure is ProxyMeasure.Rejected) {
                    book.slow(candidate.url)
                    reject(candidate, "speed test: ${measure.reason}", quality = 1)
                    continue
                }
                measure as ProxyMeasure.Measured
                val speed = ProxyGate.deliveredMbps(measure.rateMbps, measure.firstByteMs, target.partBytes)
                val proxy = candidate.copy(
                    speedMbps = speed, latencyMs = measure.firstByteMs, lastTestedAt = System.currentTimeMillis(), failures = 0
                )
                when {
                    speed < gate -> {
                        book.slow(candidate.url)
                        reject(candidate, "too slow", quality = 1)
                    }
                    speed < needed -> {
                        book.worked(proxy, speed)
                        reject(candidate, "not fast enough here", quality = 1)
                    }
                    else -> accept(book.worked(proxy, speed).let { proxy.copy(workedSince = it.workedSince, workedUntil = it.workedUntil) })
                }
            }
        }

        private fun accept(proxy: ProxyCandidate) {
            AppLog.log { "scan pass ${proxy.url} ${proxy.source} mbps=${Format.round1(proxy.speedMbps)} firstByteMs=${proxy.latencyMs} ms=${nowMs() - startedAt}" }
            found.add(proxy)
            tested++
            dirty = true
            queue.report(proxy, quality = 2)
            onFound(proxy)
            if (found.size >= targetCount) enough.complete(Unit)
        }

        private fun reject(candidate: ProxyCandidate, reason: String, quality: Int) {
            tested++
            dirty = true
            reasons.merge(reason, 1, Int::plus)
            queue.report(candidate, quality)
        }

        private fun publish(active: Boolean) {
            dirty = false
            val planned = known + min(maxCandidates, started + queue.size)
            val gateLabel = Format.formatMbps(gate)
            val phase: String
            val message: String?
            if (active) {
                message = null
                phase = when {
                    started > 0 -> "Speed-testing proxies"
                    known > 0 -> "Re-testing warm pool"
                    else -> "Fetching proxy feeds"
                }
            } else {
                phase = when {
                    found.isNotEmpty() -> "Ready"
                    feedError != null -> "Feed unavailable"
                    else -> "No fast proxies"
                }
                message = when {
                    addressBound -> "This link only works from your own address, so proxies cannot be used"
                    shouldStop() -> "Proxy scan stopped"
                    found.size >= targetCount -> "Found ${found.size} proxies ≥ $gateLabel"
                    found.isNotEmpty() -> "Found ${found.size} of $targetCount proxies ≥ $gateLabel"
                    feedError != null -> "Could not reach the proxy feeds: ${feedError?.message ?: "network error"}"
                    else -> "No proxies met $gateLabel"
                }
            }
            onState(
                ProxyScanState(
                    active = active,
                    phase = phase,
                    tested = tested,
                    totalCandidates = maxOf(tested, planned),
                    found = found.sortedByDescending { it.speedMbps },
                    target = targetCount,
                    elapsedMs = nowMs() - startedAt,
                    message = message,
                    finishedAt = if (active) null else System.currentTimeMillis()
                )
            )
        }
    }

    companion object {
        /** Bytes of the speed test: enough for a distant proxy to get up to speed. */
        const val TEST_BYTES = 524_288L
        private const val TICK_MS = 200L
        private const val ANSWERED_BUFFER = 64
        private const val CHECKED_BUFFER = 8
        private const val SPEED_IS_FRESH_MS = 10 * 60_000L
        private const val ADDRESS_BOUND_AFTER = 8
        private val ADDRESS_BOUND_CODES = setOf(401, 403, 404, 410)

        /** Files for speed tests without a download. The next one is used when a server does not answer. */
        private val POOL_TESTS = listOf(
            PoolTest("https://proof.ovh.net/files/100Mb.dat", 104_857_600L),
            PoolTest("https://cdn.kernel.org/pub/linux/kernel/v6.x/linux-6.12.tar.xz", 147_906_904L)
        )

        suspend fun poolTest(tests: List<PoolTest> = POOL_TESTS): PoolTest {
            val client = NetworkClients.directProbeClient().newBuilder().callTimeout(4, TimeUnit.SECONDS).build()
            return tests.firstOrNull { test ->
                val request = Request.Builder().url(test.url).header("User-Agent", NetworkClients.USER_AGENT).header("Range", "bytes=0-0").build()
                client.newCall(request).executeCancellable(Dispatchers.IO) { it.code == 206 }.getOrDefault(false)
            } ?: tests.first()
        }

        fun target(url: String, fileSize: Long, partBytes: Long) = ProbeTarget(
            url = url,
            fileSize = fileSize,
            testBytes = if (fileSize > 0L) min(TEST_BYTES, fileSize) else TEST_BYTES,
            partBytes = partBytes
        )
    }
}
