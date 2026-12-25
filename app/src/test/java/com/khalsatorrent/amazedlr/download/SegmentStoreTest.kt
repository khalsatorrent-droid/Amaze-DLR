package com.khalsatorrent.amazedlr.download

import com.khalsatorrent.amazedlr.stream.HlsPlaylist
import com.khalsatorrent.amazedlr.stream.HlsSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SegmentStoreTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun media(count: Int, header: Boolean = false) = HlsPlaylist.Media(
        List(count) { HlsSegment("https://a.example/$it", 4.0, it.toLong(), null) },
        header = if (header) HlsSegment("https://a.example/init", 0.0, 0, null) else null, live = false
    )

    private fun SegmentStore.put(part: Int, text: String) {
        val file = loading().apply { writeText(text) }
        save(part, file) { data, _ -> data }
    }

    private fun names(folder: File) = folder.list()!!.toSet()

    @Test
    fun partsEndUpInOrderWhateverOrderTheyArriveIn() {
        val store = SegmentStore(temp.root, listOf(media(4, header = true), media(3)))
        assertEquals(emptySet<Int>(), store.resume { "[head]".toByteArray() })
        for ((part, text) in listOf(2 to "C", 5 to "y", 0 to "A", 1 to "B", 3 to "D", 6 to "z", 4 to "x")) store.put(part, text)
        assertEquals("[head]ABCD", store.files[0].readText())
        assertEquals("xyz", store.files[1].readText())
        assertEquals("nothing is left over", setOf("track0.part", "track0.part.done", "track1.part", "track1.part.done"), names(temp.root))
        assertEquals(13L, store.savedBytes)
    }

    @Test
    fun anInterruptedDownloadKeepsEveryCompletePart() {
        val first = SegmentStore(temp.root, listOf(media(6)))
        first.resume { ByteArray(0) }
        first.put(0, "A"); first.put(1, "B"); first.put(4, "E")
        first.loading().writeText("half of someth") // the app ended here
        first.files[0].appendText("junk after the last note")

        val second = SegmentStore(temp.root, listOf(media(6)))
        assertEquals(setOf(0, 1, 4), second.resume { ByteArray(0) })
        assertEquals(3L, second.savedBytes)
        assertTrue(names(temp.root).none { it.startsWith("loading") })
        second.put(3, "D"); second.put(5, "F"); second.put(2, "C")
        assertEquals("ABCDEF", second.files[0].readText())
    }

    @Test
    fun anotherVideoAtTheSameLinkStartsFromTheBeginning() {
        SegmentStore(temp.root, listOf(media(3))).apply { resume { ByteArray(0) }; put(0, "A") }
        val other = SegmentStore(temp.root, listOf(media(5)))
        assertEquals(emptySet<Int>(), other.resume { ByteArray(0) })
        assertEquals(0L, other.files[0].length())
    }
}
