package com.khalsatorrent.amazedlr.core

/** A download as somebody asks for it. */
data class DownloadRequest(
    val url: String,
    /** What the browser would send: User-Agent, Referer and, for sites with a login, Cookie. */
    val headers: Map<String, String> = emptyMap(),
    /** Name to save under; null takes the server's. */
    val fileName: String? = null,
    /** Size if already known. */
    val bytes: Long = -1L,
    /** A video stream, even if the link does not look like one. */
    val stream: Boolean = false,
    val streamHeight: Int = 0,
    /** For links to a page of a site the app knows, see [com.khalsatorrent.amazedlr.sites.Site]. */
    val site: String? = null,
    val choice: String = "",
    /** Start at this time instead of now. */
    val startAt: Long = 0L,
    /** Null takes what the settings say. */
    val useProxies: Boolean? = null
)

/**
 * Rules for headers that belong to the user's login.
 *
 * They are only sent to the site they came from, and never through a proxy without
 * encryption, where the proxy could read them and take over the account.
 */
object RequestHeaders {
    private val secret = setOf("cookie", "authorization")

    fun isSecret(name: String): Boolean = name.lowercase() in secret

    fun canUseProxies(url: String, headers: Map<String, String>): Boolean =
        url.startsWith("https://", ignoreCase = true) || headers.keys.none(::isSecret)

    fun withoutSecrets(headers: Map<String, String>): Map<String, String> = headers.filterKeys { !isSecret(it) }
}
