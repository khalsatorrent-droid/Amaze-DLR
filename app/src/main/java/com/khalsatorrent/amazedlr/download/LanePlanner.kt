package com.khalsatorrent.amazedlr.download

import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.core.LaneInfo
import com.khalsatorrent.amazedlr.core.ProxyCandidate

/**
 * Immutable lane assignment produced by the scheduler before an engine run.
 * Lane 0 is always direct; the remaining lanes are proxy lanes when qualified
 * proxies exist, otherwise labelled direct-fallback lanes (if enabled).
 */
data class LanePlan(
    val lanes: List<LaneInfo>,
    val proxyByLane: Map<Int, ProxyCandidate>
)

/**
 * Pure lane-planning logic. It contains no network or storage code so it can be
 * unit-tested and so the scheduler can rebuild lanes from persisted state.
 */
object LanePlanner {
    fun plan(
        connections: Int,
        foundProxies: List<ProxyCandidate>,
        directFallback: Boolean
    ): LanePlan {
        val laneCount = connections.coerceIn(8, 16)
        val lanes = ArrayList<LaneInfo>(laneCount)
        val proxies = HashMap<Int, ProxyCandidate>()

        lanes.add(
            LaneInfo(
                index = 0,
                label = "Lane 01 · Direct",
                protocol = "direct",
                isDirect = true
            )
        )

        for (proxy in foundProxies.sortedByDescending { it.speedMbps }) {
            if (lanes.size >= laneCount) break
            if (proxy.speedMbps <= 0.0) continue
            val laneIndex = lanes.size
            proxies[laneIndex] = proxy
            lanes.add(
                LaneInfo(
                    index = laneIndex,
                    label = "Lane %02d · %s".format(laneIndex + 1, Format.protocolLabel(proxy.protocol)),
                    proxyUrl = proxy.url,
                    protocol = proxy.protocol,
                    country = proxy.country,
                    anonymity = proxy.anonymity,
                    speedMbps = proxy.speedMbps,
                    isDirect = false,
                    isFallback = false
                )
            )
        }

        if (directFallback) {
            while (lanes.size < laneCount) {
                val laneIndex = lanes.size
                lanes.add(
                    LaneInfo(
                        index = laneIndex,
                        label = "Lane %02d · Direct fallback".format(laneIndex + 1),
                        protocol = "direct",
                        isDirect = true,
                        isFallback = true
                    )
                )
            }
        }

        return LanePlan(lanes = lanes, proxyByLane = proxies)
    }

    fun proxyMapFromLanes(lanes: List<LaneInfo>): Map<Int, ProxyCandidate> {
        val map = HashMap<Int, ProxyCandidate>()
        for (lane in lanes) {
            if (lane.isDirect || lane.isFallback) continue
            proxyFromLane(lane)?.let { map[lane.index] = it }
        }
        return map
    }

    fun proxyFromLane(lane: LaneInfo): ProxyCandidate? {
        val url = lane.proxyUrl ?: return null
        val protocol = lane.protocol.lowercase()
        val hostPort = url.substringAfter("://", url).substringBefore('/')
        val host: String
        val port: Int
        if (hostPort.startsWith("[")) {
            host = hostPort.substringAfter('[').substringBefore(']')
            port = hostPort.substringAfter("]:", "").toIntOrNull() ?: return null
        } else {
            val idx = hostPort.lastIndexOf(':')
            if (idx <= 0) return null
            host = hostPort.substring(0, idx)
            port = hostPort.substring(idx + 1).toIntOrNull() ?: return null
        }
        if (host.isBlank() || port !in 1..65535) return null
        return ProxyCandidate(
            url = url,
            protocol = protocol,
            host = host,
            port = port,
            country = lane.country,
            anonymity = lane.anonymity ?: "unknown",
            speedMbps = lane.speedMbps,
            lastTestedAt = System.currentTimeMillis()
        )
    }
}
