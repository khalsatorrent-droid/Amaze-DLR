package com.khalsatorrent.amazedlr.torrent

import com.khalsatorrent.amazedlr.core.AppLog
import com.khalsatorrent.amazedlr.core.DownloadItem
import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.core.SpeedLimiter
import com.khalsatorrent.amazedlr.download.DownloadControl
import com.khalsatorrent.amazedlr.download.EngineOutcome
import com.khalsatorrent.amazedlr.stream.StreamRefused
import com.khalsatorrent.amazedlr.storage.StorageManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.libtorrent4j.Priority
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentStatus
import org.libtorrent4j.Vectors
import org.libtorrent4j.swig.add_torrent_params
import org.libtorrent4j.swig.byte_vector
import org.libtorrent4j.swig.error_code
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/**
 * Downloads the chosen files of a torrent into the app's own folder, where an interrupted
 * download is checked and continued, and then moves them to the place for downloads.
 */
class TorrentEngine(
    private val item: DownloadItem,
    private val control: DownloadControl,
    private val storage: StorageManager,
    private val folder: File,
    private val torrent: ByteArray,
    /** Numbers of the wanted files; empty for all. */
    private val wanted: Set<Int>,
    private val onProgress: (bytes: Long, total: Long, speed: Long, note: String) -> Unit
) {
    suspend fun run(): EngineOutcome = withContext(Dispatchers.IO) {
        var acquired = false
        try {
            val info = Torrents.read(torrent)
            val files = info.files()
            val chosen = (0 until files.numFiles()).filter { !files.padFileAt(it) && (wanted.isEmpty() || it in wanted) }
            if (chosen.isEmpty()) throw StreamRefused("This torrent is empty")
            val session = TorrentSession.acquire()
            acquired = true
            folder.mkdirs()
            session.swig().async_add_torrent(parameters(files.numFiles(), chosen.toSet()))
            var handle: TorrentHandle? = null
            for (attempt in 0 until 100) {
                handle = session.find(info.infoHash())
                if (handle != null && handle.isValid || control.shouldStop) break
                delay(100)
            }
            val running = handle?.takeIf { it.isValid } ?: throw IOException("The torrent did not start")
            running.resume()
            val finished = try {
                watch(running) { session.downloadRateLimit(SpeedLimiter.bytesPerSecond.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()) }
            } finally {
                // From here on nothing is given to others any more.
                runCatching { running.pause() }
                delay(1_500)
                runCatching { session.remove(running) }
                delay(500)
            }
            when {
                control.cancelled -> EngineOutcome.Cancelled.also { folder.deleteRecursively() }
                !finished -> EngineOutcome.Paused(null)
                else -> move(chosen.map { files.filePath(it).replace('\\', '/') to files.fileSize(it) })
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            when {
                control.cancelled -> EngineOutcome.Cancelled.also { folder.deleteRecursively() }
                control.paused -> EngineOutcome.Paused(null)
                else -> EngineOutcome.Failed(e.message ?: "The torrent failed", retry = e !is StreamRefused)
            }
        } finally {
            if (acquired) TorrentSession.release()
        }
    }

    /** Reads the whole description: the part about the files alone does not name the servers that know others. */
    private fun parameters(count: Int, chosen: Set<Int>): add_torrent_params {
        val problem = error_code()
        val parameters = add_torrent_params.load_torrent_buffer(Vectors.bytes2byte_vector(torrent), problem)
        if (problem.value() != 0) throw StreamRefused("This is not a torrent file")
        parameters.setSave_path(folder.absolutePath)
        parameters.set_file_priorities(byte_vector().apply {
            for (index in 0 until count) add((if (index in chosen) Priority.DEFAULT else Priority.IGNORE).swig().toByte())
        })
        return parameters
    }

    /** True when everything wanted is there, false when the user stopped it. */
    private suspend fun watch(handle: TorrentHandle, limit: () -> Unit): Boolean {
        var lastNote = ""
        while (!control.shouldStop) {
            limit()
            val status = handle.status()
            if (status.errorCode().isError) throw IOException(status.errorCode().message)
            val state = status.state()
            val total = status.totalWanted()
            val done = status.totalWantedDone()
            if (total > 0L && done >= total && (state == TorrentStatus.State.FINISHED || state == TorrentStatus.State.SEEDING)) return true
            val note = when (state) {
                TorrentStatus.State.CHECKING_FILES, TorrentStatus.State.CHECKING_RESUME_DATA -> "Checking what is already here"
                else -> if (status.numPeers() == 0) "Looking for others who have this torrent" else "Connected to ${status.numPeers()} others, ${status.numSeeds()} of them have everything"
            }
            if (note.substringBefore(' ') != lastNote.substringBefore(' ')) AppLog.log { "dl ${item.id.take(4)} torrent $state peers=${status.numPeers()} seeds=${status.numSeeds()} done=$done/$total" }
            lastNote = note
            onProgress(done, total, status.downloadPayloadRate().toLong(), note)
            delay(1_000)
        }
        return false
    }

    private fun move(list: List<Pair<String, Long>>): EngineOutcome {
        val total = list.sumOf { it.second }
        val saved = ArrayList<Pair<String, Long>>()
        try {
            for ((path, size) in list) {
                if (control.shouldStop) throw IOException("Stopped")
                onProgress(total, total, 0L, "Saving ${path.substringAfterLast('/')}")
                val source = File(folder, path)
                val parts = path.split('/').filter { it.isNotBlank() && it != "." && it != ".." }.map(Format::fileNameFromTitle)
                val name = parts.last()
                val target = DownloadItem(id = item.id, url = "", fileName = name, mimeType = Format.mimeFromExtension(name))
                // A single file goes where all files go; several keep their folders.
                val handle = storage.open(target, size, if (list.size == 1 || parts.size == 1) null else parts.dropLast(1).joinToString("/") + "/")
                try {
                    if (size > 0L) source.inputStream().channel.use { input ->
                        val buffer = ByteBuffer.allocate(1 shl 20)
                        var position = 0L
                        while (input.read(buffer) >= 0) {
                            buffer.flip()
                            while (buffer.hasRemaining()) position += handle.writeAt(buffer, position)
                            buffer.clear()
                        }
                        if (position != size) throw IOException("A file of the torrent is incomplete")
                    }
                    handle.finalizeFile()
                } catch (e: IOException) {
                    handle.deleteFile()
                    throw e
                }
                saved.add((handle.uri ?: handle.localPath.orEmpty()) to size)
                source.delete()
            }
        } catch (e: IOException) {
            // What has been moved is checked as missing the next time and downloaded again.
            saved.forEach { (address, _) -> storage.delete(address) }
            throw e
        }
        folder.deleteRecursively()
        val main = list.indices.maxBy { list[it].second }
        val address = saved[main].first
        return EngineOutcome.Completed(
            totalBytes = total,
            storageUri = address.takeIf { it.startsWith("content:") },
            localPath = address.takeUnless { it.startsWith("content:") },
            mimeType = Format.mimeFromExtension(list[main].first),
            files = saved.map { it.first }
        )
    }
}
