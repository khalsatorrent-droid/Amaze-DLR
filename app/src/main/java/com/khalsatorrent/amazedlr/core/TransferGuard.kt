package com.khalsatorrent.amazedlr.core

/**
 * Boundary contract between scheduling and network I/O.
 *
 * Network readers/scanners attach a cancellation handle while a socket call is in
 * flight; the scheduler can then stop every in-flight request without knowing
 * anything about OkHttp or socket internals.
 */
interface TransferGuard {
    val shouldStop: Boolean
    fun attach(stop: () -> Unit)
    fun detach(stop: () -> Unit)
}
