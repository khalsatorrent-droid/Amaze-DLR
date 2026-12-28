package com.khalsatorrent.amazedlr.core

/** Turns pasted text into a list of downloads. */
object Batch {
    const val MAX_LINKS = 500
    private val range = Regex("""\[(\d+)-(\d+)]""")
    private val link = Regex("""(?:https?://|magnet:\?)\S+""", RegexOption.IGNORE_CASE)

    /** A sign between two links that follow each other without a space. */
    private val listed = Regex("""[,;|](?=https?://|magnet:\?)""", RegexOption.IGNORE_CASE)

    /** Whether [text] is nothing but links, rather than a sentence with links in it. */
    fun isOnlyLinks(text: String): Boolean =
        text.replace(listed, " ").split(Regex("""[\s,;]+""")).filter(String::isNotEmpty).let { words -> words.isNotEmpty() && words.all(link::matches) }

    /**
     * Finds every link in [text]. A link may contain one range of numbers:
     * "https://a.example/photo[01-20].jpg" stands for twenty links, with leading zeros kept.
     */
    fun links(text: String): List<String> = link.findAll(text.replace(listed, " "))
        .flatMap { expand(it.value.trimEnd(',', ';', '"', '\'', '>')) }
        .mapNotNull(Format::normalizeUrl)
        .distinct()
        .take(MAX_LINKS)
        .toList()

    private fun expand(pattern: String): Sequence<String> {
        val match = range.find(pattern) ?: return sequenceOf(pattern)
        val from = match.groupValues[1].toLongOrNull() ?: return sequenceOf(pattern)
        val to = match.groupValues[2].toLongOrNull() ?: return sequenceOf(pattern)
        if (to < from || to - from >= MAX_LINKS) return sequenceOf(pattern)
        val digits = if (match.groupValues[1].startsWith("0")) match.groupValues[1].length else 1
        return (from..to).asSequence().map { pattern.replaceRange(match.range, it.toString().padStart(digits, '0')) }
    }
}
