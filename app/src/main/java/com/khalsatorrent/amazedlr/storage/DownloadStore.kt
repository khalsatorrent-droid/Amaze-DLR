package com.khalsatorrent.amazedlr.storage

import android.content.Context
import com.khalsatorrent.amazedlr.core.DownloadItem
import com.khalsatorrent.amazedlr.core.DownloadStatus
import com.khalsatorrent.amazedlr.core.Format
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

class DownloadStore(context: Context) {
    private val file = File(context.applicationContext.filesDir, "downloads.json")
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }

    @Synchronized
    fun load(): List<DownloadItem> {
        if (!file.exists()) return emptyList()
        val decoded = runCatching {
            json.decodeFromString<List<DownloadItem>>(file.readText())
        }.getOrDefault(emptyList())
        return decoded.map { sanitize(it) }
    }

    @Synchronized
    fun save(items: List<DownloadItem>) {
        runCatching {
            val tmp = File(file.parentFile, "downloads.json.tmp")
            tmp.writeText(json.encodeToString(items))
            if (file.exists()) file.delete()
            if (!tmp.renameTo(file)) {
                file.writeText(tmp.readText())
                tmp.delete()
            }
        }
    }

    private fun sanitize(item: DownloadItem): DownloadItem {
        val chunks = item.completedChunks.distinct().sorted()
        val totalChunks = if (item.totalChunks > 0) item.totalChunks else Format.chunkCount(item.totalBytes, item.chunkSize)
        val completedBytes = if (item.multipart && item.chunkSize > 0 && item.totalBytes > 0) {
            Format.completedBytes(chunks, item.chunkSize, item.totalBytes)
        } else {
            item.downloadedBytes
        }
        val status = if (item.status.isActive) DownloadStatus.PAUSED else item.status
        val downloaded = when (status) {
            DownloadStatus.COMPLETED -> if (item.totalBytes > 0) item.totalBytes else item.downloadedBytes
            DownloadStatus.PAUSED -> if (item.multipart) completedBytes else item.downloadedBytes
            else -> item.downloadedBytes
        }
        return item.copy(
            status = status,
            completedChunks = chunks,
            totalChunks = totalChunks,
            downloadedBytes = downloaded,
            speedBps = 0L,
            lanes = item.lanes.map { it.copy(speedBps = 0L, alive = true) },
            statusMessage = if (item.status.isActive) "Interrupted — tap resume to continue" else item.statusMessage,
            error = if (item.status.isActive) null else item.error
        )
    }
}
