package com.khalsatorrent.amazedlr

import com.khalsatorrent.amazedlr.browser.BrowserData
import com.khalsatorrent.amazedlr.browser.SavedPage
import com.khalsatorrent.amazedlr.browser.SavedPages
import com.khalsatorrent.amazedlr.browser.SwipeTracker
import com.khalsatorrent.amazedlr.browser.SwipeTracker.Answer
import com.khalsatorrent.amazedlr.core.Batch
import com.khalsatorrent.amazedlr.core.SwipeAction
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipesAndBookmarksTest {
    private fun finger(x: Float = 500f, y: Float = 800f) = SwipeTracker(slop = 24f, enough = 160f).apply { down(x, y, 0L, 60f, 1020f) }

    @Test
    fun aSwipeIsTakenOnlyWhenThePageHasNoUseForIt() {
        val silent = finger()
        assertEquals(Answer.WAIT, silent.move(490f, 800f, 16, 1))
        assertEquals(Answer.WAIT, silent.move(440f, 805f, 40, 1))
        // The answer of the page comes a moment after the movement began.
        assertFalse(silent.allow(50))
        assertEquals(Answer.TAKE, silent.move(420f, 806f, 56, 1))
        assertFalse(silent.rightwards)

        // Without an answer the page keeps it, however far it goes.
        val kept = finger()
        assertEquals(Answer.WAIT, kept.move(300f, 805f, 60, 1))
        assertEquals(Answer.WAIT, kept.move(80f, 805f, 200, 1))
    }

    @Test
    fun aQuickSwipeCountsWhenThePageAnswersAfterIt() {
        fun flick(to: Float, y: Float = 805f) = finger().apply { move((500f + to) / 2, (800f + y) / 2, 40, 1); move(to, y, 80, 1); up(90) }
        val right = flick(800f)
        assertTrue(right.allow(200))
        assertTrue(right.rightwards)
        assertFalse("only once", right.allow(210))
        assertFalse("long after", flick(800f).allow(900))
        assertFalse("hardly moved", flick(560f).allow(200))
        assertFalse("a scroll", flick(600f, 300f).allow(200))
        assertFalse("taken away by Android", flick(800f).apply { giveUp() }.allow(200))
        assertFalse("a tap", finger().apply { up(50) }.allow(60))
    }

    @Test
    fun anAnswerBetweenTheLastMovementAndTheEndCounts() {
        fun answered(to: Float) = finger().apply { move((500f + to) / 2, 803f, 40, 1); move(to, 805f, 80, 1); assertFalse(allow(85)) }
        assertTrue(answered(800f).up(90))
        assertFalse("hardly moved", answered(560f).up(90))
        assertFalse("taken away by Android", answered(800f).apply { giveUp() }.up(90))
        assertFalse("without an answer", finger().apply { move(650f, 803f, 40, 1); move(800f, 805f, 80, 1) }.up(90))
    }

    @Test
    fun aFlickIsFastEvenWhenTheAppWasBusy() {
        // 360 pixels in 60 ms, and the end heard of 120 ms later.
        assertEquals(2_000f, finger().speed(0f, 860f, 180), 1f)
        assertEquals(-2_000f, finger().speed(0f, 140f, 180), 1f)
        assertEquals("what Android measured", 6_000f, finger().speed(6_000f, 860f, 180), 1f)
        assertEquals("pushed back at the end", -900f, finger().speed(-900f, 700f, 180), 1f)
        assertEquals("held for a while", 180f, finger().speed(0f, 860f, 2_000), 1f)
    }

    @Test
    fun scrollingMarkingTextZoomingAndTheEdgeAreLeftAlone() {
        val scroll = finger().apply { allow(1) }
        assertEquals(Answer.NEVER, scroll.move(480f, 760f, 30, 1))
        assertEquals("a scroll does not turn into a swipe", Answer.NEVER, scroll.move(300f, 760f, 60, 1))

        val marking = finger().apply { allow(1) }
        assertEquals(Answer.WAIT, marking.move(502f, 800f, 300, 1))
        assertEquals(Answer.NEVER, marking.move(560f, 800f, 700, 1))

        val zoom = finger().apply { allow(1) }
        assertEquals(Answer.NEVER, zoom.move(400f, 800f, 30, 2))
        assertEquals(Answer.NEVER, finger(x = 20f).apply { allow(1) }.move(200f, 800f, 30, 1))
        assertEquals(Answer.NEVER, finger(x = 1050f).apply { allow(1) }.move(800f, 800f, 30, 1))

        // The next finger starts afresh.
        zoom.down(500f, 800f, 1_000, 60f, 1020f)
        zoom.allow(1_010)
        assertEquals(Answer.TAKE, zoom.move(560f, 800f, 1_030, 1))
    }

    private val saved = listOf(
        SavedPage("https://github.com/", "GitHub", 1, "Work"),
        SavedPage("https://www.example.com/github-tips", "Tips", 2),
        SavedPage("https://news.example.org/", "Morning news", 3, "reading"),
        SavedPage("https://docs.example.org/", "Handbook", 4, "Work")
    )

    @Test
    fun bookmarksAreInFolders() {
        assertEquals(listOf("reading" to 1, "Work" to 2), SavedPages.folders(saved))
        assertEquals(listOf("Handbook", "GitHub"), SavedPages.inFolder(saved, "Work").map { it.title })
        assertEquals(listOf("Tips"), SavedPages.inFolder(saved, "").map { it.title })
        assertEquals("a folder is found by its name", listOf("GitHub", "Handbook"), SavedPages.search(saved, "work").map { it.title })
        assertEquals(listOf("Morning news"), SavedPages.search(saved, "news example").map { it.title })
        val changed = SavedPages.changed(saved, "https://github.com/", "  ", "  Code   and tools ")
        assertEquals("github.com", changed.first().title)
        assertEquals("Code and tools", changed.first().folder)
        assertEquals(saved.drop(1), changed.drop(1))
    }

    @Test
    fun bookmarksOfOlderVersionsAreStillRead() {
        val old = """{"bookmarks":[{"url":"https://a.example/","title":"A","at":5}],"history":[],"tabs":[]}"""
        assertEquals(listOf(SavedPage("https://a.example/", "A", 5, "")), Json { ignoreUnknownKeys = true }.decodeFromString<BrowserData>(old).bookmarks)
    }

    @Test
    fun typingSuggestsWhatIsKnown() {
        val history = listOf(SavedPage("https://github.com/", "GitHub", 9), SavedPage("https://gitlab.com/x", "Lab", 8), SavedPage("https://blog.example/", "About git", 7))
        val hits = SavedPages.suggest("git", listOf(SavedPage("https://gitlab.com/x", "Lab")), saved, history)
        assertEquals(listOf("gitlab.com/x", "github.com", "example.com/github-tips", "blog.example"), hits.map { it.page.url.removePrefix("https://").removePrefix("www.").removeSuffix("/") })
        assertEquals(SavedPages.Origin.TAB, hits[0].origin)
        assertEquals(SavedPages.Origin.BOOKMARK, hits[1].origin)
        assertEquals("typed with the scheme", "https://github.com/", SavedPages.suggest("https://github", emptyList(), saved, history).first().page.url)
        assertEquals("nothing typed shows the last pages", history, SavedPages.suggest("", emptyList(), saved, history).map { it.page })
        assertTrue(SavedPages.suggest("zebra", emptyList(), saved, history).isEmpty())
    }

    @Test
    fun severalFilesCanShareOneName() {
        assertEquals(listOf("Goa 01.jpg", "Goa 02.png", "Goa 03"), Batch.numbered(listOf("a.jpg", "b.x.png", "noending"), " Goa "))
        assertEquals(listOf("Goa.jpg"), Batch.numbered(listOf("a.jpg"), "Goa"))
        assertEquals(listOf("a.jpg", "b.jpg"), Batch.numbered(listOf("a.jpg", "b.jpg"), "  "))
        assertEquals("Goa 100.jpg", Batch.numbered(List(100) { "$it.jpg" }, "Goa").last())
    }

    @Test
    fun anUnknownSwipeTakesTheUsualOne() {
        assertEquals(SwipeAction.NOTHING, SwipeAction.of("nothing", SwipeAction.OVERVIEW))
        assertEquals(SwipeAction.OVERVIEW, SwipeAction.of("something new", SwipeAction.OVERVIEW))
    }
}
