package com.khalsatorrent.amazedlr.sites

import com.khalsatorrent.amazedlr.core.DownloadRequest
import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.stream.StreamRefused

/** Files and folders on Google Drive that are shared with everyone who has the link. */
object GoogleDrive : Site {
    override val id = "drive"
    override val label = "Google Drive"

    internal enum class Kind(val export: String?) {
        FILE(null), FOLDER(null), DOCUMENT("docx"), SPREADSHEETS("xlsx"), PRESENTATION("pptx")
    }

    internal data class Link(val kind: Kind, val id: String, val resourceKey: String?)

    private val paths = listOf(
        Regex("""//drive\.google\.com/(?:u/\d+/)?(?:drive/(?:u/\d+/|mobile/)?)?folders/([\w-]{10,})""") to Kind.FOLDER,
        Regex("""//drive\.google\.com/(?:a/[^/]+/)?file/(?:u/\d+/)?d/([\w-]{10,})""") to Kind.FILE,
        Regex("""//drive\.google\.com/(?:u/\d+/)?(?:open|uc|download)\?(?:[^#]*&)?id=([\w-]{10,})""") to Kind.FILE,
        Regex("""//drive\.usercontent\.google\.com/(?:u/\d+/)?(?:uc|download)\?(?:[^#]*&)?id=([\w-]{10,})""") to Kind.FILE,
        Regex("""//docs\.google\.com/(?:a/[^/]+/)?document/(?:u/\d+/)?d/([\w-]{10,})""") to Kind.DOCUMENT,
        Regex("""//docs\.google\.com/(?:a/[^/]+/)?spreadsheets/(?:u/\d+/)?d/([\w-]{10,})""") to Kind.SPREADSHEETS,
        Regex("""//docs\.google\.com/(?:a/[^/]+/)?presentation/(?:u/\d+/)?d/([\w-]{10,})""") to Kind.PRESENTATION
    )

    internal fun parse(url: String): Link? = paths.firstNotNullOfOrNull { (pattern, kind) ->
        pattern.find(url)?.let { Link(kind, it.groupValues[1], Regex("""[?&]resourcekey=([\w-]+)""").find(url)?.groupValues?.get(1)) }
    }

    override fun handles(url: String) = parse(url) != null

    override fun offer(url: String): SiteOffer {
        val link = parse(url)!!
        if (link.kind != Kind.FOLDER) {
            val page = check(link, url)
            val name = page.name ?: "Google Drive file"
            val detail = if (page.bytes > 0L) Format.formatBytes(page.bytes) else "Size not known"
            return SiteOffer(name, "One file", listOf(SiteChoice(name, detail, request(url, "", name, page.bytes), page.bytes)))
        }
        val files = ArrayList<SiteChoice>()
        val title = list(link, "", 0, files)
        if (files.isEmpty()) throw SiteLoginNeeded("This folder is empty, or its owner has not shared it with everyone who has the link.", url)
        return SiteOffer(title, filesText(files.size) + if (files.size >= MAX_FILES) " (the first $MAX_FILES)" else "", files, pickMany = true)
    }

    override fun open(url: String, choice: String): SiteSource {
        val link = parse(if (choice.isEmpty()) url else choice) ?: throw StreamRefused("This is not a complete Google Drive link")
        if (link.kind == Kind.FOLDER) throw StreamRefused("Open this folder link by itself to choose its files")
        val address = address(link)
        check(link, url)
        return SiteSource.File(address, SiteWeb.headers(address))
    }

    private fun request(url: String, choice: String, name: String, bytes: Long = -1L) =
        DownloadRequest(url, fileName = name, bytes = bytes, site = id, choice = choice)

    private fun address(link: Link): String {
        val key = link.resourceKey?.let { "&resourcekey=$it" }.orEmpty()
        return when (link.kind) {
            // "confirm" answers the note that Google does not scan large files for viruses.
            Kind.FILE, Kind.FOLDER -> "https://drive.usercontent.google.com/download?id=${link.id}&export=download&confirm=t$key"
            Kind.DOCUMENT -> "https://docs.google.com/document/d/${link.id}/export?format=docx$key"
            Kind.SPREADSHEETS -> "https://docs.google.com/spreadsheets/d/${link.id}/export?format=xlsx$key"
            Kind.PRESENTATION -> "https://docs.google.com/presentation/d/${link.id}/export?format=pptx$key"
        }
    }

    /** Google answers with a page instead of the file when something is wrong. */
    private fun check(link: Link, url: String): SiteWeb.Page {
        val page = SiteWeb.get(address(link), limit = 300_000)
        if (page.name != null) return page
        val text = page.text
        throw when {
            page.code == 404 -> StreamRefused("This file no longer exists on Google Drive")
            "Quota exceeded" in text || "too many users" in text.lowercase() ->
                StreamRefused("Too many people downloaded this file lately, so Google has closed it for up to 24 hours")
            "accounts.google.com" in page.address || page.code == 401 || page.code == 403 || "ServiceLogin" in text ->
                SiteLoginNeeded("This file is not shared with everyone who has the link. Its owner has to change that, or you log in to Google.", url)
            else -> StreamRefused("Google Drive did not hand out this file (${page.code})")
        }
    }

    private val entry = Regex("""<div class="flip-entry" id="entry-[\w-]+".*?<a href="([^"]+)".*?<div class="flip-entry-title">(.*?)</div>""", RegexOption.DOT_MATCHES_ALL)

    internal fun entries(page: String): List<Pair<String, String>> =
        entry.findAll(page).map { SiteWeb.unescape(it.groupValues[1]) to SiteWeb.unescape(it.groupValues[2]) }.toList()

    /** Adds the files of a folder and of the folders in it. Returns the folder's name. */
    private fun list(link: Link, place: String, depth: Int, files: MutableList<SiteChoice>): String {
        val address = "https://drive.google.com/embeddedfolderview?id=${link.id}" + link.resourceKey?.let { "&resourcekey=$it" }.orEmpty() + "#list"
        val page = SiteWeb.get(address)
        val own = "https://drive.google.com/drive/folders/${link.id}"
        for ((target, name) in entries(page.text)) {
            if (files.size >= MAX_FILES) break
            val inner = parse(target) ?: continue
            if (inner.kind == Kind.FOLDER) {
                if (depth < MAX_DEPTH) list(inner, if (place.isEmpty()) name else "$place/$name", depth + 1, files)
            } else {
                val fileName = Format.sanitizeFileName(name) + inner.kind.export?.let { ".$it" }.orEmpty()
                files.add(SiteChoice(fileName, place, request(own, target, fileName)))
            }
        }
        return Regex("""<title>(.*?)</title>""", RegexOption.DOT_MATCHES_ALL).find(page.text)?.groupValues?.get(1)?.let(SiteWeb::unescape)?.trim()?.ifEmpty { null } ?: "Google Drive folder"
    }

    private const val MAX_FILES = 500
    private const val MAX_DEPTH = 5
}
