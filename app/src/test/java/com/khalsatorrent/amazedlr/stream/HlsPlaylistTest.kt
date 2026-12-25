package com.khalsatorrent.amazedlr.stream

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HlsPlaylistTest {
    private val address = "https://video.example/show/master.m3u8?token=1"

    @Test
    fun listsQualitiesBestFirstWithTheirSound() {
        val list = HlsPlaylist.parse(
            """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="English, original",DEFAULT=NO,URI="sound/en.m3u8"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="Hindi",DEFAULT=YES,URI="sound/hi.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360,CODECS="avc1.4d,mp4a.40.2",AUDIO="a"
            360/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080,AUDIO="a"
            /hd/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2500000,RESOLUTION=1280x720
            https://cdn.example/720.m3u8
            """.trimIndent(),
            address
        ) as HlsPlaylist.Master
        assertEquals(listOf(1080, 720, 360), list.variants.map { it.height })
        assertEquals("https://video.example/hd/index.m3u8", list.variants[0].url)
        assertEquals("https://video.example/show/sound/hi.m3u8", list.variants[0].audioUrl)
        assertNull(list.variants[1].audioUrl)
        assertEquals("https://video.example/show/360/index.m3u8", list.variants[2].url)
    }

    @Test
    fun readsPartsKeysAndNumbers() {
        val list = HlsPlaylist.parse(
            """
            #EXTM3U
            #EXT-X-MEDIA-SEQUENCE:7
            #EXTINF:9.5,first
            a.ts
            #EXT-X-KEY:METHOD=AES-128,URI="key.bin",IV=0x0000000000000000000000000000000A
            #EXTINF:10,
            b.ts
            #EXT-X-KEY:METHOD=NONE
            #EXTINF:3,
            c.ts
            #EXT-X-ENDLIST
            """.trimIndent(),
            address
        ) as HlsPlaylist.Media
        assertFalse(list.live)
        assertEquals(listOf(7L, 8L, 9L), list.segments.map { it.sequence })
        assertEquals(22.5, list.seconds, 0.01)
        assertNull(list.segments[0].key)
        assertEquals("https://video.example/show/key.bin", list.segments[1].key!!.url)
        assertArrayEquals(ByteArray(16).also { it[15] = 10 }, list.segments[1].key!!.iv)
        assertNull(list.segments[2].key)
    }

    @Test
    fun readsPartsThatShareOneFile() {
        val list = HlsPlaylist.parse(
            """
            #EXTM3U
            #EXT-X-MAP:URI="all.mp4",BYTERANGE="100@0"
            #EXTINF:4,
            #EXT-X-BYTERANGE:500@100
            all.mp4
            #EXTINF:4,
            #EXT-X-BYTERANGE:300
            all.mp4
            #EXT-X-ENDLIST
            """.trimIndent(),
            address
        ) as HlsPlaylist.Media
        assertEquals(0L to 100L, list.header!!.let { it.offset to it.length })
        assertEquals(listOf(100L to 500L, 600L to 300L), list.segments.map { it.offset to it.length })
    }

    @Test
    fun recognisesLiveAndProtectedStreams() {
        assertTrue((HlsPlaylist.parse("#EXTM3U\n#EXTINF:4,\na.ts", address) as HlsPlaylist.Media).live)
        assertEquals(
            HlsPlaylist.Protected,
            HlsPlaylist.parse("#EXTM3U\n#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"skd://x\",KEYFORMAT=\"com.apple.streamingkeydelivery\"\n#EXTINF:4,\na.ts", address)
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun refusesOtherPages() {
        HlsPlaylist.parse("<html>Not found</html>", address)
    }
}
