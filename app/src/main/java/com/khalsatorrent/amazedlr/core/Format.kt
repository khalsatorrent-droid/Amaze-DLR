package com.khalsatorrent.amazedlr.core

import java.net.URI
import java.net.URLDecoder
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

object Format {
    const val MIN_MULTIPART_BYTES = 1_048_576L
    const val MIN_CHUNK_SIZE = 65_536L
    private const val USUAL_MIN_CHUNK_SIZE = 262_144L
    const val MAX_CHUNK_SIZE = 8_388_608L
    const val CHUNK_ALIGNMENT = 65_536L

    private val UNITS = arrayOf("B", "KB", "MB", "GB", "TB")

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        var value = bytes.toDouble()
        var unit = 0
        while (value >= 1024.0 && unit < UNITS.lastIndex) {
            value /= 1024.0
            unit++
        }
        return if (unit == 0) {
            "${bytes} B"
        } else {
            String.format(Locale.US, "%.1f %s", value, UNITS[unit])
        }
    }

    fun formatSpeed(bytesPerSecond: Long): String {
        if (bytesPerSecond <= 0L) return "0 B/s"
        return "${formatBytes(bytesPerSecond)}/s"
    }

    fun formatMbps(mbps: Double): String {
        if (mbps <= 0.0) return "0.0 Mbps"
        if (mbps < 1.0) return String.format(Locale.US, "%.0f Kbps", mbps * 1000.0)
        return String.format(Locale.US, "%.1f Mbps", mbps)
    }

    fun round1(value: Double): String = String.format(Locale.US, "%.1f", value)

    fun formatEta(seconds: Long): String {
        if (seconds <= 0L) return "—"
        if (seconds > 7L * 24L * 3600L) return "> 7d"
        val days = seconds / 86_400L
        val hours = (seconds % 86_400L) / 3_600L
        val minutes = (seconds % 3_600L) / 60L
        val secs = seconds % 60L
        return when {
            days > 0 -> "${days}d ${hours}h"
            hours > 0 -> "${hours}h ${minutes.toString().padStart(2, '0')}m"
            minutes > 0 -> "${minutes}m ${secs.toString().padStart(2, '0')}s"
            else -> "${secs}s"
        }
    }

    fun formatDuration(ms: Long): String {
        if (ms <= 0L) return "0s"
        val totalSeconds = ms / 1000L
        return formatEta(totalSeconds)
    }

    fun formatDate(epochMs: Long): String {
        val zone = ZoneId.systemDefault()
        val dateTime = Instant.ofEpochMilli(epochMs).atZone(zone)
        val today = LocalDate.now(zone)
        return if (dateTime.toLocalDate() == today) {
            "Today, " + dateTime.format(DateTimeFormatter.ofPattern("HH:mm", Locale.US))
        } else {
            dateTime.format(DateTimeFormatter.ofPattern("MMM d, HH:mm", Locale.US))
        }
    }

    fun hostOf(url: String): String {
        return try {
            val host = URI(url).host ?: url.substringAfter("://").substringBefore("/").substringBefore(":")
            host.removePrefix("www.")
        } catch (_: Exception) {
            url.substringAfter("://").substringBefore("/").substringBefore(":")
        }
    }

    private val LINK = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)

    /** Name or number of a server and maybe a port. Unlike Java's own check this allows the "_" that some names have. */
    private val SERVER = Regex("""(?:\[[0-9A-Fa-f:.]+]|[\p{L}\p{N}_][\p{L}\p{N}._-]*)(?::\d{1,5})?""")

    /** Signs that people and web pages write into addresses although they have to be encoded. */
    private val UNENCODED = Regex("""[\\^`\{|\}\[\]]|%(?![0-9A-Fa-f]{2})""")

    /** The first link in [input] without the punctuation around it, or null. */
    fun normalizeUrl(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.startsWith("magnet:?", ignoreCase = true)) return trimmed.takeWhile { !it.isWhitespace() }
        val link = withoutPunctuation(LINK.find(trimmed)?.value ?: return null)
        val start = link.indexOf("://") + 3
        val end = link.indexOfAny(charArrayOf('/', '?', '#'), start).let { if (it < 0) link.length else it }
        if (!SERVER.matches(link.substring(start, end).substringAfterLast('@'))) return null
        return link.take(end) + UNENCODED.replace(link.substring(end)) { "%%%02X".format(it.value[0].code) }
    }

    /** Drops what belongs to the sentence around a link. A closing bracket stays when the link has the opening one, too. */
    private fun withoutPunctuation(link: String): String {
        var text = link
        while (text.isNotEmpty()) {
            val opening = when (text.last()) {
                '.', ',', ';', '!', '?' -> null
                ')' -> '('
                ']' -> '['
                '}' -> '{'
                else -> return text
            }
            val last = text.last()
            if (opening != null && text.count { it == opening } >= text.count { it == last }) return text
            text = text.dropLast(1)
        }
        return text
    }

    fun sanitizeFileName(raw: String?): String {
        if (raw.isNullOrBlank()) return "download.bin"
        var name = raw.trim().trim('"', '\'')
        name = name.substringAfterLast('/').substringAfterLast('\\')
        name = runCatching { URLDecoder.decode(name, "UTF-8") }.getOrDefault(name)
        return tidyFileName(name)
    }

    /** For a title, which is no address: a "/" or "+" in it is part of the text. */
    fun fileNameFromTitle(title: String): String = tidyFileName(title.trim().replace('/', '-').replace('\\', '-'))

    private fun tidyFileName(raw: String): String {
        var name = raw.replace(Regex("""[\\/:*?"<>|\u0000-\u001F\u007F]"""), "_")
        name = name.replace(Regex("""\s+"""), " ").trim().trimEnd('.', ' ')
        if (name.isEmpty() || name == "." || name == "..") return "download.bin"
        if (name.length > 120) {
            val ext = name.substringAfterLast('.', "").let { if (it.length in 1..12 && ' ' !in it) ".$it" else "" }
            name = name.take(120 - ext.length).trimEnd('.', ' ') + ext
        }
        return name
    }

    fun parseContentDisposition(header: String?): String? {
        if (header.isNullOrBlank()) return null
        val star = Regex("""filename\*\s*=\s*(?:UTF-8|utf-8)?''([^;]+)""").find(header)?.groupValues?.getOrNull(1)
        if (!star.isNullOrBlank()) {
            return runCatching { URLDecoder.decode(star.trim().trim('"'), "UTF-8") }.getOrDefault(star.trim().trim('"'))
        }
        val quoted = Regex("""filename\s*=\s*"((?:[^"\\]|\\.)*)"""").find(header)?.groupValues?.getOrNull(1)
        if (!quoted.isNullOrBlank()) return quoted.replace("\\\"", "\"")
        val bare = Regex("""filename\s*=\s*([^;]+)""").find(header)?.groupValues?.getOrNull(1)
        return bare?.trim()?.trim('"')
    }

    fun parseContentRangeTotal(header: String?): Long? {
        if (header.isNullOrBlank()) return null
        val match = Regex("""bytes\s+\d+-\d+/(\d+|\*)""", RegexOption.IGNORE_CASE).find(header) ?: return null
        val total = match.groupValues[1]
        return if (total == "*") null else total.toLongOrNull()
    }

    fun parseContentRangeStart(header: String?): Long? {
        if (header.isNullOrBlank()) return null
        return Regex("""bytes\s+(\d+)-""", RegexOption.IGNORE_CASE).find(header)?.groupValues?.getOrNull(1)?.toLongOrNull()
    }

    fun mimeFromExtension(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        return when (ext) {
            "mp4", "m4v" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "avi" -> "video/x-msvideo"
            "mov" -> "video/quicktime"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "flac" -> "audio/flac"
            "wav" -> "audio/wav"
            "ogg" -> "audio/ogg"
            "zip" -> "application/zip"
            "rar" -> "application/vnd.rar"
            "7z" -> "application/x-7z-compressed"
            "tar" -> "application/x-tar"
            "gz" -> "application/gzip"
            "apk" -> "application/vnd.android.package-archive"
            "pdf" -> "application/pdf"
            "epub" -> "application/epub+zip"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "svg" -> "image/svg+xml"
            "iso" -> "application/x-iso9660-image"
            "exe" -> "application/vnd.microsoft.portable-executable"
            "txt" -> "text/plain"
            "json" -> "application/json"
            "html", "htm" -> "text/html"
            else -> "application/octet-stream"
        }
    }

    fun cleanMimeType(headerMime: String?): String? {
        if (headerMime.isNullOrBlank()) return null
        val cleaned = headerMime.substringBefore(';').trim().lowercase(Locale.US)
        return cleaned.takeIf { it.contains('/') && it.length <= 100 }
    }

    fun ensureExtension(fileName: String, mimeType: String): String {
        if (fileName.contains('.')) return fileName
        val ext = when (mimeType) {
            "video/mp4" -> "mp4"
            "video/x-matroska" -> "mkv"
            "video/webm" -> "webm"
            "audio/mpeg" -> "mp3"
            "audio/mp4" -> "m4a"
            "application/zip" -> "zip"
            "application/pdf" -> "pdf"
            "application/vnd.android.package-archive" -> "apk"
            "image/jpeg" -> "jpg"
            "image/png" -> "png"
            "image/webp" -> "webp"
            "text/plain" -> "txt"
            else -> null
        }
        return if (ext != null) "$fileName.$ext" else fileName
    }

    fun computeChunkSize(totalBytes: Long, connections: Int): Long {
        if (totalBytes <= 0L) return MIN_CHUNK_SIZE
        val lanes = connections.coerceAtLeast(1)
        // Small parts, because only whole parts survive an interruption. Lanes run on from one
        // part into the next over the same connection, so small ones cost nothing.
        val target = totalBytes / (lanes.toLong() * 64L)
        val least = (totalBytes / (lanes * 2L)).coerceIn(MIN_CHUNK_SIZE, USUAL_MIN_CHUNK_SIZE)
        val clamped = target.coerceIn(least, MAX_CHUNK_SIZE)
        val aligned = (clamped / CHUNK_ALIGNMENT).coerceAtLeast(1L) * CHUNK_ALIGNMENT
        return aligned.coerceAtMost(max(MIN_CHUNK_SIZE, totalBytes))
    }

    fun chunkCount(totalBytes: Long, chunkSize: Long): Int {
        if (totalBytes <= 0L || chunkSize <= 0L) return 0
        return ((totalBytes + chunkSize - 1L) / chunkSize).toInt()
    }

    fun chunkLength(index: Int, chunkSize: Long, totalBytes: Long): Long {
        val start = index.toLong() * chunkSize
        if (start >= totalBytes) return 0L
        return min(chunkSize, totalBytes - start)
    }

    fun completedBytes(completedChunks: Collection<Int>, chunkSize: Long, totalBytes: Long): Long {
        if (chunkSize <= 0L || totalBytes <= 0L) return 0L
        var sum = 0L
        for (index in completedChunks) sum += chunkLength(index, chunkSize, totalBytes)
        return sum.coerceAtMost(totalBytes)
    }

    fun protocolLabel(protocol: String): String = when (protocol.lowercase(Locale.US)) {
        "http" -> "HTTP"
        "https" -> "HTTPS"
        "socks5" -> "SOCKS5"
        "socks4" -> "SOCKS4"
        "direct" -> "DIRECT"
        else -> protocol.uppercase(Locale.US)
    }

    fun countryLabel(country: String?): String = country?.trim()?.takeIf { it.isNotEmpty() }?.uppercase(Locale.US) ?: "??"

    /** Whether a link leads to a file rather than a page, judging by its end. */
    fun looksLikeFile(url: String): Boolean {
        val name = url.substringBefore('?').substringBefore('#').substringAfter("://").substringAfter('/', "").substringAfterLast('/')
        return '.' in name && fileKind(name) != FileKind.OTHER
    }

    /** Folder inside Downloads for a file, ending with a slash. */
    fun folderFor(fileName: String, sorted: Boolean): String = "AmazeDLR/" + if (!sorted) "" else when (fileKind(fileName)) {
        FileKind.VIDEO -> "Videos/"
        FileKind.AUDIO -> "Music/"
        FileKind.IMAGE -> "Pictures/"
        FileKind.DOCUMENT -> "Documents/"
        FileKind.ARCHIVE -> "Archives/"
        FileKind.APK -> "Apps/"
        FileKind.OTHER -> "Other/"
    }

    /** Readable form of a folder's number from Android's folder picker, such as "SD card/Films" for "1A2B-3C4D:Films". */
    fun placeName(folderId: String): String {
        val place = folderId.substringAfter(':', "").trim('/')
        val volume = when {
            folderId.startsWith("primary:") -> "Phone"
            Regex("[0-9A-F]{4}-[0-9A-F]{4}:.*").matches(folderId) -> "SD card"
            else -> return place.ifEmpty { "Another folder" }
        }
        return if (place.isEmpty()) volume else "$volume/$place"
    }

    fun fileKind(fileName: String): FileKind {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        return when (ext) {
            "mp4", "mkv", "webm", "avi", "mov", "m4v", "flv", "ts", "3gp" -> FileKind.VIDEO
            "mp3", "m4a", "flac", "wav", "ogg", "aac", "opus" -> FileKind.AUDIO
            "zip", "rar", "7z", "tar", "gz", "bz2", "xz", "iso" -> FileKind.ARCHIVE
            "jpg", "jpeg", "png", "gif", "webp", "svg", "bmp", "heic" -> FileKind.IMAGE
            "apk", "xapk", "apks", "aab" -> FileKind.APK
            "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "epub", "txt", "md" -> FileKind.DOCUMENT
            else -> FileKind.OTHER
        }
    }
}

enum class FileKind { VIDEO, AUDIO, ARCHIVE, IMAGE, APK, DOCUMENT, OTHER }
