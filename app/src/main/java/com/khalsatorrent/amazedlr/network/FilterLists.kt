package com.khalsatorrent.amazedlr.network

import kotlinx.coroutines.Dispatchers
import okhttp3.Request
import java.io.File
import java.io.IOException

/**
 * Fetches the filter lists that uBlock Origin uses: its own lists, EasyList and EasyPrivacy
 * (all GPL-3.0). They are only downloaded, not part of the app.
 */
object FilterLists {
    private val servers = listOf("https://ublockorigin.github.io/uAssets/", "https://cdn.jsdelivr.net/gh/uBlockOrigin/uAssetsCDN@main/")

    private val always = listOf(
        "filters/filters.min.txt", "filters/privacy.min.txt", "filters/badware.min.txt", "filters/quick-fixes.min.txt", "filters/unbreak.min.txt",
        "thirdparties/easylist.txt", "thirdparties/easyprivacy.txt"
    )
    private val cookieNotices = listOf("thirdparties/easylist-cookies.txt", "filters/annoyances-cookies.txt")

    fun wanted(withCookieNotices: Boolean): List<String> = if (withCookieNotices) always + cookieNotices else always

    /** Lists of who counts visitors, as opposed to who shows ads. */
    fun isAboutTrackers(list: String): Boolean = list.endsWith("easyprivacy.txt") || list.endsWith("privacy.min.txt")

    fun fileOf(folder: File, list: String) = File(folder, list.substringAfterLast('/'))

    /** Puts [list] into [folder]. False when no server had it; the file from before then stays. */
    suspend fun fetch(list: String, folder: File): Boolean {
        val file = fileOf(folder, list)
        for (server in servers) {
            NetworkClients.listClient().newCall(Request.Builder().url(server + list).build()).executeCancellable(Dispatchers.IO) { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                val body = response.body ?: throw IOException("Empty list")
                val next = File(folder, file.name + ".tmp")
                next.outputStream().use { out -> body.byteStream().copyTo(out) }
                // A login page of some Wi-Fi is not a list.
                val start = next.bufferedReader().use { reader -> CharArray(20).let { String(it, 0, reader.read(it).coerceAtLeast(0)) } }
                if (next.length() < 10_000 || !(start.startsWith("!") || start.startsWith("[Adblock"))) {
                    next.delete()
                    throw IOException("Not a list")
                }
                if (!next.renameTo(file)) {
                    file.delete()
                    if (!next.renameTo(file)) throw IOException("The list could not be stored")
                }
            }.onSuccess { return true }
        }
        return false
    }
}
