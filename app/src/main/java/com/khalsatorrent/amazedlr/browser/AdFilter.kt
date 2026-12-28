package com.khalsatorrent.amazedlr.browser

import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.ConcurrentHashMap

/** What a page loads, as bits. A request has several when it is not known which of them it is. */
object Loads {
    const val SCRIPT = 1
    const val IMAGE = 2
    const val STYLE = 4
    const val FRAME = 8
    const val DATA = 16
    const val MEDIA = 32
    const val FONT = 64
    const val PING = 128
    const val SOCKET = 256
    const val OBJECT = 512
    const val OTHER = 1024
    const val WINDOW = 2048
    const val PAGE = 4096

    /** What a rule means that does not name a kind. */
    const val ORDINARY = 2047
    const val HIDE_GENERIC = 8192
    const val HIDE_SPECIFIC = 16384

    private val EXTENSIONS = mapOf(
        "js" to (SCRIPT or DATA), "mjs" to (SCRIPT or DATA), "css" to STYLE, "json" to DATA, "xml" to DATA,
        "gif" to IMAGE, "png" to IMAGE, "jpg" to IMAGE, "jpeg" to IMAGE, "webp" to IMAGE, "svg" to IMAGE, "avif" to IMAGE,
        "woff" to FONT, "woff2" to FONT, "ttf" to FONT, "otf" to FONT,
        "mp4" to MEDIA, "webm" to MEDIA, "mp3" to MEDIA, "m4a" to MEDIA, "ogg" to MEDIA, "html" to (FRAME or DATA)
    )

    /** WebView does not tell what a request is for, but its headers and name do in most cases. */
    fun of(url: String, method: String, headers: Map<String, String>): Int {
        fun header(name: String) = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value.orEmpty()
        val accept = header("Accept")
        if (accept.startsWith("text/html")) return FRAME
        if (accept.startsWith("image/")) return IMAGE
        if (accept.startsWith("text/css")) return STYLE
        if (method != "GET" && method != "HEAD") return DATA or PING
        if (header("X-Requested-With").equals("XMLHttpRequest", ignoreCase = true)) return DATA
        if (header("Range").isNotEmpty()) return MEDIA or DATA
        val name = url.substringBefore('?').substringBefore('#').substringAfter("://").substringAfterLast('/', "")
        return EXTENSIONS[name.substringAfterLast('.', "").lowercase()] ?: (SCRIPT or DATA or OTHER)
    }
}

/** What a page needs to know to hide ads, handed to the script that runs in it. */
@Serializable
class PageRules(
    val off: Boolean = false,
    /** Selectors of things to hide on this site. */
    val hide: List<String> = emptyList(),
    /** Rules a stylesheet cannot express, such as "contains this text". */
    val special: List<String> = emptyList(),
    /** Small programs against ads and against looking for ad blockers: a name and its arguments. */
    val programs: List<List<String>> = emptyList(),
    /** Whether rules for all sites apply too, and those that cannot be looked up by a name. */
    val generic: Boolean = false,
    val everywhere: List<String> = emptyList()
)

/**
 * Decides what on a page is an ad. It reads filter lists written for uBlock Origin and Adblock
 * Plus: which addresses to block, which elements to hide and which small programs to run.
 * Rules it does not understand are left out. Does not change after it was made, so all threads
 * can use it.
 */
class AdFilter(lists: List<Lines> = emptyList(), trackers: List<Lines> = emptyList()) {
    /** Calls back with every line. It is read twice. */
    fun interface Lines {
        fun read(line: (String) -> Unit)
    }

    /** Something to load that is an ad. [standIn] names what to hand out instead, when a list says so. */
    class Hit(val standIn: String?)

    private val block = RuleSet()
    private val important = RuleSet()
    private val allow = RuleSet()
    private val standIns = RuleSet()
    private val hideNot = RuleSet()

    private class Hide(val text: String, val special: Boolean, val notOn: LongArray?)
    private class Program(val text: String, val notOn: LongArray?)

    private val hides = HashMap<Long, ArrayList<Hide>>()
    private val hideExceptions = HashMap<Long, ArrayList<String>>()
    private val programs = HashMap<Long, ArrayList<Program>>()
    private val programExceptions = HashMap<Long, ArrayList<String>>()

