package com.khalsatorrent.amazedlr.core

import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.concurrent.thread
import kotlin.system.measureTimeMillis

class SpeedLimiterTest {
    @After
    fun reset() {
        SpeedLimiter.bytesPerSecond = 0
    }

    @Test
    fun severalConnectionsShareOneLimit() {
        SpeedLimiter.bytesPerSecond = 1_000_000
        val ms = measureTimeMillis {
            List(4) { thread { repeat(10) { SpeedLimiter.pass(25_000) } } }.forEach { it.join() }
        }
        // One million bytes in total.
        assertTrue("took $ms ms", ms in 850..1_600)
    }

    @Test
    fun noLimitNoWaiting() {
        val ms = measureTimeMillis { repeat(10_000) { SpeedLimiter.pass(1_000_000) } }
        assertTrue("took $ms ms", ms < 200)
    }
}
