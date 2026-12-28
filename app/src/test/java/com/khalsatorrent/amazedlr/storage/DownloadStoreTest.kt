package com.khalsatorrent.amazedlr.storage

import com.khalsatorrent.amazedlr.core.DownloadItem
import com.khalsatorrent.amazedlr.core.DownloadStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DownloadStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val file get() = File(folder.root, "downloads.json")
    private val next get() = File(folder.root, "downloads.json.tmp")
    private val copy get() = File(folder.root, "downloads.unreadable.json")

    private fun item(id: String) = DownloadItem(id = id, url = "https://a.example/$id.zip", status = DownloadStatus.PAUSED, multipart = false)

    @Test
    fun givesBackWhatWasStored() {
        assertTrue(DownloadStore(folder.root).save(listOf(item("a"), item("b"))))
        val store = DownloadStore(folder.root)
        assertEquals(listOf("a", "b"), store.load().map { it.id })
        assertTrue(store.complete)
        assertFalse("nothing is left lying around", next.exists())
    }

    @Test
    fun startsEmptyWithoutAFile() {
        val store = DownloadStore(folder.root)
        assertTrue(store.load().isEmpty())
        assertTrue(store.complete)
    }

    @Test
    fun findsTheListThatAnEarlierVersionHadNotYetRenamed() {
        DownloadStore(folder.root).save(listOf(item("a")))
        assertTrue(file.renameTo(next))
        val store = DownloadStore(folder.root)
        assertEquals(listOf("a"), store.load().map { it.id })
        assertTrue(store.complete)
    }

    @Test
    fun anInterruptedSaveLeavesTheOldList() {
        DownloadStore(folder.root).save(listOf(item("a")))
        next.writeText("""[{"id":"b","ur""")
        assertEquals(listOf("a"), DownloadStore(folder.root).load().map { it.id })
    }

    @Test
    fun oneDamagedEntryDoesNotTakeTheOthersWithIt() {
        file.writeText("""[{"id":"a","url":"https://a.example/a"},{"id":"no address"},{"id":"c","url":"https://a.example/c","someday":1}]""")
        val store = DownloadStore(folder.root)
        assertEquals(listOf("a", "c"), store.load().map { it.id })
        assertFalse("files of the missing one must stay", store.complete)
        assertTrue(copy.readText().contains("no address"))
    }

    @Test
    fun keepsWhatItCannotRead() {
        file.writeText("not a list")
        val store = DownloadStore(folder.root)
        assertTrue(store.load().isEmpty())
        assertFalse(store.complete)
        assertEquals("not a list", copy.readText())
    }

    @Test
    fun whatWasRunningIsPausedAfterwards() {
        DownloadStore(folder.root).save(listOf(item("a").copy(status = DownloadStatus.DOWNLOADING, speedBps = 5)))
        val loaded = DownloadStore(folder.root).load().single()
        assertEquals(DownloadStatus.PAUSED, loaded.status)
        assertEquals(0L, loaded.speedBps)
    }
}
