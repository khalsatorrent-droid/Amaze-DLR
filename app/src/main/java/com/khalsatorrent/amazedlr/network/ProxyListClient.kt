package com.khalsatorrent.amazedlr.network

import com.khalsatorrent.amazedlr.core.ProxyCandidate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.util.Locale
import java.util.Random

/**
 * Pulls the live Proxifly and IPLocate free-proxy feeds and turns them into a
 * prioritized, de-duplicated candidate queue. We only use protocols OkHttp can
 * tunnel through: HTTP (CONNECT), SOCKS5 and SOCKS4. TLS-to-proxy (`https://`
 * entries) are skipped because OkHttp does not support HTTPS proxies.
 *
 * - Proxifly: JSON feeds with protocol, host, port, anonymity, score and geo.
 * - IPLocate: plain-text `host:port` lists refreshed every 30 minutes. Its
 *   HTTPS-proxy list is deliberately not fetched because OkHttp cannot use it.
 */
class ProxyListClient(
    private val client: OkHttpClient = NetworkClients.listClient()
) {
    suspend fun fetchAll(targetIsHttps: Boolean, seed: Long = System.nanoTime()): List<ProxyCandidate> = coroutineScope {
        val protocols = listOf("http", "socks5", "socks4")
        val requests = protocols.flatMap { protocol ->
            listOf(
                async(Dispatchers.IO) { fetchSafely { fetchProxifly(protocol) } },
                async(Dispatchers.IO) { fetchSafely { fetchIpLocate(protocol) } }
            )
        }
        val outcomes = requests.awaitAll()
        if (outcomes.all { it.isFailure }) {
            throw outcomes.firstNotNullOfOrNull { it.exceptionOrNull() }
                ?: IllegalStateException("Unable to fetch proxy feeds")
        }
        buildCandidates(outcomes.mapNotNull { it.getOrNull() }, targetIsHttps, seed)
    }

    private fun fetchSafely(block: () -> List<ProxyCandidate>): Result<List<ProxyCandidate>> =
        try {
            Result.success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

    private fun fetchProxifly(protocol: String): List<ProxyCandidate> = fetchFeed(
        urls = listOf(
            "https://raw.githubusercontent.com/proxifly/free-proxy-list/main/proxies/protocols/$protocol/data.json",
            "https://cdn.jsdelivr.net/gh/proxifly/free-proxy-list@main/proxies/protocols/$protocol/data.json"
        ),
        accept = "application/json"
    ) { body -> parseProxiflyFeed(body) }

    private fun fetchIpLocate(protocol: String): List<ProxyCandidate> = fetchFeed(
        urls = listOf(
            "https://raw.githubusercontent.com/iplocate/free-proxy-list/main/protocols/$protocol.txt",
            "https://cdn.jsdelivr.net/gh/iplocate/free-proxy-list@main/protocols/$protocol.txt"
        ),
        accept = "text/plain"
    ) { body -> parsePlainFeed(body, protocol) }

    private fun fetchFeed(
        urls: List<String>,
        accept: String,
        parse: (String) -> List<ProxyCandidate>
    ): List<ProxyCandidate> {
        var lastError: Exception? = null
        for (url in urls) {
            try {
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", NetworkClients.USER_AGENT)
                    .header("Accept", accept)
                    .build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) error("HTTP ${response.code}")
                    val body = response.body?.string() ?: error("Empty proxy feed")
                    return parse(body)
                }
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("Unable to fetch proxy feed")
    }

    /** Parses a Proxifly `data.json` feed. */
    fun parseProxiflyFeed(body: String): List<ProxyCandidate> {
        val array = JSONArray(body)
        val result = ArrayList<ProxyCandidate>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val protocol = obj.optString("protocol").lowercase(Locale.US)
            if (protocol != "http" && protocol != "socks5" && protocol != "socks4") continue
            val host = obj.optString("ip").ifBlank { obj.optString("host") }.trim()
            val port = obj.optInt("port", 0)
            if (host.isBlank() || port !in 1..65535) continue
            val proxyUrl = obj.optString("proxy").ifBlank { "$protocol://$host:$port" }
            if (proxyUrl.startsWith("https://", ignoreCase = true)) continue
            val geo = obj.optJSONObject("geolocation")
            val country = geo?.optString("country")?.takeIf { it.isNotBlank() && it != "Unknown" }
            val city = geo?.optString("city")?.takeIf { it.isNotBlank() && it != "Unknown" }
            val anonymity = obj.optString("anonymity").ifBlank { "unknown" }.lowercase(Locale.US)
            result.add(
                ProxyCandidate(
                    url = proxyUrl,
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
        if (protocol != "http" && protocol != "socks5" && protocol != "socks4") return emptyList()
        val result = ArrayList<ProxyCandidate>()
        for (rawLine in body.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val separator = line.lastIndexOf(':')
            if (separator <= 0) continue
            val host = line.substring(0, separator).trim()
            val port = line.substring(separator + 1).trim().toIntOrNull() ?: continue
            if (!isPlausibleHost(host) || port !in 1..65535) continue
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

    private fun isPlausibleHost(host: String): Boolean {
        if (host.isEmpty() || host.length > 253) return false
        if (host.any { it.isWhitespace() || it == '/' || it == '@' }) return false
        if (host.startsWith("[") && host.endsWith("]")) return host.length > 2
        val parts = host.split('.')
        return parts.size == 4 && parts.all { part ->
            part.isNotEmpty() && part.length <= 3 && part.all(Char::isDigit) && part.toInt() in 0..255
        }
    }

    fun buildCandidates(
        lists: List<List<ProxyCandidate>>,
        targetIsHttps: Boolean,
        seed: Long = System.nanoTime()
    ): List<ProxyCandidate> {
        val seen = HashSet<String>()
        val all = ArrayList<ProxyCandidate>()
        for (list in lists) {
            for (candidate in list) {
                val key = "${candidate.host}:${candidate.port}"
                if (seen.add(key)) all.add(candidate)
            }
        }
        val random = Random(seed)
        val socks5 = all.filter { it.protocol == "socks5" }.shuffled(random)
        val httpElite = all.filter { it.protocol == "http" && it.anonymity == "elite" }.shuffled(random)
        val httpOther = all.filter { it.protocol == "http" && it.anonymity != "elite" }.shuffled(random)
        val socks4 = all.filter { it.protocol == "socks4" }.shuffled(random)
        val ordered = if (targetIsHttps) {
            listOf(socks5, httpElite, httpOther, socks4)
        } else {
            listOf(httpElite, httpOther, socks5, socks4)
        }
        return ordered.flatten()
    }

    companion object {
        const val PROXIFLY_LABEL = "Proxifly"
        const val IPLOCATE_LABEL = "IPLocate"
        const val SOURCE_LABEL = "Proxifly + IPLocate free-proxy-lists"
    }
}