    /** Rules for all sites, by a class or id that must be there for them to apply. */
    private val named = HashMap<Long, ArrayList<String>>()
    private val everywhere = ArrayList<String>()
    private val neverHide = HashSet<String>()

    /** How many rules are in use. */
    var size = 0
        private set

    init {
        val dropped = HashSet<String>()
        for (list in lists + trackers) list.read { if (it.contains("badfilter") && !it.startsWith("!")) dropped += canonical(it.trim()) }
        for (host in BUILT_IN) block.add(Rule.host(host))
        fun take(list: Lines, tracker: Boolean) {
            val conditions = Conditions()
            list.read { raw ->
                val line = raw.trim()
                if (conditions.passes(line)) add(line, dropped, tracker)
            }
        }
        lists.forEach { take(it, tracker = false) }
        trackers.forEach { take(it, tracker = true) }
        everywhere.removeAll(neverHide)
        named.values.forEach { it.removeAll(neverHide) }
        listOf(block, important, allow, standIns, hideNot).forEach { it.finish() }
        size += BUILT_IN.size
    }

    // ---------------------------------------------------------------- questions

    /** Null when [url], loaded by a page of the host [page], is no ad. */
    fun check(url: String, loads: Int, page: String, method: String = "GET"): Hit? {
        val ask = Ask.of(url, loads, page, method) ?: return null
        val urgent = important.find(ask)
        val hit = urgent ?: block.find(ask) ?: return null
        if (urgent == null) {
            if (allow.find(ask) != null) return null
            // Pages load a file of their own with a name like "ads.js" to see whether it arrives.
            if (!ask.foreign && loads and Loads.SCRIPT != 0 && hit.on == null && DECOY.containsMatchIn(ask.lower.substringBefore('?'))) return null
        }
        return Hit(hit.standIn ?: standIns.find(ask)?.standIn)
    }

    /** Whether a window or a page that [opener] sends the user to is an ad. */
    fun isAdPage(url: String, opener: String): Boolean {
        val ask = Ask.of(url, Loads.WINDOW or Loads.PAGE, opener, "GET") ?: return false
        if (!ask.foreign) return false
        return (important.find(ask) ?: block.find(ask)) != null && allow.find(ask) == null
    }

    /** Rules for a page of [host], or for a frame of it in a page of [top]. */
    fun forPage(host: String, url: String, top: String = host): PageRules {
        val site = Site.of(host).let { if (top.isEmpty() || top == host) it else it.inside(Site.of(top)) }
        val ask = Ask.of(url, 0, host, "GET")
        fun switchedOff(what: Int) = ask != null && hideNot.find(ask.with(what)) != null
        val shown = site.names.flatMapTo(HashSet()) { hideExceptions[it].orEmpty() }
        val found = if (switchedOff(Loads.HIDE_SPECIFIC)) emptyList() else {
            site.names.flatMap { hides[it].orEmpty() }.filter { it.text !in shown && it.text !in neverHide && !site.isIn(it.notOn) }.distinctBy { it.text }
        }
        val without = site.names.flatMapTo(HashSet()) { programExceptions[it].orEmpty() }
        val run = if ("" in without) emptyList() else {
            site.names.flatMap { programs[it].orEmpty() }.filter { it.text !in without && !site.isIn(it.notOn) }.distinctBy { it.text }.map { arguments(it.text) }
        }
        val generic = !switchedOff(Loads.HIDE_GENERIC)
        return PageRules(
            hide = found.filterNot { it.special }.map { it.text },
            special = found.filter { it.special }.map { it.text },
            programs = run,
            generic = generic,
            everywhere = if (generic) everywhere.filter { it !in shown } else emptyList()
        )
    }

    /** Rules for all sites that apply to elements with these [names], such as ".banner" and "#top". */
    fun forNames(names: Sequence<String>, host: String): List<String> {
        val shown = Site.of(host).names.flatMapTo(HashSet()) { hideExceptions[it].orEmpty() }
        return names.flatMap { named[hash(it)].orEmpty() }.filter { it !in shown }.distinct().toList()
    }

    // ---------------------------------------------------------------- reading lists

