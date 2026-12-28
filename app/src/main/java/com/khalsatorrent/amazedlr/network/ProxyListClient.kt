package com.khalsatorrent.amazedlr.network

import com.khalsatorrent.amazedlr.core.ProxyCandidate
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/**
 * Pulls live lists of free proxies from seven independent projects. [CandidateQueue] decides
 * the order they are tried in. All four kinds are used: HTTP (CONNECT), HTTPS (the
 * same, reached over TLS, see [TlsProxySocketFactory]), SOCKS5 and SOCKS4.
 *
 * Several lists are worth more than one long one: in a test of 7,300 addresses on
 * 28 December 2026, 0.5% of those on a single list were good, and 8 to 11% of those on four.
 * Two of the lists also tell how quick or reliable a proxy was, which is kept as its score.
 */
class ProxyListClient(
    private val client: OkHttpClient = NetworkClients.listClient()
) : ProxyFeeds {
    /**
     * Fetches all lists at once and emits each one as it arrives, so one slow list
     * never holds up a scan. Lists are kept for a few minutes because they only
     * change every half hour or so.
     */
    override fun lists(): Flow<List<ProxyCandidate>> = channelFlow {
        val outcomes = feeds.map { feed ->
            async {
                try {
                    val list = recentOr(feed.key) { fetchFeed(feed.urls, feed.parse) }
                    if (list.isNotEmpty()) send(list)
                    null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    e
                }
            }
        }.awaitAll()
        if (outcomes.all { it != null }) throw IOException(outcomes.first()?.message ?: "Unable to fetch proxy feeds")
    }

    private suspend fun recentOr(key: String, fetch: suspend () -> List<ProxyCandidate>): List<ProxyCandidate> {
        val now = System.nanoTime()
        recent[key]?.let { if (now - it.fetchedAt < KEEP_NS) return it.list }
        return fetch().also { if (it.isNotEmpty()) recent[key] = Recent(now, it) }
    }

    private class Feed(val key: String, val urls: List<String>, val parse: (String) -> List<ProxyCandidate>)

    /** A file on GitHub, with a mirror for networks that do not reach GitHub. */
    private fun gitHub(repo: String, branch: String, file: String) =
        listOf("https://raw.githubusercontent.com/$repo/$branch/$file", "https://cdn.jsdelivr.net/gh/$repo@$branch/$file")

    private val feeds: List<Feed> = buildList {
        for (kind in PROTOCOLS) {
            add(Feed("$PROXIFLY_LABEL/$kind", gitHub("proxifly/free-proxy-list", "main", "proxies/protocols/$kind/data.json"), ::parseProxiflyFeed))
            add(Feed("$IPLOCATE_LABEL/$kind", gitHub("iplocate/free-proxy-list", "main", "protocols/$kind.txt")) { parsePlainFeed(it, kind) })
        }
        for (kind in listOf("http", "socks5", "socks4")) {
            add(Feed("$DATABAY_LABEL/$kind", gitHub("databay-labs/free-proxy-list", "master", "$kind.txt")) { parsePlainFeed(it, kind, DATABAY_LABEL) })
            add(Feed("$HIDEIP_LABEL/$kind", gitHub("zloi-user/hideip.me", "main", "$kind.txt")) { parseCountryFeed(it, kind, HIDEIP_LABEL) })
        }
        for ((file, kind) in listOf("HTTPS" to "http", "SOCKS4" to "socks4", "SOCKS5" to "socks5")) {
            add(Feed("$OPENPROXY_LABEL/$kind", gitHub("roosterkid/openproxylist", "main", "${file}_RAW.txt")) { parsePlainFeed(it, kind, OPENPROXY_LABEL) })
        }
        add(Feed(MONOSANS_LABEL, gitHub("monosans/proxy-list", "main", "proxies.json"), ::parseMonosansFeed))
        add(Feed(PROXYSCRAPE_LABEL, listOf("https://api.proxyscrape.com/v4/free-proxy-list/get?request=display_proxies&proxy_format=protocolipport&format=json"), ::parseProxyScrapeFeed))
    }

    /**
     * Asks the mirror as well when the first server has failed or has not answered soon: one
     * slow connection must not hold back the best list.
     */
    private suspend fun fetchFeed(urls: List<String>, parse: (String) -> List<ProxyCandidate>): List<ProxyCandidate> = coroutineScope {
        val results = Channel<Result<List<ProxyCandidate>>>(urls.size)
        val waiting = ArrayDeque(urls)
        var running = 0
        var lastError: Throwable? = null
        while (waiting.isNotEmpty() || running > 0) {
            waiting.removeFirstOrNull()?.let { url ->
                running++
                launch { results.send(fetch(url, parse)) }
            }
            val result = if (waiting.isEmpty()) results.receive() else withTimeoutOrNull(MIRROR_AFTER_MS) { results.receive() } ?: continue
            running--
            result.onSuccess { list ->
                coroutineContext.cancelChildren()
                return@coroutineScope list
            }
            lastError = result.exceptionOrNull()
        }
        throw IOException(lastError?.message ?: "Unable to fetch proxy feed", lastError)
    }

    private suspend fun fetch(url: String, parse: (String) -> List<ProxyCandidate>): Result<List<ProxyCandidate>> {
        val request = Request.Builder().url(url).header("User-Agent", NetworkClients.USER_AGENT).header("Accept", "*/*").build()
        return client.newCall(request).executeCancellable(Dispatchers.IO) { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            parse(response.body?.string() ?: throw IOException("Empty proxy feed"))
        }
    }

    /** Parses a Proxifly `data.json` feed. */
    fun parseProxiflyFeed(body: String): List<ProxyCandidate> {
        val array = JSONArray(body)
        val result = ArrayList<ProxyCandidate>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val protocol = obj.optString("protocol").lowercase(Locale.US)
            if (protocol !in USABLE) continue
            val host = obj.optString("ip").ifBlank { obj.optString("host") }.trim()
            val port = obj.optInt("port", 0)
            if (!isPublicAddress(host) || port !in 1..65535) continue
            val geo = obj.optJSONObject("geolocation")
            val country = geo?.optString("country")?.takeIf { it.isNotBlank() && it != "Unknown" }
            val city = geo?.optString("city")?.takeIf { it.isNotBlank() && it != "Unknown" }
            val anonymity = obj.optString("anonymity").ifBlank { "unknown" }.lowercase(Locale.US)
            result.add(
                ProxyCandidate(
                    url = "$protocol://$host:$port",
                    protocol = protocol,
                    host = host,
                    port = port,
                    country = country,
                    city = city,
                    anonymity = anonymity,
                    source = PROXIFLY_LABEL,
                    https = obj.optBoolean("https", false),
                    score = obj.optInt("score", 1)
                )
            )
        }
        return result
    }

    /** Lines like "1.2.3.4:8080:Germany". */
    fun parseCountryFeed(body: String, protocol: String, source: String): List<ProxyCandidate> = body.lineSequence().flatMap { line ->
        val parts = line.trim().split(':', limit = 3)
        if (parts.size < 2) return@flatMap emptyList()
        parsePlainFeed("${parts[0]}:${parts[1]}", protocol, source).map { it.copy(country = parts.getOrNull(2)?.trim()?.take(40)?.ifEmpty { null }) }
    }.toList()

    /** Checked every hour; "timeout" is how many seconds the proxy took. */
    fun parseMonosansFeed(body: String): List<ProxyCandidate> = JSONArray(body).objects().mapNotNull { entry ->
        val seconds = entry.optDouble("timeout", 99.0)
        candidate(entry.optString("protocol"), entry.optString("host"), entry.optInt("port"), MONOSANS_LABEL, quick = seconds < 2.0)
    }

    /** Says how long a proxy took on average, in milliseconds, and how often it was up, in percent. */
    fun parseProxyScrapeFeed(body: String): List<ProxyCandidate> = JSONObject(body).getJSONArray("proxies").objects().mapNotNull { entry ->
        val quick = entry.optDouble("average_timeout", 9_999.0) < 1_500.0 || entry.optDouble("uptime", 0.0) >= 60.0
        candidate(entry.optString("protocol"), entry.optString("ip"), entry.optInt("port"), PROXYSCRAPE_LABEL, quick)
    }

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull(::optJSONObject)

    private fun candidate(kind: String, host: String, port: Int, source: String, quick: Boolean): ProxyCandidate? {
        val protocol = kind.lowercase(Locale.US)
        if (protocol !in USABLE || !isPublicAddress(host) || port !in 1..65535) return null
        return ProxyCandidate("$protocol://$host:$port", protocol, host, port, anonymity = "unknown", source = source, score = if (quick) QUICK else 1)
    }

    /**
     * Parses an IPLocate plain-text list (`host:port` per line). IPLocate only
     * publishes anonymizing proxies, so entries are labelled "anonymous" rather
     * than claiming the stronger "elite" rating we cannot verify from the list.
     */
    fun parsePlainFeed(
        body: String,
        protocol: String,
        source: String = IPLOCATE_LABEL
    ): List<ProxyCandidate> {
        if (protocol !in USABLE) return emptyList()
        val result = ArrayList<ProxyCandidate>()
        for (rawLine in body.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val separator = line.lastIndexOf(':')
            if (separator <= 0) continue
            val host = line.substring(0, separator).trim()
            val port = line.substring(separator + 1).trim().toIntOrNull() ?: continue
            if (!isPublicAddress(host) || port !in 1..65535) continue
            result.add(
                ProxyCandidate(
                    url = "$protocol://$host:$port",
                    protocol = protocol,
                    host = host,
                    port = port,
                    anonymity = "anonymous",
                    source = source
                )
            )
        }
        return result
    }

    /**
     * Plain public IPv4 addresses only. The lists do contain private ones, and a list must
     * never make the phone connect to its own router or to other devices at home.
     */
    private fun isPublicAddress(host: String): Boolean {
        val parts = host.split('.')
        if (parts.size != 4 || parts.any { it.isEmpty() || it.length > 3 || !it.all(Char::isDigit) }) return false
        val (a, b, c, d) = parts.map(String::toInt)
        if (maxOf(maxOf(a, b), maxOf(c, d)) > 255) return false
        return !(a == 0 || a == 10 || a == 127 || a >= 224 ||
            (a == 100 && b in 64..127) || (a == 169 && b == 254) || (a == 172 && b in 16..31) ||
            (a == 192 && b == 168) || (a == 192 && b == 0) || (a == 198 && b in 18..19))
    }

    companion object {
        const val PROXIFLY_LABEL = "Proxifly"
        const val IPLOCATE_LABEL = "IPLocate"
        const val DATABAY_LABEL = "Databay"
        const val HIDEIP_LABEL = "hideip.me"
        const val OPENPROXY_LABEL = "OpenProxyList"
        const val MONOSANS_LABEL = "Monosans"
        const val PROXYSCRAPE_LABEL = "ProxyScrape"

        private const val MIRROR_AFTER_MS = 2_500L

        /** Score of a proxy that a list calls quick or reliable. */
        const val QUICK = 2
        private val PROTOCOLS = listOf("https", "http", "socks5", "socks4")
        private val USABLE = PROTOCOLS.toSet()
        private const val KEEP_NS = 10L * 60L * 1_000_000_000L

        private class Recent(val fetchedAt: Long, val list: List<ProxyCandidate>)

        private val recent = ConcurrentHashMap<String, Recent>()
    }
}
