package com.khalsatorrent.amazedlr.browser

/** Finds things in bookmarks, history and open tabs. */
object SavedPages {
    /** Folders with the number of bookmarks in them, by name. */
    fun folders(bookmarks: List<SavedPage>): List<Pair<String, Int>> =
        bookmarks.filter { it.folder.isNotEmpty() }.groupingBy { it.folder }.eachCount().toList().sortedBy { it.first.lowercase() }

    /** The newest first. An empty [folder] stands for those that are in none. */
    fun inFolder(bookmarks: List<SavedPage>, folder: String): List<SavedPage> = bookmarks.filter { it.folder == folder }.reversed()

    fun search(pages: List<SavedPage>, typed: String): List<SavedPage> {
        val words = wordsOf(typed)
        return pages.filter { page -> page.fits(words) }
    }

    fun changed(bookmarks: List<SavedPage>, url: String, title: String, folder: String): List<SavedPage> = bookmarks.map {
        if (it.url != url) it else it.copy(title = title.trim().ifBlank { WebAddress.pretty(url) }, folder = folderName(folder))
    }

    fun folderName(typed: String): String = typed.trim().replace(Regex("\\s+"), " ").take(40)

    enum class Origin { TAB, BOOKMARK, HISTORY }

    class Suggestion(val page: SavedPage, val origin: Origin)

    /** What may be meant by a half-typed address. With nothing typed, the pages opened last. */
    fun suggest(typed: String, tabs: List<SavedPage>, bookmarks: List<SavedPage>, history: List<SavedPage>, most: Int = 6): List<Suggestion> {
        val words = wordsOf(typed)
        if (words.isEmpty()) return history.take(4).map { Suggestion(it, Origin.HISTORY) }
        val all = tabs.map { Suggestion(it, Origin.TAB) } + bookmarks.asReversed().map { Suggestion(it, Origin.BOOKMARK) } + history.map { Suggestion(it, Origin.HISTORY) }
        return all.asSequence()
            .filter { it.page.url.isNotEmpty() && it.page.fits(words) }
            .distinctBy { it.page.url }
            // Somebody who types "git" wants github.com, not a page that mentions it.
            .sortedBy { if (WebAddress.pretty(it.page.url).startsWith(words.first(), ignoreCase = true)) 0 else 1 }
            .take(most)
            .toList()
    }

    private fun wordsOf(typed: String) = WebAddress.pretty(typed.trim()).split(' ').filter(String::isNotEmpty)

    private fun SavedPage.fits(words: List<String>): Boolean {
        val address = WebAddress.pretty(url)
        return words.all { address.contains(it, ignoreCase = true) || title.contains(it, ignoreCase = true) || folder.contains(it, ignoreCase = true) }
    }
}
