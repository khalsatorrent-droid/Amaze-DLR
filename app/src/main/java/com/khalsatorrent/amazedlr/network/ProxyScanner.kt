package com.khalsatorrent.amazedlr.network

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
import java.util.Locale
import kotlin.coroutines.CoroutineContext
import kotlin.math.min

/** Scheduling knobs. The defaults were chosen with the simulator in `src/test/.../sim`. */
data class ScanTuning(
    /** One-byte checks in flight. Most free proxies are dead, so this sets the pace. */
    val checkers: Int = 96,
    /** Speed tests in flight. Kept low so tests do not compete for the phone's own bandwidth. */
    val speedTesters: Int = 6,
    /** A scan never keeps a download waiting longer than this. */
    val timeBudgetMs: Long = 45_000L
)

/** [selected] fills the lanes; [found] is every proxy that passed; [failedWarm] are pool entries that did not. */
data class ScanOutcome(
    val selected: List<ProxyCandidate>,
    val found: List<ProxyCandidate> = selected,
    val failedWarm: Set<String> = emptySet()
)

/**
 * Finds free proxies that can really serve the target file at the required speed.
 *
 * It is a continuous two-stage pipeline rather than a series of batches:
 *
 * 1. **Check** - many workers ask for a single byte through each proxy. Dead and
 *    misbehaving proxies drop out here, and a slow one only ever holds its own slot.
 * 2. **Measure** - a few workers time a 256 KiB range on the connection that the
 *    check already opened.
 *
 * Proxies that worked before go first, lists are used as soon as each one arrives,
 * and everything still in flight is cancelled the moment enough proxies qualify.
 */
