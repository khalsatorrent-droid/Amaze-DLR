package com.khalsatorrent.amazedlr.browser

import android.content.Context
import java.io.File
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class SavedPage(
    val url: String,
    val title: String,
    val at: Long = System.currentTimeMillis(),
    /** For bookmarks; empty when it is in none. */
    val folder: String = ""
)

@Serializable
data class BrowserData(
    val bookmarks: List<SavedPage> = emptyList(),
    val history: List<SavedPage> = emptyList(),
    val tabs: List<SavedPage> = emptyList(),
    val currentTab: Int = 0,
    /** Sites where ads are allowed. */
    val adsAllowed: Set<String> = emptySet(),
    /** What the user chose to hide, by site. */
    val hidden: Map<String, List<String>> = emptyMap(),
    /** When the filter lists were last fetched. */
    val blockListAt: Long = 0L
)

/** Bookmarks, history and open tabs, in private app storage. Private tabs never get here. */
class BrowserStore(context: Context) {
    private val dir = File(context.applicationContext.filesDir, "browser").apply { mkdirs() }
    private val file = File(dir, "browser.json")

    val icons = IconStore(File(dir, "icons"))

    /** Where the filter lists are. */
    val lists = File(dir, "lists").apply { mkdirs() }

    init {
        File(dir, "blocklist.txt").delete() // from before version 1.11
    }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "amaze-browser-store").apply { isDaemon = true } }

    private val _data = MutableStateFlow(
        runCatching { json.decodeFromString<BrowserData>(file.readText()) }.getOrDefault(BrowserData())
    )
    val data: StateFlow<BrowserData> = _data

    fun change(transform: (BrowserData) -> BrowserData) {
        _data.update(transform)
        writer.execute {
            runCatching {
                val next = File(dir, "browser.json.tmp")
                next.writeText(json.encodeToString(_data.value))
                if (!next.renameTo(file)) {
                    file.delete()
                    next.renameTo(file)
                }
            }
        }
    }

    fun visited(url: String, title: String) = change { data ->
        val rest = data.history.filterNot { it.url == url }
        data.copy(history = (listOf(SavedPage(url, title)) + rest).take(MAX_HISTORY))
    }

    fun toggleBookmark(url: String, title: String, folder: String = ""): Boolean {
        val exists = data.value.bookmarks.any { it.url == url }
        change { data ->
            data.copy(bookmarks = if (exists) data.bookmarks.filterNot { it.url == url } else data.bookmarks + SavedPage(url, title.ifBlank { WebAddress.pretty(url) }, folder = folder))
        }
        return !exists
    }

    private companion object {
        const val MAX_HISTORY = 1_000
    }
}
