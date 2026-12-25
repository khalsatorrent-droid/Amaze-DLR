package com.khalsatorrent.amazedlr.sites

import com.khalsatorrent.amazedlr.core.DownloadRequest
import com.khalsatorrent.amazedlr.core.Format
import com.khalsatorrent.amazedlr.stream.StreamRefused
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.longOrNull
import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * TeraBox shares, with the user's own login in the app's browser. TeraBox does not give files
 * to visitors who are not logged in, and sometimes wants to see that a person is there; both
 * happen on its own page in the browser.
 */
object TeraBox : Site {
    override val id = "terabox"
    override val label = "TeraBox"

    private val names = setOf(
        "terabox", "1024terabox", "teraboxapp", "freeterabox", "1024tera", "4funbox", "mirrobox", "nephobox", "momerybox", "tibibox",
        "teraboxlink", "terasharelink", "teraboxshare", "terafileshare", "terasharefile", "teraboxurl", "gibibox", "goaibox", "bestclouddrive"
    )

    /** The code of the share, without the "1" that short links put in front. */
    internal fun code(url: String): String? {
        val address = runCatching { URI(url) }.getOrNull() ?: return null
        val labels = address.host?.lowercase()?.split('.') ?: return null
        if (labels.size < 2 || labels[labels.size - 2] !in names) return null
        Regex("""/s/1([\w-]{5,})""").find(address.path.orEmpty())?.let { return it.groupValues[1] }
        return Regex("""(?:^|&)surl=([\w-]{5,})""").find(address.rawQuery.orEmpty())?.groupValues?.get(1)
    }

    override fun handles(url: String) = code(url) != null

    override fun offer(url: String): SiteOffer {
        val share = share(url)
        val files = ArrayList<SiteChoice>()
        collect(share, null, "", 0, files)
        if (files.isEmpty()) throw StreamRefused("There are no files behind this TeraBox link")
        return SiteOffer(if (files.size == 1) files.first().label else "TeraBox share", if (files.size == 1) "One file" else "${files.size} files", files, pickMany = files.size > 1)
    }

    override fun open(url: String, choice: String): SiteSource {
        val share = share(url)
        val wanted = choice.substringBefore('|')
        val folder = choice.substringAfter('|', "").ifEmpty { null }
        val entries = list(share, folder)
        val entry = entries.firstOrNull { it.text("fs_id") == wanted } ?: entries.singleOrNull { it.text("isdir") != "1" }
            ?: throw StreamRefused("This file is no longer in the TeraBox share")
        val link = entry.text("dlink")?.ifBlank { null } ?: throw needLogin(url)
        return SiteSource.File(link, share.headers, directOnly = true)
    }

    private class Share(val url: String, val base: String, val code: String, val token: String, val log: String, val headers: Map<String, String>)

    private fun needLogin(url: String) =
        SiteLoginNeeded("TeraBox only gives files to people who are logged in. Open the link in the browser, log in there, and tap the green button.", url)

    /** Loads the page of the share, which hands out a token for the questions that follow. */
    private fun share(url: String): Share {
        val code = code(url) ?: throw StreamRefused("This is not a complete TeraBox link")
        val page = SiteWeb.get(url)
        val base = page.address.substringBefore("://") + "://" + page.address.substringAfter("://").substringBefore('/')
        // The login may have been made on one of the other names TeraBox uses.
        val cookies = listOf(base, url, "https://www.terabox.com/", "https://www.1024terabox.com/", "https://www.1024tera.com/", "https://www.terabox.app/")
            .firstNotNullOfOrNull { site -> SiteWeb.cookies(site)?.takeIf { "ndus=" in it } } ?: throw needLogin(url)
        val headers = mapOf("User-Agent" to SiteWeb.AGENT, "Referer" to page.address, "Cookie" to cookies)
        val text = SiteWeb.get(page.address, headers).text
        val plain = runCatching { URLDecoder.decode(text.replace("+", "%2B"), "UTF-8") }.getOrDefault(text)
        val token = Regex("""fn\("([0-9A-Fa-f]{40,})"\)""").find(plain)?.groupValues?.get(1).orEmpty()
        val log = Regex("""dp-logid=([\w-]+)""").find(text)?.groupValues?.get(1).orEmpty()
        return Share(url, base, code, token, log, headers)
    }

    private fun list(share: Share, folder: String?): List<JsonObject> {
        val query = StringBuilder("app_id=250528&web=1&channel=dubox&clienttype=0&jsToken=${share.token}&dp-logid=${share.log}&page=1&num=1000&by=name&order=asc&shorturl=${share.code}")
        query.append(if (folder == null) "&root=1" else "&dir=" + URLEncoder.encode(folder, "UTF-8"))
        val page = SiteWeb.get("${share.base}/share/list?$query", share.headers)
        val answer = runCatching { Json.parseToJsonElement(page.text) as JsonObject }.getOrNull() ?: throw IOException("TeraBox gave no answer")
        return when (val problem = answer.text("errno")) {
            "0" -> answer["list"]?.jsonArray.orEmpty().mapNotNull { it as? JsonObject }
            "-9", "105", "-21", "-7" -> throw StreamRefused("This TeraBox link no longer works, or it needs a password")
            "-6", "2", "4000020", "400141", "400210", "400310" -> throw needLogin(share.url)
            else -> throw SiteLoginNeeded("TeraBox did not answer as expected (code $problem). Open the link in the browser instead.", share.url)
        }
    }

    private fun collect(share: Share, folder: String?, place: String, depth: Int, files: MutableList<SiteChoice>) {
        for (entry in list(share, folder)) {
            if (files.size >= MAX_FILES) return
            val name = entry.text("server_filename") ?: continue
            if (entry.text("isdir") == "1") {
                if (depth < MAX_DEPTH) collect(share, entry.text("path") ?: continue, if (place.isEmpty()) name else "$place/$name", depth + 1, files)
                continue
            }
            val bytes = (entry["size"] as? JsonPrimitive)?.longOrNull ?: -1L
            val clean = Format.sanitizeFileName(name)
            val request = DownloadRequest(share.url, fileName = clean, bytes = bytes, site = id, choice = "${entry.text("fs_id")}|${folder.orEmpty()}")
            files.add(SiteChoice(clean, listOf(if (bytes > 0L) Format.formatBytes(bytes) else "", place).filter(String::isNotEmpty).joinToString(" · "), request, bytes))
        }
    }

    private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull

    private const val MAX_FILES = 500
    private const val MAX_DEPTH = 5
}
