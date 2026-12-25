package com.khalsatorrent.amazedlr.stream

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

/** Puts the picture and sound of a video into one file, without encoding anything again. */
object MediaJoiner {
    private class Track(val extractor: MediaExtractor, val target: Int, val isAudio: Boolean) {
        /** Not told by the time: sound may begin a little before zero. */
        val hasMore: Boolean get() = extractor.sampleTrackIndex >= 0
        var last = -1L
    }

    /** Returns false when Android cannot do it with this stream; [output] is then of no use. */
    fun join(inputs: List<File>, output: File, container: Container, shouldStop: () -> Boolean): Boolean {
        val extractors = ArrayList<MediaExtractor>()
        var muxer: MediaMuxer? = null
        return try {
            val made = MediaMuxer(output.path, if (container == Container.WEBM) MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM else MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).also { muxer = it }
            val tracks = ArrayList<Track>()
            var size = 1 shl 20
            for (kind in listOf("video/", "audio/")) {
                // Sound may come from a file of its own; the last input with this kind of track wins.
                val source = inputs.reversed().firstNotNullOfOrNull { file ->
                    val extractor = MediaExtractor().also { extractors.add(it); it.setDataSource(file.path) }
                    (0 until extractor.trackCount).firstOrNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith(kind) }
                        ?.let { extractor to it }
                } ?: continue
                val (extractor, index) = source
                val format = extractor.getTrackFormat(index)
                if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) size = maxOf(size, format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                extractor.selectTrack(index)
                tracks.add(Track(extractor, made.addTrack(format), kind == "audio/"))
            }
            if (tracks.isEmpty()) return false
            made.start()
            val buffer = ByteBuffer.allocate(size.coerceAtMost(32 shl 20))
            val info = MediaCodec.BufferInfo()
            if (tracks.any { !it.hasMore }) return false
            val first = tracks.minOf { it.extractor.sampleTime }
            while (true) {
                if (shouldStop()) return false
                val track = tracks.filter { it.hasMore }.minByOrNull { it.extractor.sampleTime } ?: break
                val length = track.extractor.readSampleData(buffer, 0)
                if (length < 0) return false
                var time = track.extractor.sampleTime - first
                // Where parts of a stream meet, two pieces of sound can claim the same moment.
                if (track.isAudio && time <= track.last) time = track.last + 1
                track.last = time
                val key = track.extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                info.set(0, length, time, if (key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                made.writeSampleData(track.target, buffer, info)
                track.extractor.advance()
            }
            made.stop()
            true
        } catch (_: Exception) {
            false
        } finally {
            extractors.forEach { runCatching { it.release() } }
            runCatching { muxer?.release() }
        }
    }
}
