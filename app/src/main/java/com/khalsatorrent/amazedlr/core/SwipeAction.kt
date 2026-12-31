package com.khalsatorrent.amazedlr.core

/** What a swipe to the side opens in the browser. */
enum class SwipeAction(val key: String, val label: String) {
    BOOKMARKS("bookmarks", "Bookmarks"),
    OVERVIEW("overview", "Overview"),
    NOTHING("nothing", "Nothing");

    companion object {
        fun of(key: String, otherwise: SwipeAction): SwipeAction = entries.firstOrNull { it.key == key } ?: otherwise
    }
}
