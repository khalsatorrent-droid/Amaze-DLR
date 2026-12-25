package com.khalsatorrent.amazedlr.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MobileBudgetTest {
    private val disk = HashMap<String, Long>()
    private var today = "2026-12-25"
    private var limit = 100_000_000L
    private fun budget() = MobileBudget({ disk[it] ?: 0L }, { period, bytes -> disk[period] = bytes }, { today }, { limit })

    @Test
    fun stopsAtTheLimit_andStartsAgainTheNextDay() {
        val budget = budget()
        var spent = 0L
        while (budget.spend(1_000_000)) spent += 1_000_000
        assertTrue("$spent", spent in 90_000_000L..100_000_000L)
        assertTrue(budget.exhausted)
        today = "2026-12-26"
        assertFalse(budget.exhausted)
        assertEquals(0L, budget.usedBytes)
        assertTrue(budget.spend(1_000))
    }

    @Test
    fun theLimitHoldsEvenWhenTheAppIsEndedWithoutNotice() {
        var real = 0L
        // The app is ended after every 5 MB and starts again with what is on the disk.
        repeat(200) {
            val budget = budget()
            repeat(5) { if (!budget.exhausted && budget.spend(1_000_000)) real += 1_000_000 }
        }
        assertTrue("$real", real <= 100_000_000L)
    }

    @Test
    fun anOrderlyEndKeepsTheExactCount() {
        budget().apply { spend(1_000_000); settle() }
        assertEquals(1_030_000L, budget().usedBytes)
    }

    @Test
    fun withoutALimitItOnlyCounts() {
        limit = 0L
        val budget = budget()
        repeat(500) { assertTrue(budget.spend(1_000_000)) }
        assertFalse(budget.exhausted)
        assertEquals(515_000_000L, budget.usedBytes)
    }
}
