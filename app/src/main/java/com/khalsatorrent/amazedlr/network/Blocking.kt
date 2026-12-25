package com.khalsatorrent.amazedlr.network

import com.khalsatorrent.amazedlr.core.TransferGuard
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.coroutines.resume

/**
 * Runs a transfer that blocks its thread. Cancelling the coroutine stops the connections
 * attached to the guard that [block] gets, and so does [parent].
 */
internal suspend fun transfer(io: CoroutineDispatcher, parent: TransferGuard, block: (TransferGuard) -> Unit) {
    val error: IOException? = withContext(io) {
        suspendCancellableCoroutine { continuation ->
            val guard = CallGuard(parent)
            continuation.invokeOnCancellation { guard.cancel() }
            val result = try {
                block(guard)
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
