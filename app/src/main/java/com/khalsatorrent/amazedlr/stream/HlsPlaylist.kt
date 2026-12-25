package com.khalsatorrent.amazedlr.stream

import java.net.URI

/** One quality of a stream. */
data class HlsVariant(val url: String, val bandwidth: Long, val height: Int, val audioUrl: String?) {
    val label: String get() = if (height > 0) "${height}p" else "${bandwidth / 1000} kbit/s"
}

data class HlsKey(val url: String, val iv: ByteArray?)

/** A part of the video. [offset] and [length] are set when several parts share one file. */
data class HlsSegment(
    val url: String,
    val seconds: Double,
    val sequence: Long,
    val key: HlsKey?,
    val offset: Long = -1L,
    val length: Long = -1L
)

sealed interface HlsPlaylist {
    /** The list of qualities, best first. */
    data class Master(val variants: List<HlsVariant>) : HlsPlaylist

    /** The parts of one quality. [header] comes before the first part of an MP4 stream. */
    data class Media(val segments: List<HlsSegment>, val header: HlsSegment?, val live: Boolean) : HlsPlaylist {
        val seconds: Double get() = segments.sumOf { it.seconds }

        /** Exact size when every part says how long it is, otherwise -1. */
        val bytes: Long get() = if (segments.all { it.length > 0L }) segments.sumOf { it.length } else -1L
    }

    /** The stream is protected (DRM) and cannot be saved. */
    data object Protected : HlsPlaylist

    companion object {
        private val attribute = Regex("""([A-Z0-9-]+)=("[^"]*"|[^,]*)""")

        fun parse(text: String, address: String): HlsPlaylist {
            val lines = text.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
            require(lines.firstOrNull()?.removePrefix("\uFEFF")?.startsWith("#EXTM3U") == true) { "This is not a video stream" }
            return if (lines.any { it.startsWith("#EXT-X-STREAM-INF") }) master(lines, address) else media(lines, address)
        }

        private fun master(lines: List<String>, address: String): Master {
            val audio = lines.filter { it.startsWith("#EXT-X-MEDIA:") }.map(::attributes)
                .filter { it["TYPE"] == "AUDIO" && it["URI"] != null }
                .groupBy { it["GROUP-ID"] }
            val variants = lines.mapIndexedNotNull { index, line ->
                if (!line.startsWith("#EXT-X-STREAM-INF")) return@mapIndexedNotNull null
                val uri = lines.drop(index + 1).firstOrNull { !it.startsWith("#") } ?: return@mapIndexedNotNull null
                val info = attributes(line)
                val sound = audio[info["AUDIO"]]?.let { group -> group.firstOrNull { it["DEFAULT"] == "YES" } ?: group.first() }
                HlsVariant(
                    url = resolve(address, uri),
                    bandwidth = info["BANDWIDTH"]?.toLongOrNull() ?: 0L,
                    height = info["RESOLUTION"]?.substringAfter('x')?.toIntOrNull() ?: 0,
                    audioUrl = sound?.get("URI")?.let { resolve(address, it) }
                )
            }
            return Master(variants.sortedWith(compareByDescending<HlsVariant> { it.height }.thenByDescending { it.bandwidth }).distinctBy { it.url })
        }

        private fun media(lines: List<String>, address: String): HlsPlaylist {
            val segments = ArrayList<HlsSegment>()
            var header: HlsSegment? = null
            var key: HlsKey? = null
            var sequence = 0L
            var seconds = 0.0
            var range: String? = null
            var nextOffset = 0L
            var ended = false

            fun part(url: String, bytes: String?): Pair<Long, Long> {
                if (bytes == null) return -1L to -1L
                val length = bytes.substringBefore('@').toLongOrNull() ?: return -1L to -1L
                val offset = bytes.substringAfter('@', "").toLongOrNull()
                    ?: if (segments.lastOrNull()?.url == url) nextOffset else 0L
                nextOffset = offset + length
                return offset to length
            }

            for (line in lines) {
                when {
                    line.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> sequence = line.substringAfter(':').trim().toLongOrNull() ?: 0L
                    line.startsWith("#EXTINF:") -> seconds = line.substringAfter(':').substringBefore(',').trim().toDoubleOrNull() ?: 0.0
                    line.startsWith("#EXT-X-BYTERANGE:") -> range = line.substringAfter(':').trim()
                    line.startsWith("#EXT-X-ENDLIST") -> ended = true
                    line.startsWith("#EXT-X-KEY:") -> {
                        val info = attributes(line)
                        key = when (info["METHOD"]) {
                            "NONE" -> null
                            "AES-128" -> {
                                if ((info["KEYFORMAT"] ?: "identity") != "identity") return Protected
                                HlsKey(resolve(address, info["URI"] ?: return Protected), info["IV"]?.let(::hex))
                            }
                            else -> return Protected
                        }
                    }
                    line.startsWith("#EXT-X-MAP:") -> {
                        val info = attributes(line)
                        val url = resolve(address, info["URI"] ?: continue)
                        val (offset, length) = part(url, info["BYTERANGE"])
                        if (header == null) header = HlsSegment(url, 0.0, sequence, key, offset, length)
                    }
                    !line.startsWith("#") -> {
                        val url = resolve(address, line)
                        val (offset, length) = part(url, range)
                        segments.add(HlsSegment(url, seconds, sequence++, key, offset, length))
                        range = null
                        seconds = 0.0
                    }
                }
            }
            return Media(segments, header, live = !ended)
        }

        private fun attributes(line: String): Map<String, String> =
            attribute.findAll(line.substringAfter(':')).associate { it.groupValues[1] to it.groupValues[2].trim('"') }

        private fun hex(text: String): ByteArray? {
            val digits = text.removePrefix("0x").removePrefix("0X").padStart(32, '0')
            return if (digits.length != 32) null else runCatching { ByteArray(16) { digits.substring(it * 2, it * 2 + 2).toInt(16).toByte() } }.getOrNull()
        }

        private fun resolve(base: String, link: String): String =
            runCatching { URI(base).resolve(link.replace(" ", "%20")).toString() }.getOrDefault(link)
    }
}