    private fun add(line: String, dropped: Set<String>, tracker: Boolean) {
        if (line.length < 3 || line[0] == '!' || line[0] == '[' || line.startsWith("# ")) return
        val mark = elementMark(line)
        if (mark >= 0) {
            if (addElementRule(line, mark)) size++
            return
        }
        if (dropped.isNotEmpty() && canonical(line) in dropped) return
        val exception = line.startsWith("@@")
        val rule = Rule.parse(if (exception) line.substring(2) else line) ?: return
        size++
        when {
            rule.types and (Loads.HIDE_GENERIC or Loads.HIDE_SPECIFIC) != 0 -> if (exception) hideNot.add(rule)
            exception -> if (rule.standIn == null) allow.add(rule)
            rule.onlyStandIn -> standIns.add(rule)
            rule.important -> important.add(rule)
            else -> block.add(rule, tracker)
        }
    }

    private fun addElementRule(line: String, mark: Int): Boolean {
        val exception = line[mark + 1] == '@'
        val body = line.substring(line.indexOf('#', mark + 1) + 1).trim()
        if (body.isEmpty() || body[0] == '^') return false
        val on = ArrayList<Long>()
        val notOn = ArrayList<Long>()
        for (part in line.substring(0, mark).split(',')) {
            // "site>>" is a site and all frames in its pages.
            val name = part.trim().lowercase()
            if (name.endsWith(">>")) {
                on += hash(name)
                on += hash(name.dropLast(2))
                continue
            }
            when {
                name.isEmpty() || name == "*" -> Unit
                // Rules for addresses that match a pattern are rare, and wrong when used elsewhere.
                name[0] == '/' -> return false
                name[0] == '~' -> notOn += hash(name.substring(1))
                else -> on += hash(name)
            }
        }
        val except = notOn.takeIf { it.isNotEmpty() }?.toLongArray()?.apply { sort() }
        if (body.startsWith("+js(")) {
            val text = body.substring(4).removeSuffix(")").trim()
            // Without a site, only "none of them on this site" makes sense.
            if (on.isEmpty()) return false
            if (exception) on.forEach { programExceptions.getOrPut(it) { ArrayList(1) } += text }
            else Program(text, except).let { program -> on.forEach { programs.getOrPut(it) { ArrayList(2) } += program } }
            return true
        }
        val special = SPECIAL.containsMatchIn(body)
        when {
            exception && on.isEmpty() -> neverHide += body
            exception -> on.forEach { hideExceptions.getOrPut(it) { ArrayList(1) } += body }
            on.isNotEmpty() -> Hide(body, special, except).let { hide -> on.forEach { hides.getOrPut(it) { ArrayList(2) } += hide } }
            special -> return false
            else -> {
                except?.forEach { hideExceptions.getOrPut(it) { ArrayList(1) } += body }
                val name = nameIn(body)
                if (name != null) named.getOrPut(hash(name)) { ArrayList(1) } += body else everywhere += body
            }
        }
        return true
    }

    /** One thing that is loaded, prepared for being compared with many rules. */
    private class Ask private constructor(
        val url: String, val lower: String, val types: Int, val host: String, val hostStart: Int, val hostEnd: Int,
        val site: Site, val target: Site, val foreign: Boolean, val method: String, val tokens: IntArray
    ) {
        fun with(types: Int) = Ask(url, lower, types, host, hostStart, hostEnd, site, target, foreign, method, tokens)

        companion object {
            fun of(url: String, types: Int, page: String, method: String): Ask? {
                val from = url.indexOf("://")
                if (from !in 2..6) return null
                val short = if (url.length > 4_000) url.substring(0, 4_000) else url
                val lower = short.lowercase()
                var end = from + 3
                while (end < lower.length && lower[end] != '/' && lower[end] != '?' && lower[end] != '#') end++
                val start = lower.lastIndexOf('@', end - 1).takeIf { it > from }?.plus(1) ?: (from + 3)
                val colon = if (lower.startsWith("[", start)) -1 else lower.indexOf(':', start)
                val hostEnd = if (colon in start until end) colon else end
                val host = lower.substring(start, hostEnd).removeSuffix(".")
                if (host.isEmpty()) return null
                val site = Site.of(page)
                val target = Site.of(host)
                return Ask(short, lower, types, host, start, hostEnd, site, target, site.domain != target.domain, method, tokensOf(lower))
            }
        }
    }

