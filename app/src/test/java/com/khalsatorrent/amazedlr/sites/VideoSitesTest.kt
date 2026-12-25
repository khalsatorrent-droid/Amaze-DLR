package com.khalsatorrent.amazedlr.sites

import com.khalsatorrent.amazedlr.stream.StreamRefused
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoSitesTest {
    private fun siteOf(url: String) = VideoSites.all.filter { it.handles(url) }.map { it.id }

    @Test
    fun `links to posts are known`() {
        val links = mapOf(
            "https://www.instagram.com/reel/Chunk8-jurw/?igsh=abc" to "instagram", "https://instagram.com/someone/p/aye83DjauH/" to "instagram",
            "https://www.instagram.com/share/reel/BAabc123" to "instagram", "https://x.com/i/status/719944021058060289?s=20" to "x",
            "https://twitter.com/starwars/status/665052190608723968" to "x", "https://vm.tiktok.com/ZSe4FqkKd/" to "tiktok",
            "https://www.tiktok.com/@patrox/video/6742501081818877190" to "tiktok", "https://www.facebook.com/share/v/1AbCdEf/" to "facebook",
            "https://m.facebook.com/watch/?v=274175099429670" to "facebook", "https://fb.watch/abc123/" to "facebook",
            "https://www.reddit.com/r/videos/comments/6rrwyj/that/" to "reddit", "https://www.reddit.com/r/videos/s/AbCdEf" to "reddit",
            "https://vimeo.com/76979871" to "vimeo", "https://dai.ly/x5kesuj" to "dailymotion", "https://clips.twitch.tv/FaintLightGullWholeWheat" to "twitch",
            "https://in.pinterest.com/pin/664281013778109217/" to "pinterest", "https://pin.it/4AbCdEfG" to "pinterest", "https://soundcloud.com/ethmusic/lostin-powers-she-so-heavy" to "soundcloud",
            "https://archive.org/details/Cops1922" to "archive", "https://vk.com/video205387401_165548505" to "vk"
        )
        links.forEach { (link, id) -> assertEquals(link, listOf(id), siteOf(link)) }
    }

    @Test
    fun `other pages of these sites are left alone`() {
        listOf(
            "https://www.instagram.com/", "https://www.instagram.com/someone/", "https://x.com/home", "https://x.com/starwars", "https://www.tiktok.com/@patrox", "https://www.facebook.com/someone",
            "https://www.pinterest.com/someone/", "https://soundcloud.com/discover", "https://soundcloud.com/ethmusic/sets", "https://www.reddit.com/r/videos/", "https://notx.com/a/status/1",
            "https://imgur.com/", "ftp://x.com/a/status/1", "https://evil.test/?u=https://x.com/a/status/1"
        ).forEach { assertTrue(it, siteOf(it).isEmpty()) }
    }

    @Test
    fun `names on the list are different`() {
        val ids = VideoSites.all.map { it.id } + listOf("youtube", "page")
        assertEquals(ids.size, ids.toSet().size)
        assertEquals("page", Sites.byId("page")?.id)
        assertFalse(Sites.of("https://example.com/a/page") != null)
    }

    @Test
    fun `what yt-dlp says becomes what it means`() {
        fun kind(text: String) = YtDlp.understand(text, "site.test")
        assertTrue(kind("ERROR: [Instagram] abc: Requested content is not available, rate-limit reached or login required. Use --cookies") is YtDlp.NeedsLogin)
        assertTrue(kind("ERROR: [Reddit] 6rrwyj: Account authentication is required. Use --cookies-from-browser or --cookies for the authentication.") is YtDlp.NeedsLogin)
        assertTrue(kind("ERROR: [BiliBili] 1: Unable to download webpage: HTTP Error 412: Precondition Failed") is YtDlp.Unreadable)
        assertTrue(kind("ERROR: [SnapchatSpotlight] W7: Unable to extract next.js data; please report this issue on https://github.com/yt-dlp") is YtDlp.Unreadable)
        val bot = kind("ERROR: [youtube] aqz: Sign in to confirm you’re not a bot. Use --cookies-from-browser or --cookies")
        assertTrue(bot is StreamRefused && bot !is YtDlp.NeedsLogin)
        assertFalse(kind("ERROR: Unable to download webpage: <urlopen error [Errno 7] No address associated with hostname>") is StreamRefused)
        assertEquals("There is no video in this post", kind("ERROR: [Instagram] abc: There is no video in this post").message)
    }

    @Test
    fun `the login is written for its own site alone`() {
        assertEquals(".x.com\tTRUE\t/\tTRUE\t4102444800\tauth_token\ta=b", VideoSite.cookieLines("x.com", "auth_token=a=b"))
        assertNull(VideoPage.cookies(null))
    }
}
