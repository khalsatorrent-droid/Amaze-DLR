package com.khalsatorrent.amazedlr.sites

import com.khalsatorrent.amazedlr.core.DownloadRequest
import com.khalsatorrent.amazedlr.stream.StreamQuality
import com.khalsatorrent.amazedlr.stream.StreamRefused
import com.khalsatorrent.amazedlr.torrent.Torrents

/** Something behind a link to a site, for the user to choose from. */
data class SiteChoice(
    val label: String,
    val detail: String,
    val request: DownloadRequest,
    /** Size in bytes, -1 when not known. */
    val bytes: Long = -1L
)

data class SiteOffer(
    val title: String,
    val detail: String,
    val choices: List<SiteChoice>,
    /** Files of a folder can be taken together; qualities of one video cannot. */
    val pickMany: Boolean = false,
    /** Set when everything chosen is one download, given the positions in [choices]. */
    val combine: ((List<Int>) -> DownloadRequest)? = null
)

internal fun filesText(count: Int) = if (count == 1) "One file" else "$count files"

/** Where the chosen thing is at this moment. */
sealed interface SiteSource {
    data class Video(val quality: StreamQuality) : SiteSource

    data class File(
        val url: String,
        val headers: Map<String, String> = emptyMap(),
        /** Set when the site sends the file encrypted. */
        val key: FileKey? = null,
        /** For sites that count or check the address the file goes to. */
        val directOnly: Boolean = false
    ) : SiteSource

    class Torrent(val description: ByteArray, val files: Set<Int>) : SiteSource
}

/** The site only gives this to people who are logged in. [page] is where to do that. */
class SiteLoginNeeded(message: String, val page: String) : java.io.IOException(message)

/**
 * A site whose links lead to a page instead of a file, and that needs its own way to get at
 * the file. Downloads keep the link to the page and ask again at every start, because the
 * addresses such sites hand out expire. All functions block and belong on an IO thread.
 */
interface Site {
    val id: String
    val label: String

    /** Sent along when the video itself is loaded. */
    val headers: Map<String, String> get() = emptyMap()

    fun handles(url: String): Boolean

    /** @throws StreamRefused or [SiteLoginNeeded] with a message for the user */
    fun offer(url: String): SiteOffer

    /** Finds [choice], which is empty when the user has not chosen anything. */
    fun open(url: String, choice: String): SiteSource
}

object Sites {
    private val all: List<Site> = listOf(YouTube, Mega, GoogleDrive, TeraBox, Torrents)

    fun of(url: String): Site? = all.firstOrNull { it.handles(url) }

    fun byId(id: String): Site? = all.firstOrNull { it.id == id }
}
