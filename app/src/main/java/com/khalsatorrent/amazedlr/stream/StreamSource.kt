package com.khalsatorrent.amazedlr.stream

import java.io.IOException

/** One quality in which a video can be saved. Picture and sound may be separate tracks. */
class StreamQuality(
    val height: Int,
    val bandwidth: Long,
    val tracks: List<TrackSource>,
    val seconds: Double = 0.0,
    val container: Container = Container.MP4
) {
    val label: String get() = when {
        height > 0 -> "${height}p"
        bandwidth > 0L -> "${bandwidth / 1000} kbit/s"
        else -> "Original"
    }
}

/** What the finished file is. The names are those Android and other apps know. */
enum class Container(val extension: String, val mime: String) {
    MP4("mp4", "video/mp4"),
    WEBM("webm", "video/webm"),
    M4A("m4a", "audio/mp4")
}

sealed interface TrackSource {
    /** An HLS playlist that still has to be read. */
    data class Playlist(val url: String) : TrackSource

    /** All parts are known already. */
    data class Parts(val media: HlsPlaylist.Media) : TrackSource

    /** One ordinary file. [bytes] is -1 when the server still has to be asked. */
    data class File(val url: String, val bytes: Long = -1L) : TrackSource
}

/** Nothing can be done about this, so trying again is of no use. The message is for the user. */
open class StreamRefused(message: String) : IOException(message)
