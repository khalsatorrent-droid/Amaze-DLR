package com.khalsatorrent.amazedlr

import com.khalsatorrent.amazedlr.browser.AdFilter
import com.khalsatorrent.amazedlr.browser.Loads
import com.khalsatorrent.amazedlr.browser.StandIns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class AdFilterTest {
    private fun lines(text: String) = AdFilter.Lines { each -> text.trimIndent().lineSequence().forEach(each) }
    private fun filter(text: String, trackers: String = "") = AdFilter(listOf(lines(text)), listOf(lines(trackers)))
    private fun AdFilter.blocks(url: String, page: String = "site.example", loads: Int = Loads.SCRIPT, method: String = "GET") = check(url, loads, page, method) != null

    @Test
    fun hostRulesCoverSubdomainsButNotLookAlikes() {
        val f = filter("||ads.example^\nplain.example\n||mixed.example/banner/*.js")
        for (url in listOf("https://ads.example/x", "https://a.b.ads.example:8443/", "https://ADS.example/", "https://user:pw@ads.example/", "https://plain.example/", "https://x.doubleclick.net/")) assertTrue(url, f.blocks(url))
        for (url in listOf("https://notads.example/x", "https://ads.example.org/x", "https://site.example/?u=ads.example", "https://mixed.example/other.js", "nonsense", "")) assertFalse(url, f.blocks(url))
        assertTrue(f.blocks("https://cdn.mixed.example/banner/a/b.js"))
    }

    @Test
    fun patternsWithAnchorsAndSeparators() {
        val f = filter("|https://start.example/ad\n/adframe.\n-banner-ad-\n||e.example/pixel^\n.swf|\n/^https?:\\/\\/r[0-9]+\\.example\\/[a-z]{4}\\.js$/")
        assertTrue(f.blocks("https://start.example/ads"))
        assertFalse(f.blocks("https://x.example/?https://start.example/ad"))
        assertTrue(f.blocks("https://x.example/js/adframe.html"))
        assertTrue(f.blocks("https://x.example/top-banner-ad-3.png"))
        assertTrue(f.blocks("https://e.example/pixel?x=1"))
        assertTrue(f.blocks("https://e.example/pixel"))
        assertFalse(f.blocks("https://e.example/pixels"))
        assertTrue(f.blocks("https://x.example/movie.swf"))
        assertFalse(f.blocks("https://x.example/movie.swf?x"))
        assertTrue(f.blocks("https://r12.example/abcd.js"))
        assertFalse(f.blocks("https://r12.example/abcde.js"))
    }

    @Test
    fun optionsLimitARule() {
        val f = filter(
            """
            ||third.example^${'$'}third-party
            ||script.example^${'$'}script,domain=a.example|~deep.a.example
            ||picture.example^${'$'}~image
            ||shop.*/promo${'$'}xhr,1p
            /track/${'$'}domain=news.*
            ||post.example^${'$'}method=post
            ||strange.example^${'$'}csp=script-src 'none'
            ||later.example^${'$'}whatisthis
            """
        )
        assertTrue(f.blocks("https://third.example/x", "other.example"))
        assertFalse(f.blocks("https://cdn.third.example/x", "www.third.example"))
        assertTrue(f.blocks("https://script.example/x", "www.a.example"))
        assertFalse(f.blocks("https://script.example/x", "deep.a.example"))
        assertFalse(f.blocks("https://script.example/x", "b.example"))
        assertFalse(f.blocks("https://script.example/x", "a.example", Loads.IMAGE))
        assertFalse(f.blocks("https://picture.example/x", loads = Loads.IMAGE))
        assertTrue(f.blocks("https://picture.example/x"))
        assertTrue(f.blocks("https://x.example/track/1", "news.co.uk"))
        assertTrue(f.blocks("https://x.example/track/1", "www.news.com"))
        assertFalse(f.blocks("https://x.example/track/1", "old-news.com"))
        assertTrue(f.blocks("https://post.example/x", method = "POST"))
        assertFalse(f.blocks("https://post.example/x"))
        assertFalse(f.blocks("https://strange.example/x"))
        assertFalse(f.blocks("https://later.example/x"))
    }

    @Test
    fun exceptionsImportantAndWithdrawnRules() {
        val f = filter(
            """
            ||ads.example^
            @@||ads.example/player.js${'$'}script,domain=video.example
            ||must.example^${'$'}important
            @@||must.example^
            ||gone.example^${'$'}script,3p
            ||gone.example^${'$'}3p,script,badfilter
            !#if env_firefox
            ||firefox.example^
            !#else
            ||chrome.example^
            !#endif
            !#if !env_mobile
            ||desk.example^
            !#endif
            """
        )
        assertFalse(f.blocks("https://ads.example/player.js", "video.example"))
        assertTrue(f.blocks("https://ads.example/player.js", "other.example"))
        assertTrue(f.blocks("https://must.example/x"))
        assertFalse(f.blocks("https://gone.example/x"))
        assertFalse(f.blocks("https://firefox.example/x"))
        assertTrue(f.blocks("https://chrome.example/x"))
        assertFalse(f.blocks("https://desk.example/x"))
    }

    @Test
    fun aPageMayLoadItsOwnDecoy() {
        val f = filter("/ads.js\n||site.example/real-ads.js")
        assertFalse(f.blocks("https://site.example/js/ads.js"))
        assertTrue(f.blocks("https://cdn.other.example/js/ads.js"))
    }

    @Test
    fun standInsAreNamed() {
        val f = filter("||a.example/ad.js\$script,redirect=noopjs:100\n||b.example^\n||b.example/tag.js\$script,redirect-rule=google-ima.js")
        assertEquals("noopjs", f.check("https://a.example/ad.js", Loads.SCRIPT, "site.example")!!.standIn)
        assertEquals("google-ima.js", f.check("https://b.example/tag.js", Loads.SCRIPT, "site.example")!!.standIn)
        assertNull(f.check("https://b.example/other.js", Loads.SCRIPT, "site.example")!!.standIn)
        assertNull(f.check("https://c.example/tag.js", Loads.SCRIPT, "site.example"))
    }

    @Test
    fun windowsToAdsAreFound_butLinksThroughCountersWork() {
        val f = filter("||adnet.example^\n||pop.example^\$popup\n||bad.example^\$doc\n||only.example^\$script", trackers = "||counter.example^")
        for (url in listOf("https://adnet.example/x", "https://go.pop.example/", "https://bad.example/")) assertTrue(url, f.isAdPage(url, "site.example"))
        for (url in listOf("https://counter.example/go?to=shop", "https://only.example/", "https://site.example/")) assertFalse(url, f.isAdPage(url, "site.example"))
        assertTrue(f.blocks("https://counter.example/pixel"))
        assertFalse("inside of itself", f.isAdPage("https://www.adnet.example/x", "adnet.example"))
    }

    @Test
    fun whatToHide() {
        val f = filter(
            """
            ##.ad-banner
            ##div#top-ad > span
            ##[href^="https://click.example/"]
            ~calm.example##.sponsored
            news.example##.promo
            news.example,~sub.news.example##.not-below
            news.example#@#.ad-banner
            news.example##.box:has-text(/Ad|Promo/)
            shop.*##.offer
            #@#.never
            ##.never
            @@||quiet.example^${'$'}generichide
            other.example##+js(set, adblock, false)
            news.example#@#+js(aopr, x)
            news.example##+js(aopr, x)
            news.example##+js(nostif, 'a, b', 100)
            """
        )
        assertEquals(listOf(".ad-banner"), f.forNames(sequenceOf(".ad-banner", ".x"), "other.example"))
        assertEquals(emptyList<String>(), f.forNames(sequenceOf(".ad-banner"), "www.news.example"))
        assertEquals(listOf("div#top-ad > span"), f.forNames(sequenceOf("#top-ad"), "other.example"))
        assertEquals(emptyList<String>(), f.forNames(sequenceOf(".sponsored"), "calm.example"))
        assertEquals(emptyList<String>(), f.forNames(sequenceOf(".never"), "other.example"))
        val news = f.forPage("www.news.example", "https://www.news.example/")
        assertEquals(setOf(".promo", ".not-below"), news.hide.toSet())
        assertEquals(listOf(".box:has-text(/Ad|Promo/)"), news.special)
        assertEquals(listOf(listOf("nostif", "a, b", "100")), news.programs)
        assertEquals(listOf(".promo"), f.forPage("sub.news.example", "https://sub.news.example/").hide)
        assertEquals(listOf(".offer"), f.forPage("www.shop.co.uk", "https://www.shop.co.uk/").hide)
        val other = f.forPage("other.example", "https://other.example/")
        assertEquals(listOf(listOf("set", "adblock", "false")), other.programs)
        assertTrue(other.generic)
        assertEquals(listOf("[href^=\"https://click.example/\"]"), other.everywhere)
        assertFalse(f.forPage("quiet.example", "https://quiet.example/").generic)
    }

    @Test
    fun rulesForASiteWithItsFrames() {
        val f = filter("outer.example>>##.in-frames\nouter.example##.only-page\nmany.*>>##+js(nowoif)")
        assertEquals(listOf(".in-frames"), f.forPage("player.example", "https://player.example/", "www.outer.example").hide)
        assertEquals(setOf(".in-frames", ".only-page"), f.forPage("outer.example", "https://outer.example/").hide.toSet())
        assertEquals(emptyList<String>(), f.forPage("player.example", "https://player.example/", "other.example").hide)
        assertEquals(listOf(listOf("nowoif")), f.forPage("player.example", "https://player.example/", "many.co.uk").programs)
    }

    @Test
    fun argumentsOfPrograms() {
        assertEquals(listOf("set", "a.b", "noopFunc"), AdFilter.arguments("set, a.b, noopFunc"))
        assertEquals(listOf("aopr", ""), AdFilter.arguments("aopr, "))
        assertEquals(listOf("rmnt", "script", "/a,b/"), AdFilter.arguments("rmnt, script, /a\\,b/"))
        assertEquals(listOf("x", "it's, fine", "b"), AdFilter.arguments("x, \"it's, fine\", b"))
        assertEquals(listOf("nowebrtc"), AdFilter.arguments("nowebrtc"))
    }

    @Test
    fun answersLookLikeWhatWasAskedFor() {
        val s = StandIns { name -> File("src/main/assets/$name").readText() }
        fun mime(url: String, loads: Int, name: String? = null) = s.reply(url, loads, name).mime
        val tag = s.reply("https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js?client=1", Loads.SCRIPT or Loads.DATA, null)
        assertTrue(String(tag.data).contains("adsbygoogle"))
        assertFalse("no comments", String(tag.data).contains("// Instead"))
        assertEquals("image/gif", mime("https://x.example/a", Loads.IMAGE))
        assertEquals("image/png", mime("https://x.example/a", Loads.IMAGE, "32x32.png"))
        assertEquals("text/html", mime("https://x.example/a", Loads.FRAME))
        assertEquals("audio/wav", mime("https://x.example/a.mp4", Loads.MEDIA))
        assertEquals("application/javascript", mime("https://x.example/a", Loads.SCRIPT or Loads.DATA or Loads.OTHER, "noopjs"))
        assertEquals("text/xml", mime("https://x.example/a", Loads.DATA, "noop-vast3.xml"))
        for (name in listOf("google-ima.js", "googletagservices_gpt.js", "amazon_apstag.js", "fingerprint2.js", "popads.js")) assertTrue(name, s.reply("https://x.example/", Loads.SCRIPT, name).data.size > 20)
    }

    /** Reads the real lists when they are there, to see that nothing breaks and that it is quick. */
    @Test
    fun realLists() {
        val folder = File(System.getenv("FILTER_LISTS") ?: "none")
        assumeTrue(folder.isDirectory)
        fun of(vararg names: String) = names.map { name -> AdFilter.Lines { each -> File(folder, "$name.txt").forEachLine(action = each) } }
        val runtime = Runtime.getRuntime()
        fun used(): Long { repeat(3) { System.gc() }; return (runtime.totalMemory() - runtime.freeMemory()) / 1_000_000 }
        val before = used()
        var f = AdFilter()
        repeat(3) {
            val start = System.nanoTime()
            f = AdFilter(of("filters", "badware", "quick-fixes", "unbreak", "easylist"), of("easyprivacy", "privacy"))
            println("read ${f.size} rules in ${(System.nanoTime() - start) / 1_000_000} ms")
        }
        println("memory: ${used() - before} MB")
        val urls = listOf(
            "https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js", "https://securepubads.g.doubleclick.net/tag/js/gpt.js",
            "https://www.google-analytics.com/analytics.js", "https://connect.facebook.net/en_US/fbevents.js", "https://static.criteo.net/js/ld/ld.js",
            "https://www.googletagmanager.com/gtm.js?id=GTM-1", "https://cdn.taboola.com/libtrc/x/loader.js"
        )
        urls.forEach { assertTrue(it, f.blocks(it, "www.example.com")) }
        val fine = listOf(
            "https://code.jquery.com/jquery-3.7.1.min.js", "https://cdn.jsdelivr.net/npm/vue@3", "https://www.gstatic.com/recaptcha/releases/x/recaptcha__en.js",
            "https://i.ytimg.com/vi/x/hqdefault.jpg", "https://upload.wikimedia.org/wikipedia/commons/a.png", "https://www.example.com/app.js"
        )
        fine.forEach { assertFalse(it, f.blocks(it, "www.example.com")) }
        assertFalse(f.isAdPage("https://www.amazon.in/dp/B0", "www.example.com"))
        val start = System.nanoTime()
        repeat(2_000) { n -> (urls + fine).forEach { f.check("$it?n=$n", Loads.SCRIPT, "www.example.com") } }
        println("one check: ${(System.nanoTime() - start) / 1_000 / (2_000 * (urls.size + fine.size))} µs")
        for (host in listOf("www.youtube.com", "m.youtube.com", "www.example.com", "www.google.com", "www.reddit.com")) {
            val rules = f.forPage(host, "https://$host/")
            println("$host: ${rules.hide.size} to hide, ${rules.special.size} special, ${rules.programs.size} programs, generic ${rules.generic}, everywhere ${rules.everywhere.size}")
            println("   " + rules.programs.map { it.first() }.distinct())
        }
        assertNotNull(f.forNames(sequenceOf(".adsbox", ".ad-banner", ".adsbygoogle"), "www.example.com").firstOrNull())
    }
}
