package com.khalsatorrent.amazedlr.storage

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.StatFs
import android.os.Environment
import android.provider.DocumentsContract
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
    /** True when the file is new and empty, also when an earlier one of this download is gone. */
    val created: Boolean,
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
    private val sorted: () -> Boolean = { false },
    /** Folder the user has chosen, as an address from Android's folder picker; null is Downloads/AmazeDLR. */
    private val chosenFolder: () -> String? = { null }
) {
    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver

    /** Free bytes where [item] is saved, or null when that cannot be told, such as on an SD card. */
    fun freeBytes(item: DownloadItem): Long? {
        val chosen = item.storageUri?.takeIf(::isDocument) ?: chosenFolder()
        if (chosen != null && "primary%3A" !in chosen && "primary:" !in chosen) return null
        @Suppress("DEPRECATION") // only asked for its free space
        return runCatching { StatFs(Environment.getExternalStorageDirectory().path).availableBytes }.getOrNull()
    }

    /** Opens the file of [item], or creates it. [inside] is a folder below the usual one, ending with a slash. */
    fun open(item: DownloadItem, totalBytes: Long, inside: String? = null): StorageHandle {
        // A download stays where it was started, even when another folder was chosen since.
        val started = !item.storageUri.isNullOrBlank() || !item.localPath.isNullOrBlank()
        val folder = inside?.let { "AmazeDLR/$it" } ?: Format.folderFor(item.fileName, sorted())
        val tree = if (started) null else chosenFolder()?.let(Uri::parse)
        return when {
            tree != null || isDocument(item.storageUri) -> openDocument(item, totalBytes, tree, folder.removePrefix("AmazeDLR/"))
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> openMediaStore(item, totalBytes, folder)
            else -> openLegacy(item, totalBytes, folder)
        }
    }

    // ---------------------------------------------------------------- the folder the user has chosen

    private fun isDocument(uri: String?): Boolean = !uri.isNullOrBlank() && DocumentsContract.isDocumentUri(appContext, Uri.parse(uri))

    private fun openDocument(item: DownloadItem, totalBytes: Long, tree: Uri?, folder: String): StorageHandle {
        val existing = item.storageUri?.takeIf { it.isNotBlank() }?.let(Uri::parse)
        val kept = existing?.let { runCatching { resolver.openFileDescriptor(it, "rw") }.getOrNull() }
        val uri = existing.takeIf { kept != null } ?: try {
            // When only the file is gone it starts again in the same place. When the SD card is out this fails, and what is on it stays.
            val place = tree ?: DocumentsContract.buildTreeDocumentUri(existing!!.authority, DocumentsContract.getTreeDocumentId(existing))
            var parent = DocumentsContract.buildDocumentUriUsingTree(place, DocumentsContract.getTreeDocumentId(place))
            for (name in folder.split('/').filter(String::isNotEmpty)) parent = folderIn(parent, name)
            // With a neutral type the name stays exactly as it is. The folder makes it unique by itself.
            DocumentsContract.createDocument(resolver, parent, "application/octet-stream", item.fileName)
        } catch (e: Exception) {
            throw IOException("The folder you chose is not available. Choose it again in Settings.", e)
        } ?: throw IOException("A file could not be created in the folder you chose")
        val pfd = kept ?: resolver.openFileDescriptor(uri, "rw") ?: throw IOException("Destination is not writable")
        val out = FileOutputStream(pfd.fileDescriptor)
        if (totalBytes > 0L) runCatching { Os.ftruncate(pfd.fileDescriptor, totalBytes) }
        return StorageHandle(
            channel = out.channel,
            uri = uri.toString(),
            localPath = null,
            created = kept == null,
            closeables = listOf(out.channel, out, pfd),
            onFinalize = {},
            onDelete = { DocumentsContract.deleteDocument(resolver, uri) }
        )
    }

    private fun folderIn(parent: Uri, name: String): Uri {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(parent, DocumentsContract.getDocumentId(parent))
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE)
        resolver.query(children, columns, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                if (cursor.getString(1) == name && cursor.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) {
                    return DocumentsContract.buildDocumentUriUsingTree(parent, cursor.getString(0))
                }
            }
        }
        return DocumentsContract.createDocument(resolver, parent, DocumentsContract.Document.MIME_TYPE_DIR, name) ?: throw IOException("Folder not created")
    }

    /**
     * Where a torrent is collected. Not on the shared storage: opening files there the way the torrent library does
     * crashes Android's own storage service on some versions, which takes this app with it. Until 1.11.1 it was there,
     * and what was begun there goes on there.
     */
    fun torrentFolder(item: DownloadItem): File =
        torrentFolders().map { File(it, item.id) }.let { places -> places.firstOrNull(File::isDirectory) ?: places.first() }

    private fun torrentFolders() = listOfNotNull(File(appContext.filesDir, "torrent-files"), appContext.getExternalFilesDir("torrents"))

    /** Deletes one file by its address or path. */
    fun delete(address: String) {
        runCatching {
            when {
                !address.startsWith("content:") -> File(address).delete()
                isDocument(address) -> DocumentsContract.deleteDocument(resolver, Uri.parse(address))
                else -> resolver.delete(Uri.parse(address), null, null)
            }
        }
    }

    fun deletePartial(item: DownloadItem) {
        item.files.forEach(::delete)
        if (item.site != null) runCatching { torrentFolder(item).deleteRecursively() }
        if (item.stream) runCatching { streamFolder(item).deleteRecursively() }
        if (isDocument(item.storageUri)) {
            runCatching { DocumentsContract.deleteDocument(resolver, Uri.parse(item.storageUri)) }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !item.storageUri.isNullOrBlank()) {
            runCatching { resolver.delete(Uri.parse(item.storageUri), null, null) }
        }
        if (!item.localPath.isNullOrBlank()) {
            runCatching { File(item.localPath).delete() }
        }
    }

    /** Renames the file and returns its new path or address, or null when that is not possible. */
    fun rename(item: DownloadItem, name: String): DownloadItem? = runCatching {
        if (isDocument(item.storageUri)) {
            DocumentsContract.renameDocument(resolver, Uri.parse(item.storageUri), name)?.let { item.copy(fileName = name, storageUri = it.toString()) }
        } else if (!item.storageUri.isNullOrBlank()) {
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

    /** Moves a finished file into the app, where galleries and file managers do not see it, or back out. */
    fun move(item: DownloadItem, intoApp: Boolean): DownloadItem {
        val source = read(item) ?: throw IOException("The file is no longer there")
        val moved = source.use { input ->
            if (intoApp) {
                val target = File(File(hidden(), item.id).apply { mkdirs() }, item.fileName)
                try {
                    target.outputStream().use { input.copyTo(it, 256 * 1024) }
                } catch (e: IOException) {
                    target.delete()
                    throw e
                }
                item.copy(hidden = true, storageUri = null, localPath = target.path, savedTo = null)
            } else {
                val handle = open(item.copy(storageUri = null, localPath = null), item.totalBytes)
                try {
                    val buffer = ByteBuffer.allocate(256 * 1024)
                    var position = 0L
                    while (true) {
                        val read = input.read(buffer.array())
                        if (read < 0) break
                        buffer.position(0).limit(read)
                        while (buffer.hasRemaining()) position += handle.writeAt(buffer, position)
                        buffer.clear()
                    }
                    handle.finalizeFile()
                } catch (e: IOException) {
                    handle.deleteFile()
                    throw e
                }
                item.copy(hidden = false, storageUri = handle.uri, localPath = handle.localPath).let { it.copy(savedTo = placeOf(it)) }
            }
        }
        (item.storageUri?.takeIf { it.isNotBlank() } ?: item.localPath)?.let(::delete)
        return moved
    }

    fun exists(item: DownloadItem): Boolean = runCatching { read(item)?.use { true } }.getOrNull() ?: false

    /** Where the parts of a stream are collected. */
    fun streamFolder(item: DownloadItem): File = streamFolders().map { File(it, item.id) }.let { (now, before) -> if (before.isDirectory) before else now }

    /** Many small files are much quicker inside the app than on the shared storage, where versions before 1.8 kept them. */
    private fun streamFolders() = listOf(File(appContext.cacheDir, "streams"), File(appContext.externalCacheDir ?: appContext.cacheDir, "streams"))

    /**
     * Deletes parts of downloads that are no longer listed. That happens when Android ends
     * the app in the moment a download is deleted.
     */
    fun removeLeftovers(listed: (id: String) -> Boolean) {
        for (folder in streamFolders() + torrentFolders()) {
            folder.listFiles()?.filter { it.isDirectory && !listed(it.name) }?.forEach { runCatching { it.deleteRecursively() } }
        }
    }

    /** Hidden files that no download in the list belongs to, by the number of their download. */
    fun strayHidden(listed: (id: String) -> Boolean): Map<String, File> = hidden().listFiles().orEmpty()
        .filter { it.isDirectory && !listed(it.name) }
        .mapNotNull { folder ->
            val file = folder.listFiles()?.firstOrNull(File::isFile)
            if (file == null) folder.delete()
            file?.let { folder.name to it }
        }.toMap()

    private fun hidden() = File(appContext.filesDir, "hidden")

    /** The folder of the finished file in words, or null when that cannot be told. */
    fun placeOf(item: DownloadItem): String? = runCatching {
        val uri = item.storageUri?.takeIf { it.isNotBlank() }?.let(Uri::parse)
        when {
            item.hidden -> null
            uri == null -> File(item.localPath!!).parent?.replaceFirst(Regex("^.*/Android/data/"), "Phone/Android/data/")
            isDocument(item.storageUri) -> DocumentsContract.getDocumentId(uri).let { id ->
                Format.placeName(if ('/' in id) id.substringBeforeLast('/') else id.substringBefore(':') + ":")
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> resolver.query(uri, arrayOf(MediaStore.Downloads.RELATIVE_PATH), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
                ?.trim('/')?.replaceFirst(Regex("^Download(?=/|$)"), "Downloads")
            else -> null
        }
    }.getOrNull()

    fun contentUri(item: DownloadItem): Uri? {
        if (!item.storageUri.isNullOrBlank()) return Uri.parse(item.storageUri)
        val path = item.localPath ?: return null
        return runCatching {
            FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", File(path))
        }.getOrNull()
    }

    private fun openMediaStore(item: DownloadItem, totalBytes: Long, folder: String): StorageHandle {
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val relativePath = Environment.DIRECTORY_DOWNLOADS + "/" + folder

        // Resume an existing pending MediaStore entry when possible.
        val existingUri = item.storageUri?.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
        if (existingUri != null) {
            val resumed = runCatching { openMediaStoreHandle(existingUri, totalBytes, created = false) }.getOrNull()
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
            openMediaStoreHandle(uri, totalBytes, created = true)
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw IOException("Could not open the destination file: ${e.message}", e)
        }
    }

    private fun openMediaStoreHandle(uri: Uri, totalBytes: Long, created: Boolean): StorageHandle {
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
            created = created,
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

    private fun openLegacy(item: DownloadItem, totalBytes: Long, folder: String): StorageHandle {
        val baseDir = appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(appContext.filesDir, "downloads")
        val dir = File(baseDir, folder)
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
            created = existing == null,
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
