package com.khalsatorrent.amazedlr.stream

import org.w3c.dom.Element
import java.net.URI
import javax.xml.parsers.DocumentBuilderFactory

/** Reads MPEG-DASH manifests (.mpd). */
object DashManifest {
    fun parse(text: String, address: String): List<StreamQuality> {
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(text.trim().byteInputStream()).documentElement
        require(name(root) == "MPD") { "This is not a video stream" }
        if (root.getAttribute("type") == "dynamic") throw StreamRefused("This is a live broadcast. It can be saved once it has ended.")
        val total = duration(root.getAttribute("mediaPresentationDuration"))
        val base = below(address, root)
        // Advertisements are periods of their own; the video is the longest one.
        val periods = children(root, "Period")
        val period = periods.maxByOrNull { duration(it.getAttribute("duration")) } ?: throw StreamRefused("This stream has no video")
        val seconds = duration(period.getAttribute("duration")).takeIf { it > 0 } ?: total

        val sets = children(period, "AdaptationSet")
        val open = sets.filter { set -> children(set, "ContentProtection").isEmpty() && children(set, "Representation").all { children(it, "ContentProtection").isEmpty() } }
        if (open.isEmpty() && sets.isNotEmpty()) throw StreamRefused("This video is copy-protected and cannot be saved")

        fun tracks(kind: String) = open.filter { kindOf(it) == kind }
            // The main sound track before commentary and other languages.
            .sortedByDescending { set -> children(set, "Role").any { it.getAttribute("value") == "main" } }
            .flatMap { set -> children(set, "Representation").map { Rep(it, set, period, below(below(base, period), set), seconds) } }

        val sound = tracks("audio").let { all -> all.filter { it.set === all.firstOrNull()?.set }.maxByOrNull { it.bandwidth } }
        val pictures = tracks("video")
        if (pictures.isEmpty()) {
            sound ?: throw StreamRefused("This stream has no video")
            return listOf(StreamQuality(0, sound.bandwidth, listOf(sound.source()), seconds, Container.M4A))
        }
        val webm = pictures.all { "webm" in it.mime }
        return pictures.filter { ("webm" in it.mime) == webm }
            .sortedWith(compareByDescending<Rep> { it.height }.thenByDescending { it.bandwidth })
            .distinctBy { if (it.height > 0) it.height else it.bandwidth }
            .map { StreamQuality(it.height, it.bandwidth + (sound?.bandwidth ?: 0L), listOfNotNull(it.source(), sound?.source()), seconds, if (webm) Container.WEBM else Container.MP4) }
    }

    private class Rep(val element: Element, val set: Element, val period: Element, setBase: String, val seconds: Double) {
        val bandwidth = element.getAttribute("bandwidth").toLongOrNull() ?: 0L
        val height = (element.getAttribute("height").ifEmpty { set.getAttribute("height") }).toIntOrNull() ?: 0
        val mime = element.getAttribute("mimeType").ifEmpty { set.getAttribute("mimeType") }
        private val base = below(setBase, element)

        fun source(): TrackSource {
            // Each level may give defaults for the ones below it.
            val levels = listOf(element, set, period)
            val templates = levels.mapNotNull { children(it, "SegmentTemplate").firstOrNull() }
            if (templates.isNotEmpty()) return TrackSource.Parts(fromTemplate(templates))
            val list = levels.firstNotNullOfOrNull { children(it, "SegmentList").firstOrNull() } ?: return TrackSource.File(base)
            return TrackSource.Parts(fromList(list))
        }

