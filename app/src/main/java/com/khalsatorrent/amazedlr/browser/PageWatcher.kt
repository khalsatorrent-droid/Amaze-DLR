package com.khalsatorrent.amazedlr.browser

import android.util.Base64
import org.json.JSONObject

/**
 * Reads what the script in assets/browser/page.js reports. It runs in every frame before the
 * page's own scripts, and notices the media that a page and the players embedded in it load,
 * also where the address alone does not tell.
 */
object PageWatcher {
    data class Report(val url: String, val mime: String?, val seconds: Double, val height: Int, val name: String? = null)

    /** Reports come from web pages, so nothing in them is trusted. */
    fun read(message: String): Report? {
        if (message.length > 20_000) return null
        val json = runCatching { JSONObject(message) }.getOrNull() ?: return null
        val url = json.optString("u").takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: return null
        return Report(
            url = url,
            mime = json.optString("m").take(100).ifBlank { null },
            seconds = json.optDouble("d", 0.0).takeIf { it.isFinite() && it in 0.0..1e6 } ?: 0.0,
            height = json.optInt("h", 0).coerceIn(0, 20_000),
            name = json.optString("n").take(200).ifBlank { null }
        )
    }

    /** What the user has tapped while choosing something to hide. */
    fun readPicked(message: String): Picked? {
        if (!message.startsWith("{\"picked\"") || message.length > 2_000) return null
        val json = runCatching { JSONObject(message) }.getOrNull() ?: return null
        val selector = json.optString("picked").takeIf { it.isNotBlank() && it.none { c -> c == '{' || c == '}' } } ?: return null
        return Picked(selector, json.optInt("more") == 1)
    }

    /** Part of a file that the page has made itself, sent after the app asked for it. */
    class Piece(val ticket: String, val name: String, val mime: String, val size: Long, val offset: Long, val data: ByteArray, val failed: Boolean)

    fun readPiece(message: String): Piece? {
        if (!message.startsWith("{\"ticket\"") || message.length > 2_000_000) return null
        val json = runCatching { JSONObject(message) }.getOrNull() ?: return null
        val data = runCatching { Base64.decode(json.optString("data"), Base64.DEFAULT) }.getOrNull() ?: return null
        return Piece(
            json.optString("ticket"), json.optString("name").take(200), json.optString("mime").take(100),
            json.optLong("size"), json.optLong("offset"), data, json.optBoolean("failed")
        )
    }
}
