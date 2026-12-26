package com.khalsatorrent.amazedlr.sites

import com.khalsatorrent.amazedlr.stream.Container
import com.khalsatorrent.amazedlr.stream.TrackSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The kinds of answers that yt-dlp gave for real pages of these sites in December 2026. */
class VideoPageTest {
    private fun format(id: String, vararg more: Pair<String, Any?>): String {
        val all = linkedMapOf<String, Any?>("format_id" to id, "url" to "https://cdn.test/$id", "protocol" to "https", "ext" to "mp4") + more
        return all.entries.joinToString(",", "{", "}") { (name, value) -> "\"$name\":" + if (value is String && !value.startsWith("[") && !value.startsWith("{")) "\"${value.replace("\"", "\\\"")}\"" else "$value" }
    }

    private fun page(vararg formats: String, more: String = "", av1: Boolean = false) =
        VideoPage.parse("""{"id":"1","title":"A title","uploader":"Someone","duration":27.5,$more"formats":[${formats.joinToString(",")}]}""", av1).single()

    @Test
    fun `instagram has the same video whole without a size and apart with sizes`() {
        val page = page(
            format("sound", "ext" to "m4a", "vcodec" to "none", "acodec" to "mp4a.40.5", "tbr" to 60),
            format("0", "vcodec" to null, "acodec" to null),
            format("dash-1v", "vcodec" to "avc1.64001F", "acodec" to "none", "width" to 720, "height" to 1280, "tbr" to 500),
            format("dash-2v", "vcodec" to "avc1.64001F", "acodec" to "none", "width" to 720, "height" to 1280, "tbr" to 1900),
            format("dash-3v", "vcodec" to "avc1.640028", "acodec" to "none", "width" to 1080, "height" to 1920, "tbr" to 3000)
        )
        assertEquals(listOf("1080p", "720p"), page.pictures.map { it.label })
        assertEquals(listOf("https://cdn.test/dash-2v", "https://cdn.test/sound"), page.pictures[1].quality.tracks.map { (it as TrackSource.File).url })
        assertNull("two files have to be joined", page.pictures[0].file)
        assertEquals("https://cdn.test/sound", page.sound?.file)
        assertEquals("m4a", page.sound?.extension)
    }

    @Test
    fun `a video that never had sound is complete`() {
        val page = page(format("0", "vcodec" to null, "acodec" to "none"), format("dash", "vcodec" to "avc1.64001F", "acodec" to "none", "height" to 640))
        assertEquals(listOf("640p"), page.pictures.map { it.label })
        assertEquals("https://cdn.test/dash", page.pictures.single().file)
        assertNull(page.sound)
    }

    @Test
    fun `tiktok needs its cookie and has a marked copy without a size`() {
        val cookies = "tt_chain_token=\"abc==\"; Domain=.tiktok.com; Path=/; Secure; Expires=1814000000; ttwid=1%7Cx; Domain=.tiktok.com; Path=/"
        val page = page(
            format("download", "vcodec" to "h264", "acodec" to "aac", "cookies" to cookies),
            format("h264_540p_1", "vcodec" to "h264", "acodec" to "aac", "width" to 576, "height" to 1024, "tbr" to 293, "filesize" to 1007170, "cookies" to cookies),
            format("h264_540p_2", "vcodec" to "h264", "acodec" to "aac", "width" to 576, "height" to 1024, "tbr" to 800, "filesize" to 2748647, "cookies" to cookies, "http_headers" to """{"Referer":"https://www.tiktok.com/","Accept-Encoding":"gzip"}"""),
            format("bytevc1", "vcodec" to "h265", "acodec" to "aac", "width" to 576, "height" to 1024, "tbr" to 331, "cookies" to cookies)
        )
        val way = page.pictures.single()
        assertEquals("https://cdn.test/h264_540p_2", way.file)
        assertEquals(mapOf("Referer" to "https://www.tiktok.com/", "Cookie" to "tt_chain_token=abc==; ttwid=1%7Cx"), way.headers)
        assertEquals(2748647L, way.about)
        assertEquals("576:mp4", way.id)
    }

    @Test
    fun `x offers files before streams of the same size`() {
        val page = page(
            format("http-832", "height" to 360, "tbr" to 832), format("http-2176", "height" to 720, "tbr" to 2176),
            format("hls-2176", "protocol" to "m3u8_native", "vcodec" to "avc1.4d0020", "acodec" to "mp4a.40.2", "height" to 720, "tbr" to 2176)
        )
        assertEquals(listOf("https://cdn.test/http-2176", "https://cdn.test/http-832"), page.pictures.map { it.file })
        assertEquals("360:mp4", page.way("480:mp4")?.id)
        assertEquals("720:mp4", page.way("")?.id)
    }

    @Test
    fun `facebook names its ready-made files, and newer pictures depend on the phone`() {
        val formats = arrayOf(
            format("a", "ext" to "m4a", "vcodec" to "none", "acodec" to "mp4a.40.29", "tbr" to 49), format("sd"), format("hd"),
            format("1v", "vcodec" to "av01.0.04M.08", "acodec" to "none", "height" to 848), format("2v", "vcodec" to "vp09.00.40.08", "acodec" to "none", "height" to 1080)
        )
        assertEquals(listOf("HD", "SD"), page(*formats).pictures.map { it.label })
        assertEquals(listOf("848p", "HD", "SD"), page(*formats, av1 = true).pictures.map { it.label })
        assertEquals("hd:mp4", page(*formats).way("1080:mp4")?.id)
    }

    @Test
    fun `streams with separate sound are joined`() {
        val page = page(
            format("hls-audio0", "protocol" to "m3u8_native", "vcodec" to "none", "acodec" to null),
            format("hls-740", "protocol" to "m3u8_native", "vcodec" to "avc1.64001f", "acodec" to "none", "height" to 360),
            more = """"subtitles":{"en":[{"ext":"vtt","url":"https://cdn.test/en.vtt","name":"English"}],"hi":[{"ext":"json","url":"https://cdn.test/hi"}]},"""
        )
        assertEquals(listOf(TrackSource.Playlist("https://cdn.test/hls-740"), TrackSource.Playlist("https://cdn.test/hls-audio0")), page.pictures.single().quality.tracks)
        assertEquals(listOf("en" to "English"), page.texts.map { it.language to it.name })
    }

    @Test
    fun `webm pictures only go with webm sound`() {
        val page = page(
            format("opus", "ext" to "webm", "vcodec" to "none", "acodec" to "opus"), format("webm-2", "ext" to "webm", "vcodec" to "vp9", "acodec" to "none", "height" to 1080),
            format("mp4", "height" to 480)
        )
        assertEquals(listOf("webm", "mp4"), page.pictures.map { it.extension })
        assertEquals(Container.WEBM, page.pictures[0].quality.container)
    }

    @Test
    fun `sound pages give a sound file`() {
        val page = page(format("mp3", "ext" to "mp3", "vcodec" to "none", "acodec" to "mp3", "abr" to 128), format("opus", "ext" to "opus", "vcodec" to null, "acodec" to "opus", "height" to 0, "abr" to 64))
        assertTrue(page.pictures.isEmpty())
        assertEquals("mp3", page.way("")?.extension)
        assertFalse(page.isEmpty)
    }

    @Test
    fun `protected and unknown kinds are left out, and parts are listed`() {
        val page = page(
            format("drm", "protocol" to "m3u8_native", "has_drm" to true, "height" to 1080), format("story", "ext" to "mhtml", "protocol" to "mhtml", "height" to 90),
            format("dash", "protocol" to "http_dash_segments", "height" to 720, "fragment_base_url" to "https://cdn.test/x/", "fragments" to """[{"path":"init.mp4"},{"path":"1.m4s","duration":4.0}]""")
        )
        val parts = (page.pictures.single().quality.tracks.single() as TrackSource.Parts).media
        assertEquals(listOf("https://cdn.test/x/init.mp4", "https://cdn.test/x/1.m4s"), parts.segments.map { it.url })
    }

    @Test
    fun `counts before a title are left out`() {
        fun title(text: String) = VideoPage.parse("""{"title":"$text","formats":[${format("0")}]}""", false).single().title
        assertEquals("When you help", title("9.9K views · 339 reactions | When you help"))
        assertEquals("100 views of Delhi", title("100 views of Delhi"))
    }

    @Test
    fun `a post with several videos has one line for each`() {
        val line = """{"id":"1","title":"Post","formats":[${format("0")}]}"""
        assertEquals(2, VideoPage.parse("$line\nWARNING: something\n$line\n", false).size)
    }
}
