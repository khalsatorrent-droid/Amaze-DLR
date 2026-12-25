package com.khalsatorrent.amazedlr.storage

import com.khalsatorrent.amazedlr.browser.SavedPage
import com.khalsatorrent.amazedlr.core.AppSettings
import com.khalsatorrent.amazedlr.core.DownloadItem
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Everything that is worth keeping when the app moves to another phone. Logins are not in it. */
@Serializable
data class Backup(
    val app: String = NAME,
    val version: Int = 1,
    val settings: AppSettings = AppSettings(),
    val downloads: List<DownloadItem> = emptyList(),
    val bookmarks: List<SavedPage> = emptyList(),
    val history: List<SavedPage> = emptyList()
) {
    fun write(): String = json.encodeToString(this)

    companion object {
        const val NAME = "Amaze DLR"
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; coerceInputValues = true }

        /** Null when [text] is something else. */
        fun read(text: String): Backup? = runCatching { json.decodeFromString<Backup>(text) }.getOrNull()?.takeIf { it.app == NAME && '"' in text && "\"settings\"" in text }
    }
}
