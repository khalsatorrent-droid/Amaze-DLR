package com.khalsatorrent.amazedlr.sites

import com.khalsatorrent.amazedlr.stream.Container
import com.khalsatorrent.amazedlr.stream.HlsPlaylist
import com.khalsatorrent.amazedlr.stream.HlsSegment
import com.khalsatorrent.amazedlr.stream.StreamQuality
import com.khalsatorrent.amazedlr.stream.TrackSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/** What yt-dlp found on a page, reduced to the ways in which this app can save it. */
internal class VideoPage(
    val title: String,
    val by: String,
    val seconds: Double,
    val live: Boolean,
    /** Best first. */
    val pictures: List<Way>,
    val sound: Way?,
    val texts: List<Text>
) {
    /** One way to save the video. [id] is the same when the page is read again. */
    class Way(
        val id: String,
        val label: String,
        val extension: String,
        val quality: StreamQuality,
        val headers: Map<String, String>,
        /** Roughly how large it is, or -1. */
        val about: Long
    ) {
        /** Set when it is one finished file that only has to be fetched. */
        val file: String? = (quality.tracks.singleOrNull() as? TrackSource.File)?.url
    }

    class Text(val language: String, val name: String, val extension: String, val url: String)

    val isEmpty get() = pictures.isEmpty() && sound == null

    /** The way named [choice], or else the best one that is not larger. */
    fun way(choice: String): Way? {
        if (choice == SOUND) return sound
        val wanted = choice.substringBefore(':').toIntOrNull() ?: USUAL_HEIGHT
        return pictures.firstOrNull { it.id == choice } ?: pictures.firstOrNull { it.quality.height in 1..wanted }
            ?: pictures.firstOrNull { it.quality.height == 0 } ?: pictures.lastOrNull() ?: sound
    }

    companion object {
        const val SOUND = "sound"
        const val USUAL_HEIGHT = 1080

        /** Facebook puts "9.9K views · 339 reactions | " before the title. */
        private val COUNTS = Regex("""^(?:[\d.,]+[KMB]? (?:views|reactions|comments|shares)(?: · | \| ))+""")

        private val SOUND_FILES = setOf("m4a", "mp3", "opus", "ogg", "oga", "aac", "flac", "wav", "weba")
        private val PICTURE_FILES = setOf("mp4", "m4v", "mov", "webm", "mkv", "flv", "ogv", "3gp")
        private val ATTRIBUTES = setOf("domain", "path", "expires", "secure", "version", "httponly", "samesite", "max-age", "port")

        /**
         * Reads the answer of yt-dlp, which has one line for each video. [av1] says whether
         * this phone can put AV1 pictures into an MP4 file.
         */
        fun parse(answer: String, av1: Boolean): List<VideoPage> = answer.lineSequence().map { it.trim() }.filter { it.startsWith("{") }
            .map { page(Json.parseToJsonElement(it) as JsonObject, av1) }.toList()

        private fun page(data: JsonObject, av1: Boolean): VideoPage {
            val seconds = data.number("duration")
            val listed = (data["formats"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: listOf(data)
            val all = listed.mapIndexed { index, format -> Format(format, index) }.filter { it.usable }

            val sounds = all.filter { it.sound && !it.picture }
            val mp4Sound = sounds.filter { it.extension in setOf("m4a", "mp4") && it.audio.let { codec -> codec == null || codec.startsWith("mp4a") || codec == "aac" } }.maxWithOrNull(BEST_SOUND)
            val webmSound = sounds.filter { it.extension in setOf("webm", "weba") }.maxWithOrNull(BEST_SOUND)

            val whole = all.filter { it.picture && it.sound }.map { Choice(it, null) }
            val silent = all.filter { it.picture && !it.sound }
            val joined = silent.mapNotNull { picture ->
                val container = picture.container(av1) ?: return@mapNotNull null
                Choice(picture, (if (container == Container.WEBM) webmSound else mp4Sound) ?: return@mapNotNull null)
            }
            // A video that never had any sound is complete without it.
            val mute = if (sounds.isEmpty() && whole.isEmpty()) silent.map { Choice(it, null) } else emptyList()

            val choices = (whole + joined + mute).sortedWith(compareByDescending<Choice> { it.picture.rank }.then(EASIEST))
            val sized = choices.filter { it.picture.height > 0 }.distinctBy { it.picture.height }
            val named = choices.filter { it.picture.height == 0 && it.picture.name != null }.distinctBy { it.picture.name }
            val rest = if (sized.isEmpty() && named.isEmpty()) choices.take(1) else emptyList()

            return VideoPage(
                title = data.text("title").orEmpty().replace(COUNTS, "").ifBlank { data.text("id") ?: "video" },
                by = data.text("uploader") ?: data.text("channel") ?: "",
                seconds = seconds,
                live = data.text("is_live") == "true" || data.text("live_status") in setOf("is_live", "is_upcoming"),
                pictures = (sized + named).sortedByDescending { it.picture.rank }.ifEmpty { rest }.map { it.way(seconds) },
                sound = soundWay(sounds, mp4Sound, seconds),
                texts = texts(data)
            )
        }

        private val BEST_SOUND = compareBy<Format> { it.preference }.thenBy { it.bitrate }.thenBy { it.order }

        /** Of the same size, the one that plays on most devices and is the least work, then the best. */
        private val EASIEST = compareBy<Choice> { it.picture.extension != "mp4" }.thenBy { it.picture.exotic }
            .thenBy { it.picture.track() !is TrackSource.File || it.sound != null }.thenByDescending { it.picture.order }

        private fun soundWay(sounds: List<Format>, mp4: Format?, seconds: Double): Way? {
            if (mp4 != null) {
                return Way(SOUND, "Sound only", "m4a", StreamQuality(0, 0L, listOf(mp4.track()), seconds, Container.M4A), mp4.headers, mp4.bytes)
            }
            val file = sounds.filter { it.track() is TrackSource.File && it.extension in SOUND_FILES }.maxWithOrNull(BEST_SOUND) ?: return null
            return Way(SOUND, "Sound only", file.extension, StreamQuality(0, 0L, listOf(file.track()), seconds), file.headers, file.bytes)
        }

        private fun texts(data: JsonObject): List<Text> = (data["subtitles"] as? JsonObject).orEmpty().mapNotNull { (language, list) ->
            val offers = (list as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
            val best = offers.firstOrNull { it.text("ext") == "srt" } ?: offers.firstOrNull { it.text("ext") == "vtt" } ?: return@mapNotNull null
            val url = best.text("url")?.takeIf { it.startsWith("http") && ".m3u8" !in it } ?: return@mapNotNull null
            Text(language, best.text("name") ?: language, best.text("ext") ?: "vtt", url)
        }

        private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull
        private fun JsonObject.number(name: String): Double = (this[name] as? JsonPrimitive)?.doubleOrNull ?: 0.0

        private class Choice(val picture: Format, val sound: Format?) {
            fun way(seconds: Double): Way {
                val tracks = listOfNotNull(picture.track(), sound?.track())
                val alone = tracks.singleOrNull() is TrackSource.File
                val container = if (picture.extension == "webm") Container.WEBM else Container.MP4
                val extension = if (alone) picture.extension else container.extension
                val about = if (picture.bytes > 0L && (sound == null || sound.bytes > 0L)) picture.bytes + (sound?.bytes ?: 0L) else -1L
                val quality = StreamQuality(picture.height, picture.bitrate.toLong() * 1000L, tracks, seconds, container)
                val label = picture.name?.takeIf { picture.height == 0 } ?: quality.label
                return Way("${if (picture.height > 0) picture.height else label.lowercase()}:$extension", label, extension, quality, picture.headers, about)
            }
        }

        private class Format(private val data: JsonObject, val order: Int) {
            private val url = data.text("url").orEmpty()
            private val protocol = data.text("protocol") ?: "https"
            private val id = data.text("format_id").orEmpty()
            val extension = data.text("ext").orEmpty().lowercase()
            private val video = data.text("vcodec")?.lowercase()
            val audio = data.text("acodec")?.lowercase()
            val bitrate = data.number("tbr").takeIf { it > 0 } ?: data.number("abr")
            val preference = (data["language_preference"] as? JsonPrimitive)?.doubleOrNull ?: -1.0
            val bytes = (data.number("filesize").takeIf { it > 0 } ?: data.number("filesize_approx")).toLong().takeIf { it > 0L } ?: -1L

            /** Upright videos count by their short side, like all others. */
            val height: Int = listOf(data.number("height"), data.number("width")).map { it.toInt() }.let { (high, wide) -> if (wide > 0) minOf(high, wide) else high }

            /** Some sites only say "hd" or "sd". */
            val name: String? = id.lowercase().takeIf { it == "hd" || it == "sd" }?.uppercase()
            val rank: Int = if (height > 0) height else when (name) {
                "HD" -> 720
                "SD" -> 360
                else -> 0
            }

            val picture = video != "none" && extension !in SOUND_FILES
            val sound = audio != "none"

            /** 0 for what every phone plays. */
            val exotic = when {
                video == null || video.startsWith("avc") || video.startsWith("h264") -> 0
                video.startsWith("av01") || video.startsWith("av1") -> 2
                else -> 1
            }

            private val segments = (data["fragments"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

            val usable: Boolean = data.text("has_drm") != "true" && (picture || sound) && when {
                protocol.startsWith("m3u8") -> url.startsWith("http")
                protocol == "http_dash_segments" -> segments.isNotEmpty()
                protocol == "http" || protocol == "https" -> url.startsWith("http") && (extension in SOUND_FILES || extension in PICTURE_FILES)
                else -> false
            }

            /** What Android can put these pictures into together with sound, or null. */
            fun container(av1: Boolean): Container? = when {
                extension == "webm" -> Container.WEBM.takeIf { exotic != 2 }
                extension != "mp4" -> null
                exotic == 2 -> Container.MP4.takeIf { av1 }
                video.orEmpty().startsWith("vp") -> null
                else -> Container.MP4
            }

            fun track(): TrackSource = when {
                protocol.startsWith("m3u8") -> TrackSource.Playlist(url)
                protocol == "http_dash_segments" -> TrackSource.Parts(parts())
                // Sizes on such pages are often rounded, so the server is asked.
                else -> TrackSource.File(url)
            }

            private fun parts(): HlsPlaylist.Media {
                val base = data.text("fragment_base_url").orEmpty()
                return HlsPlaylist.Media(segments.mapIndexed { index, part ->
                    HlsSegment(part.text("url") ?: java.net.URI(base).resolve(part.text("path").orEmpty()).toString(), part.number("duration"), index.toLong(), null)
                }, header = null, live = false)
            }

            val headers: Map<String, String> = buildMap {
                (data["http_headers"] as? JsonObject)?.forEach { (name, value) ->
                    if (name.lowercase() !in setOf("accept-encoding", "range", "host", "connection", "cookie")) (value as? JsonPrimitive)?.contentOrNull?.let { put(name, it) }
                }
                cookies(data.text("cookies"))?.let { put("Cookie", it) }
            }
        }

        /** "a=1; Domain=.site.com; Path=/; b=2; …" as a browser would send it: "a=1; b=2". */
        internal fun cookies(text: String?): String? = text?.split(Regex(""";\s*"""))?.filter { part ->
            '=' in part && part.substringBefore('=').trim().lowercase() !in ATTRIBUTES
        }?.joinToString("; ") { part -> part.substringBefore('=').trim() + "=" + part.substringAfter('=').trim().removeSurrounding("\"") }?.ifBlank { null }
    }
}
