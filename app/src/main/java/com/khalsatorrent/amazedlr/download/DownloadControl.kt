package com.khalsatorrent.amazedlr.download

import com.khalsatorrent.amazedlr.core.TransferGuard
import java.util.concurrent.ConcurrentHashMap

class DownloadControl : TransferGuard {
    @Volatile
    var paused: Boolean = false

    @Volatile
    var cancelled: Boolean = false

    private val stopHandles: MutableSet<() -> Unit> = ConcurrentHashMap.newKeySet()

    override val shouldStop: Boolean
        get() = paused || cancelled

    override fun attach(stop: () -> Unit) {
        if (shouldStop) {
            runCatching { stop() }
            return
        }
        stopHandles.add(stop)
        // Close the race where pause/cancel landed between the check and the add.
        if (shouldStop && stopHandles.remove(stop)) {
            runCatching { stop() }
        }
    }

    override fun detach(stop: () -> Unit) {
        stopHandles.remove(stop)
    }

    fun cancelActiveCalls() {
        stopHandles.forEach { runCatching { it() } }
        stopHandles.clear()
    }
}
