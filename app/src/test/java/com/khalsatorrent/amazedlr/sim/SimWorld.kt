package com.khalsatorrent.amazedlr.sim

import com.khalsatorrent.amazedlr.core.ProxyCandidate
import com.khalsatorrent.amazedlr.network.ProbeTarget
import com.khalsatorrent.amazedlr.network.ProxyCheck
import com.khalsatorrent.amazedlr.network.ProxyFeeds
import com.khalsatorrent.amazedlr.network.ProxyMeasure
import com.khalsatorrent.amazedlr.network.ProxyProber
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.Random
import kotlin.math.exp
import kotlin.math.min

/**
 * How likely a listed proxy is to work, per list. These are assumptions, not
 * measurements: the scenarios deliberately disagree about which list is better so
 * a design cannot win just by guessing right.
 */
data class Scenario(
    val name: String,
    val proxifly: Double,
    val ipLocate: Double,
    val both: Double,
    /** Multiplier for SOCKS5 relative to HTTP. */
    val socks5Factor: Double = 1.0,
    /** Median sustained rate of a working proxy. */
    val medianMbps: Double = 1.6,
    /** The phone's own download bandwidth, shared by all transfers. */
    val linkMbps: Double = 30.0,
    val trouble: Trouble = Trouble(),
    /** What the file server allows per direct connection, and in total for one address. */
    val directPerConnection: Double = 6.0,
    val directTotal: Double = 100.0
)

/** What goes wrong with proxies that passed the speed test. Averages over the population. */
data class Trouble(
    /** Share of proxies that break connections, and the typical number of bytes before they do. */
    val cuts: Double = 0.0,
    val cutAfterBytes: Double = 700_000.0,
    /** Of those breaks, how many leave the connection hanging instead of closing it. */
    val hangs: Double = 0.3,
    /** Typical time until a proxy disappears for good. */
    val lifeSeconds: Double = 1e9,
    /** Share of proxies that become very slow after a first burst. */
    val throttles: Double = 0.0
)

/**
 * A model of the free-proxy population. List sizes, overlap, protocol mix and
 * many-ports-per-host farms follow a snapshot of the live Proxifly and IPLocate
 * lists taken on 2026-12-25; latency and rate are log-normal.
 */
class SimWorld(private val scenario: Scenario, seed: Long, private val clock: VirtualTime) : ProxyFeeds, ProxyProber {
    enum class Kind { SILENT, REFUSED, STALLS, BROKEN, WORKS }

    class Host(val kind: Kind, val toProxy: Double, val toOrigin: Double, val queue: Double, val rate: Double) {
        var cutAfter = Double.MAX_VALUE
        var burst = Double.MAX_VALUE
        var life = Double.MAX_VALUE
        var firstUsed = -1L
        var idleSince = 0L
        var carried = 0.0
    }

    private val random = Random(seed)
    private val hosts = HashMap<String, Host>()
    private val lists = ArrayList<List<ProxyCandidate>>()
    private var address = 0

    var checks = 0
        private set
    var bytes = 0.0
        private set
    var peak = 0
        private set
    private var open = 0

    init {
        addProtocol("http", proxifly = 5684, ipLocate = 4046, overlap = 138, elite = 0.07)
        addProtocol("socks5", proxifly = 7739, ipLocate = 1049, overlap = 257, elite = 0.0)
        addProtocol("socks4", proxifly = 685, ipLocate = 65, overlap = 41, elite = 0.0)
    }

    val target = ProbeTarget("https://files.example/100MB.bin", 104_857_600L, 262_144L, 1_638_400L)

    private fun logNormal(median: Double, sigma: Double) = median * exp(sigma * random.nextGaussian())

    private fun addProtocol(protocol: String, proxifly: Int, ipLocate: Int, overlap: Int, elite: Double) {
        val factor = if (protocol == "socks5") scenario.socks5Factor else 1.0
        val first = ArrayList<ProxyCandidate>()
        val second = ArrayList<ProxyCandidate>()
        repeat(proxifly - overlap) { first.add(create(protocol, "Proxifly", elite, scenario.proxifly * factor, farm = it % 8 == 0)) }
        repeat(ipLocate - overlap) { second.add(create(protocol, "IPLocate", 0.0, scenario.ipLocate * factor, farm = it % 12 == 0)) }
        repeat(overlap) {
            val shared = create(protocol, "Proxifly", elite, scenario.both * factor, farm = false)
            first.add(shared)
            second.add(shared.copy(source = "IPLocate", country = null, anonymity = "anonymous"))
        }
        lists.add(first)
        lists.add(second)
    }

