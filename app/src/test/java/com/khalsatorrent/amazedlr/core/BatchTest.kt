package com.khalsatorrent.amazedlr.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BatchTest {
    @Test
    fun findsEveryLinkOnce() {
        val text = "one https://a.example/1.zip, two:\nhttps://a.example/2.zip\nhttps://a.example/1.zip and no link here"
        assertEquals(listOf("https://a.example/1.zip", "https://a.example/2.zip"), Batch.links(text))
    }

    @Test
    fun expandsNumberRangesAndKeepsLeadingZeros() {
        assertEquals(
            listOf("https://a.example/p08.jpg", "https://a.example/p09.jpg", "https://a.example/p10.jpg"),
            Batch.links("https://a.example/p[08-10].jpg")
        )
        assertEquals(listOf("https://a.example/9", "https://a.example/10"), Batch.links("https://a.example/[9-10]"))
    }

    @Test
    fun separatesLinksWithoutSpacesBetweenThem() {
        assertEquals(listOf("https://a.example/1.zip", "https://a.example/2.zip"), Batch.links("https://a.example/1.zip,https://a.example/2.zip"))
        // An address inside an address is one link.
        assertEquals(1, Batch.links("https://a.example/go?to=https://b.example/2.zip").size)
    }

    @Test
    fun tellsListsFromSentences() {
        assertTrue(Batch.isOnlyLinks("https://a.example/1.zip\nhttps://a.example/2.zip, https://a.example/3.zip"))
        assertFalse(Batch.isOnlyLinks("Look: https://a.example/1.zip"))
        assertFalse(Batch.isOnlyLinks("  "))
    }

    @Test
    fun ignoresRangesThatMakeNoSense() {
        assertTrue(Batch.links("https://a.example/[1-100000].jpg").size <= 1)
        assertTrue(Batch.links("https://a.example/[9-2].jpg").size <= 1)
        assertTrue(Batch.links("nothing").isEmpty())
    }
}
