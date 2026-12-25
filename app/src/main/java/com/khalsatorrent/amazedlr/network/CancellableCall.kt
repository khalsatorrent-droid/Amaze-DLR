package com.khalsatorrent.amazedlr.network

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume

/**
 * Runs a blocking call on [io] and aborts its socket at once when the calling
 * coroutine is cancelled, so nobody ever waits for a hanging server.
 */
internal suspend fun <T> Call.executeCancellable(
    io: CoroutineDispatcher,
    handle: (Response) -> T
): Result<T> = withContext(io) {
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        val result = try {
            Result.success(execute().use(handle))
        } catch (e: IOException) {
            Result.failure(e)
        } catch (e: RuntimeException) {
            // Broken proxies make some platform socket code throw unchecked exceptions.
            Result.failure(e)
        }
        if (continuation.isActive) continuation.resume(result)
    }
}
