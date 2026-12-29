package com.khalsatorrent.amazedlr.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BoostLimitTest {
    @Test
    fun unlimitedIsTheFirstChoice() {
        assertEquals(BoostLimit.UNLIMITED, BoostLimit.options.first())
    }

    @Test
    fun unlimitedIsLabelledPlainly() {
        assertEquals("Unlimited", BoostLimit.label(0))
        assertEquals("Unlimited", BoostLimit.label(BoostLimit.UNLIMITED))
        assertTrue(BoostLimit.isUnlimited(0))
        assertTrue(BoostLimit.isUnlimited(-5))
        assertFalse(BoostLimit.isUnlimited(256))
    }

    @Test
    fun cappedChoicesKeepTheirUnits() {
        assertEquals("256 MB", BoostLimit.label(256))
        assertEquals("512 MB", BoostLimit.label(512))
        assertEquals("1 GB", BoostLimit.label(1024))
        assertEquals("5 GB", BoostLimit.label(5120))
        assertEquals("10 GB", BoostLimit.label(10240))
    }

    @Test
    fun unlimitedNoteDoesNotMentionAStopPoint() {
        val note = BoostLimit.note(0, monthly = false)
        assertTrue(note.contains("No cap"))
        assertFalse(note.contains("stops using mobile data after"))
        assertTrue(BoostLimit.note(1024, monthly = true).contains("1 GB a month"))
        assertTrue(BoostLimit.note(512, monthly = false).contains("512 MB a day"))
    }

    @Test
    fun theIntroNamesOnlyWhatReallyPausesBoost() {
        assertEquals(
            "Mobile data adds to Wi-Fi for more speed. Boost pauses at your limit, while roaming, on a VPN, with Data Saver on and with battery saver on. It uses mobile data and battery.",
            BoostLimit.intro(1024, inBatterySaver = false)
        )
        assertEquals(
            "Mobile data adds to Wi-Fi for more speed. Boost pauses while roaming, on a VPN and with Data Saver on. It uses mobile data and battery.",
            BoostLimit.intro(0, inBatterySaver = true)
        )
    }

    @Test
    fun usageLineSaysUnlimitedInsteadOfOmittingTheLimit() {
        val unlimited = BoostLimit.usage(150L * 1024 * 1024, 0, monthly = false)
        assertTrue(unlimited, unlimited.contains("150.0 MB"))
        assertTrue(unlimited, unlimited.contains("Limit: Unlimited"))
        val capped = BoostLimit.usage(150L * 1024 * 1024, 1024, monthly = true)
        assertTrue(capped, capped.contains("this month"))
        assertTrue(capped, capped.contains("of 1 GB"))
    }

    @Test
    fun statusHasAStateLineAndAUsageLine() {
        val (head, usage) = BoostLimit.status("Using Wi-Fi and mobile data", 0L, 0, monthly = false)
        assertEquals("Using Wi-Fi and mobile data", head)
        assertEquals("Used today: 0 B. Limit: Unlimited.", usage)
        assertEquals("Ready", BoostLimit.status("", 0L, 512, monthly = false).first)
    }
}
