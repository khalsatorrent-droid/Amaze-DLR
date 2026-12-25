package com.khalsatorrent.amazedlr.network

import okhttp3.Dns
import java.io.DataInputStream
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import java.net.UnknownHostException
import javax.net.SocketFactory

/**
 * SOCKS4 support for OkHttp.
 *
 * OkHttp always hands SOCKS proxies an unresolved host name, and Java refuses to
 * send an unresolved name to a SOCKS4 server, so SOCKS4 proxies could never work
 * through [java.net.Proxy]. Here OkHttp believes it is connecting directly; the
 * socket goes to the proxy and performs the SOCKS4 handshake itself.
 */
internal class Socks4SocketFactory(private val proxy: InetSocketAddress) : SocketFactory() {
    override fun createSocket(): Socket = Socks4Socket(proxy)

    override fun createSocket(host: String, port: Int): Socket =
        createSocket().apply { connect(InetSocketAddress(host, port)) }

    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
        createSocket().apply {
            bind(InetSocketAddress(localHost, localPort))
            connect(InetSocketAddress(host, port))
        }

    override fun createSocket(host: InetAddress, port: Int): Socket =
        createSocket().apply { connect(InetSocketAddress(host, port)) }

    override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
        createSocket().apply {
            bind(InetSocketAddress(localAddress, localPort))
            connect(InetSocketAddress(address, port))
        }
}

private class Socks4Socket(private val proxy: InetSocketAddress) : Socket() {
    override fun connect(endpoint: SocketAddress) = connect(endpoint, 0)

    override fun connect(endpoint: SocketAddress, timeout: Int) {
        val target = endpoint as? InetSocketAddress ?: throw IOException("Unsupported address")
        val address = target.address as? Inet4Address ?: throw IOException("SOCKS4 needs an IPv4 address")
        super.connect(proxy, timeout)
        try {
            val request = ByteArray(9)
            request[0] = 4 // version
            request[1] = 1 // connect
            request[2] = (target.port shr 8).toByte()
            request[3] = target.port.toByte()
            address.address.copyInto(request, 4)
            // request[8] = 0 ends the empty user id
            getOutputStream().apply { write(request); flush() }
            val reply = ByteArray(8)
            DataInputStream(getInputStream()).readFully(reply)
            if (reply[1].toInt() != GRANTED) throw IOException("SOCKS4 proxy refused the connection")
        } catch (e: IOException) {
            runCatching { close() }
            throw e
        }
    }

    private companion object {
        const val GRANTED = 0x5a
    }
}

/**
 * Resolves IPv4 only, as SOCKS4 requires. It is also what keeps connections of
 * different proxies apart: OkHttp's pool compares the DNS object but ignores the
 * socket factory, so equality must depend on the proxy.
 */
internal data class Socks4Dns(private val proxyKey: String) : Dns {
    override fun lookup(hostname: String): List<InetAddress> =
        Dns.SYSTEM.lookup(hostname).filterIsInstance<Inet4Address>()
            .ifEmpty { throw UnknownHostException("$hostname has no IPv4 address") }
}
