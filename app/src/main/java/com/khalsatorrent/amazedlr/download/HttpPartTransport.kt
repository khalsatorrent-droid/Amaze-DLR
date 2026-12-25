package com.khalsatorrent.amazedlr.download

import com.khalsatorrent.amazedlr.core.ProxyCandidate
import com.khalsatorrent.amazedlr.core.SpeedLimiter
import com.khalsatorrent.amazedlr.core.TransferGuard
import com.khalsatorrent.amazedlr.network.FatalTransferException
import com.khalsatorrent.amazedlr.network.HttpRangeReader
import com.khalsatorrent.amazedlr.network.RangeSession
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.coroutines.resume
import kotlin.math.min

/** Copies byte ranges from the network straight to their final position in the file. */
class HttpPartTransport(
    private val open: (ProxyCandidate?, Long, Long, TransferGuard) -> RangeSession,
    private val write: (ByteBuffer, Long) -> Int,
    private val control: TransferGuard,
    private val io: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(MAX_THREADS)
) : PartTransport {
    constructor(
        url: String,
        write: (ByteBuffer, Long) -> Int,
        control: TransferGuard,
        headers: Map<String, String> = emptyMap()
    ) : this(
        open = { proxy, start, end, guard -> HttpRangeReader.forLane(url, proxy, headers).openRange(start, end, guard) },
        write = write,
        control = control
    )

    override suspend fun fetch(proxy: ProxyCandidate?, sink: PartSink) {
        val error: IOException? = withContext(io) {
            suspendCancellableCoroutine { continuation ->
                val guard = CallGuard(control)
                continuation.invokeOnCancellation { guard.cancel() }
                val result = try {
                    copy(proxy, sink, guard)
                    null
                } catch (e: IOException) {
                    e
                } catch (e: RuntimeException) {
                    // Broken proxies make some platform socket code throw unchecked exceptions.
                    IOException(e.message ?: e.javaClass.simpleName, e)
                }
                if (continuation.isActive) continuation.resume(result)
            }
        }
        if (error != null) throw error
    }

    private fun copy(proxy: ProxyCandidate?, sink: PartSink, guard: TransferGuard) {
        var position = sink.from
        open(proxy, position, sink.endExclusive - 1L, guard).use { session ->
            val bytes = ByteArray(BUFFER_BYTES)
            val buffer = ByteBuffer.wrap(bytes)
            while (true) {
                val room = sink.room()
                if (room <= 0L) return
                val read = session.read(bytes, 0, min(bytes.size.toLong(), room).toInt())
                if (read == -1) throw IOException("unexpected end of stream")
                SpeedLimiter.pass(read)
                buffer.clear()
                buffer.limit(read)
                while (buffer.hasRemaining()) {
                    val written = try {
                        write(buffer, position)
                    } catch (e: IOException) {
                        if (guard.shouldStop) throw e
                        throw FatalTransferException("Could not write the file: ${e.message ?: "storage error"}")
                    }
                    if (written <= 0) throw FatalTransferException("Could not write to the destination file")
                    position += written
                }
                sink.stored(read)
            }
        }
    }

    /** Lets one transfer be stopped on its own, or together with the whole download. */
    private class CallGuard(private val parent: TransferGuard) : TransferGuard {
        private val handles = CopyOnWriteArraySet<() -> Unit>()

        @Volatile
        private var cancelled = false

        override val shouldStop: Boolean get() = cancelled || parent.shouldStop

        override fun attach(stop: () -> Unit) {
            handles.add(stop)
            parent.attach(stop)
            if (cancelled) stop()
        }

        override fun detach(stop: () -> Unit) {
            handles.remove(stop)
            parent.detach(stop)
        }

        fun cancel() {
            cancelled = true
            handles.forEach { runCatching { it() } }
        }
    }

    private companion object {
        const val BUFFER_BYTES = 64 * 1024
        const val MAX_THREADS = 64
    }
}
