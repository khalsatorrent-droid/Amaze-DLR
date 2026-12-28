package com.khalsatorrent.amazedlr.browser

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream

/**
 * What a page gets instead of an ad. An error would tell the page that something is blocked,
 * so it gets an ordinary answer that does nothing: an empty script, a clear picture, or a
 * small script that says "no ad available" the way the ad network would.
 */
class StandIns(private val read: (String) -> String) {
    class Reply(val mime: String, val data: ByteArray)

    private val scripts = ConcurrentHashMap<String, ByteArray>()

    /** [name] is what a filter list asks for; without one, the address and kind decide. */
    fun reply(url: String, loads: Int, name: String?): Reply {
        name?.let { byName(it) }?.let { return it }
        BY_ADDRESS.firstOrNull { it.first.containsMatchIn(url) }?.takeIf { loads and (Loads.SCRIPT or Loads.DATA) != 0 }?.let { return script(it.second) }
        return when {
            loads and Loads.FRAME != 0 && loads and Loads.DATA == 0 -> PAGE
            loads and Loads.IMAGE != 0 -> Reply("image/gif", CLEAR_GIF)
            loads and Loads.STYLE != 0 -> Reply("text/css", EMPTY)
            loads and Loads.SCRIPT != 0 -> Reply("application/javascript", EMPTY)
            loads and Loads.MEDIA != 0 -> SILENCE
            url.substringBefore('?').endsWith(".json") -> JSON
            else -> Reply("text/plain", EMPTY)
        }
    }

    private fun byName(name: String): Reply? {
        val key = name.removePrefix("blank-").removePrefix("noop-").removePrefix("noop").removeSuffix(".js").lowercase()
        SCRIPT_NAMES[key]?.let { return script(it) }
        return when {
            key == "js" || key == "" || key == "js.js" -> Reply("application/javascript", EMPTY)
            key == "text" || key == ".txt" || key == "empty" -> Reply("text/plain", EMPTY)
            key == "css" || key == ".css" -> Reply("text/css", EMPTY)
            key == "frame" || key == ".html" || key == "html" || key == "click2load.html" -> PAGE
            key == "json" || key == ".json" -> JSON
            key.startsWith("mp3") || key.endsWith(".mp3") || key.startsWith("mp4") || key.endsWith(".mp4") -> SILENCE
            key.startsWith("vast") -> Reply("text/xml", "<VAST version=\"3.0\"></VAST>".toByteArray())
            key.startsWith("vmap") -> Reply("text/xml", "<vmap:VMAP xmlns:vmap=\"http://www.iab.net/videosuite/vmap\" version=\"1.0\"></vmap:VMAP>".toByteArray())
            key.startsWith("1x1") -> Reply("image/gif", CLEAR_GIF)
            else -> SIZE.find(key)?.let { Reply("image/png", clearPicture(it.groupValues[1].toInt(), it.groupValues[2].toInt())) }
        }
    }

    /** Without its comments, because a page can read what it gets. */
    private fun script(file: String): Reply = Reply("application/javascript", scripts.getOrPut(file) {
        runCatching { read("browser/stand-ins/$file.js").lineSequence().filterNot { it.startsWith("//") }.joinToString("\n").toByteArray() }.getOrDefault(EMPTY)
    })

