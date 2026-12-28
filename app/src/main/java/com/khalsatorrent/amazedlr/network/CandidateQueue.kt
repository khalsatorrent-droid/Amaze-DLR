package com.khalsatorrent.amazedlr.network

import com.khalsatorrent.amazedlr.core.ProxyCandidate
import java.util.Locale
import java.util.Random

/**
 * Decides which proxy to try next.
 *
 * The free lists hold some 30,000 entries of very uneven quality, and a scan only has
 * time for a few hundred. Candidates are grouped by protocol, by how many lists they are
 * on, and by whether a list calls them quick. Every group gets a share of the tests, and
 * the share grows or shrinks with the results of this scan and the ones [before] it, so
 * no group is ever starved by a fixed order and good groups are found quickly.
 *
 * Hosts that publish dozens of ports (a common sign of a honeypot) and crowded
 * /24 networks are capped so they cannot use up the scan.
 *
 * Not thread-safe: confined to the scanner's scheduler.
 */
class CandidateQueue(
    seed: Long = System.nanoTime(),
    /** What earlier scans have seen, see [results]. */
    private val before: Map<String, Rate> = emptyMap(),
    /** Proxies that must not be offered, for example because they rest. */
    private val skip: (ProxyCandidate) -> Boolean = { false }
) {
    /** Results of a group of proxies. */
    class Rate(val tries: Double, val wins: Double)

    /** [lists] has a bit for every list it is on. */
    private class Entry(var candidate: ProxyCandidate, var group: Group, var lists: Int, var taken: Boolean = false)

    private class Group(val key: String, val prior: Double, val trust: Double, before: Rate?) {
        val items = ArrayList<Entry>()
        var available = 0
        // Lists change all the time, so earlier results count less.
        var tries = (before?.tries ?: 0.0) * FADING
        var wins = (before?.wins ?: 0.0) * FADING
        var tested = 0
        var passed = 0

        /** Expected success rate: starts at the prior and moves with real results. */
        fun rate(): Double = (wins + prior * trust) / (tries + trust)
    }

    private val random = Random(seed)
    private val groups = LinkedHashMap<String, Group>()
    private val entries = HashMap<String, Entry>()
    private val perHost = HashMap<String, Int>()
    private val perNetwork = HashMap<String, Int>()
    private val marks = HashMap<String, Int>()

    /** Candidates still waiting, before host and network caps. */
    var size: Int = 0
        private set

    fun offer(list: List<ProxyCandidate>) {
        for (candidate in list) {
            if (skip(candidate)) continue
            val key = keyOf(candidate)
            val mark = marks.getOrPut(candidate.source) { 1 shl marks.size.coerceAtMost(30) }
            val existing = entries[key]
            if (existing == null) {
                val group = groupFor(candidate, mark)
                val entry = Entry(candidate, group, mark)
                entries[key] = entry
                group.items.add(entry)
                group.available++
                size++
            } else if (!existing.taken && existing.lists and mark == 0) {
                // On one more independent list: promote it, keeping the richer record.
                val richer = if (existing.candidate.country != null) existing.candidate else candidate
                existing.candidate = richer.copy(score = maxOf(existing.candidate.score, candidate.score))
                existing.lists = existing.lists or mark
                val group = groupFor(existing.candidate, existing.lists)
                if (group === existing.group) continue
                existing.group.available--
                existing.group = group
                group.items.add(existing)
                group.available++
            }
        }
    }

    /** Marks an address as already handled (for example by the warm pool). */
    fun exclude(candidate: ProxyCandidate) {
        val key = keyOf(candidate)
        val existing = entries[key]
        if (existing == null) {
            entries[key] = Entry(candidate, groupFor(candidate, 1), 1, taken = true)
        } else if (!existing.taken) {
            existing.taken = true
            existing.group.available--
            size--
        }
    }

    fun next(): ProxyCandidate? {
        while (true) {
            val group = pickGroup() ?: return null
            val entry = draw(group) ?: continue
            entry.taken = true
            group.available--
            size--
            val host = entry.candidate.host
            if ((perHost[host] ?: 0) >= MAX_PER_HOST) continue
            val network = networkOf(host)
            if ((perNetwork[network] ?: 0) >= MAX_PER_NETWORK) continue
            perHost.merge(host, 1, Int::plus)
            perNetwork.merge(network, 1, Int::plus)
            return entry.candidate
        }
    }

    /** [quality]: 0 = dead, 1 = answered correctly but slow, 2 = passed the gate. */
    fun report(candidate: ProxyCandidate, quality: Int) {
        val group = entries[keyOf(candidate)]?.group ?: return
        group.tries += 1.0
        group.tested++
        if (quality >= 2) group.passed++
        group.wins += when (quality) {
            0 -> 0.0
            1 -> 0.5
            else -> 1.0
        }
    }

    /** Tests and passes per group, for the log. */
    fun summary(): String = groups.values.filter { it.tested > 0 }
        .joinToString { "${it.key} ${it.passed}/${it.tested}" }

    /** For the next scan. */
    fun results(): Map<String, Rate> = before + groups.values.filter { it.tested > 0 }.associate { it.key to Rate(it.tries, it.wins) }

    private fun pickGroup(): Group? {
        var total = 0.0
        for (group in groups.values) if (group.available > 0) total += weight(group)
        if (total <= 0.0) return null
        var ticket = random.nextDouble() * total
        var last: Group? = null
        for (group in groups.values) {
            if (group.available <= 0) continue
            last = group
            ticket -= weight(group)
            if (ticket <= 0.0) return group
        }
        return last
    }

    private fun weight(group: Group): Double {
        val rate = group.rate()
        return rate * rate
    }

    /** Uniform draw without replacement; also drops entries promoted to another group. */
    private fun draw(group: Group): Entry? {
        while (group.items.isNotEmpty()) {
            val index = random.nextInt(group.items.size)
            val entry = group.items[index]
            group.items[index] = group.items[group.items.size - 1]
            group.items.removeAt(group.items.size - 1)
            if (!entry.taken && entry.group === group) return entry
        }
        group.available = 0
        return null
    }

    private fun groupFor(candidate: ProxyCandidate, lists: Int): Group {
        // Ports 80 and 443 are mostly ordinary web servers that somebody took for a proxy.
        val web = candidate.port == 80 || candidate.port == 443
        val quick = candidate.score >= ProxyListClient.QUICK
        val count = Integer.bitCount(lists).coerceAtMost(PRIORS.size)
        val origin = if (count == 1) candidate.source else "$count lists"
        val key = "${candidate.protocol}${if (web) "-web" else ""}/$origin${if (quick) " quick" else ""}"
        return groups.getOrPut(key) {
            var prior = PRIORS[count - 1]
            if (quick) prior = maxOf(prior * 1.4, PRIOR_QUICK)
            if (candidate.protocol == "socks4") prior *= 1.3
            if (web) prior /= 4
            // Reached over TLS: by far the best there are, whatever their port.
            val best = candidate.protocol == "https" && origin == ProxyListClient.PROXIFLY_LABEL
            if (best) Group(key, PRIOR_TLS, TLS_WEIGHT, before[key]) else Group(key, prior, PRIOR_WEIGHT, before[key])
        }
    }

    companion object {
        /** Share of good ones among proxies on one, two, three and more lists, as measured, see [ProxyListClient]. */
        private val PRIORS = doubleArrayOf(0.015, 0.025, 0.05, 0.08)
        private const val PRIOR_QUICK = 0.05
        private const val PRIOR_TLS = 0.3

        /** After how many tests real results count more than the expectation. */
        private const val PRIOR_WEIGHT = 40.0
        private const val TLS_WEIGHT = 15.0
        private const val FADING = 0.5
        const val MAX_PER_HOST = 2
        const val MAX_PER_NETWORK = 4

        private fun keyOf(candidate: ProxyCandidate): String =
            "${candidate.host.lowercase(Locale.US)}:${candidate.port}"

        private fun networkOf(host: String): String {
            val cut = host.lastIndexOf('.')
            return if (cut > 0 && host.count { it == '.' } == 3) host.substring(0, cut) else host
        }
    }
}
