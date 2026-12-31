package com.khalsatorrent.amazedlr.sites

import android.webkit.CookieManager
import com.khalsatorrent.amazedlr.network.NetworkClients
import com.khalsatorrent.amazedlr.network.withHeaders
import java.io.IOException
import okhttp3.Request

/** Small helpers to read pages of a site, with the login the browser has there. */
internal object SiteWeb {
    const val AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"

    class Page(val code: Int, val address: String, val text: String, val type: String, val name: String?, val bytes: Long)

    fun cookies(url: String): String? = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()?.ifBlank { null }

    fun headers(url: String, referer: String? = null): Map<String, String> = buildMap {
        put("User-Agent", AGENT)
        referer?.let { put("Referer", it) }
        cookies(url)?.let { put("Cookie", it) }
    }

    /** Reads at most [limit] characters, so that asking for a file does not load it. */
    fun get(url: String, headers: Map<String, String> = headers(url), limit: Int = 4_000_000): Page {
        val request = Request.Builder().url(url).withHeaders(url, headers).build()
        return NetworkClients.listClient().newCall(request).execute().use { response ->
            val body = response.body ?: throw IOException("Empty page")
            val type = response.header("Content-Type").orEmpty().lowercase()
            val name = com.khalsatorrent.amazedlr.core.Format.parseContentDisposition(response.header("Content-Disposition"))
            val text = if (name != null) "" else body.charStream().let { reader ->
                val out = StringBuilder()
                val buffer = CharArray(16_384)
                while (out.length < limit) {
                    val read = reader.read(buffer)
                    if (read < 0) break
                    out.appendRange(buffer, 0, read)
                }
                out.toString()
            }
            Page(response.code, response.request.url.toString(), text, type, name, body.contentLength())
        }
    }

    fun bytes(url: String, limit: Long = 20_000_000L, headers: Map<String, String> = headers(url)): ByteArray {
        val request = Request.Builder().url(url).withHeaders(url, headers).build()
        return NetworkClients.listClient().newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw com.khalsatorrent.amazedlr.stream.StreamRefused("The server did not hand out this file (${response.code})")
            val body = response.body ?: throw IOException("Empty file")
            // Many servers do not tell the size, so it is also counted while it arrives.
            val source = body.source()
            if (body.contentLength() > limit || source.request(limit + 1)) throw com.khalsatorrent.amazedlr.stream.StreamRefused("This file is too large")
            source.readByteArray()
        }
    }

    fun unescape(text: String): String = Regex("""&(?:#(\d+)|#x([0-9a-fA-F]+)|(amp|lt|gt|quot|apos|nbsp));""").replace(text) { match ->
        val (number, hex, name) = match.destructured
        when {
            number.isNotEmpty() -> String(Character.toChars(number.toInt()))
            hex.isNotEmpty() -> String(Character.toChars(hex.toInt(16)))
            else -> mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ").getValue(name)
        }
    }
}
