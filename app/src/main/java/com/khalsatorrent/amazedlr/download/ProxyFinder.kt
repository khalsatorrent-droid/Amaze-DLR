package com.khalsatorrent.amazedlr.download

import com.khalsatorrent.amazedlr.core.ProxyCandidate
import com.khalsatorrent.amazedlr.network.ScanOutcome
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Keeps a download supplied with working proxies.
 *
 * Runs for as long as the download does: it searches until every proxy lane is filled
 * and a few spares are ready, sleeps, and searches again as soon as proxies fail. Each
 * proxy is handed out the moment it passes. Addresses already tried are skipped, so
 * every search covers new ground.
 */
class ProxyFinder(
    private val lanes: Int,
    private val search: suspend (Request) -> ScanOutcome,
    private val onRetired: (ProxyCandidate, String, Long) -> Unit = { _, _, _ -> },
    private val tuning: FinderTuning = FinderTuning()
) : ProxySupply {
    class Request(
        val count: Int,
        val round: Int,
        /** At least the user's gate; higher when direct lanes are fast. */
        val minSpeedMbps: Double,
        val skip: Set<String>,
        val onFound: (ProxyCandidate) -> Unit
    )

    private val lock = Any()
    private val ready = ArrayList<ProxyCandidate>()
    private val inUse = HashMap<String, ProxyCandidate>()
    private val skip = HashSet<String>()
    private val version = MutableStateFlow(0)

    override val changes: StateFlow<Int> get() = version

    override val available: Boolean get() = synchronized(lock) { ready.any(::fastEnough) }

    @Volatile
    override var minSpeedMbps: Double = 0.0
        set(value) {
            field = value
            changed()
        }

    /** Proxies currently carrying a lane. */
    val activeCount: Int get() = synchronized(lock) { inUse.size }

    val readyCount: Int get() = synchronized(lock) { ready.count(::fastEnough) }

    suspend fun run() {
        var round = 0
        var emptyRounds = 0
        while (true) {
            val seen = version.value
            val missing = synchronized(lock) { lanes - inUse.size - ready.count(::fastEnough) }
            // Top up before the last spare is gone, but do not search for a single spare.
            if (missing + tuning.spares <= tuning.spares / 2) {
                version.first { it != seen }
                continue
            }
            var found = 0
            val outcome = search(
                Request(missing + tuning.spares, round, minSpeedMbps, synchronized(lock) { skip.toHashSet() }) { proxy ->
                    found++
                    add(proxy)
                }
            )
            synchronized(lock) { skip.addAll(outcome.tested) }
            round++
            changed()
            emptyRounds = if (found == 0) emptyRounds + 1 else 0
            delay(if (emptyRounds == 0) tuning.pauseMs else (tuning.emptyPauseMs shl (emptyRounds - 1).coerceAtMost(3)))
        }
    }

    private fun add(proxy: ProxyCandidate) {
        synchronized(lock) {
            if (!skip.add(proxy.url)) return
            ready.add(proxy)
        }
        changed()
    }

    /** The fastest proxy ready, preferring a network that no other lane uses. */
    override fun take(): ProxyCandidate? = synchronized(lock) {
        val busy = inUse.values.mapTo(HashSet()) { networkOf(it) }
        val best = ready.filter(::fastEnough).maxWithOrNull(compareBy({ networkOf(it) !in busy }, { it.speedMbps })) ?: return null
        ready.remove(best)
        inUse[best.url] = best
        best
    }.also { changed() }

    override fun retire(proxy: ProxyCandidate, reason: String, bytes: Long) {
        synchronized(lock) { inUse.remove(proxy.url) }
        onRetired(proxy, reason, bytes)
        changed()
    }

    private fun changed() {
        synchronized(lock) { version.value++ }
    }

    private fun fastEnough(proxy: ProxyCandidate) = proxy.speedMbps >= minSpeedMbps

    private fun networkOf(proxy: ProxyCandidate): String =
        proxy.host.split('.').let { if (it.size == 4) "${it[0]}.${it[1]}" else proxy.host }
}

data class FinderTuning(
    /** Proxies kept ready beyond the number of lanes. */
    val spares: Int = 3,
    val pauseMs: Long = 1_000L,
    val emptyPauseMs: Long = 15_000L
)
