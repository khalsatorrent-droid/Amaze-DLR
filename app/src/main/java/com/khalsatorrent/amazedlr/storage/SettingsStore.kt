package com.khalsatorrent.amazedlr.storage

import android.content.Context
import com.khalsatorrent.amazedlr.core.AppSettings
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
        return sanitize(decoded)
    }

    fun save(settings: AppSettings) {
        prefs.edit().putString(KEY_SETTINGS, json.encodeToString(sanitize(settings))).apply()
    }

    fun sanitize(settings: AppSettings): AppSettings {
        val connections = settings.connections.coerceIn(8, 16)
        val minSpeed = (settings.minProxySpeedMbps.coerceIn(1.0, 10.0) * 2.0).toInt() / 2.0
        val scanLimit = (settings.scanLimit.coerceIn(100, 1500) / 100) * 100
        val theme = settings.themeMode.takeIf { it == "dark" || it == "light" || it == "system" } ?: "dark"
        return settings.copy(
            connections = connections,
            minProxySpeedMbps = minSpeed,
            scanLimit = scanLimit,
            themeMode = theme
        )
    }

    companion object {
        private const val KEY_SETTINGS = "settings_json"
    }
}
