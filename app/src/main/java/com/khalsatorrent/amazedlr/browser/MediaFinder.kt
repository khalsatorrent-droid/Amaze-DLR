package com.khalsatorrent.amazedlr.browser

import com.khalsatorrent.amazedlr.core.Format

enum class MediaKind(val label: String) { VIDEO("Video"), AUDIO("Audio"), STREAM("Video stream") }

/** Something on a page that can be saved. */
data class MediaLink(val url: String, val kind: MediaKind, val name: String)

object MediaFinder {
    private val video = setOf("mp4", "webm", "mkv", "mov", "m4v", "avi", "flv", "3gp", "ogv", "wmv")
    private val audio = setOf("mp3", "m4a", "ogg", "opus", "flac", "wav", "aac")
    private val stream = setOf("m3u8", "mpd")

    fun kindOf(url: String, mime: String? = null): MediaKind? {
        val type = mime?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        val extension = extensionOf(url)
        return when {
            extension in stream || type.contains("mpegurl") || type == "application/dash+xml" -> MediaKind.STREAM
            extension in video || type.startsWith("video/") && type != "video/mp2t" -> MediaKind.VIDEO
            extension in audio || type.startsWith("audio/") -> MediaKind.AUDIO
            else -> null
        }
    }

    fun find(url: String, title: String, mime: String? = null): MediaLink? {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null
        val kind = kindOf(url, mime) ?: return null
        val file = Format.sanitizeFileName(url.substringBefore('?').substringBefore('#').substringAfterLast('/'))
        val generic = file.substringBeforeLast('.').let { it.length < 4 || it.lowercase() in GENERIC || it.all { c -> c.isDigit() || c == '_' || c == '-' } }
        val name = if (generic && title.isNotBlank()) {
            Format.sanitizeFileName(title.take(90) + "." + if (kind == MediaKind.STREAM) "mp4" else extensionOf(url).ifEmpty { "mp4" })
        } else {
            file
        }
        return MediaLink(url, kind, name)
    }

    private fun extensionOf(url: String): String =
        url.substringBefore('?').substringBefore('#').substringAfterLast('/').substringAfterLast('.', "").lowercase()

    private val GENERIC = setOf("video", "index", "master", "playlist", "stream", "download", "file", "play", "movie", "audio")
}
