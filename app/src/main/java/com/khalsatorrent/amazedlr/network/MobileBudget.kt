package com.khalsatorrent.amazedlr.network

/**
 * Counts the mobile data that Boost uses and stops at the user's limit.
 *
 * What is about to be used is written down before it is used, a few megabytes at a time.
 * So the limit holds even when Android ends the app in the middle of a download.
 */
class MobileBudget(
    private val load: (period: String) -> Long,
    private val save: (period: String, bytes: Long) -> Unit,
    /** The current day or month, as the user counts. */
    private val period: () -> String,
    /** Bytes allowed in one period, 0 for no limit. */
    private val limit: () -> Long
) {
    private var current = period()
    private var used = load(current)

    /** What is written down; never less than [used]. */
    private var saved = used

    @get:Synchronized
    val usedBytes: Long get() {
        turn()
        return used
    }

    @get:Synchronized
    val exhausted: Boolean get() {
        turn()
        return limit().let { it > 0L && used >= it }
    }

    /** Records [bytes]. False when the limit is reached. */
    @Synchronized
    fun spend(bytes: Int): Boolean {
        turn()
        used += bytes + bytes * OVERHEAD_PERCENT / 100
        if (used > saved) {
            saved = used + AHEAD_BYTES
            save(current, saved)
        }
        return limit().let { it <= 0L || used < it }
    }

    /** Nothing uses mobile data any more, so the exact count can be written down. */
    @Synchronized
    fun settle() {
        if (saved == used) return
        saved = used
        save(current, used)
    }

    @Synchronized
    fun reset() {
        used = 0L
        saved = 0L
        save(current, 0L)
    }

    /** Starts a new count when a new day or month has begun. */
    private fun turn() {
        val now = period()
        if (now == current) return
        settle()
        current = now
        used = load(now)
        saved = used
    }

    private companion object {
        const val AHEAD_BYTES = 8L * 1024 * 1024

        /** Headers and acknowledgements count for the provider, too. */
        const val OVERHEAD_PERCENT = 3
    }
}
