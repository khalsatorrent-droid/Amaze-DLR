package com.khalsatorrent.amazedlr.download

import com.khalsatorrent.amazedlr.core.ProxyCandidate
import com.khalsatorrent.amazedlr.network.ProxyBook
import com.khalsatorrent.amazedlr.network.ScanOutcome
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Keeps a download supplied with working proxies.
 *
 * Runs for as long as the download does. It first fills every proxy lane, then quietly
 * collects a reserve until three times as many good proxies are known as there are lanes,
 * and again as soon as proxies fail. When all that is there but some lanes are slow, it
 * keeps looking for faster ones and lets them take the slowest places.
 *
 * Free proxies often tire after some seconds and recover. Those rest for a while and come
 * back, while one of the reserve takes over.
 */
class ProxyFinder(
    private val lanes: Int,
    private val book: ProxyBook,
    private val search: suspend (Request) -> ScanOutcome,
    private val onRetired: (ProxyCandidate, String, Long) -> Unit = { _, _, _ -> },
    private val tuning: FinderTuning = FinderTuning(),
    /** False when this download must not use proxies at all. */
    val enabled: Boolean = true,
    /** What the user wants, which may change at any time. */
    private val allowed: () -> Boolean = { true },
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L }
) : ProxySupply {
    class Request(
        val count: Int,
        val round: Int,
        /** At least the user's gate; higher when direct lanes are fast or slow proxies are to be replaced. */
        val minSpeedMbps: Double,
        val skip: Set<String>,
        val onFound: (ProxyCandidate) -> Unit
    )

    private val lock = Any()
    private val ready = ArrayList<ProxyCandidate>()

    /** Proxies at work, with the speed they deliver right now. */
    private val working = HashMap<String, ProxyCandidate>()
    private val used = HashSet<String>()

    /** Tired proxies, and how often each has tired. */
    private class Resting(val proxy: ProxyCandidate, val until: Long)
    private val resting = ArrayList<Resting>()
    private val tiredTimes = HashMap<String, Int>()
    private val version = MutableStateFlow(0)

    override val changes: StateFlow<Int> get() = version

    override val available: Boolean get() = synchronized(lock) {
        wake()
        wanted && ready.any(::fastEnough)
    }

    /** Puts rested proxies back in line. */
    private fun wake() {
        if (resting.isEmpty()) return
        val now = nowMs()
        resting.removeAll { (it.until <= now).also { over -> if (over) ready.add(it.proxy) } }
    }

    override val wanted: Boolean get() = enabled && allowed()

    @Volatile
    override var minSpeedMbps: Double = 0.0
        set(value) {
            field = value
            changed()
        }

    /** The link only works from this phone's address: there is nothing to look for. */
    @Volatile
    var addressBound: Boolean = false
        private set

    /** Proxies currently carrying a lane. */
    val activeCount: Int get() = synchronized(lock) { working.size }

    /** Proxies tested and waiting for their turn. */
    val readyCount: Int get() = synchronized(lock) {
        wake()
        ready.count(::fastEnough)
    }

    /** Tired proxies that will be used again. */
    val restingCount: Int get() = synchronized(lock) { resting.size }

    suspend fun run() {
        if (!enabled) return
        var round = 0
        var emptyRounds = 0
        try {
            while (!addressBound) {
                if (!wanted) {
                    delay(tuning.pauseMs)
                    continue
                }
                val seen = version.value
                val waiting = readyCount
                val missing = synchronized(lock) { lanes - working.size - waiting }
                val reserve = lanes * (tuning.poolFactor - 1)
                // What is missing for full lanes and the reserve; tired proxies count, they come back.
                val short = missing + reserve - restingCount
                val collect = missing > 0 || short > reserve / 4
                val slowest = slowest()
                if (!collect && slowest == null) {
                    // Speeds change all the time, so look again even if nothing happened.
                    withTimeoutOrNull(tuning.reviewMs) { version.first { it != seen } }
                    delay(tuning.pauseMs)
                    continue
                }
                var found = 0
                val outcome = search(
                    Request(
                        // Lanes first: a search for the whole reserve would not end before they are needed.
                        count = if (missing > 0) missing + tuning.spares else if (collect) short else tuning.improveCount,
                        round = round,
                        minSpeedMbps = if (collect || slowest == null) minSpeedMbps else maxOf(minSpeedMbps, slowest.speedMbps * BETTER),
                        skip = synchronized(lock) { used.toHashSet() }
                    ) { proxy ->
                        if (add(proxy)) found++
                    }
                )
                addressBound = outcome.addressBound
                round++
                changed()
                emptyRounds = if (found == 0) emptyRounds + 1 else 0
                val pause = if (missing > 0) tuning.emptyPauseMs else tuning.improvePauseMs
                delay(if (emptyRounds == 0) tuning.pauseMs else pause shl (emptyRounds - 1).coerceAtMost(3))
            }
        } finally {
            close()
        }
    }

    private fun add(proxy: ProxyCandidate): Boolean {
        // Only a proxy at work belongs to one download; the reserve may serve several.
        if (book.isBusy(proxy.url)) return false
        synchronized(lock) {
            used.add(proxy.url)
            ready.add(proxy)
        }
        changed()
        return true
    }

    /** The fastest proxy ready, preferring a network that no other lane uses. */
    override fun take(): ProxyCandidate? = synchronized(lock) {
        if (!wanted) return null
        wake()
        val networks = working.values.mapTo(HashSet()) { networkOf(it) }
        val best = ready.filter(::fastEnough).sortedWith(compareBy({ networkOf(it) in networks }, { -it.speedMbps }))
        // Another download may have taken one meanwhile.
        best.firstOrNull { ready.remove(it); book.reserve(it.url) }?.also { working[it.url] = it }
    }.also { if (it != null) changed() }

    override fun measured(proxy: ProxyCandidate, mbps: Double) {
        synchronized(lock) {
            val before = working[proxy.url] ?: return
            working[proxy.url] = before.copy(speedMbps = before.speedMbps * 0.5 + mbps * 0.5)
        }
        book.worked(proxy, mbps)
    }

    /** True for the slowest lane when a clearly faster proxy is waiting. */
    override fun shouldSwap(proxy: ProxyCandidate): Boolean = synchronized(lock) {
        val slowest = slowest() ?: return false
        slowest.url == proxy.url && ready.any { fastEnough(it) && it.speedMbps > slowest.speedMbps * BETTER }
    }

    private fun slowest(): ProxyCandidate? = synchronized(lock) {
        working.values.minByOrNull { it.speedMbps }?.takeIf { it.speedMbps < tuning.wantedMbps }
    }

    override fun release(proxy: ProxyCandidate) {
        synchronized(lock) { working.remove(proxy.url) }
        book.release(proxy.url)
        changed()
    }

    override fun rest(proxy: ProxyCandidate, reason: String, bytes: Long): Boolean {
        val times = synchronized(lock) { tiredTimes.merge(proxy.url, 1, Int::plus)!! }
        // It has to have been of use, and not to tire again and again.
        if (bytes < tuning.usefulBytes || times > tuning.maxRests) {
            retire(proxy, reason, bytes)
            return false
        }
        synchronized(lock) {
            val last = working.remove(proxy.url) ?: proxy
            // Its speed when it was found counts, not the one at the end.
            resting.add(Resting(last.copy(speedMbps = maxOf(last.speedMbps, proxy.speedMbps * 0.8)), nowMs() + tuning.restMs * times))
        }
        book.release(proxy.url)
        changed()
        return true
    }

    override fun retire(proxy: ProxyCandidate, reason: String, bytes: Long) {
        synchronized(lock) { working.remove(proxy.url) }
        book.broke(proxy.url)
        book.release(proxy.url)
        onRetired(proxy, reason, bytes)
        changed()
    }

    /** Gives all proxies back for other downloads. */
    private fun close() = synchronized(lock) {
        for (proxy in working.values) book.release(proxy.url)
        ready.clear()
        resting.clear()
        working.clear()
    }

    private fun changed() {
        synchronized(lock) { version.value++ }
    }

    private fun fastEnough(proxy: ProxyCandidate) = proxy.speedMbps >= minSpeedMbps

    private fun networkOf(proxy: ProxyCandidate): String =
        proxy.host.split('.').let { if (it.size == 4) "${it[0]}.${it[1]}" else proxy.host }

    private companion object {
        /** A proxy has to be this much faster to take another one's place. */
        const val BETTER = 1.3
    }
}

data class FinderTuning(
    /** Good proxies kept for each proxy lane, the one at work included. */
    val poolFactor: Int = 3,
    /** Found together with those that lanes are waiting for. */
    val spares: Int = 7,
    /** A tired proxy that brought this much may come back after a rest, a few times. */
    val usefulBytes: Long = 1_048_576L,
    val restMs: Long = 15_000L,
    val maxRests: Int = 4,
    val pauseMs: Long = 1_000L,
    val emptyPauseMs: Long = 15_000L,
    /** Lanes slower than this are worth replacing. */
    val wantedMbps: Double = 4.0,
    val improveCount: Int = 2,
    val improvePauseMs: Long = 20_000L,
    val reviewMs: Long = 10_000L
)
