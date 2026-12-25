package com.khalsatorrent.amazedlr.download

import java.util.BitSet
import java.util.TreeSet

/**
 * The parts of a video stream. Each is a small file of its own, and its size is only known
 * once the server answers, so parts are fetched whole: a broken one starts again.
 *
 * Near the end, idle lanes fetch the slowest parts a second time, and whoever is first wins.
 */
class SegmentBoard(
    private val parts: Int,
    done: Collection<Int>,
    /** Size of a part until some have arrived. */
    private val guessedBytes: Long = 1_000_000L
) : WorkBoard {
    private val lock = Any()

    /** Not started, first ones first; and those a server refused, which wait until the rest is under way. */
    private val open = TreeSet<Int>()
    private val later = ArrayDeque<Int>()
    private val active = LinkedHashSet<Piece>()
    private val finished = BitSet(parts)
    private var arrivedParts = 0
    private var arrivedBytes = 0L

    init {
        done.forEach(finished::set)
        for (part in 0 until parts) if (!finished.get(part)) open.add(part)
    }

    override val divisible get() = false
    override val isDone: Boolean get() = synchronized(lock) { finished.cardinality() == parts }
    override val missing: Long get() = synchronized(lock) { ((parts - finished.cardinality()) * typicalBytes - activeBytes).coerceAtLeast(0L) }

    /** Usual size of a part. */
    val typicalBytes: Long get() = synchronized(lock) { if (arrivedParts == 0) guessedBytes else (arrivedBytes / arrivedParts).coerceAtLeast(1L) }

    /** Bytes of parts that are on their way. */
    val activeBytes: Long get() = synchronized(lock) { active.groupBy { it.chunk }.values.sumOf { twins -> twins.maxOf { it.position } } }

    val doneParts: Int get() = synchronized(lock) { finished.cardinality() }

    override fun next(lane: Int, now: Long): Piece? = synchronized(lock) {
        val part = open.pollFirst() ?: later.removeFirstOrNull() ?: return null
        start(lane, part, now)
    }

    override fun sample(bytes: Long, now: Long): Piece? = synchronized(lock) {
        if (open.size < SAMPLES_LEFT) return null
        start(PartBoard.SAMPLE_LANE, open.pollFirst()!!, now)
    }

    override fun help(lane: Int, now: Long, bytesPerMs: Double): Piece? = synchronized(lock) {
        val silent = active.firstOrNull { now - it.movedAt >= SILENT_MS }
        if (silent != null) {
            close(silent)
            silent.abort?.invoke()
            if (active.none { it.chunk == silent.chunk }) return start(lane, silent.chunk, now)
        }
        val alone = active.filter { piece -> active.none { it !== piece && it.chunk == piece.chunk } }
        val slowest = alone.maxByOrNull { left(it) / speedOf(it, now) } ?: return null
        val theirs = left(slowest) / speedOf(slowest, now)
        val mine = START_MS + sizeOf(slowest) / bytesPerMs.coerceAtLeast(0.01)
        if (theirs < WORTH_HELPING_MS || mine > theirs * 0.7) null else start(lane, slowest.chunk, now)
    }

    override fun reach(piece: Piece): Long = Long.MAX_VALUE
    override fun follow(piece: Piece, reach: Long, now: Long): Piece? = null
    override fun room(piece: Piece): Long = synchronized(lock) { if (piece.closed) 0L else Long.MAX_VALUE }

    /** The server said how large the part is. */
    fun expect(piece: Piece, bytes: Long) = synchronized(lock) {
        if (bytes > 0L) piece.end = bytes
    }

    override fun stored(piece: Piece, count: Int, now: Long): Int = synchronized(lock) {
        if (piece.closed) return 0
        piece.position += count
        piece.movedAt = now
        count
    }

    /** The whole part has arrived. False when another lane was faster. */
    fun arrived(piece: Piece): Boolean = synchronized(lock) {
        if (piece.closed || finished.get(piece.chunk)) return false
        close(piece)
        arrivedParts++
        arrivedBytes += piece.position
        for (twin in active.filter { it.chunk == piece.chunk }) {
            twin.superseded = true
            close(twin)
            twin.abort?.invoke()
        }
        true
    }

    /** Saved to disk: nothing more to do for this part. */
    fun finish(part: Int) = synchronized(lock) { finished.set(part) }

    /** Saving did not work out; the part has to come again. */
    fun again(part: Int) {
        synchronized(lock) { open.add(part) }
    }

    override fun giveBack(piece: Piece, refused: Boolean) {
        synchronized(lock) {
            if (piece.closed) return
            close(piece)
            if (finished.get(piece.chunk) || active.any { it.chunk == piece.chunk }) return
            if (refused) later.addLast(piece.chunk) else open.add(piece.chunk)
        }
    }

    override fun nearlyDone(piece: Piece): Boolean = synchronized(lock) { piece.position * 2 > sizeOf(piece) }

    private fun start(lane: Int, part: Int, now: Long) = Piece(lane, part, 0L, 0L, now).also { active.add(it) }

    private fun close(piece: Piece) {
        piece.closed = true
        active.remove(piece)
    }

    private fun sizeOf(piece: Piece): Double = (if (piece.end > 0L) piece.end else maxOf(typicalBytes, piece.position + 1L)).toDouble()
    private fun left(piece: Piece): Double = (sizeOf(piece) - piece.position).coerceAtLeast(1.0)

    private fun speedOf(piece: Piece, now: Long): Double {
        val elapsed = now - piece.startedAt
        return if (elapsed < 1_000L) ASSUMED_SPEED else (piece.position.toDouble() / elapsed).coerceAtLeast(0.01)
    }

    private companion object {
        const val SAMPLES_LEFT = 12
        const val SILENT_MS = 3_000L
        const val WORTH_HELPING_MS = 1_500.0
        const val START_MS = 400.0
        const val ASSUMED_SPEED = 125.0
    }
}
