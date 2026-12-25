package com.khalsatorrent.amazedlr.browser

/**
 * Decides which hosts are ads or trackers. A list of 100,000 names is kept as sorted
 * 64-bit hashes, which takes under a megabyte and is quick to search.
 *
 * A listed name also blocks everything below it: "ads.example" blocks "a.ads.example".
 */
class HostBlocker(names: Sequence<String> = emptySequence()) {
    private val hashes: LongArray

    init {
        val all = (names + BUILT_IN.asSequence()).map(::hash).toHashSet()
        hashes = all.toLongArray().apply { sort() }
    }

    val size: Int get() = hashes.size

    fun blocks(host: String): Boolean {
        var name = host.lowercase().removeSuffix(".")
        while (name.contains('.')) {
            if (hashes.binarySearch(hash(name)) >= 0) return true
            name = name.substringAfter('.')
        }
        return false
    }

    companion object {
        /** Reads "0.0.0.0 name" lines as well as plain names. */
        fun parse(lines: Sequence<String>): Sequence<String> = lines.mapNotNull { raw ->
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) return@mapNotNull null
            val name = line.split(' ', '\t').last { it.isNotEmpty() }.lowercase()
            name.takeIf { it.contains('.') && it.any(Char::isLetter) && it.none { c -> c == '/' || c == ':' || c == '*' } }
        }

        /** FNV-1a. */
        private fun hash(text: String): Long {
            var value = -0x340d631b7bdddcdbL
            for (char in text) {
                value = value xor char.code.toLong()
                value *= 0x100000001b3L
            }
            return value
        }

        /** The most common ones, until the full list has been downloaded. */
        private val BUILT_IN = listOf(
            "doubleclick.net", "googlesyndication.com", "googleadservices.com", "google-analytics.com", "googletagservices.com",
            "adservice.google.com", "adnxs.com", "adsrvr.org", "adform.net", "advertising.com", "amazon-adsystem.com",
            "taboola.com", "outbrain.com", "criteo.com", "criteo.net", "pubmatic.com", "rubiconproject.com", "openx.net",
            "casalemedia.com", "smartadserver.com", "moatads.com", "scorecardresearch.com", "quantserve.com", "zedo.com",
            "popads.net", "popcash.net", "propellerads.com", "propellerclick.com", "onclickads.net", "onclkds.com", "adsterra.com",
            "exoclick.com", "exosrv.com", "juicyads.com", "trafficjunky.net", "mgid.com", "revcontent.com", "hilltopads.net",
            "clickadu.com", "adcash.com", "bidvertiser.com", "yllix.com", "a-ads.com", "adskeeper.co.uk", "hotjar.com"
        )
    }
}
