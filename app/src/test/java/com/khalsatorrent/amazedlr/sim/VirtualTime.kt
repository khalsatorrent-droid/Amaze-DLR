package com.khalsatorrent.amazedlr.sim

import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Delay
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.async
import java.util.PriorityQueue
import kotlin.coroutines.CoroutineContext

/**
 * A single-threaded dispatcher whose clock jumps straight to the next event, so a
 * 90-second scan runs in a few milliseconds and always gives the same result.
 */
@OptIn(InternalCoroutinesApi::class, ExperimentalCoroutinesApi::class)
class VirtualTime : CoroutineDispatcher(), Delay {
    private class Event(val at: Long, val order: Long, val block: Runnable) {
        var cancelled = false
    }

    private val events = PriorityQueue<Event>(compareBy<Event>({ it.at }, { it.order }))
    private var order = 0L

    var now = 0L
        private set

    private fun schedule(at: Long, block: Runnable): Event =
        Event(at, order++, block).also { events.add(it) }

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        schedule(now, block)
    }

    override fun scheduleResumeAfterDelay(timeMillis: Long, continuation: CancellableContinuation<Unit>) {
        val event = schedule(now + timeMillis) {
            with(continuation) { resumeUndispatched(Unit) }
        }
        continuation.invokeOnCancellation { event.cancelled = true }
    }

    override fun invokeOnTimeout(timeMillis: Long, block: Runnable, context: CoroutineContext): DisposableHandle {
        val event = schedule(now + timeMillis, block)
        return DisposableHandle { event.cancelled = true }
    }

    fun <T> run(block: suspend CoroutineScope.() -> T): T {
        val result = CoroutineScope(this).async(block = block)
        while (!result.isCompleted) {
            val event = events.poll() ?: error("Deadlock: nothing left to run at $now ms")
            if (event.cancelled) continue
            now = event.at
            event.block.run()
        }
        return result.getCompleted()
    }
}
