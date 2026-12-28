package com.khalsatorrent.amazedlr.network

import com.khalsatorrent.amazedlr.core.ProxyCandidate

/**
 * What the app has learned about proxies, shared by all downloads.
 *
 * Proxies that worked are remembered with the speed they really delivered, and are only
 * forgotten after three failures in a row, each a few minutes apart. Others rest for
 * a while, depending on what was wrong: a dead one longest, a slow one shorter, and one
 * that a file server turned away only for that server. A proxy at work is not handed out
 * a second time.
 *
 * Thread-safe.
 */
class ProxyBook(private val now: () -> Long = System::currentTimeMillis) {
    private val known = LinkedHashMap<String, ProxyCandidate>()
    private val resting = HashMap<String, Long>()
    private val busy = HashSet<String>()

    /** Dead ones, held back until something answers: without a network everything looks dead. */
    private val doubtful = LinkedHashSet<String>()

    private var results: Map<String, CandidateQueue.Rate> = emptyMap()

    /** Which kinds of proxies earlier searches found good. */
    @Synchronized
    fun experience(): Map<String, CandidateQueue.Rate> = results

    @Synchronized
    fun learn(from: CandidateQueue) {
        results = from.results()
    }

    /** Proxies worth trying first for [server]: those that last, then the fastest. */
    @Synchronized
    fun candidates(server: String): List<ProxyCandidate> = known.values
        .filter { it.url !in busy && !rests(it.url, server) && now() - it.lastTestedAt < KEEP_MS }
        .sortedByDescending(::worth)

    @Synchronized
    fun rests(url: String, server: String): Boolean {
        val time = now()
        return (resting[url] ?: 0L) > time || (resting["$server|$url"] ?: 0L) > time
    }

    /** True when [url] was free; it stays taken until [release]. */
    @Synchronized
    fun reserve(url: String): Boolean = busy.add(url)

    @Synchronized
    fun release(url: String) {
        busy.remove(url)
    }

    @Synchronized
    fun isBusy(url: String): Boolean = url in busy

    /** A proxy answered, so the network works and the dead ones are really dead. */
    @Synchronized
    fun answered() {
        if (doubtful.isEmpty()) return
        doubtful.forEach(::failed)
        doubtful.clear()
    }

    /**
     * Free proxies come and go: of those that had worked, one in seven of the silent ones answered
     * again some minutes later, far more than among unknown ones. So they get more chances.
     */
    private fun failed(url: String) {
        val before = known[url]?.takeIf { it.failures < SECOND_CHANCES }
        if (before != null) known[url] = before.copy(failures = before.failures + 1, workedSince = 0) else known.remove(url)
        resting[url] = now() + if (before != null) BUSY_MS else DEAD_MS
    }

    /** It answered just now, without a measurement. Returns what is known about it. */
    @Synchronized
    fun alive(url: String): ProxyCandidate? {
        val before = known[url] ?: return null
        val entry = before.copy(failures = 0, workedSince = before.workedSince.takeIf { it > 0L } ?: now(), workedUntil = now())
        known[url] = entry
        return entry
    }

    /** It delivered [mbps] just now. Returns what is known about it. */
    @Synchronized
    fun worked(proxy: ProxyCandidate, mbps: Double): ProxyCandidate {
        val before = known[proxy.url]
        val speed = if (before == null || before.speedMbps <= 0.0) mbps else before.speedMbps * 0.6 + mbps * 0.4
        val since = before?.workedSince?.takeIf { it > 0L } ?: now()
        val entry = proxy.copy(speedMbps = speed, lastTestedAt = now(), failures = 0, workedSince = since, workedUntil = now())
        known[proxy.url] = entry
        resting.remove(proxy.url)
        if (known.size > MAX_KNOWN) {
            known.values.filter { it.url !in busy }.sortedBy(::worth).take(known.size - MAX_KNOWN)
                .forEach { known.remove(it.url) }
        }
        return entry
    }

    @Synchronized
    fun dead(url: String) {
        doubtful.add(url)
    }

    /** It wanted to look into the encrypted connection. Such a proxy is not asked again. */
    @Synchronized
    fun hostile(url: String) {
        known.remove(url)
        resting[url] = now() + KEEP_MS
    }

    /** It broke during a download, after it had worked: no doubt about that one. */
    @Synchronized
    fun broke(url: String) = failed(url)

    @Synchronized
    fun slow(url: String) {
        known.remove(url)
        resting[url] = now() + SLOW_MS
    }

    /** The proxy works, but [server] does not give it the file. */
    @Synchronized
    fun refused(url: String, server: String) {
        resting["$server|$url"] = now() + REFUSED_MS
    }

    @Synchronized
    fun snapshot(): List<ProxyCandidate> =
        known.values.filter { now() - it.lastTestedAt < KEEP_MS }.sortedByDescending(::worth)

    /** Those that worked when they were last asked. */
    fun working(): List<ProxyCandidate> = snapshot().filter { it.failures == 0 }

    @Synchronized
    fun restore(list: List<ProxyCandidate>) {
        for (proxy in list) if (now() - proxy.lastTestedAt < KEEP_MS) known.putIfAbsent(proxy.url, proxy)
    }

    companion object {
        const val KEEP_MS = 24 * 3_600_000L
        const val MAX_KNOWN = 300
        private const val LASTING_MS = 10 * 60_000.0

        /**
         * Measured with 100 good proxies: one in four of those just found works some minutes later,
         * but three in four of those that have worked for ten minutes. So these count three times
         * their speed, and those that failed last time only half or less.
         */
        fun worth(proxy: ProxyCandidate): Double {
            val lasted = if (proxy.workedSince > 0L) (proxy.workedUntil - proxy.workedSince).coerceAtLeast(0L) else 0L
            return proxy.speedMbps * (1.0 + 2.0 * (lasted / LASTING_MS).coerceAtMost(1.0)) / (1 + proxy.failures)
        }

        private const val SECOND_CHANCES = 2
        private const val BUSY_MS = 5 * 60_000L
        private const val DEAD_MS = 30 * 60_000L
        private const val SLOW_MS = 15 * 60_000L
        private const val REFUSED_MS = 20 * 60_000L
    }
}