    /** The names under which rules may mean a host: itself, what is above it, and "name.*". */
    private class Site(val domain: String, val names: LongArray, val hosts: LongArray, private val withFrames: LongArray) {
        fun isIn(sorted: LongArray?): Boolean = sorted != null && names.any { sorted.binarySearch(it) >= 0 }

        /** As a frame in a page of [page]. */
        fun inside(page: Site) = Site(domain, names + page.withFrames, hosts, withFrames)

        companion object {
            private val known = ConcurrentHashMap<String, Site>()

            fun of(host: String): Site {
                known[host]?.let { return it }
                val name = host.lowercase().removeSuffix(".")
                val domain = if (name.isEmpty()) "" else "http://$name/".toHttpUrlOrNull()?.topPrivateDomain() ?: name
                val hosts = ArrayList<Long>()
                var rest = name
                while (rest.isNotEmpty()) {
                    hosts += hash(rest)
                    rest = rest.substringAfter('.', "")
                }
                val names = ArrayList(hosts)
                val withFrames = ArrayList<Long>()
                rest = name
                while (rest.isNotEmpty()) {
                    withFrames += hash("$rest>>")
                    rest = rest.substringAfter('.', "")
                }
                val suffix = domain.substringAfter('.', "")
                if (suffix.isNotEmpty()) {
                    var any = name.removeSuffix(".$suffix")
                    while (any.isNotEmpty()) {
                        names += hash("$any.*")
                        withFrames += hash("$any.*>>")
                        any = any.substringAfter('.', "")
                    }
                }
                if (known.size > 600) known.clear()
                return Site(domain, names.toLongArray(), hosts.toLongArray(), withFrames.toLongArray()).also { known[host] = it }
            }
        }
    }

