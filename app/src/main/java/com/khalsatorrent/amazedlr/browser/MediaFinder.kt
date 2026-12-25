package com.khalsatorrent.amazedlr.browser

import com.khalsatorrent.amazedlr.core.Format

enum class MediaKind(val label: String) { VIDEO("Video"), AUDIO("Audio"), STREAM("Video stream"), FILE("File") }

/** Something on a page that can be saved. */
data class MediaLink(
    val url: String,
    val kind: MediaKind,
    val name: String,
    /** Page of the player, which may be embedded from another site. */
    val referer: String? = null,
    val seconds: Double = 0.0,
    val height: Int = 0
)

/** What the server says about a [MediaLink]. */
data class MediaDetail(
    val bytes: Long = -1L,
    val heights: List<Int> = emptyList(),
    val seconds: Double = 0.0,
    /** Why it cannot be saved, null when it can. */
    val problem: String? = null
)

object MediaFinder {
    private val video = setOf("mp4", "webm", "mkv", "mov", "m4v", "avi", "flv", "3gp", "ogv", "wmv")
    private val audio = setOf("mp3", "m4a", "ogg", "opus", "flac", "wav", "aac")
    private val stream = setOf("m3u8", "mpd")

    /** Small pieces of a stream, of which the page loads hundreds. The stream itself is what counts. */
    private val piece = Regex("""(?:^|[/_.-])(?:seg|segment|frag|fragment|chunk|init|part)[-_.]?\w{0,40}\.(?:mp4|m4v|m4a|aac|webm)$""", RegexOption.IGNORE_CASE)
    private val rangeParameter = Regex("""(?<=[?&])(?:bytestart|byteend|range|rn|rbuf)=[^&]*&?""")

    fun kindOf(url: String, mime: String? = null): MediaKind? {
        val type = mime?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        val extension = extensionOf(url)
        return when {
            type.contains("mpegurl") || type == "application/dash+xml" || extension in stream -> MediaKind.STREAM
            type == "video/mp2t" || piece.containsMatchIn(path(url)) || hostIs(url, "googlevideo.com") -> null
            extension in video || type.startsWith("video/") -> MediaKind.VIDEO
            extension in audio || type.startsWith("audio/") -> MediaKind.AUDIO
            else -> null
        }
    }

    fun find(url: String, title: String, mime: String? = null, referer: String? = null, seconds: Double = 0.0, height: Int = 0): MediaLink? {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null
        val kind = kindOf(url, mime) ?: return null
        val file = Format.sanitizeFileName(path(url).substringAfterLast('/'))
        val base = file.substringBeforeLast('.')
        val generic = base.length < 4 || base.lowercase() in GENERIC || base.none(Char::isLetter) || looksRandom(base)
        val extension = if (kind == MediaKind.STREAM) "mp4" else extensionOf(url).takeIf { it in video || it in audio } ?: if (kind == MediaKind.AUDIO) "mp3" else "mp4"
        val name = Format.fileNameFromTitle((if (generic && title.isNotBlank()) title.take(90) else base.ifBlank { "video" }) + "." + extension)
        return MediaLink(whole(url), kind, name, referer, seconds, height)
    }

    /** Some players ask for a file piece by piece through the address. Without that part it is the whole file. */
    fun whole(url: String): String =
        if (!rangeParameter.containsMatchIn(url)) url else url.replace(rangeParameter, "").trimEnd('&', '?')

    /** The same file again, only with another signature or time in its address. */
    fun same(a: String, b: String): Boolean =
        a == b || (path(a) == path(b) && extensionOf(a).isNotEmpty() && path(a).substringAfterLast('/').substringBeforeLast('.').lowercase() !in GENERIC)

    /** Names like "9f3c0a7be2d1" say nothing to a person. */
    private fun looksRandom(name: String): Boolean {
        val digits = name.count(Char::isDigit)
        return name.length >= 12 && ' ' !in name && digits >= name.length / 4 && name.split('-', '_', '.').none { part -> part.length in 3..20 && part.all(Char::isLetter) }
    }

    private fun hostIs(url: String, host: String) = WebAddress.hostOf(url).let { it == host || it.endsWith(".$host") }

    private fun path(url: String) = url.substringBefore('?').substringBefore('#')

    private fun extensionOf(url: String): String = path(url).substringAfterLast('/').substringAfterLast('.', "").lowercase()

    private val GENERIC = setOf("video", "index", "master", "playlist", "stream", "download", "file", "play", "movie", "audio", "manifest", "get", "main", "source", "list", "media", "hls", "dash", "live", "vod")
}