class ProxyScanner(
    private val feeds: ProxyFeeds = ProxyListClient(),
    private val prober: ProxyProber = OkHttpProxyProber(),
    private val tuning: ScanTuning = ScanTuning(),
    private val scheduler: CoroutineContext = Dispatchers.Default.limitedParallelism(1),
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val seed: () -> Long = System::nanoTime
) {
    suspend fun scan(
        testUrl: String,
        fileSize: Long,
        targetCount: Int,
        minSpeedMbps: Double,
        maxCandidates: Int,
        partBytes: Long = TEST_BYTES,
        cached: List<ProxyCandidate> = emptyList(),
        shouldStop: () -> Boolean = { false },
        onState: (ProxyScanState) -> Unit = {}
    ): ScanOutcome {
        if (targetCount <= 0) return ScanOutcome(emptyList())
        val target = ProbeTarget(
            url = testUrl,
            fileSize = fileSize,
            testBytes = if (fileSize > 0L) min(TEST_BYTES, fileSize) else TEST_BYTES,
            partBytes = partBytes
        )
        val run = Run(target, targetCount, ProxyGate.sanitize(minSpeedMbps), maxCandidates.coerceAtLeast(1), shouldStop, onState)
        return withContext(scheduler) { run.execute(cached) }
    }

    private class Usable(val candidate: ProxyCandidate, val warm: Boolean, val latencyMs: Long)

    /** State of one scan. Only touched from the single-threaded [scheduler]. */
    private inner class Run(
        private val target: ProbeTarget,
        private val targetCount: Int,
        private val gate: Double,
        private val maxCandidates: Int,
        private val shouldStop: () -> Boolean,
        private val onState: (ProxyScanState) -> Unit
    ) {
        private val startedAt = nowMs()
        private val queue = CandidateQueue(seed())
        private val warm = ArrayDeque<ProxyCandidate>()
        private val found = ArrayList<ProxyCandidate>()
        private val failedWarm = HashSet<String>()
        private val enough = CompletableDeferred<Unit>()

        /** Bumped whenever new candidates arrive or the lists are finished. */
        private val feedVersion = MutableStateFlow(0)
        private var feedsDone = false
        private var feedError: Exception? = null
        private var started = 0
        private var tested = 0
        private var dirty = false

        suspend fun execute(cached: List<ProxyCandidate>): ScanOutcome = coroutineScope {
            cached.distinctBy { it.url }
                .sortedWith(compareBy<ProxyCandidate> { it.failures }.thenByDescending { it.lastTestedAt })
                .take(MAX_WARM)
                .forEach { warm.add(it); queue.exclude(it) }
            publish(active = true)

            val work = launch { pipeline() }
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
            publish(active = false)
            ScanOutcome(selectDiverse(found, targetCount), found.sortedByDescending { it.speedMbps }, failedWarm)
        }

        private suspend fun pipeline() = coroutineScope {
            launch { loadFeeds() }
            val usable = Channel<Usable>(Channel.UNLIMITED)
            val checks = List(tuning.checkers) { launch { checkLoop(usable) } }
            repeat(tuning.speedTesters) { launch { measureLoop(usable) } }
            checks.joinAll()
            usable.close()
        }.also { enough.complete(Unit) }

        private suspend fun loadFeeds() {
            try {
                feeds.lists().collect { list ->
                    queue.offer(list)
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

        private suspend fun checkLoop(usable: Channel<Usable>) {
            while (true) {
                val isWarm = warm.isNotEmpty()
                val candidate = takeNext() ?: return
                when (val check = prober.check(candidate, target)) {
                    is ProxyCheck.Usable -> usable.trySend(Usable(candidate, isWarm, check.latencyMs))
                    is ProxyCheck.Rejected -> finish(candidate, isWarm, quality = 0)
                }
            }
        }

        private suspend fun takeNext(): ProxyCandidate? {
            while (true) {
                warm.removeFirstOrNull()?.let { return it }
                if (started >= maxCandidates) return null
                val version = feedVersion.value
                queue.next()?.let { started++; return it }
                if (feedsDone) return null
                feedVersion.first { it != version }
            }
        }

        private suspend fun measureLoop(usable: Channel<Usable>) {
            for (item in usable) {
                val measure = prober.measure(item.candidate, target, gate)
                val speed = if (measure is ProxyMeasure.Measured) {
                    ProxyGate.deliveredMbps(measure.rateMbps, measure.firstByteMs, target.partBytes)
                } else {
                    0.0
                }
                if (speed >= gate) {
                    found.add(
                        item.candidate.copy(
                            speedMbps = speed,
                            latencyMs = (measure as ProxyMeasure.Measured).firstByteMs,
                            lastTestedAt = System.currentTimeMillis(),
                            failures = 0
                        )
                    )
                    finish(item.candidate, item.warm, quality = 2)
                    if (found.size >= targetCount) enough.complete(Unit)
                } else {
                    finish(item.candidate, item.warm, quality = 1)
                }
            }
        }

        private fun finish(candidate: ProxyCandidate, isWarm: Boolean, quality: Int) {
            tested++
            dirty = true
            if (isWarm) {
                if (quality < 2) failedWarm.add(candidate.url)
            } else {
                queue.report(candidate, quality)
            }
        }

        private fun publish(active: Boolean) {
            dirty = false
            val planned = min(maxCandidates, started + queue.size)
            val gateLabel = Format.formatMbps(gate)
            val phase: String
            val message: String?
            if (active) {
                message = null
                phase = when {
                    started > 0 -> "Speed-testing proxies"
                    warm.isNotEmpty() || tested > 0 -> "Re-testing warm pool"
                    else -> "Fetching proxy feeds"
                }
            } else {
                phase = when {
                    found.isNotEmpty() -> "Ready"
                    feedError != null -> "Feed unavailable"
                    else -> "No fast proxies"
                }
                message = when {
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
                    totalCandidates = maxOf(tested, planned + failedWarm.size + warm.size),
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
        const val TEST_BYTES = 262_144L
        const val MAX_WARM = 80
        private const val TICK_MS = 200L
        const val POOL_TEST_URL = "https://proof.ovh.net/files/100Mb.dat"
        const val POOL_TEST_SIZE = 104_857_600L

        /**
         * Prefer speed, but avoid filling every lane with proxies from the same /16
         * subnet so a single network hiccup does not take down several lanes at once.
         */
        fun selectDiverse(found: List<ProxyCandidate>, count: Int): List<ProxyCandidate> {
            if (count <= 0) return emptyList()
            val sorted = found.sortedByDescending { it.speedMbps }
            val selected = ArrayList<ProxyCandidate>(count)
            val usedSubnets = HashSet<String>()
            for (candidate in sorted) {
                if (selected.size >= count) break
                if (usedSubnets.add(subnetKey(candidate.host))) selected.add(candidate)
            }
            if (selected.size < count) {
                for (candidate in sorted) {
                    if (selected.size >= count) break
                    if (selected.none { it.url == candidate.url }) selected.add(candidate)
                }
            }
            return selected
        }

        private fun subnetKey(host: String): String {
            val parts = host.split('.')
            return if (parts.size == 4 && parts.all { it.toIntOrNull() != null }) {
                "${parts[0]}.${parts[1]}"
            } else {
                host.lowercase(Locale.US)
            }
        }
    }
}
