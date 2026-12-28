package com.khalsatorrent.amazedlr.storage

import android.content.Context
import com.khalsatorrent.amazedlr.core.DownloadItem
import com.khalsatorrent.amazedlr.core.DownloadStatus
import com.khalsatorrent.amazedlr.core.Format
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.decodeFromJsonElement
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * The list of downloads in a file. The app can be ended at any moment, so the file is
 * replaced in one step and never missing or half written, and what cannot be read is kept.
 */
class DownloadStore(folder: File) {
    constructor(context: Context) : this(context.applicationContext.filesDir)

    private val file = File(folder, "downloads.json")

    /** Versions before 1.10 deleted the file before this one took its place. */
    private val next = File(folder, "downloads.json.tmp")
    private val unreadable = File(folder, "downloads.unreadable.json")
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
        coerceInputValues = true
    }

    /** False when there was a list that could not be read completely. Files of unknown downloads must stay then. */
    @Volatile
    var complete = true
        private set

    @Synchronized
    fun load(): List<DownloadItem> {
        val found = listOf(file, next).filter { it.isFile && it.length() > 0L }
        if (found.isEmpty()) return emptyList()
        for (source in found) {
            val list = read(source)
            if (list == null) complete = false
            if (!complete) keepCopy(source)
            if (list != null) return list.map(::sanitize)
        }
        return emptyList()
    }

    /** One damaged entry does not take the others with it. */
    private fun read(source: File): List<DownloadItem>? {
        val entries = runCatching { json.parseToJsonElement(source.readText()) as JsonArray }.getOrNull() ?: return null
        val items = entries.mapNotNull { entry -> runCatching { json.decodeFromJsonElement<DownloadItem>(entry) }.getOrNull() }
        if (items.size < entries.size) complete = false
        return items
    }

    /** The first one is the newest, so a second one does not replace it. */
    private fun keepCopy(source: File) {
        if (source == file || !file.isFile) runCatching { source.copyTo(unreadable, overwrite = true) }
    }

    /** Returns whether the list is safe on the storage. The old one stays when it is not. */
    @Synchronized
    fun save(items: List<DownloadItem>): Boolean = runCatching {
        FileOutputStream(next).use { out ->
            out.write(json.encodeToString(items).toByteArray())
            out.fd.sync()
        }
        Files.move(next.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }.isSuccess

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
