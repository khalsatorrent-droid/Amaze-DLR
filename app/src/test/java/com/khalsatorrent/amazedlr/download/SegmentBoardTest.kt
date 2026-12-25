package com.khalsatorrent.amazedlr.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SegmentBoardTest {
    @Test
    fun partsComeInOrder_brokenOnesFirst_refusedOnesLast() {
        val board = SegmentBoard(6, setOf(1))
        val first = board.next(0, 0)!!
        assertEquals(0, first.chunk)
        val second = board.next(1, 0)!!
        assertEquals("1 was there already", 2, second.chunk)
        board.giveBack(first)
        assertEquals(0, board.next(2, 0)!!.chunk)
        board.giveBack(second, refused = true)
        assertEquals(listOf(3, 4, 5, 2), List(4) { board.next(it, 0)!!.chunk })
        assertNull(board.next(9, 0))
    }

    @Test
    fun theSizeIsLearnedFromWhatArrives() {
        val board = SegmentBoard(10, emptySet(), guessedBytes = 1_000)
        assertEquals(10_000L, board.missing)
        val piece = board.next(0, 0)!!
        board.stored(piece, 400, 10)
        assertEquals(9_600L, board.missing)
        assertEquals(400L, board.activeBytes)
        assertTrue(board.arrived(piece))
        board.finish(piece.chunk)
        assertEquals(400L, board.typicalBytes)
        assertEquals(3_600L, board.missing)
        assertEquals(1, board.doneParts)
    }

    @Test
    fun aSlowPartIsFetchedTwice_andTheFirstToFinishWins() {
        val board = SegmentBoard(1, emptySet())
        val slow = board.next(0, 0)!!
        board.expect(slow, 1_000_000)
        board.stored(slow, 10_000, 2_000) // 40 kbit/s
        var stopped = false
        slow.abort = { stopped = true }
        assertNull("not worth it for a lane as slow", board.help(1, 2_100, 5.0))
        val fast = board.help(1, 2_100, 500.0)!!
        assertEquals(0, fast.chunk)
        assertNull("two are enough", board.help(2, 2_200, 500.0))
        assertTrue(board.arrived(fast))
        assertTrue(stopped && slow.superseded)
        assertEquals(0L, board.room(slow))
        assertFalse(board.arrived(slow))
        board.giveBack(slow)
        assertNull(board.next(0, 3_000))
        board.finish(0)
        assertTrue(board.isDone)
    }

    @Test
    fun aSilentPartIsTakenOver() {
        val board = SegmentBoard(1, emptySet())
        val silent = board.next(0, 0)!!
        var stopped = false
        silent.abort = { stopped = true }
        val taken = board.help(1, 4_000, 100.0)
        assertNotNull(taken)
        assertTrue(stopped)
        assertFalse("this one is to blame", silent.superseded)
    }

    @Test
    fun aPartThatCouldNotBeSavedComesAgain() {
        val board = SegmentBoard(1, emptySet())
        val piece = board.next(0, 0)!!
        assertTrue(board.arrived(piece))
        board.again(0)
        assertFalse(board.isDone)
        assertEquals(0, board.next(1, 0)!!.chunk)
    }
}
