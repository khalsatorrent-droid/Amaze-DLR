package com.khalsatorrent.amazedlr.storage

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.system.Os
import androidx.core.content.FileProvider
import com.khalsatorrent.amazedlr.core.DownloadItem
import com.khalsatorrent.amazedlr.core.Format
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Storage-side write handle. The scheduler only sees positional writes, truncate
 * and finalize/delete operations; the underlying FileChannel, MediaStore file
 * descriptor and legacy RandomAccessFile never leak out of the storage layer.
 */
class StorageHandle internal constructor(
    private val channel: FileChannel,
    val uri: String?,
    val localPath: String?,
    private val closeables: List<Closeable>,
    private val onFinalize: () -> Unit,
    private val onDelete: () -> Unit
) : Closeable {
    private val closed = AtomicBoolean(false)
    private val finalized = AtomicBoolean(false)
    private val deleted = AtomicBoolean(false)

    /** Changes the received bytes at a position of the file before they are stored, for encrypted files. */
    @Volatile
    var transform: ((ByteBuffer, Long) -> ByteBuffer)? = null

    /** Positional write. Returns the number of bytes written, or -1 if closed. */
    fun writeAt(buffer: ByteBuffer, position: Long): Int {
        val change = transform ?: return channel.write(buffer, position)
        val written = channel.write(change(buffer, position), position)
        if (written > 0) buffer.position(buffer.position() + written)
        return written
    }

    fun truncate(size: Long) {
        channel.truncate(size)
    }

    fun finalizeFile() {
        if (finalized.compareAndSet(false, true)) {
            close()
            runCatching { onFinalize() }
        }
    }

    fun deleteFile() {
        if (deleted.compareAndSet(false, true)) {
            close()
            runCatching { onDelete() }
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            closeables.asReversed().forEach { runCatching { it.close() } }
        }
    }
}

/**
 * Storage boundary for downloaded files. Writes go directly into the final
 * destination file using positional writes: Android 10+ uses MediaStore
 * Downloads (public Downloads/AmazeDLR) with IS_PENDING while in flight, and
 * Android 8-9 uses the app's external Downloads directory, which needs no
 * storage permission.
 */
