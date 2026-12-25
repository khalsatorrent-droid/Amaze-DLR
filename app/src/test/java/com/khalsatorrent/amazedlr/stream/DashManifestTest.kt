package com.khalsatorrent.amazedlr.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DashManifestTest {
    private val address = "https://video.example/show/manifest.mpd?token=1"

    private fun parts(quality: StreamQuality, track: Int) = (quality.tracks[track] as TrackSource.Parts).media

    @Test
    fun readsNumberedPartsAndSeparateSound() {
        val list = DashManifest.parse(
            """
            <?xml version="1.0"?>
            <MPD xmlns="urn:mpeg:dash:schema:mpd:2011" type="static" mediaPresentationDuration="PT1M1.5S">
              <Period><BaseURL>media/</BaseURL>
                <AdaptationSet contentType="video" mimeType="video/mp4">
                  <SegmentTemplate media="${'$'}RepresentationID${'$'}/${'$'}Number%05d${'$'}.m4s" initialization="${'$'}RepresentationID${'$'}/init.mp4" startNumber="3" timescale="1000" duration="10000"/>
                  <Representation id="v1" bandwidth="800000" height="360"/>
                  <Representation id="v2" bandwidth="4000000" height="1080"/>
                </AdaptationSet>
                <AdaptationSet mimeType="audio/mp4">
                  <Representation id="a1" bandwidth="64000"><SegmentTemplate media="a-${'$'}Time${'$'}.m4s" initialization="a-init.mp4" timescale="1">
                    <SegmentTimeline><S t="0" d="20" r="2"/><S d="2"/></SegmentTimeline></SegmentTemplate></Representation>
                </AdaptationSet>
              </Period>
            </MPD>
            """.trimIndent(),
            address
        )
        assertEquals(listOf(1080, 360), list.map { it.height })
        assertEquals(61.5, list[0].seconds, 0.01)
        val video = parts(list[0], 0)
        assertEquals("https://video.example/show/media/v2/init.mp4", video.header!!.url)
        assertEquals(7, video.segments.size)
        assertEquals("https://video.example/show/media/v2/00003.m4s", video.segments.first().url)
        assertEquals("https://video.example/show/media/v2/00009.m4s", video.segments.last().url)
        val sound = parts(list[0], 1)
        assertEquals(listOf("a-0.m4s", "a-20.m4s", "a-40.m4s", "a-60.m4s"), sound.segments.map { it.url.substringAfterLast('/') })
    }

    @Test
    fun readsWholeFiles() {
        val list = DashManifest.parse(
            """
            <MPD mediaPresentationDuration="PT10S"><Period>
              <AdaptationSet contentType="video"><Representation id="1" mimeType="video/mp4" height="480" bandwidth="1"><BaseURL>DASH_480.mp4</BaseURL><SegmentBase indexRange="1-2"/></Representation></AdaptationSet>
              <AdaptationSet contentType="audio"><Representation id="2" mimeType="audio/mp4" bandwidth="1"><BaseURL>DASH_audio.mp4</BaseURL></Representation></AdaptationSet>
            </Period></MPD>
            """.trimIndent(),
            address
        )
        assertEquals(
            listOf(TrackSource.File("https://video.example/show/DASH_480.mp4"), TrackSource.File("https://video.example/show/DASH_audio.mp4")),
            list.single().tracks
        )
    }

    @Test
    fun refusesLiveAndProtectedStreams() {
        val live = runCatching { DashManifest.parse("""<MPD type="dynamic"><Period/></MPD>""", address) }.exceptionOrNull()
        assertTrue(live is StreamRefused && "live" in live.message!!)
        val locked = runCatching {
            DashManifest.parse("""<MPD><Period><AdaptationSet contentType="video"><ContentProtection schemeIdUri="x"/><Representation id="1"/></AdaptationSet></Period></MPD>""", address)
        }.exceptionOrNull()
        assertTrue(locked is StreamRefused && "protected" in locked.message!!)
    }
}