    private class Rule(
        val pattern: String,
        val anchor: Int,
        val types: Int,
        val foreign: Boolean?,
        val matchCase: Boolean,
        val important: Boolean,
        val on: LongArray?,
        val notOn: LongArray?,
        val to: LongArray?,
        val notTo: LongArray?,
        val methods: Set<String>?,
        val standIn: String?,
        val onlyStandIn: Boolean
    ) {
        /** Set when the rule is about a host and everything on it. */
        val host: String? = if (anchor == HOST && pattern.endsWith("^") && pattern.indexOf('^') == pattern.length - 1 && pattern.none { it == '/' || it == '*' || it == ':' || it == '=' }) pattern.dropLast(1) else null
        val plain: Boolean get() = types == Loads.ORDINARY && foreign == null && on == null && notOn == null && to == null && notTo == null && methods == null && standIn == null
        private val expression: Regex? by lazy(LazyThreadSafetyMode.PUBLICATION) {
            if (anchor != EXPRESSION) null else runCatching { Regex(pattern, if (matchCase) emptySet() else setOf(RegexOption.IGNORE_CASE)) }.getOrNull()
        }

        fun applies(ask: Ask): Boolean =
            types and ask.types != 0 && (foreign == null || foreign == ask.foreign) &&
                (on == null || ask.site.isIn(on)) && (notOn == null || !ask.site.isIn(notOn)) &&
                (to == null || ask.target.isIn(to)) && (notTo == null || !ask.target.isIn(notTo)) &&
                (methods == null || ask.method.lowercase() in methods) && fits(ask)

        private fun fits(ask: Ask): Boolean {
            if (pattern.isEmpty() || host != null) return true
            val text = if (matchCase) ask.url else ask.lower
            return when (anchor and ANCHORS) {
                EXPRESSION -> expression?.containsMatchIn(ask.url) == true
                START -> glob(text, 0, floating = false)
                HOST -> {
                    var at = ask.hostStart
                    while (true) {
                        if (glob(text, at, floating = false)) return true
                        val dot = text.indexOf('.', at)
                        if (dot < 0 || dot >= ask.hostEnd) return false
                        at = dot + 1
                    }
                    @Suppress("UNREACHABLE_CODE") false
                }
                else -> glob(text, 0, floating = true)
            }
        }

        /** "*" stands for anything and "^" for a character that separates parts of an address, or its end. */
        private fun glob(text: String, from: Int, floating: Boolean): Boolean {
            val atEnd = anchor and END != 0
            var at = from
            var i = 0
            var star = if (floating) 0 else -1
            var mark = from
            while (true) {
                if (i == pattern.length) {
                    if (!atEnd || at == text.length) return true
                } else {
                    val c = pattern[i]
                    if (c == '*') {
                        star = ++i
                        mark = at
                        continue
                    }
                    if (at < text.length && (c == text[at] || c == '^' && separates(text[at]))) {
                        at++
                        i++
                        continue
                    }
                    if (c == '^' && at == text.length && i == pattern.length - 1) return true
                }
                if (star < 0 || mark >= text.length) return false
                i = star
                at = ++mark
            }
        }

        /** Words of the pattern that must be in an address as they are, to find the rule by. */
        fun tokens(): List<Int> {
            if (anchor and ANCHORS == EXPRESSION) return emptyList()
            val found = ArrayList<Int>()
            val text = if (matchCase) pattern.lowercase() else pattern
            var i = 0
            while (i < text.length) {
                if (!isWord(text[i])) {
                    i++
                    continue
                }
                var end = i
                while (end < text.length && isWord(text[end])) end++
                val startsClean = if (i == 0) anchor and ANCHORS != 0 else text[i - 1] != '*'
                val endsClean = if (end == text.length) anchor and END != 0 else text[end] != '*'
                if (startsClean && endsClean && end - i > 1) found += wordHash(text, i, end)
                i = end
            }
            return found
        }

        companion object {
            const val START = 1
            const val HOST = 2
            const val EXPRESSION = 3
            const val ANCHORS = 3
            const val END = 4

            fun host(name: String) = Rule("$name^", HOST, Loads.ORDINARY, null, false, false, null, null, null, null, null, null, false)

            /** Null when the rule asks for something that cannot be done here. */
            fun parse(line: String): Rule? {
                val cut = optionsAt(line)
                var body = if (cut < 0) line else line.substring(0, cut)
                var with = 0
                var without = 0
                var foreign: Boolean? = null
                var matchCase = false
                var important = false
                var standIn: String? = null
                var onlyStandIn = false
                var on = emptyList<String>()
                var to = emptyList<String>()
                val notTo = ArrayList<String>()
                var methods: Set<String>? = null
                for (raw in if (cut < 0) emptyList() else line.substring(cut + 1).split(',')) {
                    val option = raw.trim()
                    val not = option.startsWith("~")
                    val name = option.removePrefix("~").substringBefore('=')
                    val value = option.substringAfter('=', "")
                    when (name) {
                        "3p", "third-party", "strict3p" -> foreign = !not
                        "1p", "first-party", "strict1p" -> foreign = not
                        "important" -> important = true
                        "match-case" -> matchCase = true
                        "domain", "from" -> on = value.lowercase().split('|')
                        "to" -> to = value.lowercase().split('|')
                        "denyallow" -> notTo += value.lowercase().split('|')
                        "method" -> methods = value.lowercase().split('|').toSet().takeIf { all -> all.none { it.startsWith("~") } } ?: return null
                        "redirect", "redirect-rule", "rewrite" -> {
                            standIn = value.removePrefix("abp-resource:").replace(PRIORITY, "").ifEmpty { "none" }
                            onlyStandIn = name == "redirect-rule"
                        }
                        "empty" -> standIn = "nooptext"
                        "mp4" -> standIn = "noopmp4-1s"
                        "all" -> with = with or Loads.ORDINARY or Loads.WINDOW or Loads.PAGE
                        "ghide", "generichide" -> with = with or Loads.HIDE_GENERIC
                        "shide", "specifichide" -> with = with or Loads.HIDE_SPECIFIC
                        "ehide", "elemhide" -> with = with or Loads.HIDE_GENERIC or Loads.HIDE_SPECIFIC
                        "reason" -> Unit
                        else -> {
                            val type = TYPES[name] ?: if (name.isNotEmpty() && name.all { it == '_' }) 0 else return null
                            if (not) without = without or type else with = with or type
                        }
                    }
                }
                if (on.any { it.startsWith("/") } || to.any { it.startsWith("/") }) return null
                var anchor = 0
                if (body.length > 2 && body.startsWith("/") && body.endsWith("/")) {
                    anchor = EXPRESSION
                    body = body.substring(1, body.length - 1)
                } else {
                    if (body.startsWith("||")) {
                        anchor = HOST
                        body = body.substring(2)
                    } else if (body.startsWith("|")) {
                        anchor = START
                        body = body.substring(1)
                    }
                    if (body.endsWith("|")) {
                        anchor = anchor or END
                        body = body.dropLast(1)
                    }
                    // Plain names, as in lists of hosts.
                    if (anchor == 0 && cut < 0 && PLAIN_HOST.matches(body)) {
                        anchor = HOST
                        body = "$body^"
                    }
                    if (anchor == 0) body = body.trimStart('*')
                    if (anchor and END == 0) body = body.trimEnd('*')
                    if (!matchCase) body = body.lowercase()
                    // One or two letters without a condition would match nearly everything.
                    if (body.length < 3 && on.isEmpty() && to.isEmpty() && with == 0) return null
                }
                val types = when {
                    with == 0 -> Loads.ORDINARY and without.inv()
                    else -> with and without.inv()
                }
                val deny = notTo + to.filter { it.startsWith("~") }.map { it.substring(1) }
                return Rule(
                    body, anchor, types, foreign, matchCase, important,
                    hashes(on.filterNot { it.startsWith("~") }), hashes(on.filter { it.startsWith("~") }.map { it.substring(1) }),
                    hashes(to.filterNot { it.startsWith("~") }), hashes(deny), methods, standIn.takeIf { it != "none" }, onlyStandIn
                )
            }

            private fun hashes(names: List<String>): LongArray? =
                names.filter { it.isNotEmpty() }.takeIf { it.isNotEmpty() }?.map(::hash)?.toLongArray()?.apply { sort() }
        }
    }

