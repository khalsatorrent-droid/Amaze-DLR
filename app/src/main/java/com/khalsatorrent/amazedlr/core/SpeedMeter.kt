package com.khalsatorrent.amazedlr.core

/**
 * Measures one transfer. The wait for the first byte is kept apart from the speed after
 * it, and because a new connection needs a while to reach full speed, the second half
 * counts when it was faster. Times are in milliseconds.
 */
class SpeedMeter(private val expectedBytes: Long, private val askedAt: Long) {
    private var firstAt = -1L
    private var firstBytes = 0L
    private var halfAt = -1L
    private var halfBytes = 0L
    private var lastAt = askedAt

    var bytes = 0L
        private set

    val firstByteMs: Long get() = if (firstAt < 0) lastAt - askedAt else firstAt - askedAt

    /** Milliseconds since the first byte arrived. */
    val runningMs: Long get() = if (firstAt < 0) 0L else lastAt - firstAt

    fun add(count: Int, now: Long) {
        bytes += count
        lastAt = now
        if (firstAt < 0) {
            firstAt = now
            firstBytes = bytes // already on their way: they say nothing about the speed
        }
        if (halfAt < 0 && bytes >= expectedBytes / 2) {
            halfAt = now
            halfBytes = bytes
        }
    }

    fun mbps(): Double {
        val whole = rate(bytes - firstBytes, lastAt - firstAt)
        val second = if (halfAt >= 0 && lastAt - halfAt >= MIN_WINDOW_MS) rate(bytes - halfBytes, lastAt - halfAt) else 0.0
        return maxOf(whole, second)
    }

    private fun rate(count: Long, millis: Long) = if (count <= 0) 0.0 else count * 8.0 / 1000.0 / millis.coerceAtLeast(1L)

    private companion object {
        const val MIN_WINDOW_MS = 150L
    }
}