    private fun create(protocol: String, source: String, elite: Double, works: Double, farm: Boolean): ProxyCandidate {
        val id = address++
        // Farms publish many ports on one host, accept every connection and never deliver.
        val host = if (farm) "3.21.${id / 4000}.${id / 400 % 250}" else "${20 + id / 60_000}.${id / 240 % 250}.${id % 240}.${id % 199}"
        val port = 1000 + id % 60_000
        val roll = random.nextDouble()
        val kind = when {
            farm -> if (roll < 0.5) Kind.STALLS else Kind.BROKEN
            roll < works -> Kind.WORKS
            roll < works + 0.05 -> Kind.STALLS
            roll < works + 0.13 -> Kind.BROKEN
            roll < works + 0.33 -> Kind.REFUSED
            else -> Kind.SILENT
        }
        hosts["$host:$port"] = Host(
            kind = kind,
            toProxy = logNormal(230.0, 0.45),
            toOrigin = logNormal(110.0, 0.6),
            queue = logNormal(70.0, 0.9),
            rate = logNormal(scenario.medianMbps, 0.9)
        ).also { made ->
            if (made.kind != Kind.WORKS) return@also
            val trouble = scenario.trouble
            if (random.nextDouble() < trouble.cuts) made.cutAfter = logNormal(trouble.cutAfterBytes, 0.8)
            if (random.nextDouble() < trouble.throttles) made.burst = 300_000.0 + random.nextInt(600_000)
            if (trouble.lifeSeconds < 1e8) made.life = -Math.log(1 - random.nextDouble()) * trouble.lifeSeconds * 1000
        }
        return ProxyCandidate(
            url = "$protocol://$host:$port",
            protocol = protocol,
            host = host,
            port = port,
            country = if (source == "Proxifly") "US" else null,
            anonymity = if (random.nextDouble() < elite) "elite" else "transparent",
            source = source
        )
    }

    fun hostOf(candidate: ProxyCandidate): Host = hosts.getValue("${candidate.host}:${candidate.port}")

    /** True when a real download part through this proxy would meet the gate. */
    fun reallyFast(candidate: ProxyCandidate, gateMbps: Double): Boolean {
        val host = hostOf(candidate)
        if (host.kind != Kind.WORKS) return false
        val megabits = target.partBytes * 8 / 1e6
        return megabits / ((host.toProxy + host.toOrigin + host.queue) / 1000 + megabits / host.rate) >= gateMbps
    }

    /** Proxies that worked [ageMs] ago: some survived, some have died since. */
    fun warmPool(size: Int, survival: Double): List<ProxyCandidate> {
        val all = lists.flatten()
        val alive = all.filter { reallyFast(it, 1.0) }.shuffled(random).take((size * survival).toInt())
        val dead = all.filter { hostOf(it).kind == Kind.SILENT }.shuffled(random).take(size - alive.size)
        return (alive + dead).shuffled(random).map { it.copy(speedMbps = 2.0, lastTestedAt = System.currentTimeMillis() - 60_000L) }
    }

    override fun lists(): Flow<List<ProxyCandidate>> = channelFlow {
        for (list in lists) launch {
            delay(feedDelay(list))
            send(list)
        }
    }

    fun allCandidates(): List<List<ProxyCandidate>> = lists
    fun feedDelay(list: List<ProxyCandidate>): Long = 500L + list.size / 6

    /** Runs [block], charging a connection slot; null means it hit [limitMs]. */
    private suspend fun <T> connection(block: suspend () -> T): T {
        open++
        peak = maxOf(peak, open)
        try {
            return block()
        } finally {
            open--
        }
    }

