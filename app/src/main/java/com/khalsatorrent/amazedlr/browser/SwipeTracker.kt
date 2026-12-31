package com.khalsatorrent.amazedlr.browser

import kotlin.math.abs

/**
 * Decides whether a finger on a page means a swipe for the app.
 *
 * The page comes first: a carousel, a map or a slider keeps its own movements. The script in
 * the page says when the page has no use for one ([allow]), and without that nothing happens.
 * A busy page may only say so when a quick finger is gone again, and that still counts.
 * Distances are in pixels, times in milliseconds.
 */
class SwipeTracker(
    /** How far a finger goes before it counts as moving. */
    private val slop: Float,
    /** How far it must have come when the page answers after it is gone. */
    private val enough: Float
) {
    enum class Answer { WAIT, NEVER, TAKE }

    private var startX = 0f
    private var startY = 0f
    private var startAt = 0L
    private var allowed = false
    private var moving = false
    private var over = true
    private var lastX = 0f
    private var goneAt = 0L

    /** Whether the finger went to the right. */
    val rightwards: Boolean get() = lastX > startX

    /** A finger came down. Outside of [from] to [to], the edge belongs to Android's back gesture. */
    fun down(x: Float, y: Float, at: Long, from: Float, to: Float) {
        startX = x
        startY = y
        lastX = x
        goneAt = 0L
        startAt = at
        allowed = false
        moving = false
        over = x < from || x > to
    }

    /** The page has no use for this movement. True when the finger is already gone and the swipe is to be done now. */
    fun allow(at: Long): Boolean {
        if (allowed) return false
        allowed = true
        return goneAt > 0L && at - goneAt < LATE_MS && isSwipe()
    }

    /** The finger is gone. True when the page had answered since the last movement, so the swipe is to be done now. */
    fun up(at: Long): Boolean {
        goneAt = at
        return allowed && isSwipe()
    }

    private fun isSwipe() = !over && moving && abs(lastX - startX) >= enough

    fun giveUp() {
        over = true
    }

    /** How fast the finger was when it left, in pixels per second to the right, see [speedAtEnd]. */
    fun speed(measured: Float, x: Float, at: Long): Float = speedAtEnd(measured, x - startX, at - startAt)

    fun move(x: Float, y: Float, at: Long, fingers: Int): Answer {
        if (over) return Answer.NEVER
        val aside = abs(x - startX)
        val along = abs(y - startY)
        if (fingers > 1) return never()
        lastX = x
        if (!moving) {
            if (aside < slop && along < slop) return Answer.WAIT
            // Scrolling, or marking text after a long press.
            if (aside < along * 1.7f || at - startAt > HOLD_MS) return never()
            moving = true
        }
        return when {
            aside < along * 1.7f -> never()
            allowed -> Answer.TAKE
            else -> Answer.WAIT
        }
    }

    private fun never(): Answer {
        over = true
        return Answer.NEVER
    }

    companion object {
        /** Shorter than Android's long press. */
        private const val HOLD_MS = 350L

        /** Later than this, nobody connects the panel with the swipe any more. */
        private const val LATE_MS = 600L

        /**
         * [measured] is what Android says, which is nothing at all when the app was busy with the panel and heard of
         * the end late. Then the whole way counts: [moved] pixels in [ms].
         */
        fun speedAtEnd(measured: Float, moved: Float, ms: Long): Float {
            val whole = moved * 1_000f / ms.coerceAtLeast(1L)
            return if (measured * whole < 0f || abs(measured) > abs(whole)) measured else whole
        }
    }
}
