package com.khalsatorrent.amazedlr.core

/** Which downloads the list shows, and in which order. */
object DownloadList {
    enum class Filter(val label: String) {
        ALL("All"), ACTIVE("Active"), PAUSED("Paused"), FAILED("Failed"), DONE("Done");

        fun takes(item: DownloadItem): Boolean = when (this) {
            ALL -> true
            // What waits starts by itself, so it belongs to what is going on.
            ACTIVE -> item.status.isActive || item.status == DownloadStatus.WAITING
            PAUSED -> item.status == DownloadStatus.PAUSED
            FAILED -> item.status == DownloadStatus.FAILED
            DONE -> item.status == DownloadStatus.COMPLETED
        }
    }

    enum class Sort(val key: String, val label: String) {
        NEWEST("newest", "Newest first"), NAME("name", "By name"), SIZE("size", "Largest first");

        companion object {
            fun of(key: String): Sort = entries.firstOrNull { it.key == key } ?: NEWEST
        }
    }

    /** Running downloads always come first. [search] finds words in the name and the site, in any order. */
    fun show(items: List<DownloadItem>, filter: Filter = Filter.ALL, sort: Sort = Sort.NEWEST, search: String = ""): List<DownloadItem> {
        val words = search.lowercase().split(' ').filter(String::isNotBlank)
        val order = when (sort) {
            Sort.NEWEST -> compareBy(::group).thenByDescending { it.createdAt }
            Sort.NAME -> compareBy<DownloadItem> { !it.status.isActive }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.fileName }
            Sort.SIZE -> compareBy<DownloadItem> { !it.status.isActive }.thenByDescending { it.totalBytes }.thenByDescending { it.createdAt }
        }
        return items.filter { filter.takes(it) && matches(it, words) }.sortedWith(order)
    }

    private fun group(item: DownloadItem): Int = when {
        item.status.isActive -> 0
        item.status == DownloadStatus.COMPLETED -> 2
        else -> 1
    }

    private fun matches(item: DownloadItem, words: List<String>): Boolean {
        if (words.isEmpty()) return true
        val text = (item.fileName + " " + Format.hostOf(item.url)).lowercase()
        return words.all { it in text }
    }
}