    /** Rules that are found by what an address has in common with them, instead of trying each. */
    private class RuleSet {
        private var hosts = LongArray(0)
        private var newHosts: HashSet<Long>? = HashSet()

        /** Hosts that count visitors. Links often lead through them, so opening them is no ad. */
        private var trackers = LongArray(0)
        private var newTrackers: HashSet<Long>? = HashSet()
        private val byHost = HashMap<Long, ArrayList<Rule>>()
        private val byWord = HashMap<Int, ArrayList<Rule>>()
        private val byPage = HashMap<Long, ArrayList<Rule>>()
        private val rest = ArrayList<Rule>()

        fun add(rule: Rule, tracker: Boolean = false) {
            val host = rule.host
            if (host != null) {
                if (rule.plain) (if (tracker) newTrackers!! else newHosts!!) += hash(host) else byHost.getOrPut(hash(host)) { ArrayList(1) } += rule
                return
            }
            val words = rule.tokens()
            when {
                words.isNotEmpty() -> byWord.getOrPut(words.minBy { byWord[it]?.size ?: 0 }) { ArrayList(1) } += rule
                rule.on != null -> rule.on.forEach { byPage.getOrPut(it) { ArrayList(1) } += rule }
                rule.to != null -> rule.to.forEach { byHost.getOrPut(it) { ArrayList(1) } += rule }
                else -> rest += rule
            }
        }

        fun finish() {
            hosts = newHosts!!.toLongArray().apply { sort() }
            newHosts = null
            trackers = newTrackers!!.toLongArray().apply { sort() }
            newTrackers = null
        }

        fun find(ask: Ask): Rule? {
            val opens = ask.types and (Loads.WINDOW or Loads.PAGE) != 0
            if (opens || ask.types and Loads.ORDINARY != 0) {
                if (ask.target.hosts.any { hosts.binarySearch(it) >= 0 || !opens && trackers.binarySearch(it) >= 0 }) return ANY_ON_HOST
            }
            for (name in ask.target.names) byHost[name]?.firstOrNull { it.applies(ask) }?.let { return it }
            for (word in ask.tokens) byWord[word]?.firstOrNull { it.applies(ask) }?.let { return it }
            for (name in ask.site.names) byPage[name]?.firstOrNull { it.applies(ask) }?.let { return it }
            return rest.firstOrNull { it.applies(ask) }
        }
    }

