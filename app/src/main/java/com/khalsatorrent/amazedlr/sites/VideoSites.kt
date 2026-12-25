package com.khalsatorrent.amazedlr.sites

import com.khalsatorrent.amazedlr.core.DownloadRequest
import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.stream.StreamRefused
import kotlinx.coroutines.flow.StateFlow
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

/**
 * A site whose videos yt-dlp finds.
 *
 * @param hosts the first one is where people log in
 * @param path which pages of the site are about one post or video
 * @param mayLogin whether the login of the app's browser may be used when the site asks for one
 */
class VideoSite(
    override val id: String,
    override val label: String,
    private val hosts: List<String>,
    path: String,
    /** Hosts that only have short links to posts. */
    private val short: List<String> = emptyList(),
    private val mayLogin: Boolean = true,
    /** For sites that hand out links for one phone alone and do not like many connections. */
    private val gentle: Boolean = false
) : Site {
    private val path = Regex(path)
    override val progress: StateFlow<String?> get() = YtDlp.step

    override fun handles(url: String): Boolean {
        val address = runCatching { URI(url) }.getOrNull() ?: return false
        if (address.scheme?.lowercase() !in setOf("http", "https")) return false
        val host = address.host?.lowercase() ?: return false
        val page = address.path.orEmpty()
        fun on(names: List<String>) = names.any { host == it || host.endsWith(".$it") }
        return on(short) && page.length > 4 || on(hosts) && path.containsMatchIn(page)
    }

    override fun offer(url: String): SiteOffer {
        val pages = read(url, again = true)
        if (pages.size > 1) {
            val choices = pages.mapIndexedNotNull { index, page ->
                val way = page.way("${VideoPage.USUAL_HEIGHT}:mp4") ?: return@mapIndexedNotNull null
                val name = if (pages.map { it.title }.toSet().size == pages.size) page.title else "${page.title} ${index + 1}"
                choice(url, "${index + 1}#${way.id}", name, way, "Video ${index + 1}" + if (name == page.title) " · ${page.title}" else "")
            }
            return SiteOffer(pages.first().title, "${choices.size} videos · ${pages.first().by.ifBlank { label }}", choices, pickMany = true)
        }
        val page = pages.single()
        val choices = (page.pictures + listOfNotNull(page.sound)).map { choice(url, it.id, page.title, it, it.label) } + page.texts.take(MAX_TEXTS).map { text ->
            SiteChoice("Subtitles · ${text.name}", text.extension.uppercase(), request(url, "$TEXT${text.language}", "${fileName(page.title)}.${text.language}.${text.extension}"))
        }
        val length = if (page.seconds > 0) Format.formatEta(page.seconds.toLong()) else ""
        return SiteOffer(page.title, listOf(page.by.ifBlank { label }, length).filter { it.isNotBlank() }.joinToString(" · "), choices)
    }

    private fun choice(url: String, id: String, title: String, way: VideoPage.Way, text: String) = SiteChoice(
        label = text,
        detail = way.extension.uppercase() + if (way.about > 0L) " · about ${Format.formatBytes(way.about)}" else "",
        request = request(url, id, "${fileName(title)}.${way.extension}"),
        bytes = way.about
    )

    private fun fileName(title: String) = Format.fileNameFromTitle(title.lineSequence().first().take(100).ifBlank { "Video from $label" })

    private fun request(url: String, choice: String, name: String) = DownloadRequest(url, fileName = name, site = id, choice = choice)

    override fun open(url: String, choice: String): SiteSource {
        // The addresses run out, so only the first try may use what was read for the choice.
        val pages = read(url, again = !opened.add("$url $choice"))
        val page = pages.getOrNull((choice.substringBefore('#', "").toIntOrNull() ?: 1) - 1) ?: throw StreamRefused("This video is no longer in the post")
        val wanted = choice.substringAfter('#')
        if (wanted.startsWith(TEXT)) {
            val text = page.texts.firstOrNull { it.language == wanted.removePrefix(TEXT) } ?: throw StreamRefused("These subtitles are no longer there")
            return SiteSource.File(text.url, directOnly = true)
        }
        val way = page.way(wanted) ?: throw nothing()
        val file = way.file
        val name = "${fileName(page.title)}.${way.extension}"
        return if (file != null && !gentle) SiteSource.File(file, way.headers, directOnly = "Cookie" in way.headers, name = name)
        else SiteSource.Video(way.quality, way.headers, gentle, name)
    }

    private class Read(val pages: List<VideoPage>, val at: Long)

    private val latest = ConcurrentHashMap<String, Read>()
    private val opened: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** What is on the page. Reading takes some seconds, so what was read last counts for a while. */
    private fun read(url: String, again: Boolean): List<VideoPage> {
        latest.values.removeIf { System.currentTimeMillis() - it.at > KEEP_MS }
        if (again) opened.removeIf { it.startsWith("$url ") && url !in latest } else latest[url]?.let { return it.pages }
        val pages = try {
            YtDlp.read(url)
        } catch (problem: YtDlp.NeedsLogin) {
            withLogin(url, problem)
        }
        if (pages.any { it.live }) throw StreamRefused("This is a live broadcast. It can be saved once it has ended.")
        val good = pages.filterNot { it.isEmpty }
        if (good.isEmpty()) throw nothing()
        latest[url] = Read(good, System.currentTimeMillis())
        return good
    }

    private fun nothing() = StreamRefused("There is no video here that can be saved")

    private fun withLogin(url: String, problem: YtDlp.NeedsLogin): List<VideoPage> {
        if (!mayLogin) throw StreamRefused("$label is not answering this connection at the moment. Try later, or on another network.")
        val home = hosts.firstOrNull() ?: throw problem
        val cookies = SiteWeb.cookies("https://www.$home/") ?: SiteWeb.cookies("https://$home/")
        val hint = SiteLoginNeeded("${problem.message}. Open the link in the browser, log in there, and tap the green button.", url)
        cookies ?: throw hint
        try {
            return YtDlp.read(url, cookieLines(home, cookies))
        } catch (_: YtDlp.NeedsLogin) {
            throw hint
        }
    }

    internal companion object {
        const val TEXT = "text:"
        private const val MAX_TEXTS = 30
        private const val KEEP_MS = 10 * 60_000L

        /** Cookies for [host] alone, in the form that yt-dlp reads. */
        fun cookieLines(host: String, cookies: String): String = cookies.split("; ").filter { '=' in it }.joinToString("\n") { cookie ->
            listOf(".$host", "TRUE", "/", "TRUE", "4102444800", cookie.substringBefore('=').trim(), cookie.substringAfter('=')).joinToString("\t")
        }
    }
}

