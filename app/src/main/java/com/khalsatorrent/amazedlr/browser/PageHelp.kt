package com.khalsatorrent.amazedlr.browser

import android.webkit.JavascriptInterface
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.random.Random

/**
 * What the script in assets/browser/page.js can ask while a page starts, when it cannot wait for
 * an answer. It only hands out rules for hiding ads. The script takes it away from the page
 * before the page's own scripts run, and its name is a new one each time the app starts.
 */
class PageHelp(
    private val filter: () -> AdFilter,
    private val blocksOn: (host: String) -> Boolean,
    private val hidden: (host: String) -> List<String>
) {
    private val json = Json { encodeDefaults = false }

    /** Rules for a frame of [host] in a page of [top]. */
    @JavascriptInterface
    fun rules(host: String, top: String, url: String): String {
        if (!blocksOn(top.ifEmpty { host })) return OFF
        val rules = filter().forPage(host, url, top)
        val own = hidden(host)
        return json.encodeToString(if (own.isEmpty()) rules else PageRules(rules.off, rules.hide + own, rules.special, rules.programs, rules.generic, rules.everywhere))
    }

    /** Rules for all sites that go with [names], one in each line. */
    @JavascriptInterface
    fun find(names: String, host: String): String = json.encodeToString(filter().forNames(names.lineSequence(), host))

    /** Whether an empty frame or picture is there because it was an ad. */
    @JavascriptInterface
    fun isAd(url: String, kind: String, host: String): Boolean =
        filter().check(url, if (kind == "IMG") Loads.IMAGE else Loads.FRAME, host) != null

    companion object {
        private const val OFF = "{\"off\":true}"

        fun randomName(): String = (1..10).map { ('a'..'z').random(Random) }.joinToString("")
    }
}
