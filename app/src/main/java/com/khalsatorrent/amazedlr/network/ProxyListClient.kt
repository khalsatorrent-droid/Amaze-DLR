package com.khalsatorrent.amazedlr.network

import com.khalsatorrent.amazedlr.core.Links
import com.khalsatorrent.amazedlr.core.ProxyCandidate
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
 * Pulls the live Proxifly free-proxy feeds and turns them into a prioritized,
 * de-duplicated candidate queue. We only use protocols OkHttp can tunnel through:
 * HTTP (CONNECT), SOCKS5 and SOCKS4. TLS-to-proxy (`https://` entries) is skipped
 * because OkHttp does not support HTTPS proxies.
 */
class ProxyListClient(
    private val client: OkHttpClient = NetworkClients.listClient()
) {
    suspend fun fetchAll(targetIsHttps: Boolean, seed: Long = System.nanoTime()): List<ProxyCandidate> = coroutineScope {
        val protocols = listOf("http", "socks5", "socks4")
        val lists = protocols.map { protocol ->
            async(Dispatchers.IO) {
                runCatching { fetchProtocol(protocol) }.getOrDefault(emptyList())
            }
        }.awaitAll()
        buildCandidates(lists, targetIsHttps, seed)
    }

    private fun fetchProtocol(protocol: String): List<ProxyCandidate> {
        val urls = listOf(
            "https://raw.githubusercontent.com/proxifly/free-proxy-list/main/proxies/protocols/$protocol/data.json",
            "https://cdn.jsdelivr.net/gh/proxifly/free-proxy-list@main/proxies/protocols/$protocol/data.json"
        )
        var lastError: Exception? = null
        for (url in urls) {
            try {
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", NetworkClients.USER_AGENT)
                    .header("Accept", "application/json")
                    .build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) error("HTTP ${response.code}")
                    val body = response.body?.string() ?: error("Empty proxy feed")
                    return parseFeed(body)
                }
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("Unable to fetch $protocol proxies")
    }

    private fun parseFeed(body: String): List<ProxyCandidate> {
        val array = JSONArray(body)
        val result = ArrayList<ProxyCandidate>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val protocol = obj.optString("protocol").lowercase(Locale.US)
            if (protocol != "http" && protocol != "socks5" && protocol != "socks4") continue
            val host = obj.optString("ip").ifBlank { obj.optString("host") }
            val port = obj.optInt("port", 0)
            if (host.isBlank() || port !in 1..65535) continue
            val geo = obj.optJSONObject("geolocation")
            val country = geo?.optString("country")?.takeIf { it.isNotBlank() && it != "Unknown" }
            val city = geo?.optString("city")?.takeIf { it.isNotBlank() && it != "Unknown" }
            val anonymity = obj.optString("anonymity").ifBlank { "unknown" }.lowercase(Locale.US)
            val proxyUrl = obj.optString("proxy").ifBlank { "$protocol://$host:$port" }
            result.add(
                ProxyCandidate(
                    url = proxyUrl,
                    protocol = protocol,
                    host = host,
                    port = port,
                    country = country,
                    city = city,
                    anonymity = anonymity,
                    https = obj.optBoolean("https", false),
                    score = obj.optInt("score", 1)
                )
            )
        }
        return result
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
        const val SOURCE_URL = Links.PROXIFLY_SOURCE
        const val SOURCE_LABEL = "Proxifly free-proxy-list"
    }
}
