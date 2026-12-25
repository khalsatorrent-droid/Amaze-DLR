package com.khalsatorrent.amazedlr.network

import com.khalsatorrent.amazedlr.browser.HostBlocker
import kotlinx.coroutines.Dispatchers
import okhttp3.Request
import java.io.IOException

/** Fetches the list of ad and tracker hosts (Steven Black's unified hosts, MIT licence). */
object BlockListClient {
    private val urls = listOf(
        "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts",
        "https://cdn.jsdelivr.net/gh/StevenBlack/hosts@master/hosts"
    )

    /** Null when no server could be reached or the answer does not look like the list. */
    suspend fun fetch(): List<String>? {
        for (url in urls) {
            NetworkClients.listClient().newCall(Request.Builder().url(url).build()).executeCancellable(Dispatchers.IO) { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                val body = response.body ?: throw IOException("Empty list")
                body.charStream().useLines { lines -> HostBlocker.parse(lines).toList() }
            }.onSuccess { names -> if (names.size > 1_000) return names }
        }
        return null
    }
}
