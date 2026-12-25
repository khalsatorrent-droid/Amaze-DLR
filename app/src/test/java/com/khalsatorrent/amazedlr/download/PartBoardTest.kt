package com.khalsatorrent.amazedlr.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class PartBoardTest {
    private val mb = 1024L * 1024L

    @Test
    fun skipsCompletedPartsAndShortensTheLastOne() {
        val board = PartBoard(totalBytes = 250, chunkSize = 100, totalChunks = 3, completed = listOf(0))
        val first = board.next(0, 0)!!
        val last = board.next(1, 0)!!
        assertEquals(100L to 200L, first.from to first.endExclusive)
        assertEquals(200L to 250L, last.from to last.endExclusive)
        assertNull(board.next(2, 0))
    }

    @Test
    fun aBrokenPieceContinuesWhereItStopped() {
        val done = ArrayList<Pair<Int, Int>>()
        val board = PartBoard(100, 100, 1, emptyList()) { lane, chunk -> done += lane to chunk }
        val first = board.next(3, 0)!!
        board.stored(first, 40, 1)
        board.giveBack(first)
        val rest = board.next(5, 2)!!
        assertEquals(40L to 100L, rest.from to rest.endExclusive)
        board.stored(rest, 60, 3)
        assertTrue(board.isDone)
        assertEquals(listOf(5 to 0), done)
    }

    @Test
    fun anIdleLaneTakesOverPartOfTheSlowestPiece() {
        val board = PartBoard(8 * mb, 8 * mb, 1, emptyList())
        val slow = board.next(0, 0)!!
        board.stored(slow, mb.toInt(), 8_000)
        // The helper is three times as fast, so it takes three quarters of the rest.
        val help = board.help(1, 8_000, bytesPerMs = 3.0 * mb / 8_000)!!
        assertEquals(slow.endExclusive, help.from)
        assertEquals(8 * mb, help.endExclusive)
        assertEquals(7 * mb * 3 / 4, help.endExclusive - help.from)
    }

    @Test
    fun aStalledPieceIsTakenOverCompletely_andLateBytesDoNotCountTwice() {
        val board = PartBoard(mb, mb, 1, emptyList())
        val stalled = board.next(0, 0)!!
        board.stored(stalled, 1000, 100)
        var aborted = false
        stalled.abort = { aborted = true }
        val takeover = board.help(1, 5_000, 100.0)!!
        assertTrue(aborted)
        assertEquals(1000L, takeover.from)
        assertEquals(0, board.stored(stalled, 500, 5_001))
        assertEquals(0L, board.room(stalled))
        board.stored(takeover, (mb - 1000).toInt(), 6_000)
        assertTrue(board.isDone)
    }

    @Test
    fun everyByteIsAssignedExactlyOnce_whateverHappens() {
        for (seed in 1L..60L) {
            val random = Random(seed)
            val total = 5 * mb + random.nextInt(3_000_000)
            val chunk = 640L * 1024L
            val chunks = ((total + chunk - 1) / chunk).toInt()
            val covered = IntArray((total / 64 + 1).toInt())
            val finished = HashSet<Int>()
            val board = PartBoard(total, chunk, chunks, emptyList()) { _, c -> assertTrue(finished.add(c)) }
            val lanes = arrayOfNulls<PartBoard.Piece>(5)
            val positions = LongArray(5)
            var now = 0L
            var steps = 0
            while (!board.isDone) {
                check(steps++ < 200_000)
                now += random.nextInt(200)
                val lane = random.nextInt(5)
                val piece = lanes[lane]
                if (piece == null) {
                    lanes[lane] = (board.next(lane, now) ?: board.help(lane, now, 1.0 + random.nextInt(400)))?.also { positions[lane] = it.from }
                    continue
                }
                val room = board.room(piece)
                if (room == 0L || random.nextInt(25) == 0) {
                    board.giveBack(piece)
                    lanes[lane] = null
                    continue
                }
                val count = minOf(room, 64L * (1 + random.nextInt(1024))).toInt()
                val counted = board.stored(piece, count, now)
                assertEquals(count, counted)
                val from = positions[lane]
                for (block in (from + 63) / 64 until (from + count + 63) / 64) covered[block.toInt()]++
                positions[lane] += count.toLong()
            }
            assertEquals(chunks, finished.size)
            assertTrue("seed $seed", (0 until (total + 63) / 64).all { covered[it.toInt()] == 1 })
            assertNotNull(finished)
        }
    }

    @Test
    fun lanesStartFarApartAndRunOnUntilTheyMeet() {
        val done = ArrayList<Int>()
        val board = PartBoard(1_000, 100, 10, emptyList()) { _, chunk -> done += chunk }
        val first = board.next(0, 0)!!
        assertEquals(0, first.chunk)
        assertEquals(1_000L, board.reach(first))
        val second = board.next(1, 0)!!
        assertEquals("half of what was free", 5, second.chunk)
        assertEquals("up to the second lane", 500L, board.reach(first))
        board.stored(first, 100, 1)
        val next = board.follow(first, 1_000L, 1)!!
        assertEquals(1, next.chunk)
        assertNull("not finished yet", board.follow(next, 1_000L, 1))
        board.stored(next, 100, 2)
        assertNull("beyond what was asked for", board.follow(next, 200L, 2))
        assertEquals(listOf(0, 1), done)

        var piece: PartBoard.Piece? = second
        var last = 0
        while (piece != null) {
            last = piece.chunk
            board.stored(piece, 100, 3)
            piece = board.follow(piece, board.reach(piece), 3)
        }
        assertEquals("to the end of the file", 9, last)
        assertEquals(300L, board.missing)
    }
}
