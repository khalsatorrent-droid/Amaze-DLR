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
 * Runs for as long as the download does. It searches until every proxy lane is filled and
 * a few spares are ready, and again as soon as proxies fail. When all lanes are filled but
 * some are slow, it keeps looking for faster ones and lets them take the slowest places.
 */
class ProxyFinder(
    private val lanes: Int,
    private val book: ProxyBook,
    private val search: suspend (Request) -> ScanOutcome,
    private val onRetired: (ProxyCandidate, String, Long) -> Unit = { _, _, _ -> },
    private val tuning: FinderTuning = FinderTuning(),
    /** False when this download must not use proxies at all. */
    val enabled: Boolean = true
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
    private val version = MutableStateFlow(0)

    override val changes: StateFlow<Int> get() = version

    override val available: Boolean get() = synchronized(lock) { ready.any(::fastEnough) }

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
    val readyCount: Int get() = synchronized(lock) { ready.count(::fastEnough) }

    suspend fun run() {
        if (!enabled) return
        var round = 0
        var emptyRounds = 0
        try {
            while (!addressBound) {
                val seen = version.value
                val missing = synchronized(lock) { lanes - working.size - ready.count(::fastEnough) }
                // Top up before the last spare is gone, but do not search for a single spare.
                val short = missing + tuning.spares > tuning.spares / 2
                val slowest = slowest()
                if (!short && slowest == null) {
                    // Speeds change all the time, so look again even if nothing happened.
                    withTimeoutOrNull(tuning.reviewMs) { version.first { it != seen } }
                    delay(tuning.pauseMs)
                    continue
                }
                var found = 0
                val outcome = search(
                    Request(
                        count = if (short) missing + tuning.spares else tuning.improveCount,
                        round = round,
                        minSpeedMbps = if (short || slowest == null) minSpeedMbps else maxOf(minSpeedMbps, slowest.speedMbps * BETTER),
                        skip = synchronized(lock) { used.toHashSet() }
                    ) { proxy ->
                        if (add(proxy)) found++
                    }
                )
                addressBound = outcome.addressBound
                round++
                changed()
                emptyRounds = if (found == 0) emptyRounds + 1 else 0
                val pause = if (short) tuning.emptyPauseMs else tuning.improvePauseMs
                delay(if (emptyRounds == 0) tuning.pauseMs else pause shl (emptyRounds - 1).coerceAtMost(3))
            }
        } finally {
            close()
        }
    }

    private fun add(proxy: ProxyCandidate): Boolean {
        if (!book.reserve(proxy.url)) return false // another download has it
        synchronized(lock) {
            used.add(proxy.url)
            ready.add(proxy)
        }
        changed()
        return true
    }

    /** The fastest proxy ready, preferring a network that no other lane uses. */
    override fun take(): ProxyCandidate? = synchronized(lock) {
        val networks = working.values.mapTo(HashSet()) { networkOf(it) }
        val best = ready.filter(::fastEnough).maxWithOrNull(compareBy({ networkOf(it) !in networks }, { it.speedMbps })) ?: return null
        ready.remove(best)
        working[best.url] = best
        best
    }.also { changed() }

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

    override fun retire(proxy: ProxyCandidate, reason: String, bytes: Long) {
        synchronized(lock) { working.remove(proxy.url) }
        book.broke(proxy.url)
        book.release(proxy.url)
        onRetired(proxy, reason, bytes)
        changed()
    }

    /** Gives all proxies back for other downloads. */
    private fun close() = synchronized(lock) {
        for (proxy in ready + working.values) book.release(proxy.url)
        ready.clear()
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
    /** Proxies kept ready beyond the number of lanes. */
    val spares: Int = 3,
    val pauseMs: Long = 1_000L,
    val emptyPauseMs: Long = 15_000L,
    /** Lanes slower than this are worth replacing. */
    val wantedMbps: Double = 4.0,
    val improveCount: Int = 2,
    val improvePauseMs: Long = 20_000L,
    val reviewMs: Long = 10_000L
)
