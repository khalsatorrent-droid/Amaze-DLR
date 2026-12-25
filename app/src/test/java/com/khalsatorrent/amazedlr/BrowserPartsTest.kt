package com.khalsatorrent.amazedlr

import com.khalsatorrent.amazedlr.browser.HostBlocker
import com.khalsatorrent.amazedlr.browser.MediaFinder
import com.khalsatorrent.amazedlr.browser.MediaKind
import com.khalsatorrent.amazedlr.browser.SearchEngine
import com.khalsatorrent.amazedlr.browser.WebAddress
import com.khalsatorrent.amazedlr.core.RequestHeaders
import com.khalsatorrent.amazedlr.network.HttpRangeReader
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserPartsTest {
    @Test
    fun typedTextBecomesAnAddressOrASearch() {
        fun open(text: String) = WebAddress.from(text, SearchEngine.DUCKDUCKGO)
        assertEquals("https://example.com/a?b=c", open(" https://example.com/a?b=c "))
        assertEquals("https://example.co.in/path", open("example.co.in/path"))
        assertEquals("http://192.168.1.5:8080/", open("192.168.1.5:8080/"))
        assertEquals("https://duckduckgo.com/?q=big+buck+bunny", open("big buck bunny"))
        assertEquals("https://duckduckgo.com/?q=weather", open("weather"))
        assertNull(open("   "))
        assertEquals("example.com", WebAddress.hostOf("https://user:pw@Example.com:8443/x?y#z"))
        assertEquals("example.com/x", WebAddress.pretty("https://www.example.com/x/"))
    }

    @Test
    fun blockingCoversSubdomainsButNotLookAlikes() {
        val lines = "# comment\n0.0.0.0 ads.example # note\n127.0.0.1\ttracker.test\nplain.example\n0.0.0.0 0.0.0.0\n::1 localhost\n"
        val blocker = HostBlocker(HostBlocker.parse(lines.lineSequence()))
        for (host in listOf("ads.example", "a.b.ads.example", "TRACKER.test", "plain.example", "x.doubleclick.net")) assertTrue(host, blocker.blocks(host))
        for (host in listOf("example", "notads.example", "ads.example.org", "localhost", "")) assertFalse(host, blocker.blocks(host))
    }

    @Test
    fun mediaIsRecognised_andNamedAfterThePageWhenTheFileNameSaysNothing() {
        assertEquals(MediaKind.VIDEO, MediaFinder.kindOf("https://a.example/v/clip.MP4?token=1"))
        assertEquals(MediaKind.STREAM, MediaFinder.kindOf("https://a.example/hls/master.m3u8"))
        assertEquals(MediaKind.AUDIO, MediaFinder.kindOf("https://a.example/song.mp3#t"))
        assertNull(MediaFinder.kindOf("https://a.example/segment12.ts"))
        assertNull(MediaFinder.kindOf("https://a.example/page.html"))
        assertEquals("holiday-in-goa.mp4", MediaFinder.find("https://a.example/holiday-in-goa.mp4", "Some page")!!.name)
        assertEquals("My holiday.mp4", MediaFinder.find("https://a.example/video.mp4", "My holiday")!!.name)
        assertNull(MediaFinder.find("blob:https://a.example/1", "x", "video/mp4"))
    }

    @Test
    fun mediaIsTheVideoAndNotItsPieces() {
        assertNull(MediaFinder.kindOf("https://a.example/v/seg-12.mp4", "video/mp4"))
        assertNull(MediaFinder.kindOf("https://a.example/v/init.mp4"))
        assertEquals(MediaKind.VIDEO, MediaFinder.kindOf("https://a.example/partner-interview.mp4"))
        assertEquals(MediaKind.STREAM, MediaFinder.kindOf("https://a.example/get?id=7", "application/vnd.apple.mpegurl; charset=utf-8"))
        assertEquals("https://a.example/v.mp4?sig=1", MediaFinder.whole("https://a.example/v.mp4?sig=1&bytestart=0&byteend=999"))
        assertTrue(MediaFinder.same("https://a.example/clip.mp4?t=1", "https://a.example/clip.mp4?t=2"))
        assertFalse(MediaFinder.same("https://a.example/video.mp4?id=1", "https://a.example/video.mp4?id=2"))
        assertEquals("My holiday.mp4", MediaFinder.find("https://a.example/9f3c0a7be2d1f0.mp4", "My holiday")!!.name)
    }

    @Test
    fun loginsNeverUseAnUnencryptedProxy() {
        val login = mapOf("User-Agent" to "x", "cookie" to "session=1")
        assertTrue(RequestHeaders.canUseProxies("https://a.example/f", login))
        assertFalse(RequestHeaders.canUseProxies("http://a.example/f", login))
        assertTrue(RequestHeaders.canUseProxies("http://a.example/f", mapOf("Referer" to "x")))
        val proxy = com.khalsatorrent.amazedlr.core.ProxyCandidate("http://1.2.3.4:80", "http", "1.2.3.4", 80)
        assertThrows(IllegalStateException::class.java) { HttpRangeReader.forLane("http://a.example/f", proxy, login) }
    }

    @Test
    fun loginsAreNotCarriedToAnotherSiteByARedirect() {
        MockWebServer().use { other ->
            MockWebServer().use { site ->
                other.start()
                site.start()
                // Same machine, but "127.0.0.1" and "localhost" are different hosts.
                val target = "http://127.0.0.1:${other.port}/file"
                site.enqueue(MockResponse().setResponseCode(302).setHeader("Location", target))
                other.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 0-1/2").setBody("ok"))
                val headers = mapOf("Cookie" to "session=1", "Referer" to "http://page.example/", "User-Agent" to "Phone")
                HttpRangeReader.direct("http://localhost:${site.port}/get", headers).openRange(0, 1).use { it.read(ByteArray(2)) }
                val first = site.takeRequest()
                assertEquals("session=1", first.getHeader("Cookie"))
                assertEquals("Phone", first.getHeader("User-Agent"))
                val second = other.takeRequest()
                assertNull(second.getHeader("Cookie"))
                assertEquals("http://page.example/", second.getHeader("Referer"))
            }
        }
    }
}