object VideoSites {
    /** The page that is open in the browser, whatever site it is on. */
    val anyPage = VideoSite("page", "this page", emptyList(), "")

    /** Reads YouTube when the usual way does not work. Never with a login: YouTube blocks accounts for that. */
    internal val youTube = VideoSite(YouTube.id, YouTube.label, listOf("youtube.com"), "", mayLogin = false, gentle = true)

    val all: List<VideoSite> = listOf(
        VideoSite("instagram", "Instagram", listOf("instagram.com"), """^/(?:share/)?(?:[^/]+/)?(?:p|tv|reels?)/[\w-]+"""),
        VideoSite("x", "X", listOf("x.com", "twitter.com"), """^/[^/]+/status/\d+"""),
        VideoSite("tiktok", "TikTok", listOf("tiktok.com"), """^/(?:@[^/]+/video/\d+|t/\w+)""", short = listOf("vm.tiktok.com", "vt.tiktok.com")),
        VideoSite("facebook", "Facebook", listOf("facebook.com"), """^/(?:watch/?$|reel/\d+|share/[vr]/|[^/]+/videos/|video\.php)""", short = listOf("fb.watch")),
        VideoSite("reddit", "Reddit", listOf("reddit.com"), """^/(?:(?:r|user|u)/[^/]+/(?:comments|s)/\w+|comments/\w+)""", short = listOf("redd.it")),
        VideoSite("vimeo", "Vimeo", listOf("vimeo.com"), """/\d{5,}"""),
        VideoSite("dailymotion", "Dailymotion", listOf("dailymotion.com"), """^/(?:embed/)?video/\w+""", short = listOf("dai.ly")),
        VideoSite("twitch", "Twitch", listOf("twitch.tv"), """^/(?:videos/\d+|[^/]+/clip/[\w-]+)""", short = listOf("clips.twitch.tv")),
        VideoSite("pinterest", "Pinterest", listOf("pinterest.com"), """^/pin/""", short = listOf("pin.it")),
        VideoSite("linkedin", "LinkedIn", listOf("linkedin.com"), """^/(?:posts/|feed/update/)"""),
        VideoSite("bluesky", "Bluesky", listOf("bsky.app"), """^/profile/[^/]+/post/\w+"""),
        VideoSite("snapchat", "Snapchat", listOf("snapchat.com"), """/spotlight/\w+"""),
        VideoSite("tumblr", "Tumblr", listOf("tumblr.com"), """/\d{8,}"""),
        VideoSite("streamable", "Streamable", listOf("streamable.com"), """^/(?:[es]/)?[a-z0-9]{4,}$"""),
        VideoSite("bilibili", "Bilibili", listOf("bilibili.com"), """^/video/(?:BV|av)\w+""", short = listOf("b23.tv")),
        VideoSite("rumble", "Rumble", listOf("rumble.com"), """^/(?:v[a-z0-9]+-|embed/)"""),
        VideoSite("odysee", "Odysee", listOf("odysee.com"), """^/@[^/]+/[^/]+"""),
        VideoSite("vk", "VK", listOf("vk.com", "vkvideo.ru"), """^/(?:video|clip)-?\d+_\d+"""),
        VideoSite("ok", "OK.ru", listOf("ok.ru"), """^/video/\d+"""),
        VideoSite("soundcloud", "SoundCloud", listOf("soundcloud.com"), """^/(?!discover/|search/|you/|charts/)[\w-]+/(?!sets/?$|tracks/?$|albums/?$|likes/?$|reposts/?$|popular-tracks/?$|followers/?$|following/?$)[\w-]+/?$"""),
        VideoSite("ted", "TED", listOf("ted.com"), """^/talks/\w+"""),
        VideoSite("imgur", "Imgur", listOf("imgur.com"), """^/(?:gallery/|a/)[\w-]{5,}$|^/[A-Za-z0-9]{7}$"""),
        VideoSite("9gag", "9GAG", listOf("9gag.com"), """^/gag/\w+"""),
        VideoSite("loom", "Loom", listOf("loom.com"), """^/share/[0-9a-f]+"""),
        VideoSite("archive", "Internet Archive", listOf("archive.org"), """^/details/[^/]+""")
    )
}