    companion object {
        private val EMPTY = ByteArray(0)
        private val PAGE = Reply("text/html", "<!DOCTYPE html><html><head><title></title></head><body></body></html>".toByteArray())
        private val JSON = Reply("application/json", "{}".toByteArray())
        private val SIZE = Regex("""^(\d{1,3})x(\d{1,3})\.png$""")

        private val CLEAR_GIF = intArrayOf(
            0x47, 0x49, 0x46, 0x38, 0x39, 0x61, 1, 0, 1, 0, 0x80, 0, 0, 0, 0, 0, 0xff, 0xff, 0xff,
            0x21, 0xf9, 4, 1, 0, 0, 0, 0, 0x2c, 0, 0, 0, 0, 1, 0, 1, 0, 0, 2, 1, 0x44, 0, 0x3b
        ).map { it.toByte() }.toByteArray()

        /** A tenth of a second of nothing, which players take whatever the name of the file says. */
        private val SILENCE: Reply = run {
            val samples = 800
            val out = ByteArrayOutputStream()
            fun text(value: String) = out.write(value.toByteArray())
            fun number(value: Int, bytes: Int) = repeat(bytes) { out.write(value shr (8 * it) and 0xff) }
            text("RIFF"); number(36 + samples, 4); text("WAVEfmt "); number(16, 4); number(1, 2); number(1, 2)
            number(8000, 4); number(8000, 4); number(1, 2); number(8, 2); text("data"); number(samples, 4)
            repeat(samples) { out.write(0x80) }
            Reply("audio/wav", out.toByteArray())
        }

        /** A clear PNG of a certain size, for pages that look at the size. */
        internal fun clearPicture(width: Int, height: Int): ByteArray {
            val file = ByteArrayOutputStream()
            val out = DataOutputStream(file)
            out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a))
            fun part(name: String, data: ByteArray) {
                val body = name.toByteArray() + data
                out.writeInt(data.size)
                out.write(body)
                out.writeInt(CRC32().apply { update(body) }.value.toInt())
            }
            val head = ByteArrayOutputStream()
            DataOutputStream(head).apply { writeInt(width); writeInt(height); write(byteArrayOf(8, 6, 0, 0, 0)) }
            part("IHDR", head.toByteArray())
            val pixels = ByteArrayOutputStream()
            DeflaterOutputStream(pixels).use { it.write(ByteArray((width * 4 + 1) * height)) }
            part("IDAT", pixels.toByteArray())
            part("IEND", EMPTY)
            return file.toByteArray()
        }

        /** Names from filter lists, without "noop" and ".js". */
        private val SCRIPT_NAMES = mapOf(
            "googlesyndication_adsbygoogle" to "adsense", "googlesyndication.com/adsbygoogle" to "adsense",
            "googletagservices_gpt" to "gpt", "googletagservices.com/gpt" to "gpt",
            "google-ima" to "ima", "google-ima3" to "ima",
            "google-analytics_analytics" to "analytics", "google-analytics.com/analytics" to "analytics", "google-analytics_ga" to "analytics",
            "google-analytics.com/ga" to "analytics", "google-analytics_cx_api" to "analytics", "google-analytics.com/cx/api" to "analytics",
            "googletagmanager_gtm" to "tags", "googletagmanager.com/gtm" to "tags",
            "amazon_apstag" to "apstag", "amazon_ads" to "apstag", "amazon-adsystem.com/aax2/amzn_ads" to "apstag",
            "fuckadblock.js-3.2.0" to "calm", "nofab" to "calm", "nobab" to "calm", "nobab2" to "calm",
            "prebid-ads" to "can-run", "doubleclick_instream_ad_status" to "ad-status",
            "popads" to "popads", "popads.net" to "popads", "popads-dummy" to "popads",
            "scorecardresearch_beacon" to "beacon", "scorecardresearch.com/beacon" to "beacon", "chartbeat" to "beacon",
            "fingerprint2" to "fingerprint", "fingerprint3" to "fingerprint"
        )

        private val BY_ADDRESS = listOf(
            Regex("""/adsbygoogle\.js""") to "adsense",
            Regex("""/tag/js/gpt\.js|/tag/js/gpt_mobile\.js""") to "gpt",
            Regex("""imasdk\.googleapis\.com/js/sdkloader/ima3""") to "ima",
            Regex("""google-analytics\.com/(?:analytics|ga|urchin)\.js""") to "analytics",
            Regex("""googletagmanager\.com/(?:gtm|gtag/js)""") to "tags",
            Regex("""/aax2/(?:apstag|amzn_ads)""") to "apstag",
            Regex("""doubleclick\.net/instream/ad_status\.js""") to "ad-status",
            Regex("""(?:fuck|block|sniff)adblock[\w.-]*\.js""", RegexOption.IGNORE_CASE) to "calm",
            Regex("""scorecardresearch\.com/|static\.chartbeat\.com/""") to "beacon"
        )
    }
}
