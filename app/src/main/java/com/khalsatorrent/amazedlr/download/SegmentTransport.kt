package com.khalsatorrent.amazedlr.download

import com.khalsatorrent.amazedlr.core.ProxyCandidate
import com.khalsatorrent.amazedlr.core.TransferGuard
import com.khalsatorrent.amazedlr.network.FatalTransferException
import com.khalsatorrent.amazedlr.network.transfer
import com.khalsatorrent.amazedlr.stream.StreamFetcher
import com.khalsatorrent.amazedlr.stream.StreamRefused
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import java.io.IOException

/** Loads whole parts of a stream and hands complete ones to the [store]. */
class SegmentTransport(
    private val fetcher: StreamFetcher,
    private val board: SegmentBoard,
    private val store: SegmentStore,
    private val control: TransferGuard,
    /** [lane] is -1 for the speed test of a proxy. */
    private val onPart: (lane: Int) -> Unit = {},
    private val io: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(MAX_THREADS)
) : PartTransport {
    override suspend fun fetch(proxy: ProxyCandidate?, sink: PartSink) = transfer(io, control) { guard ->
        val piece = sink.piece
        val file = store.loading()
        try {
            val complete = file.outputStream().use { out ->
                try {
                    fetcher.load(store.segments[piece.chunk], proxy, guard, onSize = { board.expect(piece, it) }) { data, count ->
                        try {
                            out.write(data, 0, count)
                        } catch (e: IOException) {
                            throw FatalTransferException("Could not write the video: ${e.message ?: "storage error"}")
                        }
                        sink.stored(count)
                        sink.room() > 0L
                    }
                } catch (e: StreamRefused) {
                    throw FatalTransferException(e.message ?: "This stream cannot be saved")
                }
            }
            if (complete && board.arrived(piece)) {
                try {
                    store.save(piece.chunk, file, fetcher::finish)
                } catch (e: IOException) {
                    board.again(piece.chunk)
                    throw e
                }
                board.finish(piece.chunk)
                onPart(piece.lane)
            }
        } finally {
            file.delete()
        }
    }

    private companion object {
        const val MAX_THREADS = 64
    }
}
