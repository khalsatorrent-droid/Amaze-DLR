package com.khalsatorrent.amazedlr.network

import com.khalsatorrent.amazedlr.core.ProxyCandidate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Pulls the live Proxifly and IPLocate free-proxy feeds. [CandidateQueue] decides
 * the order they are tried in. All four kinds are used: HTTP (CONNECT), HTTPS (the
 * same, reached over TLS, see [TlsProxySocketFactory]), SOCKS5 and SOCKS4.
 *
 * - Proxifly: JSON feeds with protocol, host, port, anonymity, score and geo.
 * - IPLocate: plain-text `host:port` lists refreshed every 30 minutes.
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
        val outcomes = PROTOCOLS.flatMap { protocol ->
            listOf<Pair<String, suspend () -> List<ProxyCandidate>>>(
                "$PROXIFLY_LABEL/$protocol" to { fetchProxifly(protocol) },
                "$IPLOCATE_LABEL/$protocol" to { fetchIpLocate(protocol) }
            )
        }.map { (key, fetch) ->
            async {
                try {
                    val list = recentOr(key, fetch)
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

    private suspend fun fetchProxifly(protocol: String): List<ProxyCandidate> = fetchFeed(
        urls = listOf(
            "https://raw.githubusercontent.com/proxifly/free-proxy-list/main/proxies/protocols/$protocol/data.json",
            "https://cdn.jsdelivr.net/gh/proxifly/free-proxy-list@main/proxies/protocols/$protocol/data.json"
        ),
        accept = "application/json"
    ) { body -> parseProxiflyFeed(body) }

    private suspend fun fetchIpLocate(protocol: String): List<ProxyCandidate> = fetchFeed(
        urls = listOf(
            "https://raw.githubusercontent.com/iplocate/free-proxy-list/main/protocols/$protocol.txt",
            "https://cdn.jsdelivr.net/gh/iplocate/free-proxy-list@main/protocols/$protocol.txt"
        ),
        accept = "text/plain"
    ) { body -> parsePlainFeed(body, protocol) }

    private suspend fun fetchFeed(
        urls: List<String>,
        accept: String,
        parse: (String) -> List<ProxyCandidate>
    ): List<ProxyCandidate> {
        var lastError: Throwable? = null
        for (url in urls) {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", NetworkClients.USER_AGENT)
                .header("Accept", accept)
                .build()
            client.newCall(request).executeCancellable(Dispatchers.IO) { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                parse(response.body?.string() ?: throw IOException("Empty proxy feed"))
            }.onSuccess { return it }.onFailure { lastError = it }
        }
        throw IOException(lastError?.message ?: "Unable to fetch proxy feed", lastError)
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
        private val PROTOCOLS = listOf("https", "http", "socks5", "socks4")
        private val USABLE = PROTOCOLS.toSet()
        private const val KEEP_NS = 10L * 60L * 1_000_000_000L

        private class Recent(val fetchedAt: Long, val list: List<ProxyCandidate>)

        private val recent = ConcurrentHashMap<String, Recent>()
    }
}
