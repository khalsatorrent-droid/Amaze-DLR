package com.khalsatorrent.amazedlr.browser

import java.net.URLEncoder

enum class SearchEngine(val key: String, val label: String, private val query: String) {
    GOOGLE("google", "Google", "https://www.google.com/search?q="),
    DUCKDUCKGO("duckduckgo", "DuckDuckGo", "https://duckduckgo.com/?q="),
    BING("bing", "Bing", "https://www.bing.com/search?q="),
    BRAVE("brave", "Brave", "https://search.brave.com/search?q=");

    fun search(words: String): String = query + URLEncoder.encode(words, "UTF-8")

    companion object {
        fun of(key: String): SearchEngine = entries.firstOrNull { it.key == key } ?: GOOGLE
    }
}

object WebAddress {
    private val scheme = Regex("^https?://", RegexOption.IGNORE_CASE)
    private val host = Regex("""^([a-z0-9-]+\.)+[a-z][a-z0-9-]{1,}(:\d{1,5})?([/?#].*)?$""", RegexOption.IGNORE_CASE)
    private val numeric = Regex("""^(localhost|\d{1,3}(\.\d{1,3}){3})(:\d{1,5})?([/?#].*)?$""", RegexOption.IGNORE_CASE)

    /** Turns what somebody typed into an address: a link, a site name, or a search. */
    fun from(input: String, engine: SearchEngine): String? {
        val text = input.trim()
        return when {
            text.isEmpty() -> null
            scheme.containsMatchIn(text) && !text.contains(' ') -> text
            text.contains(' ') -> engine.search(text)
            host.matches(text) -> "https://$text"
            numeric.matches(text) -> "http://$text" // devices at home rarely have a certificate
            else -> engine.search(text)
        }
    }

    fun hostOf(url: String): String =
        url.substringAfter("://", "").substringBefore('/').substringBefore('?').substringBefore('#')
            .substringAfterLast('@').let { if (it.startsWith("[")) it.substringBefore(']') + "]" else it.substringBefore(':') }
            .lowercase()

    /** For display: without scheme, "www." and a lone slash at the end. */
    fun pretty(url: String): String = url.replace(scheme, "").removePrefix("www.").removeSuffix("/")
}
