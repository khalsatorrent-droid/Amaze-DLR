package com.khalsatorrent.amazedlr.download

/** The part of the day in which downloads may run, in minutes after midnight. It may reach past midnight. */
object DownloadHours {
    private const val DAY = 24 * 60

    fun contains(from: Int, until: Int, now: Int): Boolean = when {
        from == until -> true
        from < until -> now in from until until
        else -> now >= from || now < until
    }

    /** Minutes until downloads may start or have to stop. */
    fun minutesToChange(from: Int, until: Int, now: Int): Int {
        if (from == until) return DAY
        val next = if (contains(from, until, now)) until else from
        return ((next - now + DAY) % DAY).let { if (it == 0) DAY else it }
    }
}