    private fun setupMs(candidate: ProxyCandidate, host: Host): Long {
        val round = host.toProxy + host.toOrigin + host.queue
        val tunnel = when (candidate.protocol) {
            "socks5" -> 2 * host.toProxy + host.toOrigin + host.queue // greeting, then connect
            else -> round
        }
        return (tunnel + round /* TLS 1.3 */).toLong()
    }

    /** Opens a connection. Returns true when it is ready for requests. */
    private suspend fun openTunnel(candidate: ProxyCandidate, connectTimeout: Long, readTimeout: Long): Boolean {
        checks++
        val host = hostOf(candidate)
        if (host.kind == Kind.SILENT) {
            delay(connectTimeout)
            return false
        }
        if (host.toProxy > connectTimeout) {
            delay(connectTimeout)
            return false
        }
        delay(host.toProxy.toLong())
        return when (host.kind) {
            Kind.REFUSED -> false
            Kind.STALLS -> {
                delay(readTimeout)
                false
            }
            Kind.BROKEN -> {
                delay((host.toProxy + host.toOrigin + host.queue).toLong())
                false
            }
            else -> {
                delay(setupMs(candidate, host))
                true
            }
        }
    }

    private fun firstByte(host: Host) = (host.toProxy + host.toOrigin + host.queue).toLong()

    /** One running transfer: its own speed limit, or null for a direct one. */
    private class Pipe(val limit: Double?)

    private val flows = LinkedHashSet<Pipe>()

    /** Max-min fair share of the phone's link for [flow]. */
    private fun share(flow: Pipe): Double {
        val directs = flows.count { it.limit == null }
        val direct = min(scenario.directPerConnection, scenario.directTotal / directs.coerceAtLeast(1))
        val limits = flows.map { it.limit ?: direct }.sorted()
        var capacity = scenario.linkMbps
        var level = 0.0
        for ((index, limit) in limits.withIndex()) {
            val fair = capacity / (limits.size - index)
            level = maxOf(level, min(limit, fair))
            if (limit > fair) return min(flow.limit ?: direct, fair)
            capacity -= limit
        }
        return min(flow.limit ?: direct, level)
    }

    /** Moves up to [count] bytes through [host] (null = direct). [moved] returns false to stop. */
    private suspend fun transfer(host: Host?, count: Long, moved: (Int) -> Boolean = { true }): Long {
        val flow = Pipe(host?.let { if (it.carried > it.burst) it.rate * 0.08 else it.rate })
        flows.add(flow)
        try {
            var done = 0L
            while (done < count) {
                val rate = share(flow)
                val room = count - done
                val step = min(room * 8 / 1000.0 / rate, 50.0).coerceAtLeast(1.0).toLong()
                delay(step)
                val now = min(room, (rate * step * 125).toLong().coerceAtLeast(1L))
                done += now
                bytes += now
                if (host != null) host.carried += now
                if (!moved(now.toInt())) break
            }
            return done
        } finally {
            flows.remove(flow)
        }
    }

    /**
     * A download request, direct or through a proxy, with everything that can go wrong.
     * [readTimeout] is how long the app waits for a silent connection.
     */
    suspend fun download(proxy: ProxyCandidate?, count: Long, connectTimeout: Long, readTimeout: Long, moved: (Int) -> Boolean) {
        if (proxy == null) {
            delay(250L)
            transfer(null, count, moved)
            return
        }
        val host = hostOf(proxy)
        if (host.firstUsed < 0) host.firstUsed = clock.now
        fun dead() = clock.now - host.firstUsed > host.life
        if (dead()) {
            delay(connectTimeout)
            throw IOException("could not connect")
        }
        // A connection left idle for a while has usually been closed by the proxy.
        if (host.idleSince > 0 && clock.now - host.idleSince > 6_000L) {
            host.idleSince = clock.now
            delay(host.toProxy.toLong())
            throw IOException("unexpected end of stream")
        }
        delay(firstByte(host))
        var left = if (host.cutAfter == Double.MAX_VALUE) Long.MAX_VALUE else (host.cutAfter * (0.5 + random.nextDouble())).toLong()
        var broken = false
        var received = 0L
        transfer(host, count) { n ->
            received += n
            left -= n
            broken = (left <= 0 && received < count) || dead()
            moved(n) && !broken
        }
        host.idleSince = clock.now
        if (broken) {
            if (random.nextDouble() < scenario.trouble.hangs) delay(readTimeout)
            throw IOException("connection closed")
        }
    }

