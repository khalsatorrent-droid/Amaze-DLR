package com.khalsatorrent.amazedlr.download

import com.khalsatorrent.amazedlr.core.AppLog
import com.khalsatorrent.amazedlr.core.DownloadItem
import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.core.ProxyCandidate
import kotlinx.coroutines.delay
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicIntegerArray
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReferenceArray

/** Live counters of the lanes, starting from what an earlier run of this download reached. */
class LaneMeter(item: DownloadItem, private val tag: String, maxLanes: Int) : LaneListener {
    /** Usual lanes, and with the extra direct ones that open when they add speed. */
    val usual = item.lanes.size
    val count = maxOf(usual, maxLanes)
    private val bytes = Array(count) { AtomicLong(item.lanes.getOrNull(it)?.bytesDownloaded ?: 0L) }
    private val chunks = Array(count) { AtomicInteger(item.lanes.getOrNull(it)?.chunksCompleted ?: 0) }
    private val used = Array(count) { AtomicInteger(item.lanes.getOrNull(it)?.proxiesUsed ?: 0) }
    private val closed = AtomicIntegerArray(count)

    /** Lanes shown: extra ones from the moment they first open. */
    private val shown = AtomicInteger(usual)
    private val proxies = AtomicReferenceArray<ProxyCandidate?>(count)
    private val waiting = AtomicIntegerArray(count)
    val problems = ConcurrentHashMap<String, AtomicInteger>()
    val received = AtomicLong()
    val viaProxies = AtomicLong(item.proxyBytes)

    override fun onRoute(lane: Int, proxy: ProxyCandidate?) {
        proxies.set(lane, proxy)
        waiting.set(lane, 0)
        closed.set(lane, 0)
        shown.accumulateAndGet(lane + 1, ::maxOf)
        if (proxy != null) {
            used[lane].incrementAndGet()
            AppLog.log { "$tag lane=${lane + 1} uses ${proxy.url} mbps=${Format.round1(proxy.speedMbps)}" }
        } else if (lane in 1 until usual) {
            AppLog.log { "$tag lane=${lane + 1} goes direct" }
        }
    }

    override fun onWaiting(lane: Int) {
        proxies.set(lane, null)
        waiting.set(lane, 1)
    }

    override fun onBytes(lane: Int, count: Int) {
        bytes[lane].addAndGet(count.toLong())
        received.addAndGet(count.toLong())
        if (proxies.get(lane) != null) viaProxies.addAndGet(count.toLong())
    }

    override fun onProblem(lane: Int, proxy: ProxyCandidate?, reason: String, bytes: Long, millis: Long) {
        val who = if (proxy == null) "direct" else "proxy"
        problems.computeIfAbsent("$who: $reason") { AtomicInteger() }.incrementAndGet()
        AppLog.log { "$tag lane=${lane + 1} problem ${proxy?.url ?: "direct"} \"$reason\" got=$bytes ms=$millis" }
    }

    override fun onDirectMeasured(extraMbps: Double, eachMbps: Double, allMbps: Double) {
        AppLog.log {
            "$tag direct each=${Format.round1(eachMbps)} all=${Format.round1(allMbps)} oneMoreLaneBrings=${Format.round1(extraMbps)} Mbps"
        }
    }

    override fun onExtraLanes(extra: Int, reason: String) {
        AppLog.log { "$tag extraLanes=$extra ($reason)" }
    }

    override fun onClosed(lane: Int) = closed.set(lane, 1)

    override fun onDirectSlower(eachMbps: Double) {
        AppLog.log { "$tag direct slowed down to ${Format.round1(eachMbps)} Mbps per lane" }
    }

    /** Bytes that a proxy brought while it was being tested. */
    fun onSample(count: Int) {
        received.addAndGet(count.toLong())
        viaProxies.addAndGet(count.toLong())
    }

    fun chunkDone(lane: Int) {
        if (lane >= 0) chunks[lane].incrementAndGet()
    }

    fun totals() = LongArray(count) { bytes[it].get() }

    fun live(speeds: LongArray, wantsProxies: Boolean) = List(shown.get()) {
        LaneLive(proxies.get(it), waiting.get(it) == 1, bytes[it].get(), chunks[it].get(), speeds[it], used[it].get(), it >= usual, closed.get(it) == 1, !wantsProxies)
    }

    /** Direct lanes at work and their speed together, for the log. */
    fun direct(speeds: LongArray): Pair<Int, Long> {
        val at = (0 until count).filter { proxies.get(it) == null && speeds[it] > 0L }
        return at.size to at.sumOf { speeds[it] }
    }

    /** Reports twice a second until cancelled, and now and then to the log. */
    suspend fun watch(finder: ProxyFinder, percent: () -> Long, onTick: (speed: Long, lanes: List<LaneLive>) -> Unit) {
        var lastTime = System.nanoTime()
        var last = totals()
        var lastReceived = received.get()
        var ticks = 0
        while (true) {
            delay(500)
            val now = System.nanoTime()
            val seconds = (now - lastTime).coerceAtLeast(1L) / 1e9
            val totals = totals()
            val speeds = LongArray(totals.size) { ((totals[it] - last[it]).coerceAtLeast(0L) / seconds).toLong() }
            val arrived = received.get()
            val speed = ((arrived - lastReceived) / seconds).toLong()
            lastReceived = arrived
            onTick(speed, live(speeds, finder.wanted))
            if (++ticks % LOG_EVERY_TICKS == 0) {
                AppLog.log {
                    "$tag progress ${percent()}% speed=${Format.formatSpeed(speed)} " +
                        direct(speeds).let { (count, together) -> "directLanes=$count bringing ${Format.formatSpeed(together)} " } +
                        "proxyLanes=${finder.activeCount}/${usual - 1} ready=${finder.readyCount} resting=${finder.restingCount}"
                }
            }
            lastTime = now
            last = totals
        }
    }

    /** The lanes at a standstill. */
    fun idle(finder: ProxyFinder) = live(LongArray(count), finder.wanted)

    fun logEnd(control: DownloadControl, error: String?, startedAt: Long) = AppLog.log {
        val seconds = (System.nanoTime() - startedAt) / 1e9
        val result = when {
            control.cancelled -> "cancelled"
            control.paused -> "paused"
            error != null -> "failed \"$error\""
            else -> "finished"
        }
        "$tag $result seconds=${Format.round1(seconds)} received=${received.get()} viaProxies=${viaProxies.get()} | " +
            problems.entries.sortedByDescending { it.value.get() }.joinToString { "${it.key}=${it.value.get()}" }
    }

    private companion object {
        const val LOG_EVERY_TICKS = 20
    }
}
