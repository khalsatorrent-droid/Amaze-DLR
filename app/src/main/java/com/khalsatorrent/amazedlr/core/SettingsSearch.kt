package com.khalsatorrent.amazedlr.core

/** One card in Settings. The screen decides how each one is drawn; this enum only names them. */
enum class SettingsSection {
    CONNECTIONS,
    SPEED_GATE,
    SCAN_DEPTH,
    LANE_BEHAVIOR,
    BOOST,
    DOWNLOAD_HOURS,
    CONCURRENT_DOWNLOADS,
    SAVING_AND_LINKS,
    APPEARANCE,
    HIDDEN_DOWNLOADS,
    BACKUP,
    LOG,
    ABOUT
}

/**
 * Plain keyword search over the Settings cards.
 *
 * Every word in the query must appear in a card's keywords, so "proxy speed" narrows to the
 * speed gate. Group names are keywords too: "privacy" finds the hidden, backup and log cards.
 * Proxy tuning cards only appear while Use proxies is on, because they do nothing when it is off.
 */
object SettingsSearch {
    private val proxyOnly = setOf(
        SettingsSection.SPEED_GATE,
        SettingsSection.SCAN_DEPTH,
        SettingsSection.LANE_BEHAVIOR
    )

    private val keywords: Map<SettingsSection, List<String>> = mapOf(
        SettingsSection.CONNECTIONS to listOf(
            "lanes and proxies", "parallel lanes", "connections per download", "lanes",
            "use proxies", "proxy", "proxies", "direct connections", "speed"
        ),
        SettingsSection.SPEED_GATE to listOf(
            "lanes and proxies", "proxy", "proxies", "lanes", "proxy speed gate",
            "minimum proxy throughput", "speed gate", "throughput", "range", "speed test"
        ),
        SettingsSection.SCAN_DEPTH to listOf(
            "lanes and proxies", "proxy", "proxies", "lanes", "candidates per scan",
            "scan depth", "proxy lists", "scan", "candidates"
        ),
        SettingsSection.LANE_BEHAVIOR to listOf(
            "lanes and proxies", "proxy", "proxies", "lanes", "lane behavior",
            "direct fallback", "fallback lanes", "proxies only", "proxies-only"
        ),
        SettingsSection.BOOST to listOf(
            "network and boost", "network", "boost", "mobile data", "wi-fi and mobile",
            "wifi and mobile", "unlimited", "no cap", "data limit", "data cap", "data usage",
            "limit resets", "per day", "per month", "battery saver", "power saving mode"
        ),
        SettingsSection.DOWNLOAD_HOURS to listOf(
            "network and boost", "network", "when downloads run", "wi-fi only", "wifi only",
            "mobile data", "only while charging", "charging", "download hours", "hours", "schedule"
        ),
        SettingsSection.CONCURRENT_DOWNLOADS to listOf(
            "downloads", "at the same time", "max active", "speed limit", "bandwidth",
            "try again automatically", "auto retry", "retry"
        ),
        SettingsSection.SAVING_AND_LINKS to listOf(
            "downloads", "saving and links", "save to", "folder", "choose folder",
            "use downloads", "offer copied links", "clipboard", "sort into folders", "sort folders"
        ),
        SettingsSection.APPEARANCE to listOf("appearance", "theme", "dark", "light", "system", "look"),
        SettingsSection.HIDDEN_DOWNLOADS to listOf(
            "privacy and data", "privacy", "hidden downloads", "hidden", "private", "screen lock", "lock"
        ),
        SettingsSection.BACKUP to listOf("privacy and data", "privacy", "backup", "restore", "save backup"),
        SettingsSection.LOG to listOf(
            "privacy and data", "privacy", "log", "keep a log", "share log", "clear log", "diagnostics"
        ),
        SettingsSection.ABOUT to listOf(
            "about", "version", "update", "updates", "github", "license", "project repo",
            "free lists", "yt-dlp", "video reader", "reset", "defaults"
        )
    )

    private val allSections: List<SettingsSection> = SettingsSection.entries

    fun visibleSections(query: String, useProxies: Boolean): Set<SettingsSection> {
        val tokens = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }
        return allSections.filter { section ->
            if (!useProxies && section in proxyOnly) return@filter false
            if (tokens.isEmpty()) return@filter true
            val haystack = keywords.getValue(section).joinToString(" ").lowercase()
            tokens.all { haystack.contains(it) }
        }.toSet()
    }
}
