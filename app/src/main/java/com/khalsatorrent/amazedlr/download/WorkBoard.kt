package com.khalsatorrent.amazedlr.download

/** Work one lane has taken on. */
class Piece internal constructor(
    internal val lane: Int,
    /** Which part of the work this belongs to. */
    val chunk: Int,
    val from: Long,
    internal var end: Long,
    internal val startedAt: Long
) {
    internal var position = from
    internal var movedAt = startedAt
    internal var closed = false

    /** Another lane finished the same part first. Not the fault of this one. */
    @Volatile
    internal var superseded = false

    /** Set by the lane that works on this piece; stops its transfer. */
    @Volatile
    var abort: (() -> Unit)? = null

    val endExclusive: Long get() = end
}

/**
 * What is still to be fetched and who is fetching it. [LaneScheduler] runs lanes over any
 * kind: [PartBoard] for one file, [SegmentBoard] for a video in many small files.
 *
 * Implementations are thread-safe.
 */
interface WorkBoard {
    val isDone: Boolean

    /** Bytes still to come, as far as known. */
    val missing: Long

    /** True when a piece can be left half-way without losing what has arrived. */
    val divisible: Boolean

    fun next(lane: Int, now: Long): Piece?

    /** Relieves the piece that would finish last; null when that would not save time. */
    fun help(lane: Int, now: Long, bytesPerMs: Double): Piece?

    /** Work of about [bytes] to try a new proxy on, or null near the end. */
    fun sample(bytes: Long, now: Long): Piece?

    /** How far a request for [piece] may reach. */
    fun reach(piece: Piece): Long

    /** The part after the finished [piece], when the same request brings it as well. */
    fun follow(piece: Piece, reach: Long, now: Long): Piece?

    /** How many bytes the transfer may read next; 0 means the piece is finished or was taken away. */
    fun room(piece: Piece): Long

    /** Records [count] stored bytes and returns how many of them were needed. */
    fun stored(piece: Piece, count: Int, now: Long): Int

    /** Takes back what is missing of a broken piece. [refused] by the server: others go first. */
    fun giveBack(piece: Piece, refused: Boolean = false)

    /** True when dropping [piece] now would waste more than finishing it costs. */
    fun nearlyDone(piece: Piece): Boolean = false
}
