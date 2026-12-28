package com.khalsatorrent.amazedlr.core

import com.khalsatorrent.amazedlr.core.DownloadList.Filter
import com.khalsatorrent.amazedlr.core.DownloadList.Sort
import com.khalsatorrent.amazedlr.platform.DownloadIntents
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadListTest {
    private fun item(name: String, status: DownloadStatus, at: Long, size: Long = 0L, site: String = "a.example") =
        DownloadItem(id = name, url = "https://$site/$name", fileName = name, status = status, createdAt = at, totalBytes = size)

    private val items = listOf(
        item("banana.zip", DownloadStatus.COMPLETED, 5, 300),
        item("Apple film.mp4", DownloadStatus.PAUSED, 1, 900, "films.example"),
        item("cherry.pdf", DownloadStatus.DOWNLOADING, 2, 10),
        item("date.pdf", DownloadStatus.WAITING, 3, 20),
        item("elder.pdf", DownloadStatus.FAILED, 4, 500)
    )

    private fun names(filter: Filter = Filter.ALL, sort: Sort = Sort.NEWEST, search: String = "") =
        DownloadList.show(items, filter, sort, search).map { it.fileName.substringBefore('.').lowercase() }

    @Test
    fun newestShowsRunningThenUnfinishedThenDone() {
        assertEquals(listOf("cherry", "elder", "date", "apple film", "banana"), names())
    }

    @Test
    fun otherOrdersKeepRunningOnesOnTop() {
        assertEquals(listOf("cherry", "apple film", "banana", "date", "elder"), names(sort = Sort.NAME))
        assertEquals(listOf("cherry", "apple film", "elder", "banana", "date"), names(sort = Sort.SIZE))
    }

    @Test
    fun waitingOnesCountAsActive() {
        assertEquals(listOf("cherry", "date"), names(Filter.ACTIVE))
        for (filter in Filter.entries) assertEquals(filter.label, items.count(filter::takes), names(filter).size)
    }

    @Test
    fun searchFindsAllWordsInNameAndSite() {
        assertEquals(listOf("apple film"), names(search = " FILM  apple "))
        assertEquals(listOf("apple film"), names(search = "films.example"))
        assertEquals(listOf("cherry"), names(Filter.ACTIVE, search = "cherry"))
        assertTrue(names(search = "apple banana").isEmpty())
        assertEquals(5, names(search = "   ").size)
    }

    @Test
    fun unknownOrderIsTheUsualOne() {
        assertEquals(Sort.NEWEST, Sort.of("by colour"))
        assertEquals(Sort.SIZE, Sort.of("size"))
    }

    @Test
    fun startingAgainForgetsProgressOnly() {
        val before = item("a.zip", DownloadStatus.PAUSED, 1, 100).copy(
            downloadedBytes = 60, completedChunks = listOf(0, 1), proxyBytes = 5, mobileBytes = 6, activeMs = 1_000,
            lanes = listOf(LaneInfo(0, "Lane 01", bytesDownloaded = 60, chunksCompleted = 2))
        )
        assertEquals(60L, before.averageSpeedBps)
        val after = before.fromScratch()
        assertEquals(0L, after.downloadedBytes + after.proxyBytes + after.mobileBytes + after.activeMs + after.lanes.single().bytesDownloaded)
        assertTrue(after.completedChunks.isEmpty())
        assertEquals(100L, after.totalBytes)
        assertEquals(0L, after.averageSpeedBps)
    }

    @Test
    fun sharedFilesGetOneTypeThatFitsAll() {
        assertEquals("image/png", DownloadIntents.commonType(listOf("image/png", "image/png")))
        assertEquals("image/*", DownloadIntents.commonType(listOf("image/png", "image/jpeg")))
        assertEquals("*/*", DownloadIntents.commonType(listOf("image/png", "video/mp4")))
    }
}
