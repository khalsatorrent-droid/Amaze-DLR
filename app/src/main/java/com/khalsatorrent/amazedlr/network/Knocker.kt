package com.khalsatorrent.amazedlr.network

import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.concurrent.thread
import kotlin.coroutines.resume

/**
 * Finds out whether anything answers at an address, without sending a byte.
 *
 * Most free proxies do not answer at all. One thread watches any number of connection
 * attempts, which costs far less battery than a thread for each.
 */
internal object Knocker {
    private class Knock(val address: InetSocketAddress, val until: Long, val answer: CancellableContinuation<Boolean>)

    private const val IDLE_MS = 10_000L
    private val lock = Any()
    private val waiting = ConcurrentLinkedQueue<Knock>()
    private var selector: Selector? = null

    suspend fun knock(host: String, port: Int, timeoutMs: Long): Boolean = suspendCancellableCoroutine { answer ->
        val address = runCatching { InetSocketAddress(InetAddress.getByName(host), port) }.getOrNull()
        if (address == null) {
            answer.resume(false)
            return@suspendCancellableCoroutine
        }
        waiting.add(Knock(address, now() + timeoutMs, answer))
        synchronized(lock) {
            val running = selector ?: Selector.open().also { opened ->
                selector = opened
                thread(isDaemon = true, name = "amaze-knock") { watch(opened) }
            }
            running.wakeup()
        }
    }

    private fun now() = System.nanoTime() / 1_000_000L

    private fun watch(selector: Selector) {
        var idleSince = now()
        while (true) {
            while (true) begin(waiting.poll() ?: break, selector)
            selector.select(100)
            val time = now()
            for (key in selector.keys().toList()) {
                val knock = key.attachment() as Knock
                val channel = key.channel() as SocketChannel
                val open = when {
                    !key.isValid || !knock.answer.isActive -> false
                    key.isConnectable -> runCatching { channel.finishConnect() }.getOrDefault(false)
                    time >= knock.until -> false
                    else -> continue
                }
                key.cancel()
                finish(knock, channel, open)
            }
            selector.selectNow() // forgets the closed ones
            if (selector.keys().isNotEmpty() || waiting.isNotEmpty()) idleSince = time
            if (time - idleSince > IDLE_MS) {
                synchronized(lock) {
                    if (waiting.isEmpty()) {
                        this.selector = null
                        selector.close()
                        return
                    }
                }
            }
        }
    }

    private fun begin(knock: Knock, selector: Selector) {
        var channel: SocketChannel? = null
        try {
            channel = SocketChannel.open()
            channel.configureBlocking(false)
            if (channel.connect(knock.address)) finish(knock, channel, true)
            else channel.register(selector, SelectionKey.OP_CONNECT, knock)
        } catch (_: Exception) {
            finish(knock, channel, false)
        }
    }

    private fun finish(knock: Knock, channel: SocketChannel?, open: Boolean) {
        runCatching { channel?.close() }
        if (knock.answer.isActive) knock.answer.resume(open)
    }
}