        private fun fromTemplate(templates: List<Element>): HlsPlaylist.Media {
            fun value(name: String) = templates.firstNotNullOfOrNull { it.getAttribute(name).ifEmpty { null } }
            val media = value("media") ?: throw StreamRefused("This stream cannot be read")
            val scale = value("timescale")?.toLongOrNull() ?: 1L
            val first = value("startNumber")?.toLongOrNull() ?: 1L
            val header = value("initialization")?.let { HlsSegment(resolve(base, fill(it, 0, 0)), 0.0, 0, null) }
            val timeline = templates.firstNotNullOfOrNull { children(it, "SegmentTimeline").firstOrNull() }
            val parts = ArrayList<HlsSegment>()
            fun add(time: Long, length: Long) {
                val number = first + parts.size
                parts.add(HlsSegment(resolve(base, fill(media, number, time)), length.toDouble() / scale, number, null))
            }
            if (timeline != null) {
                var time = 0L
                val entries = children(timeline, "S")
                entries.forEachIndexed { index, entry ->
                    entry.getAttribute("t").toLongOrNull()?.let { time = it }
                    val length = entry.getAttribute("d").toLongOrNull()?.takeIf { it > 0 } ?: return@forEachIndexed
                    var repeat = entry.getAttribute("r").toLongOrNull() ?: 0L
                    if (repeat < 0) {
                        val end = entries.getOrNull(index + 1)?.getAttribute("t")?.toLongOrNull() ?: (seconds * scale).toLong()
                        repeat = ((end - time) + length - 1) / length - 1
                    }
                    for (i in 0..repeat.coerceIn(0, MAX_PARTS)) {
                        add(time, length)
                        time += length
                    }
                }
            } else {
                val length = value("duration")?.toLongOrNull()?.takeIf { it > 0 } ?: throw StreamRefused("This stream cannot be read")
                val count = Math.ceil(seconds * scale / length).toLong().coerceIn(1, MAX_PARTS)
                for (i in 0 until count) add(i * length, length)
            }
            return HlsPlaylist.Media(parts, header, live = false)
        }

        private fun fromList(list: Element): HlsPlaylist.Media {
            fun part(element: Element, link: String, range: String, number: Long): HlsSegment {
                val url = element.getAttribute(link).let { if (it.isEmpty()) base else resolve(base, it) }
                val bytes = element.getAttribute(range).split('-').mapNotNull(String::toLongOrNull)
                return if (bytes.size == 2) HlsSegment(url, 0.0, number, null, bytes[0], bytes[1] - bytes[0] + 1) else HlsSegment(url, 0.0, number, null)
            }
            val header = children(list, "Initialization").firstOrNull()?.let { part(it, "sourceURL", "range", 0) }
            return HlsPlaylist.Media(children(list, "SegmentURL").mapIndexed { i, it -> part(it, "media", "mediaRange", i.toLong()) }, header, live = false)
        }

        private fun fill(template: String, number: Long, time: Long): String =
            placeholder.replace(template) { match ->
                val value = when (match.groupValues[1]) {
                    "RepresentationID" -> return@replace element.getAttribute("id")
                    "Number" -> number
                    "Time" -> time
                    "Bandwidth" -> bandwidth
                    else -> return@replace "$"
                }
                value.toString().padStart(match.groupValues[2].toIntOrNull() ?: 1, '0')
            }
    }

    private const val MAX_PARTS = 50_000L
    private val placeholder = Regex("""\$(RepresentationID|Number|Time|Bandwidth|)(?:%0(\d+)d)?\$""")
    private val iso = Regex("""P(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:([\d.]+)S)?)?""")

    internal fun duration(text: String): Double {
        val match = iso.matchEntire(text) ?: return 0.0
        val (days, hours, minutes, seconds) = match.destructured
        return (days.toDoubleOrNull() ?: 0.0) * 86_400 + (hours.toDoubleOrNull() ?: 0.0) * 3_600 + (minutes.toDoubleOrNull() ?: 0.0) * 60 + (seconds.toDoubleOrNull() ?: 0.0)
    }

    private fun kindOf(set: Element): String {
        val first = children(set, "Representation").firstOrNull()
        return set.getAttribute("contentType").ifEmpty { set.getAttribute("mimeType").ifEmpty { first?.getAttribute("mimeType").orEmpty() } }.substringBefore('/')
    }

    private fun name(element: Element) = element.tagName.substringAfter(':')

    private fun children(parent: Element, name: String): List<Element> {
        val nodes = parent.childNodes
        return (0 until nodes.length).mapNotNull { nodes.item(it) as? Element }.filter { name(it) == name }
    }

    private fun below(base: String, element: Element): String =
        children(element, "BaseURL").firstOrNull()?.textContent?.trim()?.let { resolve(base, it) } ?: base

    private fun resolve(base: String, link: String): String =
        runCatching { URI(base).resolve(link.replace(" ", "%20")).toString() }.getOrDefault(link)
}
