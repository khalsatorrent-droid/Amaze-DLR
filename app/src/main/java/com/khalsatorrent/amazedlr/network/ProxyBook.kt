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

    /** Proxies worth trying first for [server], fastest first. */
    @Synchronized
    fun candidates(server: String): List<ProxyCandidate> = known.values
        .filter { it.url !in busy && !rests(it.url, server) && now() - it.lastTestedAt < KEEP_MS }
        .sortedByDescending { it.speedMbps }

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
        for (url in doubtful) {
            // One that has worked before may only be busy, or not reach this one server.
            val before = known[url]?.takeIf { it.failures < SECOND_CHANCES }
            if (before != null) known[url] = before.copy(failures = before.failures + 1) else known.remove(url)
            resting[url] = now() + if (before != null) BUSY_MS else DEAD_MS
        }
        doubtful.clear()
    }

    /** It delivered [mbps] just now. */
    @Synchronized
    fun worked(proxy: ProxyCandidate, mbps: Double) {
        val before = known[proxy.url]?.speedMbps ?: 0.0
        val speed = if (before <= 0.0) mbps else before * 0.6 + mbps * 0.4
        known[proxy.url] = proxy.copy(speedMbps = speed, lastTestedAt = now(), failures = 0)
        resting.remove(proxy.url)
        if (known.size > MAX_KNOWN) {
            known.values.filter { it.url !in busy }.sortedBy { it.speedMbps }.take(known.size - MAX_KNOWN)
                .forEach { known.remove(it.url) }
        }
    }

    @Synchronized
    fun dead(url: String) {
        doubtful.add(url)
    }

    /** It broke during a download, after it had worked: no doubt about that one. */
    @Synchronized
    fun broke(url: String) {
        known.remove(url)
        resting[url] = now() + DEAD_MS
    }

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
        known.values.filter { now() - it.lastTestedAt < KEEP_MS }.sortedByDescending { it.speedMbps }

    @Synchronized
    fun restore(list: List<ProxyCandidate>) {
        for (proxy in list) if (now() - proxy.lastTestedAt < KEEP_MS) known.putIfAbsent(proxy.url, proxy)
    }

    companion object {
        const val KEEP_MS = 24 * 3_600_000L
        const val MAX_KNOWN = 300
        private const val SECOND_CHANCES = 2
        private const val BUSY_MS = 5 * 60_000L
        private const val DEAD_MS = 30 * 60_000L
        private const val SLOW_MS = 15 * 60_000L
        private const val REFUSED_MS = 20 * 60_000L
    }
}
