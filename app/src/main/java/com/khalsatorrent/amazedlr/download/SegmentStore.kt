package com.khalsatorrent.amazedlr.download

import com.khalsatorrent.amazedlr.stream.HlsPlaylist
import com.khalsatorrent.amazedlr.stream.HlsSegment
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicInteger

/**
 * Keeps the parts of a stream in [folder] and puts them together in the right order.
 *
 * Every track grows in one file. Parts that arrive before their turn wait as small files
 * of their own, so an interrupted download keeps everything that was complete.
 */
class SegmentStore(private val folder: File, private val tracks: List<HlsPlaylist.Media>) {
    private class Track(val file: File, val first: Int, val count: Int) {
        val mark = File(file.path + ".done")

        /** Parts that are in the file already, and its length. */
        var written = 0
        var length = 0L
    }

    val segments: List<HlsSegment> = tracks.flatMap { it.segments }
    private val list = ArrayList<Track>()
    private val loads = AtomicInteger()

    /** Bytes of all complete parts. */
    @Volatile
    var savedBytes = 0L
        private set

    val files: List<File> get() = list.map { it.file }

    init {
        var first = 0
        tracks.forEachIndexed { index, media ->
            list.add(Track(File(folder, "track$index.part"), first, media.segments.size))
            first += media.segments.size
        }
    }

    /** Looks at what an earlier run left behind. [header] loads what comes before the first part of a track. */
    @Synchronized
    fun resume(header: (HlsSegment) -> ByteArray): Set<Int> {
        folder.mkdirs()
        folder.listFiles()?.filter { it.name.startsWith(LOADING) }?.forEach(File::delete)
        val done = HashSet<Int>()
        for ((index, track) in list.withIndex()) {
            // How many parts the file has, how long they are, and how many there should be.
            val saved = runCatching { track.mark.readText().split(' ').map(String::toLong) }.getOrNull()
                ?.takeIf { it.size == 3 && it[2] == track.count.toLong() && it[0] in 1..track.count && track.file.length() >= it[1] }
            RandomAccessFile(track.file, "rw").use { out ->
                if (saved != null) {
                    out.setLength(saved[1])
                    track.written = saved[0].toInt()
                } else {
                    out.setLength(0L)
                    tracks[index].header?.let { out.write(header(it)) }
                }
                track.length = out.length()
            }
            repeat(track.written) { done.add(track.first + it) }
            savedBytes += track.length
            for (part in track.written until track.count) {
                val file = waiting(track.first + part)
                if (file.isFile) {
                    done.add(track.first + part)
                    savedBytes += file.length()
                }
            }
        }
        list.forEach(::append)
        return done
    }

    /** A new file to load a part into. */
    fun loading(): File = File(folder, LOADING + loads.incrementAndGet())

    /** Takes a complete [part] from [loaded]. [finish] turns what the server sent into video. */
    @Synchronized // one after the other, so that never more than one part is in memory
    fun save(part: Int, loaded: File, finish: (ByteArray, HlsSegment) -> ByteArray) {
        val data = finish(loaded.readBytes(), segments[part])
        val track = list.last { it.first <= part }
        if (part == track.first + track.written) {
            RandomAccessFile(track.file, "rw").use { out ->
                out.seek(track.length)
                out.write(data)
            }
            track.length += data.size
            track.written++
            mark(track)
            loaded.delete()
            append(track)
        } else {
            loaded.writeBytes(data)
            if (!loaded.renameTo(waiting(part))) throw java.io.IOException("Could not write to the cache")
        }
        savedBytes += data.size
    }

    /** Moves waiting parts whose turn has come into the file. */
    private fun append(track: Track) {
        val ready = ArrayList<File>()
        while (track.written < track.count) {
            val next = waiting(track.first + track.written)
            if (!next.isFile) break
            RandomAccessFile(track.file, "rw").use { out ->
                out.seek(track.length)
                next.inputStream().use { input ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                    }
                }
                track.length = out.filePointer
            }
            track.written++
            ready.add(next)
            // First the note, then the deletion: whatever happens in between, nothing is lost.
            if (ready.size == 8) settle(track, ready)
        }
        settle(track, ready)
    }

    private fun settle(track: Track, ready: MutableList<File>) {
        if (ready.isEmpty()) return
        mark(track)
        ready.forEach(File::delete)
        ready.clear()
    }

    private fun mark(track: Track) = track.mark.writeText("${track.written} ${track.length} ${track.count}")

    private fun waiting(part: Int) = File(folder, "part-$part")

    private companion object {
        const val LOADING = "loading-"
    }
}
