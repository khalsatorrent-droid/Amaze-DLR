package com.khalsatorrent.amazedlr.download

import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.core.LaneInfo
import com.khalsatorrent.amazedlr.core.ProxyCandidate

/** What a lane is doing at one moment. */
data class LaneLive(
    val proxy: ProxyCandidate? = null,
    val waiting: Boolean = false,
    val bytes: Long = 0L,
    val chunks: Int = 0,
    val speedBps: Long = 0L,
    val proxiesUsed: Int = 0,
    /** Opened beyond the usual lanes because it adds speed, and closed again when it no longer did. */
    val extra: Boolean = false,
    val closed: Boolean = false,
    /** Runs over mobile data. */
    val mobile: Boolean = false,
    /** The user wants no proxies, so a direct lane is not a stopgap. */
    val direct: Boolean = false,
    val index: Int = 0
)

/** Pure mapping between the engine's lanes and what is stored and shown for them. */
object LanePlanner {
    fun laneCount(connections: Int): Int = connections.coerceIn(8, 16)

    /** Lanes at the start of a run. Totals from an earlier run of the same download are kept. */
    fun start(connections: Int, earlier: List<LaneInfo> = emptyList(), proxies: Boolean = true): List<LaneInfo> =
        List(laneCount(connections)) { index ->
            show(LaneInfo(index = index, label = ""), LaneLive(waiting = index > 0 && proxies)).let { lane ->
                val before = earlier.getOrNull(index) ?: return@let lane
                lane.copy(
                    bytesDownloaded = before.bytesDownloaded,
                    chunksCompleted = before.chunksCompleted,
                    proxiesUsed = before.proxiesUsed
                )
            }
        }

    /** All lanes as they are now; [lanes] may be shorter, because extra lanes come and go. */
    fun showAll(lanes: List<LaneInfo>, live: List<LaneLive>): List<LaneInfo> =
        live.map { now -> show(lanes.firstOrNull { it.index == now.index } ?: LaneInfo(index = now.index, label = ""), now) }

    /** Updates [lane] with its live state. Totals are taken from [live] as they are. */
    fun show(lane: LaneInfo, live: LaneLive): LaneInfo {
        val number = "Lane %02d".format(lane.index + 1)
        val base = lane.copy(
            bytesDownloaded = live.bytes,
            chunksCompleted = live.chunks,
            speedBps = live.speedBps,
            proxiesUsed = live.proxiesUsed,
            alive = true,
            waiting = false,
            proxyUrl = null,
            protocol = "direct",
            country = null,
            anonymity = null,
            speedMbps = 0.0
        )
        val proxy = live.proxy
        return when {
            live.mobile -> base.copy(label = if (live.closed) "Mobile data · Closed" else "Mobile data", isDirect = true, isFallback = false)
            live.extra -> base.copy(label = if (live.closed) "$number · Closed" else "$number · Extra direct", isDirect = true, isFallback = false)
            lane.index == 0 || live.direct && proxy == null -> base.copy(label = "$number · Direct", isDirect = true, isFallback = false)
            proxy != null -> base.copy(
                label = "$number · ${Format.protocolLabel(proxy.protocol)}",
                isDirect = false,
                isFallback = false,
                proxyUrl = proxy.url,
                protocol = proxy.protocol,
                country = proxy.country,
                anonymity = proxy.anonymity,
                speedMbps = proxy.speedMbps
            )
            live.waiting -> base.copy(label = "$number · Finding a proxy", isDirect = false, isFallback = false, waiting = true)
            else -> base.copy(label = "$number · Direct fallback", isDirect = true, isFallback = true)
        }
    }
}
