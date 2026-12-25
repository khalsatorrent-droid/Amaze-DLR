package com.khalsatorrent.amazedlr.storage

import android.content.Context
import com.khalsatorrent.amazedlr.core.ProxyCandidate
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Persistence only: stores the warm proxy pool JSON on internal app storage.
 * Freshness, merge policy and selection stay in the scheduling layer.
 */
class ProxyPoolStore(context: Context) {
    private val file = File(context.applicationContext.filesDir, "proxy_pool.json")
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }

    @Synchronized
    fun load(): List<ProxyCandidate> {
        if (!file.exists()) return emptyList()
        return runCatching {
            json.decodeFromString<List<ProxyCandidate>>(file.readText())
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun save(pool: List<ProxyCandidate>) {
        runCatching {
            val tmp = File(file.parentFile, "proxy_pool.json.tmp")
            tmp.writeText(json.encodeToString(pool))
            if (file.exists()) file.delete()
            if (!tmp.renameTo(file)) {
                file.writeText(tmp.readText())
                tmp.delete()
            }
        }
    }
}
