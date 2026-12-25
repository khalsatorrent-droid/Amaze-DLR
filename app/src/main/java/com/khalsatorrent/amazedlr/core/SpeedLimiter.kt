package com.khalsatorrent.amazedlr.core

/** Keeps all downloads together below a chosen speed. */
object SpeedLimiter {
    @Volatile
    var bytesPerSecond: Long = 0L

    private val lock = Any()
    private var freeAt = 0L

    /** Call after receiving [count] bytes; waits as long as the limit asks for. */
    fun pass(count: Int) {
        val limit = bytesPerSecond
        if (limit <= 0L) return
        val waitNs = synchronized(lock) {
            val now = System.nanoTime()
            val start = maxOf(freeAt, now)
            freeAt = start + count * 1_000_000_000L / limit
            start - now
        }
        // Short waits, so that pausing stays quick and one lane cannot sleep for minutes.
        if (waitNs > 0) Thread.sleep((waitNs / 1_000_000L).coerceAtMost(2_000L))
    }
}
