package com.khalsatorrent.amazedlr.sites

import com.khalsatorrent.amazedlr.core.DownloadRequest
import com.khalsatorrent.amazedlr.stream.StreamQuality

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
    val pickMany: Boolean = false
)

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

    /** @throws com.khalsatorrent.amazedlr.stream.StreamRefused with a message for the user */
    fun offer(url: String): SiteOffer

    /** Addresses for [choice], which is empty when the user has not chosen anything. */
    fun open(url: String, choice: String): StreamQuality
}

object Sites {
    private val all: List<Site> = listOf(YouTube)

    fun of(url: String): Site? = all.firstOrNull { it.handles(url) }

    fun byId(id: String): Site? = all.firstOrNull { it.id == id }
}
