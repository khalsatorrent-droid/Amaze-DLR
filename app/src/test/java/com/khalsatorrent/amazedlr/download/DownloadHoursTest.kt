package com.khalsatorrent.amazedlr.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadHoursTest {
    private fun at(hour: Int, minute: Int = 0) = hour * 60 + minute

    @Test
    fun hoursMayReachPastMidnight() {
        for (now in listOf(at(23), at(23, 59), at(0), at(6, 59))) assertTrue("$now", DownloadHours.contains(at(23), at(7), now))
        for (now in listOf(at(7), at(12), at(22, 59))) assertFalse("$now", DownloadHours.contains(at(23), at(7), now))
        assertTrue(DownloadHours.contains(at(9), at(17), at(9)))
        assertFalse(DownloadHours.contains(at(9), at(17), at(17)))
        assertTrue("the same time twice means the whole day", DownloadHours.contains(at(8), at(8), at(20)))
    }

    @Test
    fun tellsWhenThatChanges() {
        assertEquals(60, DownloadHours.minutesToChange(at(23), at(7), at(22)))
        assertEquals(8 * 60, DownloadHours.minutesToChange(at(23), at(7), at(23)))
        assertEquals(1, DownloadHours.minutesToChange(at(23), at(7), at(6, 59)))
        assertEquals(16 * 60, DownloadHours.minutesToChange(at(23), at(7), at(7)))
    }
}
