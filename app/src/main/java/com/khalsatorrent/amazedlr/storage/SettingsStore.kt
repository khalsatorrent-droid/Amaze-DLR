package com.khalsatorrent.amazedlr.storage

import android.content.Context
import com.khalsatorrent.amazedlr.core.AppSettings
import com.khalsatorrent.amazedlr.core.DownloadList
import com.khalsatorrent.amazedlr.core.ProxyGate
import com.khalsatorrent.amazedlr.core.SwipeAction
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class SettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("amaze_settings", Context.MODE_PRIVATE)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }

    fun load(): AppSettings {
        val raw = prefs.getString(KEY_SETTINGS, null) ?: return AppSettings()
        val decoded = runCatching { json.decodeFromString<AppSettings>(raw) }.getOrDefault(AppSettings())
        val schema = prefs.getInt(KEY_SCHEMA, LEGACY_SCHEMA)
        return sanitize(ProxyGate.migrateLegacy(decoded, schema))
    }

    fun save(settings: AppSettings) {
        prefs.edit()
            .putString(KEY_SETTINGS, json.encodeToString(sanitize(settings)))
            .putInt(KEY_SCHEMA, ProxyGate.SETTINGS_SCHEMA)
            .apply()
    }

    fun sanitize(settings: AppSettings): AppSettings {
        val connections = settings.connections.coerceIn(8, 16)
        val minSpeed = ProxyGate.sanitize(settings.minProxySpeedMbps)
        val scanLimit = (settings.scanLimit.coerceIn(ProxyGate.MIN_SCAN_LIMIT, ProxyGate.MAX_SCAN_LIMIT) / 100) * 100
        val theme = settings.themeMode.takeIf { it == "dark" || it == "light" || it == "system" } ?: "dark"
        return settings.copy(
            connections = connections,
            minProxySpeedMbps = minSpeed,
            scanLimit = scanLimit,
            themeMode = theme,
            maxActive = settings.maxActive.coerceIn(1, 10),
            listSort = DownloadList.Sort.of(settings.listSort).key,
            swipeLeft = SwipeAction.of(settings.swipeLeft, SwipeAction.BOOKMARKS).key,
            swipeRight = SwipeAction.of(settings.swipeRight, SwipeAction.OVERVIEW).key,
            boostLimitMb = settings.boostLimitMb.coerceIn(0, 1_000_000),
            hoursFrom = settings.hoursFrom.coerceIn(0, 1439),
            hoursUntil = settings.hoursUntil.coerceIn(0, 1439),
            speedLimitKb = settings.speedLimitKb.coerceIn(0, 1_000_000)
        )
    }

    companion object {
        private const val KEY_SETTINGS = "settings_json"
        private const val KEY_SCHEMA = "settings_schema"
        private const val LEGACY_SCHEMA = 1
    }
}
