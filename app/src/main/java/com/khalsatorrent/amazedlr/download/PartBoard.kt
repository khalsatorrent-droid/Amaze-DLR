package com.khalsatorrent.amazedlr.download

import java.util.BitSet
import kotlin.math.min

/**
 * Keeps track of which bytes of the file are still missing and who is fetching them.
 *
 * Lanes work on pieces. A piece starts as a whole part, but when a connection breaks
 * only the bytes that are really missing go back on the board, so nothing that was
 * downloaded is fetched twice. Near the end of a file, idle lanes take over part of
 * the slowest remaining piece instead of waiting for it.
 *
 * Lanes start far apart, each in the middle of the largest stretch nobody works on, and
 * go on into the next part over the same connection. Asking for every part anew would
 * cost a round trip each time, which through a proxy is often half a second.
 *
 * Thread-safe.
 */
class PartBoard(
    private val totalBytes: Long,
    private val chunkSize: Long,
    private val totalChunks: Int,
    completed: Collection<Int>,
    private val onChunkComplete: (lane: Int, chunk: Int) -> Unit = { _, _ -> }
) {
    class Piece internal constructor(internal val lane: Int, val chunk: Int, val from: Long, internal var end: Long, internal val startedAt: Long) {
        internal var position = from
        internal var movedAt = startedAt
        internal var closed = false

        /** Set by the lane that works on this piece; stops its transfer. */
        @Volatile
        var abort: (() -> Unit)? = null

        val endExclusive: Long get() = end
    }

    private class Missing(val chunk: Int, val from: Long, val end: Long)

    private val lock = Any()
    private val returned = ArrayDeque<Missing>()

    /** Parts nobody has started. */
    private val fresh = BitSet(totalChunks)
    private val left = HashMap<Int, Long>()
    private val active = LinkedHashSet<Piece>()
    private var missingBytes = 0L

    init {
        val done = completed.toHashSet()
        for (chunk in 0 until totalChunks) {
            if (chunk in done) continue
            fresh.set(chunk)
            left[chunk] = endOf(chunk) - startOf(chunk)
            missingBytes += endOf(chunk) - startOf(chunk)
        }
    }

    val isDone: Boolean get() = synchronized(lock) { left.isEmpty() }

    /** Bytes still to come. */
    val missing: Long get() = synchronized(lock) { missingBytes }

    private fun startOf(chunk: Int) = chunk * chunkSize
    private fun endOf(chunk: Int) = min(totalBytes, startOf(chunk) + chunkSize)

    fun next(lane: Int, now: Long): Piece? = synchronized(lock) {
        val gap = nextGap() ?: return null
        activate(lane, gap.chunk, gap.from, gap.end, now)
    }

    /** A small piece to try a new proxy on, or null when so little is left that this would delay the end. */
    fun sample(bytes: Long, now: Long): Piece? = synchronized(lock) {
        if (missingBytes < bytes * SAMPLES_LEFT) return null
        val gap = nextGap() ?: return null
        val end = min(gap.end, gap.from + bytes)
        if (end < gap.end) returned.addFirst(Missing(gap.chunk, end, gap.end))
        activate(SAMPLE_LANE, gap.chunk, gap.from, end, now)
    }

    private fun nextGap(): Missing? {
        returned.removeFirstOrNull()?.let { return it }
        val chunk = farthestFresh() ?: return null
        fresh.clear(chunk)
        return Missing(chunk, startOf(chunk), endOf(chunk))
    }

    /** Where a new lane can work longest before it meets another one. */
    private fun farthestFresh(): Int? {
        val busy = active.mapNotNullTo(HashSet()) { piece -> piece.chunk.takeIf { piece.end == endOf(it) } }
        var best: Int? = null
        var longest = 0
        var start = fresh.nextSetBit(0)
        while (start >= 0) {
            val end = fresh.nextClearBit(start)
            val length = end - start
            // The lane before this stretch is on its way into it: leave it the first half.
            val mine = if (start - 1 in busy) (length + 1) / 2 else length
            if (mine > longest) {
                longest = mine
                best = end - mine
            }
            start = fresh.nextSetBit(end)
        }
        return best
    }

    /** How far a request for [piece] may reach: to the end of the free parts that follow it. */
    fun reach(piece: Piece): Long = synchronized(lock) {
        if (piece.end < endOf(piece.chunk)) return piece.end
        min(totalBytes, fresh.nextClearBit(piece.chunk + 1) * chunkSize)
    }

    /** The part after the finished [piece], if it is still free and within [reach]. */
    fun follow(piece: Piece, reach: Long, now: Long): Piece? = synchronized(lock) {
        val chunk = piece.chunk + 1
        if (chunk >= totalChunks || piece.position < endOf(piece.chunk) || endOf(chunk) > reach || !fresh.get(chunk)) return null
        fresh.clear(chunk)
        activate(piece.lane, chunk, startOf(chunk), endOf(chunk), now)
    }

    /**
     * Relieves the piece that would finish last. [bytesPerMs] is the speed the calling
     * lane expects to reach. Returns null when helping would not save time.
     */
    fun help(lane: Int, now: Long, bytesPerMs: Double): Piece? = synchronized(lock) {
        val stalled = active.firstOrNull { now - it.movedAt >= STALLED_MS }
        if (stalled != null) {
            stalled.closed = true
            active.remove(stalled)
            stalled.abort?.invoke()
            return activate(lane, stalled.chunk, stalled.position, stalled.end, now)
        }
        var slowest: Piece? = null
        var longest = 0.0
        for (piece in active) {
            val millis = (piece.end - piece.position) / speedOf(piece, now)
            if (millis > longest) {
                longest = millis
                slowest = piece
            }
        }
        val piece = slowest ?: return null
        val remaining = piece.end - piece.position
        if (longest < WORTH_HELPING_MS || remaining < 2 * MIN_SPLIT) return null
        val mine = bytesPerMs.coerceAtLeast(0.01)
        val share = remaining * mine / (mine + speedOf(piece, now))
        val taken = share.toLong().coerceIn(MIN_SPLIT, remaining - MIN_SPLIT)
        val cut = piece.end - taken
        val end = piece.end
        piece.end = cut
        activate(lane, piece.chunk, cut, end, now)
    }

    /** How many bytes the transfer may read next; 0 means the piece is finished or was taken away. */
    fun room(piece: Piece): Long = synchronized(lock) {
        if (piece.closed) 0L else piece.end - piece.position
    }

    /** Records [count] stored bytes and returns how many of them were needed. */
    fun stored(piece: Piece, count: Int, now: Long): Int {
        var finishedChunk = -1
        val counted: Int
        synchronized(lock) {
            if (piece.closed) return 0
            counted = min(count.toLong(), piece.end - piece.position).toInt()
            piece.position += counted
            piece.movedAt = now
            if (piece.position >= piece.end) {
                piece.closed = true
                active.remove(piece)
            }
            missingBytes -= counted
            val remaining = left.getValue(piece.chunk) - counted
            if (remaining <= 0L) {
                left.remove(piece.chunk)
                finishedChunk = piece.chunk
            } else {
                left[piece.chunk] = remaining
            }
        }
        if (finishedChunk >= 0) onChunkComplete(piece.lane, finishedChunk)
        return counted
    }

    /** Puts the missing rest of a broken piece back, first in line. */
    fun giveBack(piece: Piece) = synchronized(lock) {
        if (piece.closed) return
        piece.closed = true
        active.remove(piece)
        if (piece.position < piece.end) returned.addFirst(Missing(piece.chunk, piece.position, piece.end))
    }

    private fun activate(lane: Int, chunk: Int, from: Long, end: Long, now: Long) =
        Piece(lane, chunk, from, end, now).also { active.add(it) }

    private fun speedOf(piece: Piece, now: Long): Double {
        val moved = piece.position - piece.from
        val elapsed = (now - piece.startedAt).coerceAtLeast(1L)
        return if (elapsed < 1_000L) ASSUMED_SPEED else (moved.toDouble() / elapsed).coerceAtLeast(0.01)
    }

    companion object {
        const val MIN_SPLIT = 256L * 1024L

        /** Lane number of pieces that belong to a speed test. */
        const val SAMPLE_LANE = -1
        private const val SAMPLES_LEFT = 24
        private const val STALLED_MS = 3_000L
        private const val WORTH_HELPING_MS = 2_000.0

        /** 1 Mbps in bytes per millisecond, until a piece has run long enough to tell. */
        private const val ASSUMED_SPEED = 125.0
    }
}