class StorageManager(
    context: Context,
    /** Whether files are sorted into folders by kind. */
    private val sorted: () -> Boolean = { false }
) {
    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver

    fun open(item: DownloadItem, totalBytes: Long): StorageHandle {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            openMediaStore(item, totalBytes)
        } else {
            openLegacy(item, totalBytes)
        }
    }

    fun deletePartial(item: DownloadItem) {
        if (item.stream) runCatching { streamFolder(item).deleteRecursively() }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !item.storageUri.isNullOrBlank()) {
            runCatching { resolver.delete(Uri.parse(item.storageUri), null, null) }
        }
        if (!item.localPath.isNullOrBlank()) {
            runCatching { File(item.localPath).delete() }
        }
    }

    /** Renames the file and returns its new path or address, or null when that is not possible. */
    fun rename(item: DownloadItem, name: String): DownloadItem? = runCatching {
        if (!item.storageUri.isNullOrBlank()) {
            val values = ContentValues().apply { put(MediaStore.Downloads.DISPLAY_NAME, name) }
            if (resolver.update(Uri.parse(item.storageUri), values, null, null) > 0) item.copy(fileName = name) else null
        } else {
            val from = File(item.localPath ?: return item.copy(fileName = name))
            val to = uniqueLegacyFile(from.parentFile!!, name)
            if (from.renameTo(to)) item.copy(fileName = to.name, localPath = to.absolutePath) else null
        }
    }.getOrNull()

    fun read(item: DownloadItem): java.io.InputStream? = contentUri(item)?.let { uri ->
        if (item.storageUri.isNullOrBlank()) item.localPath?.let { File(it).inputStream() } else resolver.openInputStream(uri)
    }

    /** Where the parts of a stream are collected. */
    fun streamFolder(item: DownloadItem): File = File(appContext.externalCacheDir ?: appContext.cacheDir, "streams/${item.id}")

    fun contentUri(item: DownloadItem): Uri? {
        if (!item.storageUri.isNullOrBlank()) return Uri.parse(item.storageUri)
        val path = item.localPath ?: return null
        return runCatching {
            FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", File(path))
        }.getOrNull()
    }

    private fun openMediaStore(item: DownloadItem, totalBytes: Long): StorageHandle {
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val relativePath = Environment.DIRECTORY_DOWNLOADS + "/" + Format.folderFor(item.fileName, sorted())

        // Resume an existing pending MediaStore entry when possible.
        val existingUri = item.storageUri?.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
        if (existingUri != null) {
            val resumed = runCatching { openMediaStoreHandle(existingUri, totalBytes) }.getOrNull()
            if (resumed != null) return resumed
        }

        val displayName = uniqueMediaStoreName(item.fileName, relativePath)
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, displayName)
            put(MediaStore.Downloads.MIME_TYPE, item.mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: throw IOException("Could not create a file in Downloads")
        return try {
            openMediaStoreHandle(uri, totalBytes)
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw IOException("Could not open the destination file: ${e.message}", e)
        }
    }

    private fun openMediaStoreHandle(uri: Uri, totalBytes: Long): StorageHandle {
        val pfd = resolver.openFileDescriptor(uri, "rw") ?: throw IOException("Destination is not writable")
        val fos = FileOutputStream(pfd.fileDescriptor)
        val channel = fos.channel
        if (totalBytes > 0L) {
            runCatching { Os.ftruncate(pfd.fileDescriptor, totalBytes) }
        }
        return StorageHandle(
            channel = channel,
            uri = uri.toString(),
            localPath = null,
            closeables = listOf(channel, fos, pfd),
            onFinalize = {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }
                resolver.update(uri, values, null, null)
            },
            onDelete = {
                resolver.delete(uri, null, null)
            }
        )
    }

    private fun uniqueMediaStoreName(name: String, relativePath: String): String {
        val base = name.substringBeforeLast('.', name)
        val ext = if (name.contains('.')) "." + name.substringAfterLast('.') else ""
        var candidate = name
        var index = 1
        while (index < 500 && mediaStoreNameExists(candidate, relativePath)) {
            candidate = "$base ($index)$ext"
            index++
        }
        return candidate
    }

    private fun mediaStoreNameExists(name: String, relativePath: String): Boolean {
        val projection = arrayOf(MediaStore.Downloads._ID)
        val selection = "${MediaStore.Downloads.DISPLAY_NAME} = ? AND ${MediaStore.Downloads.RELATIVE_PATH} = ?"
        return runCatching {
            resolver.query(
                MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                projection,
                selection,
                arrayOf(name, relativePath),
                null
            )?.use { it.moveToFirst() } ?: false
        }.getOrDefault(false)
    }

    private fun openLegacy(item: DownloadItem, totalBytes: Long): StorageHandle {
        val baseDir = appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(appContext.filesDir, "downloads")
        val dir = File(baseDir, Format.folderFor(item.fileName, sorted()))
        if (!dir.exists() && !dir.mkdirs()) throw IOException("Could not create download directory")

        val existing = item.localPath?.let { File(it) }?.takeIf { it.exists() }
        val file = existing ?: uniqueLegacyFile(dir, item.fileName)
        val raf = RandomAccessFile(file, "rw")
        if (totalBytes > 0L) {
            raf.setLength(totalBytes)
        } else {
            raf.setLength(0L)
        }
        val channel = raf.channel
        return StorageHandle(
            channel = channel,
            uri = null,
            localPath = file.absolutePath,
            closeables = listOf(channel, raf),
            onFinalize = {
                runCatching {
                    MediaScannerConnection.scanFile(
                        appContext,
                        arrayOf(file.absolutePath),
                        arrayOf(item.mimeType),
                        null
                    )
                }
            },
            onDelete = {
                file.delete()
            }
        )
    }

    private fun uniqueLegacyFile(dir: File, name: String): File {
        val base = name.substringBeforeLast('.', name)
        val ext = if (name.contains('.')) "." + name.substringAfterLast('.') else ""
        var candidate = File(dir, name)
        var index = 1
        while (candidate.exists() && index < 500) {
            candidate = File(dir, "$base ($index)$ext")
            index++
        }
        return candidate
    }
}