    /** Parts of a list that are only meant for certain blockers. */
    private class Conditions {
        private val open = ArrayDeque<Boolean>()

        fun passes(line: String): Boolean {
            if (line.startsWith("!#if ")) open += truth(line.substring(5))
            else if (line.startsWith("!#else")) open.removeLastOrNull()?.let { open += !it }
            else if (line.startsWith("!#endif")) open.removeLastOrNull()
            return open.all { it }
        }

        private fun truth(text: String): Boolean {
            val plain = text.replace("(", "").replace(")", "").trim()
            return plain.split("||").any { side -> side.split("&&").all { word -> word.trim().let { if (it.startsWith("!")) it.substring(1).trim() !in TRUE else it in TRUE } } }
        }

        private companion object {
            val TRUE = setOf("env_chromium", "env_mobile", "ext_ublock", "true")
        }
    }

    companion object {
        private val ANY_ON_HOST = Rule.host("any")
        private val PRIORITY = Regex(""":-?\d+$""")
        private val PLAIN_HOST = Regex("""[a-z0-9-]+(\.[a-z0-9-]+)*\.[a-z][a-z0-9-]+""")
        private val DECOY = Regex("""/(?:[\w-]*[-_.])?(?:ads?|advert\w*|adsbygoogle|ad_?block\w*|banners?|adframe|adloader|showads?|popads?|prebid-ads|px)(?:[-_.][\w.-]*)?\.js$""")
        private val SPECIAL = Regex(""":(?:has-text|contains|-abp-contains|style|remove|remove-attr|remove-class|upward|nth-ancestor|matches-css|matches-css-before|matches-css-after|matches-path|matches-attr|matches-media|min-text-length|others|xpath)\(""")

        private val TYPES = mapOf(
            "script" to Loads.SCRIPT, "image" to Loads.IMAGE, "stylesheet" to Loads.STYLE, "css" to Loads.STYLE, "subdocument" to Loads.FRAME, "frame" to Loads.FRAME,
            "xmlhttprequest" to Loads.DATA, "xhr" to Loads.DATA, "media" to Loads.MEDIA, "font" to Loads.FONT, "ping" to Loads.PING, "beacon" to Loads.PING, "websocket" to Loads.SOCKET,
            "object" to Loads.OBJECT, "object-subrequest" to Loads.OBJECT, "other" to Loads.OTHER, "popup" to Loads.WINDOW, "popunder" to Loads.WINDOW, "document" to Loads.PAGE, "doc" to Loads.PAGE
        )
        private val OPTION = Regex("""~?[a-z0-9_-]+(?:=.*)?""")
        private val OPTION_NAMES = TYPES.keys + setOf(
            "3p", "third-party", "strict3p", "1p", "first-party", "strict1p", "important", "match-case", "domain", "from", "to", "denyallow", "method", "redirect", "redirect-rule", "rewrite",
            "empty", "mp4", "all", "ghide", "generichide", "shide", "specifichide", "ehide", "elemhide", "reason", "badfilter", "csp", "removeparam", "queryprune", "replace", "urlskip",
            "uritransform", "header", "permissions", "ipaddress", "cname", "inline-script", "inline-font", "genericblock", "webrtc", "top", "popunder", "requestheader", "responseheader"
        )

        /** Where the options of an address rule start, or -1. */
        private fun optionsAt(line: String): Int {
            var from = 0
            if (line.startsWith("/")) {
                // An expression may have a "$" of its own.
                if (line.endsWith("/") && line.length > 2 && !line.contains("/$")) return -1
                from = line.indexOf("/$").let { if (it > 0) it + 1 else 0 }
            }
            var at = line.indexOf('$', from)
            while (at >= 0) {
                val first = line.substring(at + 1).substringBefore(',')
                val name = first.removePrefix("~").substringBefore('=')
                if (OPTION.matches(first) && (name in OPTION_NAMES || name.isNotEmpty() && name.all { it == '_' })) return at
                at = line.indexOf('$', at + 1)
            }
            return -1
        }

        /** The same for rules that differ only in the order of their options. */
        private fun canonical(line: String): String {
            val cut = optionsAt(line.removePrefix("@@")).let { if (it >= 0 && line.startsWith("@@")) it + 2 else it }
            if (cut < 0) return line
            return line.substring(0, cut) + "$" + line.substring(cut + 1).split(',').filter { it != "badfilter" && it.isNotEmpty() }.sorted().joinToString(",")
        }

        /** Where "##" or one of its relatives is, or -1 for a rule about addresses. */
        private fun elementMark(line: String): Int {
            var at = line.indexOf('#')
            while (at >= 0 && at < line.length - 2) {
                val rest = line.substring(at, minOf(line.length, at + 4))
                if (rest.startsWith("##") || rest.startsWith("#@#") || rest.startsWith("#?#") || rest.startsWith("#@?#")) {
                    val before = line.substring(0, at)
                    return if (before.startsWith("/") || before.none { it == '/' || it == '|' || it == '"' || it == '$' || it == '=' }) at else -1
                }
                if (rest.startsWith("#$") || rest.startsWith("#%") || rest.startsWith("#@$") || rest.startsWith("#@%")) return -1
                at = line.indexOf('#', at + 1)
            }
            return -1
        }

        /** The first class or id of a selector, which any match must have. */
        private fun nameIn(selector: String): String? {
            if (',' in selector) return null
            var i = 0
            while (i < selector.length) {
                val c = selector[i]
                if (c == '(' || c == '[' || c == '\\' || c == ':') return null
                if (c == '.' || c == '#') {
                    var end = i + 1
                    while (end < selector.length && (selector[end].isLetterOrDigit() || selector[end] == '_' || selector[end] == '-')) end++
                    return if (end - i < 2 || end < selector.length && selector[end] == '\\') null else selector.substring(i, end)
                }
                i++
            }
            return null
        }

        /** Splits "name, first, 'second, with a comma'". */
        internal fun arguments(text: String): List<String> {
            val parts = ArrayList<String>()
            var i = 0
            while (i <= text.length) {
                while (i < text.length && text[i] == ' ') i++
                val quote = text.getOrNull(i)?.takeIf { it == '\'' || it == '"' || it == '`' }
                if (quote != null) {
                    var end = i + 1
                    while (end < text.length && !(text[end] == quote && text[end - 1] != '\\')) end++
                    var next = end + 1
                    while (next < text.length && text[next] == ' ') next++
                    if (end < text.length && (next >= text.length || text[next] == ',')) {
                        parts += text.substring(i + 1, end).replace("\\$quote", quote.toString())
                        i = next + 1
                        if (next >= text.length) break
                        continue
                    }
                }
                val part = StringBuilder()
                while (i < text.length && text[i] != ',') {
                    if (text[i] == '\\' && text.getOrNull(i + 1) == ',') i++
                    part.append(text[i++])
                }
                parts += part.toString().trim()
                if (i >= text.length) break
                i++
            }
            return parts
        }

        private fun separates(c: Char) = !(c in 'a'..'z' || c in '0'..'9' || c in 'A'..'Z' || c == '_' || c == '-' || c == '.' || c == '%')

        private fun isWord(c: Char) = c in 'a'..'z' || c in '0'..'9' || c == '%'

        private fun wordHash(text: String, from: Int, to: Int): Int {
            var value = -0x7ee3623b
            for (i in from until to) value = (value xor text[i].code) * 0x01000193
            return value
        }

        private fun tokensOf(text: String): IntArray {
            var found = IntArray(24)
            var count = 0
            var i = 0
            while (i < text.length && count < 160) {
                if (!isWord(text[i])) {
                    i++
                    continue
                }
                val start = i
                while (i < text.length && isWord(text[i])) i++
                if (i - start < 2) continue
                if (count == found.size) found = found.copyOf(count * 2)
                found[count++] = wordHash(text, start, i)
            }
            return found.copyOf(count)
        }

        /** FNV-1a. Names are kept as 64-bit numbers, which takes a fraction of the memory. */
        private fun hash(text: String): Long {
            var value = -0x340d631b7bdddcdbL
            for (char in text) value = (value xor char.code.toLong()) * 0x100000001b3L
            return value
        }

        /** The most common ones, until the lists have been downloaded. */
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
