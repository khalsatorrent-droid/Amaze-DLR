package com.khalsatorrent.amazedlr.network

import com.khalsatorrent.amazedlr.core.ProxyCandidate
import java.io.Closeable
import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.concurrent.thread

/** A small proxy server for tests, well behaved or not. */
class LabProxy(
    private val protocol: String,
    private val behavior: Behavior = Behavior.GOOD,
    private val address: String = "127.0.0.1",
    /** Needed for the "https" kind, which is reached over TLS. */
    private val tls: SSLSocketFactory? = null
) : Closeable {
    enum class Behavior {
        GOOD, STALLS, SLOW, LOGIN_PAGE, ALTERS_CONTENT,

        /** Passes the speed test, then breaks every connection and disappears. */
        DIES,

        /** Passes the speed test, then keeps connections open without sending anything. */
        HANGS
    }

    private val server = ServerSocket(0, 50, InetAddress.getByName(address))
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()
    private val accepted = AtomicInteger()
    private val delivered = AtomicLong()

    val port: Int = server.localPort
    val connections: Int get() = accepted.get()

    /** Bytes sent to clients so far. */
    val bytes: Long get() = delivered.get()
    val candidate = ProxyCandidate("$protocol://$address:$port", protocol, address, port)

    init {
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                accepted.incrementAndGet()
                sockets += socket
                thread(isDaemon = true) { runCatching { serve(socket) }; runCatching { socket.close() } }
            }
        }
    }

    override fun close() {
        server.close()
        sockets.forEach { runCatching { it.close() } }
    }

    private fun serve(plain: Socket) {
        val client = if (protocol != "https") plain else {
            (tls!!.createSocket(plain, null, plain.port, true) as SSLSocket).apply { useClientMode = false; startHandshake() }
        }
        client.tcpNoDelay = true
        val input = DataInputStream(client.getInputStream())
        val output = client.getOutputStream()
        if (behavior == Behavior.STALLS) {
            while (input.read() != -1) Unit
            return
        }
        when (protocol) {
            "socks4" -> socks4(input, output)
            "socks5" -> socks5(input, output)
            else -> http(input, output)
        }?.let { origin ->
            sockets += origin
            thread(isDaemon = true) { runCatching { input.copyTo(origin.getOutputStream()) }; runCatching { origin.close() } }
            deliver(origin.getInputStream(), output)
        }
    }

    private fun socks4(input: DataInputStream, output: OutputStream): Socket? {
        if (input.read() != 4) return null.also { output.write(byteArrayOf(0, 0x5b, 0, 0, 0, 0, 0, 0)) }
        input.read()
        val port = input.readUnsignedShort()
        val target = ByteArray(4).also(input::readFully)
        while (input.read() > 0) Unit // user id
        val origin = Socket(InetAddress.getByAddress(target), port)
        output.write(byteArrayOf(0, 0x5a, 0, 0, 0, 0, 0, 0))
        return origin
    }

    private fun socks5(input: DataInputStream, output: OutputStream): Socket {
        input.read()
        input.readFully(ByteArray(input.read()))
        output.write(byteArrayOf(5, 0))
        input.readFully(ByteArray(3))
        val host = when (input.read()) {
            1 -> InetAddress.getByAddress(ByteArray(4).also(input::readFully))
            3 -> InetAddress.getByName(String(ByteArray(input.read()).also(input::readFully)))
            else -> InetAddress.getByAddress(ByteArray(16).also(input::readFully))
        }
        val origin = Socket(host, input.readUnsignedShort())
        output.write(byteArrayOf(5, 0, 0, 1, 0, 0, 0, 0, 0, 0))
        return origin
    }

    private fun http(input: DataInputStream, output: OutputStream): Socket? {
        val head = StringBuilder()
        while (!head.endsWith("\r\n\r\n")) head.append(input.read().also { check(it != -1) }.toChar())
        if (behavior == Behavior.LOGIN_PAGE) {
            output.write("HTTP/1.1 200 OK\r\nContent-Length: 5\r\nConnection: close\r\n\r\nlogin".toByteArray())
            return null
        }
        val (method, target) = head.lines().first().split(" ")
        val uri = if (method == "CONNECT") URI("http://$target") else URI(target)
        val origin = Socket(uri.host, if (uri.port > 0) uri.port else 80)
        if (method == "CONNECT") {
            output.write("HTTP/1.1 200 Connection established\r\n\r\n".toByteArray())
        } else {
            origin.getOutputStream().write(head.toString().toByteArray())
        }
        return origin
    }

    private fun deliver(from: InputStream, to: OutputStream) {
        val buffer = ByteArray(4096)
        var total = 0L
        while (true) {
            val read = from.read(buffer)
            if (read == -1) return
            total += read
            if (behavior == Behavior.ALTERS_CONTENT && total > 50_000) buffer[0] = (buffer[0] + 1).toByte()
            // 12 KB pass at full speed (enough for the handshake), then about 0.3 Mbps.
            if (behavior == Behavior.SLOW && total > 12_000) Thread.sleep(read / 40L)
            if (delivered.addAndGet(read.toLong()) > 700_000) {
                if (behavior == Behavior.DIES) return close()
                if (behavior == Behavior.HANGS) Thread.sleep(60_000)
            }
            to.write(buffer, 0, read)
        }
    }
}
