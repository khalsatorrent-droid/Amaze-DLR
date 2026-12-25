package com.khalsatorrent.amazedlr.network

import com.khalsatorrent.amazedlr.core.ProxyCandidate
import java.util.Locale
import java.util.Random

/**
 * Decides which proxy to try next.
 *
 * The free lists hold well over 10,000 entries of very uneven quality, and a scan
 * only has time for a few hundred. Candidates are grouped by protocol and by the
 * list(s) they appear on. Every group gets a share of the tests, and the share
 * grows or shrinks with the results seen during this scan, so no group is ever
 * starved by a fixed order and good groups are found quickly.
 *
 * Hosts that publish dozens of ports (a common sign of a honeypot) and crowded
 * /24 networks are capped so they cannot use up the scan.
 *
 * Not thread-safe: confined to the scanner's scheduler.
 */
class CandidateQueue(
    seed: Long = System.nanoTime(),
    /** Proxies that must not be offered, for example because they rest. */
    private val skip: (ProxyCandidate) -> Boolean = { false }
) {
    private class Entry(var candidate: ProxyCandidate, var group: Group, var taken: Boolean = false)

    private class Group(val key: String, val prior: Double) {
        val items = ArrayList<Entry>()
        var available = 0
        var tries = 0.0
        var wins = 0.0
        var passed = 0

        /** Expected success rate: starts at the prior and moves with real results. */
        fun rate(): Double = (wins + prior * PRIOR_WEIGHT) / (tries + PRIOR_WEIGHT)
    }

    private val random = Random(seed)
    private val groups = LinkedHashMap<String, Group>()
    private val entries = HashMap<String, Entry>()
    private val perHost = HashMap<String, Int>()
    private val perNetwork = HashMap<String, Int>()

    /** Candidates still waiting, before host and network caps. */
    var size: Int = 0
        private set

    fun offer(list: List<ProxyCandidate>) {
        for (candidate in list) {
            if (skip(candidate)) continue
            val key = keyOf(candidate)
            val existing = entries[key]
            if (existing == null) {
                val group = groupFor(candidate, listedTwice = false)
                val entry = Entry(candidate, group)
                entries[key] = entry
                group.items.add(entry)
                group.available++
                size++
            } else if (!existing.taken && existing.candidate.source != candidate.source &&
                !existing.group.key.endsWith(BOTH)
            ) {
                // Seen on two independent lists: promote it, keeping the richer record.
                val richer = if (existing.candidate.country != null) existing.candidate else candidate
                val group = groupFor(richer, listedTwice = true)
                existing.group.available--
                existing.candidate = richer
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
            entries[key] = Entry(candidate, groupFor(candidate, listedTwice = false), taken = true)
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
        if (quality >= 2) group.passed++
        group.wins += when (quality) {
            0 -> 0.0
            1 -> 0.5
            else -> 1.0
        }
    }

    /** Tests and passes per group, for the log. */
    fun summary(): String = groups.values.filter { it.tries > 0 }
        .joinToString { "${it.key} ${it.passed}/${it.tries.toInt()}" }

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

    private fun groupFor(candidate: ProxyCandidate, listedTwice: Boolean): Group {
        // Ports 80 and 443 are mostly ordinary web servers that somebody took for a proxy.
        val web = candidate.port == 80 || candidate.port == 443
        val origin = if (listedTwice) BOTH else candidate.source
        val key = "${candidate.protocol}${if (web) "-web" else ""}/$origin"
        return groups.getOrPut(key) {
            val prior = when {
                listedTwice -> PRIOR_BOTH
                candidate.source == ProxyListClient.IPLOCATE_LABEL -> PRIOR_CHECKED // re-checked every 30 minutes
                else -> PRIOR
            }
            Group(key, if (web) prior / 2 else prior)
        }
    }

    companion object {
        private const val BOTH = "both"
        private const val PRIOR = 0.02
        private const val PRIOR_CHECKED = 0.03
        private const val PRIOR_BOTH = 0.04
        private const val PRIOR_WEIGHT = 40.0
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