    override suspend fun check(candidate: ProxyCandidate, target: ProbeTarget): ProxyCheck = connection {
        val started = clock.now
        val ready = kotlinx.coroutines.withTimeoutOrNull(CHECK_TIMEOUT) {
            openTunnel(candidate, CHECK_CONNECT, CHECK_READ) && true.also { delay(firstByte(hostOf(candidate))) }
        }
        if (ready == true) ProxyCheck.Usable(clock.now - started) else ProxyCheck.Rejected("no")
    }

    override suspend fun measure(candidate: ProxyCandidate, target: ProbeTarget, gateMbps: Double): ProxyMeasure = connection {
        val host = hostOf(candidate)
        val limit = 2_000L + (target.testBytes * 8 / 1e6 / gateMbps * 1150).toLong()
        kotlinx.coroutines.withTimeoutOrNull(limit) {
            val asked = clock.now
            delay(firstByte(host))
            val first = clock.now
            transfer(host, target.testBytes)
            host.idleSince = clock.now
            val seconds = (clock.now - first).coerceAtLeast(1L) / 1000.0
            ProxyMeasure.Measured(target.testBytes * 8 / 1e6 / seconds, first - asked)
        } ?: ProxyMeasure.Rejected("too slow")
    }

    /** The 1.0.1 test: one request, everything timed together, 3 s connect / 6 s total. */
    suspend fun legacyTest(candidate: ProxyCandidate, gateMbps: Double): Double? = connection {
        val started = clock.now
        kotlinx.coroutines.withTimeoutOrNull(6_000L) {
            if (candidate.protocol == "socks4") { // OkHttp cannot use SOCKS4: always fails after connecting
                openTunnel(candidate, 3_000L, 5_000L)
                return@withTimeoutOrNull null
            }
            if (!openTunnel(candidate, 3_000L, 5_000L)) return@withTimeoutOrNull null
            delay(firstByte(hostOf(candidate)))
            transfer(hostOf(candidate), target.testBytes)
            target.testBytes * 8 / 1e6 / ((clock.now - started) / 1000.0)
        }?.takeIf { it >= gateMbps }
    }

    companion object {
        var CHECK_CONNECT = 2_000L
        var CHECK_READ = 3_500L
        var CHECK_TIMEOUT = 5_000L
    }
}

/** The 1.0.1 algorithm: tiers in a fixed order, batches of 48, each waiting for its slowest member. */
class LegacyScanner(private val world: SimWorld) {
    suspend fun scan(targetCount: Int, gateMbps: Double, maxCandidates: Int, cached: List<ProxyCandidate>, seed: Long): List<ProxyCandidate> {
        val found = ArrayList<ProxyCandidate>()
        for (batch in cached.take(64).chunked(48)) found += test(batch, gateMbps)
        if (found.size >= targetCount) return found
        delay(world.allCandidates().maxOf { world.feedDelay(it) }) // waits for every list
        val random = Random(seed)
        val all = world.allCandidates().flatten().distinctBy { "${it.host}:${it.port}" }
        val ordered = all.filter { it.protocol == "socks5" }.shuffled(random) +
            all.filter { it.protocol == "http" && it.anonymity == "elite" }.shuffled(random) +
            all.filter { it.protocol == "http" && it.anonymity != "elite" }.shuffled(random) +
            all.filter { it.protocol == "socks4" }.shuffled(random)
        for (batch in ordered.take(maxCandidates).chunked(48)) {
            if (found.size >= targetCount) break
            found += test(batch, gateMbps)
        }
        return found
    }

    private suspend fun test(batch: List<ProxyCandidate>, gateMbps: Double): List<ProxyCandidate> =
        kotlinx.coroutines.coroutineScope {
            val passed = ArrayList<ProxyCandidate>()
            batch.map { candidate ->
                launch { if (world.legacyTest(candidate, gateMbps) != null) passed.add(candidate) }
            }.forEach { it.join() }
            passed
        }
}
